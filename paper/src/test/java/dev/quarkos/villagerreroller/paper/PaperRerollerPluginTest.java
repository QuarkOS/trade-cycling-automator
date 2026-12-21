package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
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
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaperRerollerPluginTest {
    private static final int VILLAGER_ENTITY_ID = 42;

    private static final AtomicInteger SERVER_TICK = new AtomicInteger();
    private static final AtomicReference<PluginMessageListener> INCOMING_LISTENER = new AtomicReference<>();
    private static Server server;

    private PaperRerollerPlugin plugin;
    private PluginMessageListener listener;

    @BeforeAll
    static void initBukkitServer() {
        Logger logger = Logger.getLogger("PaperRerollerPluginTest");
        Messenger messenger = (Messenger) Proxy.newProxyInstance(
                Messenger.class.getClassLoader(),
                new Class<?>[]{Messenger.class},
                (proxy, method, args) -> {
                    if ("registerIncomingPluginChannel".equals(method.getName()) && args != null && args.length >= 3) {
                        INCOMING_LISTENER.set((PluginMessageListener) args[2]);
                    }
                    return defaultValue(method.getReturnType());
                });
        PluginManager pluginManager = (PluginManager) Proxy.newProxyInstance(
                PluginManager.class.getClassLoader(),
                new Class<?>[]{PluginManager.class},
                (proxy, method, args) -> defaultValue(method.getReturnType()));
        BukkitScheduler scheduler = (BukkitScheduler) Proxy.newProxyInstance(
                BukkitScheduler.class.getClassLoader(),
                new Class<?>[]{BukkitScheduler.class},
                (proxy, method, args) -> defaultValue(method.getReturnType()));

        server = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(),
                new Class<?>[]{Server.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentTick" -> SERVER_TICK.get();
                    case "getMessenger" -> messenger;
                    case "getPluginManager" -> pluginManager;
                    case "getScheduler" -> scheduler;
                    case "getLogger" -> logger;
                    case "getName" -> "TestPaperServer";
                    case "getVersion" -> "1.20.1-test";
                    case "getBukkitVersion" -> "1.20.1-R0.1-SNAPSHOT";
                    default -> defaultValue(method.getReturnType());
                });
        Bukkit.setServer(server);
    }

    @BeforeEach
    void setUp(@TempDir File dataFolder) throws Exception {
        SERVER_TICK.set(1000);
        INCOMING_LISTENER.set(null);

        plugin = newTestPlugin(dataFolder);
        plugin.onEnable();
        plugin.getConfig().set("cooldownTicks", 6000);

        listener = INCOMING_LISTENER.get();
        assertNotNull(listener, "onEnable must register the incoming plugin channel listener");
    }

    private static PaperRerollerPlugin newTestPlugin(File dataFolder) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        Method allocateInstance = unsafeClass.getMethod("allocateInstance", Class.class);

        PaperRerollerPlugin instance = (PaperRerollerPlugin) allocateInstance.invoke(unsafe, PaperRerollerPlugin.class);
        PluginDescriptionFile description = new PluginDescriptionFile(
                "villager_reroller",
                "1.0.0",
                PaperRerollerPlugin.class.getName());
        setField(JavaPlugin.class, instance, "server", server);
        setField(JavaPlugin.class, instance, "description", description);
        setField(JavaPlugin.class, instance, "pluginMeta", description);
        setField(JavaPlugin.class, instance, "dataFolder", dataFolder);
        setField(JavaPlugin.class, instance, "file", new File(dataFolder, "plugin.jar"));
        setField(JavaPlugin.class, instance, "configFile", new File(dataFolder, "config.yml"));
        setField(JavaPlugin.class, instance, "classLoader", PaperRerollerPlugin.class.getClassLoader());
        setField(JavaPlugin.class, instance, "logger", Logger.getLogger("PaperRerollerPluginTest"));
        setField(PaperRerollerPlugin.class, instance, "lastTick", new ConcurrentHashMap<UUID, Long>());
        return instance;
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    @SuppressWarnings("deprecation")
    void cooldownPersistsAcrossQuitAndCrossWorldFullTimeSkew() {
        AtomicLong worldAFullTime = new AtomicLong(1000L);
        AtomicLong worldBFullTime = new AtomicLong(10000L);
        List<Entity> worldAEntities = new ArrayList<>();
        List<Entity> worldBEntities = new ArrayList<>();

        World worldA = mockWorld("world_a", worldAFullTime, worldAEntities);
        World worldB = mockWorld("world_b", worldBFullTime, worldBEntities);

        AtomicReference<World> currentWorld = new AtomicReference<>(worldA);
        Villager villager = mockVillager(VILLAGER_ENTITY_ID, currentWorld);
        worldAEntities.add(villager);
        worldBEntities.add(villager);

        List<byte[]> replies = new ArrayList<>();
        Player player = mockPlayer(UUID.randomUUID(), "Tester", currentWorld, villager, replies);

        // Baseline: request 1 succeeds, immediate request 2 is denied with COOLDOWN.
        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, player, replies, 1));
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(listener, player, replies, 2));

        // Bypass A: disconnect must not clear an active cooldown.
        plugin.onQuit(new PlayerQuitEvent(player, "disconnect"));
        assertTrue(plugin.hasCooldownEntry(player.getUniqueId()));
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(listener, player, replies, 3));

        // Bypass B: moving to a world with higher getFullTime() must not clear an active cooldown.
        currentWorld.set(worldB);
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(listener, player, replies, 4));

        // Advancing the monotonic server clock past cooldownTicks allows the next reroll.
        SERVER_TICK.set(7000);
        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, player, replies, 5));
    }

    @Test
    void backwardWorldTimeDoesNotStallCooldownExpiration() {
        AtomicLong worldFullTime = new AtomicLong(5000L);
        List<Entity> entities = new ArrayList<>();
        World world = mockWorld("overworld", worldFullTime, entities);
        AtomicReference<World> currentWorld = new AtomicReference<>(world);

        Villager villager = mockVillager(VILLAGER_ENTITY_ID, currentWorld);
        entities.add(villager);
        List<byte[]> replies = new ArrayList<>();
        Player player = mockPlayer(UUID.randomUUID(), "TimeSetter", currentWorld, villager, replies);

        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, player, replies, 1));

        // /time set 0 moves world fullTime backward, while server ticks advance normally.
        worldFullTime.set(0L);
        SERVER_TICK.set(6999);
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(listener, player, replies, 2));

        SERVER_TICK.set(7000);
        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, player, replies, 3));
    }

    @Test
    @SuppressWarnings("deprecation")
    void onQuitPrunesExpiredEntriesWithoutRemovingActiveCooldowns() {
        AtomicLong worldFullTime = new AtomicLong(1000L);
        List<Entity> entities = new ArrayList<>();
        World world = mockWorld("overworld", worldFullTime, entities);
        AtomicReference<World> currentWorld = new AtomicReference<>(world);

        Villager villager = mockVillager(VILLAGER_ENTITY_ID, currentWorld);
        entities.add(villager);

        List<byte[]> repliesA = new ArrayList<>();
        Player playerA = mockPlayer(UUID.randomUUID(), "PlayerA", currentWorld, villager, repliesA);
        List<byte[]> repliesB = new ArrayList<>();
        Player playerB = mockPlayer(UUID.randomUUID(), "PlayerB", currentWorld, villager, repliesB);

        // Player A rerolls at tick 1000 and disconnects while still cooling down.
        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, playerA, repliesA, 1));
        SERVER_TICK.set(1500);
        plugin.onQuit(new PlayerQuitEvent(playerA, "disconnect"));
        assertTrue(plugin.hasCooldownEntry(playerA.getUniqueId()));

        // Player B rerolls at tick 6500.
        SERVER_TICK.set(6500);
        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, playerB, repliesB, 2));

        // At tick 7000, Player A's cooldown has expired while Player B's is still active.
        SERVER_TICK.set(7000);
        plugin.onQuit(new PlayerQuitEvent(playerB, "disconnect"));
        assertFalse(plugin.hasCooldownEntry(playerA.getUniqueId()), "expired offline entry should be pruned");
        assertTrue(plugin.hasCooldownEntry(playerB.getUniqueId()), "active cooldown entry should be preserved");

        // At tick 12500, Player B's cooldown has also expired and is pruned on quit.
        SERVER_TICK.set(12500);
        plugin.onQuit(new PlayerQuitEvent(playerB, "disconnect"));
        assertFalse(plugin.hasCooldownEntry(playerB.getUniqueId()), "expired quitting player entry should be pruned");
    }

    @Test
    void loweringCooldownTicksInConfigTakesEffectImmediately() {
        AtomicLong worldFullTime = new AtomicLong(1000L);
        List<Entity> entities = new ArrayList<>();
        World world = mockWorld("overworld", worldFullTime, entities);
        AtomicReference<World> currentWorld = new AtomicReference<>(world);

        Villager villager = mockVillager(VILLAGER_ENTITY_ID, currentWorld);
        entities.add(villager);
        List<byte[]> replies = new ArrayList<>();
        Player player = mockPlayer(UUID.randomUUID(), "AdminTest", currentWorld, villager, replies);

        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, player, replies, 1));

        SERVER_TICK.set(1010);
        assertEquals(RerollCodec.Deny.COOLDOWN, sendRequest(listener, player, replies, 2));

        plugin.getConfig().set("cooldownTicks", 10);
        assertEquals(RerollCodec.Deny.OK, sendRequest(listener, player, replies, 3));
    }

    private static RerollCodec.Deny sendRequest(
            PluginMessageListener listener,
            Player player,
            List<byte[]> replies,
            int nonce) {
        int before = replies.size();
        byte[] packet = RerollCodec.request(new RerollCodec.Request(VILLAGER_ENTITY_ID, nonce));
        listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        assertEquals(before + 1, replies.size(), "expected a reply packet");
        Object decoded = RerollCodec.decode(replies.get(replies.size() - 1));
        RerollCodec.Result result = assertInstanceOf(RerollCodec.Result.class, decoded);
        assertEquals(nonce, result.nonce());
        return result.deny();
    }

    private static World mockWorld(String name, AtomicLong fullTime, List<Entity> entities) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getFullTime" -> fullTime.get();
                    case "getEntities" -> entities;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Villager mockVillager(int entityId, AtomicReference<World> worldRef) {
        AtomicReference<Villager.Profession> profession = new AtomicReference<>(Villager.Profession.LIBRARIAN);
        AtomicReference<Villager.Type> type = new AtomicReference<>(Villager.Type.PLAINS);
        AtomicInteger level = new AtomicInteger(1);
        AtomicInteger xp = new AtomicInteger(0);
        MerchantRecipe freshRecipe = new MerchantRecipe(new ItemStack(Material.BOOK), 12);
        AtomicReference<List<MerchantRecipe>> recipes = new AtomicReference<>(List.of(freshRecipe));

        return (Villager) Proxy.newProxyInstance(
                Villager.class.getClassLoader(),
                new Class<?>[]{Villager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getEntityId" -> entityId;
                    case "isValid" -> true;
                    case "getProfession" -> profession.get();
                    case "setProfession" -> {
                        Villager.Profession next = (Villager.Profession) args[0];
                        profession.set(next);
                        if (next != Villager.Profession.NONE && next != Villager.Profession.NITWIT) {
                            recipes.set(List.of(freshRecipe));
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
                    case "getWorld" -> worldRef.get();
                    case "getLocation" -> new Location(worldRef.get(), 0.0, 64.0, 0.0);
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Player mockPlayer(
            UUID uuid,
            String name,
            AtomicReference<World> worldRef,
            Villager tradingVillager,
            List<byte[]> replies) {
        MerchantInventory merchantInventory = (MerchantInventory) Proxy.newProxyInstance(
                MerchantInventory.class.getClassLoader(),
                new Class<?>[]{MerchantInventory.class},
                (proxy, method, args) -> {
                    if ("getMerchant".equals(method.getName())) {
                        return tradingVillager;
                    }
                    return defaultValue(method.getReturnType());
                });
        InventoryView openInventory = new InventoryView() {
            @Override
            public org.bukkit.inventory.Inventory getTopInventory() {
                return merchantInventory;
            }

            @Override
            public org.bukkit.inventory.Inventory getBottomInventory() {
                return null;
            }

            @Override
            public org.bukkit.entity.HumanEntity getPlayer() {
                return null;
            }

            @Override
            public org.bukkit.event.inventory.InventoryType getType() {
                return org.bukkit.event.inventory.InventoryType.MERCHANT;
            }

            @Override
            public String getTitle() {
                return "Villager";
            }

            @Override
            public String getOriginalTitle() {
                return "Villager";
            }

            @Override
            public void setTitle(String title) {
            }
        };
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[]{PlayerInventory.class},
                (proxy, method, args) -> {
                    if ("getContents".equals(method.getName())) {
                        return new ItemStack[0];
                    }
                    return defaultValue(method.getReturnType());
                });

        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "isOnline" -> true;
                    case "getWorld" -> worldRef.get();
                    case "getLocation" -> new Location(worldRef.get(), 1.0, 64.0, 0.0);
                    case "getOpenInventory" -> openInventory;
                    case "getInventory" -> inventory;
                    case "getTotalExperience" -> 0;
                    case "getListeningPluginChannels" -> Set.of(RerollCodec.CHANNEL);
                    case "sendPluginMessage" -> {
                        replies.add(((byte[]) args[2]).clone());
                        yield null;
                    }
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
