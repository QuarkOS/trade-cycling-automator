package dev.quarkos.villagerreroller.paper;

import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.MerchantInventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaperVillagerLookupBenchmarkTest {
    private static final int WARMUP_ITERATIONS = 500;
    private static final int MEASURE_ITERATIONS = 2_000;

    private static Villager legacyWorldScan(Player player, int entityId) {
        for (Entity entity : player.getWorld().getEntities()) {
            if (entity.getEntityId() == entityId && entity instanceof Villager villager && villager.isValid()) {
                return villager;
            }
        }
        return null;
    }

    private static Entity dummyEntity(int id) {
        return (Entity) Proxy.newProxyInstance(
                Entity.class.getClassLoader(),
                new Class<?>[]{Entity.class},
                (proxy, method, args) -> "getEntityId".equals(method.getName()) ? id : null);
    }

    private static Villager stubVillager(int id) {
        return (Villager) Proxy.newProxyInstance(
                Villager.class.getClassLoader(),
                new Class<?>[]{Villager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getEntityId" -> id;
                    case "isValid" -> true;
                    default -> null;
                });
    }

    private static World stubWorld(List<Entity> entities, AtomicInteger getEntitiesCalls) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> {
                    if ("getEntities".equals(method.getName())) {
                        getEntitiesCalls.incrementAndGet();
                        return new ArrayList<>(entities);
                    }
                    return null;
                });
    }

    private static MerchantInventory stubMerchantInventory(Villager target) {
        return (MerchantInventory) Proxy.newProxyInstance(
                MerchantInventory.class.getClassLoader(),
                new Class<?>[]{MerchantInventory.class},
                (proxy, method, args) -> "getMerchant".equals(method.getName()) ? target : null);
    }

    private static InventoryView stubInventoryView(Inventory topInventory) {
        return new InventoryView() {
            @Override
            public Inventory getTopInventory() {
                return topInventory;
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
                return InventoryType.MERCHANT;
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

    private static Player stubPlayer(World world, InventoryView view) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world;
                    case "getOpenInventory" -> view;
                    default -> null;
                });
    }

    @Test
    void benchmarkInventoryLookupVersusWorldEntityScan() {
        int[] entityCounts = {1_000, 5_000, 10_000};
        double[] afterNanosPerOp = new double[entityCounts.length];

        for (int idx = 0; idx < entityCounts.length; idx++) {
            int count = entityCounts[idx];
            int targetId = count - 1;

            List<Entity> entities = new ArrayList<>(count);
            for (int i = 0; i < count - 1; i++) {
                entities.add(dummyEntity(i));
            }
            Villager target = stubVillager(targetId);
            entities.add(target);

            AtomicInteger getEntitiesCalls = new AtomicInteger();
            World world = stubWorld(entities, getEntitiesCalls);
            MerchantInventory merchantInventory = stubMerchantInventory(target);
            InventoryView view = stubInventoryView(merchantInventory);
            Player player = stubPlayer(world, view);

            // Warmup and measure new O(1) lookup first so we can verify getEntities() is never touched.
            for (int i = 0; i < WARMUP_ITERATIONS; i++) {
                assertSame(target, PaperRerollerPlugin.villager(player, targetId));
            }
            long afterStart = System.nanoTime();
            for (int i = 0; i < MEASURE_ITERATIONS; i++) {
                assertSame(target, PaperRerollerPlugin.villager(player, targetId));
            }
            long afterElapsed = System.nanoTime() - afterStart;
            assertEquals(0, getEntitiesCalls.get(), "O(1) inventory lookup must never call world.getEntities()");

            // Warmup and measure legacy O(E) world scan for before/after comparison.
            for (int i = 0; i < WARMUP_ITERATIONS; i++) {
                assertSame(target, legacyWorldScan(player, targetId));
            }
            long beforeStart = System.nanoTime();
            for (int i = 0; i < MEASURE_ITERATIONS; i++) {
                assertSame(target, legacyWorldScan(player, targetId));
            }
            long beforeElapsed = System.nanoTime() - beforeStart;

            double beforeNs = (double) beforeElapsed / MEASURE_ITERATIONS;
            double afterNs = (double) afterElapsed / MEASURE_ITERATIONS;
            afterNanosPerOp[idx] = afterNs;

            System.out.printf(
                    "[PaperVillagerLookupBenchmark] entities=%d before=%.1f ns/op after=%.1f ns/op speedup=%.1fx%n",
                    count, beforeNs, afterNs, beforeNs / Math.max(1.0, afterNs));

            assertTrue(afterElapsed < beforeElapsed,
                    "Expected O(1) inventory lookup to be faster than world scan for " + count + " entities");
        }

        // Confirm constant-time behavior across 10x entity growth (1,000 -> 10,000 entities).
        // Even with JVM noise, O(1) lookup at 10,000 entities should not grow proportionally to 10x.
        assertTrue(afterNanosPerOp[2] < afterNanosPerOp[0] * 5.0,
                "Expected O(1) lookup time at 10,000 entities (" + afterNanosPerOp[2]
                        + " ns/op) not to scale linearly from 1,000 entities (" + afterNanosPerOp[0] + " ns/op)");
    }
}
