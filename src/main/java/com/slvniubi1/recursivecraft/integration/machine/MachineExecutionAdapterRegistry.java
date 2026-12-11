package com.slvniubi1.recursivecraft.integration.machine;

import com.slvniubi1.recursivecraft.plan.RecipeStep;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Optional, server-side execution bridge for machine recipe steps.
 *
 * <p>Recipe inspection and execution are deliberately separate APIs. Registering a
 * read-only recipe adapter does not grant permission to mutate a machine.</p>
 *
 * <p>An implementation must re-check recipe and inventory conditions immediately
 * before changing anything, perform its changes atomically where possible, and
 * return the actual outputs. It must never trust a client-provided recipe or stacks.
 * Implementations are called on the logical server thread.</p>
 */
public final class MachineExecutionAdapterRegistry {
    public enum Status {
        SUCCESS,
        NOT_A_MACHINE_STEP,
        TARGET_INVALID,
        ADAPTER_UNAVAILABLE,
        RECIPE_UNAVAILABLE,
        INPUTS_UNAVAILABLE,
        OUTPUT_BLOCKED,
        MACHINE_BUSY,
        PREPARATION_FAILED,
        FAILED
    }

    /** Immutable request data; ItemStacks are defensively copied at every boundary. */
    public record Request(ResourceLocation recipeId, List<ItemStack> expectedInputs,
                          List<ItemStack> expectedOutputs) {
        public Request {
            if (recipeId == null) throw new IllegalArgumentException("recipeId");
            expectedInputs = copy(expectedInputs);
            expectedOutputs = copy(expectedOutputs);
        }

        @Override
        public List<ItemStack> expectedInputs() {
            return copy(expectedInputs);
        }

        @Override
        public List<ItemStack> expectedOutputs() {
            return copy(expectedOutputs);
        }
    }

    /** Result returned by a machine-specific implementation. */
    public record ExecutionResult(Status status, List<ItemStack> outputs, String message) {
        public ExecutionResult {
            if (status == null) status = Status.FAILED;
            outputs = copy(outputs);
            message = message == null ? "" : message;
        }

        @Override
        public List<ItemStack> outputs() {
            return copy(outputs);
        }

        public boolean successful() {
            return status == Status.SUCCESS;
        }
    }

    /**
     * Opaque, adapter-owned snapshot produced by the read-only prepare phase.
     * Implementations must keep only immutable identifiers/fingerprints here,
     * never live inventory, BlockEntity, Level or world references. This object
     * is runtime-only: adapters must not assume it survives a server restart.
     */
    public interface PreparedOperation {}

    public record Preparation(Status status, PreparedOperation operation, String message) {
        public Preparation {
            if (status == null) status = Status.PREPARATION_FAILED;
            message = message == null ? "" : message;
        }

        public boolean ready() {
            return status == Status.SUCCESS && operation != null;
        }
    }

    public interface Adapter {
        /**
         * Read-only preflight: verify the recipe, inputs, machine state and output
         * capacity. This method must not mutate inventories, fluids, progress or
         * machine state. Return an adapter-owned immutable operation snapshot.
         */
        Preparation prepare(ServerPlayer player, ServerLevel level, BlockPos pos,
                            BlockEntity blockEntity, Request request);

        /**
         * Commit the prepared operation synchronously on the server thread. Re-check
         * live inputs and output capacity immediately before mutation. If any check
         * fails, leave the machine unchanged. Never schedule delayed work.
         */
        ExecutionResult execute(ServerPlayer player, ServerLevel level, BlockPos pos,
                                BlockEntity blockEntity, Request request,
                                PreparedOperation prepared);
    }

