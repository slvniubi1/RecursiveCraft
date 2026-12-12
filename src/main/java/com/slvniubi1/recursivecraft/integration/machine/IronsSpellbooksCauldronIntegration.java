package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional, reflection-only read adapter for Iron's Spells 'n Spellbooks.
 * No third-party classes are linked at class-load time, so the dependency remains optional.
 */
public final class IronsSpellbooksCauldronIntegration {
    private static final ResourceLocation CAULDRON =
            ResourceLocation.fromNamespaceAndPath("irons_spellbooks", "alchemist_cauldron");

    private IronsSpellbooksCauldronIntegration() {}

    public static void register() {
        MachineRecipeAdapterRegistry.register(CAULDRON,
                IronsSpellbooksCauldronIntegration::inspect);
    }

    private static MachineRecipeAdapterRegistry.MachineSnapshot inspect(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity) {
        if (!blockEntity.getClass().getName().equals(
                "io.redspace.ironsspellbooks.block.alchemist_cauldron.AlchemistCauldronTile")) {
            return null;
        }
        try {
            Field inputField = blockEntity.getClass().getField("inputItems");
            Object rawInputs = inputField.get(blockEntity);
            if (!(rawInputs instanceof Iterable<?> slots)) return null;

            List<ItemStack> inputs = new ArrayList<>();
            List<String> details = new ArrayList<>();
            int slot = 0;
            for (Object value : slots) {
                if (value instanceof ItemStack stack && !stack.isEmpty()) {
                    inputs.add(stack.copy());
                    details.add("物品槽 " + (slot + 1) + "：" +
                            stack.getHoverName().getString() + " × " + stack.getCount());
                } else {
                    details.add("物品槽 " + (slot + 1) + "：空");
                }
                slot++;
            }

            Method getFluidAmount = blockEntity.getClass().getMethod("getFluidAmount");
            int totalFluid = ((Number) getFluidAmount.invoke(blockEntity)).intValue();
            Field inventoryField = blockEntity.getClass().getField("fluidInventory");
            Object inventory = inventoryField.get(blockEntity);
            Method fluidsMethod = inventory.getClass().getMethod("fluids");
            Object rawFluids = fluidsMethod.invoke(inventory);
            int fluidIndex = 0;
            if (rawFluids instanceof Iterable<?> fluids) {
                for (Object fluidStack : fluids) {
                    Method amountMethod = fluidStack.getClass().getMethod("getAmount");
                    Method fluidMethod = fluidStack.getClass().getMethod("getFluid");
                    int amount = ((Number) amountMethod.invoke(fluidStack)).intValue();
                    Fluid fluid = (Fluid) fluidMethod.invoke(fluidStack);
                    ResourceLocation fluidId = BuiltInRegistries.FLUID.getKey(fluid);
                    details.add("流体槽 " + (++fluidIndex) + "：" + fluidId + " · " + amount + " mB");
                }
            }
            if (fluidIndex == 0) details.add("流体库存：空");
            details.add("流体总量：" + totalFluid + " / 1000 mB");

            appendRecipeCatalog(level, details);
            details.add("说明：配方目录仅列出静态配方 ID；动态药水交互不在此目录中。");
            details.add("说明：只读快照；未改变配方、物品和流体库存。");

            return new MachineRecipeAdapterRegistry.MachineSnapshot(
                    inputs, List.of(), 0, 0, totalFluid > 0, List.of(), details);
        } catch (ReflectiveOperationException | ClassCastException error) {
            throw new IllegalStateException("Unable to inspect Iron's Spells alchemist cauldron", error);
        }
    }

    /**
     * Lists the three registered cauldron recipe categories without linking against
     * Iron's Spells classes. Fluid recipes are not converted into ordinary item steps.
     */
    private static void appendRecipeCatalog(ServerLevel level, List<String> details)
            throws ReflectiveOperationException {
        Class<?> registryClass = Class.forName(
                "io.redspace.ironsspellbooks.registries.RecipeRegistry");
        Object recipeManager = level.getRecipeManager();
        Class<?> recipeTypeClass = Class.forName("net.minecraft.world.item.crafting.RecipeType");
        Class<?> recipeManagerClass = Class.forName("net.minecraft.world.item.crafting.RecipeManager");
        Method getAllRecipes = recipeManagerClass.getMethod("getAllRecipesFor", recipeTypeClass);

        appendRecipeCategorySafely(registryClass, recipeManager, getAllRecipes,
                "ALCHEMIST_CAULDRON_FILL_TYPE", "装液配方", "fill", details);
        appendRecipeCategorySafely(registryClass, recipeManager, getAllRecipes,
                "ALCHEMIST_CAULDRON_EMPTY_TYPE", "取液配方", "empty", details);
        appendRecipeCategorySafely(registryClass, recipeManager, getAllRecipes,
                "ALCHEMIST_CAULDRON_BREW_TYPE", "酿造配方", "brew", details);
    }

