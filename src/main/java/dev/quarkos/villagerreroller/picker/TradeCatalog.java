package dev.quarkos.villagerreroller.picker;

import dev.quarkos.villagerreroller.client.McBridge;
import dev.quarkos.villagerreroller.odds.VanillaRoll;
import net.minecraft.client.Minecraft;
//? if <1.19.3 {
/*import net.minecraft.core.Registry;
*///?}
//? if >=1.19.3 && <1.21.5 {
/*import net.minecraft.core.registries.BuiltInRegistries;
*///?}
//? if >=26.1 {
/*import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
*///?}
import net.minecraft.locale.Language;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.npc.villager.Villager;
//? if >=1.20.2 {
import net.minecraft.world.flag.FeatureFlags;
//?}
import net.minecraft.world.level.Level;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Expands the vanilla trades for one profession level into picker rows.
 * 1.21.x reads the listing table. 26.x reads the trade-set registry.
 */
public final class TradeCatalog {
    private static final TradeCatalogCache CACHE = new TradeCatalogCache();

    private TradeCatalog() {
    }

    public static void clearCache() {
        CACHE.clear();
    }

    public static List<TradeEntry> list(Level level, Villager villager, int villagerLevel) {
        if (level == null || villager == null) {
            return List.of();
        }
        int tier = TradeCatalogCache.clampTier(villagerLevel);
        TradeCatalogCache.TierKey key = new TradeCatalogCache.TierKey(
                McBridge.professionId(villager),
                villagerTypeId(villager),
                false,
                tier
        );
        return cachedTier(level, key, () -> {
            //? if >=26.3 {
            /*return RegistryTrades26_3.list(level, villager, tier);
            *///?} else {
            //? if >=26.1 {
            /*return RegistryTrades.list(level, villager, tier);
            *///?} else {
            return ListingTrades.list(level, villager, tier);
            //?}
            //?}
        });
    }

    /** The first appearance of each trade, plus the actual listings used for novice odds. */
    static BrowserCatalog browse(Level level, Identifier profession, Villager villager) {
        if (level == null || profession == null) {
            return new BrowserCatalog(Map.of(), List.of(), new int[0], false);
        }
        Map<String, Offer> entries = new LinkedHashMap<>();
        List<TradeEntry> novice = List.of();
        //? if >=26.1 {
        /*var key = ResourceKey.create(Registries.VILLAGER_PROFESSION, profession);
        *///?}
        String professionId = profession.toString();
        String villagerType = villager == null ? "" : villagerTypeId(villager);
        boolean allTypes = villager == null;
        for (int tier = 1; tier <= 5; tier++) {
            final int currentTier = tier;
            //? if >=26.3 {
            /*TradeCatalogCache.TierKey cacheKey = new TradeCatalogCache.TierKey(professionId, villagerType, allTypes, currentTier);
            List<TradeEntry> tierEntries = cachedTier(level, cacheKey,
                    () -> RegistryTrades26_3.list(level, key, currentTier, villager));
            *///?} elif >=26.1 {
            /*TradeCatalogCache.TierKey cacheKey = new TradeCatalogCache.TierKey(professionId, villagerType, allTypes, currentTier);
            List<TradeEntry> tierEntries = cachedTier(level, cacheKey,
                    () -> RegistryTrades.list(level, key, currentTier, villager));
            *///?} else {
            List<TradeEntry> tierEntries = villager == null
                    ? cachedTier(level, new TradeCatalogCache.TierKey(professionId, "", true, currentTier),
                            () -> ListingTrades.browse(level, profession, currentTier))
                    : list(level, villager, currentTier);
            //?}
            if (tier == 1) {
                novice = tierEntries;
            }
            for (TradeEntry entry : tierEntries) {
                entries.putIfAbsent(entry.id, new Offer(entry, new RerollTargets.Offer(
                        RerollEligibility.of(tier), entry.emeraldMin, entry.emeraldMax, entry.paysEmeralds)));
            }
        }
        //? if >=26.3 {
        /*return new BrowserCatalog(entries, novice, RegistryTrades26_3.offerCounts(level, key, 1),
                RegistryTrades26_3.allowDuplicates(level, key, 1));
        *///?} elif >=26.1 {
        /*return new BrowserCatalog(entries, novice, RegistryTrades.offerCounts(level, key, 1),
                RegistryTrades.allowDuplicates(level, key, 1));
        *///?} else {
        return new BrowserCatalog(entries, novice, new int[]{VanillaRoll.OFFERS_PER_LEVEL}, false);
        //?}
    }

    private static List<TradeEntry> cachedTier(Level level, TradeCatalogCache.TierKey key, Supplier<List<TradeEntry>> loader) {
        return CACHE.getOrCompute(
                level,
                registryScope(level),
                Language.getInstance(),
                activeLanguageCode(),
                tradeRebalanceEnabled(level),
                key,
                loader
        );
    }

    private static Object registryScope(Level level) {
        //? if >=26.1 {
        /*return ClientTradeRegistries.get(level);
        *///?} elif >=1.19.3 {
        return level.registryAccess();
        //?} else {
        /*return null;
        *///?}
    }

    private static boolean tradeRebalanceEnabled(Level level) {
        //? if >=1.20.2 {
        return level.enabledFeatures().contains(FeatureFlags.TRADE_REBALANCE);
        //?} else {
        /*return false;
        *///?}
    }

    private static String activeLanguageCode() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.getLanguageManager() == null) {
            return "";
        }
        //? if <1.19.4 {
        /*var selected = client.getLanguageManager().getSelected();
        return selected == null ? "" : selected.getCode();
        *///?} else {
        String selected = client.getLanguageManager().getSelected();
        return selected == null ? "" : selected;
        //?}
    }

    private static String villagerTypeId(Villager villager) {
        //? if <1.19.3 {
        /*Identifier id = Registry.VILLAGER_TYPE.getKey(villager.getVillagerData().getType());
        return id == null ? "unknown" : id.toString();
        *///?}
        //? if >=1.19.3 && <1.21.5 {
        /*Identifier id = BuiltInRegistries.VILLAGER_TYPE.getKey(villager.getVillagerData().getType());
        return id == null ? "unknown" : id.toString();
        *///?}
        //? if >=1.21.5 {
        return villager.getVillagerData().type().unwrapKey().map(key -> key.identifier().toString()).orElse("unknown");
        //?}
    }

    record Offer(TradeEntry entry, RerollTargets.Offer rule) {
        RerollEligibility eligibility() {
            return rule.eligibility();
        }
    }

    record BrowserCatalog(Map<String, Offer> offers, List<TradeEntry> novice, int[] offerCounts, boolean allowDuplicates) {
        BrowserCatalog {
            offers = Collections.unmodifiableMap(offers);
        }

        Map<String, Integer> targets(Map<String, Integer> saved) {
            return RerollTargets.resolve(saved, id -> {
                Offer offer = offers.get(id);
                return offer == null ? null : offer.rule();
            });
        }
    }
}
