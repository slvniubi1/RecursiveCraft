package com.slvniubi1.recursivecraft.integration.recipe;

import com.slvniubi1.recursivecraft.plan.ExternalRecipeRegistry;
import com.slvniubi1.recursivecraft.plan.RecipeStep;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.List;

/**
 * Farmer's Delight cooking-pot and cutting-board recipes, plus addons that reuse
 * the same two recipe types. Reflection only; no Farmer's Delight classes are
 * linked when the mod is absent.
 */
public final class FarmersDelightRecipeAdapter implements ExternalRecipeRegistry.Adapter {

    private FarmersDelightRecipeAdapter() {}

    public static void register() {
        ExternalRecipeRegistry.register(new FarmersDelightRecipeAdapter());
    }

    @Override
    public List<RecipeStep> adapt(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (holder == null) return List.of();
        String type = RecipeReflection.typeId(holder.value());
        if ("farmersdelight:cooking".equals(type)) {
            return cooking(holder, registries);
        }
        if ("farmersdelight:cutting".equals(type)) {
            return cutting(holder, registries);
        }
        return List.of();
    }

    private static List<RecipeStep> cooking(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        Object recipe = holder.value();
        Object rawInputs = RecipeReflection.invoke(recipe, "getIngredients");
        List<Ingredient> inputs = RecipeReflection.ingredients(rawInputs);
        if (inputs.isEmpty()) return List.of();
        Object rawResult = RecipeReflection.invokeWith(recipe, "getResultItem",
                HolderLookup.Provider.class, registries);
        ItemStack result = rawResult instanceof ItemStack stack && !stack.isEmpty()
                ? stack.copy() : RecipeReflection.firstItemStack(
                        RecipeReflection.invoke(recipe, "getResults"));
        if (result.isEmpty()) return List.of();
        return List.of(new RecipeStep(holder.id().toString(), result.copy(),
                List.copyOf(inputs), "厨锅"));
    }

    private static List<RecipeStep> cutting(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        Object recipe = holder.value();
        List<Ingredient> inputs = RecipeReflection.ingredients(
                RecipeReflection.invoke(recipe, "getIngredients"));
        if (inputs.isEmpty()) return List.of();

        Object rawResult = RecipeReflection.invokeWith(recipe, "getResultItem",
                HolderLookup.Provider.class, registries);
        ItemStack result = rawResult instanceof ItemStack stack && !stack.isEmpty()
                ? stack.copy() : RecipeReflection.firstItemStack(
                        RecipeReflection.invoke(recipe, "getResults"));
        if (result.isEmpty()) return List.of();

        // getTool() is a reusable knife, not a consumed ingredient in the tree.
        return List.of(new RecipeStep(holder.id().toString(), result,
                new ArrayList<>(inputs), "切菜板"));
    }
}
