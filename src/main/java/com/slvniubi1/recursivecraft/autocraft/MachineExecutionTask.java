package com.slvniubi1.recursivecraft.autocraft;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Immutable lifecycle snapshot for one machine-execution task.
 *
 * <p>This is deliberately separate from Refined Storage autocrafting tasks:
 * a machine task represents work performed by a bound world machine. The
 * snapshot contains identifiers and counters only, never live world objects.</p>
 */
public record MachineExecutionTask(
        UUID id,
        UUID owner,
        ResourceLocation dimension,
        BlockPos position,
        ResourceLocation blockId,
        ResourceLocation recipeId,
        long totalCrafts,
        long completedCrafts,
        State state,
        long createdTick,
        long updatedTick,
        String message
) {
    public enum State {
        QUEUED,
        PREPARING,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED;

        public boolean terminal() {
            return this == COMPLETED || this == FAILED || this == CANCELLED;
        }
    }

    public MachineExecutionTask {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(dimension, "dimension");
        position = position == null ? null : position.immutable();
        Objects.requireNonNull(blockId, "blockId");
        Objects.requireNonNull(recipeId, "recipeId");
        Objects.requireNonNull(state, "state");
        if (position == null) throw new IllegalArgumentException("position");
        if (totalCrafts < 1 || totalCrafts > 99_999) {
            throw new IllegalArgumentException("totalCrafts must be between 1 and 99999");
        }
        if (completedCrafts < 0 || completedCrafts > totalCrafts) {
            throw new IllegalArgumentException("completedCrafts is outside task bounds");
        }
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid task ticks");
        }
        if (state == State.COMPLETED && completedCrafts != totalCrafts) {
            throw new IllegalArgumentException("completed task must finish all crafts");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("task message exceeds 512 characters");
        }
    }

    public static MachineExecutionTask queued(UUID owner, ResourceLocation dimension,
                                               BlockPos position, ResourceLocation blockId,
                                               ResourceLocation recipeId, long crafts,
                                               long gameTick) {
        return new MachineExecutionTask(UUID.randomUUID(), owner, dimension, position,
                blockId, recipeId, crafts, 0, State.QUEUED, gameTick, gameTick, "");
    }

    public int percent() {
        return (int) Math.min(100, completedCrafts * 100L / totalCrafts);
    }

    public boolean terminal() {
        return state.terminal();
    }

    /** Apply a legal lifecycle transition without mutating this snapshot. */
    public MachineExecutionTask transition(State next, long gameTick, String detail) {
        Objects.requireNonNull(next, "next");
        if (gameTick < updatedTick) throw new IllegalArgumentException("gameTick moved backwards");
        if (!canTransition(state, next)) {
            throw new IllegalStateException("illegal machine task transition: " + state + " -> " + next);
        }
        long completed = next == State.COMPLETED ? totalCrafts : completedCrafts;
        return new MachineExecutionTask(id, owner, dimension, position, blockId, recipeId,
                totalCrafts, completed, next, createdTick, gameTick, detail);
    }

    /** Record verified progress; progress can only increase while the task is running. */
    public MachineExecutionTask withProgress(long crafts, long gameTick, String detail) {
        if (state != State.RUNNING) throw new IllegalStateException("task is not running");
        if (gameTick < updatedTick) throw new IllegalArgumentException("gameTick moved backwards");
        if (crafts < completedCrafts || crafts > totalCrafts) {
            throw new IllegalArgumentException("progress must be monotonic and within task bounds");
        }
        return new MachineExecutionTask(id, owner, dimension, position, blockId, recipeId,
                totalCrafts, crafts, state, createdTick, gameTick, detail);
    }

    /**
     * Serialize this immutable task snapshot. This is a codec only; a SavedData
     * owner must still persist the returned tag and restore associated ledgers.
     */
    public CompoundTag saveSnapshot() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("schema", 1);
        tag.putString("id", id.toString());
        tag.putString("owner", owner.toString());
        tag.putString("dimension", dimension.toString());
        tag.putInt("x", position.getX());
        tag.putInt("y", position.getY());
        tag.putInt("z", position.getZ());
        tag.putString("block", blockId.toString());
        tag.putString("recipe", recipeId.toString());
        tag.putLong("totalCrafts", totalCrafts);
        tag.putLong("completedCrafts", completedCrafts);
        tag.putString("state", state.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    /** Reject unknown schemas, malformed identifiers, states and invalid counters. */
    public static Optional<MachineExecutionTask> loadSnapshot(CompoundTag tag) {
        if (tag == null || !tag.contains("schema", Tag.TAG_INT) || tag.getInt("schema") != 1
                || !tag.contains("id", Tag.TAG_STRING) || !tag.contains("owner", Tag.TAG_STRING)
                || !tag.contains("dimension", Tag.TAG_STRING) || !tag.contains("block", Tag.TAG_STRING)
                || !tag.contains("recipe", Tag.TAG_STRING) || !tag.contains("state", Tag.TAG_STRING)
                || !tag.contains("totalCrafts", Tag.TAG_LONG)
                || !tag.contains("completedCrafts", Tag.TAG_LONG)
                || !tag.contains("createdTick", Tag.TAG_LONG)
                || !tag.contains("updatedTick", Tag.TAG_LONG)
                || !tag.contains("x", Tag.TAG_INT) || !tag.contains("y", Tag.TAG_INT)
                || !tag.contains("z", Tag.TAG_INT) || !tag.contains("message", Tag.TAG_STRING)) {
            return Optional.empty();
        }
        try {
            UUID id = UUID.fromString(tag.getString("id"));
            UUID owner = UUID.fromString(tag.getString("owner"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            ResourceLocation block = ResourceLocation.tryParse(tag.getString("block"));
            ResourceLocation recipe = ResourceLocation.tryParse(tag.getString("recipe"));
            if (dimension == null || block == null || recipe == null) return Optional.empty();
            State state = State.valueOf(tag.getString("state"));
            MachineExecutionTask restored = new MachineExecutionTask(id, owner, dimension,
                    new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")),
                    block, recipe, tag.getLong("totalCrafts"), tag.getLong("completedCrafts"),
                    state, tag.getLong("createdTick"), tag.getLong("updatedTick"),
                    tag.getString("message"));
            return Optional.of(restored);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    /** Pure lifecycle checks used by the no-world startup self-test. */
    public static boolean lifecycleSelfTest() {
        var queued = queued(UUID.randomUUID(),
                ResourceLocation.parse("minecraft:overworld"), BlockPos.ZERO,
                ResourceLocation.parse("minecraft:furnace"),
                ResourceLocation.parse("minecraft:iron_ingot"), 3, 10);
        boolean forwardTransitions = queued.transition(State.PREPARING, 11, "prepare")
                .transition(State.RUNNING, 12, "run").withProgress(2, 13, "two")
                .completedCrafts() == 2;
        boolean completionFillsTotal = queued.transition(State.PREPARING, 11, "prepare")
                .transition(State.RUNNING, 12, "run")
                .transition(State.COMPLETED, 13, "done").completedCrafts() == 3;
        boolean terminalCannotRestart = false;
        try {
            queued.transition(State.CANCELLED, 11, "cancel")
                    .transition(State.RUNNING, 12, "restart");
        } catch (IllegalStateException expected) { terminalCannotRestart = true; }
        boolean progressCannotRegress = false;
        try {
            queued.transition(State.PREPARING, 11, "prepare")
                    .transition(State.RUNNING, 12, "run")
                    .withProgress(2, 13, "two").withProgress(1, 14, "one");
        } catch (IllegalArgumentException expected) { progressCannotRegress = true; }
        boolean tickCannotMoveBackwards = false;
        try { queued.transition(State.PREPARING, 9, "backwards"); }
        catch (IllegalArgumentException expected) { tickCannotMoveBackwards = true; }
        MachineExecutionTask snapshot = queued.transition(State.PREPARING, 11, "保存快照");
        Optional<MachineExecutionTask> restored = loadSnapshot(snapshot.saveSnapshot());
        boolean snapshotRoundTrip = restored.isPresent() && restored.get().equals(snapshot);
        net.minecraft.nbt.CompoundTag invalidState = snapshot.saveSnapshot();
        invalidState.putString("state", "UNKNOWN");
        boolean invalidStateRejected = loadSnapshot(invalidState).isEmpty();
        net.minecraft.nbt.CompoundTag invalidProgress = snapshot.saveSnapshot();
        invalidProgress.putLong("completedCrafts", 4);
        boolean invalidProgressRejected = loadSnapshot(invalidProgress).isEmpty();
        net.minecraft.nbt.CompoundTag invalidSchema = snapshot.saveSnapshot();
        invalidSchema.putInt("schema", 99);
        boolean invalidSchemaRejected = loadSnapshot(invalidSchema).isEmpty();
        net.minecraft.nbt.CompoundTag missingOwner = snapshot.saveSnapshot();
        missingOwner.remove("owner");
        boolean missingRequiredFieldRejected = loadSnapshot(missingOwner).isEmpty();
        net.minecraft.nbt.CompoundTag malformedOwner = snapshot.saveSnapshot();
        malformedOwner.putString("owner", "not-a-uuid");
        boolean malformedIdentifierRejected = loadSnapshot(malformedOwner).isEmpty();
        net.minecraft.nbt.CompoundTag missingPosition = snapshot.saveSnapshot();
        missingPosition.remove("z");
        boolean missingPositionRejected = loadSnapshot(missingPosition).isEmpty();
        net.minecraft.nbt.CompoundTag oversizedMessage = snapshot.saveSnapshot();
        oversizedMessage.putString("message", "x".repeat(513));
        boolean oversizedMessageRejected = loadSnapshot(oversizedMessage).isEmpty();
        net.minecraft.nbt.CompoundTag malformedMessage = snapshot.saveSnapshot();
        malformedMessage.putInt("message", 7);
        boolean malformedMessageRejected = loadSnapshot(malformedMessage).isEmpty();
        net.minecraft.nbt.CompoundTag malformedCoordinate = snapshot.saveSnapshot();
        malformedCoordinate.putString("x", "not-an-int");
        boolean malformedCoordinateRejected = loadSnapshot(malformedCoordinate).isEmpty();
        net.minecraft.nbt.CompoundTag malformedTimestamp = snapshot.saveSnapshot();
        malformedTimestamp.putInt("createdTick", 12);
        boolean malformedTimestampRejected = loadSnapshot(malformedTimestamp).isEmpty();
        net.minecraft.nbt.CompoundTag malformedOwnerType = snapshot.saveSnapshot();
        malformedOwnerType.putInt("owner", 1);
        boolean malformedOwnerTypeRejected = loadSnapshot(malformedOwnerType).isEmpty();
        net.minecraft.nbt.CompoundTag malformedCounterType = snapshot.saveSnapshot();
        malformedCounterType.putInt("totalCrafts", 3);
        boolean malformedCounterTypeRejected = loadSnapshot(malformedCounterType).isEmpty();
        net.minecraft.nbt.CompoundTag malformedBlockType = snapshot.saveSnapshot();
        malformedBlockType.putLong("block", 1L);
        boolean malformedBlockTypeRejected = loadSnapshot(malformedBlockType).isEmpty();
        net.minecraft.nbt.CompoundTag negativeCreatedTick = snapshot.saveSnapshot();
        negativeCreatedTick.putLong("createdTick", -1L);
        boolean negativeCreatedTickRejected = loadSnapshot(negativeCreatedTick).isEmpty();
        net.minecraft.nbt.CompoundTag backwardsUpdatedTick = snapshot.saveSnapshot();
        backwardsUpdatedTick.putLong("updatedTick", snapshot.createdTick() - 1L);
        boolean backwardsUpdatedTickRejected = loadSnapshot(backwardsUpdatedTick).isEmpty();
        net.minecraft.nbt.CompoundTag excessiveCraftCount = snapshot.saveSnapshot();
        excessiveCraftCount.putLong("totalCrafts", 100_000L);
        boolean excessiveCraftCountRejected = loadSnapshot(excessiveCraftCount).isEmpty();
        return forwardTransitions && completionFillsTotal && terminalCannotRestart
                && progressCannotRegress && tickCannotMoveBackwards && snapshotRoundTrip
                && invalidStateRejected && invalidProgressRejected && invalidSchemaRejected
                && missingRequiredFieldRejected && malformedIdentifierRejected
                && missingPositionRejected && oversizedMessageRejected && malformedMessageRejected
                && malformedCoordinateRejected && malformedTimestampRejected
                && malformedOwnerTypeRejected && malformedCounterTypeRejected
                && malformedBlockTypeRejected && negativeCreatedTickRejected
                && backwardsUpdatedTickRejected && excessiveCraftCountRejected;
    }

    private static boolean canTransition(State current, State next) {
        if (current == next || current.terminal()) return false;
        return switch (current) {
            case QUEUED -> next == State.PREPARING || next == State.CANCELLED || next == State.FAILED;
            case PREPARING -> next == State.RUNNING || next == State.CANCELLED || next == State.FAILED;
            case RUNNING -> next == State.COMPLETED || next == State.CANCELLED || next == State.FAILED;
            case COMPLETED, FAILED, CANCELLED -> false;
        };
    }
}
