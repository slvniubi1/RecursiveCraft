package com.slvniubi1.recursivecraft.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 清单批次库的 JSON 导入 / 导出（0.29）。
 *
 * <p>只保存物品注册名与数量，不携带 NBT / 组件；批次库本身是“目标清单”，
 * 这样导出的 JSON 足够小，也能跨客户端 / 服务器传递。</p>
 */
public final class CraftBatchJson {

    public static final String MOD = "recursivecraft";
    public static final int VERSION = 1;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private CraftBatchJson() {}

    public static String toJson(Collection<CraftBatches.Batch> batches) {
        JsonObject root = new JsonObject();
        root.addProperty("mod", MOD);
        root.addProperty("version", VERSION);
        JsonArray array = new JsonArray();
        int emitted = 0;
        for (CraftBatches.Batch batch : batches) {
            if (batch == null || emitted >= CraftBatches.MAX_BATCHES) continue;
            String name = CraftBatches.normalizeName(batch.name());
            if (name == null || batch.items().isEmpty()) continue;
            JsonObject entry = new JsonObject();
            entry.addProperty("name", name);
            JsonArray items = new JsonArray();
            Map<String, Integer> merged = new LinkedHashMap<>();
            for (ItemStack stack : batch.items()) {
                if (stack == null || stack.isEmpty()) continue;
                String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                int count = Math.max(1, Math.min(CraftList.MAX_COUNT, stack.getCount()));
                merged.merge(id, count, (a, b) -> Math.min(CraftList.MAX_COUNT, a + b));
                if (merged.size() >= CraftList.MAX_ITEMS) break;
            }
            for (Map.Entry<String, Integer> item : merged.entrySet()) {
                JsonObject row = new JsonObject();
                row.addProperty("item", item.getKey());
                row.addProperty("count", item.getValue());
                items.add(row);
            }
            if (items.isEmpty()) continue;
            entry.add("items", items);
            array.add(entry);
            emitted++;
        }
        root.add("batches", array);
        return GSON.toJson(root);
    }

    /**
     * 解析 JSON。格式错误、空批次、未知物品与超限条目会被跳过；
     * 全部无效时抛 {@link IllegalArgumentException}，由界面显示原因。
     */
    public static List<CraftBatches.Batch> fromJson(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("剪贴板是空的");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(raw);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("JSON 格式不正确");
        }
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("JSON 根节点不是对象");
        }
        JsonObject root = parsed.getAsJsonObject();
        JsonElement batchesElement = root.get("batches");
        if (batchesElement == null || !batchesElement.isJsonArray()) {
            throw new IllegalArgumentException("缺少 batches 数组");
        }

        List<CraftBatches.Batch> out = new ArrayList<>();
        for (JsonElement element : batchesElement.getAsJsonArray()) {
            if (out.size() >= CraftBatches.MAX_BATCHES) break;
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            String name = CraftBatches.normalizeName(string(entry, "name"));
            if (name == null) continue;
            JsonElement itemsElement = entry.get("items");
            if (itemsElement == null || !itemsElement.isJsonArray()) continue;

            Map<String, Integer> merged = new LinkedHashMap<>();
            for (JsonElement itemElement : itemsElement.getAsJsonArray()) {
                if (merged.size() >= CraftList.MAX_ITEMS) break;
                if (!itemElement.isJsonObject()) continue;
                JsonObject row = itemElement.getAsJsonObject();
                String id = string(row, "item");
                if (id == null) continue;
                ResourceLocation location = ResourceLocation.tryParse(id);
                if (location == null) continue;
                Item item = BuiltInRegistries.ITEM.get(location);
                if (item == null || item == net.minecraft.world.item.Items.AIR) continue;
                int count = 1;
                if (row.has("count")) {
                    try {
                        count = row.get("count").getAsInt();
                    } catch (RuntimeException ignored) {
                        count = 1;
                    }
                }
                count = Math.max(1, Math.min(CraftList.MAX_COUNT, count));
                merged.merge(id, count, (a, b) -> Math.min(CraftList.MAX_COUNT, a + b));
            }
            if (merged.isEmpty()) continue;
            List<ItemStack> stacks = new ArrayList<>(merged.size());
            for (Map.Entry<String, Integer> item : merged.entrySet()) {
                ResourceLocation location = ResourceLocation.tryParse(item.getKey());
                if (location == null) continue;
                Item found = BuiltInRegistries.ITEM.get(location);
                if (found == null || found == net.minecraft.world.item.Items.AIR) continue;
                stacks.add(new ItemStack(found, item.getValue()));
            }
            if (!stacks.isEmpty()) {
                out.add(new CraftBatches.Batch(name, List.copyOf(stacks)));
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("没有可导入的批次");
        }
        return List.copyOf(out);
    }

    private static String string(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        try {
            return element.getAsString();
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
