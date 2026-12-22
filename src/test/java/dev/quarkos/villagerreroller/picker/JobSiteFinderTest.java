package dev.quarkos.villagerreroller.picker;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class JobSiteFinderTest {
    private static final int EXPECTED_VOLUME = 13 * 7 * 13;

    @Test
    void reusesSingleMutableBlockPosAndSkipsPoiLookupOnAirBlocks() {
        BlockPos origin = new BlockPos(10, 64, -5);
        BlockPos lectern = origin.offset(2, 0, -1);
        BlockPos stone = origin.offset(-1, -1, 1);
        BlockPos dirt = origin.offset(0, -1, 0);
        Map<BlockPos, String> world = new HashMap<>();
        world.put(lectern, "lectern");
        world.put(stone, "stone");
        world.put(dirt, "dirt");

        AtomicInteger stateLookups = new AtomicInteger();
        AtomicInteger poiLookups = new AtomicInteger();
        AtomicReference<BlockPos> firstPos = new AtomicReference<>();

        BlockPos found = JobSiteFinder.find(
                origin,
                pos -> {
                    stateLookups.incrementAndGet();
                    firstPos.compareAndSet(null, pos);
                    assertSame(firstPos.get(), pos, "Expected a single reused MutableBlockPos across iterations");
                    return world.getOrDefault(pos, "air");
                },
                "air"::equals,
                state -> {
                    poiLookups.incrementAndGet();
                    return "lectern".equals(state);
                },
                pos -> true,
                pos -> pos.distSqr(origin)
        );

        assertEquals(EXPECTED_VOLUME, stateLookups.get());
        assertEquals(world.size(), poiLookups.get(), "Air blocks must not trigger POI lookups");
        assertEquals(lectern, found);
        assertNotNull(found);
        assertFalse(found instanceof BlockPos.MutableBlockPos, "Returned BlockPos must be immutable");
    }

    @Test
    void prefersInReachOverCloserOutOfReachAndPreservesLoopOrderTieBreaking() {
        BlockPos origin = new BlockPos(0, 64, 0);
        BlockPos closerOutOfReach = origin.offset(1, 0, 0);
        BlockPos fartherInReach = origin.offset(3, 0, 0);
        BlockPos tiedFirst = origin.offset(-2, 0, 0);
        BlockPos tiedSecond = origin.offset(2, 0, 0);

        Map<BlockPos, String> world = Map.of(
                closerOutOfReach, "lectern",
                fartherInReach, "lectern"
        );
        BlockPos reachWinner = JobSiteFinder.find(
                origin,
                pos -> world.getOrDefault(pos, "air"),
                "air"::equals,
                "lectern"::equals,
                pos -> pos.equals(fartherInReach),
                pos -> pos.distSqr(origin)
        );
        assertEquals(fartherInReach, reachWinner);

        Map<BlockPos, String> tiedWorld = Map.of(
                tiedFirst, "lectern",
                tiedSecond, "lectern"
        );
        BlockPos tieWinner = JobSiteFinder.find(
                origin,
                pos -> tiedWorld.getOrDefault(pos, "air"),
                "air"::equals,
                "lectern"::equals,
                pos -> true,
                pos -> pos.distSqr(origin)
        );
        assertEquals(tiedFirst, tieWinner, "Equal distance and reach should keep earlier block in dx/dy/dz loop order");
    }

    @Test
    void returnsNullWhenOriginIsNullOrNoJobSiteMatches() {
        assertNull(JobSiteFinder.find(null, pos -> "air", "air"::equals, state -> true, pos -> true, pos -> 0));
        assertNull(JobSiteFinder.find(BlockPos.ZERO, pos -> "air", "air"::equals, state -> true, pos -> true, pos -> 0));
    }
}
