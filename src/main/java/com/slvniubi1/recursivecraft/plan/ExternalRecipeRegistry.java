package com.slvniubi1.recursivecraft.plan;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 可选的模组配方桥（0.40）。
 *
 * <p>原版配方由 {@link CraftPlanner} 自己识别；模组配方在这里通过多个小适配器
 * 转成统一的 {@link RecipeStep}。所有适配器都用反射实现，模组未安装时不会注册
 * 对应适配器，也不会加载第三方类。</p>
 */
public final class ExternalRecipeRegistry {

    @FunctionalInterface
    public interface Adapter {
        List<RecipeStep> adapt(RecipeHolder<?> holder, HolderLookup.Provider registries);
    }

    private static final List<Adapter> ADAPTERS = new CopyOnWriteArrayList<>();
    private static final Set<String> REPORTED_ERRORS = ConcurrentHashMap.newKeySet();
    private static final int MAX_STEPS_PER_RECIPE = 16;

    private ExternalRecipeRegistry() {}

    public static void register(Adapter adapter) {
        if (adapter == null) throw new IllegalArgumentException("adapter");
        ADAPTERS.add(adapter);
    }

    public static int adapterCount() {
        return ADAPTERS.size();
    }

    /** 依次询问适配器；异常和非法步骤只跳过当前配方。 */
    public static List<RecipeStep> adaptAll(RecipeHolder<?> holder, HolderLookup.Provider registries) {
        if (ADAPTERS.isEmpty()) return List.of();
        List<RecipeStep> out = new ArrayList<>();
        for (Adapter adapter : ADAPTERS) {
            try {
                List<RecipeStep> steps = adapter.adapt(holder, registries);
                if (steps == null) continue;
                for (RecipeStep step : steps) {
                    if (out.size() >= MAX_STEPS_PER_RECIPE) return List.copyOf(out);
                    if (isValid(step)) out.add(step);
                }
            } catch (Throwable error) {
                String key = adapter.getClass().getName() + ":" + error.getClass().getName();
                if (REPORTED_ERRORS.add(key)) {
                    System.err.println("[RCC] external recipe adapter failed: " + key
                            + " (" + error.getMessage() + ")");
                }
            }
        }
        return List.copyOf(out);
    }

    public static boolean isValid(RecipeStep step) {
        if (step == null || step.id() == null || step.id().isBlank()) return false;
        ItemStack result = step.result();
        if (result == null || result.isEmpty() || result.getCount() < 1
                || result.getCount() > 99_999) return false;
        List<Ingredient> inputs = step.inputs();
        if (inputs == null || inputs.isEmpty() || inputs.size() > 64) return false;
        boolean anyInput = false;
        for (Ingredient ingredient : inputs) {
            if (ingredient == null) return false;
            if (ingredient.isEmpty()) continue; // shaped recipes legitimately have empty slots
            if (ingredient.getItems().length > 64) return false;
            anyInput = true;
        }
        if (!anyInput) return false;
        return step.station() != null && !step.station().isBlank();
    }

    /** 无头环境的最小自检，不依赖任何模组。 */
    public static boolean selfTest() {
        if (isValid(null)) return false;
        if (isValid(new RecipeStep("", new ItemStack(net.minecraft.world.item.Items.STONE),
                List.of(Ingredient.of(net.minecraft.world.item.Items.DIRT)), "test"))) return false;
        if (!isValid(new RecipeStep("recursivecraft:selftest_external",
                new ItemStack(net.minecraft.world.item.Items.STONE),
                List.of(Ingredient.of(net.minecraft.world.item.Items.DIRT)), "test"))) return false;
        return adapterCount() >= 0;
    }
}
