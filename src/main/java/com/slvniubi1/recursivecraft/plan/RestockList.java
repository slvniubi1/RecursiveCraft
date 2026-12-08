package com.slvniubi1.recursivecraft.plan;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 补料清单的纯逻辑（0.22）。
 *
 * <p>精算算出的缺口基础材料可以存成一张「出门挖矿清单」：勾选已备齐的材料，
 * 存在玩家存档里，跨重启保留。同一物品只占一行，重复加入取更大的需求数。</p>
 */
public final class RestockList {

    public static final int MAX_ITEMS = 48;
    public static final int MAX_COUNT = 99_999;

    /** 一条补料记录。{@code done} 表示玩家已经备齐。 */
    public record Entry(ItemStack stack, int needed, boolean done, String hint) {
        public static Entry of(ItemStack stack, int needed) {
            return new Entry(copy(stack), Math.max(1, Math.min(MAX_COUNT, needed)), false,
                    MaterialGuide.text(stack.getItem()));
        }

        public Entry withDone(boolean value) {
            return new Entry(stack, needed, value, hint);
        }

        public Entry withNeeded(int value) {
            return new Entry(stack, Math.max(1, Math.min(MAX_COUNT, value)), done, hint);
        }
    }

    private RestockList() {}

    private static ItemStack copy(ItemStack stack) {
        ItemStack out = stack.copy();
        out.setCount(1); // 数量记在 needed 里，避免图标上叠一个无关数字
        return out;
    }

    /** 加入 / 合并一条缺口：同物品取更大的需求数，并重新标记为未完成。 */
    public static boolean add(List<Entry> entries, ItemStack stack, int needed) {
        if (stack == null || stack.isEmpty() || needed <= 0) return false;
        Item item = stack.getItem();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.stack().getItem() != item) continue;
            entries.set(i, new Entry(entry.stack(), Math.max(entry.needed(), needed), false,
                    entry.hint()));
            return true;
        }
        if (entries.size() >= MAX_ITEMS) return false;
        entries.add(Entry.of(stack, needed));
        return true;
    }

    public static boolean toggle(List<Entry> entries, int index) {
        if (index < 0 || index >= entries.size()) return false;
        entries.set(index, entries.get(index).withDone(!entries.get(index).done()));
        return true;
    }

    public static boolean remove(List<Entry> entries, int index) {
        if (index < 0 || index >= entries.size()) return false;
        entries.remove(index);
        return true;
    }

    public static int clearDone(List<Entry> entries) {
        int before = entries.size();
        entries.removeIf(Entry::done);
        return before - entries.size();
    }

    public static int doneCount(List<Entry> entries) {
        int n = 0;
        for (Entry entry : entries) if (entry.done()) n++;
        return n;
    }

    public static long totalNeeded(List<Entry> entries) {
        long n = 0;
        for (Entry entry : entries) n += entry.needed();
        return n;
    }
}
