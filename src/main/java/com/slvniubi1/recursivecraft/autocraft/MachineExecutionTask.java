package com.slvniubi1.recursivecraft.autocraft;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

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
    }

    public static MachineExecutionTask queued(UUID owner, ResourceLocation dimension,
                                               BlockPos position, ResourceLocation blockId,
                                               ResourceLocation recipeId, long crafts,
                                               long gameTick) {
        return new MachineExecutionTask(UUID.randomUUID(), owner, dimension, position,
                blockId, recipeId, crafts, 0, State.QUEUED, gameTick, gameTick, "");
    }

    /** Serialize the immutable task snapshot; live machine/session objects are not persisted here. */
    public net.minecraft.nbt.CompoundTag save() {
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("owner", owner);
        tag.putString("dimension", dimension.toString());
        tag.putLong("position", position.asLong());
        tag.putString("block", blockId.toString());
        tag.putString("recipe", recipeId.toString());
        tag.putLong("total", totalCrafts);
        tag.putLong("completed", completedCrafts);
        tag.putString("state", state.name());
        tag.putLong("created", createdTick);
        tag.putLong("updated", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    /** Restore validated metadata only; runtime operations and leases must be rebuilt separately. */
    public static Optional<MachineExecutionTask> load(net.minecraft.nbt.CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("owner")) return Optional.empty();
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
        ResourceLocation block = ResourceLocation.tryParse(tag.getString("block"));
        ResourceLocation recipe = ResourceLocation.tryParse(tag.getString("recipe"));
        if (dimension == null || block == null || recipe == null) return Optional.empty();
        try {
            State restoredState = State.valueOf(tag.getString("state"));
            return Optional.of(new MachineExecutionTask(tag.getUUID("id"), tag.getUUID("owner"),
                    dimension, BlockPos.of(tag.getLong("position")), block, recipe,
                    tag.getLong("total"), tag.getLong("completed"), restoredState,
                    tag.getLong("created"), tag.getLong("updated"), tag.getString("message")));
        } catch (RuntimeException invalidSnapshot) {
            return Optional.empty();
        }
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
        MachineExecutionTask running = queued.transition(State.PREPARING, 11, "prepare")
                .transition(State.RUNNING, 12, "run").withProgress(2, 13, "two");
        Optional<MachineExecutionTask> restored = load(running.save());
        boolean snapshotRoundTrip = restored.isPresent() && restored.get().equals(running)
                && restored.get().position().equals(running.position());
        net.minecraft.nbt.CompoundTag corrupt = running.save();
        corrupt.putString("state", "NOT_A_REAL_STATE");
        boolean corruptSnapshotRejected = load(corrupt).isEmpty();
        net.minecraft.nbt.CompoundTag impossible = running.save();
        impossible.putLong("completed", 99_999L);
        boolean invalidProgressRejected = load(impossible).isEmpty();
        return forwardTransitions && completionFillsTotal && terminalCannotRestart
                && progressCannotRegress && tickCannotMoveBackwards
                && snapshotRoundTrip && corruptSnapshotRejected && invalidProgressRejected;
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
