package dev.quarkos.villagerreroller.picker;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TradeHallBlockerTest {
    @Test
    void skipsJobSiteScanWhenEntityIsOutOfReachEvenWithoutJobSite() {
        AtomicInteger scans = new AtomicInteger();
        var result = TradeHall.evaluateBlocker(
                "villager",
                v -> false,
                v -> false,
                v -> false,
                v -> {
                    scans.incrementAndGet();
                    return null;
                },
                pos -> true
        );
        assertEquals("out_of_reach", result.blocker());
        assertEquals(0, scans.get(), "Out-of-reach villager must not trigger a job site scan");
        assertNull(result.job());
    }

    @Test
    void skipsJobSiteScanForGoneUnemployedOrLockedVillagers() {
        AtomicInteger scans = new AtomicInteger();

        assertEquals("villager_gone", TradeHall.evaluateBlocker(
                null, v -> false, v -> false, v -> true,
                v -> {
                    scans.incrementAndGet();
                    return BlockPos.ZERO;
                },
                pos -> true
        ).blocker());

        assertEquals("no_profession", TradeHall.evaluateBlocker(
                "villager", v -> true, v -> false, v -> true,
                v -> {
                    scans.incrementAndGet();
                    return BlockPos.ZERO;
                },
                pos -> true
        ).blocker());

        assertEquals("locked", TradeHall.evaluateBlocker(
                "villager", v -> false, v -> true, v -> true,
                v -> {
                    scans.incrementAndGet();
                    return BlockPos.ZERO;
                },
                pos -> true
        ).blocker());

        assertEquals(0, scans.get());
    }

    @Test
    void scansOnceForInReachVillagerAndReturnsResolvedJobSite() {
        BlockPos lectern = new BlockPos(4, 65, -2);
        AtomicInteger scans = new AtomicInteger();

        var missingJob = TradeHall.evaluateBlocker(
                "villager", v -> false, v -> false, v -> true,
                v -> {
                    scans.incrementAndGet();
                    return null;
                },
                pos -> true
        );
        assertEquals("no_job_site", missingJob.blocker());
        assertEquals(1, scans.get());

        var blockOutOfReach = TradeHall.evaluateBlocker(
                "villager", v -> false, v -> false, v -> true,
                v -> {
                    scans.incrementAndGet();
                    return lectern;
                },
                pos -> false
        );
        assertEquals("out_of_reach", blockOutOfReach.blocker());
        assertEquals(2, scans.get());

        var ready = TradeHall.evaluateBlocker(
                "villager", v -> false, v -> false, v -> true,
                v -> {
                    scans.incrementAndGet();
                    return lectern;
                },
                pos -> true
        );
        assertNull(ready.blocker());
        assertEquals("villager", ready.villager());
        assertEquals(lectern, ready.job());
        assertEquals(3, scans.get(), "Ready villager should scan once and return the resolved BlockPos for reuse");
    }
}
