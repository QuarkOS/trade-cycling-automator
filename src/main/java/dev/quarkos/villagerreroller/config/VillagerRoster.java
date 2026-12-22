package dev.quarkos.villagerreroller.config;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Locked villagers, grouped by world. The JSON shape matches
 * {@code config/villager_reroller-villagers.json}.
 */
public final class VillagerRoster {
    static final int VERSION = 1;
    private static final Logger LOGGER = LoggerFactory.getLogger("villager_reroller");
    private static final String[] ROMAN = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    private final Map<String, List<Entry>> worlds = new LinkedHashMap<>();
    private boolean readable = true;
    private long version;

    public enum WantedState {
        LOCKED_IN,
        OVER_CAP,
        MISSING
    }

    public record LockedOffer(
            String tradeId,
            String displayName,
            String enchantmentId,
            int enchantmentLevel,
            String itemId,
            int itemCount,
            int emeraldCost,
            int effectiveCost,
            boolean paysEmeralds
    ) {
    }

    public record Entry(
            String uuid,
            String dimension,
            int x,
            int y,
            int z,
            String customName,
            String profession,
            int level,
            long updatedAt,
            List<LockedOffer> trades
    ) {
    }

    public record WantedCheck(
            String profession,
            String tradeId,
            String displayName,
            int targetMax,
            WantedState state,
            int bestCost,
            int bestVillagerIndex
    ) {
    }

    public static VillagerRoster load(Path path) {
        VillagerRoster roster = new VillagerRoster();
        if (path == null || !Files.isRegularFile(path)) {
            return roster;
        }
        String text;
        try {
            text = Files.readString(path);
        } catch (IOException e) {
            LOGGER.error("Could not read {}", path, e);
            return unreadable();
        }
        if (text.isBlank()) {
            return roster;
        }
        try {
            JsonElement root = JsonParser.parseString(text);
            if (!root.isJsonObject()) {
                LOGGER.error("Villager file {} is not a JSON object", path);
                return unreadable();
            }
            JsonElement worlds = root.getAsJsonObject().get("worlds");
            if (worlds == null || worlds.isJsonNull()) {
                return roster;
            }
            if (!worlds.isJsonObject()) {
                LOGGER.error("Villager file {} has no worlds object", path);
                return unreadable();
            }
            for (Map.Entry<String, JsonElement> world : worlds.getAsJsonObject().entrySet()) {
                if (!world.getValue().isJsonArray()) {
                    LOGGER.error("Villager file {} has a bad world {}", path, world.getKey());
                    return unreadable();
                }
                List<Entry> entries = new ArrayList<>();
                for (JsonElement element : world.getValue().getAsJsonArray()) {
                    if (!element.isJsonObject()) {
                        LOGGER.error("Villager file {} has a bad villager in {}", path, world.getKey());
                        return unreadable();
                    }
                    entries.add(entry(element.getAsJsonObject()));
                }
                entries.sort((left, right) -> Long.compare(left.updatedAt, right.updatedAt));
                roster.worlds.put(world.getKey(), entries);
            }
            return roster;
        } catch (RuntimeException e) {
            LOGGER.error("Could not read {}", path, e);
            return unreadable();
        }
    }

    private static VillagerRoster unreadable() {
        VillagerRoster roster = new VillagerRoster();
        roster.readable = false;
        return roster;
    }

    public boolean readable() {
        return readable;
    }

    public long version() {
        return version;
    }

    public List<Entry> entries(String worldKey) {
        List<Entry> found = worlds.get(worldKey);
        if (found == null) {
            return List.of();
        }
        return List.copyOf(found);
    }

    public int count(String worldKey) {
        return entries(worldKey).size();
    }

