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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaperRerollerPluginTest {

    @TempDir
    Path tempDir;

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
        assertFalse(harness.scheduledTasks.isEmpty(), "reopen merchant task should be scheduled");

        // Next tick is still within cooldownTicks=5 -> returns COOLDOWN
        tick.set(602L);
        byte[] second = RerollCodec.request(new RerollCodec.Request(42, 12));
        harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, second);
        assertEquals(2, replies.size());
        assertEquals(RerollCodec.Deny.COOLDOWN, replies.get(1).deny());
        assertEquals(0, worldGetEntitiesCalls.get());
    }

    @Test
    void normalInRangePlayerReopensMerchantWithoutForce() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 1));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        assertEquals(RerollCodec.Deny.OK, lastDeny(fixture.playerAState));

        fixture.harness.runScheduledTasks();

        assertEquals(1, fixture.playerAState.closeInventoryCalls);
        assertEquals(1, fixture.playerAState.openMerchantCalls.size());
        OpenMerchantCall call = fixture.playerAState.openMerchantCalls.get(0);
        assertEquals(fixture.villager, call.merchant());
        assertFalse(call.force(), "openMerchant must never use force=true");
    }

    @Test
    void crossWorldTeleportAndClosedInventorySkipsDeferredReopen() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 2));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.playerAState.topInventory = null;
        fixture.playerAState.world = fixture.worldB;
        fixture.playerAState.x = 10000.0;
        fixture.playerAState.z = 10000.0;

        assertDoesNotThrow(fixture.harness::runScheduledTasks);

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void crossWorldTeleportWithStaleInventorySkipsDeferredReopenWithoutThrowing() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 3));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.playerAState.world = fixture.worldB;
        fixture.playerAState.x = 10000.0;
        fixture.playerAState.z = 10000.0;

        assertDoesNotThrow(fixture.harness::runScheduledTasks);

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void movingOutOfRangeInSameWorldSkipsDeferredReopen() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 4));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.playerAState.x = 25.0;

        fixture.harness.runScheduledTasks();

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void anotherPlayerTakingOwnershipSkipsDeferredReopen() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 5));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.villagerState.trader = fixture.playerB;

        fixture.harness.runScheduledTasks();

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void closingTradeMenuBeforeNextTickSkipsDeferredReopen() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 6));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.playerAState.topInventory = null;

        fixture.harness.runScheduledTasks();

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void villagerLosingProfessionOrBecomingInvalidSkipsDeferredReopen() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 7));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.villagerState.profession = Villager.Profession.NONE;

        fixture.harness.runScheduledTasks();

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());

        fixture.villagerState.profession = Villager.Profession.LIBRARIAN;
        fixture.worldAState.fullTime += 5L;

        byte[] request2 = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 8));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request2);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.villagerState.valid = false;

        fixture.harness.runScheduledTasks();

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void initialValidationRejectsWhenAnotherPlayerIsActiveTrader() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        fixture.villagerState.trader = fixture.playerB;

        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 9));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(RerollCodec.Deny.NOT_TRADING, lastDeny(fixture.playerAState));
        assertTrue(fixture.harness.scheduledTasks.isEmpty());
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void playerDisconnectingBeforeNextTickSkipsDeferredReopen() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 10));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        fixture.playerAState.online = false;

        fixture.harness.runScheduledTasks();

        assertEquals(0, fixture.playerAState.closeInventoryCalls);
        assertTrue(fixture.playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void nullVillagerTraderStillAllowsReopenWhenPlayerHoldsMerchantInventory() {
        ReopenFixture fixture = new ReopenFixture(createHarness());
        fixture.villagerState.trader = null;

        byte[] request = RerollCodec.request(new RerollCodec.Request(fixture.villagerState.entityId, 11));
        fixture.harness.listener.onPluginMessageReceived(RerollCodec.CHANNEL, fixture.playerA, request);

        assertEquals(1, fixture.harness.scheduledTasks.size());
        assertEquals(RerollCodec.Deny.OK, lastDeny(fixture.playerAState));

        fixture.harness.runScheduledTasks();

        assertEquals(1, fixture.playerAState.closeInventoryCalls);
        assertEquals(1, fixture.playerAState.openMerchantCalls.size());
        assertEquals(fixture.villager, fixture.playerAState.openMerchantCalls.get(0).merchant());
        assertFalse(fixture.playerAState.openMerchantCalls.get(0).force());
    }

    private record Harness(JavaPlugin plugin, PluginMessageListener listener, List<Runnable> scheduledTasks) {
        @SuppressWarnings("deprecation")
        void quit(Player player) {
            try {
                Method onQuit = plugin.getClass().getMethod("onQuit", PlayerQuitEvent.class);
                onQuit.invoke(plugin, new PlayerQuitEvent(player, (String) null));
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }

        void runScheduledTasks() {
            List<Runnable> tasks = new ArrayList<>(scheduledTasks);
            scheduledTasks.clear();
            for (Runnable task : tasks) {
                task.run();
            }
        }
    }

    private Harness createHarness() {
        AtomicReference<PluginMessageListener> capturedListener = new AtomicReference<>();
        List<Runnable> scheduledTasks = new ArrayList<>();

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
                    if ("runTask".equals(method.getName()) && args != null && args.length >= 2 && args[1] instanceof Runnable task) {
                        scheduledTasks.add(task);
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
            return new Harness(plugin, listener, scheduledTasks);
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

    private static final class ReopenFixture {
        final Harness harness;
        final WorldState worldAState;
        final World worldA;
        final World worldB;
        final VillagerState villagerState;
        final Villager villager;
        final PlayerState playerAState;
        final Player playerA;
        final Player playerB;

        ReopenFixture(Harness harness) {
            this.harness = harness;
            this.worldAState = new WorldState("worldA", 100L);
            this.worldA = createWorld(worldAState);
            this.worldB = createWorld(new WorldState("worldB", 100L));

            this.villagerState = new VillagerState(42, worldA, 0.0, 64.0, 0.0);
            this.villager = createVillager(villagerState);

            this.playerAState = new PlayerState("PlayerA", worldA, 2.0, 64.0, 0.0);
            this.playerA = createPlayer(playerAState, villagerState);
            this.playerAState.topInventory = proxyMerchantInventory(villager);
            this.villagerState.trader = playerA;

            PlayerState playerBState = new PlayerState("PlayerB", worldA, 1.0, 64.0, 0.0);
            this.playerB = createPlayer(playerBState, villagerState);
        }
    }

    private static RerollCodec.Deny lastDeny(PlayerState state) {
        byte[] last = state.sentMessages.get(state.sentMessages.size() - 1);
        RerollCodec.Result result = (RerollCodec.Result) RerollCodec.decode(last);
        return result.deny();
    }

    private static World createWorld(WorldState state) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] { World.class },
                (self, method, args) -> switch (method.getName()) {
                    case "getName" -> state.name;
                    case "getFullTime" -> state.fullTime;
                    case "equals" -> self == args[0];
                    case "hashCode" -> System.identityHashCode(self);
                    case "toString" -> "World(" + state.name + ")";
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Villager createVillager(VillagerState state) {
        return (Villager) Proxy.newProxyInstance(
                Villager.class.getClassLoader(),
                new Class<?>[] { Villager.class },
                (self, method, args) -> switch (method.getName()) {
                    case "getEntityId" -> state.entityId;
                    case "isValid" -> state.valid;
                    case "getWorld" -> state.world;
                    case "getLocation" -> new Location(state.world, state.x, state.y, state.z);
                    case "getProfession" -> state.profession;
                    case "setProfession" -> {
                        Villager.Profession profession = (Villager.Profession) args[0];
                        state.profession = profession;
                        if (profession != null
                                && profession != Villager.Profession.NONE
                                && profession != Villager.Profession.NITWIT) {
                            state.recipes = List.of(new MerchantRecipe(new ItemStack(Material.EMERALD), 12));
                        }
                        yield null;
                    }
                    case "getVillagerType" -> state.type;
                    case "setVillagerType" -> {
                        state.type = (Villager.Type) args[0];
                        yield null;
                    }
                    case "getVillagerLevel" -> state.level;
                    case "setVillagerLevel" -> {
                        state.level = (int) args[0];
                        yield null;
                    }
                    case "getVillagerExperience" -> state.experience;
                    case "setVillagerExperience" -> {
                        state.experience = (int) args[0];
                        yield null;
                    }
                    case "getRecipes" -> new ArrayList<>(state.recipes);
                    case "setRecipes" -> {
                        @SuppressWarnings("unchecked")
                        List<MerchantRecipe> recipes = (List<MerchantRecipe>) args[0];
                        state.recipes = new ArrayList<>(recipes);
                        yield null;
                    }
                    case "getTrader" -> state.trader;
                    case "equals" -> self == args[0];
                    case "hashCode" -> System.identityHashCode(self);
                    case "toString" -> "Villager(" + state.entityId + ")";
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Player createPlayer(PlayerState state, VillagerState villagerState) {
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[] { PlayerInventory.class },
                (invSelf, invMethod, invArgs) ->
                        "getContents".equals(invMethod.getName()) ? new ItemStack[0] : defaultValue(invMethod.getReturnType()));
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] { Player.class },
                (self, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> state.uuid;
                    case "getName" -> state.name;
                    case "isOnline" -> state.online;
                    case "getWorld" -> state.world;
                    case "getLocation" -> new Location(state.world, state.x, state.y, state.z);
                    case "getOpenInventory" -> new TestInventoryView((HumanEntity) self, state);
                    case "getInventory" -> inventory;
                    case "closeInventory" -> {
                        state.closeInventoryCalls++;
                        state.topInventory = null;
                        if (villagerState.trader == self) {
                            villagerState.trader = null;
                        }
                        yield null;
                    }
                    case "openMerchant" -> {
                        state.openMerchantCalls.add(new OpenMerchantCall((Merchant) args[0], (boolean) args[1]));
                        yield null;
                    }
                    case "getListeningPluginChannels" -> Set.of(RerollCodec.CHANNEL);
                    case "sendPluginMessage" -> {
                        state.sentMessages.add((byte[]) args[2]);
                        yield null;
                    }
                    case "hasPermission" -> true;
                    case "getTotalExperience" -> 0;
                    case "equals" -> self == args[0];
                    case "hashCode" -> System.identityHashCode(self);
                    case "toString" -> "Player(" + state.name + ")";
                    default -> defaultValue(method.getReturnType());
                });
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
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMerchant" -> merchant;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Villager proxyVillager(int entityId, boolean valid, World world, Location location) {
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
                    case "getWorld" -> world;
                    case "getLocation" -> location;
                    case "getProfession" -> profession.get();
                    case "setProfession" -> {
                        Villager.Profession next = (Villager.Profession) args[0];
                        profession.set(next);
                        if (next != Villager.Profession.NONE) {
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

    private record OpenMerchantCall(Merchant merchant, boolean force) {
    }

    private static final class WorldState {
        final String name;
        long fullTime;

        WorldState(String name, long fullTime) {
            this.name = name;
            this.fullTime = fullTime;
        }
    }

    private static final class VillagerState {
        final int entityId;
        World world;
        double x;
        double y;
        double z;
        boolean valid = true;
        Villager.Profession profession = Villager.Profession.LIBRARIAN;
        Villager.Type type = Villager.Type.PLAINS;
        int level = 1;
        int experience = 0;
        List<MerchantRecipe> recipes = List.of(new MerchantRecipe(new ItemStack(Material.EMERALD), 12));
        HumanEntity trader;

        VillagerState(int entityId, World world, double x, double y, double z) {
            this.entityId = entityId;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private static final class PlayerState {
        final UUID uuid = UUID.randomUUID();
        final String name;
        final List<byte[]> sentMessages = new ArrayList<>();
        final List<OpenMerchantCall> openMerchantCalls = new ArrayList<>();
        World world;
        double x;
        double y;
        double z;
        boolean online = true;
        Inventory topInventory;
        int closeInventoryCalls;

        PlayerState(String name, World world, double x, double y, double z) {
            this.name = name;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private static final class TestInventoryView extends InventoryView {
        private final HumanEntity player;
        private final PlayerState state;

        TestInventoryView(HumanEntity player, PlayerState state) {
            this.player = player;
            this.state = state;
        }

        @Override
        public Inventory getTopInventory() {
            return state.topInventory;
        }

        @Override
        public Inventory getBottomInventory() {
            return null;
        }

        @Override
        public HumanEntity getPlayer() {
            return player;
        }

        @Override
        public InventoryType getType() {
            return InventoryType.MERCHANT;
        }

        @Override
        public String getTitle() {
            return "Merchant";
        }

        @Override
        public String getOriginalTitle() {
            return "Merchant";
        }

        @Override
        public void setTitle(String title) {
        }
    }
}
