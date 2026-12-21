package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaperRerollerPluginTest {
    private static final int VILLAGER_ID = 42;
    private static final String PERMISSION = "villager_reroller.reroll";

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
}
