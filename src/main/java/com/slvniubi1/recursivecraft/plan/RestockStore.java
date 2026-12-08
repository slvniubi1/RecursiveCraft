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
            out.add(new RestockList.Entry(stack, needed, tag.getBoolean(DONE), hint));
        }
        return out;
    }

    public static void save(ServerPlayer player, List<RestockList.Entry> entries) {
        if (player == null) return;
        ListTag list = new ListTag();
        for (int i = 0; i < entries.size() && i < RestockList.MAX_ITEMS; i++) {
            RestockList.Entry entry = entries.get(i);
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
