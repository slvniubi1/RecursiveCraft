package com.slvniubi1.recursivecraft.plan;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 玩家的合成清单批次库存档（0.28）。
 *
 * <p>和合成清单存在同一份 {@code player.dat} 的 persistentData 里，跨重启保留；
 * 只在服务端主线程调用（网络包 enqueueWork 与命令都满足）。用 NBT 存，和
 * CraftListStore 的风格一致，不引入 JSON 依赖。</p>
 */
public final class CraftBatchStore {

    private static final String KEY = "recursivecraft_craft_batches";
    private static final String NAME = "name";
    private static final String ITEMS = "items";
    private static final String STACK = "stack";

    private CraftBatchStore() {}

    public static List<CraftBatches.Batch> get(ServerPlayer player) {
        List<CraftBatches.Batch> out = new ArrayList<>();
        if (player == null) return out;

        ListTag list = player.getPersistentData().getList(KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && i < CraftBatches.MAX_BATCHES; i++) {
            CompoundTag entry = list.getCompound(i);
            String name = CraftBatches.normalizeName(entry.getString(NAME));
            if (name == null) continue;
            List<ItemStack> items = new ArrayList<>();
            ListTag stacks = entry.getList(ITEMS, Tag.TAG_COMPOUND);
            for (int j = 0; j < stacks.size(); j++) {
                CompoundTag stackTag = stacks.getCompound(j);
                if (!stackTag.contains(STACK, Tag.TAG_COMPOUND)) continue;
                ItemStack stack = ItemStack.parseOptional(player.registryAccess(),
                        stackTag.getCompound(STACK));
                if (!stack.isEmpty()) CraftList.put(items, stack, stack.getCount());
            }
            // 同名旧批次按保存语义由后者覆盖；同时规范化批次名称和内部物品。
            CraftBatches.put(out, new CraftBatches.Batch(name, List.copyOf(items)));
        }
        return out;
    }

    public static CraftBatches.PutResult put(ServerPlayer player, String name, List<ItemStack> items) {
        if (player == null) return CraftBatches.PutResult.INVALID;
        String valid = CraftBatches.normalizeName(name);
        if (valid == null) return CraftBatches.PutResult.INVALID;

        List<ItemStack> normalizedItems = new ArrayList<>();
        if (items != null) {
            for (ItemStack stack : items) {
                if (stack == null || stack.isEmpty()) continue;
                CraftList.put(normalizedItems, stack, stack.getCount());
            }
        }
        List<CraftBatches.Batch> batches = new ArrayList<>(get(player));
        CraftBatches.Batch batch = new CraftBatches.Batch(valid, List.copyOf(normalizedItems));
        CraftBatches.PutResult result = CraftBatches.put(batches, batch);
        if (result == CraftBatches.PutResult.ADDED
                || result == CraftBatches.PutResult.UPDATED) {
            save(player, batches);
        }
        return result;
    }

    public static boolean remove(ServerPlayer player, String name) {
        if (player == null || name == null) return false;
        List<CraftBatches.Batch> batches = new ArrayList<>(get(player));
        if (!CraftBatches.remove(batches, name)) return false;
        save(player, batches);
        return true;
    }

    /** 把一份批次灌回当前清单：先清空再逐项放入，保留批次的物品与数量。 */
    public static void load(ServerPlayer player, String name) {
        if (player == null) return;
        CraftBatches.Batch batch = CraftBatches.find(get(player), name);
        if (batch == null) return;
        CraftListStore.replace(player, batch.items());
    }

    private static void save(ServerPlayer player, List<CraftBatches.Batch> batches) {
        ListTag list = new ListTag();
        for (CraftBatches.Batch batch : batches) {
            CompoundTag entry = new CompoundTag();
            entry.putString(NAME, batch.name());
            ListTag stacks = new ListTag();
            for (ItemStack stack : batch.items()) {
                CompoundTag stackTag = new CompoundTag();
                stackTag.put(STACK, stack.save(player.registryAccess()));
                stacks.add(stackTag);
            }
            entry.put(ITEMS, stacks);
            list.add(entry);
        }
        player.getPersistentData().put(KEY, list);
    }
}
