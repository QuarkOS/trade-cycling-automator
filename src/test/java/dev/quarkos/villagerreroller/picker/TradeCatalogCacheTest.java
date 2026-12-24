package dev.quarkos.villagerreroller.picker;

import dev.quarkos.villagerreroller.odds.TradeOdds;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

//? if >=1.21 {
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import java.util.Optional;
//?}

import static org.junit.jupiter.api.Assertions.*;

class TradeCatalogCacheTest {

    @Test
    void reusesCachedImmutableListForIdenticalScopeAndKey() {
        TradeCatalogCache cache = new TradeCatalogCache();
        Object level = new Object();
        Object registry = new Object();
        Object language = new Object();
        var key = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 1);
        AtomicInteger loads = new AtomicInteger();

        List<TradeEntry> first = cache.getOrCompute(level, registry, language, "en_us", false, key, () -> {
            loads.incrementAndGet();
            return List.of(dummy("enchant:minecraft:mending:1", "Mending"));
        });
        List<TradeEntry> second = cache.getOrCompute(level, registry, language, "en_us", false, key, () -> {
            loads.incrementAndGet();
            return List.of(dummy("enchant:minecraft:mending:1", "Mending"));
        });

        assertSame(first, second);
        assertEquals(1, loads.get());
        assertEquals(1, cache.size());
        assertThrows(UnsupportedOperationException.class,
                () -> first.add(dummy("buy:minecraft:lantern:1:1", "Lantern")));
    }

    @Test
    void invalidatesOnLevelRegistryLanguageRebalanceAndClear() {
        TradeCatalogCache cache = new TradeCatalogCache();
        Object levelA = new Object();
        Object levelB = new Object();
        Object registryA = new Object();
        Object registryB = new Object();
        Object languageA = new Object();
        Object languageB = new Object();
        var key = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 1);
        AtomicInteger loads = new AtomicInteger();

        List<TradeEntry> base = cache.getOrCompute(levelA, registryA, languageA, "en_us", false, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "English")));
        assertEquals(1, loads.get());

        // Changing language code invalidates
        List<TradeEntry> german = cache.getOrCompute(levelA, registryA, languageA, "de_de", false, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "Deutsch")));
        assertEquals(2, loads.get());
        assertNotSame(base, german);
        assertEquals("Deutsch", german.get(0).name);

        // Changing language instance (e.g., resource pack reload) invalidates
        cache.getOrCompute(levelA, registryA, languageB, "de_de", false, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "Reloaded")));
        assertEquals(3, loads.get());

        // Toggling trade rebalance invalidates
        cache.getOrCompute(levelA, registryA, languageB, "de_de", true, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "Rebalance")));
        assertEquals(4, loads.get());

        // Switching registry access (e.g., datapack reload) invalidates
        cache.getOrCompute(levelA, registryB, languageB, "de_de", true, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "NewRegistry")));
        assertEquals(5, loads.get());

        // Switching level (e.g., world or server change) invalidates
        cache.getOrCompute(levelB, registryB, languageB, "de_de", true, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "NewLevel")));
        assertEquals(6, loads.get());

        // Explicit clear invalidates
        cache.clear();
        assertEquals(0, cache.size());
        cache.getOrCompute(levelB, registryB, languageB, "de_de", true, key,
                () -> List.of(dummy("id:" + loads.incrementAndGet(), "AfterClear")));
        assertEquals(7, loads.get());
    }

    @Test
    void clampsTiersAndSeparatesVillagerTypesFromAllTypes() {
        TradeCatalogCache cache = new TradeCatalogCache();
        Object level = new Object();
        Object registry = new Object();
        Object language = new Object();
        AtomicInteger loads = new AtomicInteger();

        var clampedLow = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 0);
        var tierOne = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 1);
        var clampedHigh = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 99);
        var tierFive = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 5);
        var swampTierOne = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:swamp", false, 1);
        var allTypesTierOne = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:swamp", true, 1);

        List<TradeEntry> a = cache.getOrCompute(level, registry, language, "en_us", false, clampedLow,
                () -> List.of(dummy("t" + loads.incrementAndGet(), "T1")));
        List<TradeEntry> b = cache.getOrCompute(level, registry, language, "en_us", false, tierOne,
                () -> List.of(dummy("t" + loads.incrementAndGet(), "T1-dup")));
        assertSame(a, b);
        assertEquals(1, loads.get());

        List<TradeEntry> c = cache.getOrCompute(level, registry, language, "en_us", false, clampedHigh,
                () -> List.of(dummy("t" + loads.incrementAndGet(), "T5")));
        List<TradeEntry> d = cache.getOrCompute(level, registry, language, "en_us", false, tierFive,
                () -> List.of(dummy("t" + loads.incrementAndGet(), "T5-dup")));
        assertSame(c, d);
        assertEquals(2, loads.get());

        cache.getOrCompute(level, registry, language, "en_us", false, swampTierOne,
                () -> List.of(dummy("t" + loads.incrementAndGet(), "Swamp")));
        cache.getOrCompute(level, registry, language, "en_us", false, allTypesTierOne,
                () -> List.of(dummy("t" + loads.incrementAndGet(), "AllTypes")));
        assertEquals(4, loads.get());
        assertEquals(4, cache.size());
    }

    @Test
    void doesNotRetainStrongReferencesToUnloadedLevelOrRegistry() {
        TradeCatalogCache cache = new TradeCatalogCache();
        Object level = new Object();
        Object registry = new Object();
        Object language = new Object();
        WeakReference<Object> levelWeak = new WeakReference<>(level);
        WeakReference<Object> registryWeak = new WeakReference<>(registry);
        var key = new TradeCatalogCache.TierKey("minecraft:librarian", "minecraft:plains", false, 1);

        cache.getOrCompute(level, registry, language, "en_us", false, key,
                () -> List.of(dummy("enchant:minecraft:mending:1", "Mending")));
        level = null;
        registry = null;

        for (int i = 0; i < 20 && (levelWeak.get() != null || registryWeak.get() != null); i++) {
            System.gc();
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        assertNull(levelWeak.get(), "cache must not strongly retain unloaded Level");
        assertNull(registryWeak.get(), "cache must not strongly retain unloaded RegistryAccess");
    }

    @Test
    void deduplicatesMultiTierCatalogPreservingFirstAppearanceOrder() {
        AtomicInteger mendingChecks = new AtomicInteger();
        AtomicInteger unbreakingChecks = new AtomicInteger();

        TradeEntry tier1Mending = counting("enchant:minecraft:mending:1", "Mending (T1)", mendingChecks);
        TradeEntry tier1Paper = dummy("sell:minecraft:paper:24:1", "Paper");
        TradeEntry tier2Mending = counting("enchant:minecraft:mending:1", "Mending (T2)", mendingChecks);
        TradeEntry tier2Lantern = dummy("buy:minecraft:lantern:1:1", "Lantern");
        TradeEntry tier3Mending = counting("enchant:minecraft:mending:1", "Mending (T3)", mendingChecks);
        TradeEntry tier3Unbreaking = counting("enchant:minecraft:unbreaking:3", "Unbreaking III", unbreakingChecks);
        TradeEntry tier4Mending = counting("enchant:minecraft:mending:1", "Mending (T4)", mendingChecks);
        TradeEntry tier4Unbreaking = counting("enchant:minecraft:unbreaking:3", "Unbreaking III (T4)", unbreakingChecks);

        List<List<TradeEntry>> tiers = List.of(
                List.of(tier1Paper, tier1Mending),
                List.of(tier2Lantern, tier2Mending),
                List.of(tier3Mending, tier3Unbreaking),
                List.of(tier4Mending, tier4Unbreaking)
        );

        List<TradeEntry> merged = VillagerRosterClient.deduplicateCatalog(4, tier -> tiers.get(tier - 1));
        assertEquals(List.of(
                "sell:minecraft:paper:24:1",
                "enchant:minecraft:mending:1",
                "buy:minecraft:lantern:1:1",
                "enchant:minecraft:unbreaking:3"
        ), merged.stream().map(e -> e.id).toList());
        assertSame(tier1Mending, merged.get(1), "first appearance from tier 1 must win");
        assertSame(tier3Unbreaking, merged.get(3), "first appearance from tier 3 must win");

        for (TradeEntry entry : merged) {
            entry.identifies(null);
        }
        // Directly invoke matcher check on non-null sentinel via identifies is guarded by offer != null,
        // so verify unique ID count guarantees each unique trade ID appears at most once.
        assertEquals(4, merged.size());
    }

    @Test
    void deduplicateCatalogClampsOutOfRangeTraderLevels() {
        List<Integer> largeTiers = new ArrayList<>();
        VillagerRosterClient.deduplicateCatalog(100_000, tier -> {
            assertTrue(largeTiers.size() < 5, "must not exceed 5 tiers for large traderLevel");
            largeTiers.add(tier);
            return List.of(dummy("tier:" + tier, "Tier " + tier));
        });
        assertEquals(List.of(1, 2, 3, 4, 5), largeTiers);

        List<Integer> maxIntTiers = new ArrayList<>();
        List<TradeEntry> maxIntResult = VillagerRosterClient.deduplicateCatalog(Integer.MAX_VALUE, tier -> {
            assertTrue(maxIntTiers.size() < 5, "must not overflow or exceed 5 tiers for Integer.MAX_VALUE");
            maxIntTiers.add(tier);
            return List.of(dummy("tier:" + tier, "Tier " + tier));
        });
        assertEquals(List.of(1, 2, 3, 4, 5), maxIntTiers);
        assertEquals(5, maxIntResult.size());

        List<Integer> zeroTiers = new ArrayList<>();
        VillagerRosterClient.deduplicateCatalog(0, tier -> {
            zeroTiers.add(tier);
            return List.of(dummy("tier:" + tier, "Tier " + tier));
        });
        assertEquals(List.of(1), zeroTiers);

        List<Integer> minIntTiers = new ArrayList<>();
        VillagerRosterClient.deduplicateCatalog(Integer.MIN_VALUE, tier -> {
            minIntTiers.add(tier);
            return List.of(dummy("tier:" + tier, "Tier " + tier));
        });
        assertEquals(List.of(1), minIntTiers);
    }

    //? if >=1.21 && <26.1 {
    @Test
    void bookMatcherUsesDirectEnchantmentLevelLookup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        HolderOwner<Enchantment> owner = new HolderOwner<>() {};
        Holder.Reference<Enchantment> mending = Holder.Reference.createStandAlone(
                owner, ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse("minecraft:mending")));
        Holder.Reference<Enchantment> unbreaking = Holder.Reference.createStandAlone(
                owner, ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse("minecraft:unbreaking")));

        TradeEntry mendingOne = TradeEntry.book(
                mending, 1, new ItemStack(Items.ENCHANTED_BOOK), "Mending", false, 10, 38,
                TradeOdds.Roll.fixed("mending"));
        TradeEntry unbreakingThree = TradeEntry.book(
                unbreaking, 3, new ItemStack(Items.ENCHANTED_BOOK), "Unbreaking III", false, 11, 45,
                TradeOdds.Roll.fixed("unbreaking"));

        MerchantOffer mendingOffer = bookOffer(mending, 1, 14, false);
        MerchantOffer unbreakingTwoOffer = bookOffer(unbreaking, 2, 12, false);
        MerchantOffer unbreakingThreeOffer = bookOffer(unbreaking, 3, 20, false);
        MerchantOffer soldOutOffer = bookOffer(mending, 1, 10, true);
        MerchantOffer nonBookOffer = new MerchantOffer(
                new ItemCost(Items.EMERALD, 1), Optional.empty(), new ItemStack(Items.LANTERN), 0, 12, 1, 0.05F);

        assertTrue(mendingOne.matches(mendingOffer, 14));
        assertTrue(mendingOne.matches(mendingOffer, TradeSession.ANY_PRICE));
        assertFalse(mendingOne.matches(mendingOffer, 13), "price above ceiling must not match");
        assertFalse(mendingOne.matches(unbreakingThreeOffer, TradeSession.ANY_PRICE));
        assertFalse(mendingOne.matches(nonBookOffer, TradeSession.ANY_PRICE));
        assertFalse(mendingOne.matches(soldOutOffer, TradeSession.ANY_PRICE), "sold-out offer must not match");
        assertTrue(mendingOne.identifies(soldOutOffer), "identifies includes sold-out offers");

        assertTrue(unbreakingThree.matches(unbreakingThreeOffer, 20));
        assertFalse(unbreakingThree.matches(unbreakingTwoOffer, TradeSession.ANY_PRICE), "wrong level must not match");
    }

    private static MerchantOffer bookOffer(Holder<Enchantment> enchantment, int level, int emeralds, boolean soldOut) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        mutable.set(enchantment, level);
        book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
        return new MerchantOffer(
                new ItemCost(Items.EMERALD, emeralds),
                Optional.empty(),
                book,
                soldOut ? 12 : 0,
                12,
                1,
                0.05F
        );
    }
    //?}
    //? if >=26.1 {
    /*@Test
    void directItemEnchantmentsGetLevelLookupMatchesExactEnchantmentAndLevel() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        HolderOwner<Enchantment> owner = new HolderOwner<>() {};
        Holder.Reference<Enchantment> mending = Holder.Reference.createStandAlone(
                owner, ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse("minecraft:mending")));
        Holder.Reference<Enchantment> unbreaking = Holder.Reference.createStandAlone(
                owner, ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse("minecraft:unbreaking")));

        ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        mutable.set(unbreaking, 3);
        ItemEnchantments stored = mutable.toImmutable();

        assertEquals(3, stored.getLevel(unbreaking));
        assertEquals(0, stored.getLevel(mending));
    }
    *///?}

    private static TradeEntry dummy(String id, String name) {
        return TradeEntry.buy(id, null, name, 1, 5, (offer, max) -> false, TradeOdds.Roll.fixed(id));
    }

    private static TradeEntry counting(String id, String name, AtomicInteger counter) {
        return TradeEntry.buy(id, null, name, 1, 5, (offer, max) -> {
            counter.incrementAndGet();
            return false;
        }, TradeOdds.Roll.fixed(id));
    }
}
