package com.slvniubi1.recursivecraft.integration.machine;

import com.slvniubi1.recursivecraft.plan.RecipeStep;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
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
     * Implementations should keep only immutable data here, never live inventory
     * or world references.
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

    private static final Map<ResourceLocation, Adapter> ADAPTERS = new ConcurrentHashMap<>();

    private MachineExecutionAdapterRegistry() {}

    public static void register(ResourceLocation blockId, Adapter adapter) {
        if (blockId == null || adapter == null) {
            throw new IllegalArgumentException("adapter arguments");
        }
        ADAPTERS.put(blockId, adapter);
    }

    public static boolean supports(ResourceLocation blockId) {
        return blockId != null && ADAPTERS.containsKey(blockId);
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
        MachineTargetValidator.Result validation = MachineTargetValidator.validate(player, target);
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
                    MachineTargetValidator.validate(player, target);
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
        // Keep adapter boundaries bounded and ensure callers never receive null/empty stacks.
        return stacks == null ? List.of()
                : stacks.stream().filter(stack -> stack != null && !stack.isEmpty())
                        .limit(64).map(ItemStack::copy).toList();
    }
}
