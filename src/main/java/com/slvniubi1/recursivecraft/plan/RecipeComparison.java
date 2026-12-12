package com.slvniubi1.recursivecraft.plan;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配方对比（0.12）：把同一产物的几条候选配方各算一棵完整的树，摊开成可比较的数字。
 *
 * <p>对比<b>不计库存</b>：库存会把所有方案的基础材料都抹成「已够」，看不出差别。
 * 玩家看到的是「从零开始做这件东西，每条配方各要多少原料、几步合成、烧多少燃料」。</p>
 *
 * <p>只算前 {@value #MAX_OPTIONS} 条（当前使用的那条优先），避免一次点开就
 * 让服务端连算几十棵树；界面会提示还有多少条没显示。</p>
 */
public final class RecipeComparison {

    /** 一次最多对比几条配方：四条一屏并排，列宽还能放下中文物品名 */
    public static final int MAX_OPTIONS = 4;
    /** 与网络包解码上限保持一致；基础材料种类超过这个数的配方极少见 */
    private static final int MAX_BASES = 32;
    private static final int MAX_STATIONS = 6;

    /** 一种基础材料及其总需求量（已递归到底） */
    public record Base(ItemStack stack, long amount) {}

    /** 一个工作站及其操作次数、燃料估算 */
    public record Station(String name, long crafts, String fuel) {}

    /**
     * 一条候选方案的汇总。
     *
     * @param craftSteps  需要经过合成的物品种类数
     * @param manualSteps 其中 RS 网络里没有样板、必须手搓的种类数；-1 表示没查
     * @param baseUnits   基础材料总件数，是「谁更省」的主要依据
     */
    public record Option(String id, Component label, int perCraft,
                         List<Base> bases, List<Station> stations,
                         int craftSteps, int manualSteps, long totalCrafts, long baseUnits,
                         boolean best, boolean current) {}

    public record Result(ItemStack target, int count, String stockLabel,
                         String currentId, List<Option> options) {}

    /** 仅保留对比汇总需要的数据，避免同时持有每棵完整配方树的渲染行。 */
    private record PlanSummary(Map<Item, Long> baseNeeded,
                               Map<String, Long> stationUses,
                               Map<String, String> stationFuel,
                               Set<Item> craftItems) {}

    /**
     * 样板查询回调：一次性拿到所有方案涉及的合成物品，返回其中「网络里有样板」的集合。
     * 返回 {@code null} 表示查不到（未装 RS / 没有网络），界面不显示手搓步数。
     */
    @FunctionalInterface
    public interface PatternLookup {
        Set<Item> lookup(Set<Item> craftItems);
    }

    private RecipeComparison() {}

    /** 非负汇总使用饱和加法，避免大型配方链的比较指标回绕成负数。 */
    private static long saturatingAdd(long a, long b) {
        if (b > 0 && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        if (b < 0 && a < Long.MIN_VALUE - b) return Long.MIN_VALUE;
        return a + b;
    }

    /** 无头 CI 自检：覆盖基础材料与工序总量的边界。 */
    public static boolean arithmeticSelfTest() {
        return saturatingAdd(Long.MAX_VALUE - 1, 2) == Long.MAX_VALUE
                && saturatingAdd(Long.MAX_VALUE, 0) == Long.MAX_VALUE
                && saturatingAdd(10, 20) == 30
                && saturatingAdd(0, 0) == 0;
    }

    /**
     * @param planner          必须是 {@code ignoreStock=true} 的实例，且只用于本次对比
     * @param preferredCurrent 客户端当前这行用的配方 id；为空或不在候选里时取默认最优
     * @param patterns         样板查询；{@code null} 表示不查
     */
    public static Result compare(CraftPlanner planner, Item target, int count,
                                 String preferredCurrent, PatternLookup patterns) {
        List<RecipeStep> candidates = planner.candidates(target);
        if (candidates.isEmpty()) {
            return new Result(new ItemStack(target), count, planner.stockLabel(), "", List.of());
        }

        // 有效的客户端当前配方无需试算；没有时保留默认试算结果，供后续候选循环复用。
        String currentId = null;
        if (preferredCurrent != null && !preferredCurrent.isBlank()) {
            for (RecipeStep step : candidates) {
                if (step.id().equals(preferredCurrent)) {
                    currentId = preferredCurrent;
                    break;
                }
            }
        }
        CraftPlanner.Plan currentProbe = null;
        if (currentId == null) {
            currentProbe = planner.reset().run(new ItemStack(target), count);
            currentId = recipeIdFromPlan(currentProbe, target);
            if (currentId == null) {
                currentId = candidates.get(0).id();
                currentProbe = null;
            }
        }

        List<RecipeStep> ordered = new ArrayList<>(MAX_OPTIONS);
        RecipeStep currentStep = null;
        for (RecipeStep step : candidates) {
            if (step.id().equals(currentId)) {
                currentStep = step;
                break;
            }
        }
        if (currentStep != null) ordered.add(currentStep);
        for (RecipeStep step : candidates) {
            if (ordered.size() >= MAX_OPTIONS) break;
            if (step == currentStep) continue;
            ordered.add(step);
        }

        // 先把每条配方都算出来，再统一判「最省」；只保存汇总字段，不保留渲染树。
        List<PlanSummary> plans = new ArrayList<>(ordered.size());
        Set<Item> union = new LinkedHashSet<>();
        for (RecipeStep step : ordered) {
            CraftPlanner.Plan plan;
            if (currentProbe != null && step.id().equals(currentId)) {
                plan = currentProbe;
                currentProbe = null;
            } else {
                plan = planner.reset()
                        .forceRecipe(target, step.id())
                        .run(new ItemStack(target), count);
            }
            plans.add(new PlanSummary(plan.baseNeeded, plan.stationUses,
                    plan.stationFuel, plan.craftItems));
            union.addAll(plan.craftItems);
        }
        Set<Item> patterned = patterns == null ? null : patterns.lookup(union);

        List<Option> options = new ArrayList<>(ordered.size());
        int bestIndex = -1;
        for (int i = 0; i < ordered.size(); i++) {
            RecipeStep step = ordered.get(i);
            PlanSummary plan = plans.get(i);

            // 只维护数量最多的前 MAX_BASES 项；总量仍遍历全部材料，但不再全量排序。
            List<Base> bases = new ArrayList<>(Math.min(MAX_BASES, plan.baseNeeded().size()));
            long units = 0;
            for (Map.Entry<Item, Long> entry : plan.baseNeeded().entrySet()) {
                long amount = entry.getValue();
                units = saturatingAdd(units, amount);
                int insertAt = 0;
                while (insertAt < bases.size() && bases.get(insertAt).amount() >= amount) {
                    insertAt++;
                }
                if (insertAt < MAX_BASES) {
                    bases.add(insertAt, new Base(new ItemStack(entry.getKey()), amount));
                    if (bases.size() > MAX_BASES) bases.remove(MAX_BASES);
                }
            }

            // 同一遍遍历同时汇总工序总数并构造展示列表。
            List<Station> stations = new ArrayList<>(Math.min(MAX_STATIONS, plan.stationUses().size()));
            long crafts = 0;
            for (Map.Entry<String, Long> entry : plan.stationUses().entrySet()) {
                crafts = saturatingAdd(crafts, entry.getValue());
                if (stations.size() < MAX_STATIONS) {
                    stations.add(new Station(entry.getKey(), entry.getValue(),
                            plan.stationFuel().getOrDefault(entry.getKey(), "")));
                }
            }

            int manual = -1;
            if (patterned != null) {
                manual = 0;
                for (Item item : plan.craftItems()) {
                    if (!patterned.contains(item)) manual++;
                }
            }

            Option option = new Option(step.id(), step.label(), step.perCraft(),
                    bases, stations, plan.craftItems().size(), manual, crafts, units,
                    false, step.id().equals(currentId));
            options.add(option);
            if (bestIndex < 0 || cheaper(option, options.get(bestIndex))) {
                bestIndex = i;
            }
        }

        if (bestIndex >= 0) {
            Option winner = options.get(bestIndex);
            options.set(bestIndex, new Option(winner.id(), winner.label(), winner.perCraft(),
                    winner.bases(), winner.stations(), winner.craftSteps(), winner.manualSteps(),
                    winner.totalCrafts(), winner.baseUnits(), true, winner.current()));
        }

        return new Result(new ItemStack(target), count, planner.stockLabel(), currentId, options);
    }

    /** 从默认试算树中读取根目标实际采用的配方；没有根配方时返回 null。 */
    private static String recipeIdFromPlan(CraftPlanner.Plan plan, Item target) {
        for (CraftPlanner.Line line : plan.lines) {
            if (line.depth() == 0 && line.stack().getItem() == target
                    && !line.recipeId().isEmpty()) {
                return line.recipeId();
            }
        }
        return null;
    }

    /**
     * 谁更省：基础材料件数 → 总操作次数 → 合成种类数。
     * 全部持平就保持注册顺序，让「当前」排在前面时默认推荐当前。
     */
    private static boolean cheaper(Option a, Option b) {
        if (a.baseUnits() != b.baseUnits()) return a.baseUnits() < b.baseUnits();
        if (a.totalCrafts() != b.totalCrafts()) return a.totalCrafts() < b.totalCrafts();
        return a.craftSteps() < b.craftSteps();
    }
}
