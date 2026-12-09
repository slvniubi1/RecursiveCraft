package com.slvniubi1.recursivecraft.plan;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 每个玩家自己的合成清单（0.10）。
 *
 * <p>存在玩家的持久化数据里（{@code player.dat}），所以退出游戏、重启服务器都不会丢，
 * 不需要额外的存档文件，也不需要一张全局 Map 去跟踪在线玩家。</p>
 *
 * <p>只在服务端主线程调用：网络包的 {@code enqueueWork} 与命令都满足这一点。</p>
 */
public final class CraftListStore {

    private static final String KEY = "recursivecraft_craft_list";
    private static final String STACK_KEY = "stack";

    private CraftListStore() {}

    /** 返回副本，调用方随便改都不会影响存档。 */
    public static List<ItemStack> get(ServerPlayer player) {
        List<ItemStack> out = new ArrayList<>();
        if (player == null) return out;

        ListTag list = player.getPersistentData().getList(KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (!entry.contains(STACK_KEY, Tag.TAG_COMPOUND)) continue;
            ItemStack stack = ItemStack.parseOptional(player.registryAccess(),
                    entry.getCompound(STACK_KEY));
            if (!stack.isEmpty()) {
                // 旧存档可能包含重复物品或超限数量；按当前清单语义规范化。
                CraftList.put(out, stack, stack.getCount());
            }
        }
        return out;
    }

    public static CraftList.PutResult put(ServerPlayer player, ItemStack stack, int count) {
        List<ItemStack> items = get(player);
        CraftList.PutResult result = CraftList.put(items, stack, count);
        if (result == CraftList.PutResult.ADDED || result == CraftList.PutResult.UPDATED) {
            save(player, items);
        }
        return result;
    }

    /** 0.19：把一份目标累加进清单（同物品加总，不覆盖）。 */
    public static boolean merge(ServerPlayer player, ItemStack stack, int count) {
        if (player == null || stack == null || stack.isEmpty() || count <= 0) return false;
        List<ItemStack> items = get(player);
        int existing = 0;
        for (ItemStack item : items) {
            if (item.getItem() == stack.getItem()) {
                existing = item.getCount();
                break;
            }
        }
        if (existing >= CraftList.MAX_COUNT) return false;
        if (items.size() >= CraftList.MAX_ITEMS && existing == 0) return false;
        CraftList.merge(items, stack, count);
        save(player, items);
        return true;
    }

    public static boolean remove(ServerPlayer player, int index) {
        List<ItemStack> items = get(player);
        if (!CraftList.remove(items, index)) return false;
        save(player, items);
        return true;
    }

    public static void clear(ServerPlayer player) {
        player.getPersistentData().remove(KEY);
    }

    /** 0.28：用一整份清单替换当前内容（加载批次时用），最多取 MAX_ITEMS 项。 */
    public static void replace(ServerPlayer player, List<ItemStack> items) {
        if (player == null) return;
        List<ItemStack> copy = new ArrayList<>();
        if (items != null) {
            for (ItemStack stack : items) {
                if (stack == null || stack.isEmpty()) continue;
                CraftList.put(copy, stack, stack.getCount());
            }
        }
        save(player, copy);
    }

    private static void save(ServerPlayer player, List<ItemStack> items) {
        ListTag list = new ListTag();
        for (ItemStack stack : items) {
            CompoundTag entry = new CompoundTag();
            entry.put(STACK_KEY, stack.save(player.registryAccess()));
            list.add(entry);
        }
        player.getPersistentData().put(KEY, list);
    }
}
