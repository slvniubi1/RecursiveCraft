package com.slvniubi1.recursivecraft.plan;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 玩家手动选过的配方（0.17）。
 *
 * <p>和合成清单一样存在 {@code player.dat}，关掉界面、退出游戏、重启服务器都不会丢。
 * 存的是「物品注册名 -> 配方 id」，配方数据包重载后 id 失效时规划器会静默回退到自动选择，
 * 不会让整棵树算不出来。</p>
 *
 * <p>只在服务端主线程调用。</p>
 */
public final class RecipeChoiceStore {

    private static final String KEY = "recursivecraft_recipe_choices";
    /** 防止存档被手改出一个巨大的表 */
    public static final int MAX_CHOICES = 128;

    private RecipeChoiceStore() {}

    public static Map<Item, String> get(ServerPlayer player) {
        Map<Item, String> out = new LinkedHashMap<>();
        if (player == null) return out;
        CompoundTag tag = player.getPersistentData().getCompound(KEY);
        for (String key : tag.getAllKeys()) {
            if (out.size() >= MAX_CHOICES) break;
            try {
                Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(key));
                if (item == net.minecraft.world.item.Items.AIR) continue;
                out.put(item, tag.getString(key));
            } catch (RuntimeException ignored) {
                // 坏键直接跳过
            }
        }
        return out;
    }

    /** 写回整张表；调用方传进来的应该是 {@link #get} 的副本。 */
    public static void save(ServerPlayer player, Map<Item, String> choices) {
        if (player == null) return;
        CompoundTag tag = new CompoundTag();
        int n = 0;
        for (Map.Entry<Item, String> entry : choices.entrySet()) {
            if (n++ >= MAX_CHOICES) break;
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(entry.getKey());
            if (id != null) tag.putString(id.toString(), entry.getValue());
        }
        player.getPersistentData().put(KEY, tag);
    }

    public static void clear(ServerPlayer player) {
        if (player != null) player.getPersistentData().remove(KEY);
    }
}
