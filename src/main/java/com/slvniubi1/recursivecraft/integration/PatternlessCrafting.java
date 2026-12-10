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
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Executes vanilla crafting recipes directly against an RS network without requiring
 * an RS pattern. Machine recipes are intentionally handled by dedicated machine
 * execution adapters instead of being silently treated as crafting-table recipes.
 */
public final class PatternlessCrafting {
    private static final long MAX_CRAFTS_PER_REQUEST = 4096;

    private record Plan(RecipeHolder<CraftingRecipe> recipe, CraftingInput input,
                        ItemStack output, Map<Item, Long> ingredients,
                        Map<Item, Long> remainders, Map<Item, Long> stock,
                        long current, long maxCrafts) {}

    private PatternlessCrafting() {}

    static AutocraftPreview preview(Network network, ServerLevel level, Item target, long amount) {
        long current = storedCount(network, target);
        long requested = Math.max(1, amount);
        if (current >= requested) {
            return AutocraftPreview.of(AutocraftPreview.Type.SUCCESS, List.of(), current);
        }
        Plan plan = findPlan(network, level, target);
        if (plan == null) {
            return AutocraftPreview.error("没有样板，也没有匹配的原版工作台配方");
        }
        long deficit = Math.max(0, requested - plan.current());
        long perCraft = Math.max(1, plan.output().getCount());
        long crafts = ceilDiv(deficit, perCraft);
        long supportedCrafts = Math.min(MAX_CRAFTS_PER_REQUEST, plan.maxCrafts());
        long maxAmount = saturatingAdd(plan.current(),
                saturatingMultiply(supportedCrafts, perCraft));
        List<AutocraftPreview.Entry> entries = new ArrayList<>();
        boolean enough = crafts <= MAX_CRAFTS_PER_REQUEST && crafts <= plan.maxCrafts();
        for (Map.Entry<Item, Long> entry : plan.ingredients().entrySet()) {
            long required = saturatingMultiply(entry.getValue(), crafts);
            long available = plan.stock().getOrDefault(entry.getKey(), 0L);
            entries.add(new AutocraftPreview.Entry(
                    new ItemStack(entry.getKey()).getHoverName().getString(),
                    available, Math.max(0, required - available), required));
        }
        return AutocraftPreview.of(enough ? AutocraftPreview.Type.SUCCESS
                : AutocraftPreview.Type.MISSING, entries, maxAmount);
    }

    static AutocraftResult submit(Network network, ServerLevel level, Item target,
                                  long amount, Actor actor) {
        if (storedCount(network, target) >= Math.max(1, amount)) {
            return AutocraftResult.of(AutocraftResult.Status.ALREADY_RUNNING, 0, 0);
        }
        Plan plan = findPlan(network, level, target);
        if (plan == null) {
            return AutocraftResult.error("没有样板，也没有匹配的原版工作台配方");
        }
        long deficit = Math.max(0, amount - plan.current());
        if (deficit == 0) {
            return AutocraftResult.of(AutocraftResult.Status.ALREADY_RUNNING, 0, 0);
        }
        long crafts = ceilDiv(deficit, Math.max(1, plan.output().getCount()));
        if (crafts > MAX_CRAFTS_PER_REQUEST || crafts > plan.maxCrafts()) {
            return AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0);
        }

        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return AutocraftResult.of(AutocraftResult.Status.NO_COMPONENT, 0, 0);

        Map<Item, Long> consumed = scaled(plan.ingredients(), crafts);
        Map<Item, Long> returned = scaled(plan.remainders(), crafts);
        long outputCount = saturatingMultiply(plan.output().getCount(), crafts);
        ItemResource outputResource = new ItemResource(target);

        // Simulate output insertion before extracting anything from the network.
        if (storage.insert(outputResource, outputCount, Action.SIMULATE, actor) != outputCount) {
            return AutocraftResult.error("网络存储空间不足，未消耗材料");
        }
        for (Map.Entry<Item, Long> entry : returned.entrySet()) {
            if (storage.insert(new ItemResource(entry.getKey()), entry.getValue(),
                    Action.SIMULATE, actor) != entry.getValue()) {
                return AutocraftResult.error("容器返还物无法全部放回网络，未消耗材料");
            }
        }

