package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

/** Read-only adapters for vanilla inventory-backed and block-only workstations. */
public final class VanillaMachineReadIntegration {
    private static final int RECIPES_NONE = 0;
    private static final int RECIPES_SMELTING = 1;
    private static final int RECIPES_BLASTING = 2;
    private static final int RECIPES_SMOKING = 3;
    private static final int RECIPES_STONECUTTING = 4;
    private static final int RECIPES_CRAFTING = 5;

    private VanillaMachineReadIntegration() {}

    public static void register() {
        registerContainer(Blocks.FURNACE, RECIPES_SMELTING);
        registerContainer(Blocks.BLAST_FURNACE, RECIPES_BLASTING);
        registerContainer(Blocks.SMOKER, RECIPES_SMOKING);
        registerContainer(Blocks.BREWING_STAND, RECIPES_NONE);
        registerContainer(Blocks.STONECUTTER, RECIPES_STONECUTTING);
        registerBlockOnly(Blocks.CRAFTING_TABLE, RECIPES_CRAFTING);
        registerBlockOnly(Blocks.ANVIL, RECIPES_NONE);
        registerBlockOnly(Blocks.CHIPPED_ANVIL, RECIPES_NONE);
        registerBlockOnly(Blocks.DAMAGED_ANVIL, RECIPES_NONE);
    }

