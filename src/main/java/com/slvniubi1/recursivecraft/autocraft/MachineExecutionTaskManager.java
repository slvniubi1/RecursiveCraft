package com.slvniubi1.recursivecraft.autocraft;

import com.slvniubi1.recursivecraft.plan.RecipeStep;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.HolderLookup;
import com.slvniubi1.recursivecraft.integration.machine.MachineExecutionAdapterRegistry;
import com.slvniubi1.recursivecraft.integration.machine.MachineMaterialTransaction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Bounded in-memory coordinator for machine execution task snapshots.
 *
 * <p>All mutations are expected on the logical server thread. The concurrent
 * map protects read access from UI/network inspection, but does not make world
 * operations safe off-thread. Adapter dispatch is performed only by the server tick.</p>
 */
public final class MachineExecutionTaskManager {
    public static final int MAX_TASKS = 128;
    public static final int MAX_TASKS_PER_OWNER = 16;
    /** Bound simultaneous physical machine sessions while polling all active sessions each tick. */
    public static final int MAX_CONCURRENT_MACHINE_TASKS = 8;
    private static final long TERMINAL_RETENTION_TICKS = 6_000L;
    /** Output reservations are short-lived transaction guards, not durable task state. */
    private static final long OUTPUT_CLAIM_TIMEOUT_TICKS = 200L;
    private static final String PERSISTED_TASKS_KEY = "recursivecraft_machine_tasks";
    private static volatile MinecraftServer activeServer;

    private static final ConcurrentMap<UUID, MachineExecutionTask> TASKS =
            new ConcurrentHashMap<>();
    private record PendingOperation(RecipeStep step,
                                    MachineExecutionAdapterRegistry.Request request) {}
    private static final ConcurrentMap<UUID, PendingOperation> OPERATIONS = new ConcurrentHashMap<>();
    private record ActiveOperation(MachineExecutionAdapterRegistry.LifecycleAdapter adapter,
                                    MachineExecutionAdapterRegistry.PreparedOperation prepared) {}
    /** Live adapter sessions are server-thread-owned and never exposed to clients. */
    private static final ConcurrentMap<UUID, ActiveOperation> ACTIVE_OPERATIONS = new ConcurrentHashMap<>();
    /** Exclusive leases prevent two lifecycle tasks from claiming the same physical machine. */
    private static final ConcurrentMap<String, UUID> MACHINE_LEASES = new ConcurrentHashMap<>();
    /** Verified outputs retained for the next dependency stage; never inferred from the plan. */
    private static final ConcurrentMap<UUID, List<ItemStack>> COMPLETED_OUTPUTS = new ConcurrentHashMap<>();
    public record MaterialRecoveryRecord(UUID taskId, String status, String message,
                                         List<ItemStack> items, long recordedTick) {
        public MaterialRecoveryRecord {
            items = copyStacks(items == null ? List.of() : items);
            status = status == null ? "RECOVERY_REQUIRED" : status;
            message = message == null ? "" : message;
        }
        @Override public List<ItemStack> items() { return copyStacks(items); }
    }
    private static final ConcurrentMap<UUID, MaterialRecoveryRecord> MATERIAL_RECOVERY = new ConcurrentHashMap<>();

    public static void recordMaterialRecovery(UUID taskId, MachineMaterialTransaction.Result result) {
        if (taskId == null || result == null || result.status() != MachineMaterialTransaction.Status.RECOVERY_REQUIRED) return;
        MachineExecutionTask task = TASKS.get(taskId);
        if (task == null) return;
        long tick = activeServer == null ? Math.max(0, task.updatedTick()) : Math.max(0, activeServer.overworld().getGameTime());
        MATERIAL_RECOVERY.put(taskId, new MaterialRecoveryRecord(taskId, result.status().name(), result.message(), result.recoveryItems(), tick));
        while (MATERIAL_RECOVERY.size() > MAX_TASKS) {
            UUID oldest = MATERIAL_RECOVERY.values().stream().min(Comparator.comparingLong(MaterialRecoveryRecord::recordedTick))
                    .map(MaterialRecoveryRecord::taskId).orElse(null);
            if (oldest == null) break;
            MATERIAL_RECOVERY.remove(oldest);
        }
    }

