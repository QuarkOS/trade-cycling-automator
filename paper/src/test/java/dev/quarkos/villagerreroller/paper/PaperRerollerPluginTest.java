package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaperRerollerPluginTest {
    private static Harness activeHarness;
    private static Server serverProxy;

    private Harness harness;
    private PluginMessageListener listener;
    private World worldA;
    private World worldB;
    private WorldState worldAState;
    private VillagerState villagerState;
    private Villager villager;
    private PlayerState playerAState;
    private Player playerA;
    private Player playerB;

    @BeforeAll
    static void installServer() {
        serverProxy = proxy(Server.class, (self, method, args) -> switch (method.getName()) {
            case "getMessenger" -> activeHarness.messenger;
            case "getPluginManager" -> activeHarness.pluginManager;
            case "getScheduler" -> activeHarness.scheduler;
            case "getLogger" -> Logger.getLogger("TestServer");
            case "getName" -> "TestServer";
            case "getVersion" -> "1.20.1-TEST";
            case "getBukkitVersion" -> "1.20.1-R0.1-SNAPSHOT";
            case "equals" -> self == args[0];
            case "hashCode" -> System.identityHashCode(self);
            case "toString" -> "TestServerProxy";
            default -> defaultValue(method.getReturnType());
        });
        Bukkit.setServer(serverProxy);
    }

    @BeforeEach
    void setUp(@TempDir Path tempDir) throws Exception {
        harness = new Harness();
        activeHarness = harness;

        PaperRerollerPlugin plugin = allocatePlugin(tempDir);
        plugin.onEnable();
        listener = harness.incomingListener;

        worldAState = new WorldState("worldA", 100L);
        worldA = createWorld(worldAState);
        worldB = createWorld(new WorldState("worldB", 100L));

        villagerState = new VillagerState(42, worldA, 0.0, 64.0, 0.0);
        villager = createVillager(villagerState);
        worldAState.entities.add(villager);

        playerAState = new PlayerState("PlayerA", worldA, 2.0, 64.0, 0.0);
        playerA = createPlayer(playerAState);
        playerAState.topInventory = createMerchantInventory(villager);
        villagerState.trader = playerA;

        PlayerState playerBState = new PlayerState("PlayerB", worldA, 1.0, 64.0, 0.0);
        playerB = createPlayer(playerBState);
    }

    @Test
    void normalInRangePlayerReopensMerchantWithoutForce() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 1));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        assertEquals(RerollCodec.Deny.OK, lastDeny(playerAState));

        runScheduledTasks();

        assertEquals(1, playerAState.closeInventoryCalls);
        assertEquals(1, playerAState.openMerchantCalls.size());
        OpenMerchantCall call = playerAState.openMerchantCalls.get(0);
        assertEquals(villager, call.merchant());
        assertFalse(call.force(), "openMerchant must never use force=true");
    }

    @Test
    void crossWorldTeleportAndClosedInventorySkipsDeferredReopen() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 2));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        playerAState.topInventory = null;
        playerAState.world = worldB;
        playerAState.x = 10000.0;
        playerAState.z = 10000.0;

        assertDoesNotThrow(this::runScheduledTasks);

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void crossWorldTeleportWithStaleInventorySkipsDeferredReopenWithoutThrowing() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 3));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        playerAState.world = worldB;
        playerAState.x = 10000.0;
        playerAState.z = 10000.0;

        assertDoesNotThrow(this::runScheduledTasks);

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void movingOutOfRangeInSameWorldSkipsDeferredReopen() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 4));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        playerAState.x = 25.0;

        runScheduledTasks();

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void anotherPlayerTakingOwnershipSkipsDeferredReopen() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 5));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        villagerState.trader = playerB;

        runScheduledTasks();

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void closingTradeMenuBeforeNextTickSkipsDeferredReopen() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 6));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        playerAState.topInventory = null;

        runScheduledTasks();

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void villagerLosingProfessionOrBecomingInvalidSkipsDeferredReopen() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 7));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        villagerState.profession = Villager.Profession.NONE;

        runScheduledTasks();

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());

        villagerState.profession = Villager.Profession.LIBRARIAN;
        worldAState.fullTime += 5L;

        byte[] request2 = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 8));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request2);

        assertEquals(1, harness.scheduledTasks.size());
        villagerState.valid = false;

        runScheduledTasks();

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void initialValidationRejectsWhenAnotherPlayerIsActiveTrader() {
        villagerState.trader = playerB;

        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 9));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(RerollCodec.Deny.NOT_TRADING, lastDeny(playerAState));
        assertTrue(harness.scheduledTasks.isEmpty());
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void playerDisconnectingBeforeNextTickSkipsDeferredReopen() {
        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 10));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        playerAState.online = false;

        runScheduledTasks();

        assertEquals(0, playerAState.closeInventoryCalls);
        assertTrue(playerAState.openMerchantCalls.isEmpty());
    }

    @Test
    void nullVillagerTraderStillAllowsReopenWhenPlayerHoldsMerchantInventory() {
        villagerState.trader = null;

        byte[] request = RerollCodec.request(new RerollCodec.Request(villagerState.entityId, 11));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, playerA, request);

        assertEquals(1, harness.scheduledTasks.size());
        assertEquals(RerollCodec.Deny.OK, lastDeny(playerAState));

        runScheduledTasks();

        assertEquals(1, playerAState.closeInventoryCalls);
        assertEquals(1, playerAState.openMerchantCalls.size());
        assertEquals(villager, playerAState.openMerchantCalls.get(0).merchant());
        assertFalse(playerAState.openMerchantCalls.get(0).force());
    }

    private static PaperRerollerPlugin allocatePlugin(Path tempDir) throws Exception {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Unsafe unsafe = (Unsafe) theUnsafe.get(null);
        PaperRerollerPlugin plugin = (PaperRerollerPlugin) unsafe.allocateInstance(PaperRerollerPlugin.class);

        File dataFolder = tempDir.toFile();
        File configFile = new File(dataFolder, "config.yml");
        YamlConfiguration config;
        try (InputStream in = PaperRerollerPlugin.class.getResourceAsStream("/config.yml")) {
            if (in != null) {
                config = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
            } else {
                config = new YamlConfiguration();
            }
        }
        Files.writeString(configFile.toPath(), config.saveToString(), StandardCharsets.UTF_8);

        setField(PaperRerollerPlugin.class, plugin, "lastTick", new ConcurrentHashMap<>());
        setField(JavaPlugin.class, plugin, "server", serverProxy);
        setField(JavaPlugin.class, plugin, "logger", Logger.getLogger("VillagerRerollerTest"));
        setField(JavaPlugin.class, plugin, "dataFolder", dataFolder);
        setField(JavaPlugin.class, plugin, "configFile", configFile);
        setField(JavaPlugin.class, plugin, "newConfig", config);
        setField(JavaPlugin.class, plugin, "classLoader", PaperRerollerPlugin.class.getClassLoader());
        return plugin;
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void runScheduledTasks() {
        List<Runnable> tasks = new ArrayList<>(harness.scheduledTasks);
        harness.scheduledTasks.clear();
        for (Runnable task : tasks) {
            task.run();
        }
    }

    private static RerollCodec.Deny lastDeny(PlayerState state) {
        byte[] last = state.sentMessages.get(state.sentMessages.size() - 1);
        RerollCodec.Result result = (RerollCodec.Result) RerollCodec.decode(last);
        return result.deny();
    }

    private static World createWorld(WorldState state) {
        return proxy(World.class, (self, method, args) -> switch (method.getName()) {
            case "getName" -> state.name;
            case "getEntities" -> new ArrayList<>(state.entities);
            case "getFullTime" -> state.fullTime;
            case "equals" -> self == args[0];
            case "hashCode" -> System.identityHashCode(self);
            case "toString" -> "World(" + state.name + ")";
            default -> defaultValue(method.getReturnType());
        });
    }

    private static Villager createVillager(VillagerState state) {
        return proxy(Villager.class, (self, method, args) -> switch (method.getName()) {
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

    private static MerchantInventory createMerchantInventory(Merchant merchant) {
        return proxy(MerchantInventory.class, (self, method, args) -> switch (method.getName()) {
            case "getMerchant" -> merchant;
            case "equals" -> self == args[0];
            case "hashCode" -> System.identityHashCode(self);
            case "toString" -> "MerchantInventory(" + merchant + ")";
            default -> defaultValue(method.getReturnType());
        });
    }

    private Player createPlayer(PlayerState state) {
        return proxy(Player.class, (self, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> state.uuid;
            case "getName" -> state.name;
            case "isOnline" -> state.online;
            case "getWorld" -> state.world;
            case "getLocation" -> new Location(state.world, state.x, state.y, state.z);
            case "getOpenInventory" -> new TestInventoryView((HumanEntity) self, state);
            case "getInventory" -> proxy(PlayerInventory.class, (invSelf, invMethod, invArgs) ->
                    "getContents".equals(invMethod.getName()) ? new ItemStack[0] : defaultValue(invMethod.getReturnType()));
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

    @FunctionalInterface
    private interface Handler {
        Object invoke(Object self, java.lang.reflect.Method method, Object[] args) throws Throwable;
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                handler::invoke
        );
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
            return 0.0;
        }
        if (returnType == char.class) {
            return '\0';
        }
        return null;
    }

    private record OpenMerchantCall(Merchant merchant, boolean force) {
    }

    private static final class Harness {
        final List<Runnable> scheduledTasks = new ArrayList<>();
        PluginMessageListener incomingListener;

        final Messenger messenger = proxy(Messenger.class, (self, method, args) -> {
            if ("registerIncomingPluginChannel".equals(method.getName())) {
                incomingListener = (PluginMessageListener) args[2];
                return null;
            }
            return defaultValue(method.getReturnType());
        });

        final PluginManager pluginManager = proxy(PluginManager.class, (self, method, args) ->
                defaultValue(method.getReturnType()));

        final BukkitScheduler scheduler = proxy(BukkitScheduler.class, (self, method, args) -> {
            if ("runTask".equals(method.getName()) && args != null && args.length >= 2 && args[1] instanceof Runnable task) {
                scheduledTasks.add(task);
                return null;
            }
            return defaultValue(method.getReturnType());
        });
    }

    private static final class WorldState {
        final String name;
        final List<Entity> entities = new ArrayList<>();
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
