package com.slvniubi1.recursivecraft.stock;

import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多张外部库存的合并视图（0.13）。
 *
 * <p>合并按物品类型求和，与单张网络的统计口径一致。来源列表原样保留，
 * 但不会为了去重而修改任何一张网络的数字——去重是调用方的事：
 * {@code RefinedStorageStock} 在扫描前就按 Network 对象去掉了当前网格那张，
 * 避免同一张网络被重复计入。</p>
 */
public final class MergedStock implements ExternalStock {

    private final String label;
    private final Map<Item, Long> contents;
    private final List<Source> sources;

    private MergedStock(String label, Map<Item, Long> contents, List<Source> sources) {
        this.label = label;
        this.contents = contents;
        this.sources = sources;
    }

    /**
     * 合并若干张快照。
     *
     * @param parts 至少两项才有意义；只有一项时直接返回它，避免多包一层
     * @param label 合并后的展示名
     * @return 合并结果；{@code parts} 为空时返回 {@code null}
     */
    public static ExternalStock of(List<? extends ExternalStock> parts, String label) {
        if (parts == null || parts.isEmpty()) return null;

        List<ExternalStock> alive = new ArrayList<>(parts.size());
        for (ExternalStock part : parts) {
            if (part != null) alive.add(part);
        }
        if (alive.isEmpty()) return null;
        if (alive.size() == 1) return alive.get(0);

        Map<Item, Long> merged = new LinkedHashMap<>();
        List<Source> sources = new ArrayList<>();
        for (ExternalStock part : alive) {
            part.contents().forEach((item, amount) -> {
                if (item != null && amount != null && amount > 0) {
                    merged.merge(item, amount, ExternalStock::saturatingAdd);
                }
            });
            sources.addAll(part.sources());
        }
        return new MergedStock(label, merged, List.copyOf(sources));
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public Map<Item, Long> contents() {
        return contents;
    }

    @Override
    public List<Source> sources() {
        return sources;
    }
}