    /**
     * Inserts or replaces a villager. The first lock time is kept so the list
     * stays in the order the player recorded them.
     */
    public void upsert(String worldKey, Entry entry) {
        if (!readable || worldKey == null || worldKey.isEmpty() || entry == null || entry.uuid == null || entry.uuid.isEmpty()) {
            return;
        }
        List<Entry> list = worlds.computeIfAbsent(worldKey, key -> new ArrayList<>());
        for (int i = 0; i < list.size(); i++) {
            if (entry.uuid.equals(list.get(i).uuid)) {
                Entry previous = list.get(i);
                list.set(i, new Entry(
                        entry.uuid,
                        entry.dimension,
                        entry.x,
                        entry.y,
                        entry.z,
                        entry.customName,
                        entry.profession,
                        entry.level,
                        previous.updatedAt,
                        entry.trades
                ));
                version++;
                return;
            }
        }
        list.add(entry);
        version++;
    }

    public boolean remove(String worldKey, String uuid) {
        List<Entry> list = worlds.get(worldKey);
        if (list == null || uuid == null) {
            return false;
        }
        boolean removed = list.removeIf(entry -> uuid.equals(entry.uuid));
        if (list.isEmpty()) {
            worlds.remove(worldKey);
        }
        if (removed) {
            version++;
        }
        return removed;
    }

    public int removeAll(String worldKey, Set<String> uuids) {
        if (uuids == null || uuids.isEmpty()) {
            return 0;
        }
        int removed = 0;
        for (String uuid : uuids) {
            if (remove(worldKey, uuid)) {
                removed++;
            }
        }
        return removed;
    }

    public void clearWorld(String worldKey) {
        if (worlds.remove(worldKey) != null) {
            version++;
        }
    }

