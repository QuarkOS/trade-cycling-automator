package dev.quarkos.villagerreroller.paper;

import dev.quarkos.villagerreroller.net.RerollCodec;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class PaperRerollerPluginTest {
    private static final AtomicReference<PluginMessageListener> CAPTURED_LISTENER = new AtomicReference<>();
    private static Server mockServer;

    @BeforeAll
    static void installMockServer() {
        Messenger messenger = proxy(Messenger.class, (proxy, method, args) -> {
            if ("registerIncomingPluginChannel".equals(method.getName()) && args != null && args.length >= 3) {
                CAPTURED_LISTENER.set((PluginMessageListener) args[2]);
            }
            return defaultValue(method.getReturnType());
        });
        PluginManager pluginManager = proxy(PluginManager.class, (proxy, method, args) -> defaultValue(method.getReturnType()));
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (proxy, method, args) -> defaultValue(method.getReturnType()));
        Logger logger = Logger.getLogger("PaperRerollerPluginTest");

        mockServer = proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getMessenger" -> messenger;
            case "getPluginManager" -> pluginManager;
            case "getScheduler" -> scheduler;
            case "getLogger" -> logger;
            case "getName" -> "TestPaper";
            case "getVersion" -> "1.20.1-test";
            case "getBukkitVersion" -> "1.20.1-R0.1-SNAPSHOT";
            default -> defaultValue(method.getReturnType());
        });

        if (Bukkit.getServer() == null) {
            Bukkit.setServer(mockServer);
        }
    }

    @Test
    void deniesRerollWhenActualXpIsZeroDespiteStaleTotalExperience(@TempDir Path tempDir) throws Exception {
        TestHarness harness = createHarness(tempDir, "xp", 10, 0, 0.0f, 7, 100);

        harness.sendRequest(42, 7);

        RerollCodec.Result result = harness.singleReply();
        assertEquals(7, result.nonce());
        assertEquals(RerollCodec.Deny.COST, result.deny());
        assertEquals(0, harness.professionResets.get());
        assertEquals(0, harness.xpDeltaTotal.get());
        assertEquals(0, harness.giveExpCalls.get());
    }

    @Test
    void handlesLevelZeroPartialProgressBarXp(@TempDir Path tempDir) throws Exception {
        // level=0, exp=0.5f, expToLevel=7 => round(3.5) = 4 actual XP points
        TestHarness insufficient = createHarness(tempDir.resolve("deny"), "xp", 5, 0, 0.5f, 7, 100);
        insufficient.sendRequest(42, 1);
        assertEquals(RerollCodec.Deny.COST, insufficient.singleReply().deny());
        assertEquals(0, insufficient.professionResets.get());

        TestHarness sufficient = createHarness(tempDir.resolve("ok"), "xp", 4, 0, 0.5f, 7, 0);
        sufficient.sendRequest(42, 2);
        assertEquals(RerollCodec.Deny.OK, sufficient.singleReply().deny());
        assertEquals(1, sufficient.professionResets.get());
        assertEquals(-4, sufficient.xpDeltaTotal.get());
    }

    @Test
    void handlesHighLevelXpCalculation(@TempDir Path tempDir) throws Exception {
        // level=32, exp=0.0f, expToLevel=127 => 4.5*32^2 - 162.5*32 + 2220 = 1628 XP
        TestHarness insufficient = createHarness(tempDir.resolve("high-deny"), "xp", 1629, 32, 0.0f, 127, 99999);
        insufficient.sendRequest(42, 3);
        assertEquals(RerollCodec.Deny.COST, insufficient.singleReply().deny());
        assertEquals(0, insufficient.professionResets.get());

        TestHarness sufficient = createHarness(tempDir.resolve("high-ok"), "xp", 1628, 32, 0.0f, 127, 0);
        sufficient.sendRequest(42, 4);
        assertEquals(RerollCodec.Deny.OK, sufficient.singleReply().deny());
        assertEquals(1, sufficient.professionResets.get());
        assertEquals(-1628, sufficient.xpDeltaTotal.get());
    }

    @Test
    void zeroAndNegativeCostAmountShortCircuitToFree(@TempDir Path tempDir) throws Exception {
        TestHarness zeroCost = createHarness(tempDir.resolve("zero"), "xp", 0, 0, 0.0f, 7, 0);
        zeroCost.sendRequest(42, 5);
        assertEquals(RerollCodec.Deny.OK, zeroCost.singleReply().deny());
        assertEquals(1, zeroCost.professionResets.get());
        assertEquals(0, zeroCost.giveExpCalls.get());

        TestHarness negativeCost = createHarness(tempDir.resolve("negative"), "xp", -5, 0, 0.0f, 7, 0);
        negativeCost.sendRequest(42, 6);
        assertEquals(RerollCodec.Deny.OK, negativeCost.singleReply().deny());
        assertEquals(1, negativeCost.professionResets.get());
        assertEquals(0, negativeCost.giveExpCalls.get());
    }

    private TestHarness createHarness(
            Path dir,
            String cost,
            int costAmount,
            int level,
            float expProgress,
            int expToLevel,
            int staleTotalExperience) throws Exception {
        Files.createDirectories(dir);
        Path configPath = dir.resolve("config.yml");
        Files.writeString(configPath, """
                enabled: true
                cost: %s
                costAmount: %d
                cooldownTicks: 1
                permission: villager_reroller.reroll
                requirePermission: false
                onlyFreshVillagers: true
                maxDistance: 8.0
                """.formatted(cost, costAmount));

        PaperRerollerPlugin plugin = allocatePlugin(dir.toFile(), configPath.toFile());
        CAPTURED_LISTENER.set(null);
        plugin.onEnable();
        PluginMessageListener listener = CAPTURED_LISTENER.get();
        assertNotNull(listener, "onEnable must register an incoming plugin message listener");

        AtomicInteger professionResets = new AtomicInteger();
        AtomicInteger xpDeltaTotal = new AtomicInteger();
        AtomicInteger giveExpCalls = new AtomicInteger();
        List<byte[]> replies = new ArrayList<>();

        AtomicReference<World> worldRef = new AtomicReference<>();
        AtomicReference<Villager> villagerRef = new AtomicReference<>();
        AtomicReference<Villager.Profession> profession = new AtomicReference<>(Villager.Profession.LIBRARIAN);
        MerchantRecipe sampleRecipe = new MerchantRecipe(new ItemStack(Material.BOOK), 10);
        AtomicReference<List<MerchantRecipe>> recipes = new AtomicReference<>(List.of(sampleRecipe));

        Villager villager = proxy(Villager.class, (proxy, method, args) -> switch (method.getName()) {
            case "getEntityId" -> 42;
            case "isValid" -> true;
            case "getProfession" -> profession.get();
            case "setProfession" -> {
                Villager.Profession next = (Villager.Profession) args[0];
                profession.set(next);
                if (next == Villager.Profession.NONE) {
                    professionResets.incrementAndGet();
                } else {
                    recipes.set(List.of(sampleRecipe));
                }
                yield null;
            }
            case "getVillagerType" -> Villager.Type.PLAINS;
            case "getVillagerLevel" -> 1;
            case "getVillagerExperience" -> 0;
            case "getRecipes" -> recipes.get();
            case "setRecipes" -> {
                @SuppressWarnings("unchecked")
                List<MerchantRecipe> next = (List<MerchantRecipe>) args[0];
                recipes.set(next);
                yield null;
            }
            case "getWorld" -> worldRef.get();
            case "getLocation" -> new Location(worldRef.get(), 1.0, 64.0, 0.0);
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> defaultValue(method.getReturnType());
        });
        villagerRef.set(villager);

        World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
            case "getEntities" -> List.of(villagerRef.get());
            case "getFullTime" -> 100L;
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> defaultValue(method.getReturnType());
        });
        worldRef.set(world);

        MerchantInventory merchantInventory = proxy(MerchantInventory.class, (proxy, method, args) -> switch (method.getName()) {
            case "getMerchant" -> villager;
            default -> defaultValue(method.getReturnType());
        });
        PlayerInventory playerInventory = proxy(PlayerInventory.class, (proxy, method, args) -> switch (method.getName()) {
            case "getContents" -> new ItemStack[0];
            default -> defaultValue(method.getReturnType());
        });

        AtomicReference<Player> playerRef = new AtomicReference<>();
        InventoryView openView = new InventoryView() {
            @Override
            public Inventory getTopInventory() {
                return merchantInventory;
            }

            @Override
            public Inventory getBottomInventory() {
                return playerInventory;
            }

            @Override
            public HumanEntity getPlayer() {
                return playerRef.get();
            }

            @Override
            public InventoryType getType() {
                return InventoryType.MERCHANT;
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

        UUID playerId = UUID.randomUUID();
        Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> playerId;
            case "getName" -> "TestPlayer";
            case "isOnline" -> true;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 0.0, 64.0, 0.0);
            case "getOpenInventory" -> openView;
            case "getInventory" -> playerInventory;
            case "getLevel" -> level;
            case "getExp" -> expProgress;
            case "getExpToLevel" -> expToLevel;
            case "getTotalExperience" -> staleTotalExperience;
            case "giveExp" -> {
                giveExpCalls.incrementAndGet();
                xpDeltaTotal.addAndGet((Integer) args[0]);
                yield null;
            }
            case "getListeningPluginChannels" -> Set.of(RerollCodec.CHANNEL);
            case "sendPluginMessage" -> {
                replies.add((byte[]) args[2]);
                yield null;
            }
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> defaultValue(method.getReturnType());
        });
        playerRef.set(player);

        return new TestHarness(listener, player, replies, professionResets, xpDeltaTotal, giveExpCalls);
    }

    private static PaperRerollerPlugin allocatePlugin(File dataFolder, File configFile) throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        PaperRerollerPlugin plugin = (PaperRerollerPlugin) unsafe.allocateInstance(PaperRerollerPlugin.class);

        setField(PaperRerollerPlugin.class, plugin, "lastTick", new ConcurrentHashMap<UUID, Long>());
        setField(JavaPlugin.class, plugin, "server", mockServer);
        setField(JavaPlugin.class, plugin, "logger", Logger.getLogger("PaperRerollerPluginTest"));
        setField(JavaPlugin.class, plugin, "dataFolder", dataFolder);
        setField(JavaPlugin.class, plugin, "configFile", configFile);
        setField(JavaPlugin.class, plugin, "newConfig", YamlConfiguration.loadConfiguration(configFile));
        return plugin;
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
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
        if (returnType == char.class) {
            return '\0';
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == float.class) {
            return 0.0f;
        }
        if (returnType == double.class) {
            return 0.0d;
        }
        return null;
    }

    private record TestHarness(
            PluginMessageListener listener,
            Player player,
            List<byte[]> replies,
            AtomicInteger professionResets,
            AtomicInteger xpDeltaTotal,
            AtomicInteger giveExpCalls) {
        void sendRequest(int villagerEntityId, int nonce) {
            byte[] packet = RerollCodec.request(new RerollCodec.Request(villagerEntityId, nonce));
            listener.onPluginMessageReceived(RerollCodec.CHANNEL, player, packet);
        }

        RerollCodec.Result singleReply() {
            assertEquals(1, replies.size(), "expected exactly one reply packet");
            Object decoded = RerollCodec.decode(replies.get(0));
            return assertInstanceOf(RerollCodec.Result.class, decoded);
        }
    }
}