        Map<Item, Long> extracted = new HashMap<>();
        for (Map.Entry<Item, Long> entry : consumed.entrySet()) {
            long count = storage.extract(new ItemResource(entry.getKey()),
                    entry.getValue(), Action.EXECUTE, actor);
            if (count != entry.getValue()) {
                boolean currentRestored = count == 0 || storage.insert(
                        new ItemResource(entry.getKey()), count, Action.EXECUTE, actor) == count;
                boolean previousRestored = rollbackInputs(storage, extracted, actor);
                if (!currentRestored || !previousRestored) {
                    return AutocraftResult.error("材料提取不完整，回滚未能全部完成；请检查网络库存");
                }
                return AutocraftResult.of(AutocraftResult.Status.MISSING_RESOURCES, 0, 0);
            }
            extracted.put(entry.getKey(), count);
        }

        long insertedOutput = storage.insert(outputResource, outputCount, Action.EXECUTE, actor);
        if (insertedOutput != outputCount) {
            boolean outputRemoved = insertedOutput == 0
                    || storage.extract(outputResource, insertedOutput, Action.EXECUTE, actor) == insertedOutput;
            if (!outputRemoved) {
                return AutocraftResult.error("产物写入失败且部分产物无法撤回；为避免重复物品，未恢复材料，请检查网络库存");
            }
            boolean inputsRestored = rollbackInputs(storage, extracted, actor);
            return AutocraftResult.error(inputsRestored
                    ? "产物写入失败，材料已回滚"
                    : "产物写入失败，材料回滚不完整；请检查网络库存");
        }