    /**
     * Multi-tick contract for machines whose native processing takes time.
     * Implementations must move real ingredients into the machine in start(),
     * then observe native machine progress in tick(); they must not synthesize
     * outputs or advance progress themselves.
     */
    /**
     * Adapter-owned bridge from a planned input list to real machine input slots
     * and the external storage source. Destinations must be stable for the duration
     * of one synchronous transfer and must address distinct physical slots.
     */
    public record MaterialInputPlan(MachineMaterialTransaction.Source source,
                                    List<MachineMaterialTransaction.Destination> destinations) {
        public MaterialInputPlan {
            if (source == null) {
                throw new IllegalArgumentException("机器输入映射必须提供真实库存来源");
            }
            destinations = destinations == null ? List.of() : List.copyOf(destinations);
            java.util.List<MachineMaterialTransaction.Destination> seen = new java.util.ArrayList<>();
            for (MachineMaterialTransaction.Destination destination : destinations) {
                if (destination == null) {
                    throw new IllegalArgumentException("输入槽目标为空或重复");
                }
                for (MachineMaterialTransaction.Destination previous : seen) {
                    if (destination.sameTarget(previous) || previous.sameTarget(destination)) {
                        throw new IllegalArgumentException("输入槽目标为空或重复");
                    }
                }
                seen.add(destination);
            }
        }

        /** The planned recipe inputs must map one-to-one to physical input destinations. */
        public boolean matchesInputCount(int expectedCount) {
            return expectedCount > 0 && destinations.size() == expectedCount;
        }

        /** Validate that every requested ingredient has exactly one real input slot. */
        public boolean matchesInputs(List<ItemStack> expectedInputs) {
            if (expectedInputs == null || expectedInputs.isEmpty()
                    || expectedInputs.size() > 64
                    || destinations.size() != expectedInputs.size()) return false;
            for (int index = 0; index < expectedInputs.size(); index++) {
                ItemStack stack = expectedInputs.get(index);
                if (stack == null || stack.isEmpty()
                        || stack.getCount() > stack.getMaxStackSize()
                        || destinations.get(index) == null) return false;
            }
            return true;
        }

        /**
         * Build one destination per real Container slot. The slot indices must
         * be distinct; callers must pass the machine's actual ingredient slots,
         * never output, fuel, or result slots.
         */
        public static MaterialInputPlan containerSlots(MachineMaterialTransaction.Source source,
                                                       Container container, int... slots) {
            if (source == null || container == null || slots == null
                    || slots.length == 0 || slots.length > 64) {
                throw new IllegalArgumentException("容器投料映射参数无效");
            }
            java.util.Set<Integer> uniqueSlots = new java.util.HashSet<>();
            java.util.List<MachineMaterialTransaction.Destination> destinations =
                    new java.util.ArrayList<>(slots.length);
            for (int slot : slots) {
                if (slot < 0 || slot >= container.getContainerSize() || !uniqueSlots.add(slot)) {
                    throw new IllegalArgumentException("机器输入槽索引越界或重复");
                }
                destinations.add(new ContainerMachineInputDestination(container, slot));
            }
            return new MaterialInputPlan(source, destinations);
        }
    }

    public interface LifecycleAdapter {
        Preparation prepare(ServerPlayer player, ServerLevel level, BlockPos pos,
                            BlockEntity blockEntity, Request request);

        StartResult start(ServerPlayer player, ServerLevel level, BlockPos pos,
                          BlockEntity blockEntity, Request request,
                          PreparedOperation prepared);

        TickResult tick(ServerPlayer player, ServerLevel level, BlockPos pos,
                        BlockEntity blockEntity, Request request,
                        PreparedOperation prepared);

        /**
         * Resolve the real input slots and source inventory for this prepared run.
         * Returning null is an explicit refusal: the coordinator will not start a
         * machine that has no concrete transactional input mapping.
         */
        default MaterialInputPlan materialInputs(ServerPlayer player, ServerLevel level,
                                                  BlockPos pos, BlockEntity blockEntity,
                                                  Request request, PreparedOperation prepared) {
            return null;
        }

        /**
         * Whether this adapter can safely cancel an operation after start().
         * Adapters must return false unless they can guarantee that cancellation
         * will not duplicate, delete, or silently discard machine contents.
         */
        default boolean canCancel() {
            return false;
        }

        /**
         * Attempt an adapter-owned cancellation. Return true only after the
         * cancellation has been committed and the machine is in a known safe state.
         * The default implementation deliberately refuses cancellation.
         */
        default boolean cancel(ServerPlayer player, ServerLevel level, BlockPos pos,
                               BlockEntity blockEntity, Request request,
                               PreparedOperation prepared) {
            return false;
        }
    }

    public record StartResult(boolean started, String message) {
        public StartResult {
            message = message == null ? "" : message;
        }
    }

