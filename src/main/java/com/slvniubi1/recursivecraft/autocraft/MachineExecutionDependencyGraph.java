package com.slvniubi1.recursivecraft.autocraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import java.util.Optional;

/**
 * Immutable, bounded dependency graph for machine tasks.
 *
 * <p>Edges point from a downstream task to the upstream task IDs it requires.
 * This class contains no world or inventory operations; callers must separately
 * verify ownership and reserve/commit the upstream task's real outputs.</p>
 */
public final class MachineExecutionDependencyGraph {
    public static final int MAX_TASKS = 128;
    public static final int MAX_DEPENDENCIES_PER_TASK = 32;

    public record Edge(UUID upstream, UUID downstream) {
        public Edge {
            if (upstream == null || downstream == null || upstream.equals(downstream)) {
                throw new IllegalArgumentException("invalid dependency edge");
            }
        }
    }

    private final Map<UUID, Set<UUID>> prerequisites;

    private MachineExecutionDependencyGraph(Map<UUID, Set<UUID>> source) {
        Map<UUID, Set<UUID>> copy = new LinkedHashMap<>();
        source.keySet().stream().sorted(Comparator.comparing(UUID::toString)).forEach(task -> {
            Set<UUID> orderedDependencies = new LinkedHashSet<>();
            source.getOrDefault(task, Set.of()).stream()
                    .sorted(Comparator.comparing(UUID::toString))
                    .forEach(orderedDependencies::add);
            copy.put(task, Collections.unmodifiableSet(orderedDependencies));
        });
        this.prerequisites = Collections.unmodifiableMap(copy);
    }

    public static MachineExecutionDependencyGraph empty() {
        return new MachineExecutionDependencyGraph(Map.of());
    }

    /** Serialize the bounded graph independently from live machine sessions. */
    public CompoundTag saveSnapshot() {
        CompoundTag root = new CompoundTag();
        root.putInt("schema", 1);
        ListTag tasks = new ListTag();
        for (UUID taskId : taskIds()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("id", taskId.toString());
            ListTag dependencies = new ListTag();
            for (UUID prerequisite : prerequisitesOf(taskId)) {
                dependencies.add(StringTag.valueOf(prerequisite.toString()));
            }
            entry.put("requires", dependencies);
            tasks.add(entry);
        }
        root.put("tasks", tasks);
        return root;
    }

