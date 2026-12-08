package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.plan.CraftPlanner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把合成树压成「工序视图」（0.14）。
 *
 * <p>树按分支展开，同一种中间材料只展开一次；实际动手时更需要一张线性清单：
 * 先做哪一步、每一步在哪个工作站做几次、哪些材料还得自己去拿。这里把有工作站的
 * 合成节点挑出来，按依赖顺序排好，再按工作站分组。</p>
 *
 * <p>排序依据：树里父节点的原料一定比父节点更深，所以「深度从大到小、同深度按
 * 原先行序」就是一份合法的拓扑序；不需要再向服务端要一张新包，通道版本保持 7。</p>
 */
public final class ProcessView {

    /** 一道工序：产出、总需求、要操作几次、在哪做。 */
    public record Step(int no, int order, int depth, net.minecraft.world.item.ItemStack stack,
                       long total, long crafts, String station, byte pattern, long stock,
                       List<net.minecraft.world.item.ItemStack> inputs) {

        public boolean hasPattern() {
            return pattern == CraftTreePayload.PATTERN_READY;
        }

        public boolean patternKnown() {
            return pattern != CraftTreePayload.PATTERN_UNKNOWN;
        }

        /** 这一步能被库存直接顶掉的数量 */
        public long covered() {
            return Math.min(stock, total);
        }
    }

    /** 一个工作站下的全部工序。{@code fuel} 直接沿用树底部的燃料估算。 */
    public record Group(String station, long crafts, String fuel, List<Step> steps) {}

    public record Result(List<Step> ordered, List<Group> groups,
                         List<CraftTreePayload.BaseEntry> bases,
                         long totalCrafts, boolean truncated) {}

    private ProcessView() {}

    public static Result of(CraftTreePayload payload) {
        List<CraftTreePayload.Entry> entries = payload.entries();
        List<Step> raw = new ArrayList<>();

        for (int i = 0; i < entries.size(); i++) {
            CraftTreePayload.Entry entry = entries.get(i);
            if (!craft(entry)) continue;

            // 直接子行就是这一步的原料；重复引用行也算，因为它仍是一个真实依赖
            List<net.minecraft.world.item.ItemStack> inputs = new ArrayList<>();
            for (int j = i + 1; j < entries.size(); j++) {
                CraftTreePayload.Entry child = entries.get(j);
                if (child.depth() <= entry.depth()) break;
                if (child.depth() == entry.depth() + 1 && !child.stack().isEmpty()) {
                    inputs.add(child.stack().copy());
                }
            }
            raw.add(new Step(0, i, entry.depth(), entry.stack().copy(), entry.total(),
                    entry.crafts(), entry.station(), entry.pattern(), entry.stock(), inputs));
        }

        // 深度大的先做；同深度保持原先树里的先后顺序，避免共享材料被排到依赖之后
        raw.sort(Comparator.comparingInt(Step::depth).reversed()
                .thenComparingInt(Step::order));

        List<Step> ordered = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Step s = raw.get(i);
            ordered.add(new Step(i + 1, s.order(), s.depth(), s.stack(), s.total(), s.crafts(),
                    s.station(), s.pattern(), s.stock(), s.inputs()));
        }

        // 分组顺序取「这个工作站第一次就绪」的顺序，而不是固定的工作站优先级：
        // 先烧炼再工作台是常见情况，强行把工作台排前面会给出做不了的步骤清单
        Map<String, List<Step>> byStation = new LinkedHashMap<>();
        for (Step step : ordered) {
            byStation.computeIfAbsent(step.station(), k -> new ArrayList<>()).add(step);
        }
        Map<String, String> fuel = new LinkedHashMap<>();
        for (CraftTreePayload.StationEntry station : payload.stations()) {
            fuel.put(station.name(), station.fuel());
        }
        List<Group> groups = new ArrayList<>(byStation.size());
        for (Map.Entry<String, List<Step>> e : byStation.entrySet()) {
            long crafts = 0;
            for (Step step : e.getValue()) crafts += step.crafts();
            groups.add(new Group(e.getKey(), crafts,
                    fuel.getOrDefault(e.getKey(), ""), List.copyOf(e.getValue())));
        }

        long totalCrafts = 0;
        for (Step step : ordered) totalCrafts += step.crafts();
        return new Result(List.copyOf(ordered), List.copyOf(groups),
                payload.bases() == null ? List.of() : payload.bases(),
                totalCrafts, payload.truncated());
    }

    private static boolean craft(CraftTreePayload.Entry entry) {
        int kind = entry.kind();
        return (kind == CraftPlanner.Kind.ROOT.ordinal()
                || kind == CraftPlanner.Kind.CRAFT.ordinal())
                && !entry.station().isEmpty()
                && entry.crafts() > 0
                && !entry.stack().isEmpty();
    }

    /** 纯文本版：贴聊天、发队友、或者存档前自己核对都能用。 */
    public static String toText(CraftTreePayload payload, Result view) {
        StringBuilder sb = new StringBuilder();
        if (payload.list()) {
            sb.append("[工序视图] 合成清单 ").append(payload.targets().size()).append(" 项\n");
        } else {
            sb.append("[工序视图] ").append(payload.target().getHoverName().getString())
                    .append(" × ").append(payload.count()).append('\n');
        }
        sb.append("库存：").append(payload.stockLabel());
        if (payload.aggregated()) sb.append("（仅规划）");
        sb.append('\n');
        sb.append("共 ").append(view.ordered().size()).append(" 步 · ")
                .append(view.totalCrafts()).append(" 次操作\n");

        for (Group group : view.groups()) {
            sb.append("【").append(group.station()).append("】")
                    .append(group.crafts()).append(" 次");
            if (!group.fuel().isEmpty()) sb.append(' ').append(group.fuel());
            sb.append('\n');
            for (Step step : group.steps()) {
                sb.append(String.format("%02d. ", step.no()))
                        .append(step.stack().getHoverName().getString())
                        .append(" × ").append(step.total())
                        .append("（").append(step.crafts()).append(" 次）");
                if (step.patternKnown()) {
                    sb.append(step.hasPattern() ? "  样板✓" : "  无样板");
                }
                sb.append('\n');
                if (!step.inputs().isEmpty()) {
                    sb.append("    原料：");
                    for (int i = 0; i < step.inputs().size(); i++) {
                        if (i > 0) sb.append('、');
                        sb.append(step.inputs().get(i).getHoverName().getString());
                    }
                    sb.append('\n');
                }
            }
        }

        if (!view.bases().isEmpty()) {
            sb.append("还需准备：\n");
            for (CraftTreePayload.BaseEntry base : view.bases()) {
                sb.append("  ").append(base.stack().getHoverName().getString())
                        .append(" × ").append(base.amount()).append('\n');
            }
        }
        if (view.truncated()) sb.append("（树已截断，步骤可能不完整）\n");
        return sb.toString();
    }
}
