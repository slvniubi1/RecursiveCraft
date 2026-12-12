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
 * TACZ gun-smith-table recipes. Inputs carry explicit counts; the primary item
 * output is used for the recursive tree. No TACZ classes are linked at rest.
 */
public final class TaczRecipeAdapter implements ExternalRecipeRegistry.Adapter {

    private TaczRecipeAdapter() {}

    public static void register() {
        ExternalRecipeRegistry.register(new TaczRecipeAdapter());
    }

    @Override
    public List<RecipeStep> adapt(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (holder == null) return List.of();
        Object recipe = holder.value();
        String className = RecipeReflection.className(recipe);
        String type = RecipeReflection.typeId(holder.value());
        if (!"com.tacz.guns.crafting.GunSmithTableRecipe".equals(className)
                && !type.startsWith("tacz:")) return List.of();

        List<Ingredient> inputs = new ArrayList<>();
        for (Object raw : RecipeReflection.list(RecipeReflection.invoke(recipe, "getInputs"))) {
            Object ingredient = RecipeReflection.invoke(raw, "getIngredient");
            if (!(ingredient instanceof Ingredient value) || value.isEmpty()) continue;
            int count = RecipeReflection.boundedCount(
                    RecipeReflection.invoke(raw, "getCount"), 1);
            for (int i = 0; i < count; i++) inputs.add(value);
        }
        if (inputs.isEmpty()) return List.of();

        Object rawOutput = RecipeReflection.invoke(recipe, "getOutput");
        ItemStack output = rawOutput instanceof ItemStack stack && !stack.isEmpty()
                ? stack.copy() : ItemStack.EMPTY;
        if (output.isEmpty()) {
            Object fallback = RecipeReflection.invokeWith(recipe, "getResultItem",
                    HolderLookup.Provider.class, registries);
            if (fallback instanceof ItemStack stack && !stack.isEmpty()) output = stack.copy();
        }
        if (output.isEmpty()) return List.of();

        return List.of(new RecipeStep(holder.id().toString(), output,
                List.copyOf(inputs), "TACZ 枪械工作台"));
    }
}