    private static void registerContainer(Block block, int recipeMode) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        MachineRecipeAdapterRegistry.register(id, (player, level, pos, blockEntity) ->
                inspectContainer(level, pos, blockEntity, recipeMode));
    }

    private static void registerBlockOnly(Block block, int recipeMode) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        MachineRecipeAdapterRegistry.register(id, (player, level, pos, blockEntity) -> {
            if (blockEntity != null) return inspectContainer(level, pos, blockEntity, recipeMode);
            List<MachineRecipeAdapterRegistry.Recipe> recipes = recipeMode == RECIPES_CRAFTING
                    ? recipes(level, RecipeType.CRAFTING) : List.of();
            List<String> details = recipeMode == RECIPES_CRAFTING
                    ? List.of("工作台没有方块实体；这里只展示原版工作台配方目录。",
                            "当前没有可读取的机器库存或运行进度。", "只读查询不会放置、消耗或移动物品。")
                    : List.of("铁砧没有方块实体；已确认工作站位置。",
                            "铁砧操作受原版交互和经验机制控制，当前不读取玩家经验或物品状态。",
                            "只读查询不会消耗经验、损耗铁砧或修改物品。");
            return new MachineRecipeAdapterRegistry.MachineSnapshot(
                    List.of(), List.of(), 0, 0, false, recipes, details,
                    MachineRecipeAdapterRegistry.ActivityState.UNKNOWN);
        });
    }

    private static MachineRecipeAdapterRegistry.MachineSnapshot inspectContainer(
            ServerLevel level, BlockPos pos, BlockEntity blockEntity, int recipeMode) {
        if (blockEntity == null || !(blockEntity instanceof Container container)) return null;

        List<ItemStack> inputs = new ArrayList<>();
        List<ItemStack> outputs = new ArrayList<>();
        Block block = blockEntity.getBlockState().getBlock();
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack == null || stack.isEmpty()) continue;
            if (isOutputSlot(block, slot)) outputs.add(stack.copy());
            else inputs.add(stack.copy());
        }

        List<MachineRecipeAdapterRegistry.Recipe> recipes = switch (recipeMode) {
            case RECIPES_SMELTING -> recipes(level, RecipeType.SMELTING);
            case RECIPES_BLASTING -> recipes(level, RecipeType.BLASTING);
            case RECIPES_SMOKING -> recipes(level, RecipeType.SMOKING);
            case RECIPES_STONECUTTING -> recipes(level, RecipeType.STONECUTTING);
            case RECIPES_CRAFTING -> recipes(level, RecipeType.CRAFTING);
            default -> List.of();
        };
        boolean hasLitProperty = level.getBlockState(pos).hasProperty(BlockStateProperties.LIT);
        boolean active = hasLitProperty && level.getBlockState(pos).getValue(BlockStateProperties.LIT);
        var activity = hasLitProperty
                ? (active ? MachineRecipeAdapterRegistry.ActivityState.RUNNING
                        : MachineRecipeAdapterRegistry.ActivityState.IDLE)
                : MachineRecipeAdapterRegistry.ActivityState.UNKNOWN;
        List<String> details = new ArrayList<>();
        details.add("读取方式：原版方块实体只读库存");
        details.add("本面板不会取出物品、启动机器或改变配方。");
        if (!hasLitProperty) {
            details.add("该机器未公开通用运行状态，状态显示为未知。");
        }
        if (block == Blocks.FURNACE || block == Blocks.BLAST_FURNACE || block == Blocks.SMOKER) {
            if (container.getContainerSize() >= 3) {
                details.add(describeSlot("输入槽", 0, container.getItem(0)));
                details.add(describeSlot("燃料槽", 1, container.getItem(1)));
                details.add(describeSlot("产物槽", 2, container.getItem(2)));
            } else {
                details.add("熔炉容器槽位不足 3 个；无法安全识别输入、燃料和产物槽。");
            }
        }
        if (recipeMode == RECIPES_NONE) {
            details.add("酿造瓶槽同时承担输入与输出；当前按原始槽位读取，不推断药水变化。");
        }
        return new MachineRecipeAdapterRegistry.MachineSnapshot(
                inputs, outputs, 0, 0, active, recipes, details, activity);
    }

    private static String describeSlot(String role, int slot, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return role + "(" + slot + ")：空";
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return role + "(" + slot + ")：" + itemId + " ×" + stack.getCount();
    }

    private static boolean isOutputSlot(Block block, int slot) {
        if (block == Blocks.FURNACE || block == Blocks.BLAST_FURNACE || block == Blocks.SMOKER) {
            return slot == 2;
        }
        if (block == Blocks.STONECUTTER) return slot == 1;
        // Brewing stand bottle slots can be both inputs and outputs.
        return false;
    }

    private static <I extends RecipeInput, T extends Recipe<I>> List<MachineRecipeAdapterRegistry.Recipe> recipes(
            ServerLevel level, RecipeType<T> type) {
        List<MachineRecipeAdapterRegistry.Recipe> result = new ArrayList<>();
        appendRecipes(level, type, result);
        if (result.size() > 256) {
            throw new IllegalArgumentException("原版机器配方目录超过 256 项；为避免静默截断，已拒绝生成不完整快照");
        }
        return List.copyOf(result);
    }

    private static <I extends RecipeInput, T extends Recipe<I>> void appendRecipes(
            ServerLevel level, RecipeType<T> type,
            List<MachineRecipeAdapterRegistry.Recipe> destination) {
        for (RecipeHolder<T> holder : level.getRecipeManager().getAllRecipesFor(type)) {
            T recipe = holder.value();
            List<MachineRecipeAdapterRegistry.Ingredient> ingredients = new ArrayList<>();
            for (Ingredient ingredient : recipe.getIngredients()) {
                List<ItemStack> alternatives = java.util.Arrays.stream(ingredient.getItems())
                        .filter(stack -> !stack.isEmpty()).map(ItemStack::copy).toList();
                if (!alternatives.isEmpty()) {
                    ingredients.add(new MachineRecipeAdapterRegistry.Ingredient(alternatives, 1));
                }
            }
            ItemStack output = recipe.getResultItem(level.registryAccess());
            if (output.isEmpty()) continue;
            destination.add(new MachineRecipeAdapterRegistry.Recipe(
                    holder.id(), ingredients, List.of(output.copy()), 0));
            // Keep one sentinel entry beyond the public cap so the caller can
            // reject an oversized catalog instead of silently presenting 64/256 rows.
            if (destination.size() > 256) return;
        }
    }
}
