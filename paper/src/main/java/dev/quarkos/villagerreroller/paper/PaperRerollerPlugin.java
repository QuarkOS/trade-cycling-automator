package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import dev.quarkos.villagerreroller.server.RerollRules;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Optional Paper addon. It speaks {@code villager_reroller:v1} and never messages
 * a player who has not registered that channel.
 */
public final class PaperRerollerPlugin extends JavaPlugin implements Listener {
    private final Map<UUID, Long> lastTick = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDeniedTick = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getMessenger().registerOutgoingPluginChannel(this, RerollCodec.CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, RerollCodec.CHANNEL, (channel, player, message) -> onMessage(player, message));
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("villager_reroller paper listening on " + RerollCodec.CHANNEL);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> advertise(player), 20L);
        Bukkit.getScheduler().runTaskLater(this, () -> advertise(player), 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        lastTick.remove(playerId);
        lastDeniedTick.remove(playerId);
    }

    private void advertise(Player player) {
        if (!player.isOnline() || !getConfig().getBoolean("enabled", true)) {
            return;
        }
        if (!player.getListeningPluginChannels().contains(RerollCodec.CHANNEL)) {
            return;
        }
        player.sendPluginMessage(this, RerollCodec.CHANNEL, RerollCodec.hello(hello()));
        getLogger().info("villager_reroller advertised " + RerollCodec.CHANNEL + " to " + player.getName());
    }

    record Config(
            boolean enabled,
            boolean requirePermission,
            String permission,
            boolean freshOnly,
            int cooldownTicks,
            double maxDistance,
            int costKind,
            int costAmount) {
    }

    private void onMessage(Player player, byte[] message) {
        Object decoded = RerollCodec.decode(message);
        if (!(decoded instanceof RerollCodec.Request request)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        long now = worldTick(player);
        long lastDenied = lastDeniedTick.getOrDefault(playerId, -1L);
        if (RerollRules.coolingDown(now, lastDenied, 1)) {
            return;
        }
        RerollCodec.Deny deny = validate(player, request.entityId(), config(), lastTick, now);
        if (deny != RerollCodec.Deny.OK) {
            deny(player, playerId, now, request.nonce(), deny);
            return;
        }
        Villager villager = villager(player, request.entityId());
        if (villager == null) {
            deny(player, playerId, now, request.nonce(), RerollCodec.Deny.NOT_TRADING);
            return;
        }
        if (!charge(player)) {
            deny(player, playerId, now, request.nonce(), RerollCodec.Deny.COST);
            return;
        }
        lastTick.put(playerId, now);
        if (!reroll(villager)) {
            deny(player, playerId, now, request.nonce(), RerollCodec.Deny.NO_PROFESSION);
            return;
        }
        reply(player, request.nonce(), RerollCodec.Deny.OK);
        getServer().getScheduler().runTask(this, () -> {
            if (player.isOnline() && villager.isValid()) {
                player.closeInventory();
                player.openMerchant(villager, true);
            }
        });
        getLogger().info("villager_reroller rerolled villager " + villager.getEntityId() + " for " + player.getName());
    }

    static RerollCodec.Deny validate(Player player, int entityId, Config config, Map<UUID, Long> lastTick) {
        return validate(player, entityId, config, lastTick, Long.MIN_VALUE);
    }

    private static RerollCodec.Deny validate(Player player, int entityId, Config config, Map<UUID, Long> lastTick, long now) {
        if (!config.enabled()) {
            return RerollCodec.Deny.DISABLED;
        }
        if (config.requirePermission() && !player.hasPermission(config.permission())) {
            return RerollCodec.Deny.PERMISSION;
        }
        InventoryView openInventory = player.getOpenInventory();
        if (openInventory == null || !(openInventory.getTopInventory() instanceof MerchantInventory merchant)) {
            return RerollCodec.Deny.NOT_TRADING;
        }
        if (!(merchant.getMerchant() instanceof Villager villager) || !villager.isValid()) {
            return RerollCodec.Deny.NOT_VILLAGER;
        }
        if (villager.getEntityId() != entityId) {
            return RerollCodec.Deny.NOT_TRADING;
        }
        Villager.Profession profession = villager.getProfession();
        if (profession == null || profession == Villager.Profession.NONE || profession == Villager.Profession.NITWIT) {
            return RerollCodec.Deny.NO_PROFESSION;
        }
        boolean same = player.getWorld().equals(villager.getWorld());
        double distance = same ? player.getLocation().distanceSquared(villager.getLocation()) : Double.POSITIVE_INFINITY;
        if (RerollRules.tooFar(same, distance, config.maxDistance())) {
            return RerollCodec.Deny.TOO_FAR;
        }
        boolean used = false;
        for (MerchantRecipe recipe : villager.getRecipes()) {
            if (recipe.getUses() > 0) {
                used = true;
                break;
            }
        }
        if (RerollRules.locked(config.freshOnly(), villager.getVillagerLevel(), villager.getVillagerExperience(), used)) {
            return RerollCodec.Deny.LOCKED;
        }
        long currentTick = now == Long.MIN_VALUE ? worldTick(player) : now;
        long last = lastTick.getOrDefault(player.getUniqueId(), -1L);
        if (RerollRules.coolingDown(currentTick, last, config.cooldownTicks())) {
            return RerollCodec.Deny.COOLDOWN;
        }
        int emeralds = config.costKind() == RerollCodec.COST_EMERALDS ? countEmeralds(player) : 0;
        if (!RerollRules.canAfford(config.costKind(), config.costAmount(), emeralds, player.getTotalExperience())) {
            return RerollCodec.Deny.COST;
        }
        return RerollCodec.Deny.OK;
    }

    private boolean reroll(Villager villager) {
        Villager.Profession profession = villager.getProfession();
        Villager.Type type = villager.getVillagerType();
        int level = villager.getVillagerLevel();
        int experience = villager.getVillagerExperience();
        List<MerchantRecipe> before = new ArrayList<>(villager.getRecipes());
        villager.setRecipes(List.of());
        villager.setProfession(Villager.Profession.NONE);
        villager.setProfession(profession);
        villager.setVillagerType(type);
        villager.setVillagerLevel(level);
        villager.setVillagerExperience(experience);
        List<MerchantRecipe> after = villager.getRecipes();
        if (after == null || after.isEmpty()) {
            villager.setRecipes(before);
            return false;
        }
        return true;
    }

    static Villager villager(Player player, int entityId) {
        InventoryView openInventory = player.getOpenInventory();
        if (openInventory == null || !(openInventory.getTopInventory() instanceof MerchantInventory merchant)) {
            return null;
        }
        if (merchant.getMerchant() instanceof Villager villager
                && villager.isValid()
                && villager.getEntityId() == entityId) {
            return villager;
        }
        return null;
    }

    private void deny(Player player, UUID playerId, long now, int nonce, RerollCodec.Deny deny) {
        lastDeniedTick.put(playerId, now);
        reply(player, nonce, deny);
    }

    private boolean charge(Player player) {
        int kind = costKind();
        int amount = costAmount();
        if (amount <= 0 || kind == RerollCodec.COST_FREE) {
            return true;
        }
        if (kind == RerollCodec.COST_XP) {
            player.giveExp(-amount);
            return true;
        }
        int left = amount;
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length && left > 0; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.getType() != org.bukkit.Material.EMERALD) {
                continue;
            }
            int take = Math.min(left, stack.getAmount());
            stack.setAmount(stack.getAmount() - take);
            if (stack.getAmount() <= 0) {
                player.getInventory().setItem(slot, null);
            }
            left -= take;
        }
        return left == 0;
    }

    private static int countEmeralds(Player player) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack != null && stack.getType() == org.bukkit.Material.EMERALD) {
                count += stack.getAmount();
            }
        }
        return count;
    }

    private void reply(Player player, int nonce, RerollCodec.Deny deny) {
        if (!player.getListeningPluginChannels().contains(RerollCodec.CHANNEL)) {
            return;
        }
        player.sendPluginMessage(this, RerollCodec.CHANNEL, RerollCodec.result(new RerollCodec.Result(nonce, deny)));
    }

    private RerollCodec.Hello hello() {
        int milli = (int) Math.round(maxDistance() * 1000.0);
        return new RerollCodec.Hello(costKind(), costAmount(), Math.max(1, cooldownTicks()), freshOnly(), milli);
    }

    private boolean requirePermission() {
        return getConfig().getBoolean("requirePermission", false);
    }

    private String permission() {
        return getConfig().getString("permission", "villager_reroller.reroll");
    }

    private boolean freshOnly() {
        return getConfig().getBoolean("onlyFreshVillagers", true);
    }

    private int cooldownTicks() {
        return getConfig().getInt("cooldownTicks", 1);
    }

    private double maxDistance() {
        return getConfig().getDouble("maxDistance", 8.0);
    }

    private int costAmount() {
        return Math.max(0, getConfig().getInt("costAmount", 1));
    }

    private int costKind() {
        return RerollCodec.costKind(getConfig().getString("cost", "free"));
    }

    private Config config() {
        return new Config(
                getConfig().getBoolean("enabled", true),
                requirePermission(),
                permission(),
                freshOnly(),
                cooldownTicks(),
                maxDistance(),
                costKind(),
                costAmount());
    }

    private static long worldTick(Player player) {
        return player.getWorld().getFullTime();
    }
}
