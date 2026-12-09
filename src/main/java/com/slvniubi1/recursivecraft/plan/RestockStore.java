package com.slvniubi1.recursivecraft.plan;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** 玩家自己的补料清单，存在 {@code player.dat}，跨重启保留（0.22）。 */
public final class RestockStore {

    private static final String KEY = "recursivecraft_restock_list";
    private static final String STACK = "stack";
    private static final String NEEDED = "needed";
    private static final String DONE = "done";
    private static final String HINT = "hint";

    private RestockStore() {}

    public static List<RestockList.Entry> get(ServerPlayer player) {
        List<RestockList.Entry> out = new ArrayList<>();
        if (player == null) return out;
        ListTag list = player.getPersistentData().getList(KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && out.size() < RestockList.MAX_ITEMS; i++) {
            CompoundTag tag = list.getCompound(i);
            if (!tag.contains(STACK, Tag.TAG_COMPOUND)) continue;
            ItemStack stack = ItemStack.parseOptional(player.registryAccess(),
                    tag.getCompound(STACK));
            if (stack.isEmpty()) continue;
            int needed = Math.max(1, Math.min(RestockList.MAX_COUNT,
                    tag.getInt(NEEDED)));
            String hint = tag.getString(HINT);
            if (hint.isEmpty()) hint = MaterialGuide.text(stack.getItem());

            // 旧存档可能重复记录同一物品；合并最大需求量，只有重复项全部完成才保留完成状态。
            int existingIndex = -1;
            for (int j = 0; j < out.size(); j++) {
                if (out.get(j).stack().getItem() == stack.getItem()) {
                    existingIndex = j;
                    break;
                }
            }
            if (existingIndex >= 0) {
                RestockList.Entry existing = out.get(existingIndex);
                int mergedNeeded = Math.max(existing.needed(), needed);
                boolean mergedDone = existing.done() && tag.getBoolean(DONE);
                String mergedHint = existing.hint().isEmpty() ? hint : existing.hint();
                out.set(existingIndex, new RestockList.Entry(existing.stack(), mergedNeeded,
                        mergedDone, mergedHint));
            } else if (out.size() < RestockList.MAX_ITEMS) {
                ItemStack icon = stack.copy();
                icon.setCount(1);
                out.add(new RestockList.Entry(icon, needed, tag.getBoolean(DONE), hint));
            }
        }
        return out;
    }

    public static void save(ServerPlayer player, List<RestockList.Entry> entries) {
        if (player == null) return;
        ListTag list = new ListTag();
        List<RestockList.Entry> normalized = new ArrayList<>();
        if (entries != null) {
            for (RestockList.Entry entry : entries) {
                if (entry == null || entry.stack() == null || entry.stack().isEmpty()) continue;
                int needed = Math.max(1, Math.min(RestockList.MAX_COUNT, entry.needed()));
                String hint = entry.hint() == null ? "" : entry.hint();
                int existingIndex = -1;
                for (int i = 0; i < normalized.size(); i++) {
                    if (normalized.get(i).stack().getItem() == entry.stack().getItem()) {
                        existingIndex = i;
                        break;
                    }
                }
                if (existingIndex >= 0) {
                    RestockList.Entry existing = normalized.get(existingIndex);
                    normalized.set(existingIndex, new RestockList.Entry(existing.stack(),
                            Math.max(existing.needed(), needed), existing.done() && entry.done(),
                            existing.hint().isEmpty() ? hint : existing.hint()));
                } else if (normalized.size() < RestockList.MAX_ITEMS) {
                    ItemStack icon = entry.stack().copy();
                    icon.setCount(1);
                    normalized.add(new RestockList.Entry(icon, needed, entry.done(),
                            hint));
                }
            }
        }
        for (int i = 0; i < normalized.size(); i++) {
            RestockList.Entry entry = normalized.get(i);
            CompoundTag tag = new CompoundTag();
            tag.put(STACK, entry.stack().save(player.registryAccess()));
            tag.putInt(NEEDED, entry.needed());
            tag.putBoolean(DONE, entry.done());
            tag.putString(HINT, entry.hint() == null ? "" : entry.hint());
            list.add(tag);
        }
        player.getPersistentData().put(KEY, list);
    }

    public static void clear(ServerPlayer player) {
        if (player != null) player.getPersistentData().remove(KEY);
    }
}
