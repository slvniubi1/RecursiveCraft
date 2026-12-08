package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 样板体检（0.15）。
 *
 * <p>树里每个合成节点已经带「有没有 RS 样板」的标记，但玩家真正想知道的是：
 * 缺的到底是哪几个、每个该放什么、先补哪个最划算。这里把缺样板步骤挑出来，
 * 按上游受影响步数排序，并给出可以直接照着摆的样板建议。</p>
 *
 * <p>只读树快照，不写 RS 网络。RS 2.0.9 没有公开的「添加样板」API，样板由样板供应器
 * 的方块实体维护；绕过界面硬写会有破坏玩家网络的风险，所以这里只给建议。</p>
 */
public final class PatternAudit {

    /** 一条缺样板记录。{@code dependents} 是直接或间接依赖它的合成步骤数。 */
    public record Missing(ItemStack stack, long total, long crafts, String station,
                          int perCraft, List<ItemStack> ingredients, int dependents) {

        /** 按物品聚合后的原料数量，便于直接照着摆样板 */
        public Map<Item, Integer> ingredientCounts() {
            Map<Item, Integer> counts = new LinkedHashMap<>();
            for (ItemStack stack : ingredients) {
                if (stack.isEmpty()) continue;
                counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
            return counts;
        }
    }

    public record Result(int total, int ready, int missingCount, int unknown,
                         boolean auditable, List<Missing> missing) {}

    private PatternAudit() {}

    public static Result of(CraftTreePayload payload) {
        List<CraftTreePayload.Entry> entries = payload.entries();
        List<CraftTreePayload.Entry> crafts = new ArrayList<>();
        int ready = 0;
        int unknown = 0;
        for (CraftTreePayload.Entry entry : entries) {
            if (!craft(entry)) continue;
            crafts.add(entry);
            if (entry.pattern() == CraftTreePayload.PATTERN_READY) ready++;
            else if (entry.pattern() == CraftTreePayload.PATTERN_UNKNOWN) unknown++;
        }

        // 物品 -> 生产它的步骤下标；同一种产物在全局需求下只会有一个生产步骤
        Map<Item, Integer> producer = new HashMap<>();
        for (int i = 0; i < crafts.size(); i++) {
            producer.put(crafts.get(i).stack().getItem(), i);
        }
        // 生产者 -> 直接消费者；用来算「补这个样板能解锁多少上游步骤」
        Map<Integer, List<Integer>> consumers = new HashMap<>();
        for (int i = 0; i < crafts.size(); i++) {
            for (ItemStack input : crafts.get(i).ingredients()) {
                Integer at = producer.get(input.getItem());
                if (at != null && at != i) {
                    consumers.computeIfAbsent(at, k -> new ArrayList<>()).add(i);
                }
            }
        }

        List<Missing> missing = new ArrayList<>();
        for (CraftTreePayload.Entry entry : crafts) {
            if (entry.pattern() != CraftTreePayload.PATTERN_NONE) continue;
            int index = producer.get(entry.stack().getItem());
            missing.add(new Missing(entry.stack().copy(), entry.total(), entry.crafts(),
                    entry.station(), entry.perCraft(), entry.ingredients(),
                    dependents(index, consumers, crafts.size())));
        }
        missing.sort(Comparator.comparingLong((Missing m) -> (long) m.dependents() * m.crafts())
                .reversed()
                .thenComparing(Comparator.comparingLong(Missing::crafts).reversed())
                .thenComparing(m -> m.stack().getHoverName().getString()));

        int total = crafts.size();
        boolean auditable = total > 0 && unknown == 0;
        return new Result(total, ready, missing.size(), unknown, auditable,
                List.copyOf(missing));
    }

    private static boolean craft(CraftTreePayload.Entry entry) {
        int kind = entry.kind();
        return (kind == CraftPlanner.Kind.ROOT.ordinal()
                || kind == CraftPlanner.Kind.CRAFT.ordinal())
                && !entry.station().isEmpty()
                && entry.crafts() > 0
                && !entry.stack().isEmpty();
    }

    private static int dependents(int start, Map<Integer, List<Integer>> consumers, int limit) {
        Set<Integer> seen = new HashSet<>();
        Deque<Integer> queue = new ArrayDeque<>();
        queue.add(start);
        seen.add(start);
        int count = 0;
        while (!queue.isEmpty() && count < limit) {
            int current = queue.poll();
            for (int next : consumers.getOrDefault(current, List.of())) {
                if (seen.add(next)) {
                    count++;
                    queue.add(next);
                }
            }
        }
        return count;
    }

    /** 纯文本：每条缺样板记录都带上「产出几个、每个槽放什么」。 */
    public static String toText(CraftTreePayload payload, Result result) {
        StringBuilder sb = new StringBuilder();
        if (payload.list()) {
            sb.append("[样板体检] 合成清单 ").append(payload.targets().size()).append(" 项\n");
        } else {
            sb.append("[样板体检] ").append(payload.target().getHoverName().getString())
                    .append(" × ").append(payload.count()).append('\n');
        }
        sb.append("共 ").append(result.total()).append(" 步 · 有样板 ")
                .append(result.ready()).append(" · 缺样板 ").append(result.missingCount());
        if (result.unknown() > 0) sb.append(" · 未知 ").append(result.unknown());
        sb.append('\n');

        if (!result.auditable()) {
            sb.append(result.total() == 0
                    ? "这张计划没有需要合成的步骤。\n"
                    : "样板状态未知：没有连上 RS 网络，或当前界面查不到网络。\n");
            return sb.toString();
        }
        if (result.missing().isEmpty()) {
            sb.append("全部合成步骤都已有样板。\n");
            return sb.toString();
        }
        for (Missing item : result.missing()) {
            sb.append("· ").append(item.stack().getHoverName().getString())
                    .append(" × ").append(item.total())
                    .append("（").append(item.station()).append(' ').append(item.crafts())
                    .append(" 次，影响 ").append(item.dependents()).append(" 步）\n");
            sb.append("  样板建议：产出 ").append(item.stack().getHoverName().getString())
                    .append(" × ").append(Math.max(1, item.perCraft()));
            Map<Item, Integer> counts = item.ingredientCounts();
            if (!counts.isEmpty()) {
                sb.append("；输入 ");
                boolean first = true;
                for (Map.Entry<Item, Integer> e : counts.entrySet()) {
                    if (!first) sb.append("、");
                    sb.append(new ItemStack(e.getKey()).getHoverName().getString())
                            .append(" × ").append(e.getValue());
                    first = false;
                }
            }
            sb.append('\n');
        }
        sb.append("提示：以上为按当前配方推算的样板内容，实际摆样板时以 RS 界面为准。\n");
        return sb.toString();
    }
}
