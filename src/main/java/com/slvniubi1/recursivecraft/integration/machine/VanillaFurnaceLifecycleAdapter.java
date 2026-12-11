package com.slvniubi1.recursivecraft.integration.machine;

import com.slvniubi1.recursivecraft.integration.RefinedStorageMachineMaterialSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

/**
 * Multi-craft lifecycle adapter for vanilla furnace-family machines.
 *
 * <p>Materials are withdrawn from exactly one nearby RS network through the
 * transactional source, inserted into an empty native input slot, and then
 * processed only by Minecraft's normal furnace tick. This adapter never writes
 * to the output slot or manufactures an output.</p>
 *
 * <p>The first implementation intentionally limits each task to one recipe
 * operation. Multi-craft batching and automatic fuel withdrawal are separate
 * follow-up stages.</p>
 */
public final class VanillaFurnaceLifecycleAdapter
        implements MachineExecutionAdapterRegistry.LifecycleAdapter {

    private static final long MAX_PROCESSING_TICKS = 12_000L;

    private static final class Prepared implements MachineExecutionAdapterRegistry.PreparedOperation {
        private final ItemStack input;
        private final ItemStack output;
        private final ItemStack initialOutput;
        private final long crafts;
        private final int inputPerCraft;
        private final int outputPerCraft;
        private long startedAt = -1L;
        private int highestObservedProduced;

        private Prepared(ItemStack input, ItemStack output, ItemStack initialOutput,
                          long crafts, int inputPerCraft, int outputPerCraft) {
            this.input = input.copy();
            this.output = output.copy();
            this.initialOutput = initialOutput.copy();
            this.crafts = crafts;
            this.inputPerCraft = inputPerCraft;
            this.outputPerCraft = outputPerCraft;
            // Start the timeout only after the real input transfer succeeds.
        }

        private ItemStack input() { return input.copy(); }
        private ItemStack output() { return output.copy(); }
        private ItemStack initialOutput() { return initialOutput.copy(); }
        private long crafts() { return crafts; }
        private int inputPerCraft() { return inputPerCraft; }
        private int outputPerCraft() { return outputPerCraft; }
        private long startedAt() { return startedAt; }
        private int highestObservedProduced() { return highestObservedProduced; }
        private void observeProduced(int produced) {
            highestObservedProduced = Math.max(highestObservedProduced, produced);
        }
        private void markStarted(long gameTime) { startedAt = gameTime; }
    }

    @Override
    public MachineExecutionAdapterRegistry.Preparation prepare(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity,
            MachineExecutionAdapterRegistry.Request request) {
        AbstractFurnaceBlockEntity furnace = furnace(blockEntity);
        if (furnace == null || request == null) {
            return rejected(MachineExecutionAdapterRegistry.Status.TARGET_INVALID,
                    "目标不是原版熔炉、高炉或烟熏炉");
        }
        List<ItemStack> inputs = request.expectedInputs();
        List<ItemStack> outputs = request.expectedOutputs();
        if (inputs.size() != 1 || outputs.size() != 1) {
            return rejected(MachineExecutionAdapterRegistry.Status.RECIPE_UNAVAILABLE,
                    "当前原版机器执行阶段仅支持单输入堆栈、单产物堆栈配方");
        }

        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(furnace.getBlockState().getBlock());
        var snapshot = MachineRecipeAdapterRegistry.inspect(player, level, pos, blockId, furnace);
        if (snapshot == null) {
            return rejected(MachineExecutionAdapterRegistry.Status.ADAPTER_UNAVAILABLE,
                    "未找到该机器的只读配方目录");
        }
        VanillaFurnacePreflight.Result preflight = VanillaFurnacePreflight.inspect(
                furnace, request, snapshot.availableRecipes());
        if (!preflight.ready()) {
            return rejected(mapStatus(preflight.status()), preflight.message());
        }

        MachineRecipeAdapterRegistry.Recipe recipe = snapshot.availableRecipes().stream()
                .filter(candidate -> candidate.id().equals(request.recipeId()))
                .findFirst().orElse(null);
        if (recipe == null || recipe.ingredients().size() != 1
                || recipe.results().size() != 1) {
            return rejected(MachineExecutionAdapterRegistry.Status.RECIPE_UNAVAILABLE,
                    "当前原版机器配方必须恰好包含一个输入和一个产物");
        }
        int inputPerCraft = recipe.ingredients().get(0).count();
        int outputPerCraft = recipe.results().get(0).getCount();
        int totalInput = inputs.get(0).getCount();
        int totalOutput = outputs.get(0).getCount();
        // Vanilla AbstractFurnaceBlockEntity consumes exactly one item from slot 0
        // per successful smelt. Recipe metadata that declares a larger ingredient
        // count cannot be represented faithfully by this native machine adapter.
        if (inputPerCraft != 1) {
            return rejected(MachineExecutionAdapterRegistry.Status.RECIPE_UNAVAILABLE,
                    "原版熔炉每次加工固定消耗 1 个输入物品；暂不支持单次消耗量大于 1 的配方");
        }
        if (totalInput < inputPerCraft || totalInput % inputPerCraft != 0) {
            return rejected(MachineExecutionAdapterRegistry.Status.RECIPE_UNAVAILABLE,
                    "原料总量必须是原版熔炉单次消耗量的整数倍");
        }
        long crafts = totalInput / inputPerCraft;
        if ((long) outputPerCraft * crafts != totalOutput
                || totalOutput > outputs.get(0).getMaxStackSize()) {
            return rejected(MachineExecutionAdapterRegistry.Status.RECIPE_UNAVAILABLE,
                    "计划产物数量与多次原版配方产出不一致或超出单槽容量");
        }

        RefinedStorageMachineMaterialSource source =
                RefinedStorageMachineMaterialSource.nearby(level, pos);
        if (source == null) {
            return rejected(MachineExecutionAdapterRegistry.Status.INPUTS_UNAVAILABLE,
                    "机器附近必须恰好存在一个已加载的 RS 网络；未找到或网络存在歧义");
        }
        // The coordinator performs the real transaction after all upstream
        // output claims have been reserved. Requiring the full amount in RS here
        // would incorrectly reject ingredients already produced by prerequisites.

        return new MachineExecutionAdapterRegistry.Preparation(
                MachineExecutionAdapterRegistry.Status.SUCCESS,
                new Prepared(inputs.get(0), outputs.get(0), furnace.getItem(2),
                        crafts, inputPerCraft, outputPerCraft),
                "原料、配方、燃料、产物空间及唯一 RS 网络预检通过");
    }

    @Override
    public MachineExecutionAdapterRegistry.MaterialInputPlan materialInputs(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity,
            MachineExecutionAdapterRegistry.Request request,
            MachineExecutionAdapterRegistry.PreparedOperation operation) {
        AbstractFurnaceBlockEntity furnace = furnace(blockEntity);
        if (furnace == null || !(operation instanceof Prepared)) return null;
        RefinedStorageMachineMaterialSource source =
                RefinedStorageMachineMaterialSource.nearby(level, pos);
        if (source == null) return null;
        return new MachineExecutionAdapterRegistry.MaterialInputPlan(
                source, List.of(new VanillaFurnaceInputDestination(furnace)));
    }

    @Override
    public MachineExecutionAdapterRegistry.StartResult start(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity,
            MachineExecutionAdapterRegistry.Request request,
            MachineExecutionAdapterRegistry.PreparedOperation operation) {
        AbstractFurnaceBlockEntity furnace = furnace(blockEntity);
        if (furnace == null || !(operation instanceof Prepared prepared)) {
            return new MachineExecutionAdapterRegistry.StartResult(false, "熔炉执行上下文无效");
        }

        // Repeat all volatile destination checks immediately before extraction.
        if (!furnace.getItem(0).isEmpty()
                || !furnace.canPlaceItem(0, prepared.input())
                || !AbstractFurnaceBlockEntity.isFuel(furnace.getItem(1))
                || !outputStillMatches(furnace.getItem(2), prepared.initialOutput(), prepared.output())) {
            return new MachineExecutionAdapterRegistry.StartResult(false,
                    "投料前机器槽位发生变化，未提取 RS 原料");
        }

        // Inputs have already been transferred by the coordinator's single
        // transaction (which may combine prerequisite outputs with RS stock).
        // Never perform a second extraction here.
        if (!sameExact(furnace.getItem(0), prepared.input())) {
            return new MachineExecutionAdapterRegistry.StartResult(false,
                    "事务投料后熔炉输入槽与预期原料不一致；已停止启动");
        }
        prepared.markStarted(level.getGameTime());
        return new MachineExecutionAdapterRegistry.StartResult(true,
                "事务原料已确认进入熔炉，等待 Minecraft 原生加工");
    }

    @Override
    public MachineExecutionAdapterRegistry.TickResult tick(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity,
            MachineExecutionAdapterRegistry.Request request,
            MachineExecutionAdapterRegistry.PreparedOperation operation) {
        AbstractFurnaceBlockEntity furnace = furnace(blockEntity);
        if (furnace == null || !(operation instanceof Prepared prepared)) {
            return failed("熔炉执行会话无效");
        }

        ItemStack currentInput = furnace.getItem(0);
        if (!currentInput.isEmpty()
                && (!sameItemAndComponents(currentInput, prepared.input())
                    || currentInput.getCount() > prepared.input().getCount()
                    || currentInput.getCount() % prepared.inputPerCraft() != 0)) {
            return failed("加工期间输入槽被外部修改，已停止自动认领产物");
        }

        ItemStack currentOutput = furnace.getItem(2);
        ItemStack baseline = prepared.initialOutput();
        if (!baseline.isEmpty()) {
            if (!sameItemAndComponents(currentOutput, baseline)
                    || currentOutput.getCount() < baseline.getCount()) {
                return failed("加工期间产物槽被外部修改，无法证明产物归属");
            }
        } else if (!currentOutput.isEmpty()
                && !sameItemAndComponents(currentOutput, prepared.output())) {
            return failed("加工期间产物槽出现非预期物品");
        }

        int currentCount = currentOutput.isEmpty() ? 0 : currentOutput.getCount();
        int baselineCount = baseline.isEmpty() ? 0 : baseline.getCount();
        int produced = currentCount - baselineCount;
        int consumedInput = prepared.input().getCount()
                - (currentInput.isEmpty() ? 0 : currentInput.getCount());
        long outputImpliedByInput = (long) consumedInput * prepared.outputPerCraft();
        int expected = prepared.output().getCount();
        if (consumedInput < 0 || outputImpliedByInput != produced) {
            long previouslyVerified = Math.min(prepared.crafts(),
                    prepared.highestObservedProduced() / prepared.outputPerCraft());
            return failed("输入消耗量与原版产物增量不一致，无法确认产物属于本任务；已停止自动提交",
                    previouslyVerified);
        }
        if (produced < 0 || produced > expected) {
            long previouslyVerified = Math.min(prepared.crafts(),
                    prepared.highestObservedProduced() / prepared.outputPerCraft());
            return failed("原版机器实际产物数量超出本任务预期", previouslyVerified);
        }
        if (produced < prepared.highestObservedProduced()) {
            long previouslyVerified = Math.min(prepared.crafts(),
                    prepared.highestObservedProduced() / prepared.outputPerCraft());
            return failed("加工期间已核验产物数量发生回退，疑似被外部取走；停止任务且保留已核验进度",
                    previouslyVerified);
        }
        prepared.observeProduced(produced);

        long verifiedCrafts = Math.min(prepared.crafts(), produced / prepared.outputPerCraft());
        if (currentInput.isEmpty() && produced == expected) {
            ItemStack actual = prepared.output();
            actual.setCount(produced);

            RefinedStorageMachineMaterialSource outputNetwork =
                    RefinedStorageMachineMaterialSource.nearby(level, pos);
            if (outputNetwork == null) {
                return failed("加工已完成，但附近 RS 网络不可用或存在歧义；产物保留在熔炉", verifiedCrafts);
            }

            // Simulate the complete RS insertion before touching the machine output.
            // If storage is full, the verified result stays safely in slot 2.
            if (!outputNetwork.canInsertFully(actual)) {
                return failed("RS 网络当前无法完整接收产物；产物保留在熔炉输出槽", verifiedCrafts);
            }

            // Remove only the verified output delta; any pre-existing output
            // stack remains untouched in slot 2.
            ItemStack removed = furnace.removeItem(2, produced);
            furnace.setChanged();
            if (!sameExact(removed, actual)) {
                restoreOutput(furnace, removed);
                return failed("产物槽变化导致无法精确提取本任务产物；已尝试放回", verifiedCrafts);
            }

            ItemStack remainder = outputNetwork.insert(removed);
            if (!remainder.isEmpty()) {
                boolean restored = restoreOutput(furnace, remainder);
                return failed(restored
                        ? "RS 网络仅接收了部分产物；未接收部分已放回熔炉，请检查库存空间后重试"
                        : "RS 网络仅接收了部分产物，且未接收部分无法安全放回；需要人工恢复",
                        verifiedCrafts);
            }
            return new MachineExecutionAdapterRegistry.TickResult(
                    MachineExecutionAdapterRegistry.TickResult.Phase.COMPLETED,
                    prepared.crafts(), List.of(actual), "原版连续加工完成，共核验 " + prepared.crafts() + " 批产物并存入 RS 网络");
        }

        if (prepared.startedAt() < 0L) {
            return failed("机器会话尚未记录实际投料时间；拒绝使用未初始化的超时计时器");
        }
        if (level.getGameTime() - prepared.startedAt() > MAX_PROCESSING_TICKS) {
            return failed("等待原版机器加工超时；保留机器现状，不自动取走物品");
        }
        return new MachineExecutionAdapterRegistry.TickResult(
                MachineExecutionAdapterRegistry.TickResult.Phase.RUNNING,
                verifiedCrafts, List.of(), currentInput.isEmpty()
                        ? "原料已消耗，正在核对剩余原版产物"
                        : "原版机器正在连续加工，已观察到 " + verifiedCrafts + " 批产物");
    }

    /**
     * Restore a remainder only when the output slot is empty or contains the
     * exact same item/components and has enough capacity. Never overwrite a
     * different stack.
     */
    private static boolean restoreOutput(AbstractFurnaceBlockEntity furnace, ItemStack remainder) {
        if (remainder == null || remainder.isEmpty()) return true;
        ItemStack current = furnace.getItem(2);
        if (current.isEmpty()) {
            furnace.setItem(2, remainder.copy());
            furnace.setChanged();
            return true;
        }
        if (!sameItemAndComponents(current, remainder)
                || current.getCount() + remainder.getCount() > current.getMaxStackSize()) {
            return false;
        }
        ItemStack restored = current.copy();
        restored.grow(remainder.getCount());
        furnace.setItem(2, restored);
        furnace.setChanged();
        return true;
    }

    private static AbstractFurnaceBlockEntity furnace(BlockEntity blockEntity) {
        return blockEntity instanceof AbstractFurnaceBlockEntity value ? value : null;
    }

    private static boolean outputStillMatches(ItemStack current, ItemStack baseline, ItemStack expected) {
        if (baseline.isEmpty()) {
            return current.isEmpty() || sameItemAndComponents(current, expected);
        }
        return sameItemAndComponents(current, baseline)
                && current.getCount() >= baseline.getCount();
    }

    private static boolean sameExact(ItemStack first, ItemStack second) {
        return sameItemAndComponents(first, second) && first.getCount() == second.getCount();
    }

    private static boolean sameItemAndComponents(ItemStack first, ItemStack second) {
        return first != null && second != null && !first.isEmpty() && !second.isEmpty()
                && ItemStack.isSameItemSameComponents(first, second);
    }

    private static MachineExecutionAdapterRegistry.Preparation rejected(
            MachineExecutionAdapterRegistry.Status status, String message) {
        return new MachineExecutionAdapterRegistry.Preparation(status, null, message);
    }

    private static MachineExecutionAdapterRegistry.Status mapStatus(VanillaFurnacePreflight.Status status) {
        return switch (status) {
            case MACHINE_BUSY -> MachineExecutionAdapterRegistry.Status.MACHINE_BUSY;
            case INPUT_INSUFFICIENT, INPUT_MISMATCH, FUEL_MISSING, FUEL_INVALID ->
                    MachineExecutionAdapterRegistry.Status.INPUTS_UNAVAILABLE;
            case OUTPUT_BLOCKED -> MachineExecutionAdapterRegistry.Status.OUTPUT_BLOCKED;
            case RECIPE_MISMATCH, UNSUPPORTED_BATCH ->
                    MachineExecutionAdapterRegistry.Status.RECIPE_UNAVAILABLE;
            default -> MachineExecutionAdapterRegistry.Status.PREPARATION_FAILED;
        };
    }

    private static MachineExecutionAdapterRegistry.TickResult failed(String message) {
        return failed(message, 0);
    }

    private static MachineExecutionAdapterRegistry.TickResult failed(String message, long verifiedCrafts) {
        return new MachineExecutionAdapterRegistry.TickResult(
                MachineExecutionAdapterRegistry.TickResult.Phase.FAILED,
                Math.max(0, verifiedCrafts), List.of(), message);
    }
}