    /** Owner-only audit acknowledgement; this does not move, delete, or return any item. */
    public static boolean acknowledgeMaterialRecovery(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null) return false;
        MachineExecutionTask task = TASKS.get(taskId);
        MaterialRecoveryRecord record = MATERIAL_RECOVERY.get(taskId);
        if (task == null || record == null || !task.owner().equals(player.getUUID())
                || !"RECOVERY_REQUIRED".equals(record.status())) return false;
        MATERIAL_RECOVERY.put(taskId, new MaterialRecoveryRecord(taskId, "REVIEWED",
                record.message(), record.items(), record.recordedTick()));
        return true;
    }

    public static List<MaterialRecoveryRecord> materialRecoveryRecords(ServerPlayer player) {
        if (player == null) return List.of();
        return MATERIAL_RECOVERY.values().stream().filter(record -> {
            MachineExecutionTask task = TASKS.get(record.taskId());
            return task != null && task.owner().equals(player.getUUID());
        }).sorted(Comparator.comparingLong(MaterialRecoveryRecord::recordedTick)).toList();
    }

    /** Immutable graph snapshot; replaced atomically on the server thread. */
    private static volatile MachineExecutionDependencyGraph DEPENDENCIES =
            MachineExecutionDependencyGraph.empty();

    private MachineExecutionTaskManager() {}

    /**
     * Export the immutable dependency graph for a future world-level SavedData owner.
     * This snapshot contains graph structure only; it does not imply that live machine
     * sessions, escrow contents, output claims or inventory mutations are durable.
     */
    public static CompoundTag saveDependencyGraphSnapshot() {
        return DEPENDENCIES.saveSnapshot();
    }

    /**
     * Restore a graph only when every referenced task is already present in memory.
     * Rejecting orphan vertices prevents a partially restored graph from unblocking work.
     */
    public static boolean restoreDependencyGraphSnapshot(CompoundTag snapshot) {
        Optional<MachineExecutionDependencyGraph> decoded =
                MachineExecutionDependencyGraph.loadSnapshot(snapshot);
        if (decoded.isEmpty()) return false;
        synchronized (TASKS) {
            if (!TASKS.keySet().containsAll(decoded.get().taskIds())) return false;
            DEPENDENCIES = decoded.get();
            return true;
        }
    }

    /** Pure codec checks; deliberately does not mutate the live task manager. */
    public static boolean dependencyGraphPersistenceBoundarySelfTest() {
        UUID upstream = UUID.randomUUID();
        UUID downstream = UUID.randomUUID();
        MachineExecutionDependencyGraph graph = MachineExecutionDependencyGraph.empty()
                .withTask(upstream).withTask(downstream)
                .withDependency(upstream, downstream);
        CompoundTag saved = graph.saveSnapshot();
        Optional<MachineExecutionDependencyGraph> restored =
                MachineExecutionDependencyGraph.loadSnapshot(saved);
        boolean roundTrip = restored.isPresent()
                && restored.get().prerequisitesOf(downstream).contains(upstream);
        CompoundTag malformed = saved.copy();
        malformed.putString("schema", "1");
        boolean malformedRejected = MachineExecutionDependencyGraph.loadSnapshot(malformed).isEmpty();
        return roundTrip && malformedRejected;
    }

    /** Clear all runtime state after a malformed durable snapshot; never keep partial data. */
    public static void resetAfterRejectedWorldSnapshot() {
        synchronized (TASKS) {
            TASKS.clear();
            DEPENDENCIES = MachineExecutionDependencyGraph.empty();
            COMPLETED_OUTPUTS.clear();
            MATERIAL_RECOVERY.clear();
            OPERATIONS.clear();
            ACTIVE_OPERATIONS.clear();
            MACHINE_LEASES.clear();
            OUTPUT_CLAIMS.clear();
            CLAIM_TOKENS.clear();
            RECOVERY_HELD_CLAIMS.clear();
        }
    }

    /**
     * Create one bounded world-level snapshot. Runtime adapter handles and in-flight
     * output claims are deliberately excluded: claimed outputs are omitted so a crash
     * between machine insertion and claim commit cannot replay the same items.
     */
    public static CompoundTag saveWorldSnapshot(HolderLookup.Provider registries) {
        CompoundTag root = new CompoundTag();
        root.putInt("schema", 1);
        ListTag tasks = new ListTag();
        TASKS.values().stream()
                .sorted(Comparator.comparing(task -> task.id().toString()))
                .forEach(task -> {
                    CompoundTag entry = new CompoundTag();
                    entry.put("snapshot", task.saveSnapshot());
                    tasks.add(entry);
                });
        root.put("tasks", tasks);
        root.put("dependencies", DEPENDENCIES.saveSnapshot());

        ListTag outputs = new ListTag();
        COMPLETED_OUTPUTS.entrySet().stream()
                .filter(entry -> !OUTPUT_CLAIMS.containsKey(entry.getKey())
                        && RECOVERY_HELD_CLAIMS.stream().noneMatch(token -> {
                            OutputClaim claim = CLAIM_TOKENS.get(token);
                            return claim != null && claim.taskId().equals(entry.getKey());
                        }))
                .sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .forEach(entry -> {
                    MachineExecutionTask task = TASKS.get(entry.getKey());
                    if (task == null || task.state() != MachineExecutionTask.State.COMPLETED) return;
                    CompoundTag outputEntry = new CompoundTag();
                    outputEntry.putString("task", entry.getKey().toString());
                    ListTag stacks = new ListTag();
                    for (ItemStack stack : entry.getValue()) {
                        if (stack == null || stack.isEmpty()) continue;
                        stacks.add(stack.save(registries));
                    }
                    if (!stacks.isEmpty()) {
                        outputEntry.put("stacks", stacks);
                        outputs.add(outputEntry);
                    }
                });
        root.put("outputs", outputs);
        // A save may occur after outputs are reserved but before downstream
        // insertion commits. Preserve those stacks for manual recovery instead
        // of serializing them as freely claimable outputs or silently dropping them.
        Map<UUID, MaterialRecoveryRecord> recoveryToSave = new HashMap<>(MATERIAL_RECOVERY);
        OUTPUT_CLAIMS.forEach((taskId, token) -> {
            if (recoveryToSave.containsKey(taskId)) return;
            OutputClaim claim = CLAIM_TOKENS.get(token);
            MachineExecutionTask task = TASKS.get(taskId);
            if (claim == null || task == null || claim.outputs().isEmpty()) return;
            long tick = activeServer == null
                    ? Math.max(0, task.updatedTick())
                    : Math.max(0, activeServer.overworld().getGameTime());
            recoveryToSave.put(taskId, new MaterialRecoveryRecord(taskId,
                    "RECOVERY_REQUIRED",
                    "世界保存时存在尚未提交的产物交接；产物已锁定并转入人工核对，避免重复领取",
                    claim.outputs(), tick));
        });
        ListTag recovery = new ListTag();
        recoveryToSave.values().stream()
                .sorted(Comparator
                        .comparing((MaterialRecoveryRecord record) ->
                                !OUTPUT_CLAIMS.containsKey(record.taskId()))
                        .thenComparingLong(MaterialRecoveryRecord::recordedTick)
                        .thenComparing(record -> record.taskId().toString()))
                .limit(MAX_TASKS)
                .forEach(record -> {
                    CompoundTag entry = new CompoundTag();
                    entry.putString("task", record.taskId().toString());
                    entry.putString("status", record.status());
                    entry.putString("message", record.message());
                    entry.putLong("tick", record.recordedTick());
                    ListTag items = new ListTag();
                    for (ItemStack stack : record.items()) {
                        if (stack != null && !stack.isEmpty()) items.add(stack.save(registries));
                    }
                    if (!items.isEmpty()) {
                        entry.put("items", items);
                        recovery.add(entry);
                    }
                });
        root.put("material_recovery", recovery);

        return root;
    }

    /**
     * Restore the complete durable boundary atomically. Tasks which were queued or
     * running are failed closed because adapter sessions and machine-side escrow are
     * not serializable. Only unclaimed, previously verified output snapshots survive.
     */
    public static boolean restoreWorldSnapshot(CompoundTag root,
            HolderLookup.Provider registries, long now) {
        if (root == null || registries == null || now < 0
                || !root.contains("schema", Tag.TAG_INT) || root.getInt("schema") != 1
                || !root.contains("tasks", Tag.TAG_LIST)
                || !root.contains("dependencies", Tag.TAG_COMPOUND)
                || !root.contains("outputs", Tag.TAG_LIST)) return false;
        Tag rawTasks = root.get("tasks");
        Tag rawOutputs = root.get("outputs");
        if (!(rawTasks instanceof ListTag taskList)
                || (taskList.size() > 0 && taskList.getElementType() != Tag.TAG_COMPOUND)
                || taskList.size() > MAX_TASKS
                || !(rawOutputs instanceof ListTag outputList)
                || (outputList.size() > 0 && outputList.getElementType() != Tag.TAG_COMPOUND)
                || outputList.size() > MAX_TASKS) return false;

        Optional<MachineExecutionDependencyGraph> graph =
                MachineExecutionDependencyGraph.loadSnapshot(root.getCompound("dependencies"));
        if (graph.isEmpty()) return false;

        Map<UUID, MachineExecutionTask> restoredTasks = new HashMap<>();
        try {
            for (int i = 0; i < taskList.size(); i++) {
                CompoundTag entry = taskList.getCompound(i);
                if (!entry.contains("snapshot", Tag.TAG_COMPOUND)) return false;
                Optional<MachineExecutionTask> decoded =
                        MachineExecutionTask.loadSnapshot(entry.getCompound("snapshot"));
                if (decoded.isEmpty()) return false;
                MachineExecutionTask task = decoded.get();
                if (restoredTasks.putIfAbsent(task.id(), task) != null) return false;
            }
            if (!graph.get().taskIds().equals(restoredTasks.keySet())) return false;

            Map<UUID, List<ItemStack>> restoredOutputs = new HashMap<>();
            for (int i = 0; i < outputList.size(); i++) {
                CompoundTag entry = outputList.getCompound(i);
                if (!entry.contains("task", Tag.TAG_STRING)
                        || !entry.contains("stacks", Tag.TAG_LIST)) return false;
                UUID taskId = UUID.fromString(entry.getString("task"));
                MachineExecutionTask task = restoredTasks.get(taskId);
                Tag rawStacks = entry.get("stacks");
                if (task == null || task.state() != MachineExecutionTask.State.COMPLETED
                        || !(rawStacks instanceof ListTag stacks)
                        || stacks.isEmpty() || stacks.size() > 64
                        || stacks.getElementType() != Tag.TAG_COMPOUND
                        || restoredOutputs.containsKey(taskId)) return false;
                List<ItemStack> decodedStacks = new ArrayList<>();
                for (int j = 0; j < stacks.size(); j++) {
                    Optional<ItemStack> decodedStack = ItemStack.parse(registries, stacks.getCompound(j));
                    if (decodedStack.isEmpty() || decodedStack.get().isEmpty()) return false;
                    decodedStacks.add(decodedStack.get().copy());
                }
                restoredOutputs.put(taskId, List.copyOf(decodedStacks));
            }


            Map<UUID, MaterialRecoveryRecord> restoredRecovery = new HashMap<>();
            if (root.contains("material_recovery", Tag.TAG_LIST)) {
                Tag rawRecovery = root.get("material_recovery");
                if (!(rawRecovery instanceof ListTag recoveryList)
                        || (recoveryList.size() > 0 && recoveryList.getElementType() != Tag.TAG_COMPOUND)
                        || recoveryList.size() > MAX_TASKS) return false;
                for (int i = 0; i < recoveryList.size(); i++) {
                    CompoundTag entry = recoveryList.getCompound(i);
                    if (!entry.contains("task", Tag.TAG_STRING) || !entry.contains("status", Tag.TAG_STRING)
                            || !entry.contains("message", Tag.TAG_STRING) || !entry.contains("tick", Tag.TAG_LONG)
                            || !entry.contains("items", Tag.TAG_LIST)) return false;
                    UUID taskId;
                    try {
                        taskId = UUID.fromString(entry.getString("task"));
                    } catch (IllegalArgumentException malformedId) {
                        return false;
                    }
                    MachineExecutionTask task = restoredTasks.get(taskId);
                    String status = entry.getString("status");
                    String message = entry.getString("message");
                    Tag itemTag = entry.get("items");
                    if (task == null || restoredOutputs.containsKey(taskId)
                            || !("RECOVERY_REQUIRED".equals(status) || "REVIEWED".equals(status))
                            || message.length() > 256
                            || entry.getLong("tick") < 0
                            || !(itemTag instanceof ListTag rawItems)
                            || (rawItems.size() > 0 && rawItems.getElementType() != Tag.TAG_COMPOUND)
                            || rawItems.size() > 64
                            || restoredRecovery.containsKey(taskId)) return false;
                    List<ItemStack> items = new ArrayList<>();
                    for (int j = 0; j < rawItems.size(); j++) {
                        Optional<ItemStack> decoded = ItemStack.parse(registries, rawItems.getCompound(j));
                        if (decoded.isEmpty() || decoded.get().isEmpty()) return false;
                        items.add(decoded.get().copy());
                    }
                    if (items.isEmpty()) return false;
                    restoredRecovery.put(taskId, new MaterialRecoveryRecord(taskId, status,
                            message, items, entry.getLong("tick")));
                }
            }
            Map<UUID, MachineExecutionTask> safeTasks = new HashMap<>();
            for (MachineExecutionTask task : restoredTasks.values()) {
                boolean interrupted = !task.terminal();
                String message = task.message();
                if (interrupted) {
                    message = "服务器重启后未恢复机器执行会话；任务已安全终止，请重新规划";
                }
                MachineExecutionTask safe = interrupted
                        ? new MachineExecutionTask(task.id(), task.owner(), task.dimension(),
                                task.position(), task.blockId(), task.recipeId(), task.totalCrafts(),
                                task.completedCrafts(), MachineExecutionTask.State.FAILED,
                                task.createdTick(), Math.max(task.updatedTick(), now), message)
                        : task;
                safeTasks.put(safe.id(), safe);
            }

            synchronized (TASKS) {
                TASKS.clear();
                TASKS.putAll(safeTasks);
                DEPENDENCIES = graph.get();
                COMPLETED_OUTPUTS.clear();
                restoredOutputs.forEach((id, stacks) -> COMPLETED_OUTPUTS.put(id, copyStacks(stacks)));
                MATERIAL_RECOVERY.clear();
                MATERIAL_RECOVERY.putAll(restoredRecovery);
                OPERATIONS.clear();
                ACTIVE_OPERATIONS.clear();
                MACHINE_LEASES.clear();
                OUTPUT_CLAIMS.clear();
                CLAIM_TOKENS.clear();
                RECOVERY_HELD_CLAIMS.clear();
                // Any queued descendant of an interrupted or failed prerequisite is
                // also terminalized before the scheduler can observe this snapshot.
                for (UUID id : graph.get().topologicalOrder()) {
                    MachineExecutionTask task = TASKS.get(id);
                    if (task == null || task.terminal()) continue;
                    boolean blocked = graph.get().prerequisitesOf(id).stream().anyMatch(dep -> {
                        MachineExecutionTask prerequisite = TASKS.get(dep);
                        return prerequisite == null || prerequisite.state() != MachineExecutionTask.State.COMPLETED
                                || !COMPLETED_OUTPUTS.containsKey(dep);
                    });
                    if (blocked) {
                        TASKS.put(id, new MachineExecutionTask(task.id(), task.owner(), task.dimension(),
                                task.position(), task.blockId(), task.recipeId(), task.totalCrafts(),
                                task.completedCrafts(), MachineExecutionTask.State.FAILED,
                                task.createdTick(), Math.max(task.updatedTick(), now),
                                "上游任务未能安全恢复，依赖链已终止"));
                    }
                }
            }
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /** Pure schema and graph consistency checks for the world-level persistence codec. */
    public static boolean worldSnapshotBoundarySelfTest(HolderLookup.Provider registries) {
        if (registries == null) return false;
        CompoundTag malformed = new CompoundTag();
        malformed.putInt("schema", 1);
        malformed.put("tasks", new ListTag());
        malformed.put("dependencies", MachineExecutionDependencyGraph.empty().saveSnapshot());
        malformed.put("outputs", new ListTag());
        CompoundTag wrongTasks = malformed.copy();
        ListTag invalid = new ListTag();
        invalid.add(net.minecraft.nbt.StringTag.valueOf("not-a-task"));
        wrongTasks.put("tasks", invalid);
        boolean wrongListRejected = !restoreWorldSnapshot(wrongTasks, registries, 0);
        CompoundTag wrongGraph = malformed.copy();
        wrongGraph.putString("dependencies", "invalid");
        boolean wrongGraphRejected = !restoreWorldSnapshot(wrongGraph, registries, 0);

        // A task cannot be restored as both a freely claimable output and a
        // manually held recovery record: that would create two paths to the same items.
        UUID conflictTaskId = UUID.randomUUID();
        MachineExecutionTask completed = new MachineExecutionTask(conflictTaskId,
                UUID.randomUUID(), net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                net.minecraft.core.BlockPos.ZERO,
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:iron_ingot"),
                1, 1, MachineExecutionTask.State.COMPLETED, 0, 0, "done");
        CompoundTag conflicting = new CompoundTag();
        conflicting.putInt("schema", 1);
        ListTag conflictTasks = new ListTag();
        CompoundTag taskEntry = new CompoundTag();
        taskEntry.put("snapshot", completed.saveSnapshot());
        conflictTasks.add(taskEntry);
        conflicting.put("tasks", conflictTasks);
        conflicting.put("dependencies", MachineExecutionDependencyGraph.empty()
                .withTask(conflictTaskId).saveSnapshot());
        CompoundTag outputEntry = new CompoundTag();
        outputEntry.putString("task", conflictTaskId.toString());
        ListTag outputStacks = new ListTag();
        outputStacks.add(net.minecraft.world.item.Items.STONE.getDefaultInstance().save(registries));
        outputEntry.put("stacks", outputStacks);
        ListTag conflictOutputs = new ListTag();
        conflictOutputs.add(outputEntry);
        conflicting.put("outputs", conflictOutputs);
        CompoundTag recoveryEntry = new CompoundTag();
        recoveryEntry.putString("task", conflictTaskId.toString());
        recoveryEntry.putString("status", "RECOVERY_REQUIRED");
        recoveryEntry.putString("message", "conflicting ownership");
        recoveryEntry.putLong("tick", 0);
        ListTag recoveryItems = new ListTag();
        recoveryItems.add(net.minecraft.world.item.Items.STONE.getDefaultInstance().save(registries));
        recoveryEntry.put("items", recoveryItems);
        ListTag conflictRecovery = new ListTag();
        conflictRecovery.add(recoveryEntry);
        conflicting.put("material_recovery", conflictRecovery);
        boolean duplicateOutputOwnershipRejected =
                !restoreWorldSnapshot(conflicting, registries, 0);

        return wrongListRejected && wrongGraphRejected && duplicateOutputOwnershipRejected;
    }

    /**
     * Save task history to the owning player's persistent data. Live adapter objects,
     * output inventories, claims and dependency edges are intentionally not serialized.
     */
    public static void savePlayerTasks(ServerPlayer player) {
        if (player == null || player.getServer() == null || !player.getServer().isSameThread()) return;
        ListTag snapshots = new ListTag();
        List<MachineExecutionTask> owned = TASKS.values().stream()
                .filter(task -> task.owner().equals(player.getUUID()))
                .sorted(Comparator.comparingLong(MachineExecutionTask::createdTick)
                        .thenComparing(task -> task.id().toString()))
                .toList();
        int firstRetained = Math.max(0, owned.size() - MAX_TASKS);
        for (int index = firstRetained; index < owned.size(); index++) {
            CompoundTag entry = new CompoundTag();
            entry.put("snapshot", owned.get(index).saveSnapshot());
            snapshots.add(entry);
        }
        player.getPersistentData().put(PERSISTED_TASKS_KEY, snapshots);
    }

    /**
     * Restore durable task history after login. Any task that was nonterminal, or
     * completed with outputs that were not durably escrowed, is failed closed: the
     * machine session and item escrow cannot be reconstructed from a task snapshot.
     */
    public static void restorePlayerTasks(ServerPlayer player) {
        if (player == null || player.getServer() == null || !player.getServer().isSameThread()) return;
        ListTag snapshots = player.getPersistentData().getList(PERSISTED_TASKS_KEY, Tag.TAG_COMPOUND);
        long now = Math.max(0, player.serverLevel().getGameTime());
        int restored = 0;
        java.util.Set<UUID> seenTaskIds = new java.util.HashSet<>();
        for (int i = 0; i < snapshots.size() && restored < MAX_TASKS_PER_OWNER * 8; i++) {
            CompoundTag entry = snapshots.getCompound(i);
            if (!entry.contains("snapshot", Tag.TAG_COMPOUND)) continue;
            Optional<MachineExecutionTask> decoded =
                    MachineExecutionTask.loadSnapshot(entry.getCompound("snapshot"));
            if (decoded.isEmpty()) continue;
            MachineExecutionTask task = decoded.get();
            if (!task.owner().equals(player.getUUID()) || !seenTaskIds.add(task.id())) continue;
            if (!task.terminal() || task.state() == MachineExecutionTask.State.COMPLETED) {
                task = new MachineExecutionTask(task.id(), task.owner(), task.dimension(),
                        task.position(), task.blockId(), task.recipeId(), task.totalCrafts(),
                        task.completedCrafts(), MachineExecutionTask.State.FAILED,
                        task.createdTick(), Math.max(task.updatedTick(), now),
                        "服务器重启后未恢复机器会话或产物托管；已安全终止，请重新规划");
            }
            TASKS.putIfAbsent(task.id(), task);
            restored++;
        }
        savePlayerTasks(player);
    }

    private static void persistOwner(UUID owner) {
        MinecraftServer server = activeServer;
        if (server == null || !server.isSameThread() || owner == null) return;
        ServerPlayer player = server.getPlayerList().getPlayer(owner);
        if (player != null) savePlayerTasks(player);
    }

    /** Register a task only after the target has passed current server validation. */
    public static Optional<MachineExecutionTask> enqueue(ServerPlayer player, RecipeStep step) {
        return enqueue(player, step, 1);
    }

    public static Optional<MachineExecutionTask> enqueue(ServerPlayer player, RecipeStep step,
                                                           long crafts) {
        List<ItemStack> selected = step == null ? List.of() : step.inputs().stream()
                .map(ingredient -> {
                    ItemStack[] options = ingredient.getItems();
                    return options.length == 0 ? ItemStack.EMPTY : options[0].copy();
                }).toList();
        return enqueue(player, step, selected, crafts);
    }

    public static Optional<MachineExecutionTask> enqueue(ServerPlayer player, RecipeStep step,
                                                           List<ItemStack> selectedInputs, long crafts) {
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
        final MachineExecutionAdapterRegistry.Request request;
        try {
            request = MachineExecutionAdapterRegistry.createRequest(step, selectedInputs, crafts);
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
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
            try {
                DEPENDENCIES = DEPENDENCIES.withTask(task.id());
            } catch (IllegalArgumentException capacity) {
                return Optional.empty();
            }
            TASKS.put(task.id(), task);
            savePlayerTasks(player);
            RecipeStep safeStep = new RecipeStep(step.id(), step.result().copy(),
                    List.copyOf(step.inputs()), step.station(), step.machineTarget());
            OPERATIONS.put(task.id(), new PendingOperation(safeStep, request));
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

    /**
     * Link an existing upstream task to a queued downstream task.
     * Both tasks must belong to the requesting player; cycles and duplicates are rejected.
     */
    public static boolean addDependency(ServerPlayer player, UUID upstreamId, UUID downstreamId) {
        if (player == null || upstreamId == null || downstreamId == null
                || player.getServer() == null || !player.getServer().isSameThread()) return false;
        synchronized (TASKS) {
            MachineExecutionTask upstream = TASKS.get(upstreamId);
            MachineExecutionTask downstream = TASKS.get(downstreamId);
            if (upstream == null || downstream == null
                    || !upstream.owner().equals(player.getUUID())
                    || !downstream.owner().equals(player.getUUID())
                    || downstream.state() != MachineExecutionTask.State.QUEUED) return false;
            try {
                DEPENDENCIES = DEPENDENCIES.withDependency(upstreamId, downstreamId);
                return true;
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
    }

    /** A queued task may start only after every prerequisite has verified retained outputs. */
    private static boolean prerequisitesReady(UUID taskId) {
        MachineExecutionDependencyGraph graph = DEPENDENCIES;
        for (UUID prerequisite : graph.prerequisitesOf(taskId)) {
            MachineExecutionTask upstream = TASKS.get(prerequisite);
            if (upstream == null || upstream.state() != MachineExecutionTask.State.COMPLETED
                    || !COMPLETED_OUTPUTS.containsKey(prerequisite)
                    || COMPLETED_OUTPUTS.get(prerequisite).isEmpty()) return false;
        }
        return true;
    }

    /** Return only the requesting owner's direct prerequisites in stable order. */
    public static List<UUID> prerequisites(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null) return List.of();
        MachineExecutionTask task = TASKS.get(taskId);
        if (task == null || !task.owner().equals(player.getUUID())) return List.of();
        return DEPENDENCIES.prerequisitesOf(taskId).stream()
                .filter(id -> {
                    MachineExecutionTask prerequisite = TASKS.get(id);
                    return prerequisite != null && prerequisite.owner().equals(player.getUUID());
                })
                .sorted(Comparator.comparing(UUID::toString))
                .limit(MachineExecutionDependencyGraph.MAX_DEPENDENCIES_PER_TASK)
                .toList();
    }
    public static Optional<MachineExecutionTask> get(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null) return Optional.empty();
        MachineExecutionTask task = TASKS.get(taskId);
        return task != null && task.owner().equals(player.getUUID())
                ? Optional.of(task) : Optional.empty();
    }

    /**
     * Read the actual outputs returned by a successful adapter. Ownership is checked
     * against the task snapshot, and every call receives defensive ItemStack copies.
     * An empty list means no output was reported; planned outputs are never substituted.
     */
    public static List<ItemStack> completedOutputs(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null) return List.of();
        MachineExecutionTask task = TASKS.get(taskId);
        if (task == null || !task.owner().equals(player.getUUID())
                || task.state() != MachineExecutionTask.State.COMPLETED) return List.of();
        return copyStacks(COMPLETED_OUTPUTS.get(taskId));
    }

    /**
     * Atomically claim verified outputs for a downstream recipe stage.
     *
     * <p>Unlike {@link #completedOutputs(ServerPlayer, UUID)}, this is single-use:
     * the snapshot is removed only after ownership, completion state and server-thread
     * checks pass. Callers must perform their inventory transaction only after a
     * non-empty result is returned, and must not retry a successful claim.</p>
     */
    public static List<ItemStack> takeCompletedOutputs(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null || player.getServer() == null
                || !player.getServer().isSameThread()) return List.of();
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null || !task.owner().equals(player.getUUID())
                    || task.state() != MachineExecutionTask.State.COMPLETED) return List.of();
            return claimCompletedOutputs(player.getUUID(), task, COMPLETED_OUTPUTS);
        }
    }

    /** A reserved output hand-off; outputs remain stored until commit succeeds. */
    public record OutputClaim(UUID token, UUID taskId, long reservedTick, List<ItemStack> outputs) {
        public OutputClaim {
            if (token == null || taskId == null || reservedTick < 0)
                throw new IllegalArgumentException("claim identity");
            outputs = copyStacks(outputs);
        }
        @Override public List<ItemStack> outputs() { return copyStacks(outputs); }
    }

    private static final ConcurrentMap<UUID, UUID> OUTPUT_CLAIMS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<UUID, OutputClaim> CLAIM_TOKENS = new ConcurrentHashMap<>();
    /** Claims with uncertain destination state stay locked until explicit recovery. */
    private static final java.util.Set<UUID> RECOVERY_HELD_CLAIMS = ConcurrentHashMap.newKeySet();

    /**
     * Reserve a completed task's verified outputs without consuming them.
     * The caller must commit only after its downstream inventory transaction succeeds,
     * or rollback the reservation if that transaction fails.
     */
    public static Optional<OutputClaim> reserveCompletedOutputs(ServerPlayer player, UUID taskId) {
        if (player == null || taskId == null || player.getServer() == null
                || !player.getServer().isSameThread()) return Optional.empty();
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null || !task.owner().equals(player.getUUID())
                    || task.state() != MachineExecutionTask.State.COMPLETED
                    || OUTPUT_CLAIMS.containsKey(taskId)) return Optional.empty();
            List<ItemStack> stored = COMPLETED_OUTPUTS.get(taskId);
            if (stored == null || stored.isEmpty()) return Optional.empty();
            OutputClaim claim = new OutputClaim(UUID.randomUUID(), taskId,
                    player.level().getGameTime(), stored);
            OUTPUT_CLAIMS.put(taskId, claim.token());
            CLAIM_TOKENS.put(claim.token(), claim);
            return Optional.of(claim);
        }
    }

    /** Consume a reservation after downstream投料成功, retaining any unconsumed outputs. */
    public static boolean commitOutputClaim(ServerPlayer player, UUID token) {
        return commitOutputClaim(player, token, List.of());
    }

    /** Commit only the consumed portion; leftover verified outputs remain claimable. */
    public static boolean commitOutputClaim(ServerPlayer player, UUID token,
                                             List<ItemStack> remainingOutputs) {
        if (player == null || token == null || remainingOutputs == null
                || player.getServer() == null || !player.getServer().isSameThread()) return false;
        synchronized (TASKS) {
            OutputClaim claim = CLAIM_TOKENS.get(token);
            if (claim == null || !token.equals(OUTPUT_CLAIMS.get(claim.taskId()))) return false;
            MachineExecutionTask task = TASKS.get(claim.taskId());
            if (task == null || !task.owner().equals(player.getUUID())
                    || task.state() != MachineExecutionTask.State.COMPLETED) return false;
            List<ItemStack> leftovers = copyStacks(remainingOutputs);
            if (!isValidOutputRemainder(claim.outputs(), leftovers)) return false;
            CLAIM_TOKENS.remove(token);
            OUTPUT_CLAIMS.remove(claim.taskId(), token);
            RECOVERY_HELD_CLAIMS.remove(token);
            if (leftovers.isEmpty()) COMPLETED_OUTPUTS.remove(claim.taskId());
            else COMPLETED_OUTPUTS.put(claim.taskId(), leftovers);
            return true;
        }
    }

    /**
     * Move actual upstream output stacks into downstream machine input destinations.
     * The upstream claim is consumed only after MachineMaterialTransaction reports
     * SUCCESS. A clean rollback releases the claim; uncertain recovery keeps it locked
     * so a later retry cannot duplicate items.
     */
    public static Optional<MachineMaterialTransaction.Result> transferClaimedOutputs(
            ServerPlayer player, UUID upstreamTaskId,
            List<? extends MachineMaterialTransaction.Destination> destinations,
            List<ItemStack> requestedStacks) {
        if (player == null || upstreamTaskId == null || destinations == null
                || requestedStacks == null || player.getServer() == null
                || !player.getServer().isSameThread()) return Optional.empty();
        Optional<OutputClaim> reserved = reserveCompletedOutputs(player, upstreamTaskId);
        if (reserved.isEmpty()) return Optional.empty();
        OutputClaim claim = reserved.get();
        List<ItemStack> available = new ArrayList<>(claim.outputs());
        MachineMaterialTransaction.Source source = new MachineMaterialTransaction.Source() {
            @Override public ItemStack simulateExtract(ItemStack requested) {
                return countFrom(available, requested, false);
            }
            @Override public ItemStack extract(ItemStack requested) {
                return countFrom(available, requested, true);
            }
            @Override public ItemStack restore(ItemStack stack) {
                if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
                int remaining = stack.getCount();
                for (ItemStack stored : available) {
                    if (ItemStack.isSameItemSameComponents(stored, stack)
                            && stored.getCount() < stored.getMaxStackSize()) {
                        int moved = Math.min(remaining, stored.getMaxStackSize() - stored.getCount());
                        stored.grow(moved);
                        remaining -= moved;
                        if (remaining == 0) return ItemStack.EMPTY;
                    }
                }
                while (remaining > 0) {
                    int moved = Math.min(remaining, stack.getMaxStackSize());
                    ItemStack part = stack.copy();
                    part.setCount(moved);
                    available.add(part);
                    remaining -= moved;
                }
                return ItemStack.EMPTY;
            }
        };
        MachineMaterialTransaction.Result result;
        try {
            result = MachineMaterialTransaction.transferAll(source, destinations, requestedStacks);
        } catch (RuntimeException failure) {
            // The transaction may have mutated a destination before throwing.
            // Keep the source claim locked rather than risk making those items claimable twice.
            RECOVERY_HELD_CLAIMS.add(claim.token());
            return Optional.empty();
        }
        if (result.status() == MachineMaterialTransaction.Status.SUCCESS) {
            if (!commitOutputClaim(player, claim.token(), available)) {
                RECOVERY_HELD_CLAIMS.add(claim.token());
            }
        } else if (result.status() == MachineMaterialTransaction.Status.RECOVERY_REQUIRED) {
            RECOVERY_HELD_CLAIMS.add(claim.token());
            recordMaterialRecovery(upstreamTaskId, result);
        } else {
            rollbackOutputClaim(player, claim.token());
        }
        return Optional.of(result);
    }


    /**
     * Atomically hand off the combined real outputs of every direct prerequisite
     * to one downstream machine. This is the multi-input/multi-upstream bridge:
     * no prerequisite claim is consumed unless the complete destination transaction
     * succeeds. A clean rollback releases every reservation; uncertain state holds
     * every reservation for explicit recovery.
     */
    public static Optional<MachineMaterialTransaction.Result> transferPrerequisiteOutputs(
            ServerPlayer player, UUID downstreamTaskId,
            List<? extends MachineMaterialTransaction.Destination> destinations,
            List<ItemStack> requestedStacks) {
        return transferPrerequisiteOutputs(player, downstreamTaskId, destinations, requestedStacks, null);
    }

    /**
     * Same multi-prerequisite transaction with an external-storage fallback.
     * Verified prerequisite outputs are consumed first; only shortages are
     * extracted from the adapter's real storage source.
     */
    public static Optional<MachineMaterialTransaction.Result> transferPrerequisiteOutputs(
            ServerPlayer player, UUID downstreamTaskId,
            List<? extends MachineMaterialTransaction.Destination> destinations,
            List<ItemStack> requestedStacks, MachineMaterialTransaction.Source fallbackSource) {
        if (player == null || downstreamTaskId == null || destinations == null
                || requestedStacks == null || player.getServer() == null
                || !player.getServer().isSameThread()) return Optional.empty();

        List<UUID> upstreamIds = DEPENDENCIES.prerequisitesOf(downstreamTaskId).stream()
                .sorted(Comparator.comparing(UUID::toString)).toList();
        if (upstreamIds.isEmpty()) return Optional.empty();

        List<OutputClaim> claims = new ArrayList<>();
        for (UUID upstreamId : upstreamIds) {
            Optional<OutputClaim> reserved = reserveCompletedOutputs(player, upstreamId);
            if (reserved.isEmpty()) {
                for (OutputClaim claim : claims) rollbackOutputClaim(player, claim.token());
                return Optional.empty();
            }
            claims.add(reserved.get());
        }

        List<List<ItemStack>> availableByClaim = new ArrayList<>();
        for (OutputClaim claim : claims) availableByClaim.add(new ArrayList<>(claim.outputs()));
        record Allocation(int sourceIndex, ItemStack stack) {}
        List<Allocation> allocations = new ArrayList<>();

        MachineMaterialTransaction.Source combinedSource = new MachineMaterialTransaction.Source() {
            @Override
            public ItemStack simulateExtract(ItemStack requested) {
                if (requested == null || requested.isEmpty()) return ItemStack.EMPTY;
                long count = 0;
                for (List<ItemStack> available : availableByClaim) {
                    for (ItemStack stack : available) {
                        if (ItemStack.isSameItemSameComponents(stack, requested)) {
                            count += stack.getCount();
                        }
                    }
                }
                if (fallbackSource != null && count < requested.getCount()) {
                    ItemStack shortage = requested.copy();
                    shortage.setCount((int) Math.min(Integer.MAX_VALUE, requested.getCount() - count));
                    ItemStack simulated = fallbackSource.simulateExtract(shortage);
                    if (simulated != null && ItemStack.isSameItemSameComponents(simulated, requested)) {
                        count += simulated.getCount();
                    }
                }
                return count >= requested.getCount() ? requested.copy() : ItemStack.EMPTY;
            }

            @Override
            public ItemStack extract(ItemStack requested) {
                if (simulateExtract(requested).isEmpty()) return ItemStack.EMPTY;
                int remaining = requested.getCount();
                for (int sourceIndex = 0; sourceIndex < availableByClaim.size() && remaining > 0; sourceIndex++) {
                    List<ItemStack> available = availableByClaim.get(sourceIndex);
                    for (int i = 0; i < available.size() && remaining > 0; i++) {
                        ItemStack stack = available.get(i);
                        if (!ItemStack.isSameItemSameComponents(stack, requested)) continue;
                        int moved = Math.min(remaining, stack.getCount());
                        ItemStack allocated = stack.copy();
                        allocated.setCount(moved);
                        allocations.add(new Allocation(sourceIndex, allocated));
                        stack.shrink(moved);
                        remaining -= moved;
                    }
                    available.removeIf(ItemStack::isEmpty);
                }
                if (remaining > 0 && fallbackSource != null) {
                    ItemStack shortage = requested.copy();
                    shortage.setCount(remaining);
                    ItemStack extracted = fallbackSource.extract(shortage);
                    if (extracted != null && !extracted.isEmpty()
                            && ItemStack.isSameItemSameComponents(extracted, requested)
                            && extracted.getCount() <= remaining) {
                        allocations.add(new Allocation(-1, extracted.copy()));
                        remaining -= extracted.getCount();
                    }
                }
                int extractedCount = requested.getCount() - remaining;
                if (extractedCount <= 0) return ItemStack.EMPTY;
                ItemStack actual = requested.copy();
                actual.setCount(extractedCount);
                return actual;
            }

            @Override
            public ItemStack restore(ItemStack stack) {
                if (stack == null || stack.isEmpty()) return ItemStack.EMPTY;
                int remaining = stack.getCount();
                for (int i = allocations.size() - 1; i >= 0 && remaining > 0; i--) {
                    Allocation allocation = allocations.get(i);
                    ItemStack allocated = allocation.stack();
                    if (allocated.isEmpty()
                            || !ItemStack.isSameItemSameComponents(allocated, stack)) continue;
                    int moved = Math.min(remaining, allocated.getCount());
                    ItemStack restored = allocated.copy();
                    restored.setCount(moved);
                    if (allocation.sourceIndex() >= 0) {
                        availableByClaim.get(allocation.sourceIndex()).add(restored);
                        allocated.shrink(moved);
                        remaining -= moved;
                    } else if (fallbackSource != null) {
                        ItemStack unaccepted = fallbackSource.restore(restored);
                        if (unaccepted == null) continue;
                        int restoredCount = moved - unaccepted.getCount();
                        if (restoredCount > 0) {
                            allocated.shrink(restoredCount);
                            remaining -= restoredCount;
                        }
                    }
                }
                allocations.removeIf(allocation -> allocation.stack().isEmpty());
                if (remaining == 0) return ItemStack.EMPTY;
                ItemStack remainder = stack.copy();
                remainder.setCount(remaining);
                return remainder;
            }
        };

        MachineMaterialTransaction.Result result;
        try {
            result = MachineMaterialTransaction.transferAll(combinedSource, destinations, requestedStacks);
        } catch (RuntimeException failure) {
            for (OutputClaim claim : claims) RECOVERY_HELD_CLAIMS.add(claim.token());
            return Optional.empty();
        }

        if (result != null && result.status() == MachineMaterialTransaction.Status.SUCCESS) {
            for (int i = 0; i < claims.size(); i++) {
                if (!commitOutputClaim(player, claims.get(i).token(), availableByClaim.get(i))) {
                    RECOVERY_HELD_CLAIMS.add(claims.get(i).token());
                }
            }
        } else if (result != null
                && result.status() != MachineMaterialTransaction.Status.RECOVERY_REQUIRED) {
            // Validation and extraction failures either happened before mutation
            // or were fully rolled back by transferAll; do not strand reservations.
            for (OutputClaim claim : claims) rollbackOutputClaim(player, claim.token());
        } else {
            for (OutputClaim claim : claims) RECOVERY_HELD_CLAIMS.add(claim.token());
            if (result != null) recordMaterialRecovery(downstreamTaskId, result);
        }
        return Optional.ofNullable(result);
    }

    private static ItemStack countFrom(List<ItemStack> available, ItemStack requested, boolean extract) {
        if (requested == null || requested.isEmpty()) return ItemStack.EMPTY;
        int needed = requested.getCount();
        int found = 0;
        for (ItemStack stack : available) {
            if (!ItemStack.isSameItemSameComponents(stack, requested)) continue;
            found += stack.getCount();
            if (found >= needed) break;
        }
        if (found < needed) return ItemStack.EMPTY;
        if (!extract) return requested.copy();
        int remaining = needed;
        for (int i = 0; i < available.size() && remaining > 0; i++) {
            ItemStack stack = available.get(i);
            if (!ItemStack.isSameItemSameComponents(stack, requested)) continue;
            int moved = Math.min(remaining, stack.getCount());
            stack.shrink(moved);
            remaining -= moved;
        }
        available.removeIf(ItemStack::isEmpty);
        return requested.copy();
    }

    /** Release a reservation after downstream preparation/commit fails; outputs remain available. */
    public static boolean rollbackOutputClaim(ServerPlayer player, UUID token) {
        if (player == null || token == null || player.getServer() == null
                || !player.getServer().isSameThread()) return false;
        synchronized (TASKS) {
            OutputClaim claim = CLAIM_TOKENS.get(token);
            if (claim == null || !token.equals(OUTPUT_CLAIMS.get(claim.taskId()))) return false;
            MachineExecutionTask task = TASKS.get(claim.taskId());
            if (task == null || !task.owner().equals(player.getUUID())) return false;
            CLAIM_TOKENS.remove(token);
            OUTPUT_CLAIMS.remove(claim.taskId(), token);
            return true;
        }
    }

    /** Legacy single-call claim; prefer reserve/commit/rollback for transactional hand-off. */
    @Deprecated
    private static List<ItemStack> claimCompletedOutputs(UUID requester,
                                                         MachineExecutionTask task,
                                                         Map<UUID, List<ItemStack>> outputs) {
        if (requester == null || task == null || outputs == null
                || !task.owner().equals(requester)
                || task.state() != MachineExecutionTask.State.COMPLETED) return List.of();
        List<ItemStack> stored = outputs.remove(task.id());
        return copyStacks(stored);
    }

    private static List<ItemStack> copyStacks(List<ItemStack> stacks) {
        if (stacks == null || stacks.isEmpty()) return List.of();
        if (stacks.size() > 64) {
            throw new IllegalArgumentException("机器产物堆栈超过 64 项，拒绝静默截断");
        }
        List<ItemStack> copied = new ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) {
            if (stack == null) {
                throw new IllegalArgumentException("机器产物列表包含 null 堆栈");
            }
            if (!stack.isEmpty()) copied.add(stack.copy());
        }
        return List.copyOf(copied);
    }

    /**
     * Cancel queued work immediately. A running native operation can only be
     * cancelled when its adapter explicitly guarantees a safe machine-side rollback.
     */
    public static boolean cancel(ServerPlayer player, UUID taskId, long gameTick) {
        if (player == null || taskId == null || player.getServer() == null
                || !player.getServer().isSameThread()) return false;
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null || !task.owner().equals(player.getUUID())) return false;
            long tick = Math.max(gameTick, task.updatedTick());
            if (task.state() == MachineExecutionTask.State.QUEUED) {
                TASKS.put(taskId, task.transition(MachineExecutionTask.State.CANCELLED,
                        tick, "玩家取消"));
                savePlayerTasks(player);
                cleanupOperation(taskId);
                failQueuedDescendants(taskId, tick);
                return true;
            }
            if (task.state() != MachineExecutionTask.State.RUNNING) return false;

            PendingOperation pending = OPERATIONS.get(taskId);
            ActiveOperation active = ACTIVE_OPERATIONS.get(taskId);
            if (pending == null || active == null || !active.adapter().canCancel()) return false;

            var validation = com.slvniubi1.recursivecraft.integration.machine.MachineTargetValidator
                    .validateForExecution(player, pending.step().machineTarget());
            if (!validation.valid()) return false;
            try {
                boolean cancelled = active.adapter().cancel(player, validation.level(),
                        task.position(), validation.blockEntity(), pending.request(), active.prepared());
                if (!cancelled) return false;
                MachineExecutionTask current = TASKS.get(taskId);
                if (current == null || current.state() != MachineExecutionTask.State.RUNNING) return false;
                TASKS.put(taskId, current.transition(MachineExecutionTask.State.CANCELLED,
                        tick, "玩家取消，机器已安全停止"));
                savePlayerTasks(player);
                cleanupOperation(taskId);
                COMPLETED_OUTPUTS.remove(taskId);
                fail(taskId, tick, "上游机器任务已安全取消，依赖链已终止");
                return true;
            } catch (RuntimeException ignored) {
                return false;
            }
        }
    }

    public static Optional<MachineExecutionTask> transition(
            UUID taskId, MachineExecutionTask.State next, long gameTick, String message) {
        if (taskId == null || next == null) return Optional.empty();
        if (next == MachineExecutionTask.State.FAILED) {
            fail(taskId, gameTick, message);
            return Optional.ofNullable(TASKS.get(taskId));
        }
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            if (task == null) return Optional.empty();
            try {
                MachineExecutionTask updated = task.transition(next,
                        Math.max(gameTick, task.updatedTick()), message);
                TASKS.put(taskId, updated);
                persistOwner(updated.owner());
                if (next == MachineExecutionTask.State.CANCELLED) {
                    fail(taskId, gameTick, "上游任务已取消，依赖链已安全终止");
                }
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
                persistOwner(updated.owner());
                return Optional.of(updated);
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                return Optional.empty();
            }
        }
    }

    /**
     * Release abandoned reservations after a bounded window. This never removes the
     * completed output snapshot, so a later downstream attempt can reserve it again.
     */
    private static int pruneOutputClaims(long currentTick) {
        if (currentTick < 0) return 0;
        synchronized (TASKS) {
            List<UUID> expired = CLAIM_TOKENS.values().stream()
                    .filter(claim -> !RECOVERY_HELD_CLAIMS.contains(claim.token())
                            && currentTick >= claim.reservedTick()
                            && currentTick - claim.reservedTick() > OUTPUT_CLAIM_TIMEOUT_TICKS)
                    .map(OutputClaim::token).toList();
            int released = 0;
            for (UUID token : expired) {
                OutputClaim claim = CLAIM_TOKENS.remove(token);
                if (claim != null && OUTPUT_CLAIMS.remove(claim.taskId(), token)) released++;
            }
            return released;
        }
    }

    /** Visible to self-tests: verify timeout releases the lock but retains source outputs. */
    public static boolean outputClaimExpirySelfTest() {
        UUID owner = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        var task = new MachineExecutionTask(taskId, owner,
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                net.minecraft.core.BlockPos.ZERO,
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:iron_ingot"),
                1, 1, MachineExecutionTask.State.COMPLETED, 0, 1, "test");
        Map<UUID, List<ItemStack>> outputs = new HashMap<>();
        Map<UUID, UUID> active = new HashMap<>();
        Map<UUID, OutputClaim> claims = new HashMap<>();
        outputs.put(taskId, List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 2)));
        OutputClaim claim = new OutputClaim(UUID.randomUUID(), taskId, 10L, outputs.get(taskId));
        active.put(taskId, claim.token());
        claims.put(claim.token(), claim);
        boolean retainedBeforeExpiry = expireOutputClaims(210L, 200L, outputs, active, claims) == 0
                && active.containsKey(taskId);
        boolean releasedAfterExpiry = expireOutputClaims(211L, 200L, outputs, active, claims) == 1
                && !active.containsKey(taskId) && !claims.containsKey(claim.token())
                && outputs.containsKey(taskId) && outputs.get(taskId).get(0).getCount() == 2;
        return retainedBeforeExpiry && releasedAfterExpiry && task.state() == MachineExecutionTask.State.COMPLETED;
    }

    private static int expireOutputClaims(long currentTick, long timeout,
            Map<UUID, List<ItemStack>> outputs, Map<UUID, UUID> active,
            Map<UUID, OutputClaim> claims) {
        List<UUID> expired = claims.values().stream()
                .filter(claim -> currentTick >= claim.reservedTick()
                        && currentTick - claim.reservedTick() > timeout)
                .map(OutputClaim::token).toList();
        int released = 0;
        for (UUID token : expired) {
            OutputClaim claim = claims.remove(token);
            if (claim != null && active.remove(claim.taskId(), token)) released++;
        }
        return released;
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
            expired.forEach(id -> {
                // Expiring a prerequisite must never turn its dependants into roots.
                // Terminate queued descendants while the original edges still exist.
                fail(id, currentTick, "上游任务记录已过期，依赖产物不再可安全领取");
                cleanupOperation(id);
                TASKS.remove(id);
                COMPLETED_OUTPUTS.remove(id);
                clearOutputClaimsForTask(id);
                DEPENDENCIES = DEPENDENCIES.withoutTask(id);
            });
            return expired.size();
        }
    }

    /**
     * Advance one machine task per server tick. Synchronous adapters retain their
     * atomic commit path; lifecycle adapters are started once and polled over later ticks.
     */
    /** FIFO dispatch with a stable UUID tie-breaker; prevents map iteration order from starving tasks. */
    private static Comparator<MachineExecutionTask> queuedDispatchOrder() {
        return Comparator.comparingLong(MachineExecutionTask::createdTick)
                .thenComparing(task -> task.id().toString());
    }

    public static boolean schedulerFairnessSelfTest() {
        UUID later = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID firstTie = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID secondTie = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var a = new MachineExecutionTask(later, UUID.randomUUID(),
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                new net.minecraft.core.BlockPos(0, 64, 0),
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:smelting/iron"),
                1, 0, MachineExecutionTask.State.QUEUED, 20, 20, "");
        var b = new MachineExecutionTask(firstTie, UUID.randomUUID(),
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                new net.minecraft.core.BlockPos(1, 64, 0),
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:smelting/gold"),
                1, 0, MachineExecutionTask.State.QUEUED, 10, 10, "");
        var c = new MachineExecutionTask(secondTie, UUID.randomUUID(),
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                new net.minecraft.core.BlockPos(2, 64, 0),
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:smelting/copper"),
                1, 0, MachineExecutionTask.State.QUEUED, 10, 10, "");
        List<MachineExecutionTask> ordered = new ArrayList<>(List.of(a, c, b));
        ordered.sort(queuedDispatchOrder());
        boolean fifoAndStable = ordered.equals(List.of(b, c, a));
        boolean dependencyGate = !isDispatchEligible(false, 0, null, firstTie)
                && isDispatchEligible(true, 0, null, firstTie);
        boolean leaseOwnershipGate = !isDispatchEligible(true, 0, secondTie, firstTie)
                && isDispatchEligible(true, 0, firstTie, firstTie);
        boolean capacityGate = !isDispatchEligible(true, MAX_CONCURRENT_MACHINE_TASKS, null, firstTie)
                && !isDispatchEligible(true, -1, null, firstTie)
                && !isDispatchEligible(true, 0, null, null);
        return fifoAndStable && dependencyGate && leaseOwnershipGate && capacityGate;
    }

    /** Pure dispatch gate shared by scheduling and its boundary tests. */
    static boolean isDispatchEligible(boolean prerequisitesReady, int activeLeases,
                                      UUID leaseOwner, UUID taskId) {
        return prerequisitesReady && taskId != null && hasMachineCapacity(activeLeases)
                && (leaseOwner == null || leaseOwner.equals(taskId));
    }

    /** Pure scheduler-capacity check shared by dispatch and its boundary tests. */
    static boolean hasMachineCapacity(int activeLeases) {
        return activeLeases >= 0 && activeLeases < MAX_CONCURRENT_MACHINE_TASKS;
    }

    public static boolean schedulerCapacitySelfTest() {
        UUID task = UUID.randomUUID();
        UUID competitor = UUID.randomUUID();
        return hasMachineCapacity(0)
                && hasMachineCapacity(MAX_CONCURRENT_MACHINE_TASKS - 1)
                && !hasMachineCapacity(MAX_CONCURRENT_MACHINE_TASKS)
                && !hasMachineCapacity(MAX_CONCURRENT_MACHINE_TASKS + 1)
                && !hasMachineCapacity(-1)
                && isDispatchEligible(true, 0, null, task)
                && isDispatchEligible(true, 0, task, task)
                && !isDispatchEligible(false, 0, null, task)
                && !isDispatchEligible(true, MAX_CONCURRENT_MACHINE_TASKS, null, task)
                && !isDispatchEligible(true, 0, competitor, task)
                && !isDispatchEligible(true, 0, null, null)
                && schedulerFairnessSelfTest();
    }

    public static int tick(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return 0;
        activeServer = server;
        long now = server.overworld().getGameTime();
        prune(now);
        pruneOutputClaims(now);

        // Poll an already-running native machine before starting another operation.
        for (MachineExecutionTask task : TASKS.values().stream()
                .filter(candidate -> candidate.state() == MachineExecutionTask.State.RUNNING
                        && ACTIVE_OPERATIONS.containsKey(candidate.id()))
                .sorted(queuedDispatchOrder())
                .toList()) {
            ServerPlayer player = server.getPlayerList().getPlayer(task.owner());
            if (player == null) continue;
            PendingOperation pending = OPERATIONS.get(task.id());
            ActiveOperation active = ACTIVE_OPERATIONS.get(task.id());
            if (pending == null || active == null) {
                fail(task.id(), now, "机器执行会话丢失，无法安全确认产物");
                continue;
            }
            var validation = com.slvniubi1.recursivecraft.integration.machine.MachineTargetValidator
                    .validateForExecution(player, pending.step().machineTarget());
            if (!validation.valid()) {
                // A chunk unloading is not proof that the native machine operation
                // failed. Keep its live adapter session and resume polling when the
                // already-loaded target becomes available again; never force-load it.
                if (validation.status()
                        == com.slvniubi1.recursivecraft.integration.machine.MachineTargetValidator.Status.CHUNK_UNLOADED) {
                    continue;
                }
                fail(task.id(), now, "加工期间机器目标失效：" + validation.status());
                continue;
            }
            MachineExecutionAdapterRegistry.TickResult tick;
            try {
                tick = active.adapter().tick(player, validation.level(), task.position(),
                        validation.blockEntity(), pending.request(), active.prepared());
            } catch (RuntimeException exception) {
                fail(task.id(), now, "机器进度检查异常：" + exception.getClass().getSimpleName());
                continue;
            }
            if (tick == null) {
                fail(task.id(), now, "机器适配器未返回进度状态");
                continue;
            }
            if (tick.phase() == MachineExecutionAdapterRegistry.TickResult.Phase.FAILED) {
                // Preserve newly verified native-machine progress even when the
                // output cannot yet be committed to RS storage. The task remains
                // FAILED, but its completed-craft counter records physical work.
                long verified = Math.max(task.completedCrafts(),
                        Math.min(task.totalCrafts(), tick.completedCrafts()));
                if (verified > task.completedCrafts()) {
                    progress(task.id(), verified, now, "机器已核验 " + verified
                            + " 批加工；后续提交失败，产物需检查机器输出槽");
                }
                fail(task.id(), now, tick.message().isBlank() ? "机器加工失败" : tick.message());
                continue;
            }
            if (tick.phase() == MachineExecutionAdapterRegistry.TickResult.Phase.RUNNING) {
                // A lifecycle adapter must report monotonic, verified progress.
                // Silently ignoring a rejected update can leave a task running after
                // its observed output count has regressed (for example, an output
                // slot was modified while the machine was processing).
                if (progress(task.id(), Math.min(task.totalCrafts(), tick.completedCrafts()), now,
                        tick.message().isBlank() ? "机器正在原生加工" : tick.message()).isEmpty()) {
                    fail(task.id(), now, "机器回报的已核验进度发生回退或超出任务范围，已停止自动执行");
                }
                continue;
            }
            boolean verified = matchesExpectedOutputs(
                    pending.request().expectedOutputs(), tick.outputs());
            if (!verified) {
                fail(task.id(), now, "机器实际产物与计划不一致，已阻止下游使用");
            } else {
                COMPLETED_OUTPUTS.put(task.id(), copyStacks(tick.outputs()));
                transition(task.id(), MachineExecutionTask.State.COMPLETED, now,
                        tick.message().isBlank() ? "机器加工完成，产物已核验" : tick.message());
                cleanupOperation(task.id());
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "机器工序已完成"), true);
            }
            continue;
        }

        for (MachineExecutionTask task : TASKS.values().stream()
                .filter(candidate -> candidate.state() == MachineExecutionTask.State.QUEUED)
                .sorted(Comparator.comparingLong(MachineExecutionTask::createdTick)
                        .thenComparing(candidate -> candidate.id().toString()))
                .toList()) {
            UUID currentLeaseOwner = MACHINE_LEASES.get(machineKey(task));
            if (!isDispatchEligible(prerequisitesReady(task.id()), MACHINE_LEASES.size(),
                    currentLeaseOwner, task.id())) continue;
            PendingOperation operation = OPERATIONS.get(task.id());
            if (operation == null) {
                fail(task.id(), now, "任务执行上下文已丢失，请重新计算合成树");
                return 1;
            }
            // A running lifecycle task keeps its lease while its owner is offline or
            // the target chunk is unloaded. Do not let another task touch that machine.
            ServerPlayer player = server.getPlayerList().getPlayer(task.owner());
            if (player == null) {
                // A queued task has not touched the machine yet, so ending it is safe.
                // Running lifecycle tasks are handled separately and must not be failed
                // merely because their owner temporarily disconnects.
                fail(task.id(), now, "任务所有者离线；机器尚未启动，任务已安全终止");
                return 1;
            }
            if (!MachineExecutionAdapterRegistry.supports(task.blockId())) {
                fail(task.id(), now, "该机器尚无真实执行适配器；当前只支持只读检查和任务排队");
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "机器任务未执行：该机器尚无执行适配器"), true);
                return 1;
            }
            if (transition(task.id(), MachineExecutionTask.State.PREPARING, now,
                    "正在重新验证机器与配方").isEmpty()) return 1;

            var lifecycle = MachineExecutionAdapterRegistry.lifecycleAdapter(task.blockId());
            if (lifecycle != null) {
                startLifecycle(task, player, operation, lifecycle, now);
                return 1;
            }

            if (!acquireMachineLease(task)) continue;
            MachineExecutionAdapterRegistry.ExecutionResult result =
                    MachineExecutionAdapterRegistry.execute(player, operation.step(), operation.request());
            boolean outputsVerified = result.successful()
                    && matchesExpectedOutputs(operation.request().expectedOutputs(), result.outputs());
            if (outputsVerified) {
                if (transition(task.id(), MachineExecutionTask.State.RUNNING, now,
                        "机器操作已提交，正在登记实际产物").isEmpty()) return 1;
                COMPLETED_OUTPUTS.put(task.id(), copyStacks(result.outputs()));
                transition(task.id(), MachineExecutionTask.State.COMPLETED, now,
                        result.message().isBlank() ? "机器操作已完成" : result.message());
            } else {
                String failure = result.successful()
                        ? "执行器返回的实际产物与计划产物不一致，已阻止下游使用"
                        : (result.message().isBlank() ? result.status().name() : result.message());
                fail(task.id(), now, failure);
            }
            cleanupOperation(task.id());
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    outputsVerified ? "机器工序已完成" : "机器工序执行失败："
                            + (result.successful() ? "实际产物校验未通过" : result.message())), true);
            return 1;
        }
        return 0;
    }

    private static void startLifecycle(MachineExecutionTask task, ServerPlayer player,
                                       PendingOperation pending,
                                       MachineExecutionAdapterRegistry.LifecycleAdapter adapter,
                                       long now) {
        var validation = com.slvniubi1.recursivecraft.integration.machine.MachineTargetValidator
                .validateForExecution(player, pending.step().machineTarget());
        if (!validation.valid()) {
            fail(task.id(), now, "机器预检前目标失效：" + validation.status());
            return;
        }
        try {
            var prepared = adapter.prepare(player, validation.level(), task.position(),
                    validation.blockEntity(), pending.request());
            if (prepared == null || !prepared.ready()) {
                fail(task.id(), now, prepared == null || prepared.message().isBlank()
                        ? "机器预检未通过" : prepared.message());
                return;
            }
            var commitValidation = com.slvniubi1.recursivecraft.integration.machine.MachineTargetValidator
                    .validateForExecution(player, pending.step().machineTarget());
            if (!commitValidation.valid()) {
                fail(task.id(), now, "机器启动前目标失效：" + commitValidation.status());
                return;
            }
            if (!acquireMachineLease(task)) {
                fail(task.id(), now, "目标机器已被另一个执行任务占用");
                return;
            }
            // Every lifecycle adapter must map the planned inputs to real machine
            // slots and a real storage source. The transaction is mandatory: a
            // successful preflight alone is never permission to start processing.
            var materialPlan = adapter.materialInputs(player, commitValidation.level(),
                    task.position(), commitValidation.blockEntity(), pending.request(),
                    prepared.operation());
            if (materialPlan == null || materialPlan.source() == null
                    || !materialPlan.matchesInputs(pending.request().expectedInputs())) {
                fail(task.id(), now, "机器适配器未提供完整的真实输入槽与库存来源映射");
                return;
            }
            MachineMaterialTransaction.Result materialTransfer;
            if (!DEPENDENCIES.prerequisitesOf(task.id()).isEmpty()) {
                Optional<MachineMaterialTransaction.Result> handoff =
                        transferPrerequisiteOutputs(player, task.id(), materialPlan.destinations(),
                                pending.request().expectedInputs(), materialPlan.source());
                if (handoff.isEmpty()) {
                    fail(task.id(), now, "上游产物与外部库存交接失败：未能安全预留全部前置产物");
                    return;
                }
                materialTransfer = handoff.get();
            } else {
                materialTransfer = MachineMaterialTransaction.transferAll(materialPlan.source(),
                        materialPlan.destinations(), pending.request().expectedInputs());
                if (materialTransfer != null) recordMaterialRecovery(task.id(), materialTransfer);
            }
            if (materialTransfer == null || !materialTransfer.successful()) {
                String detail = materialTransfer == null ? "投料事务未返回结果"
                        : materialTransfer.status() + "：" + materialTransfer.message();
                fail(task.id(), now, "启动前事务投料失败：" + detail);
                return;
            }

            var started = adapter.start(player, commitValidation.level(), task.position(),
                    commitValidation.blockEntity(), pending.request(), prepared.operation());
            if (started == null || !started.started()) {
                fail(task.id(), now, started == null || started.message().isBlank()
                        ? "机器未能开始加工" : started.message());
                return;
            }
            ACTIVE_OPERATIONS.put(task.id(), new ActiveOperation(adapter, prepared.operation()));
            if (transition(task.id(), MachineExecutionTask.State.RUNNING, now,
                    started.message().isBlank() ? "已投料，等待机器原生加工" : started.message()).isEmpty()) {
                // This transition should be guaranteed by PREPARING -> RUNNING.
                // If task state was changed unexpectedly, stop scheduling this session.
                fail(task.id(), now, "机器已启动，但任务状态无法切换为运行中；请检查机器输入槽与输出槽");
            }
        } catch (RuntimeException exception) {
            fail(task.id(), now, "机器启动异常：" + exception.getClass().getSimpleName());
        }
    }

    /**
     * Fail a task and every queued descendant before dependency edges can be pruned.
     * Descendants are still QUEUED by construction: a task cannot start while any
     * prerequisite is incomplete or lacks verified retained outputs.
     */
    private static void fail(UUID taskId, long now, String message) {
        synchronized (TASKS) {
            MachineExecutionTask task = TASKS.get(taskId);
            // A late/duplicate adapter callback must never erase outputs from a
            // completed task or turn a deliberately cancelled task into a failure.
            // Failure propagation is performed in this same critical section, so
            // terminal tasks need no second propagation pass.
            if (task == null || task.terminal()) return;
            {
                try {
                    MachineExecutionTask failed = task.transition(MachineExecutionTask.State.FAILED,
                            Math.max(now, task.updatedTick()), message);
                    TASKS.put(taskId, failed);
                    persistOwner(failed.owner());
                } catch (IllegalArgumentException | IllegalStateException ignored) {
                    return;
                }
            }
            cleanupOperation(taskId);
            COMPLETED_OUTPUTS.remove(taskId);
            clearOutputClaimsForTask(taskId);

            failQueuedDescendants(taskId, now);
        }
    }

    /**
     * A terminal cancellation cannot be routed through fail(): fail() correctly
     * ignores terminal tasks. Propagate its unavailable output to every queued
     * descendant explicitly, under the same task lock as the parent transition.
     */
    private static void failQueuedDescendants(UUID taskId, long now) {
        List<UUID> failed = propagateQueuedDescendants(taskId, now, TASKS, DEPENDENCIES);
        for (UUID descendantId : failed) {
            MachineExecutionTask descendant = TASKS.get(descendantId);
            if (descendant == null) continue;
            persistOwner(descendant.owner());
            cleanupOperation(descendantId);
            COMPLETED_OUTPUTS.remove(descendantId);
            clearOutputClaimsForTask(descendantId);
        }
    }

    /** Pure state transition used by production and the regression test. */
    private static List<UUID> propagateQueuedDescendants(UUID taskId, long now,
            Map<UUID, MachineExecutionTask> tasks, MachineExecutionDependencyGraph graph) {
        if (taskId == null || now < 0 || tasks == null || graph == null) return List.of();
        List<UUID> failed = new ArrayList<>();
        for (UUID descendantId : graph.descendantsOf(taskId).stream()
                .sorted(Comparator.comparing(UUID::toString)).toList()) {
            MachineExecutionTask descendant = tasks.get(descendantId);
            if (descendant == null || descendant.terminal()
                    || descendant.state() != MachineExecutionTask.State.QUEUED) continue;
            MachineExecutionTask updated = descendant.transition(
                    MachineExecutionTask.State.FAILED, Math.max(now, descendant.updatedTick()),
                    "上游机器任务失败或取消，依赖链已安全终止");
            tasks.put(descendantId, updated);
            failed.add(descendantId);
        }
        return List.copyOf(failed);
    }

    /** Regression: cancellation in a diamond chain fails every queued descendant only. */
    public static boolean cancellationPropagationSelfTest() {
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000101");
        UUID root = UUID.fromString("00000000-0000-0000-0000-000000000102");
        UUID left = UUID.fromString("00000000-0000-0000-0000-000000000103");
        UUID right = UUID.fromString("00000000-0000-0000-0000-000000000104");
        UUID join = UUID.fromString("00000000-0000-0000-0000-000000000105");
        UUID unrelated = UUID.fromString("00000000-0000-0000-0000-000000000106");
        var dimension = net.minecraft.resources.ResourceLocation.parse("minecraft:overworld");
        var block = net.minecraft.resources.ResourceLocation.parse("minecraft:furnace");
        var recipe = net.minecraft.resources.ResourceLocation.parse("minecraft:iron_ingot");
        Map<UUID, MachineExecutionTask> tasks = new HashMap<>();
        tasks.put(root, new MachineExecutionTask(root, owner, dimension,
                net.minecraft.core.BlockPos.ZERO, block, recipe, 1, 0,
                MachineExecutionTask.State.CANCELLED, 0, 5, "玩家取消"));
        for (UUID id : List.of(left, right, join, unrelated)) {
            tasks.put(id, new MachineExecutionTask(id, owner, dimension,
                    net.minecraft.core.BlockPos.ZERO, block, recipe, 1, 0,
                    MachineExecutionTask.State.QUEUED, 0, 0, ""));
        }
        MachineExecutionDependencyGraph graph = MachineExecutionDependencyGraph.empty()
                .withTask(root).withTask(left).withTask(right).withTask(join).withTask(unrelated)
                .withDependency(root, left).withDependency(root, right)
                .withDependency(left, join).withDependency(right, join);
        List<UUID> failed = propagateQueuedDescendants(root, 5, tasks, graph);
        return failed.size() == 3
                && tasks.get(left).state() == MachineExecutionTask.State.FAILED
                && tasks.get(right).state() == MachineExecutionTask.State.FAILED
                && tasks.get(join).state() == MachineExecutionTask.State.FAILED
                && tasks.get(unrelated).state() == MachineExecutionTask.State.QUEUED
                && tasks.get(root).state() == MachineExecutionTask.State.CANCELLED;
    }

    private static String machineKey(MachineExecutionTask task) {
        return task.dimension().toString() + "@" + task.position().asLong();
    }

    /** Remove every reservation record for a task, including recovery locks. */
    private static void clearOutputClaimsForTask(UUID taskId) {
        clearOutputClaims(taskId, OUTPUT_CLAIMS, CLAIM_TOKENS, RECOVERY_HELD_CLAIMS);
    }

    private static void clearOutputClaims(UUID taskId, Map<UUID, UUID> active,
            Map<UUID, OutputClaim> tokens, java.util.Set<UUID> recoveryHeld) {
        if (taskId == null || active == null || tokens == null || recoveryHeld == null) return;
        UUID activeToken = active.remove(taskId);
        if (activeToken != null) {
            tokens.remove(activeToken);
            recoveryHeld.remove(activeToken);
        }
        List<UUID> orphanedTokens = tokens.values().stream()
                .filter(claim -> taskId.equals(claim.taskId()))
                .map(OutputClaim::token).toList();
        for (UUID token : orphanedTokens) {
            tokens.remove(token);
            recoveryHeld.remove(token);
        }
    }

    /** Pure regression test: clear all tokens for one task without touching another task. */
    public static boolean outputClaimCleanupSelfTest() {
        UUID target = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID activeToken = UUID.randomUUID();
        UUID orphanToken = UUID.randomUUID();
        UUID otherToken = UUID.randomUUID();
        Map<UUID, UUID> active = new HashMap<>();
        Map<UUID, OutputClaim> tokens = new HashMap<>();
        java.util.Set<UUID> held = new java.util.HashSet<>();
        active.put(target, activeToken);
        active.put(other, otherToken);
        tokens.put(activeToken, new OutputClaim(activeToken, target, 1, List.of()));
        tokens.put(orphanToken, new OutputClaim(orphanToken, target, 2, List.of()));
        tokens.put(otherToken, new OutputClaim(otherToken, other, 3, List.of()));
        held.add(activeToken);
        held.add(orphanToken);
        held.add(otherToken);
        clearOutputClaims(target, active, tokens, held);
        boolean targetCleared = !active.containsKey(target)
                && !tokens.containsKey(activeToken) && !tokens.containsKey(orphanToken)
                && !held.contains(activeToken) && !held.contains(orphanToken);
        boolean unrelatedPreserved = active.get(other).equals(otherToken)
                && tokens.containsKey(otherToken) && held.contains(otherToken);
        clearOutputClaims(null, active, tokens, held);
        return targetCleared && unrelatedPreserved && active.size() == 1
                && tokens.size() == 1 && held.size() == 1;
    }

    private static void cleanupOperation(UUID taskId) {
        OPERATIONS.remove(taskId);
        ACTIVE_OPERATIONS.remove(taskId);
        MachineExecutionTask task = TASKS.get(taskId);
        if (task != null) releaseMachineLease(MACHINE_LEASES, machineKey(task), taskId);
    }

    private static boolean acquireMachineLease(MachineExecutionTask task) {
        return task != null && acquireMachineLease(MACHINE_LEASES, machineKey(task), task.id());
    }

    private static boolean acquireMachineLease(Map<String, UUID> leases, String key, UUID taskId) {
        if (leases == null || key == null || key.isBlank() || taskId == null) return false;
        UUID existing = leases.putIfAbsent(key, taskId);
        return existing == null || existing.equals(taskId);
    }

    private static boolean releaseMachineLease(Map<String, UUID> leases, String key, UUID taskId) {
        return leases != null && key != null && taskId != null && leases.remove(key, taskId);
    }

    /** Verify exclusive acquisition, idempotence and owner-only release semantics. */
    public static boolean machineLeaseSelfTest() {
        Map<String, UUID> leases = new HashMap<>();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        boolean firstAcquires = acquireMachineLease(leases, "overworld@1", first);
        boolean sameOwnerIsIdempotent = acquireMachineLease(leases, "overworld@1", first);
        boolean competingOwnerRejected = !acquireMachineLease(leases, "overworld@1", second);
        boolean wrongOwnerCannotRelease = !releaseMachineLease(leases, "overworld@1", second)
                && first.equals(leases.get("overworld@1"));
        boolean ownerReleases = releaseMachineLease(leases, "overworld@1", first)
                && !leases.containsKey("overworld@1");
        boolean secondCanAcquireAfterRelease = acquireMachineLease(leases, "overworld@1", second);
        boolean dimensionIsolation = acquireMachineLease(leases, "the_nether@1", first)
                && first.equals(leases.get("the_nether@1"))
                && second.equals(leases.get("overworld@1"));
        boolean wrongKeyCannotRelease = !releaseMachineLease(leases, "the_nether@2", first)
                && first.equals(leases.get("the_nether@1"));
        boolean releaseIsIdempotent = releaseMachineLease(leases, "the_nether@1", first)
                && !releaseMachineLease(leases, "the_nether@1", first);
        return firstAcquires && sameOwnerIsIdempotent && competingOwnerRejected
                && wrongOwnerCannotRelease && ownerReleases && secondCanAcquireAfterRelease
                && dimensionIsolation && wrongKeyCannotRelease && releaseIsIdempotent;
    }

    /**
     * Compare actual adapter outputs with the planned output multiset. Stack splitting
     * and merging are allowed, but item identity, components and total counts must match.
     */
    private static boolean matchesExpectedOutputs(List<ItemStack> expected, List<ItemStack> actual) {
        List<ItemStack> remaining = new ArrayList<>(copyStacks(actual));
        for (ItemStack wanted : copyStacks(expected)) {
            int needed = wanted.getCount();
            for (ItemStack candidate : remaining) {
                if (candidate.isEmpty()
                        || !ItemStack.isSameItemSameComponents(wanted, candidate)) continue;
                int taken = Math.min(needed, candidate.getCount());
                candidate.shrink(taken);
                needed -= taken;
                if (needed == 0) break;
            }
            if (needed != 0) return false;
        }
        return remaining.stream().allMatch(ItemStack::isEmpty);
    }

    /** 无头 CI：验证机器回报产物必须与计划的物品、组件和总数量完全一致。 */
    public static boolean outputMatchingSelfTest() {
        ItemStack expected = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 5);
        boolean splitAndMerged = matchesExpectedOutputs(
                List.of(expected),
                List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 2),
                        new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 3)));
        boolean rejectsShort = !matchesExpectedOutputs(List.of(expected),
                List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 4)));
        boolean rejectsExcess = !matchesExpectedOutputs(List.of(expected),
                List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 6)));
        boolean rejectsWrongItem = !matchesExpectedOutputs(List.of(expected),
                List.of(new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 5)));
        boolean rejectsMissing = !matchesExpectedOutputs(List.of(expected), List.of());
        boolean rejectsUnexpected = !matchesExpectedOutputs(List.of(expected),
                List.of(expected.copy(), new ItemStack(net.minecraft.world.item.Items.STICK)));

        // Same item and count are insufficient: data components are part of the
        // machine output contract (custom names, enchantments, damage, etc.).
        ItemStack namedExpected = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 2);
        namedExpected.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("Verified ingot"));
        ItemStack sameName = namedExpected.copy();
        ItemStack differentName = namedExpected.copy();
        differentName.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("Unexpected ingot"));
        boolean acceptsMatchingComponents = matchesExpectedOutputs(
                List.of(namedExpected), List.of(sameName));
        boolean rejectsDifferentComponents = !matchesExpectedOutputs(
                List.of(namedExpected), List.of(differentName));
        boolean rejectsMissingComponents = !matchesExpectedOutputs(
                List.of(namedExpected),
                List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 2)));
        return splitAndMerged && rejectsShort && rejectsExcess && rejectsWrongItem
                && rejectsMissing && rejectsUnexpected && acceptsMatchingComponents
                && rejectsDifferentComponents && rejectsMissingComponents;
    }

    /** Verify completed-output snapshots cannot be changed through caller-owned stacks. */
    public static boolean outputCopyIsolationSelfTest() {
        ItemStack source = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 3);
        List<ItemStack> stored = copyStacks(List.of(source));
        source.setCount(1);
        boolean sourceIsolated = stored.size() == 1 && stored.get(0).getCount() == 3;

        List<ItemStack> exposed = copyStacks(stored);
        exposed.get(0).shrink(2);
        boolean returnedIsolated = stored.get(0).getCount() == 3;

        List<ItemStack> emptyFiltered = copyStacks(List.of(ItemStack.EMPTY));
        boolean oversizedRejected = false;
        List<ItemStack> oversized = new ArrayList<>();
        for (int i = 0; i < 65; i++) oversized.add(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT));
        try {
            copyStacks(oversized);
        } catch (IllegalArgumentException expected) {
            oversizedRejected = true;
        }
        boolean nullRejected = false;
        try {
            copyStacks(java.util.Arrays.asList(source, null));
        } catch (IllegalArgumentException expected) {
            nullRejected = true;
        }
        return sourceIsolated && returnedIsolated && emptyFiltered.isEmpty()
                && oversizedRejected && nullRejected;
    }

    /** Verify reservation, rollback, commit, owner checks and single active claim semantics. */
    public static boolean outputClaimSelfTest() {
        UUID owner = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        UUID completedId = UUID.randomUUID();
        UUID runningId = UUID.randomUUID();
        var completed = new MachineExecutionTask(completedId, owner,
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                net.minecraft.core.BlockPos.ZERO,
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:iron_ingot"),
                1, 1, MachineExecutionTask.State.COMPLETED, 0, 1, "test");
        var running = new MachineExecutionTask(runningId, owner,
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                net.minecraft.core.BlockPos.ZERO,
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:iron_ingot"),
                1, 0, MachineExecutionTask.State.RUNNING, 0, 1, "test");
        Map<UUID, List<ItemStack>> outputs = new HashMap<>();
        outputs.put(completedId, List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 3)));
        outputs.put(runningId, List.of(new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 2)));
        Map<UUID, UUID> active = new HashMap<>();
        Map<UUID, OutputClaim> claims = new HashMap<>();

        boolean wrongOwnerRejected = reserveOutputClaim(stranger, completed, outputs, active, claims).isEmpty()
                && outputs.containsKey(completedId);
        boolean unfinishedRejected = reserveOutputClaim(owner, running, outputs, active, claims).isEmpty()
                && outputs.containsKey(runningId);
        Optional<OutputClaim> first = reserveOutputClaim(owner, completed, outputs, active, claims);
        boolean reservedWithoutConsumption = first.isPresent() && outputs.containsKey(completedId);
        boolean duplicateRejected = reserveOutputClaim(owner, completed, outputs, active, claims).isEmpty();
        boolean wrongOwnerCommitRejected = first.isPresent()
                && !commitOutputClaim(stranger, first.get().token(), completed, outputs, active, claims)
                && outputs.containsKey(completedId);
        var otherCompleted = new MachineExecutionTask(UUID.randomUUID(), owner,
                net.minecraft.resources.ResourceLocation.parse("minecraft:overworld"),
                net.minecraft.core.BlockPos.ZERO,
                net.minecraft.resources.ResourceLocation.parse("minecraft:furnace"),
                net.minecraft.resources.ResourceLocation.parse("minecraft:gold_ingot"),
                1, 1, MachineExecutionTask.State.COMPLETED, 0, 1, "other output");
        outputs.put(otherCompleted.id(), List.of(new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 1)));
        boolean claimCannotBeRebound = first.isPresent()
                && !commitOutputClaim(owner, first.get().token(), otherCompleted, outputs, active, claims)
                && outputs.containsKey(completedId) && outputs.containsKey(otherCompleted.id());
        boolean oversizedRemainderRejected = first.isPresent()
                && !commitOutputClaim(owner, first.get().token(), completed, outputs, active, claims,
                        List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 4)))
                && outputs.containsKey(completedId) && claims.containsKey(first.get().token());
        boolean rollbackOk = first.isPresent()
                && rollbackOutputClaim(owner, first.get().token(), active, claims)
                && outputs.containsKey(completedId);
        Optional<OutputClaim> second = reserveOutputClaim(owner, completed, outputs, active, claims);
        boolean partialCommitOk = second.isPresent()
                && commitOutputClaim(owner, second.get().token(), completed, outputs, active, claims,
                        List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 2)))
                && outputs.get(completedId).get(0).getCount() == 2;
        Optional<OutputClaim> third = reserveOutputClaim(owner, completed, outputs, active, claims);
        boolean commitOk = third.isPresent()
                && commitOutputClaim(owner, third.get().token(), completed, outputs, active, claims, List.of())
                && !outputs.containsKey(completedId);
        boolean repeatedCommitRejected = third.isPresent()
                && !commitOutputClaim(owner, third.get().token(), completed, outputs, active, claims, List.of());
        return wrongOwnerRejected && unfinishedRejected && reservedWithoutConsumption
                && duplicateRejected && wrongOwnerCommitRejected && claimCannotBeRebound
                && oversizedRemainderRejected && rollbackOk && partialCommitOk
                && commitOk && repeatedCommitRejected;
    }

    private static boolean isValidOutputRemainder(List<ItemStack> reserved, List<ItemStack> remaining) {
        List<ItemStack> available = new ArrayList<>(copyStacks(reserved));
        for (ItemStack wanted : copyStacks(remaining)) {
            int needed = wanted.getCount();
            for (ItemStack candidate : available) {
                if (candidate.isEmpty()
                        || !ItemStack.isSameItemSameComponents(candidate, wanted)) continue;
                int moved = Math.min(needed, candidate.getCount());
                candidate.shrink(moved);
                needed -= moved;
                if (needed == 0) break;
            }
            if (needed != 0) return false;
        }
        return true;
    }

    private static Optional<OutputClaim> reserveOutputClaim(UUID requester, MachineExecutionTask task,
            Map<UUID, List<ItemStack>> outputs, Map<UUID, UUID> active, Map<UUID, OutputClaim> claims) {
        if (requester == null || task == null || outputs == null || active == null || claims == null
                || !task.owner().equals(requester) || task.state() != MachineExecutionTask.State.COMPLETED
                || active.containsKey(task.id())) return Optional.empty();
        List<ItemStack> stored = outputs.get(task.id());
        if (stored == null || stored.isEmpty()) return Optional.empty();
        OutputClaim claim = new OutputClaim(UUID.randomUUID(), task.id(), 0L, stored);
        active.put(task.id(), claim.token());
        claims.put(claim.token(), claim);
        return Optional.of(claim);
    }

    private static boolean commitOutputClaim(UUID requester, UUID token, MachineExecutionTask task,
            Map<UUID, List<ItemStack>> outputs, Map<UUID, UUID> active, Map<UUID, OutputClaim> claims) {
        return commitOutputClaim(requester, token, task, outputs, active, claims, List.of());
    }

    private static boolean commitOutputClaim(UUID requester, UUID token, MachineExecutionTask task,
            Map<UUID, List<ItemStack>> outputs, Map<UUID, UUID> active, Map<UUID, OutputClaim> claims,
            List<ItemStack> remainingOutputs) {
        OutputClaim claim = claims.get(token);
        if (requester == null || claim == null || task == null || remainingOutputs == null
                || !task.owner().equals(requester) || task.state() != MachineExecutionTask.State.COMPLETED
                || !token.equals(active.get(task.id())) || !task.id().equals(claim.taskId())) return false;
        List<ItemStack> leftovers = copyStacks(remainingOutputs);
        if (!isValidOutputRemainder(claim.outputs(), leftovers)) return false;
        claims.remove(token);
        active.remove(task.id());
        if (leftovers.isEmpty()) outputs.remove(task.id());
        else outputs.put(task.id(), leftovers);
        return true;
    }

    private static boolean rollbackOutputClaim(UUID requester, UUID token,
            Map<UUID, UUID> active, Map<UUID, OutputClaim> claims) {
        OutputClaim claim = claims.get(token);
        if (requester == null || claim == null || !token.equals(active.get(claim.taskId()))) return false;
        claims.remove(token);
        active.remove(claim.taskId());
        return true;
    }

    /** Server shutdown hook; active tasks are discarded rather than falsely resumed. */
    public static void clear() {
        TASKS.clear();
        OPERATIONS.clear();
        ACTIVE_OPERATIONS.clear();
        MACHINE_LEASES.clear();
        COMPLETED_OUTPUTS.clear();
        MATERIAL_RECOVERY.clear();
        OUTPUT_CLAIMS.clear();
        CLAIM_TOKENS.clear();
        RECOVERY_HELD_CLAIMS.clear();
        DEPENDENCIES = MachineExecutionDependencyGraph.empty();
    }
}
