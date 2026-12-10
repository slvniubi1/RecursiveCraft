package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.Container;

import java.util.ArrayList;
import java.util.List;

/** Read-only adapters for vanilla inventory-backed workstations. */
public final class VanillaMachineReadIntegration {
    private static final int RECIPES_NONE = 0;
    private static final int RECIPES_COOKING = 1;
    private static final int RECIPES_STONECUTTING = 2;

    private VanillaMachineReadIntegration() {}

    public static void register() {
        registerContainer(Blocks.FURNACE, RECIPES_COOKING);
        registerContainer(Blocks.BLAST_FURNACE, RECIPES_COOKING);
        registerContainer(Blocks.SMOKER, RECIPES_COOKING);
        registerContainer(Blocks.BREWING_STAND, RECIPES_NONE);
        registerContainer(Blocks.STONECUTTER, RECIPES_STONECUTTING);
    }

    private static void registerContainer(Block block, int recipeMode) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        MachineRecipeAdapterRegistry.register(id, (player, level, pos, blockEntity) ->
                inspectContainer(level, pos, blockEntity, recipeMode));
    }

    private static MachineRecipeAdapterRegistry.MachineSnapshot inspectContainer(
            ServerLevel level, BlockPos pos, BlockEntity blockEntity, int recipeMode) {
        if (!(blockEntity instanceof Container container)) return null;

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
            case RECIPES_COOKING -> cookingRecipes(level);
            case RECIPES_STONECUTTING -> stonecuttingRecipes(level);
            default -> List.of();
        };
        boolean active = level.getBlockState(pos).hasProperty(BlockStateProperties.LIT)
                && level.getBlockState(pos).getValue(BlockStateProperties.LIT);
        List<String> details = new ArrayList<>();
        details.add("读取方式：原版方块实体只读库存");
        details.add("进度字段：该机器未通过通用接口公开，暂不显示");
        details.add("本面板不会取出物品、启动机器或改变配方。");
        if (recipeMode == RECIPES_NONE) {
            details.add("酿造配方由原版酿造规则决定；这里只读取瓶槽、材料槽和燃料槽。");
        }
        return new MachineRecipeAdapterRegistry.MachineSnapshot(
                inputs, outputs, 0, 0, active, recipes, details);
    }

    private static boolean isOutputSlot(Block block, int slot) {
        if (block == Blocks.FURNACE || block == Blocks.BLAST_FURNACE || block == Blocks.SMOKER) {
            return slot == 2;
        }
        if (block == Blocks.BREWING_STAND) return slot >= 0 && slot <= 2;
        if (block == Blocks.STONECUTTER) return slot == 1;
        return false;
    }

    private static List<MachineRecipeAdapterRegistry.Recipe> cookingRecipes(ServerLevel level) {
        List<MachineRecipeAdapterRegistry.Recipe> result = new ArrayList<>();
        appendRecipes(level, RecipeType.SMELTING, result);
        appendRecipes(level, RecipeType.BLASTING, result);
        appendRecipes(level, RecipeType.SMOKING, result);
        return result.stream().limit(64).toList();
    }

    private static List<MachineRecipeAdapterRegistry.Recipe> stonecuttingRecipes(ServerLevel level) {
        List<MachineRecipeAdapterRegistry.Recipe> result = new ArrayList<>();
        appendRecipes(level, RecipeType.STONECUTTING, result);
        return result.stream().limit(64).toList();
    }

    private static <T extends Recipe<SingleRecipeInput>> void appendRecipes(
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
            if (destination.size() >= 64) return;
        }
    }
}
