package com.slvniubi1.recursivecraft.autocraft;

import com.slvniubi1.recursivecraft.plan.RecipeStep;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Bounded in-memory coordinator for machine execution task snapshots.
 *
 * <p>All mutations are expected on the logical server thread. The concurrent
 * map protects read access from UI/network inspection, but does not make world
 * operations safe off-thread. This manager never performs machine I/O.</p>
 */
public final class MachineExecutionTaskManager {
    public static final int MAX_TASKS = 128;
    public static final int MAX_TASKS_PER_OWNER = 16;
    private static final long TERMINAL_RETENTION_TICKS = 6_000L;

    private static final ConcurrentMap<UUID, MachineExecutionTask> TASKS =
            new ConcurrentHashMap<>();

    private MachineExecutionTaskManager() {}

    /** Register a task only after the target has passed current server validation. */
    public static Optional<MachineExecutionTask> enqueue(ServerPlayer player, RecipeStep step) {
        return enqueue(player, step, 1);
    }

    public static Optional<MachineExecutionTask> enqueue(ServerPlayer player, RecipeStep step,
                                                           long crafts) {
        if (player == null || step == null || !step.isMachineStep()
                || crafts < 1 || crafts > 99_999
                || player.getServer() == null || !player.getServer().isSameThread()) {
            return Optional.empty();
        }
        RecipeStep.MachineTarget target = step.machineTarget();
        var validation = com.slvniubi1.recursivecraft.integration.machine.MachineTargetValidator
                .validate(player, target);
        if (!validation.valid()) return Optional.empty();

        var recipeId = net.minecraft.resources.ResourceLocation.tryParse(step.id());
        if (recipeId == null) return Optional.empty();
        long tick = validation.level().getGameTime();
        prune(tick);

        synchronized (TASKS) {
            long ownerCount = TASKS.values().stream()
                    .filter(task -> task.owner().equals(player.getUUID()) && !task.terminal()).count();
            if (ownerCount >= MAX_TASKS_PER_OWNER || TASKS.size() >= MAX_TASKS) {
                return Optional.empty();
            }
            boolean duplicate = TASKS.values().stream().anyMatch(task ->
                    !task.terminal()
                    && task.owner().equals(player.getUUID())
                    && task.dimension().equals(target.dimension())
                    && task.position().equals(target.pos())
                    && task.recipeId().equals(recipeId));
            if (duplicate) return Optional.empty();

            MachineExecutionTask task = MachineExecutionTask.queued(player.getUUID(),
                    target.dimension(), target.pos(), target.blockId(), recipeId, crafts, tick);
            TASKS.put(task.id(), task);
            return Optional.of(task);
        }
    }

    public static List<MachineExecutionTask> list(ServerPlayer player) {
        if (player == null) return List.of();
        return TASKS.values().stream()
                .filter(task -> task.owner().equals(player.getUUID()))
                .sorted(Comparator.comparingLong(MachineExecutionTask::createdTick)
                        .thenComparing(task -> task.id().toString()))
                .toList();
    }

    public static Optional<MachineExecutionTask> get(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null) return Optional.empty();
        MachineExecutionTask task = TASKS.get(taskId);
        return task != null && task.owner().equals(player.getUUID())
                ? Optional.of(task) : Optional.empty();
    }

    /** Queued work can be cancelled safely; running machines are not interrupted here. */
    public static boolean cancel(ServerPlayer player, UUID taskId, long gameTick) {
        if (player == null || taskId == null) return false;
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null || !task.owner().equals(player.getUUID())
                    || task.state() != MachineExecutionTask.State.QUEUED) return false;
            TASKS.put(taskId, task.transition(MachineExecutionTask.State.CANCELLED,
                    Math.max(gameTick, task.updatedTick()), "玩家取消"));
            return true;
        }
    }

    public static Optional<MachineExecutionTask> transition(
            UUID taskId, MachineExecutionTask.State next, long gameTick, String message) {
        if (taskId == null || next == null) return Optional.empty();
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null) return Optional.empty();
            try {
                MachineExecutionTask updated = task.transition(next,
                        Math.max(gameTick, task.updatedTick()), message);
                TASKS.put(taskId, updated);
                return Optional.of(updated);
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                return Optional.empty();
            }
        }
    }

    public static Optional<MachineExecutionTask> progress(
            UUID taskId, long completedCrafts, long gameTick, String message) {
        if (taskId == null) return Optional.empty();
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null) return Optional.empty();
            try {
                MachineExecutionTask updated = task.withProgress(completedCrafts,
                        Math.max(gameTick, task.updatedTick()), message);
                TASKS.put(taskId, updated);
                return Optional.of(updated);
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                return Optional.empty();
            }
        }
    }

    /** Remove only terminal snapshots older than the retention window. */
    public static int prune(long currentTick) {
        if (currentTick < 0) return 0;
        synchronized (TASKS) {
            List<UUID> expired = new ArrayList<>();
            TASKS.forEach((id, task) -> {
                if (task.terminal() && currentTick >= task.updatedTick()
                        && currentTick - task.updatedTick() > TERMINAL_RETENTION_TICKS) {
                    expired.add(id);
                }
            });
            expired.forEach(TASKS::remove);
            return expired.size();
        }
    }

    /** Server shutdown hook; active tasks are discarded rather than falsely resumed. */
    public static void clear() {
        TASKS.clear();
    }
}