    /** Decode only a complete, bounded, acyclic graph; reject partial recovery. */
    public static Optional<MachineExecutionDependencyGraph> loadSnapshot(CompoundTag root) {
        if (root == null || !root.contains("schema", Tag.TAG_INT) || root.getInt("schema") != 1
                || !root.contains("tasks", Tag.TAG_LIST)) return Optional.empty();
        Tag rawTasks = root.get("tasks");
        if (!(rawTasks instanceof ListTag tasks)
                || (tasks.size() > 0 && tasks.getElementType() != Tag.TAG_COMPOUND)
                || tasks.size() > MAX_TASKS) return Optional.empty();
        MachineExecutionDependencyGraph graph = empty();
        try {
            for (int i = 0; i < tasks.size(); i++) {
                CompoundTag entry = tasks.getCompound(i);
                if (!entry.contains("id", Tag.TAG_STRING)
                        || !entry.contains("requires", Tag.TAG_LIST)) return Optional.empty();
                UUID id = UUID.fromString(entry.getString("id"));
                if (graph.taskIds().contains(id)) return Optional.empty();
                graph = graph.withTask(id);
            }
            for (int i = 0; i < tasks.size(); i++) {
                CompoundTag entry = tasks.getCompound(i);
                Tag rawDependencies = entry.get("requires");
                if (!(rawDependencies instanceof ListTag dependencies)
                        || (dependencies.size() > 0 && dependencies.getElementType() != Tag.TAG_STRING)
                        || dependencies.size() > MAX_DEPENDENCIES_PER_TASK) return Optional.empty();
                UUID downstream = UUID.fromString(entry.getString("id"));
                java.util.Set<UUID> seen = new java.util.HashSet<>();
                for (int j = 0; j < dependencies.size(); j++) {
                    UUID upstream = UUID.fromString(dependencies.getString(j));
                    if (!seen.add(upstream)) return Optional.empty();
                    graph = graph.withDependency(upstream, downstream);
                }
            }
            return Optional.of(graph);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Set<UUID> prerequisitesOf(UUID taskId) {
        return taskId == null ? Set.of() : prerequisites.getOrDefault(taskId, Set.of());
    }

    public Set<UUID> taskIds() {
        return prerequisites.keySet();
    }

    /** Return a new graph, rejecting duplicates, cycles and configured bounds. */
    public MachineExecutionDependencyGraph withDependency(UUID upstream, UUID downstream) {
        Edge edge = new Edge(upstream, downstream);
        if (!prerequisites.containsKey(upstream) || !prerequisites.containsKey(downstream)) {
            throw new IllegalArgumentException("unknown task");
        }
        Set<UUID> existing = prerequisites.get(downstream);
        if (existing.contains(upstream)) throw new IllegalArgumentException("duplicate dependency");
        if (existing.size() >= MAX_DEPENDENCIES_PER_TASK) {
            throw new IllegalArgumentException("too many dependencies");
        }
        Map<UUID, Set<UUID>> next = mutableCopy();
        next.get(downstream).add(upstream);
        MachineExecutionDependencyGraph candidate = new MachineExecutionDependencyGraph(next);
        if (candidate.hasCycle()) throw new IllegalArgumentException("dependency cycle");
        return candidate;
    }

    /** Return every transitive prerequisite in breadth-first order, excluding the task itself. */
    public Set<UUID> prerequisiteClosureOf(UUID taskId) {
        if (taskId == null || !prerequisites.containsKey(taskId)) return Set.of();
        Set<UUID> visited = new LinkedHashSet<>();
        ArrayDeque<UUID> pending = new ArrayDeque<>(prerequisitesOf(taskId));
        while (!pending.isEmpty() && visited.size() < MAX_TASKS) {
            UUID current = pending.removeFirst();
            if (!visited.add(current)) continue;
            pending.addAll(prerequisitesOf(current));
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(visited));
    }

    /** Return every direct downstream task in stable insertion-independent order. */
    public Set<UUID> dependantsOf(UUID taskId) {
        if (taskId == null) return Set.of();
        Set<UUID> result = new LinkedHashSet<>();
        prerequisites.forEach((downstream, upstreams) -> {
            if (upstreams.contains(taskId)) result.add(downstream);
        });
        List<UUID> ordered = new ArrayList<>(result);
        ordered.sort(Comparator.comparing(UUID::toString));
        result.clear();
        result.addAll(ordered);
        return Collections.unmodifiableSet(new LinkedHashSet<>(result));
    }

    /** Return all descendants breadth-first; bounded by MAX_TASKS. */
    public Set<UUID> descendantsOf(UUID taskId) {
        if (taskId == null || !prerequisites.containsKey(taskId)) return Set.of();
        Set<UUID> visited = new LinkedHashSet<>();
        ArrayDeque<UUID> pending = new ArrayDeque<>(dependantsOf(taskId));
        while (!pending.isEmpty() && visited.size() < MAX_TASKS) {
            UUID current = pending.removeFirst();
            if (!visited.add(current)) continue;
            pending.addAll(dependantsOf(current));
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(visited));
    }

    /** Remove a terminal task only after callers have handled its descendants. */
    public MachineExecutionDependencyGraph withoutTask(UUID taskId) {
        if (taskId == null || !prerequisites.containsKey(taskId)) return this;
        Map<UUID, Set<UUID>> next = mutableCopy();
        next.remove(taskId);
        next.values().forEach(deps -> deps.remove(taskId));
        return new MachineExecutionDependencyGraph(next);
    }

    /** Add task vertices explicitly; task IDs are never inferred from edges. */
    public MachineExecutionDependencyGraph withTask(UUID taskId) {
        if (taskId == null) throw new IllegalArgumentException("taskId");
        if (prerequisites.containsKey(taskId)) return this;
        if (prerequisites.size() >= MAX_TASKS) throw new IllegalArgumentException("too many tasks");
        Map<UUID, Set<UUID>> next = mutableCopy();
        next.put(taskId, new LinkedHashSet<>());
        return new MachineExecutionDependencyGraph(next);
    }

    /**
     * A task is runnable only when every prerequisite is completed and its
     * verified output snapshot is still available for a transactional hand-off.
     */
    public boolean isReady(UUID taskId,
            Map<UUID, MachineExecutionTask.State> states,
            Set<UUID> verifiedOutputTaskIds) {
        if (taskId == null || states == null || verifiedOutputTaskIds == null
                || !prerequisites.containsKey(taskId)) return false;
        for (UUID upstream : prerequisites.get(taskId)) {
            if (states.get(upstream) != MachineExecutionTask.State.COMPLETED
                    || !verifiedOutputTaskIds.contains(upstream)) return false;
        }
        return true;
    }

    public boolean hasCycle() {
        Set<UUID> visited = new HashSet<>();
        Set<UUID> active = new HashSet<>();
        for (UUID task : prerequisites.keySet()) {
            if (hasCycle(task, visited, active)) return true;
        }
        return false;
    }

    private boolean hasCycle(UUID task, Set<UUID> visited, Set<UUID> active) {
        if (active.contains(task)) return true;
        if (!visited.add(task)) return false;
        active.add(task);
        for (UUID upstream : prerequisites.getOrDefault(task, Set.of())) {
            if (hasCycle(upstream, visited, active)) return true;
        }
        active.remove(task);
        return false;
    }

    /** Stable topological order: prerequisites always appear before dependants. */
    public List<UUID> topologicalOrder() {
        Map<UUID, Integer> remaining = new HashMap<>();
        Map<UUID, List<UUID>> dependants = new HashMap<>();
        prerequisites.forEach((task, deps) -> {
            remaining.put(task, deps.size());
            deps.forEach(dep -> dependants.computeIfAbsent(dep, ignored -> new ArrayList<>()).add(task));
        });
        ArrayDeque<UUID> ready = new ArrayDeque<>();
        prerequisites.keySet().stream().filter(id -> remaining.get(id) == 0)
                .sorted((a, b) -> a.toString().compareTo(b.toString())).forEach(ready::add);
        List<UUID> order = new ArrayList<>(prerequisites.size());
        while (!ready.isEmpty()) {
            UUID current = ready.removeFirst();
            order.add(current);
            for (UUID dependant : dependants.getOrDefault(current, List.of())) {
                int count = remaining.computeIfPresent(dependant, (ignored, value) -> value - 1);
                if (count == 0) ready.addLast(dependant);
            }
        }
        if (order.size() != prerequisites.size()) throw new IllegalStateException("dependency cycle");
        return List.copyOf(order);
    }

    private Map<UUID, Set<UUID>> mutableCopy() {
        Map<UUID, Set<UUID>> copy = new LinkedHashMap<>();
        prerequisites.forEach((task, deps) -> copy.put(task, new LinkedHashSet<>(deps)));
        return copy;
    }

    /** Pure logic self-test; no world, player or inventory state is touched. */
    public static boolean selfTest() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        MachineExecutionDependencyGraph graph = empty().withTask(a).withTask(b).withTask(c)
                .withDependency(a, b).withDependency(b, c);
        Map<UUID, MachineExecutionTask.State> states = Map.of(
                a, MachineExecutionTask.State.COMPLETED,
                b, MachineExecutionTask.State.QUEUED,
                c, MachineExecutionTask.State.QUEUED);
        boolean gated = !graph.isReady(b, states, Set.of())
                && graph.isReady(b, states, Set.of(a))
                && !graph.isReady(c, states, Set.of(a))
                && graph.isReady(c, Map.of(a, MachineExecutionTask.State.COMPLETED,
                        b, MachineExecutionTask.State.COMPLETED,
                        c, MachineExecutionTask.State.QUEUED), Set.of(a, b));
        boolean ordered = graph.topologicalOrder().indexOf(a) < graph.topologicalOrder().indexOf(b)
                && graph.topologicalOrder().indexOf(b) < graph.topologicalOrder().indexOf(c);
        boolean duplicateRejected = false, unknownRejected = false, cycleRejected = false;
        boolean nullEdgeRejected = false, selfEdgeRejected = false;
        try { graph.withDependency(a, b); } catch (IllegalArgumentException expected) { duplicateRejected = true; }
        try { graph.withDependency(UUID.randomUUID(), c); } catch (IllegalArgumentException expected) { unknownRejected = true; }
        try { graph.withDependency(c, a); } catch (IllegalArgumentException expected) { cycleRejected = true; }
        try { graph.withDependency(null, c); } catch (IllegalArgumentException expected) { nullEdgeRejected = true; }
        try { graph.withDependency(a, a); } catch (IllegalArgumentException expected) { selfEdgeRejected = true; }
        UUID left = UUID.randomUUID(), right = UUID.randomUUID(), join = UUID.randomUUID();
        MachineExecutionDependencyGraph multi = empty().withTask(left).withTask(right).withTask(join)
                .withDependency(left, join).withDependency(right, join);
        Map<UUID, MachineExecutionTask.State> multiStates = Map.of(
                left, MachineExecutionTask.State.COMPLETED,
                right, MachineExecutionTask.State.COMPLETED,
                join, MachineExecutionTask.State.QUEUED);
        boolean allPrerequisitesRequired = multi.prerequisitesOf(join).size() == 2
                && !multi.isReady(join, multiStates, Set.of(left))
                && multi.isReady(join, multiStates, Set.of(left, right));
        Map<UUID, MachineExecutionTask.State> failedBranch = Map.of(
                left, MachineExecutionTask.State.FAILED,
                right, MachineExecutionTask.State.COMPLETED,
                join, MachineExecutionTask.State.QUEUED);
        Map<UUID, MachineExecutionTask.State> cancelledBranch = Map.of(
                left, MachineExecutionTask.State.CANCELLED,
                right, MachineExecutionTask.State.COMPLETED,
                join, MachineExecutionTask.State.QUEUED);
        boolean failedPrerequisiteBlocks = !multi.isReady(join, failedBranch, Set.of(left, right))
                && !multi.isReady(join, cancelledBranch, Set.of(left, right));
        boolean descendantsComplete = graph.descendantsOf(a).equals(Set.of(b, c))
                && graph.descendantsOf(c).isEmpty()
                && graph.withoutTask(b).prerequisitesOf(c).isEmpty();
        boolean transitivePrerequisites = graph.prerequisiteClosureOf(c).equals(Set.of(a, b))
                && graph.prerequisiteClosureOf(a).isEmpty()
                && multi.prerequisiteClosureOf(join).equals(Set.of(left, right));
        UUID stableA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID stableB = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID stableC = UUID.fromString("00000000-0000-0000-0000-000000000003");
        MachineExecutionDependencyGraph stableGraph = empty().withTask(stableC)
                .withTask(stableA).withTask(stableB);
        boolean stableIteration = new ArrayList<>(stableGraph.taskIds())
                .equals(List.of(stableA, stableB, stableC))
                && stableGraph.topologicalOrder().equals(List.of(stableA, stableB, stableC))
                && stableGraph.prerequisiteClosureOf(stableC).isEmpty();
        MachineExecutionDependencyGraph stableDiamond = empty().withTask(stableC)
                .withTask(stableA).withTask(stableB)
                .withDependency(stableA, stableC).withDependency(stableB, stableC);
        boolean stableFanIn = new ArrayList<>(stableDiamond.prerequisitesOf(stableC))
                .equals(List.of(stableA, stableB))
                && new ArrayList<>(stableDiamond.prerequisiteClosureOf(stableC))
                        .equals(List.of(stableA, stableB))
                && new ArrayList<>(stableDiamond.dependantsOf(stableA)).equals(List.of(stableC));
        MachineExecutionDependencyGraph stableFanOut = empty().withTask(stableC)
                .withTask(stableB).withTask(stableA)
                .withDependency(stableA, stableC).withDependency(stableA, stableB);
        boolean stableDescendants = new ArrayList<>(stableFanOut.dependantsOf(stableA))
                .equals(List.of(stableB, stableC))
                && new ArrayList<>(stableFanOut.descendantsOf(stableA))
                        .equals(List.of(stableB, stableC));
        boolean isolatedRemoval = graph.withoutTask(b).taskIds().equals(Set.of(a, c))
                && graph.taskIds().size() == 3;
        MachineExecutionDependencyGraph bounded = empty();
        boolean taskLimitAccepted = true;
        for (int i = 0; i < MAX_TASKS; i++) {
            bounded = bounded.withTask(UUID.fromString(String.format(
                    "00000000-0000-0000-0000-%012d", i + 1)));
        }
        try {
            bounded.withTask(UUID.randomUUID());
            taskLimitAccepted = false;
        } catch (IllegalArgumentException expected) { }
        boolean dependencyLimitAccepted = true;
        UUID boundedDownstream = UUID.randomUUID();
        MachineExecutionDependencyGraph dependencyBound = empty().withTask(boundedDownstream);
        for (int i = 0; i < MAX_DEPENDENCIES_PER_TASK; i++) {
            UUID upstream = UUID.randomUUID();
            dependencyBound = dependencyBound.withTask(upstream)
                    .withDependency(upstream, boundedDownstream);
        }
        UUID extraUpstream = UUID.randomUUID();
        dependencyBound = dependencyBound.withTask(extraUpstream);
        try {
            dependencyBound.withDependency(extraUpstream, boundedDownstream);
            dependencyLimitAccepted = false;
        } catch (IllegalArgumentException expected) { }
        CompoundTag savedGraph = graph.saveSnapshot();
        boolean graphRoundTrip = loadSnapshot(savedGraph).map(restored ->
                restored.taskIds().equals(graph.taskIds())
                        && restored.prerequisitesOf(b).equals(graph.prerequisitesOf(b))
                        && restored.prerequisitesOf(c).equals(graph.prerequisitesOf(c))).orElse(false);
        CompoundTag malformedGraph = graph.saveSnapshot();
        malformedGraph.putInt("schema", 2);
        boolean malformedGraphRejected = loadSnapshot(malformedGraph).isEmpty();
        CompoundTag duplicateGraph = graph.saveSnapshot();
        ListTag duplicateTasks = duplicateGraph.getList("tasks", Tag.TAG_COMPOUND);
        duplicateTasks.add(duplicateTasks.getCompound(0).copy());
        boolean duplicateTaskRejected = loadSnapshot(duplicateGraph).isEmpty();
        CompoundTag wrongTaskListType = graph.saveSnapshot();
        ListTag invalidTasks = new ListTag();
        invalidTasks.add(StringTag.valueOf("not-a-task-compound"));
        wrongTaskListType.put("tasks", invalidTasks);
        boolean wrongTaskListTypeRejected = loadSnapshot(wrongTaskListType).isEmpty();
        CompoundTag wrongDependencyType = graph.saveSnapshot();
        ListTag wrongDependencyTasks = wrongDependencyType.getList("tasks", Tag.TAG_COMPOUND);
        for (int i = 0; i < wrongDependencyTasks.size(); i++) {
            CompoundTag entry = wrongDependencyTasks.getCompound(i);
            if (entry.getString("id").equals(c.toString())) {
                CompoundTag malformed = entry.copy();
                malformed.putString("requires", "not-a-list");
                wrongDependencyTasks.set(i, malformed);
                break;
            }
        }
        boolean wrongDependencyTypeRejected = loadSnapshot(wrongDependencyType).isEmpty();
        CompoundTag orphanDependency = graph.saveSnapshot();
        ListTag orphanTasks = orphanDependency.getList("tasks", Tag.TAG_COMPOUND);
        for (int i = 0; i < orphanTasks.size(); i++) {
            CompoundTag entry = orphanTasks.getCompound(i);
            if (entry.getString("id").equals(c.toString())) {
                CompoundTag malformed = entry.copy();
                ListTag requires = new ListTag();
                requires.add(StringTag.valueOf(UUID.randomUUID().toString()));
                malformed.put("requires", requires);
                orphanTasks.set(i, malformed);
                break;
            }
        }
        boolean orphanDependencyRejected = loadSnapshot(orphanDependency).isEmpty();
        CompoundTag duplicateDependency = graph.saveSnapshot();
        ListTag duplicateDependencyTasks = duplicateDependency.getList("tasks", Tag.TAG_COMPOUND);
        for (int i = 0; i < duplicateDependencyTasks.size(); i++) {
            CompoundTag entry = duplicateDependencyTasks.getCompound(i);
            if (entry.getString("id").equals(c.toString())) {
                CompoundTag malformed = entry.copy();
                ListTag requires = malformed.getList("requires", Tag.TAG_STRING);
                requires.add(StringTag.valueOf(requires.getString(0)));
                malformed.put("requires", requires);
                duplicateDependencyTasks.set(i, malformed);
                break;
            }
        }
        boolean duplicateDependencyRejected = loadSnapshot(duplicateDependency).isEmpty();
        return gated && ordered && duplicateRejected && unknownRejected && cycleRejected
                && nullEdgeRejected && selfEdgeRejected && graphRoundTrip
                && malformedGraphRejected && duplicateTaskRejected && wrongTaskListTypeRejected
                && wrongDependencyTypeRejected && orphanDependencyRejected && duplicateDependencyRejected
                && graph.prerequisitesOf(c).equals(Set.of(b)) && allPrerequisitesRequired
                && failedPrerequisiteBlocks && descendantsComplete && isolatedRemoval
                && transitivePrerequisites && stableIteration && stableFanIn && stableDescendants
                && taskLimitAccepted && dependencyLimitAccepted;
    }
}