    public boolean save(Path path) {
        if (path == null) {
            return false;
        }
        if (!readable) {
            LOGGER.error("Refusing to overwrite unreadable villager file {}", path);
            return false;
        }
        Path temp = path.resolveSibling(path.getFileName().toString() + ".tmp");
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(temp, toJson());
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            LOGGER.error("Could not save {}", path, e);
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // The temp file is the only leftover. The villager file is unchanged.
            }
            return false;
        }
    }

    private static final class BestOffer {
        int bestCost = Integer.MAX_VALUE;
        int bestIndex;
        boolean pays = true;
    }

    public static List<WantedCheck> evaluateWanted(ProfessionPicks picks, List<Entry> entries, Function<String, String> tradeNameLookup) {
        List<WantedCheck> checks = new ArrayList<>();
        if (picks == null) {
            return checks;
        }
        Map<String, Map<String, Integer>> wantedByProfession = picks.professionsView();
        if (wantedByProfession.isEmpty()) {
            return checks;
        }
        Map<String, Map<String, BestOffer>> offerIndex = indexOffers(entries);
        for (Map.Entry<String, Map<String, Integer>> profession : wantedByProfession.entrySet()) {
            Map<String, Integer> trades = profession.getValue();
            if (trades == null || trades.isEmpty()) {
                continue;
            }
            Map<String, BestOffer> byTrade = offerIndex.get(profession.getKey());
            for (Map.Entry<String, Integer> trade : trades.entrySet()) {
                Integer targetValue = trade.getValue();
                if (targetValue == null || targetValue <= 0) {
                    continue;
                }
                int target = targetValue;
                String tradeId = trade.getKey();
                String name = tradeNameLookup == null ? null : tradeNameLookup.apply(tradeId);
                if (name == null || name.isBlank()) {
                    name = prettyTrade(tradeId);
                }
                BestOffer best = byTrade == null ? null : byTrade.get(tradeId);
                int bestCost;
                int bestIndex;
                WantedState state;
                if (best == null || best.bestIndex == 0) {
                    state = WantedState.MISSING;
                    bestCost = 0;
                    bestIndex = 0;
                } else {
                    bestCost = best.bestCost;
                    bestIndex = best.bestIndex;
                    if (best.pays && target != Integer.MAX_VALUE && bestCost > target) {
                        state = WantedState.OVER_CAP;
                    } else {
                        state = WantedState.LOCKED_IN;
                    }
                }
                checks.add(new WantedCheck(profession.getKey(), tradeId, name, target, state, bestCost, bestIndex));
            }
        }
        return checks;
    }

    private static Map<String, Map<String, BestOffer>> indexOffers(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, BestOffer>> indexByProfession = new HashMap<>();
        int index = 1;
        for (Entry entry : entries) {
            if (entry == null || entry.profession == null || entry.trades == null) {
                index++;
                continue;
            }
            Map<String, BestOffer> byTrade = indexByProfession.computeIfAbsent(entry.profession, key -> new HashMap<>());
            for (LockedOffer offer : entry.trades) {
                if (offer == null || offer.tradeId == null) {
                    continue;
                }
                int cost = offer.effectiveCost > 0 ? offer.effectiveCost : offer.emeraldCost;
                BestOffer best = byTrade.computeIfAbsent(offer.tradeId, key -> new BestOffer());
                if (!offer.paysEmeralds) {
                    best.pays = false;
                    best.bestCost = cost;
                    best.bestIndex = index;
                } else if (cost < best.bestCost) {
                    best.bestCost = cost;
                    best.bestIndex = index;
                }
            }
            index++;
        }
        return indexByProfession;
    }

    public static String prettyTrade(String tradeId) {
        if (tradeId == null || tradeId.isEmpty()) {
            return "";
        }
        int end = tradeId.length();
        while (end > 0 && tradeId.charAt(end - 1) == ':') {
            end--;
        }
        if (end == 0) {
            return words(tradeId, 0, tradeId.length());
        }
        int c1 = indexOfColon(tradeId, 0, end);
        if (c1 < 0) {
            return words(tradeId, 0, tradeId.length());
        }
        if (c1 == 7 && tradeId.regionMatches(0, "enchant", 0, 7)) {
            int parts = 2;
            int prevColon = c1;
            int lastColon = c1;
            int next = indexOfColon(tradeId, c1 + 1, end);
            while (next >= 0) {
                parts++;
                prevColon = lastColon;
                lastColon = next;
                next = indexOfColon(tradeId, next + 1, end);
            }
            if (parts >= 4) {
                int level = number(tradeId, lastColon + 1, end);
                StringBuilder builder = new StringBuilder(lastColon - prevColon + 8);
                appendWords(builder, tradeId, prevColon + 1, lastColon);
                if (level > 0) {
                    builder.append(' ').append(roman(level));
                }
                return builder.toString();
            }
        }
        int c2 = indexOfColon(tradeId, c1 + 1, end);
        int p1Start = c1 + 1;
        int p1End = c2 < 0 ? end : c2;
        if (c2 >= 0 && p1End - p1Start == 9 && tradeId.regionMatches(p1Start, "minecraft", 0, 9)) {
            int c3 = indexOfColon(tradeId, c2 + 1, end);
            return words(tradeId, c2 + 1, c3 < 0 ? end : c3);
        }
        return words(tradeId, p1Start, p1End);
    }

    private static int indexOfColon(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == ':') {
                return i;
            }
        }
        return -1;
    }

    public static String roman(int level) {
        if (level > 0 && level < ROMAN.length) {
            return ROMAN[level];
        }
        return Integer.toString(level);
    }

    public static String tierName(int level) {
        return switch (level) {
            case 2 -> "Apprentice";
            case 3 -> "Journeyman";
            case 4 -> "Expert";
            case 5 -> "Master";
            default -> "Novice";
        };
    }

    private static String words(String path, int start, int end) {
        StringBuilder builder = new StringBuilder(end - start);
        appendWords(builder, path, start, end);
        return builder.toString();
    }

    private static void appendWords(StringBuilder builder, String path, int start, int end) {
        int i = start;
        while (i < end) {
            while (i < end && (path.charAt(i) == '_' || path.charAt(i) == '-')) {
                i++;
            }
            if (i >= end) {
                break;
            }
            int tokenStart = i;
            while (i < end && path.charAt(i) != '_' && path.charAt(i) != '-') {
                i++;
            }
            int tokenEnd = i;
            int len = tokenEnd - tokenStart;
            if (builder.length() > 0) {
                builder.append(' ');
            }
            if ((len == 2 && path.regionMatches(tokenStart, "of", 0, 2))
                    || (len == 3 && path.regionMatches(tokenStart, "the", 0, 3))) {
                builder.append(path, tokenStart, tokenEnd);
            } else {
                builder.append(Character.toUpperCase(path.charAt(tokenStart)));
                for (int j = tokenStart + 1; j < tokenEnd; j++) {
                    char c = path.charAt(j);
                    builder.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : Character.toLowerCase(c));
                }
            }
        }
    }

    private static int number(String text, int start, int end) {
        try {
            return Integer.parseInt(text, start, end, 10);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Entry entry(JsonObject object) {
        List<LockedOffer> trades = new ArrayList<>();
        JsonElement tradesElement = object.get("trades");
        if (tradesElement != null && tradesElement.isJsonArray()) {
            for (JsonElement element : tradesElement.getAsJsonArray()) {
                if (element.isJsonObject()) {
                    trades.add(offer(element.getAsJsonObject()));
                }
            }
        }
        return new Entry(
                text(object, "uuid"),
                text(object, "dimension"),
                number(object, "x"),
                number(object, "y"),
                number(object, "z"),
                text(object, "customName"),
                text(object, "profession"),
                number(object, "level"),
                object.has("updatedAt") ? object.get("updatedAt").getAsLong() : 0L,
                List.copyOf(trades)
        );
    }

    private static LockedOffer offer(JsonObject object) {
        return new LockedOffer(
                text(object, "tradeId"),
                text(object, "displayName"),
                text(object, "enchantmentId"),
                number(object, "enchantmentLevel"),
                text(object, "itemId"),
                number(object, "itemCount"),
                number(object, "emeraldCost"),
                number(object, "effectiveCost"),
                object.has("paysEmeralds") && object.get("paysEmeralds").getAsBoolean()
        );
    }

    private static String text(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return "";
        }
        return element.getAsString();
    }

    private static int number(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return 0;
        }
        return element.getAsInt();
    }

    private String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        JsonObject worldsObject = new JsonObject();
        for (Map.Entry<String, List<Entry>> world : worlds.entrySet()) {
            JsonArray array = new JsonArray();
            for (Entry entry : world.getValue()) {
                array.add(entryJson(entry));
            }
            worldsObject.add(world.getKey(), array);
        }
        root.add("worlds", worldsObject);
        return new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n";
    }

    private static JsonObject entryJson(Entry entry) {
        JsonObject object = new JsonObject();
        object.addProperty("uuid", entry.uuid);
        object.addProperty("dimension", entry.dimension);
        object.addProperty("x", entry.x);
        object.addProperty("y", entry.y);
        object.addProperty("z", entry.z);
        object.addProperty("customName", entry.customName);
        object.addProperty("profession", entry.profession);
        object.addProperty("level", entry.level);
        object.addProperty("updatedAt", entry.updatedAt);
        JsonArray trades = new JsonArray();
        for (LockedOffer offer : entry.trades) {
            JsonObject trade = new JsonObject();
            trade.addProperty("tradeId", offer.tradeId);
            trade.addProperty("displayName", offer.displayName);
            trade.addProperty("enchantmentId", offer.enchantmentId);
            trade.addProperty("enchantmentLevel", offer.enchantmentLevel);
            trade.addProperty("itemId", offer.itemId);
            trade.addProperty("itemCount", offer.itemCount);
            trade.addProperty("emeraldCost", offer.emeraldCost);
            trade.addProperty("effectiveCost", offer.effectiveCost);
            trade.addProperty("paysEmeralds", offer.paysEmeralds);
            trades.add(trade);
        }
        object.add("trades", trades);
        return object;
    }
}