    private static void appendRecipeCategorySafely(Class<?> registryClass, Object recipeManager,
                                                    Method getAllRecipes, String fieldName,
                                                    String category, String kind, List<String> details) {
        try {
            appendRecipeCategory(registryClass, recipeManager, getAllRecipes,
                    fieldName, category, kind, details);
        } catch (ReflectiveOperationException | ClassCastException | LinkageError error) {
            details.add(category + "：当前环境无法读取（" +
                    error.getClass().getSimpleName() + "）");
        }
    }

    private static void appendRecipeCategory(Class<?> registryClass, Object recipeManager,
                                             Method getAllRecipes, String fieldName,
                                             String category, String kind, List<String> details)
            throws ReflectiveOperationException {
        Field typeField = registryClass.getField(fieldName);
        Object holder = typeField.get(null);
        Object recipeType = typeField.getType().getMethod("get").invoke(holder);
        Object rawRecipes = getAllRecipes.invoke(recipeManager, recipeType);
        if (!(rawRecipes instanceof Iterable<?> recipes)) {
            details.add(category + "：当前环境无法读取");
            return;
        }

        int count = 0;
        for (Object recipeHolder : recipes) {
            count++;
            if (count > 12) continue;
            Class<?> holderClass = Class.forName("net.minecraft.world.item.crafting.RecipeHolder");
            Object id = holderClass.getMethod("id").invoke(recipeHolder);
            Object recipe = holderClass.getMethod("value").invoke(recipeHolder);
            details.add(category + " " + id + "：" + describeRecipe(recipe, kind));
        }
        details.add(category + "总数：" + count + (count > 12 ? "（仅展示前 12 项）" : ""));
    }

    private static String describeRecipe(Object recipe, String kind)
            throws ReflectiveOperationException {
        if ("fill".equals(kind)) {
            Object input = invoke(recipe, "input");
            Object returned = invoke(recipe, "returned");
            Object fluid = invoke(recipe, "result");
            return "输入 " + describeIngredient(input) + " → 返回 " +
                    describeItem(returned) + "；注入 " + describeFluid(fluid);
        }
        if ("empty".equals(kind)) {
            Object input = invoke(recipe, "input");
            Object result = invoke(recipe, "result");
            Object fluid = invoke(recipe, "fluid");
            return "输入 " + describeIngredient(input) + " + " +
                    describeFluid(fluid) + " → " + describeItem(result);
        }
        if ("brew".equals(kind)) {
            Object fluidIn = invoke(recipe, "fluidIn");
            Object reagent = invoke(recipe, "reagent");
            Object results = invoke(recipe, "results");
            Object byproduct = invoke(recipe, "byproduct");
            StringBuilder summary = new StringBuilder("基底 ")
                    .append(describeFluid(fluidIn)).append(" + 试剂 ")
                    .append(describeIngredient(reagent)).append(" → 流体产物 ");
            if (results instanceof Iterable<?> fluids) {
                List<String> rendered = new ArrayList<>();
                for (Object fluid : fluids) rendered.add(describeFluid(fluid));
                summary.append(rendered.isEmpty() ? "无" : String.join("、", rendered));
            } else {
                summary.append("未知");
            }
            if (byproduct instanceof java.util.Optional<?> optional && optional.isPresent()) {
                summary.append("；副产物 ").append(describeItem(optional.get()));
            }
            return summary.toString();
        }
        return "不支持的配方类别";
    }

    private static Object invoke(Object target, String method)
            throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }

    private static String describeIngredient(Object ingredient)
            throws ReflectiveOperationException {
        Object rawItems = invoke(ingredient, "getItems");
        if (!(rawItems instanceof ItemStack[] items) || items.length == 0) return "无/未知";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < Math.min(items.length, 5); i++) {
            names.add(items[i].getHoverName().getString());
        }
        String suffix = items.length > names.size() ? " 等" : "";
        return String.join(" / ", names) + suffix;
    }

    private static String describeItem(Object value) {
        if (!(value instanceof ItemStack stack) || stack.isEmpty()) return "无";
        return stack.getHoverName().getString() + " ×" + stack.getCount();
    }

    private static String describeFluid(Object value)
            throws ReflectiveOperationException {
        Method getAmount = value.getClass().getMethod("getAmount");
        Method getFluid = value.getClass().getMethod("getFluid");
        int amount = ((Number) getAmount.invoke(value)).intValue();
        Fluid fluid = (Fluid) getFluid.invoke(value);
        return BuiltInRegistries.FLUID.getKey(fluid) + " · " + amount + " mB";
    }
}
