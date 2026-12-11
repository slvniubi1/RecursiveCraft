package com.slvniubi1.recursivecraft.integration.machine;

import com.slvniubi1.recursivecraft.plan.BoundMachineStore;
import com.slvniubi1.recursivecraft.plan.RecipeStep;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Objects;

/**
 * 执行机器工序前的服务端目标校验。
 *
 * <p>只验证绑定和世界状态；不会加载区块、读取/修改机器库存或启动机器。
 * 真正执行工序时必须在同一服务端主线程重新调用，不能复用旧结果。</p>
 */
public final class MachineTargetValidator {
    public enum Status {
        VALID,
        INVALID_TARGET,
        BINDING_MISSING,
        WRONG_DIMENSION,
        WORLD_UNAVAILABLE,
        CHUNK_UNLOADED,
        BLOCK_CHANGED,
        BLOCK_ENTITY_MISSING
    }

    public record Result(Status status, ServerLevel level, BlockEntity blockEntity) {
        public boolean valid() {
            return status == Status.VALID;
        }
    }

    private MachineTargetValidator() {}

    /**
     * Validate a target for a newly requested operation. The player must still be
     * in the machine's dimension when initially enqueueing work.
     */
    public static Result validate(ServerPlayer player, RecipeStep.MachineTarget target) {
        return validate(player, target, true);
    }

    /**
     * Validate an already-authorized bound machine independently of the player's
     * current dimension. Native machine work may continue after the owner walks
     * away or travels; binding, loaded-chunk and block-identity checks still apply.
     */
    public static Result validateForExecution(ServerPlayer player, RecipeStep.MachineTarget target) {
        return validate(player, target, false);
    }

    private static Result validate(ServerPlayer player, RecipeStep.MachineTarget target,
                                   boolean requirePlayerDimension) {
        if (player == null || target == null || target.name() == null
                || target.dimension() == null || target.pos() == null || target.blockId() == null) {
            return new Result(Status.INVALID_TARGET, null, null);
        }

        boolean stillBound = BoundMachineStore.get(player).stream().anyMatch(machine ->
                machine.name().equalsIgnoreCase(target.name())
                        && machine.dimension().equals(target.dimension())
                        && machine.pos().equals(target.pos())
                        && machine.blockId().equals(target.blockId()));
        if (!stillBound) return new Result(Status.BINDING_MISSING, null, null);

        if (requirePlayerDimension
                && !player.level().dimension().location().equals(target.dimension())) {
            return new Result(Status.WRONG_DIMENSION, null, null);
        }

        var server = player.getServer();
        if (server == null) return new Result(Status.WORLD_UNAVAILABLE, null, null);
        ResourceKey<Level> dimensionKey =
                ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, target.dimension());
        ServerLevel level = server.getLevel(dimensionKey);
        if (level == null) return new Result(Status.WORLD_UNAVAILABLE, null, null);
        if (!level.hasChunkAt(target.pos())) {
            return new Result(Status.CHUNK_UNLOADED, level, null);
        }

        var state = level.getBlockState(target.pos());
        if (!Objects.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()), target.blockId())) {
            return new Result(Status.BLOCK_CHANGED, level, null);
        }
        BlockEntity blockEntity = level.getBlockEntity(target.pos());
        if (blockEntity == null) {
            return new Result(Status.BLOCK_ENTITY_MISSING, level, null);
        }
        return new Result(Status.VALID, level, blockEntity);
    }
}
