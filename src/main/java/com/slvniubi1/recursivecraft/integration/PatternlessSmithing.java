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
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Network-side smithing recipe adapter; no physical smithing table is simulated. */
final class PatternlessSmithing {
    private static final long MAX_CRAFTS = 4096;

    private PatternlessSmithing() {}

    static AutocraftPreview preview(Network network, ServerLevel level, Item target, long amount) {
        long current = stored(network, target);
        if (current >= Math.max(1, amount)) {
            return AutocraftPreview.of(AutocraftPreview.Type.SUCCESS, List.of(), current);
        }
        Plan plan = findPlan(network, level, target);
        if (plan == null) return AutocraftPreview.error("没有匹配的原版锻造台配方");
        long crafts = ceilDiv(Math.max(0, amount - current), plan.output.getCount());
        Map<Item, Long> requiredPerCraft = new HashMap<>();
        for (Item item : plan.inputs) requiredPerCraft.merge(item, 1L, PatternlessSmithing::safeAdd);
        List<AutocraftPreview.Entry> entries = new ArrayList<>();
        for (Map.Entry<Item, Long> requirement : requiredPerCraft.entrySet()) {
            Item item = requirement.getKey();
            long required = safeMultiply(crafts, requirement.getValue());
            long available = plan.stock.getOrDefault(item, 0L);
            entries.add(new AutocraftPreview.Entry(
                    new ItemStack(item).getHoverName().getString(),
                    available, Math.max(0, required - available), required));
        }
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
        if (plan == null) return AutocraftResult.error("没有匹配的原版锻造台配方");
        long crafts = ceilDiv(Math.max(0, amount - plan.current), plan.output.getCount());
        if (crafts <= 0) return AutocraftResult.of(AutocraftResult.Status.ALREADY_RUNNING, 0, 0);
        if (crafts > MAX_CRAFTS || crafts > plan.maxCrafts) {
            return AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0);
        }

        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return AutocraftResult.of(AutocraftResult.Status.NO_COMPONENT, 0, 0);
        long outputCount = crafts * (long) plan.output.getCount();
        ItemResource output = new ItemResource(target);
        if (storage.insert(output, outputCount, Action.SIMULATE, actor) != outputCount) {
            return AutocraftResult.error("网络存储空间不足，未消耗材料");
        }

        Map<Item, Long> extracted = new HashMap<>();
        for (Item input : plan.inputs) {
            ItemResource resource = new ItemResource(input);
            long count = storage.extract(resource, crafts, Action.EXECUTE, actor);
            if (count != crafts) {
                if (count > 0) extracted.merge(input, count, PatternlessSmithing::safeAdd);
                boolean restored = restore(storage, extracted, actor);
                return restored
                        ? AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0)
                        : AutocraftResult.error("材料提取不完整，回滚未能全部完成；请检查网络库存");
            }
            extracted.merge(input, count, PatternlessSmithing::safeAdd);
        }

        long inserted = storage.insert(output, outputCount, Action.EXECUTE, actor);
        if (inserted != outputCount) {
            boolean outputRemoved = inserted == 0
                    || storage.extract(output, inserted, Action.EXECUTE, actor) == inserted;
            if (!outputRemoved) {
                return AutocraftResult.error("产物写入失败且部分产物无法撤回；为避免重复物品，未恢复材料，请检查网络库存");
            }
            return restore(storage, extracted, actor)
                    ? AutocraftResult.error("产物写入失败，材料已回滚")
                    : AutocraftResult.error("产物写入失败，材料回滚不完整；请检查网络库存");
        }
        return AutocraftResult.of(AutocraftResult.Status.SUBMITTED, 0, 0);
    }

    private record Plan(List<Item> inputs, ItemStack output, long current,
                        long maxCrafts, Map<Item, Long> stock) {}

    private static Plan findPlan(Network network, ServerLevel level, Item target) {
        if (network == null || level == null || target == null) return null;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return null;
        Map<Item, Long> stock = new HashMap<>();
        for (ResourceAmount amount : storage.getAll()) {
            if (amount.resource() instanceof ItemResource resource && amount.amount() > 0) {
                stock.merge(resource.item(), amount.amount(), PatternlessSmithing::safeAdd);
            }
        }
        long current = stock.getOrDefault(target, 0L);
        Plan best = null;
        for (RecipeHolder<SmithingRecipe> holder :
                level.getRecipeManager().getAllRecipesFor(RecipeType.SMITHING)) {
            SmithingRecipe recipe = holder.value();
            List<Ingredient> ingredients = recipe.getIngredients();
            if (ingredients.size() != 3) continue;
            ItemStack[] selected = new ItemStack[3];
            Plan found = choose(level, target, recipe, ingredients, stock, current,
                    selected, 0);
            best = better(best, found);
        }
        return best;
    }

    private static Plan choose(ServerLevel level, Item target,
                               SmithingRecipe recipe, List<Ingredient> ingredients,
                               Map<Item, Long> stock, long current,
                               ItemStack[] selected, int slot) {
        if (slot == 3) {
            SmithingRecipeInput input = new SmithingRecipeInput(
                    selected[0].copy(), selected[1].copy(), selected[2].copy());
            if (!recipe.matches(input, level)) return null;
            ItemStack output = recipe.assemble(input, level.registryAccess());
            if (output.isEmpty() || output.getItem() != target) return null;
            List<Item> items = List.of(selected[0].getItem(), selected[1].getItem(), selected[2].getItem());
            Map<Item, Long> needed = new HashMap<>();
            for (Item item : items) needed.merge(item, 1L, PatternlessSmithing::safeAdd);
            long max = Long.MAX_VALUE;
            for (Map.Entry<Item, Long> entry : needed.entrySet()) {
                max = Math.min(max, stock.getOrDefault(entry.getKey(), 0L) / entry.getValue());
            }
            if (max <= 0) return null;
            return new Plan(items, output.copy(), current, max, Map.copyOf(stock));
        }
        Plan best = null;
        for (ItemStack candidate : ingredients.get(slot).getItems()) {
            if (!PatternlessItemSupport.isRepresentableByItemResource(candidate)) continue;
            Item candidateItem = candidate.getItem();
            // Keep recipe candidates even when the current stock cannot satisfy
            // one craft. Preview still needs the matched recipe's full ingredient
            // requirements so it can report the exact missing amount instead of
            // falling through to a generic "no matching recipe" error.
            selected[slot] = new ItemStack(candidateItem);
            Plan found = choose(level, target, recipe, ingredients, stock,
                    current, selected, slot + 1);
            best = better(best, found);
        }
        selected[slot] = null;
        return best;
    }

    /** Prefer the combination that can satisfy the largest number of crafts. */
    private static Plan better(Plan best, Plan candidate) {
        if (candidate == null) return best;
        if (best == null || candidate.maxCrafts > best.maxCrafts) return candidate;
        return best;
    }

    /**
     * Restore every extracted input even if one resource cannot be fully restored.
     * Returning early would strand the remaining inputs outside the network.
     */
    private static boolean restore(StorageNetworkComponent storage, Map<Item, Long> extracted, Actor actor) {
        boolean complete = true;
        for (Map.Entry<Item, Long> entry : extracted.entrySet()) {
            long restored = storage.insert(new ItemResource(entry.getKey()), entry.getValue(),
                    Action.EXECUTE, actor);
            if (restored != entry.getValue()) complete = false;
        }
        return complete;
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

    private static long safeMultiply(long a, long b) {
        if (a <= 0 || b <= 0) return 0;
        return a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }
}
