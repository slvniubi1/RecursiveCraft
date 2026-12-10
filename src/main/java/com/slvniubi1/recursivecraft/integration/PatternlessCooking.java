package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Patternless execution adapter for vanilla furnace-family recipes.
 *
 * <p>This converts network ingredients directly into recipe outputs. It does not
 * simulate a physical furnace, consume fuel, or run machine animations.</p>
 */
final class PatternlessCooking {
    private static final long MAX_CRAFTS = 4096;

    private PatternlessCooking() {}

    static AutocraftPreview preview(Network network, ServerLevel level, Item target, long amount) {
        long current = stored(network, target);
        if (current >= Math.max(1, amount)) {
            return AutocraftPreview.of(AutocraftPreview.Type.SUCCESS, List.of(), current);
        }
        Plan plan = findPlan(network, level, target);
        if (plan == null) return AutocraftPreview.error("没有样板，也没有匹配的原版工作台、熔炉类、营火或切石机配方");
        long crafts = ceilDiv(Math.max(0, amount - current), plan.output.getCount());
        List<AutocraftPreview.Entry> entries = List.of(new AutocraftPreview.Entry(
                new ItemStack(plan.input).getHoverName().getString(),
                plan.available, Math.max(0, crafts - plan.available), crafts));
        long supportedCrafts = Math.min(MAX_CRAFTS, plan.maxCrafts);
        return AutocraftPreview.of(crafts <= MAX_CRAFTS && crafts <= plan.maxCrafts
                ? AutocraftPreview.Type.SUCCESS : AutocraftPreview.Type.MISSING,
                entries, safeAdd(current, safeMultiply(supportedCrafts, plan.output.getCount())));
    }

    static AutocraftResult submit(Network network, ServerLevel level, Item target,
                                  long amount, Actor actor) {
        if (stored(network, target) >= Math.max(1, amount)) {
            return AutocraftResult.of(AutocraftResult.Status.ALREADY_RUNNING, 0, 0);
        }
        Plan plan = findPlan(network, level, target);
        if (plan == null) return AutocraftResult.error("没有匹配的原版单输入配方");
        long crafts = ceilDiv(Math.max(0, amount - plan.current), plan.output.getCount());
        if (crafts <= 0) return AutocraftResult.of(AutocraftResult.Status.ALREADY_RUNNING, 0, 0);
        if (crafts > MAX_CRAFTS || crafts > plan.maxCrafts) {
            return AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0);
        }

        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return AutocraftResult.of(AutocraftResult.Status.NO_COMPONENT, 0, 0);
        long inputCount = crafts;
        long outputCount = crafts * (long) plan.output.getCount();
        ItemResource in = new ItemResource(plan.input);
        ItemResource out = new ItemResource(target);

        if (storage.insert(out, outputCount, Action.SIMULATE, actor) != outputCount) {
            return AutocraftResult.error("网络存储空间不足，未消耗材料");
        }
        long extracted = storage.extract(in, inputCount, Action.EXECUTE, actor);
        if (extracted != inputCount) {
            boolean restored = extracted == 0
                    || storage.insert(in, extracted, Action.EXECUTE, actor) == extracted;
            if (!restored) {
                return AutocraftResult.error("材料提取不完整，且回滚未能全部完成；请检查网络库存");
            }
            return AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0);
        }

        long inserted = storage.insert(out, outputCount, Action.EXECUTE, actor);
        if (inserted != outputCount) {
            boolean outputRemoved = inserted == 0
                    || storage.extract(out, inserted, Action.EXECUTE, actor) == inserted;
            if (!outputRemoved) {
                return AutocraftResult.error("产物写入失败且部分产物无法撤回；为避免重复物品，未恢复材料，请检查网络库存");
            }
            long restored = storage.insert(in, extracted, Action.EXECUTE, actor);
            if (restored != extracted) {
                return AutocraftResult.error("产物写入失败，材料回滚不完整；请检查网络库存");
            }
            return AutocraftResult.error("产物写入失败，材料已回滚");
        }
        return AutocraftResult.of(AutocraftResult.Status.SUBMITTED, 0, 0);
    }

    private record Plan(Item input, ItemStack output, long current, long available, long maxCrafts) {}

    private static Plan findPlan(Network network, ServerLevel level, Item target) {
        if (network == null || level == null || target == null) return null;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return null;
        Map<Item, Long> stock = new HashMap<>();
        for (ResourceAmount amount : storage.getAll()) {
            if (amount.resource() instanceof ItemResource resource && amount.amount() > 0) {
                stock.merge(resource.item(), amount.amount(), PatternlessCooking::safeAdd);
            }
        }
        long current = stock.getOrDefault(target, 0L);
        Plan best = null;
        best = better(best, find(level, target, stock, current, RecipeType.SMELTING));
        best = better(best, find(level, target, stock, current, RecipeType.BLASTING));
        best = better(best, find(level, target, stock, current, RecipeType.SMOKING));
        best = better(best, find(level, target, stock, current, RecipeType.CAMPFIRE_COOKING));
        best = better(best, find(level, target, stock, current, RecipeType.STONECUTTING));
        return best;
    }

    private static <T extends Recipe<SingleRecipeInput>> Plan find(
            ServerLevel level, Item target, Map<Item, Long> stock, long current, RecipeType<T> type) {
        Plan best = null;
        for (RecipeHolder<T> holder : level.getRecipeManager().getAllRecipesFor(type)) {
            T recipe = holder.value();
            ItemStack result = recipe.getResultItem(level.registryAccess());
            if (result.isEmpty() || result.getItem() != target) continue;
            List<Ingredient> ingredients = recipe.getIngredients();
            if (ingredients.isEmpty()) continue;
            Ingredient ingredient = ingredients.get(0);
            for (ItemStack candidate : ingredient.getItems()) {
                if (!PatternlessItemSupport.isRepresentableByItemResource(candidate)) continue;
                long available = stock.getOrDefault(candidate.getItem(), 0L);
                if (available <= 0) continue;
                SingleRecipeInput input = new SingleRecipeInput(new ItemStack(candidate.getItem()));
                if (!recipe.matches(input, level)) continue;
                ItemStack assembled = recipe.assemble(input, level.registryAccess());
                if (assembled.isEmpty() || assembled.getItem() != target) continue;
                Plan candidatePlan = new Plan(candidate.getItem(), assembled.copy(),
                        current, available, available);
                best = better(best, candidatePlan);
            }
        }
        return best;
    }

    /** Prefer the recipe variant with the greatest producible output; ties keep registry order. */
    private static Plan better(Plan best, Plan candidate) {
        if (candidate == null) return best;
        if (best == null) return candidate;
        long candidateOutput = safeMultiply(candidate.maxCrafts, candidate.output.getCount());
        long bestOutput = safeMultiply(best.maxCrafts, best.output.getCount());
        return candidateOutput > bestOutput ? candidate : best;
    }

    private static long safeMultiply(long a, long b) {
        if (a <= 0 || b <= 0) return 0;
        return a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }

    private static long stored(Network network, Item target) {
        if (network == null || target == null) return 0;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        return storage == null ? 0 : storage.get(new ItemResource(target));
    }

    private static long ceilDiv(long value, long divisor) {
        return value <= 0 ? 0 : 1 + (value - 1) / divisor;
    }

    private static long safeAdd(long a, long b) {
        return b > 0 && a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }
}
