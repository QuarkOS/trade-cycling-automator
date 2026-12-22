package dev.quarkos.villagerreroller.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VillagerRosterTest {
    @Test
    void roundTripKeepsTheFirstLockTime() throws Exception {
        Path dir = Files.createTempDirectory("villager-roster");
        Path file = dir.resolve(VillagerRosterFiles.FILE_NAME);
        VillagerRoster roster = new VillagerRoster();
        roster.upsert("local:New World", entry("aaa", "Mending", 5, 1000L, offer("enchant:minecraft:mending:1", "Mending I", 10)));
        roster.upsert("local:New World", entry("aaa", "Mending", 5, 9999L, offer("enchant:minecraft:mending:1", "Mending I", 12)));
        assertTrue(roster.save(file));

        VillagerRoster loaded = VillagerRoster.load(file);
        List<VillagerRoster.Entry> entries = loaded.entries("local:New World");
        assertEquals(1, entries.size());
        assertEquals(1000L, entries.get(0).updatedAt());
        assertEquals(12, entries.get(0).trades().get(0).effectiveCost());
        assertTrue(Files.readString(file).contains("\"version\": 1"));
    }

    @Test
    void wantedTradesMarkMissingOverCapAndLockedIn() {
        List<VillagerRoster.Entry> roster = List.of(
                entry("one", "", 5, 1L, offer("enchant:minecraft:mending:1", "Mending I", 10), sell("sell:minecraft:paper:24:1", "Paper")),
                entry("two", "", 2, 2L, offer("enchant:minecraft:silk_touch:1", "Silk Touch I", 16)),
                entry("three", "Farmer", 1, 3L, offer("buy:minecraft:bread:1:1", "Bread", 1))
        );
        ProfessionPicks picks = new ProfessionPicks();
        picks.replaceCatalog("minecraft:librarian",
                Set.of(
                        "enchant:minecraft:mending:1",
                        "enchant:minecraft:efficiency:5",
                        "enchant:minecraft:silk_touch:1",
                        "enchant:minecraft:protection:4",
                        "sell:minecraft:paper:24:1"),
                Map.of(
                        "enchant:minecraft:mending:1", 12,
                        "enchant:minecraft:efficiency:5", 20,
                        "enchant:minecraft:silk_touch:1", 10,
                        "enchant:minecraft:protection:4", Integer.MAX_VALUE,
                        "sell:minecraft:paper:24:1", Integer.MAX_VALUE));

        List<VillagerRoster.WantedCheck> checks = VillagerRoster.evaluateWanted(picks, roster, null);
        VillagerRoster.WantedCheck mending = find(checks, "enchant:minecraft:mending:1");
        VillagerRoster.WantedCheck efficiency = find(checks, "enchant:minecraft:efficiency:5");
        VillagerRoster.WantedCheck silk = find(checks, "enchant:minecraft:silk_touch:1");
        VillagerRoster.WantedCheck protection = find(checks, "enchant:minecraft:protection:4");
        assertEquals(VillagerRoster.WantedState.LOCKED_IN, mending.state());
        assertEquals(1, mending.bestVillagerIndex());
        assertEquals(VillagerRoster.WantedState.MISSING, efficiency.state());
        assertEquals(VillagerRoster.WantedState.OVER_CAP, silk.state());
        assertEquals(16, silk.bestCost());
        assertEquals(2, silk.bestVillagerIndex());
        assertEquals(VillagerRoster.WantedState.MISSING, protection.state());
        VillagerRoster.WantedCheck paper = find(checks, "sell:minecraft:paper:24:1");
        assertEquals(VillagerRoster.WantedState.LOCKED_IN, paper.state());
        assertEquals("Efficiency V", VillagerRoster.prettyTrade("enchant:minecraft:efficiency:5"));
    }

    @Test
    void unreadableFileIsNotOverwritten() throws Exception {
        Path dir = Files.createTempDirectory("villager-roster-bad");
        Path file = dir.resolve(VillagerRosterFiles.FILE_NAME);
        Files.writeString(file, "{not json");
        VillagerRoster loaded = VillagerRoster.load(file);
        assertFalse(loaded.readable());
        assertFalse(loaded.save(file));
        assertEquals("{not json", Files.readString(file));
    }

    @Test
    void evaluateWantedPreservesOrderingAndTieBreakingAcrossProfessions() {
        List<VillagerRoster.Entry> roster = List.of(
                entryWithProfession("v1", "minecraft:farmer", 1, 1L, offer("buy:minecraft:bread:1:1", "Bread", 4)),
                entryWithProfession("v2", "minecraft:librarian", 1, 2L, offer("enchant:minecraft:mending:1", "Mending I", 14)),
                entryWithProfession("v3", "minecraft:librarian", 1, 3L, offer("enchant:minecraft:mending:1", "Mending I", 14)),
                entryWithProfession("v4", "minecraft:librarian", 1, 4L, offer("enchant:minecraft:mending:1", "Mending I", 12)),
                entryWithProfession("v5", "minecraft:librarian", 1, 5L, offer("enchant:minecraft:mending:1", "Mending I", 12)),
                entryWithProfession("v6", "minecraft:farmer", 1, 6L, offer("buy:minecraft:bread:1:1", "Bread", 4))
        );
        ProfessionPicks picks = new ProfessionPicks();
        Map<String, Integer> libSelected = new LinkedHashMap<>();
        libSelected.put("enchant:minecraft:mending:1", 12);
        libSelected.put("enchant:minecraft:unbreaking:3", Integer.MAX_VALUE);
        picks.replaceCatalog("minecraft:librarian", new LinkedHashSet<>(libSelected.keySet()), libSelected);

        Map<String, Integer> farmerSelected = new LinkedHashMap<>();
        farmerSelected.put("buy:minecraft:bread:1:1", 3);
        picks.replaceCatalog("minecraft:farmer", new LinkedHashSet<>(farmerSelected.keySet()), farmerSelected);

        List<VillagerRoster.WantedCheck> checks = VillagerRoster.evaluateWanted(picks, roster, null);
        assertEquals(3, checks.size());
        assertEquals("minecraft:librarian", checks.get(0).profession());
        assertEquals("enchant:minecraft:mending:1", checks.get(0).tradeId());
        assertEquals(VillagerRoster.WantedState.LOCKED_IN, checks.get(0).state());
        assertEquals(12, checks.get(0).bestCost());
        assertEquals(4, checks.get(0).bestVillagerIndex());

        assertEquals("minecraft:librarian", checks.get(1).profession());
        assertEquals("enchant:minecraft:unbreaking:3", checks.get(1).tradeId());
        assertEquals(VillagerRoster.WantedState.MISSING, checks.get(1).state());
        assertEquals(0, checks.get(1).bestCost());
        assertEquals(0, checks.get(1).bestVillagerIndex());

        assertEquals("minecraft:farmer", checks.get(2).profession());
        assertEquals("buy:minecraft:bread:1:1", checks.get(2).tradeId());
        assertEquals(VillagerRoster.WantedState.OVER_CAP, checks.get(2).state());
        assertEquals(4, checks.get(2).bestCost());
        assertEquals(1, checks.get(2).bestVillagerIndex());
    }

    @Test
    void evaluateWantedPreservesNonEmeraldPrecedenceAndMaxValueTargets() {
        List<VillagerRoster.Entry> roster = List.of(
                entry("v1", "", 1, 1L,
                        offer("sell:minecraft:paper:24:1", "Paper", 5),
                        offer("enchant:minecraft:fortune:3", "Fortune III", 45)),
                entry("v2", "", 1, 2L,
                        new VillagerRoster.LockedOffer("sell:minecraft:paper:24:1", "Paper", "", 0, "minecraft:paper", 24, 24, 24, false)),
                entry("v3", "", 1, 3L,
                        new VillagerRoster.LockedOffer("sell:minecraft:paper:24:1", "Paper", "", 0, "minecraft:paper", 24, 30, 30, false)),
                entry("v4", "", 1, 4L,
                        offer("sell:minecraft:paper:24:1", "Paper", 15))
        );
        ProfessionPicks picks = new ProfessionPicks();
        Map<String, Integer> selected = new LinkedHashMap<>();
        selected.put("sell:minecraft:paper:24:1", 2);
        selected.put("enchant:minecraft:fortune:3", Integer.MAX_VALUE);
        picks.replaceCatalog("minecraft:librarian", new LinkedHashSet<>(selected.keySet()), selected);

        List<VillagerRoster.WantedCheck> checks = VillagerRoster.evaluateWanted(picks, roster, null);
        VillagerRoster.WantedCheck paper = find(checks, "sell:minecraft:paper:24:1");
        assertEquals(VillagerRoster.WantedState.LOCKED_IN, paper.state());
        assertEquals(15, paper.bestCost());
        assertEquals(4, paper.bestVillagerIndex());

        VillagerRoster.WantedCheck fortune = find(checks, "enchant:minecraft:fortune:3");
        assertEquals(VillagerRoster.WantedState.LOCKED_IN, fortune.state());
        assertEquals(45, fortune.bestCost());
        assertEquals(1, fortune.bestVillagerIndex());
    }

    @Test
    void evaluateWantedGuardsAgainstNulls() {
        List<VillagerRoster.LockedOffer> offersWithNull = Arrays.asList(
                null,
                new VillagerRoster.LockedOffer(null, "NoId", "", 0, "minecraft:emerald", 1, 5, 5, true),
                offer("enchant:minecraft:mending:1", "Mending I", 10)
        );
        List<VillagerRoster.Entry> roster = Arrays.asList(
                null,
                new VillagerRoster.Entry("null-prof", "minecraft:overworld", 0, 64, 0, "", null, 1, 1L, List.of()),
                new VillagerRoster.Entry("null-trades", "minecraft:overworld", 0, 64, 0, "", "minecraft:librarian", 1, 2L, null),
                new VillagerRoster.Entry("valid", "minecraft:overworld", 0, 64, 0, "", "minecraft:librarian", 1, 3L, offersWithNull)
        );
        ProfessionPicks picks = new ProfessionPicks();
        picks.replaceCatalog("minecraft:librarian", Set.of("enchant:minecraft:mending:1"), Map.of("enchant:minecraft:mending:1", 12));

        List<VillagerRoster.WantedCheck> checks = VillagerRoster.evaluateWanted(picks, roster, null);
        assertEquals(1, checks.size());
        assertEquals(VillagerRoster.WantedState.LOCKED_IN, checks.get(0).state());
        assertEquals(10, checks.get(0).bestCost());
        assertEquals(4, checks.get(0).bestVillagerIndex());
        assertTrue(VillagerRoster.evaluateWanted(picks, null, null).get(0).state() == VillagerRoster.WantedState.MISSING);
        assertTrue(VillagerRoster.evaluateWanted(null, roster, null).isEmpty());
    }

    @Test
    void prettyTradeHandlesEdgeCases() {
        assertEquals("", VillagerRoster.prettyTrade(null));
        assertEquals("", VillagerRoster.prettyTrade(""));
        assertEquals("Efficiency V", VillagerRoster.prettyTrade("enchant:minecraft:efficiency:5"));
        assertEquals("Bane of Arthropods V", VillagerRoster.prettyTrade("enchant:minecraft:bane_of_arthropods:5"));
        assertEquals("Mending", VillagerRoster.prettyTrade("enchant:minecraft:mending:0"));
        assertEquals("Mending", VillagerRoster.prettyTrade("enchant:minecraft:mending:bad"));
        assertEquals("Frost Walker II", VillagerRoster.prettyTrade("enchant:mod:extra:frost_walker:2"));
        assertEquals("Mending", VillagerRoster.prettyTrade("enchant:minecraft:mending"));
        assertEquals("Heart of the Sea", VillagerRoster.prettyTrade("item:minecraft:heart_of_the_sea"));
        assertEquals("Dark Oak Planks", VillagerRoster.prettyTrade("buy:minecraft:dark-oak_planks:4:1"));
        assertEquals("Modid", VillagerRoster.prettyTrade("item:modid:custom_thing"));
        assertEquals("Single Word", VillagerRoster.prettyTrade("single_word"));
        assertEquals("Of The End", VillagerRoster.prettyTrade("item:minecraft:OF_THE_END"));
        assertEquals("Mending I", VillagerRoster.prettyTrade("enchant:minecraft:mending:1:"));
        assertEquals(":::", VillagerRoster.prettyTrade(":::"));
        assertEquals("Foo:", VillagerRoster.prettyTrade("foo:"));
    }

    @Test
    void versionIncrementsMonotonicallyOnMutations() {
        VillagerRoster roster = new VillagerRoster();
        assertEquals(0L, roster.version());

        // Invalid upserts do not bump version
        roster.upsert(null, entry("a", "", 1, 1L));
        roster.upsert("", entry("a", "", 1, 1L));
        roster.upsert("w", null);
        assertEquals(0L, roster.version());

        roster.upsert("w", entry("a", "", 1, 1L, offer("enchant:minecraft:mending:1", "Mending I", 10)));
        long v1 = roster.version();
        assertTrue(v1 > 0L);

        // Replacing existing villager bumps version
        roster.upsert("w", entry("a", "", 2, 2L, offer("enchant:minecraft:mending:1", "Mending I", 9)));
        long v2 = roster.version();
        assertTrue(v2 > v1);

        // Missing remove does not bump version
        assertFalse(roster.remove("w", "missing"));
        assertEquals(v2, roster.version());

        // Existing remove bumps version
        assertTrue(roster.remove("w", "a"));
        long v3 = roster.version();
        assertTrue(v3 > v2);

        roster.upsert("w", entry("b", "", 1, 3L));
        roster.upsert("w", entry("c", "", 1, 4L));
        long v4 = roster.version();
        assertEquals(0, roster.removeAll("w", Set.of("nonexistent")));
        assertEquals(v4, roster.version());
        assertEquals(2, roster.removeAll("w", Set.of("b", "c")));
        long v5 = roster.version();
        assertTrue(v5 > v4);

        // Clearing non-existent world does not bump version
        roster.clearWorld("w");
        assertEquals(v5, roster.version());

        roster.upsert("w", entry("d", "", 1, 5L));
        long v6 = roster.version();
        roster.clearWorld("w");
        assertTrue(roster.version() > v6);
    }

    @Test
    void evaluateWantedMatchesReferenceScanOnLargeSyntheticRoster() {
        int villagers = 500;
        int tradesPerVillager = 6;
        int wantedCount = 200;

        Set<String> libCatalog = new LinkedHashSet<>();
        Map<String, Integer> libSelected = new LinkedHashMap<>();
        Set<String> farmerCatalog = new LinkedHashSet<>();
        Map<String, Integer> farmerSelected = new LinkedHashMap<>();

        List<String> tradeIds = new ArrayList<>(wantedCount);
        for (int w = 0; w < wantedCount; w++) {
            String id = (w % 3 == 0)
                    ? "enchant:minecraft:synthetic_enchant_" + w + ":" + ((w % 5) + 1)
                    : (w % 3 == 1)
                    ? "buy:minecraft:synthetic_item_" + w + ":1:" + (5 + (w % 40))
                    : "sell:minecraft:synthetic_crop_" + w + ":24:1";
            tradeIds.add(id);
            int target = (w % 17 == 0) ? Integer.MAX_VALUE : (10 + (w % 25));
            if (w % 5 == 0) {
                farmerCatalog.add(id);
                farmerSelected.put(id, target);
            } else {
                libCatalog.add(id);
                libSelected.put(id, target);
            }
        }

        ProfessionPicks picks = new ProfessionPicks();
        picks.replaceCatalog("minecraft:librarian", libCatalog, libSelected);
        picks.replaceCatalog("minecraft:farmer", farmerCatalog, farmerSelected);

        List<VillagerRoster.Entry> roster = new ArrayList<>(villagers);
        for (int v = 0; v < villagers; v++) {
            String profession = (v % 5 == 0) ? "minecraft:farmer" : "minecraft:librarian";
            List<VillagerRoster.LockedOffer> offers = new ArrayList<>(tradesPerVillager);
            for (int t = 0; t < tradesPerVillager; t++) {
                int idx = (v * tradesPerVillager + t) % (wantedCount - 10); // leave 10 wanted trades missing
                String tradeId = tradeIds.get(idx);
                boolean pays = (idx % 3 != 2) || (v % 7 == 0);
                int cost = 8 + ((v * 3 + t * 5) % 35);
                offers.add(new VillagerRoster.LockedOffer(
                        tradeId, "Offer " + t, "", 0, "minecraft:emerald", 1, cost, cost, pays));
            }
            roster.add(new VillagerRoster.Entry(
                    "v-" + v, "minecraft:overworld", v, 64, 0, "", profession, 5, v + 1L, List.copyOf(offers)));
        }

        List<VillagerRoster.WantedCheck> actual = VillagerRoster.evaluateWanted(picks, roster, null);
        List<VillagerRoster.WantedCheck> expected = referenceEvaluateWanted(picks, roster);
        assertEquals(expected, actual);
    }

    private static List<VillagerRoster.WantedCheck> referenceEvaluateWanted(
            ProfessionPicks picks, List<VillagerRoster.Entry> entries) {
        List<VillagerRoster.WantedCheck> checks = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> profession : picks.professionsView().entrySet()) {
            for (Map.Entry<String, Integer> trade : profession.getValue().entrySet()) {
                int target = trade.getValue();
                if (target <= 0) {
                    continue;
                }
                String name = VillagerRoster.prettyTrade(trade.getKey());
                int bestCost = Integer.MAX_VALUE;
                int bestIndex = 0;
                boolean pays = true;
                int index = 1;
                for (VillagerRoster.Entry entry : entries) {
                    if (!profession.getKey().equals(entry.profession())) {
                        index++;
                        continue;
                    }
                    for (VillagerRoster.LockedOffer offer : entry.trades()) {
                        if (!trade.getKey().equals(offer.tradeId())) {
                            continue;
                        }
                        int cost = offer.effectiveCost() > 0 ? offer.effectiveCost() : offer.emeraldCost();
                        if (!offer.paysEmeralds()) {
                            pays = false;
                            bestCost = cost;
                            bestIndex = index;
                        } else if (cost < bestCost) {
                            bestCost = cost;
                            bestIndex = index;
                        }
                    }
                    index++;
                }
                VillagerRoster.WantedState state;
                if (bestIndex == 0) {
                    state = VillagerRoster.WantedState.MISSING;
                    bestCost = 0;
                } else if (pays && target != Integer.MAX_VALUE && bestCost > target) {
                    state = VillagerRoster.WantedState.OVER_CAP;
                } else {
                    state = VillagerRoster.WantedState.LOCKED_IN;
                }
                checks.add(new VillagerRoster.WantedCheck(
                        profession.getKey(), trade.getKey(), name, target, state, bestCost, bestIndex));
            }
        }
        return checks;
    }

    private static VillagerRoster.WantedCheck find(List<VillagerRoster.WantedCheck> checks, String id) {
        return checks.stream().filter(check -> id.equals(check.tradeId())).findFirst().orElseThrow();
    }

    private static VillagerRoster.Entry entry(String uuid, String name, int level, long updated, VillagerRoster.LockedOffer... offers) {
        return new VillagerRoster.Entry(uuid, "minecraft:overworld", 1, 64, 1, name, "minecraft:librarian", level, updated, List.of(offers));
    }

    private static VillagerRoster.Entry entryWithProfession(String uuid, String profession, int level, long updated, VillagerRoster.LockedOffer... offers) {
        return new VillagerRoster.Entry(uuid, "minecraft:overworld", 1, 64, 1, "", profession, level, updated, List.of(offers));
    }

    private static VillagerRoster.LockedOffer offer(String id, String name, int cost) {
        return new VillagerRoster.LockedOffer(id, name, "", 0, "minecraft:emerald", 1, cost, cost, true);
    }

    private static VillagerRoster.LockedOffer sell(String id, String name) {
        return new VillagerRoster.LockedOffer(id, name, "", 0, "minecraft:paper", 24, 1, 1, false);
    }
}
