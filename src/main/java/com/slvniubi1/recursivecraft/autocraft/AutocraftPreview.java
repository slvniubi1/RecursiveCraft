package com.slvniubi1.recursivecraft.autocraft;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次自动合成预演的结果（不含任何 Refined Storage 类型）。
 *
 * <p>RS 的预览语义和命令层的需求不完全一样，这里做了一层归一化：</p>
 * <ul>
 *   <li>把「已有 / 缺多少 / 要合成多少」压平成一个条目列表；</li>
 *   <li>把 RS 的六种 {@code PreviewType} 收敛成命令层需要的几种；</li>
 *   <li>额外记录网络「最多能做多少个」（-1 表示本次没查）。</li>
 * </ul>
 *
 * @param type      预览结论
 * @param entries   逐物品明细（只包含有意义的条目，通常不超过十余条）
 * @param maxAmount 该网络最多能做出多少个目标；-1 表示未查询
 * @param detail    失败时的补充说明
 */
public record AutocraftPreview(Type type, List<Entry> entries, long maxAmount, String detail) {

    public enum Type {
        /** 材料齐备，可以提交 */
        SUCCESS,
        /** 有样板，但缺基础材料 */
        MISSING,
        /** 样板之间形成循环依赖 */
        CYCLE,
        /** 数量溢出（请求量超出 long 可表达范围） */
        OVERFLOW,
        /** 计算被取消或超时 */
        CANCELLED,
        /** 网络里根本没有这个物品的样板 */
        NO_PATTERN,
        /** RS 报告当前无法计算 */
        NOT_AVAILABLE,
        /** 附近没有已成网的控制网络 */
        NO_NETWORK,
        /** 网络存在但缺少自动合成组件 */
        NO_COMPONENT,
        /** 调用 RS 时抛出意外异常 */
        ERROR
    }

    /**
     * 单个物品的预览明细。
     *
     * @param label     显示名
     * @param available 网络里已有多少
     * @param missing   还缺多少（需要从外部补）
     * @param toCraft   计划通过合成产出多少
     */
    public record Entry(String label, long available, long missing, long toCraft) {
        public boolean satisfied() {
            return missing <= 0;
        }
    }

    public AutocraftPreview {
        entries = List.copyOf(entries);
    }

    public static AutocraftPreview of(Type type) {
        return new AutocraftPreview(type, List.of(), -1L, "");
    }

    public static AutocraftPreview of(Type type, List<Entry> entries, long maxAmount) {
        return new AutocraftPreview(type, entries, maxAmount, "");
    }

    public static AutocraftPreview error(String detail) {
        return new AutocraftPreview(Type.ERROR, List.of(), -1L, detail == null ? "" : detail);
    }

    public boolean canSubmit() {
        return type == Type.SUCCESS;
    }

    /** 缺料条目，按缺口从大到小排（展示时更该先看到大缺口）。 */
    public List<Entry> missingEntries() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (!e.satisfied()) out.add(e);
        }
        out.sort((a, b) -> Long.compare(b.missing(), a.missing()));
        return out;
    }

    /** 计划要合成的物品数（toCraft > 0 的条目数），用于给玩家一个工作量感。 */
    public int craftKinds() {
        int n = 0;
        for (Entry e : entries) {
            if (e.toCraft() > 0) n++;
        }
        return n;
    }

    /** 日志友好格式，避免 record 默认的冗长输出。 */
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(type.name());
        if (maxAmount >= 0) sb.append("(max=").append(maxAmount).append(')');
        for (Entry e : entries) {
            sb.append(" [").append(e.label())
                    .append(" a=").append(e.available())
                    .append(" m=").append(e.missing())
                    .append(" c=").append(e.toCraft()).append(']');
        }
        if (!detail.isEmpty()) sb.append(" (").append(detail).append(')');
        return sb.toString();
    }
}
