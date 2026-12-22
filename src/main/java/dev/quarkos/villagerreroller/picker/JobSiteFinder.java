package dev.quarkos.villagerreroller.picker;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Job-site memory is not reliably synced to the client. The block itself is.
 */
public final class JobSiteFinder {
    private static final int RADIUS = 6;

    private JobSiteFinder() {
    }

    public static BlockPos find(Minecraft client, Villager villager) {
        if (client.level == null || villager == null) {
            return null;
        }
        Player player = client.player;
        return find(
                villager.blockPosition(),
                client.level::getBlockState,
                BlockState::isAir,
                state -> {
                    Optional<Holder<PoiType>> poi = PoiTypes.forState(state);
                    return poi.isPresent() && dev.quarkos.villagerreroller.client.McBridge.isJobSite(villager, poi.get());
                },
                pos -> player != null && dev.quarkos.villagerreroller.client.McBridge.withinBlock(player, pos),
                pos -> villager.distanceToSqr(Vec3.atCenterOf(pos))
        );
    }

    static <S> BlockPos find(BlockPos origin,
                             Function<BlockPos, S> stateAt,
                             Predicate<S> isAir,
                             Predicate<S> isMatchingJobSite,
                             Predicate<BlockPos> isWithinReach,
                             ToDoubleFunction<BlockPos> distanceSquared) {
        if (origin == null) {
            return null;
        }
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        int ox = origin.getX();
        int oy = origin.getY();
        int oz = origin.getZ();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        boolean bestInReach = false;
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    mutable.set(ox + dx, oy + dy, oz + dz);
                    S state = stateAt.apply(mutable);
                    if (isAir.test(state) || !isMatchingJobSite.test(state)) {
                        continue;
                    }
                    boolean inReach = isWithinReach.test(mutable);
                    double distance = distanceSquared.applyAsDouble(mutable);
                    boolean better = best == null
                            || (inReach && !bestInReach)
                            || (inReach == bestInReach && distance < bestDistance);
                    if (better) {
                        best = mutable.immutable();
                        bestDistance = distance;
                        bestInReach = inReach;
                    }
                }
            }
        }
        return best;
    }
}
