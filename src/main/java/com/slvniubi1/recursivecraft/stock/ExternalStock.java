package com.slvniubi1.recursivecraft.stock;

import net.minecraft.world.item.Item;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外部库存的只读快照（目前只有 Refined Storage 一种实现）。
 *
 * <p>快照在每次执行命令 / 打开树时重建一次，规划过程中不再回读世界，
 * 保证计算过程中数字稳定，也避免对网络存储反复遍历。</p>
 *
 * <p>0.13 起一张快照可以由多张互不相连的 RS 网络合并而成：
 * {@link #sources()} 保留每个来源的规模，界面据此显示「聚合了几张网络」，
 * 玩家也能看出数字到底来自哪里。</p>
 */
public interface ExternalStock {

    /** 展示名，例如「RS 网络」 */
    String label();

    /** 物品 -> 数量，按物品类型（Item）合并，忽略 NBT / 数据组件差异 */
    Map<Item, Long> contents();

    /** 非负库存汇总采用饱和加法，避免超大网络快照回绕为负数。 */
    static long saturatingAdd(long a, long b) {
        if (b > 0 && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        if (b < 0 && a < Long.MIN_VALUE - b) return Long.MIN_VALUE;
        return a + b;
    }

    default long total() {
        long sum = 0;
        for (long v : contents().values()) {
            if (v > 0) sum = saturatingAdd(sum, v);
        }
        return sum;
    }

    /** 快照由哪些来源组成；单网络实现返回一条。 */
    default List<Source> sources() {
        return List.of(new Source(label(), contents().size(), total()));
    }

    /** 一个来源的规模摘要（不携带具体物品，避免网络包过大）。 */
    record Source(String label, int kinds, long total) {}

    /** 测试 / 命令输出用的简单实现。 */
    static ExternalStock of(String label, Map<Item, Long> contents) {
        Map<Item, Long> copy = new LinkedHashMap<>();
        if (contents != null) {
            contents.forEach((item, amount) -> {
                if (item != null && amount != null && amount > 0) {
                    copy.put(item, amount);
                }
            });
        }
        Map<Item, Long> snapshot = Collections.unmodifiableMap(copy);
        String safeLabel = label == null || label.isBlank() ? "外部库存" : label;
        return new ExternalStock() {
            @Override
            public String label() {
                return safeLabel;
            }

            @Override
            public Map<Item, Long> contents() {
                return snapshot;
            }
        };
    }
}
