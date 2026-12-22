package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.plugin.provider.classloader.ConfiguredPluginClassLoader;
import io.papermc.paper.plugin.provider.classloader.PluginClassLoaderGroup;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaperRerollerPluginTest {
    private static final int VILLAGER_ID = 42;
    private static final String PERMISSION = "villager_reroller.reroll";

    @TempDir
    Path tempDir;

    private static PaperRerollerPlugin.Config defaultConfig() {
        return new PaperRerollerPlugin.Config(
                true,
                false,
                PERMISSION,
                true,
                1,
                8.0,
                RerollCodec.COST_FREE,
                1);
    }

    private record Fixture(
            World world,
            Player player,
            Villager villager,
            InventoryView view,
            MerchantInventory merchantInventory,
            PlayerInventory playerInventory,
            Map<UUID, Long> lastTick) {
    }

    private static Fixture validFixture() {
        World world = mock(World.class);
        when(world.getFullTime()).thenReturn(100L);

        Player player = mock(Player.class);
        UUID playerId = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0.0, 64.0, 0.0));
        when(player.hasPermission(PERMISSION)).thenReturn(true);
        when(player.getTotalExperience()).thenReturn(100);

        PlayerInventory playerInventory = mock(PlayerInventory.class);
        when(playerInventory.getContents()).thenReturn(new ItemStack[0]);
        when(player.getInventory()).thenReturn(playerInventory);

        Villager villager = mock(Villager.class);
        when(villager.isValid()).thenReturn(true);
        when(villager.getEntityId()).thenReturn(VILLAGER_ID);
        when(villager.getProfession()).thenReturn(Villager.Profession.LIBRARIAN);
        when(villager.getWorld()).thenReturn(world);
        when(villager.getLocation()).thenReturn(new Location(world, 2.0, 64.0, 0.0));
        when(villager.getVillagerLevel()).thenReturn(1);
        when(villager.getVillagerExperience()).thenReturn(0);
        MerchantRecipe unusedRecipe = mock(MerchantRecipe.class);
        when(unusedRecipe.getUses()).thenReturn(0);
        when(villager.getRecipes()).thenReturn(List.of(unusedRecipe));

        MerchantInventory merchantInventory = mock(MerchantInventory.class);
        when(merchantInventory.getMerchant()).thenReturn(villager);

        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(merchantInventory);
        when(player.getOpenInventory()).thenReturn(view);

        return new Fixture(world, player, villager, view, merchantInventory, playerInventory, new HashMap<>());
    }

    @Test
    void villagerResolvesFromOpenMerchantInventoryWithoutScanningWorld() {
        Fixture f = validFixture();

        Villager resolved = PaperRerollerPlugin.villager(f.player(), VILLAGER_ID);

        assertSame(f.villager(), resolved);
        verify(f.world(), never()).getEntities();
    }

    @Test
    void villagerReturnsNullForNullViewNonMerchantInvalidOrMismatchedId() {
        Fixture f = validFixture();

        when(f.player().getOpenInventory()).thenReturn(null);
        assertNull(PaperRerollerPlugin.villager(f.player(), VILLAGER_ID));

        Inventory nonMerchant = mock(Inventory.class);
        when(f.view().getTopInventory()).thenReturn(nonMerchant);
        when(f.player().getOpenInventory()).thenReturn(f.view());
        assertNull(PaperRerollerPlugin.villager(f.player(), VILLAGER_ID));

        when(f.view().getTopInventory()).thenReturn(f.merchantInventory());
        when(f.merchantInventory().getMerchant()).thenReturn(mock(WanderingTrader.class));
        assertNull(PaperRerollerPlugin.villager(f.player(), VILLAGER_ID));

        when(f.merchantInventory().getMerchant()).thenReturn(mock(Merchant.class));
        assertNull(PaperRerollerPlugin.villager(f.player(), VILLAGER_ID));

        when(f.merchantInventory().getMerchant()).thenReturn(f.villager());
        when(f.villager().isValid()).thenReturn(false);
        assertNull(PaperRerollerPlugin.villager(f.player(), VILLAGER_ID));

        when(f.villager().isValid()).thenReturn(true);
        assertNull(PaperRerollerPlugin.villager(f.player(), VILLAGER_ID + 1));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateReturnsOkWhenAllChecksPassAndNeverScansWorld() {
        Fixture f = validFixture();

        RerollCodec.Deny deny = PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick());

        assertEquals(RerollCodec.Deny.OK, deny);
        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateDisabledRunsBeforePermissionAndInventory() {
        Fixture f = validFixture();
        when(f.player().hasPermission(PERMISSION)).thenReturn(false);
        PaperRerollerPlugin.Config disabled = new PaperRerollerPlugin.Config(
                false, true, PERMISSION, true, 1, 8.0, RerollCodec.COST_FREE, 1);

        RerollCodec.Deny deny = PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, disabled, f.lastTick());

        assertEquals(RerollCodec.Deny.DISABLED, deny);
        verify(f.player(), never()).getOpenInventory();
        verify(f.world(), never()).getEntities();
    }

    @Test
    void validatePermissionRunsBeforeInventoryAndWorldAccess() {
        Fixture f = validFixture();
        when(f.player().hasPermission(PERMISSION)).thenReturn(false);
        PaperRerollerPlugin.Config requirePerm = new PaperRerollerPlugin.Config(
                true, true, PERMISSION, true, 1, 8.0, RerollCodec.COST_FREE, 1);

        RerollCodec.Deny deny = PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, requirePerm, f.lastTick());

        assertEquals(RerollCodec.Deny.PERMISSION, deny);
        verify(f.player(), never()).getOpenInventory();
        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateNotTradingForNullViewNonMerchantOrMismatchedEntityId() {
        Fixture f = validFixture();

        when(f.player().getOpenInventory()).thenReturn(null);
        assertEquals(RerollCodec.Deny.NOT_TRADING,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.player().getOpenInventory()).thenReturn(f.view());
        when(f.view().getTopInventory()).thenReturn(mock(Inventory.class));
        assertEquals(RerollCodec.Deny.NOT_TRADING,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.view().getTopInventory()).thenReturn(f.merchantInventory());
        assertEquals(RerollCodec.Deny.NOT_TRADING,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID + 99, defaultConfig(), f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateNotVillagerForWanderingTraderCustomMerchantOrInvalidVillager() {
        Fixture f = validFixture();

        when(f.merchantInventory().getMerchant()).thenReturn(mock(WanderingTrader.class));
        assertEquals(RerollCodec.Deny.NOT_VILLAGER,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.merchantInventory().getMerchant()).thenReturn(mock(Merchant.class));
        assertEquals(RerollCodec.Deny.NOT_VILLAGER,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.merchantInventory().getMerchant()).thenReturn(f.villager());
        when(f.villager().isValid()).thenReturn(false);
        assertEquals(RerollCodec.Deny.NOT_VILLAGER,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateNoProfessionForNoneAndNitwit() {
        Fixture f = validFixture();

        when(f.villager().getProfession()).thenReturn(Villager.Profession.NONE);
        assertEquals(RerollCodec.Deny.NO_PROFESSION,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.villager().getProfession()).thenReturn(Villager.Profession.NITWIT);
        assertEquals(RerollCodec.Deny.NO_PROFESSION,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateTooFarSameWorldAndDifferentWorld() {
        Fixture f = validFixture();

        when(f.villager().getLocation()).thenReturn(new Location(f.world(), 20.0, 64.0, 0.0));
        assertEquals(RerollCodec.Deny.TOO_FAR,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        World otherWorld = mock(World.class);
        when(f.villager().getWorld()).thenReturn(otherWorld);
        when(f.villager().getLocation()).thenReturn(new Location(otherWorld, 0.0, 64.0, 0.0));
        assertEquals(RerollCodec.Deny.TOO_FAR,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        verify(f.world(), never()).getEntities();
        verify(otherWorld, never()).getEntities();
    }

    @Test
    void validateLockedByLevelExperienceOrUsedRecipe() {
        Fixture f = validFixture();

        when(f.villager().getVillagerLevel()).thenReturn(2);
        assertEquals(RerollCodec.Deny.LOCKED,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.villager().getVillagerLevel()).thenReturn(1);
        when(f.villager().getVillagerExperience()).thenReturn(5);
        assertEquals(RerollCodec.Deny.LOCKED,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.villager().getVillagerExperience()).thenReturn(0);
        MerchantRecipe usedRecipe = mock(MerchantRecipe.class);
        when(usedRecipe.getUses()).thenReturn(1);
        when(f.villager().getRecipes()).thenReturn(List.of(usedRecipe));
        assertEquals(RerollCodec.Deny.LOCKED,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateCooldown() {
        Fixture f = validFixture();
        f.lastTick().put(f.player().getUniqueId(), 100L);

        assertEquals(RerollCodec.Deny.COOLDOWN,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        when(f.world().getFullTime()).thenReturn(101L);
        assertEquals(RerollCodec.Deny.OK,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, defaultConfig(), f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateCostEmeraldsAndXp() {
        Fixture f = validFixture();

        PaperRerollerPlugin.Config emeraldCost = new PaperRerollerPlugin.Config(
                true, false, PERMISSION, true, 1, 8.0, RerollCodec.COST_EMERALDS, 3);
        ItemStack twoEmeralds = mock(ItemStack.class);
        when(twoEmeralds.getType()).thenReturn(Material.EMERALD);
        when(twoEmeralds.getAmount()).thenReturn(2);
        when(f.playerInventory().getContents()).thenReturn(new ItemStack[]{twoEmeralds, null});
        assertEquals(RerollCodec.Deny.COST,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, emeraldCost, f.lastTick()));

        ItemStack threeEmeralds = mock(ItemStack.class);
        when(threeEmeralds.getType()).thenReturn(Material.EMERALD);
        when(threeEmeralds.getAmount()).thenReturn(3);
        when(f.playerInventory().getContents()).thenReturn(new ItemStack[]{threeEmeralds});
        assertEquals(RerollCodec.Deny.OK,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, emeraldCost, f.lastTick()));

        PaperRerollerPlugin.Config xpCost = new PaperRerollerPlugin.Config(
                true, false, PERMISSION, true, 1, 8.0, RerollCodec.COST_XP, 50);
        when(f.player().getTotalExperience()).thenReturn(49);
        assertEquals(RerollCodec.Deny.COST,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, xpCost, f.lastTick()));

        when(f.player().getTotalExperience()).thenReturn(50);
        assertEquals(RerollCodec.Deny.OK,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, xpCost, f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void validateGuardOrderMatchesSpec() {
        Fixture f = validFixture();
        // Make every check fail simultaneously, then peel them off one by one in expected precedence order.
        PaperRerollerPlugin.Config strict = new PaperRerollerPlugin.Config(
                false, true, PERMISSION, true, 5, 8.0, RerollCodec.COST_XP, 500);
        when(f.player().hasPermission(PERMISSION)).thenReturn(false);
        when(f.player().getOpenInventory()).thenReturn(null);
        when(f.merchantInventory().getMerchant()).thenReturn(mock(WanderingTrader.class));
        when(f.villager().getProfession()).thenReturn(Villager.Profession.NONE);
        when(f.villager().getLocation()).thenReturn(new Location(f.world(), 50.0, 64.0, 0.0));
        when(f.villager().getVillagerLevel()).thenReturn(2);
        f.lastTick().put(f.player().getUniqueId(), 100L);
        when(f.player().getTotalExperience()).thenReturn(0);

        // 1. DISABLED
        assertEquals(RerollCodec.Deny.DISABLED,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID + 1, strict, f.lastTick()));

        // 2. PERMISSION
        PaperRerollerPlugin.Config enabledStrict = new PaperRerollerPlugin.Config(
                true, true, PERMISSION, true, 5, 8.0, RerollCodec.COST_XP, 500);
        assertEquals(RerollCodec.Deny.PERMISSION,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID + 1, enabledStrict, f.lastTick()));

        // 3. Open MerchantInventory -> NOT_TRADING
        when(f.player().hasPermission(PERMISSION)).thenReturn(true);
        assertEquals(RerollCodec.Deny.NOT_TRADING,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID + 1, enabledStrict, f.lastTick()));

        // 4. Valid Villager merchant -> NOT_VILLAGER
        when(f.player().getOpenInventory()).thenReturn(f.view());
        assertEquals(RerollCodec.Deny.NOT_VILLAGER,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID + 1, enabledStrict, f.lastTick()));

        // 5. Matching entityId -> NOT_TRADING
        when(f.merchantInventory().getMerchant()).thenReturn(f.villager());
        assertEquals(RerollCodec.Deny.NOT_TRADING,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID + 1, enabledStrict, f.lastTick()));

        // 6. NO_PROFESSION
        assertEquals(RerollCodec.Deny.NO_PROFESSION,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, enabledStrict, f.lastTick()));

        // 7. TOO_FAR
        when(f.villager().getProfession()).thenReturn(Villager.Profession.LIBRARIAN);
        assertEquals(RerollCodec.Deny.TOO_FAR,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, enabledStrict, f.lastTick()));

        // 8. LOCKED
        when(f.villager().getLocation()).thenReturn(new Location(f.world(), 2.0, 64.0, 0.0));
        assertEquals(RerollCodec.Deny.LOCKED,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, enabledStrict, f.lastTick()));

        // 9. COOLDOWN
        when(f.villager().getVillagerLevel()).thenReturn(1);
        assertEquals(RerollCodec.Deny.COOLDOWN,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, enabledStrict, f.lastTick()));

        // 10. COST
        when(f.world().getFullTime()).thenReturn(105L);
        assertEquals(RerollCodec.Deny.COST,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, enabledStrict, f.lastTick()));

        // 11. OK
        when(f.player().getTotalExperience()).thenReturn(500);
        assertEquals(RerollCodec.Deny.OK,
                PaperRerollerPlugin.validate(f.player(), VILLAGER_ID, enabledStrict, f.lastTick()));

        verify(f.world(), never()).getEntities();
    }

    @Test
    void unprivilegedSpamNeverScansWorldEntitiesAndIsRateLimited() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("requirePermission", true);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(100L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        Inventory topInventory = proxyInterface(Inventory.class);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player unprivilegedPlayer = proxyPlayer(
                UUID.randomUUID(), "Unprivileged", world, false,
                simpleView(topInventory), replies, new Location(world, 0, 64, 0));

        byte[] packet = new byte[] { 0x02, 0x01, 0x00, 0x00 };
        for (int i = 0; i < 200; i++) {
            harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, unprivilegedPlayer, packet);
        }

        assertEquals(0, worldGetEntitiesCalls.get(), "world.getEntities() must never be called");
        assertEquals(1, replies.size(), "repeated denied packets in the same tick should not spam replies");
        assertEquals(RerollCodec.Deny.PERMISSION, replies.get(replies.size() - 1).deny());
    }

    @Test
    void nonTradingPlayerIsDeniedWithoutScanningEntities() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("requirePermission", true);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(200L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        Inventory chestInventory = proxyInterface(Inventory.class);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "Permitted", world, true,
                simpleView(chestInventory), replies, new Location(world, 0, 64, 0));

        byte[] packet = RerollCodec.request(new RerollCodec.Request(42, 7));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);

        assertEquals(0, worldGetEntitiesCalls.get());
        assertEquals(1, replies.size());
        assertEquals(7, replies.get(0).nonce());
        assertEquals(RerollCodec.Deny.NOT_TRADING, replies.get(0).deny());
    }

    @Test
    void wanderingTraderMerchantReturnsNotVillager() {
        Harness harness = createHarness();
        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(300L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        WanderingTrader trader = proxyInterface(WanderingTrader.class);
        MerchantInventory merchantInventory = proxyMerchantInventory(trader);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "Trader", world, true,
                simpleView(merchantInventory), replies, new Location(world, 0, 64, 0));

        byte[] packet = RerollCodec.request(new RerollCodec.Request(10, 3));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);

        assertEquals(0, worldGetEntitiesCalls.get());
        assertEquals(1, replies.size());
        assertEquals(RerollCodec.Deny.NOT_VILLAGER, replies.get(0).deny());
    }

    @Test
    void invalidVillagerReturnsNotVillager() {
        Harness harness = createHarness();
        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(350L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        Villager deadVillager = proxyVillager(42, false, world, new Location(world, 1, 64, 0));
        MerchantInventory merchantInventory = proxyMerchantInventory(deadVillager);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "Trader", world, true,
                simpleView(merchantInventory), replies, new Location(world, 0, 64, 0));

        byte[] packet = RerollCodec.request(new RerollCodec.Request(42, 4));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);

        assertEquals(0, worldGetEntitiesCalls.get());
        assertEquals(1, replies.size());
        assertEquals(RerollCodec.Deny.NOT_VILLAGER, replies.get(0).deny());
    }

    @Test
    void staleEntityIdReturnsNotTrading() {
        Harness harness = createHarness();
        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(400L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        Villager openVillager = proxyVillager(42, true, world, new Location(world, 1, 64, 0));
        MerchantInventory merchantInventory = proxyMerchantInventory(openVillager);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "Trader", world, true,
                simpleView(merchantInventory), replies, new Location(world, 0, 64, 0));

        byte[] packet = RerollCodec.request(new RerollCodec.Request(99, 5));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);

        assertEquals(0, worldGetEntitiesCalls.get());
        assertEquals(1, replies.size());
        assertEquals(RerollCodec.Deny.NOT_TRADING, replies.get(0).deny());
    }

    @Test
    void deniedRateLimitResetsNextTickAndOnQuit() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("requirePermission", true);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(500L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "Spammer", world, false,
                simpleView(proxyInterface(Inventory.class)), replies, new Location(world, 0, 64, 0));

        byte[] packet = RerollCodec.request(new RerollCodec.Request(1, 1));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        assertEquals(1, replies.size(), "second denied packet on same tick should be dropped");

        tick.set(501L);
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        assertEquals(2, replies.size(), "denied packet on next tick should be processed");

        harness.quit(player);
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        assertEquals(3, replies.size(), "quit should clear denied-packet rate limit");
        assertEquals(0, worldGetEntitiesCalls.get());
    }

    @Test
    void legitimateRerollSucceedsWithoutScanningWorldEntitiesAndEnforcesCooldown() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("requirePermission", true);
        harness.plugin.getConfig().set("cooldownTicks", 5);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong tick = new AtomicLong(600L);
        World world = proxyWorld(worldGetEntitiesCalls, tick);
        Villager villager = proxyVillager(42, true, world, new Location(world, 2, 64, 0));
        MerchantInventory merchantInventory = proxyMerchantInventory(villager);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "ValidPlayer", world, true,
                simpleView(merchantInventory), replies, new Location(world, 0, 64, 0));

        byte[] first = RerollCodec.request(new RerollCodec.Request(42, 11));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, first);

        assertEquals(0, worldGetEntitiesCalls.get());
        assertEquals(1, replies.size());
        assertEquals(11, replies.get(0).nonce());
        assertEquals(RerollCodec.Deny.OK, replies.get(0).deny());
        assertTrue(harness.scheduledTask.get(), "reopen merchant task should be scheduled");

        // Next tick is still within cooldownTicks=5 -> returns COOLDOWN
        tick.set(602L);
        byte[] second = RerollCodec.request(new RerollCodec.Request(42, 12));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, second);
        assertEquals(2, replies.size());
        assertEquals(RerollCodec.Deny.COOLDOWN, replies.get(1).deny());
        assertEquals(0, worldGetEntitiesCalls.get());
    }

    private record Harness(JavaPlugin plugin, PluginMessageListener listener, AtomicBoolean scheduledTask) {
        @SuppressWarnings("deprecation")
        void quit(Player player) {
            try {
                Method onQuit = plugin.getClass().getMethod("onQuit", PlayerQuitEvent.class);
                onQuit.invoke(plugin, new PlayerQuitEvent(player, (String) null));
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
    }

    private Harness createHarness() {
        AtomicReference<PluginMessageListener> capturedListener = new AtomicReference<>();
        AtomicBoolean scheduledTask = new AtomicBoolean();

        Messenger messenger = (Messenger) Proxy.newProxyInstance(
                Messenger.class.getClassLoader(),
                new Class<?>[] { Messenger.class },
                (proxy, method, args) -> {
                    if ("registerIncomingPluginChannel".equals(method.getName()) && args.length == 3) {
                        capturedListener.set((PluginMessageListener) args[2]);
                    }
                    return defaultValue(method.getReturnType());
                });

        PluginManager pluginManager = proxyInterface(PluginManager.class);
        BukkitScheduler scheduler = (BukkitScheduler) Proxy.newProxyInstance(
                BukkitScheduler.class.getClassLoader(),
                new Class<?>[] { BukkitScheduler.class },
                (proxy, method, args) -> {
                    if ("runTask".equals(method.getName())) {
                        scheduledTask.set(true);
                    }
                    return defaultValue(method.getReturnType());
                });

        Logger logger = Logger.getLogger("PaperRerollerPluginTest");
        Server server = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(),
                new Class<?>[] { Server.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMessenger" -> messenger;
                    case "getPluginManager" -> pluginManager;
                    case "getScheduler" -> scheduler;
                    case "getLogger" -> logger;
                    default -> defaultValue(method.getReturnType());
                });

        PluginDescriptionFile description = new PluginDescriptionFile(
                "VillagerReroller", "1.0.0", PaperRerollerPlugin.class.getName());
        File dataFolder = tempDir.resolve("plugin-data").toFile();
        File pluginFile = tempDir.resolve("villager_reroller-paper.jar").toFile();

        try (TestPluginClassLoader loader = new TestPluginClassLoader(
                PaperRerollerPlugin.class.getClassLoader(), server, description, dataFolder, pluginFile, logger)) {
            Class<?> pluginClass = loader.loadClass(PaperRerollerPlugin.class.getName());
            JavaPlugin plugin = (JavaPlugin) pluginClass.getDeclaredConstructor().newInstance();
            plugin.onEnable();

            PluginMessageListener listener = capturedListener.get();
            assertNotNull(listener, "onEnable() must register an incoming PluginMessageListener");
            return new Harness(plugin, listener, scheduledTask);
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize PaperRerollerPlugin in test", e);
        }
    }

    private static final class TestPluginClassLoader extends ClassLoader implements ConfiguredPluginClassLoader {
        private final Server server;
        private final PluginDescriptionFile description;
        private final File dataFolder;
        private final File pluginFile;
        private final Logger logger;
        private JavaPlugin plugin;

        TestPluginClassLoader(
                ClassLoader parent,
                Server server,
                PluginDescriptionFile description,
                File dataFolder,
                File pluginFile,
                Logger logger) {
            super(parent);
            this.server = server;
            this.description = description;
            this.dataFolder = dataFolder;
            this.pluginFile = pluginFile;
            this.logger = logger;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(PaperRerollerPlugin.class.getName())
                    || name.startsWith(PaperRerollerPlugin.class.getName() + "$")) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    String path = name.replace('.', '/') + ".class";
                    try (InputStream in = getParent().getResourceAsStream(path)) {
                        if (in == null) {
                            throw new ClassNotFoundException(name);
                        }
                        byte[] bytes = in.readAllBytes();
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException e) {
                        throw new ClassNotFoundException(name, e);
                    }
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
            return super.loadClass(name, resolve);
        }

        @Override
        public PluginMeta getConfiguration() {
            return description;
        }

        @Override
        public Class<?> loadClass(String name, boolean resolve, boolean checkGlobal, boolean checkLibraries)
                throws ClassNotFoundException {
            return loadClass(name, resolve);
        }

        @Override
        public void init(JavaPlugin plugin) {
            this.plugin = plugin;
            setField(plugin, "server", server);
            setField(plugin, "file", pluginFile);
            setField(plugin, "description", description);
            setField(plugin, "pluginMeta", description);
            setField(plugin, "dataFolder", dataFolder);
            setField(plugin, "classLoader", this);
            setField(plugin, "configFile", new File(dataFolder, "config.yml"));
            setField(plugin, "logger", logger);
        }

        @Override
        public JavaPlugin getPlugin() {
            return plugin;
        }

        @Override
        public PluginClassLoaderGroup getGroup() {
            return null;
        }

        @Override
        public void close() {
        }

        private static void setField(JavaPlugin target, String name, Object value) {
            try {
                Field field = JavaPlugin.class.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException("Failed to set JavaPlugin." + name, e);
            }
        }
    }

    private static World proxyWorld(AtomicInteger getEntitiesCalls, AtomicLong fullTime) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] { World.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getEntities" -> {
                        getEntitiesCalls.incrementAndGet();
                        yield List.of();
                    }
                    case "getFullTime" -> fullTime.get();
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static MerchantInventory proxyMerchantInventory(Merchant merchant) {
        return (MerchantInventory) Proxy.newProxyInstance(
                MerchantInventory.class.getClassLoader(),
                new Class<?>[] { MerchantInventory.class },
                (proxy, method, args) -> {
                    if ("getMerchant".equals(method.getName())) {
                        return merchant;
                    }
                    return defaultValue(method.getReturnType());
                });
    }

    private static Villager proxyVillager(int entityId, boolean valid, World world, Location location) {
        AtomicReference<Villager.Profession> profession = new AtomicReference<>(Villager.Profession.LIBRARIAN);
        AtomicReference<Villager.Type> type = new AtomicReference<>(Villager.Type.PLAINS);
        AtomicInteger level = new AtomicInteger(1);
        AtomicInteger xp = new AtomicInteger(0);
        MerchantRecipe freshRecipe = new MerchantRecipe(new ItemStack(org.bukkit.Material.BOOK), 0, 12, false);
        AtomicReference<List<MerchantRecipe>> recipes = new AtomicReference<>(List.of(freshRecipe));

        return (Villager) Proxy.newProxyInstance(
                Villager.class.getClassLoader(),
                new Class<?>[] { Villager.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getEntityId" -> entityId;
                    case "isValid" -> valid;
                    case "getWorld" -> world;
                    case "getLocation" -> location;
                    case "getProfession" -> profession.get();
                    case "setProfession" -> {
                        Villager.Profession next = (Villager.Profession) args[0];
                        profession.set(next);
                        if (next != Villager.Profession.NONE) {
                            recipes.set(List.of(new MerchantRecipe(new ItemStack(org.bukkit.Material.BOOK), 0, 12, false)));
                        }
                        yield null;
                    }
                    case "getVillagerType" -> type.get();
                    case "setVillagerType" -> {
                        type.set((Villager.Type) args[0]);
                        yield null;
                    }
                    case "getVillagerLevel" -> level.get();
                    case "setVillagerLevel" -> {
                        level.set((Integer) args[0]);
                        yield null;
                    }
                    case "getVillagerExperience" -> xp.get();
                    case "setVillagerExperience" -> {
                        xp.set((Integer) args[0]);
                        yield null;
                    }
                    case "getRecipes" -> recipes.get();
                    case "setRecipes" -> {
                        @SuppressWarnings("unchecked")
                        List<MerchantRecipe> next = (List<MerchantRecipe>) args[0];
                        recipes.set(next);
                        yield null;
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Player proxyPlayer(
            UUID uuid,
            String name,
            World world,
            boolean hasPermission,
            InventoryView openInventory,
            List<RerollCodec.Result> replies,
            Location location) {
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[] { PlayerInventory.class },
                (proxy, method, args) -> {
                    if ("getContents".equals(method.getName())) {
                        return new ItemStack[0];
                    }
                    return defaultValue(method.getReturnType());
                });

        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] { Player.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "getWorld" -> world;
                    case "getLocation" -> location;
                    case "isOnline" -> true;
                    case "hasPermission" -> hasPermission;
                    case "getOpenInventory" -> openInventory;
                    case "getInventory" -> inventory;
                    case "getTotalExperience" -> 0;
                    case "getListeningPluginChannels" -> Set.of(RerollCodec.CHANNEL);
                    case "sendPluginMessage" -> {
                        if (args.length == 3 && args[2] instanceof byte[] payload) {
                            Object decoded = RerollCodec.decode(payload);
                            if (decoded instanceof RerollCodec.Result result) {
                                replies.add(result);
                            }
                        }
                        yield null;
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static InventoryView simpleView(Inventory top) {
        return new InventoryView() {
            @Override
            public Inventory getTopInventory() {
                return top;
            }

            @Override
            public Inventory getBottomInventory() {
                return null;
            }

            @Override
            public HumanEntity getPlayer() {
                return null;
            }

            @Override
            public InventoryType getType() {
                return top instanceof MerchantInventory ? InventoryType.MERCHANT : InventoryType.CHEST;
            }

            @Override
            public String getTitle() {
                return "";
            }

            @Override
            public String getOriginalTitle() {
                return "";
            }

            @Override
            public void setTitle(String title) {
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxyInterface(Class<T> type) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[] { type },
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) {
            return null;
        }
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == byte.class) {
            return (byte) 0;
        }
        if (returnType == short.class) {
            return (short) 0;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == float.class) {
            return 0.0F;
        }
        if (returnType == double.class) {
            return 0.0D;
        }
        if (returnType == char.class) {
            return '\0';
        }
        return null;
    }
}
