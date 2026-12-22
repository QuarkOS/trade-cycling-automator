package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.plugin.provider.classloader.ConfiguredPluginClassLoader;
import io.papermc.paper.plugin.provider.classloader.PluginClassLoaderGroup;
import org.bukkit.Bukkit;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaperRerollerPluginTest {
    private static final int VILLAGER_ENTITY_ID = 42;
    private static final AtomicInteger SERVER_TICK = new AtomicInteger();

    @TempDir
    Path tempDir;

    @BeforeAll
    static void initBukkitServer() {
        Logger logger = Logger.getLogger("PaperRerollerPluginTest");
        Server bukkitServer = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(),
                new Class<?>[] { Server.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentTick" -> SERVER_TICK.get();
                    case "getLogger" -> logger;
                    case "getName" -> "TestPaperServer";
                    case "getVersion" -> "1.20.1-test";
                    case "getBukkitVersion" -> "1.20.1-R0.1-SNAPSHOT";
                    default -> defaultValue(method.getReturnType());
                });
        Bukkit.setServer(bukkitServer);
    }

    @BeforeEach
    void resetServerTick() {
        SERVER_TICK.set(1000);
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

        SERVER_TICK.set(500);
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

        SERVER_TICK.set(501);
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

        SERVER_TICK.set(600);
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
        SERVER_TICK.set(602);
        byte[] second = RerollCodec.request(new RerollCodec.Request(42, 12));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, second);
        assertEquals(2, replies.size());
        assertEquals(RerollCodec.Deny.COOLDOWN, replies.get(1).deny());
        assertEquals(0, worldGetEntitiesCalls.get());
    }

    @Test
    void cooldownPersistsAcrossQuitAndCrossWorldFullTimeSkew() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("cooldownTicks", 6000);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        World worldA = proxyWorld(worldGetEntitiesCalls, new AtomicLong(1000L));
        World worldB = proxyWorld(worldGetEntitiesCalls, new AtomicLong(10000L));
        AtomicReference<World> currentWorld = new AtomicReference<>(worldA);

        Villager villager = proxyVillager(VILLAGER_ENTITY_ID, true, currentWorld);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "Tester", currentWorld, true,
                simpleView(proxyMerchantInventory(villager)), replies);

        // Baseline: request 1 succeeds, immediate request 2 is denied with COOLDOWN.
        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, player, replies, 1));
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(harness.listener, player, replies, 2));

        // Bypass A: disconnect must not clear an active cooldown.
        harness.quit(player);
        assertTrue(harness.hasCooldownEntry(player.getUniqueId()));
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(harness.listener, player, replies, 3));

        // Bypass B: moving to a world with higher getFullTime() must not clear an active cooldown.
        SERVER_TICK.set(1001);
        currentWorld.set(worldB);
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(harness.listener, player, replies, 4));

        // Advancing the monotonic server clock past cooldownTicks allows the next reroll.
        SERVER_TICK.set(7000);
        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, player, replies, 5));
        assertEquals(0, worldGetEntitiesCalls.get());
    }

    @Test
    void backwardWorldTimeDoesNotStallCooldownExpiration() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("cooldownTicks", 6000);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        AtomicLong worldFullTime = new AtomicLong(5000L);
        World world = proxyWorld(worldGetEntitiesCalls, worldFullTime);
        AtomicReference<World> currentWorld = new AtomicReference<>(world);

        Villager villager = proxyVillager(VILLAGER_ENTITY_ID, true, currentWorld);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "TimeSetter", currentWorld, true,
                simpleView(proxyMerchantInventory(villager)), replies);

        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, player, replies, 1));

        // /time set 0 moves world fullTime backward, while server ticks advance normally.
        worldFullTime.set(0L);
        SERVER_TICK.set(6999);
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(harness.listener, player, replies, 2));

        SERVER_TICK.set(7000);
        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, player, replies, 3));
    }

    @Test
    void onQuitPrunesExpiredEntriesWithoutRemovingActiveCooldowns() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("cooldownTicks", 6000);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        World world = proxyWorld(worldGetEntitiesCalls, new AtomicLong(1000L));
        AtomicReference<World> currentWorld = new AtomicReference<>(world);

        Villager villager = proxyVillager(VILLAGER_ENTITY_ID, true, currentWorld);
        MerchantInventory merchantInventory = proxyMerchantInventory(villager);

        List<RerollCodec.Result> repliesA = new ArrayList<>();
        Player playerA = proxyPlayer(
                UUID.randomUUID(), "PlayerA", currentWorld, true,
                simpleView(merchantInventory), repliesA);
        List<RerollCodec.Result> repliesB = new ArrayList<>();
        Player playerB = proxyPlayer(
                UUID.randomUUID(), "PlayerB", currentWorld, true,
                simpleView(merchantInventory), repliesB);

        // Player A rerolls at tick 1000 and disconnects while still cooling down.
        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, playerA, repliesA, 1));
        SERVER_TICK.set(1500);
        harness.quit(playerA);
        assertTrue(harness.hasCooldownEntry(playerA.getUniqueId()));

        // Player B rerolls at tick 6500.
        SERVER_TICK.set(6500);
        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, playerB, repliesB, 2));

        // At tick 7000, Player A's cooldown has expired while Player B's is still active.
        SERVER_TICK.set(7000);
        harness.quit(playerB);
        assertFalse(harness.hasCooldownEntry(playerA.getUniqueId()), "expired offline entry should be pruned");
        assertTrue(harness.hasCooldownEntry(playerB.getUniqueId()), "active cooldown entry should be preserved");

        // At tick 12500, Player B's cooldown has also expired and is pruned on quit.
        SERVER_TICK.set(12500);
        harness.quit(playerB);
        assertFalse(harness.hasCooldownEntry(playerB.getUniqueId()), "expired quitting player entry should be pruned");
    }

    @Test
    void loweringCooldownTicksInConfigTakesEffectImmediately() {
        Harness harness = createHarness();
        harness.plugin.getConfig().set("cooldownTicks", 6000);

        AtomicInteger worldGetEntitiesCalls = new AtomicInteger();
        World world = proxyWorld(worldGetEntitiesCalls, new AtomicLong(1000L));
        AtomicReference<World> currentWorld = new AtomicReference<>(world);

        Villager villager = proxyVillager(VILLAGER_ENTITY_ID, true, currentWorld);
        List<RerollCodec.Result> replies = new ArrayList<>();
        Player player = proxyPlayer(
                UUID.randomUUID(), "AdminTest", currentWorld, true,
                simpleView(proxyMerchantInventory(villager)), replies);

        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, player, replies, 1));

        SERVER_TICK.set(1010);
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(harness.listener, player, replies, 2));

        harness.plugin.getConfig().set("cooldownTicks", 10);
        SERVER_TICK.set(1011);
        assertEquals(RerollCodec.Deny.OK, sendRequest(harness.listener, player, replies, 3));
    }

    private static RerollCodec.Deny sendRequest(
            PluginMessageListener listener,
            Player player,
            List<RerollCodec.Result> replies,
            int nonce) {
        int before = replies.size();
        byte[] packet = RerollCodec.request(new RerollCodec.Request(VILLAGER_ENTITY_ID, nonce));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        assertEquals(before + 1, replies.size(), "expected a reply packet");
        RerollCodec.Result result = replies.get(replies.size() - 1);
        assertEquals(nonce, result.nonce());
        return result.deny();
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

        boolean hasCooldownEntry(UUID playerId) {
            try {
                Method method = plugin.getClass().getDeclaredMethod("hasCooldownEntry", UUID.class);
                method.setAccessible(true);
                return (boolean) method.invoke(plugin, playerId);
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
                    case "getCurrentTick" -> SERVER_TICK.get();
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
            if (name.equals(PaperRerollerPlugin.class.getName())) {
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
        return proxyVillager(entityId, valid, new AtomicReference<>(world), location);
    }

    private static Villager proxyVillager(int entityId, boolean valid, AtomicReference<World> worldRef) {
        return proxyVillager(entityId, valid, worldRef, null);
    }

    private static Villager proxyVillager(
            int entityId,
            boolean valid,
            AtomicReference<World> worldRef,
            Location fixedLocation) {
        AtomicReference<Villager.Profession> profession = new AtomicReference<>(Villager.Profession.LIBRARIAN);
        AtomicReference<Villager.Type> type = new AtomicReference<>(Villager.Type.PLAINS);
        AtomicInteger level = new AtomicInteger(1);
        AtomicInteger xp = new AtomicInteger(0);
        MerchantRecipe freshRecipe = new MerchantRecipe(new ItemStack(Material.BOOK), 0, 12, false);
        AtomicReference<List<MerchantRecipe>> recipes = new AtomicReference<>(List.of(freshRecipe));

        return (Villager) Proxy.newProxyInstance(
                Villager.class.getClassLoader(),
                new Class<?>[] { Villager.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getEntityId" -> entityId;
                    case "isValid" -> valid;
                    case "getWorld" -> worldRef.get();
                    case "getLocation" -> fixedLocation != null
                            ? fixedLocation
                            : new Location(worldRef.get(), 0.0, 64.0, 0.0);
                    case "getProfession" -> profession.get();
                    case "setProfession" -> {
                        Villager.Profession next = (Villager.Profession) args[0];
                        profession.set(next);
                        if (next != Villager.Profession.NONE && next != Villager.Profession.NITWIT) {
                            recipes.set(List.of(new MerchantRecipe(new ItemStack(Material.BOOK), 0, 12, false)));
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
                        recipes.set(new ArrayList<>(next));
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
        return proxyPlayer(uuid, name, new AtomicReference<>(world), hasPermission, openInventory, replies, location);
    }

    private static Player proxyPlayer(
            UUID uuid,
            String name,
            AtomicReference<World> worldRef,
            boolean hasPermission,
            InventoryView openInventory,
            List<RerollCodec.Result> replies) {
        return proxyPlayer(uuid, name, worldRef, hasPermission, openInventory, replies, null);
    }

    private static Player proxyPlayer(
            UUID uuid,
            String name,
            AtomicReference<World> worldRef,
            boolean hasPermission,
            InventoryView openInventory,
            List<RerollCodec.Result> replies,
            Location fixedLocation) {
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
                    case "getWorld" -> worldRef.get();
                    case "getLocation" -> fixedLocation != null
                            ? fixedLocation
                            : new Location(worldRef.get(), 1.0, 64.0, 0.0);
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