        Map<Item, Long> insertedRemainders = new HashMap<>();
        for (Map.Entry<Item, Long> entry : returned.entrySet()) {
            long inserted = storage.insert(new ItemResource(entry.getKey()),
                    entry.getValue(), Action.EXECUTE, actor);
            if (inserted != entry.getValue()) {
                boolean rollbackComplete = true;
                for (Map.Entry<Item, Long> done : insertedRemainders.entrySet()) {
                    long removed = storage.extract(new ItemResource(done.getKey()), done.getValue(),
                            Action.EXECUTE, actor);
                    if (removed != done.getValue()) rollbackComplete = false;
                }
                if (inserted > 0 && storage.extract(new ItemResource(entry.getKey()),
                        inserted, Action.EXECUTE, actor) != inserted) rollbackComplete = false;
                if (storage.extract(outputResource, outputCount, Action.EXECUTE, actor) != outputCount) {
                    rollbackComplete = false;
                }
                if (!rollbackComplete) {
                    return AutocraftResult.error("返还物写入失败且部分产物无法撤回；为避免重复物品，未恢复材料，请检查网络库存");
                }
                boolean inputsRestored = rollbackInputs(storage, extracted, actor);
                return AutocraftResult.error(inputsRestored
                        ? "容器返还物写入失败，材料已回滚"
                        : "容器返还物写入失败，材料回滚不完整；请检查网络库存");
            }
            insertedRemainders.put(entry.getKey(), inserted);
        }
        return AutocraftResult.of(AutocraftResult.Status.SUBMITTED, 0, 0);
    }

    /** Read the requested output count without requiring a recipe when stock already satisfies it. */
    private static long storedCount(Network network, Item target) {
        if (network == null || target == null) return 0;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        return storage == null ? 0 : storage.get(new ItemResource(target));
    }

    private static Plan findPlan(Network network, ServerLevel level, Item target) {
        if (network == null || level == null || target == null) return null;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return null;

        Map<Item, Long> stock = new HashMap<>();
        for (ResourceAmount amount : storage.getAll()) {
            if (amount.resource() instanceof ItemResource resource && amount.amount() > 0) {
                stock.merge(resource.item(), amount.amount(), PatternlessCrafting::saturatingAdd);
            }
        }
        long current = stock.getOrDefault(target, 0L);

        Plan best = null;
        for (RecipeHolder<CraftingRecipe> holder :
                level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            CraftingRecipe recipe = holder.value();
            ItemStack result = recipe.getResultItem(level.registryAccess());
            if (result.isEmpty() || result.getItem() != target) continue;

            List<Ingredient> ingredients = recipe.getIngredients();
            if (ingredients.isEmpty() || ingredients.size() > 9) continue;

            // Shaped recipes must be evaluated with their real dimensions. Supplying
            // a synthetic 3x3 input can make ingredient positions drift away from
            // the recipe's declared pattern (especially for 1xN / Nx1 recipes).
            int width = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : 3;
            int height = recipe instanceof ShapedRecipe shaped ? shaped.getHeight() : 3;
            if (width < 1 || height < 1 || width > 3 || height > 3
                    || (long) width * height != ingredients.size() && recipe instanceof ShapedRecipe) {
                continue;
            }

            int slotCount = recipe instanceof ShapedRecipe ? width * height : 9;
            ItemStack[] slots = new ItemStack[slotCount];
            Arrays.fill(slots, ItemStack.EMPTY);
            Map<Item, Long> costs = new HashMap<>();
            Map<Item, Long> used = new HashMap<>();
            List<Ingredient> assignmentIngredients;
            if (recipe instanceof ShapedRecipe) {
                assignmentIngredients = ingredients;
            } else {
                assignmentIngredients = ingredients.stream()
                        .filter(ingredient -> !ingredient.isEmpty()).toList();
            }
            List<IngredientOption> assignmentOrder = ingredientOrder(assignmentIngredients, stock, false);
            Map<Item, Integer> candidateIndexes = new HashMap<>();
            for (IngredientOption option : assignmentOrder) {
                for (Item candidate : option.candidates()) {
                    candidateIndexes.computeIfAbsent(candidate, ignored -> candidateIndexes.size());
                }
            }
            long[] usedCounts = new long[candidateIndexes.size()];
            Set<AssignmentState> failedStates = new HashSet<>();
            boolean assigned = assignIngredients(assignmentOrder, 0, slots, stock, used, costs,
                    candidateIndexes, usedCounts, failedStates);
            if (!assigned) {
                // The stock-constrained pass is best for execution planning. If it
                // cannot assign every slot, retry without inventory limits so a
                // valid recipe still produces a MISSING preview with exact inputs.
                Arrays.fill(slots, ItemStack.EMPTY);
                used.clear();
                costs.clear();
                List<IngredientOption> previewOrder = ingredientOrder(
                        assignmentIngredients, stock, true);
                if (!assignIngredientsForPreview(previewOrder, 0, slots, costs)) continue;
            }

            CraftingInput input = CraftingInput.of(width, height, Arrays.asList(slots));
            if (!recipe.matches(input, level)) continue;
            ItemStack assembled = recipe.assemble(input, level.registryAccess());
            if (assembled.isEmpty() || assembled.getItem() != target) continue;

            Map<Item, Long> remainders = new HashMap<>();
            List<ItemStack> remainingItems = recipe.getRemainingItems(input);
            for (ItemStack remainder : remainingItems) {
                if (remainder != null && !remainder.isEmpty()) {
                    remainders.merge(remainder.getItem(), (long) remainder.getCount(),
                            PatternlessCrafting::saturatingAdd);
                }
            }
            if (costs.isEmpty() || costs.values().stream().anyMatch(cost -> cost <= 0)) {
                continue;
            }
            long maxCrafts = Long.MAX_VALUE;
            for (Map.Entry<Item, Long> cost : costs.entrySet()) {
                maxCrafts = Math.min(maxCrafts,
                        stock.getOrDefault(cost.getKey(), 0L) / cost.getValue());
            }
            // Keep zero-capacity plans: preview uses them to report missing
            // base materials instead of misclassifying a known recipe as absent.
            Plan candidate = new Plan(holder, input, assembled.copy(), Map.copyOf(costs),
                    Map.copyOf(remainders), Map.copyOf(stock), current, maxCrafts);
            best = better(best, candidate);
        }
        return best;
    }

    /** Prefer the recipe that can produce the greatest amount from current stock. */
    private static Plan better(Plan best, Plan candidate) {
        if (candidate == null) return best;
        if (best == null) return candidate;
        long candidateOutput = saturatingMultiply(candidate.maxCrafts(), candidate.output().getCount());
        long bestOutput = saturatingMultiply(best.maxCrafts(), best.output().getCount());
        return candidateOutput > bestOutput ? candidate : best;
    }

    /** A precomputed ingredient choice list keeps sorting and backtracking cheap. */
    private record IngredientOption(int slot, boolean empty, List<Item> candidates) {}

    /**
     * Enumerate each ingredient's available item choices exactly once, then assign
     * the most restrictive ingredients first. Empty shaped slots remain in their
     * original positions and are processed last.
     */
    private static List<IngredientOption> ingredientOrder(List<Ingredient> ingredients,
                                                           Map<Item, Long> stock,
                                                           boolean includeUnavailable) {
        List<IngredientOption> order = new ArrayList<>(ingredients.size());
        for (int slot = 0; slot < ingredients.size(); slot++) {
            Ingredient ingredient = ingredients.get(slot);
            if (ingredient.isEmpty()) {
                order.add(new IngredientOption(slot, true, List.of()));
                continue;
            }
            List<Item> rawCandidates = Arrays.stream(ingredient.getItems())
                    .filter(PatternlessItemSupport::isRepresentableByItemResource)
                    .map(ItemStack::getItem)
                    .toList();
            List<Item> candidates = includeUnavailable
                    ? previewCandidates(rawCandidates, stock)
                    : preferredCandidates(rawCandidates, stock);
            order.add(new IngredientOption(slot, false, candidates));
        }
        // Prefer ingredients with fewer choices; when tied, expand the one whose
        // available alternatives have the least combined stock first.
        order.sort(Comparator.comparingInt((IngredientOption option) ->
                        option.empty() ? Integer.MAX_VALUE : option.candidates().size())
                .thenComparingLong(option -> option.empty()
                        ? Long.MAX_VALUE : candidateCapacity(option.candidates(), stock)));
        return order;
    }

    private static long candidateCapacity(List<Item> candidates, Map<Item, Long> stock) {
        long capacity = 0;
        for (Item candidate : candidates) {
            long available = Math.max(0, stock.getOrDefault(candidate, 0L));
            capacity = available > Long.MAX_VALUE - capacity
                    ? Long.MAX_VALUE : capacity + available;
        }
        return capacity;
    }

    /** Candidate preference keeps abundant alternatives available for flexible slots. */
    private static List<Item> preferredCandidates(List<Item> candidates, Map<Item, Long> stock) {
        return candidates.stream()
                .distinct()
                .filter(item -> stock.getOrDefault(item, 0L) > 0)
                .sorted(Comparator.comparingLong((Item item) ->
                        stock.getOrDefault(item, 0L)).reversed())
                .toList();
    }

    /** Keep every valid recipe alternative for a missing-material preview. */
    private static List<Item> previewCandidates(List<Item> candidates, Map<Item, Long> stock) {
        return candidates.stream()
                .distinct()
                .sorted(Comparator.comparingLong((Item item) ->
                        stock.getOrDefault(item, 0L)).reversed())
                .toList();
    }

    /**
     * Assign recipe ingredients without inventory constraints. This is only a
     * fallback for read-only preview; submit still requires a stock-valid plan.
     */
    private static boolean assignIngredientsForPreview(List<IngredientOption> order,
                                                        int index,
                                                        ItemStack[] slots,
                                                        Map<Item, Long> costs) {
        if (index >= order.size()) return true;
        IngredientOption option = order.get(index);
        if (option.empty()) {
            return assignIngredientsForPreview(order, index + 1, slots, costs);
        }
        for (Item candidate : option.candidates()) {
            slots[option.slot()] = new ItemStack(candidate);
            costs.merge(candidate, 1L, PatternlessCrafting::saturatingAdd);
            if (assignIngredientsForPreview(order, index + 1, slots, costs)) return true;
            decrement(costs, candidate);
            slots[option.slot()] = ItemStack.EMPTY;
        }
        return false;
    }

    /**
     * Immutable memoization key over the recipe's pre-indexed candidate items.
     * The usage vector is cloned once; no map copy, item-array allocation or sort
     * is needed at each recursive node.
     */
    private static final class AssignmentState {
        private final int index;
        private final long[] usedCounts;
        private final int hashCode;

        private AssignmentState(int index, long[] usedCounts) {
            this.index = index;
            this.usedCounts = usedCounts.clone();
            this.hashCode = 31 * index + Arrays.hashCode(this.usedCounts);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof AssignmentState state)) return false;
            return index == state.index && Arrays.equals(usedCounts, state.usedCounts);
        }

        @Override
        public int hashCode() {
            return hashCode;
        }
    }

    private static boolean assignIngredients(List<IngredientOption> order, int index,
                                              ItemStack[] slots, Map<Item, Long> stock,
                                              Map<Item, Long> used, Map<Item, Long> costs,
                                              Map<Item, Integer> candidateIndexes,
                                              long[] usedCounts,
                                              Set<AssignmentState> failedStates) {
        if (index >= order.size()) return true;
        AssignmentState state = new AssignmentState(index, usedCounts);
        if (failedStates.contains(state)) return false;

        IngredientOption option = order.get(index);
        if (option.empty()) {
            boolean assigned = assignIngredients(order, index + 1, slots, stock,
                    used, costs, candidateIndexes, usedCounts, failedStates);
            if (!assigned) failedStates.add(state);
            return assigned;
        }
        // Fail immediately when this ingredient has no item currently in stock.
        if (option.candidates().isEmpty()) {
            failedStates.add(state);
            return false;
        }

        for (Item candidate : option.candidates()) {
            long available = stock.getOrDefault(candidate, 0L)
                    - used.getOrDefault(candidate, 0L);
            if (available <= 0) continue;

            slots[option.slot()] = new ItemStack(candidate);
            used.merge(candidate, 1L, PatternlessCrafting::saturatingAdd);
            int candidateIndex = candidateIndexes.get(candidate);
            usedCounts[candidateIndex]++;
            costs.merge(candidate, 1L, PatternlessCrafting::saturatingAdd);
            // Forward-check the remaining slots before creating another memoization
            // snapshot or descending into the recursive search.
            if (remainingIngredientsFeasible(order, index + 1, stock, used)
                    && assignIngredients(order, index + 1, slots, stock, used, costs,
                    candidateIndexes, usedCounts, failedStates)) {
                return true;
            }

            slots[option.slot()] = ItemStack.EMPTY;
            decrement(used, candidate);
            usedCounts[candidateIndex]--;
            decrement(costs, candidate);
        }
        failedStates.add(state);
        return false;
    }

    /**
     * Prune branches that have already exhausted every choice for a remaining
     * ingredient. If several remaining ingredients have become single-choice,
     * also verify their combined demand against that item's remaining stock.
     */
    private static boolean remainingIngredientsFeasible(List<IngredientOption> order,
                                                          int startIndex,
                                                          Map<Item, Long> stock,
                                                          Map<Item, Long> used) {
        int remainingCount = 0;
        long totalCandidateCapacity = 0;
        Set<Item> seenCandidates = new HashSet<>();
        Map<Item, Integer> singleChoiceDemand = new HashMap<>();
        boolean allSingleChoice = true;
        boolean hasOverlappingCandidates = false;
        for (int i = startIndex; i < order.size(); i++) {
            IngredientOption option = order.get(i);
            if (option.empty()) continue;
            remainingCount++;
            boolean hasAvailableCandidate = false;
            int availableCandidateCount = 0;
            Item onlyAvailableCandidate = null;
            for (Item candidate : option.candidates()) {
                long available = stock.getOrDefault(candidate, 0L)
                        - used.getOrDefault(candidate, 0L);
                if (available <= 0) continue;
                hasAvailableCandidate = true;
                availableCandidateCount++;
                onlyAvailableCandidate = candidate;
                if (seenCandidates.add(candidate)) {
                    // The remaining demand is at most nine slots, so cap the sum
                    // to avoid overflow while retaining an exact feasibility bound.
                    totalCandidateCapacity = Math.min(9L,
                            totalCandidateCapacity + Math.min(available, 9L));
                } else {
                    hasOverlappingCandidates = true;
                }
            }
            if (!hasAvailableCandidate) return false;
            if (availableCandidateCount == 1) {
                singleChoiceDemand.merge(onlyAvailableCandidate, 1, Integer::sum);
            } else {
                allSingleChoice = false;
            }
        }
        // Most ordinary recipes have fixed ingredients. Check their aggregate
        // demand directly instead of allocating a bipartite matching graph.
        if (allSingleChoice) {
            for (Map.Entry<Item, Integer> entry : singleChoiceDemand.entrySet()) {
                long available = stock.getOrDefault(entry.getKey(), 0L)
                        - used.getOrDefault(entry.getKey(), 0L);
                if (available < entry.getValue()) return false;
            }
            return true;
        }
        if (remainingCount <= 1 || !hasOverlappingCandidates) {
            return true;
        }
        // Reject an undersized union before allocating the matching graph.
        if (totalCandidateCapacity < remainingCount) return false;

        // Expand each remaining item count into at most remainingCount virtual
        // inventory slots, then find a complete bipartite matching. This catches
        // overlapping choices (for example, three slots sharing only two items),
        // not just ingredients with no or a single available candidate.
        Map<Item, int[]> slotsByItem = new HashMap<>();
        int nextSlot = 0;
        List<int[]> choices = new ArrayList<>(remainingCount);
        for (int i = startIndex; i < order.size(); i++) {
            IngredientOption option = order.get(i);
            if (option.empty()) continue;

            int choiceCapacity = 0;
            for (Item candidate : option.candidates()) {
                long available = stock.getOrDefault(candidate, 0L)
                        - used.getOrDefault(candidate, 0L);
                if (available <= 0) continue;

                int[] itemSlots = slotsByItem.get(candidate);
                if (itemSlots == null) {
                    // No matching can consume more than one unit per remaining
                    // ingredient, so cap the entire graph at remainingCount slots.
                    int capacity = (int) Math.min(available, remainingCount - nextSlot);
                    itemSlots = new int[capacity];
                    for (int slot = 0; slot < capacity; slot++) {
                        itemSlots[slot] = nextSlot++;
                    }
                    slotsByItem.put(candidate, itemSlots);
                }
                choiceCapacity += itemSlots.length;
            }

            int[] ingredientChoices = new int[choiceCapacity];
            int choiceIndex = 0;
            for (Item candidate : option.candidates()) {
                int[] itemSlots = slotsByItem.get(candidate);
                if (itemSlots == null || itemSlots.length == 0) continue;
                System.arraycopy(itemSlots, 0, ingredientChoices, choiceIndex, itemSlots.length);
                choiceIndex += itemSlots.length;
            }
            if (choiceIndex == 0) return false;
            choices.add(choiceIndex == ingredientChoices.length
                    ? ingredientChoices : Arrays.copyOf(ingredientChoices, choiceIndex));
        }

        // The graph has at most one virtual inventory slot per remaining ingredient.
        if (nextSlot < remainingCount) return false;

        // Constrained ingredients first reduces augmenting-path work in dense recipes.
        choices.sort(Comparator.comparingInt(choice -> choice.length));

        int[] matchedIngredient = new int[nextSlot];
        Arrays.fill(matchedIngredient, -1);
        // Reuse one visitation buffer. Each augmenting-path search needs a fresh
        // visited set, but allocating a new boolean array for every ingredient is
        // unnecessary when the graph is bounded to at most nine inventory slots.
        boolean[] visitedSlots = new boolean[nextSlot];
        for (int ingredient = 0; ingredient < choices.size(); ingredient++) {
            Arrays.fill(visitedSlots, false);
            if (!matchRemainingIngredient(ingredient, choices, matchedIngredient,
                    visitedSlots)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchRemainingIngredient(int ingredient,
                                                       List<int[]> choices,
                                                       int[] matchedIngredient,
                                                       boolean[] visitedSlots) {
        for (int slot : choices.get(ingredient)) {
            if (visitedSlots[slot]) continue;
            visitedSlots[slot] = true;
            if (matchedIngredient[slot] == -1
                    || matchRemainingIngredient(matchedIngredient[slot], choices,
                    matchedIngredient, visitedSlots)) {
                matchedIngredient[slot] = ingredient;
                return true;
            }
        }
        return false;
    }

    /** Focused regression checks for capacity-aware ingredient matching. */
    public static boolean ingredientMatchingSelfTest() {
        IngredientOption ironOnly = new IngredientOption(0, false,
                List.of(net.minecraft.world.item.Items.IRON_INGOT));
        IngredientOption sharedChoices = new IngredientOption(1, false,
                List.of(net.minecraft.world.item.Items.IRON_INGOT,
                        net.minecraft.world.item.Items.GOLD_INGOT));
        IngredientOption goldOnly = new IngredientOption(3, false,
                List.of(net.minecraft.world.item.Items.GOLD_INGOT));
        IngredientOption noChoices = new IngredientOption(4, false, List.of());
        IngredientOption emptySlot = new IngredientOption(5, true, List.of());

        List<Item> abundanceOrder = preferredCandidates(
                List.of(net.minecraft.world.item.Items.IRON_INGOT,
                        net.minecraft.world.item.Items.GOLD_INGOT),
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 2L,
                        net.minecraft.world.item.Items.GOLD_INGOT, 8L));
        boolean abundantAlternativeFirst = abundanceOrder.size() == 2
                && abundanceOrder.get(0) == net.minecraft.world.item.Items.GOLD_INGOT
                && abundanceOrder.get(1) == net.minecraft.world.item.Items.IRON_INGOT;
        boolean missingAlternativeFiltered = preferredCandidates(
                List.of(net.minecraft.world.item.Items.IRON_INGOT,
                        net.minecraft.world.item.Items.GOLD_INGOT),
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L)).equals(
                        List.of(net.minecraft.world.item.Items.IRON_INGOT));

        boolean sharedCapacity = remainingIngredientsFeasible(
                List.of(ironOnly, new IngredientOption(1, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT)),
                        new IngredientOption(2, false,
                                List.of(net.minecraft.world.item.Items.IRON_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 3L), Map.of());
        boolean fixedIngredientCapacityFastPath = remainingIngredientsFeasible(
                List.of(ironOnly, new IngredientOption(1, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 2L), Map.of());
        boolean fixedIngredientCapacityRejected = !remainingIngredientsFeasible(
                List.of(ironOnly, new IngredientOption(1, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L), Map.of());
        boolean overlappingChoices = remainingIngredientsFeasible(
                List.of(sharedChoices, new IngredientOption(2, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT,
                                net.minecraft.world.item.Items.GOLD_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L,
                        net.minecraft.world.item.Items.GOLD_INGOT, 1L), Map.of());
        boolean insufficientSharedCapacity = !remainingIngredientsFeasible(
                List.of(sharedChoices, new IngredientOption(2, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT,
                                net.minecraft.world.item.Items.GOLD_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L), Map.of());
        boolean augmentingPath = remainingIngredientsFeasible(
                List.of(sharedChoices, new IngredientOption(2, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT,
                                net.minecraft.world.item.Items.GOLD_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L,
                        net.minecraft.world.item.Items.GOLD_INGOT, 1L), Map.of());
        boolean missingChoice = !remainingIngredientsFeasible(
                List.of(ironOnly, noChoices), 0,
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L), Map.of());
        boolean disjointChoicesFastPath = remainingIngredientsFeasible(
                List.of(ironOnly, goldOnly), 0,
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L,
                        net.minecraft.world.item.Items.GOLD_INGOT, 1L), Map.of());
        boolean duplicateCandidateAccepted = remainingIngredientsFeasible(
                List.of(new IngredientOption(0, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT,
                                net.minecraft.world.item.Items.IRON_INGOT))), 0,
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L), Map.of());
        boolean emptySlotIgnored = remainingIngredientsFeasible(
                List.of(emptySlot, goldOnly), 0,
                Map.of(net.minecraft.world.item.Items.GOLD_INGOT, 1L), Map.of());
        boolean usedStockRespected = !remainingIngredientsFeasible(
                List.of(ironOnly, new IngredientOption(1, false,
                        List.of(net.minecraft.world.item.Items.IRON_INGOT))),
                0, Map.of(net.minecraft.world.item.Items.IRON_INGOT, 2L),
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L));
        boolean remainingStockAccepted = remainingIngredientsFeasible(
                List.of(ironOnly), 0,
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 2L),
                Map.of(net.minecraft.world.item.Items.IRON_INGOT, 1L));

        boolean memoKeySameVectorMatches = new AssignmentState(2, new long[]{1L, 2L})
                .equals(new AssignmentState(2, new long[]{1L, 2L}));
        boolean memoKeyIndexSensitive = !new AssignmentState(2, new long[]{1L, 2L})
                .equals(new AssignmentState(3, new long[]{1L, 2L}));
        boolean memoKeyCountSensitive = !new AssignmentState(2, new long[]{1L, 2L})
                .equals(new AssignmentState(2, new long[]{1L, 3L}));
        long[] mutableUsage = {1L, 2L};
        AssignmentState immutableMemoKey = new AssignmentState(2, mutableUsage);
        mutableUsage[0] = 99L;
        boolean memoKeySnapshotImmutable = immutableMemoKey.equals(
                new AssignmentState(2, new long[]{1L, 2L}));

        return abundantAlternativeFirst && missingAlternativeFiltered
                && sharedCapacity && fixedIngredientCapacityFastPath
                && fixedIngredientCapacityRejected && overlappingChoices && insufficientSharedCapacity
                && augmentingPath && missingChoice && disjointChoicesFastPath
                && duplicateCandidateAccepted && emptySlotIgnored
                && usedStockRespected && remainingStockAccepted
                && memoKeySameVectorMatches && memoKeyIndexSensitive && memoKeyCountSensitive
                && memoKeySnapshotImmutable;
    }

    private static void decrement(Map<Item, Long> counts, Item item) {
        long remaining = counts.getOrDefault(item, 0L) - 1L;
        if (remaining <= 0) counts.remove(item);
        else counts.put(item, remaining);
    }

    private static Map<Item, Long> scaled(Map<Item, Long> values, long multiplier) {
        Map<Item, Long> result = new HashMap<>();
        values.forEach((item, count) -> result.put(item, saturatingMultiply(count, multiplier)));
        return result;
    }

    private static boolean rollbackInputs(StorageNetworkComponent storage,
                                           Map<Item, Long> extracted, Actor actor) {
        boolean complete = true;
        for (Map.Entry<Item, Long> entry : extracted.entrySet()) {
            long restored = storage.insert(new ItemResource(entry.getKey()),
                    entry.getValue(), Action.EXECUTE, actor);
            if (restored != entry.getValue()) complete = false;
        }
        return complete;
    }

    private static long ceilDiv(long value, long divisor) {
        return value <= 0 ? 0 : 1 + (value - 1) / divisor;
    }

    private static long saturatingAdd(long a, long b) {
        return b > 0 && a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    private static long saturatingMultiply(long a, long b) {
        return a <= 0 || b <= 0 ? 0
                : a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }
}