    public record TickResult(Phase phase, long completedCrafts,
                             List<ItemStack> outputs, String message) {
        public enum Phase { RUNNING, COMPLETED, FAILED }

        public TickResult {
            if (phase == null) phase = Phase.FAILED;
            if (completedCrafts < 0 || completedCrafts > 99_999) {
                throw new IllegalArgumentException("completedCrafts outside supported bounds");
            }
            outputs = copy(outputs);
            message = message == null ? "" : message;
        }

        @Override
        public List<ItemStack> outputs() {
            return copy(outputs);
        }
    }

    private static final Map<ResourceLocation, Adapter> ADAPTERS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, LifecycleAdapter> LIFECYCLE_ADAPTERS =
            new ConcurrentHashMap<>();

    /** Pure checks for explicit, unique Container input-slot mapping. */
    public static boolean materialInputPlanSelfTest() {
        net.minecraft.world.SimpleContainer container = new net.minecraft.world.SimpleContainer(3);
        MachineMaterialTransaction.Source source = new MachineMaterialTransaction.Source() {
            @Override public ItemStack simulateExtract(ItemStack requested) { return requested.copy(); }
            @Override public ItemStack extract(ItemStack requested) { return requested.copy(); }
            @Override public ItemStack restore(ItemStack stack) { return ItemStack.EMPTY; }
        };
        MaterialInputPlan plan = MaterialInputPlan.containerSlots(source, container, 0);
        boolean mapped = plan.source() == source && plan.destinations().size() == 1
                && plan.destinations().get(0) instanceof ContainerMachineInputDestination;
        boolean inputCountValidation = plan.matchesInputCount(1)
                && !plan.matchesInputCount(0) && !plan.matchesInputCount(2)
                && !MaterialInputPlan.containerSlots(source, container, 0, 1).matchesInputCount(1);
        ItemStack oversized = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT);
        oversized.setCount(oversized.getMaxStackSize() + 1);
        boolean exactInputValidation = plan.matchesInputs(List.of(new ItemStack(
                        net.minecraft.world.item.Items.IRON_INGOT)))
                && !plan.matchesInputs(List.of())
                && !plan.matchesInputs(List.of(ItemStack.EMPTY))
                && !plan.matchesInputs(List.of(oversized))
                && !MaterialInputPlan.containerSlots(source, container, 0, 1)
                        .matchesInputs(List.of(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT)));
        boolean duplicateRejected = false;
        boolean physicalAliasRejected = false;
        boolean distinctSlotsAccepted = false;
        boolean outOfRangeRejected = false;
        boolean nullSourceRejected = false;
        boolean nullDestinationSourceRejected = false;
        try { new MaterialInputPlan(null, List.of(new ContainerMachineInputDestination(container, 0))); }
        catch (IllegalArgumentException expected) { nullSourceRejected = true; }
        try { new MaterialInputPlan(null, List.of()); }
        catch (IllegalArgumentException expected) { nullDestinationSourceRejected = true; }
        try { MaterialInputPlan.containerSlots(source, container, 0, 0); }
        catch (IllegalArgumentException expected) { duplicateRejected = true; }
        try {
            new MaterialInputPlan(source, List.of(
                    new ContainerMachineInputDestination(container, 1),
                    new ContainerMachineInputDestination(container, 1)));
        } catch (IllegalArgumentException expected) { physicalAliasRejected = true; }
        try {
            distinctSlotsAccepted = MaterialInputPlan.containerSlots(source, container, 0, 1)
                    .destinations().size() == 2;
        } catch (IllegalArgumentException ignored) { }
        try { MaterialInputPlan.containerSlots(source, container, 3); }
        catch (IllegalArgumentException expected) { outOfRangeRejected = true; }
        boolean nullRegistryLookupsSafe = !supports(null) && !supportsLifecycle(null)
                && lifecycleAdapter(null) == null;
        boolean oversizedSlotMappingRejected = false;
        net.minecraft.world.SimpleContainer oversizedContainer = new net.minecraft.world.SimpleContainer(65);
        int[] allSlots = java.util.stream.IntStream.range(0, 65).toArray();
        try {
            MaterialInputPlan.containerSlots(source, oversizedContainer, allSlots);
        } catch (IllegalArgumentException expected) {
            oversizedSlotMappingRejected = true;
        }
        return mapped && inputCountValidation && exactInputValidation && duplicateRejected && physicalAliasRejected
                && distinctSlotsAccepted && outOfRangeRejected && nullSourceRejected
                && nullDestinationSourceRejected && nullRegistryLookupsSafe && oversizedSlotMappingRejected;
    }

    private MachineExecutionAdapterRegistry() {}

    public static synchronized void register(ResourceLocation blockId, Adapter adapter) {
        if (blockId == null || adapter == null) {
            throw new IllegalArgumentException("adapter arguments");
        }
        ADAPTERS.put(blockId, adapter);
        LIFECYCLE_ADAPTERS.remove(blockId);
    }

    public static synchronized boolean supports(ResourceLocation blockId) {
        return blockId != null && (ADAPTERS.containsKey(blockId)
                || LIFECYCLE_ADAPTERS.containsKey(blockId));
    }

    /** Register a native multi-tick adapter without changing synchronous adapters. */
    public static synchronized void registerLifecycle(ResourceLocation blockId, LifecycleAdapter adapter) {
        if (blockId == null || adapter == null) {
            throw new IllegalArgumentException("lifecycle adapter arguments");
        }
        LIFECYCLE_ADAPTERS.put(blockId, adapter);
        ADAPTERS.remove(blockId);
    }

    public static synchronized boolean supportsLifecycle(ResourceLocation blockId) {
        return blockId != null && LIFECYCLE_ADAPTERS.containsKey(blockId);
    }

    public static synchronized LifecycleAdapter lifecycleAdapter(ResourceLocation blockId) {
        return blockId == null ? null : LIFECYCLE_ADAPTERS.get(blockId);
    }

    /** Convert a machine row from CraftPlanner directly into an execution request. */
    public static Request createRequest(com.slvniubi1.recursivecraft.plan.CraftPlanner.Line line) {
        if (line == null || line.machineTarget() == null || line.recipeId() == null
                || line.recipeId().isBlank() || line.stack() == null || line.stack().isEmpty()
                || line.perCraft() < 1 || line.crafts() < 1) {
            throw new IllegalArgumentException("规划行不是有效的机器工序");
        }
        ItemStack result = line.stack().copy();
        result.setCount(line.perCraft());
        List<net.minecraft.world.item.crafting.Ingredient> ingredients = line.ingredients().stream()
                .filter(stack -> stack != null && !stack.isEmpty())
                .map(stack -> net.minecraft.world.item.crafting.Ingredient.of(stack.copy()))
                .toList();
        RecipeStep step = new RecipeStep(line.recipeId(), result, ingredients,
                line.station(), line.machineTarget());
        return createRequest(step, line.ingredients(), line.crafts());
    }

    /**
     * Build a bounded request for a single selected machine recipe.
     * The caller supplies the concrete alternatives chosen by the planner; this
     * method verifies each stack against its corresponding recipe ingredient.
     * Multiple crafts are split into legal ItemStack-sized batches.
     */
    public static Request createRequest(RecipeStep step, List<ItemStack> selectedInputs, long crafts) {
        if (step == null || !step.isMachineStep()) {
            throw new IllegalArgumentException("必须提供机器工序");
        }
        if (crafts < 1 || crafts > 99_999) {
            throw new IllegalArgumentException("机器工序数量超出安全范围");
        }
        ResourceLocation recipeId = ResourceLocation.tryParse(step.id());
        if (recipeId == null) throw new IllegalArgumentException("机器配方 ID 无效");
        List<ItemStack> chosen = selectedInputs == null ? List.of() : selectedInputs;
        if (chosen.size() != step.inputs().size()) {
            throw new IllegalArgumentException("所选原料槽位数量与配方不一致");
        }

        List<ItemStack> inputs = new java.util.ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) {
            ItemStack stack = chosen.get(i);
            if (stack == null || stack.isEmpty() || !step.inputs().get(i).test(stack)) {
                throw new IllegalArgumentException("第 " + (i + 1) + " 个原料不符合机器配方");
            }
            appendBatches(inputs, stack, crafts);
        }
        List<ItemStack> outputs = new java.util.ArrayList<>();
        appendBatches(outputs, step.result(), crafts);
        if (inputs.size() > 64 || outputs.size() > 64) {
            throw new IllegalArgumentException("机器执行请求拆分后超过 64 个物品堆栈");
        }
        return new Request(recipeId, inputs, outputs);
    }

    private static void appendBatches(List<ItemStack> destination, ItemStack template, long multiplier) {
        long remaining = (long) template.getCount() * multiplier;
        int maxStack = Math.max(1, template.getMaxStackSize());
        while (remaining > 0 && destination.size() < 64) {
            int amount = (int) Math.min(remaining, maxStack);
            ItemStack batch = template.copy();
            batch.setCount(amount);
            destination.add(batch);
            remaining -= amount;
        }
        if (remaining > 0) throw new IllegalArgumentException("物品数量超出执行请求上限");
    }

    /** Convenience entry point used by server-side task runners. */
    public static ExecutionResult execute(ServerPlayer player, RecipeStep step,
                                          List<ItemStack> selectedInputs, long crafts) {
        try {
            return execute(player, step, createRequest(step, selectedInputs, crafts));
        } catch (IllegalArgumentException exception) {
            return result(Status.RECIPE_UNAVAILABLE, exception.getMessage());
        }
    }

    /**
     * Validate the bound target again, then dispatch to its explicitly registered
     * execution adapter. This method never loads chunks or falls back to a generic
     * container interaction.
     */
    public static ExecutionResult execute(ServerPlayer player, RecipeStep step, Request request) {
        if (player == null || step == null || !step.isMachineStep()) {
            return result(Status.NOT_A_MACHINE_STEP, "该工序不是绑定机器工序");
        }
        if (request == null) {
            return result(Status.RECIPE_UNAVAILABLE, "缺少机器配方请求");
        }
        // Never allow a caller to substitute a different recipe ID for the planned step.
        ResourceLocation plannedRecipeId = ResourceLocation.tryParse(step.id());
        if (plannedRecipeId == null || !plannedRecipeId.equals(request.recipeId())) {
            return result(Status.RECIPE_UNAVAILABLE, "请求配方与规划工序不匹配");
        }
        if (player.getServer() == null || !player.getServer().isSameThread()) {
            return result(Status.FAILED, "机器工序必须在服务端主线程执行");
        }

        RecipeStep.MachineTarget target = step.machineTarget();
        MachineTargetValidator.Result validation = MachineTargetValidator.validateForExecution(player, target);
        if (!validation.valid()) {
            return result(Status.TARGET_INVALID, "机器目标校验失败：" + validation.status());
        }

        Adapter adapter = ADAPTERS.get(target.blockId());
        if (adapter == null) {
            return result(Status.ADAPTER_UNAVAILABLE, "该机器尚未注册执行适配器");
        }

        try {
            Preparation preparation = adapter.prepare(player, validation.level(), target.pos(),
                    validation.blockEntity(), request);
            if (preparation == null || !preparation.ready()) {
                // SUCCESS without an opaque prepared operation is an invalid adapter response,
                // not a successful execution status.
                Status preparationStatus = preparation == null
                        || preparation.status() == Status.SUCCESS
                        ? Status.PREPARATION_FAILED : preparation.status();
                return result(preparationStatus,
                        preparation == null || preparation.message().isBlank()
                                ? "机器预检未通过" : preparation.message());
            }

            // Revalidate after preflight and immediately before the commit phase.
            MachineTargetValidator.Result commitValidation =
                    MachineTargetValidator.validateForExecution(player, target);
            if (!commitValidation.valid()) {
                return result(Status.TARGET_INVALID,
                        "提交前机器目标校验失败：" + commitValidation.status());
            }

            ExecutionResult execution = adapter.execute(player, commitValidation.level(), target.pos(),
                    commitValidation.blockEntity(), request, preparation.operation());
            return execution == null
                    ? result(Status.FAILED, "机器适配器未返回执行结果")
                    : execution;
        } catch (RuntimeException exception) {
            return result(Status.FAILED, "机器适配器执行异常：" + exception.getClass().getSimpleName());
        }
    }

    private static ExecutionResult result(Status status, String message) {
        return new ExecutionResult(status, List.of(), message);
    }

    private static List<ItemStack> copy(List<ItemStack> stacks) {
        // Never truncate adapter data: silently dropping an output could make an
        // incomplete or over-producing operation appear to match the plan.
        if (stacks == null) return List.of();
        if (stacks.size() > 64) {
            throw new IllegalArgumentException("机器执行数据超过 64 个物品堆栈");
        }
        List<ItemStack> copied = new java.util.ArrayList<>(stacks.size());
        for (ItemStack stack : stacks) {
            if (stack == null) {
                throw new IllegalArgumentException("机器执行数据包含 null 物品堆栈");
            }
            if (!stack.isEmpty()) copied.add(stack.copy());
        }
        return List.copyOf(copied);
    }
}
