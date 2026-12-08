package com.slvniubi1.recursivecraft.plan;

import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * 合成清单的纯逻辑（0.10）。
 *
 * <p>只操作内存里的 {@link ItemStack} 列表，不涉及玩家、存档与网络，
 * 因此可以在无头环境里直接自检。</p>
 *
 * <p>同一个物品只保留一条记录：再次加入时覆盖数量而不是累加——
 * 玩家在树里把数量改成 128 再点「＋清单」，期望的是「这一项要 128 个」，
 * 而不是「在原来的 64 上再加 128」。</p>
 */
public final class CraftList {

    /** 一个清单最多几项，避免误操作堆出上千项让树算不完 */
    public static final int MAX_ITEMS = 24;
    public static final int MAX_COUNT = 99_999;

    public enum PutResult {
        /** 新条目 */
        ADDED,
        /** 已有该物品，数量被更新 */
        UPDATED,
        /** 清单已满，且这是新物品 */
        FULL,
        /** 无效输入（空栈 / 数量非法） */
        INVALID
    }

    private CraftList() {}

    public static PutResult put(List<ItemStack> items, ItemStack stack, int count) {
        if (stack == null || stack.isEmpty() || count <= 0) return PutResult.INVALID;
        int amount = Math.min(MAX_COUNT, count);

        for (ItemStack existing : items) {
            if (existing.getItem() == stack.getItem()) {
                existing.setCount(amount);
                return PutResult.UPDATED;
            }
        }
        if (items.size() >= MAX_ITEMS) return PutResult.FULL;

        ItemStack copy = stack.copy();
        copy.setCount(amount);
        items.add(copy);
        return PutResult.ADDED;
    }

    /**
     * 累加数量（0.19）：与 {@link #put} 的覆盖语义不同，这里把多份方案里
     * 同一个目标的数量加在一起，再写回清单。
     *
     * @return 实际加进去的条目数（新物品算 1 条，已有物品算 0 条）
     */
    public static int merge(List<ItemStack> items, ItemStack stack, int count) {
        if (stack == null || stack.isEmpty() || count <= 0) return 0;
        int amount = Math.min(MAX_COUNT, count);
        for (ItemStack existing : items) {
            if (existing.getItem() == stack.getItem()) {
                existing.setCount((int) Math.min(MAX_COUNT, (long) existing.getCount() + amount));
                return 0;
            }
        }
        if (items.size() >= MAX_ITEMS) return 0;
        ItemStack copy = stack.copy();
        copy.setCount(amount);
        items.add(copy);
        return 1;
    }

    public static boolean remove(List<ItemStack> items, int index) {
        if (index < 0 || index >= items.size()) return false;
        items.remove(index);
        return true;
    }

    public static void clear(List<ItemStack> items) {
        items.clear();
    }
}
