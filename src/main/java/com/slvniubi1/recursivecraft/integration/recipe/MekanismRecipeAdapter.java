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
 * Mekanism single-input item-to-item machine recipes (smelter, enrichment,
 * crusher, compressor, combiner, purification and injection families).
 *
 * <p>Chemical, fluid, energy-only and multi-output recipes are intentionally
 * skipped: the normal recursive tree models consumed item stacks only.</p>
 */
public final class MekanismRecipeAdapter implements ExternalRecipeRegistry.Adapter {

    private static final String ITEM_TO_ITEM =
            "mekanism.api.recipes.ItemStackToItemStackRecipe";

    private MekanismRecipeAdapter() {}

    public static void register() {
        ExternalRecipeRegistry.register(new MekanismRecipeAdapter());
    }

    @Override
    public List<RecipeStep> adapt(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (holder == null) return List.of();
        Object recipe = holder.value();
        if (!isItemToItem(recipe)) return List.of();

        Object rawInput = RecipeReflection.invoke(recipe, "getInput");
        List<ItemStack> representations = RecipeReflection.itemStacks(
                RecipeReflection.invoke(rawInput, "getRepresentations"));
        if (representations.isEmpty()) return List.of();
        Ingredient input = RecipeReflection.alternatives(representations);
        if (input.isEmpty()) return List.of();

        int count = 1;
        // getNeededAmount(ItemStack) is the authoritative per-operation count.
        Object amount = RecipeReflection.invokeWith(rawInput, "getNeededAmount",
                ItemStack.class, representations.get(0));
        if (amount instanceof Number number) count = Math.max(1, Math.min(64, number.intValue()));

        List<ItemStack> outputs = RecipeReflection.itemStacks(
                RecipeReflection.invoke(recipe, "getOutputDefinition"));
        if (outputs.size() != 1) return List.of();
        ItemStack output = outputs.get(0).copy();
        if (output.isEmpty()) return List.of();

        List<Ingredient> inputs = new ArrayList<>();
        for (int i = 0; i < count; i++) inputs.add(input);

        String station = station(RecipeReflection.typeId(holder.value()));
        return List.of(new RecipeStep(holder.id().toString(), output,
                List.copyOf(inputs), station));
    }

    private static boolean isItemToItem(Object recipe) {
        Class<?> current = recipe.getClass();
        while (current != null && current != Object.class) {
            if (ITEM_TO_ITEM.equals(current.getName())) return true;
            current = current.getSuperclass();
        }
        return false;
    }

    private static String station(String typeId) {
        if (typeId == null) return "Mekanism 机器";
        return switch (typeId) {
            case "mekanism:smelting" -> "Mekanism 能量熔炉";
            case "mekanism:enriching" -> "Mekanism 富集仓";
            case "mekanism:crushing" -> "Mekanism 粉碎机";
            case "mekanism:compressing" -> "Mekanism 锇压缩机";
            case "mekanism:combining" -> "Mekanism 组合机";
            case "mekanism:purifying" -> "Mekanism 净化仓";
            case "mekanism:injecting" -> "Mekanism 化学注液仓";
            default -> "Mekanism 机器";
        };
    }
}
