package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

/**
 * Read-only preflight for a native furnace batch.
 *
 * <p>This class never extracts, inserts, shrinks, or replaces an ItemStack.
 * It rejects split/multi-slot requests and requires an empty output slot so
 * the lifecycle adapter starts with an unambiguous output ownership baseline.</p>
 */
public final class VanillaFurnacePreflight {
    public enum Status {
        READY,
        INVALID_MACHINE,
        MACHINE_BUSY,
        RECIPE_MISMATCH,
        INPUT_MISMATCH,
        INPUT_INSUFFICIENT,
        INPUT_SLOT_BLOCKED,
        FUEL_MISSING,
        FUEL_INVALID,
        OUTPUT_BLOCKED,
        UNSUPPORTED_BATCH
    }

    public record Result(Status status, String message) {
        public Result {
            if (status == null) status = Status.INVALID_MACHINE;
            message = message == null ? "" : message;
        }

        public boolean ready() {
            return status == Status.READY;
        }
    }

    private VanillaFurnacePreflight() {}

    public static Result inspect(AbstractFurnaceBlockEntity furnace,
                                 MachineExecutionAdapterRegistry.Request request,
                                 List<MachineRecipeAdapterRegistry.Recipe> availableRecipes) {
        if (furnace == null || request == null || availableRecipes == null
                || furnace.getContainerSize() < 3) {
            return result(Status.INVALID_MACHINE, "目标不是可识别的原版熔炉容器");
        }
        // A lit furnace with an empty input slot may simply have residual fuel
        // burning. The strict empty-input check below is the ownership boundary;
        // rejecting every LIT furnace would unnecessarily block safe native work.

        List<ItemStack> expectedInputs = request.expectedInputs();
        List<ItemStack> expectedOutputs = request.expectedOutputs();
        if (expectedInputs.size() != 1 || expectedOutputs.size() != 1) {
            return result(Status.UNSUPPORTED_BATCH, "当前预检仅支持单输入槽、单产物堆栈的批次");
        }
        ItemStack plannedInput = expectedInputs.get(0);
        ItemStack plannedOutput = expectedOutputs.get(0);
        if (plannedInput.isEmpty() || plannedOutput.isEmpty()
                || plannedInput.getCount() > plannedInput.getMaxStackSize()
                || plannedOutput.getCount() > plannedOutput.getMaxStackSize()) {
            return result(Status.UNSUPPORTED_BATCH, "输入或产物数量超出单槽堆栈上限");
        }

        MachineRecipeAdapterRegistry.Recipe recipe = availableRecipes.stream()
                .filter(candidate -> candidate.id().equals(request.recipeId()))
                .findFirst().orElse(null);
        if (recipe == null || recipe.ingredients().size() != 1
                || recipe.results().size() != 1
                || !matchesAny(recipe.ingredients().get(0), plannedInput)
                || !sameItemAndComponents(recipe.results().get(0), plannedOutput)) {
            return result(Status.RECIPE_MISMATCH, "请求配方与当前机器配方目录不匹配");
        }
        if (plannedInput.getCount() < recipe.ingredients().get(0).count()) {
            return result(Status.INPUT_INSUFFICIENT, "计划原料数量不足以满足配方");
        }

        ItemStack currentInput = furnace.getItem(0);
        // Do not merge with an existing stack: the native furnace could process
        // pre-existing player items as part of this task, making output ownership
        // impossible to prove. A later material-source transaction must stage into
        // an empty input slot and retain an exact rollback snapshot.
        if (!isInputSlotAvailable(currentInput)) {
            return result(Status.INPUT_SLOT_BLOCKED, "输入槽必须为空，避免把已有物品混入本次机器任务");
        }
        if (!furnace.canPlaceItem(0, plannedInput)) {
            return result(Status.INPUT_SLOT_BLOCKED, "熔炉拒绝将计划原料放入输入槽");
        }
        ItemStack fuel = furnace.getItem(1);
        if (fuel.isEmpty()) {
            return result(Status.FUEL_MISSING, "燃料槽为空；预检不会从玩家或 RS 库存提取燃料");
        }
        if (!AbstractFurnaceBlockEntity.isFuel(fuel)) {
            return result(Status.FUEL_INVALID, "燃料槽物品不是原版熔炉可用燃料");
        }

        ItemStack currentOutput = furnace.getItem(2);
        // Require an empty output slot so every later output-stack delta has a
        // clean task baseline. A pre-existing matching stack is indistinguishable
        // from items produced by this task if the slot is externally modified.
        if (!currentOutput.isEmpty()) {
            return result(Status.OUTPUT_BLOCKED, "产物槽必须为空，避免将已有物品误认成本任务产物");
        }
        if (!canFitOutput(currentOutput, plannedOutput)) {
            return result(Status.OUTPUT_BLOCKED, "计划产物无法完整放入空输出槽");
        }
        return result(Status.READY, "配方、原料、燃料和产物槽预检通过；尚未移动任何物品");
    }

    private static boolean matchesAny(MachineRecipeAdapterRegistry.Ingredient ingredient,
                                      ItemStack stack) {
        return ingredient.alternatives().stream().anyMatch(candidate ->
                sameItemAndComponents(candidate, stack));
    }

    private static boolean sameItemAndComponents(ItemStack first, ItemStack second) {
        return first != null && second != null && !first.isEmpty() && !second.isEmpty()
                && ItemStack.isSameItemSameComponents(first, second);
    }

    static boolean isInputSlotAvailable(ItemStack existing) {
        return existing != null && existing.isEmpty();
    }

    static boolean canFitOutput(ItemStack existing, ItemStack expected) {
        if (expected == null || expected.isEmpty()) return false;
        if (existing == null || existing.isEmpty()) {
            return expected.getCount() <= expected.getMaxStackSize();
        }
        return sameItemAndComponents(existing, expected)
                && (long) existing.getCount() + expected.getCount()
                    <= Math.min(existing.getMaxStackSize(), expected.getMaxStackSize());
    }

    private static Result result(Status status, String message) {
        return new Result(status, message);
    }

    /** Small deterministic checks for the pure slot-capacity boundary. */
    public static boolean selfTest() {
        ItemStack iron = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 32);
        ItemStack ironMore = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 16);
        ItemStack gold = new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 1);
        return isInputSlotAvailable(ItemStack.EMPTY)
                && !isInputSlotAvailable(iron)
                && !isInputSlotAvailable(gold)
                && canFitOutput(ItemStack.EMPTY, iron)
                && canFitOutput(iron, ironMore)
                && !canFitOutput(iron, gold)
                && !canFitOutput(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 60),
                        new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 8))
                && !canFitOutput(ItemStack.EMPTY, ItemStack.EMPTY);
    }
}
