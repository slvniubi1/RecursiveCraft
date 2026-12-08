package com.slvniubi1.recursivecraft.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 样板方案（0.16）：把样板体检的建议导出成可移植的 JSON，也能再导入回来。
 *
 * <p>方案不写 RS 网络——RS 2.0.9 的 {@code PatternRepository.add()} 需要一个
 * {@code PatternProvider} 网络节点，真正的样板还存放在供应器的物品栏里。
 * 绕过界面硬写会跳过同步与存档，风险不可接受；这里只做「方案文本」的存取。</p>
 */
public final class PatternPlan {

    public static final String MOD = "recursivecraft";
    public static final int VERSION = 1;
    public static final int MAX_PLANS = 16;
    public static final int MAX_SUGGESTIONS = 128;
    public static final int MAX_INGREDIENTS = 32;
    public static final int MAX_NAME = 40;
    /** 一个方案的 JSON 长度上限，防止超大文本把包撑爆 */
    public static final int MAX_JSON = 65_536;

    public record Ingredient(String item, int count) {}

    public record Suggestion(String output, int outputCount, String station,
                             String recipeId, String target, int targetCount,
                             List<Ingredient> inputs) {}

    public record Plan(String name, long createdAt, String target, int targetCount,
                       boolean list, List<Suggestion> suggestions) {}

    private PatternPlan() {}

    /** 从当前树的体检结果生成方案，只收录缺样板的步骤。 */
    public static Plan fromAudit(CraftTreePayload payload, PatternAudit.Result audit, String name) {
        String targetId = itemId(payload.target().getItem());
        List<Suggestion> suggestions = new ArrayList<>();
        for (PatternAudit.Missing missing : audit.missing()) {
            List<Ingredient> inputs = new ArrayList<>();
            for (ItemStack stack : missing.ingredients()) {
                if (stack.isEmpty()) continue;
                inputs.add(new Ingredient(itemId(stack.getItem()), 1));
            }
            suggestions.add(new Suggestion(itemId(missing.stack().getItem()),
                    Math.max(1, missing.perCraft()), missing.station(), "",
                    targetId, payload.count(), List.copyOf(inputs)));
        }
        String safeName = name == null || name.isBlank()
                ? defaultName(payload) : name.trim();
        if (safeName.length() > MAX_NAME) safeName = safeName.substring(0, MAX_NAME);
        return new Plan(safeName, System.currentTimeMillis(), targetId, payload.count(),
                payload.list(), List.copyOf(suggestions));
    }

    private static String defaultName(CraftTreePayload payload) {
        String base = payload.list() ? "合成清单" : displayName(payload.target());
        return base + " × " + payload.count();
    }

    // ------------------------------------------------------------------
    // JSON
    // ------------------------------------------------------------------

    public static String toJson(Plan plan) {
        JsonObject root = new JsonObject();
        root.addProperty("mod", MOD);
        root.addProperty("version", VERSION);
        root.addProperty("name", plan.name());
        root.addProperty("created", plan.createdAt());
        root.addProperty("target", plan.target());
        root.addProperty("targetCount", plan.targetCount());
        root.addProperty("list", plan.list());

        JsonArray array = new JsonArray();
        for (Suggestion s : plan.suggestions()) {
            JsonObject object = new JsonObject();
            object.addProperty("out", s.output());
            object.addProperty("outCount", s.outputCount());
            object.addProperty("station", s.station());
            object.addProperty("recipe", s.recipeId() == null ? "" : s.recipeId());
            object.addProperty("target", s.target());
            object.addProperty("targetCount", s.targetCount());
            JsonArray inputs = new JsonArray();
            for (Ingredient ing : s.inputs()) {
                JsonObject item = new JsonObject();
                item.addProperty("item", ing.item());
                item.addProperty("count", ing.count());
                inputs.add(item);
            }
            object.add("inputs", inputs);
            array.add(object);
        }
        root.add("suggestions", array);
        return root.toString();
    }

    public static Plan fromJson(String json) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("方案是空的");
        if (json.length() > MAX_JSON) throw new IllegalArgumentException("方案文本太长");
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) throw new IllegalArgumentException("方案不是 JSON 对象");
            root = parsed.getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("JSON 格式不对", e);
        }
        if (!MOD.equals(string(root, "mod", ""))) {
            throw new IllegalArgumentException("这不是 Recursive Craft 的方案");
        }
        if (integer(root, "version", -1) != VERSION) {
            throw new IllegalArgumentException("方案版本不兼容");
        }
        String name = string(root, "name", "");
        if (name.isBlank()) throw new IllegalArgumentException("方案缺少名字");
        if (name.length() > MAX_NAME) name = name.substring(0, MAX_NAME);
        String target = string(root, "target", "");
        if (target.isBlank() || !validItem(target)) {
            throw new IllegalArgumentException("方案目标物品无效：" + target);
        }

        JsonElement suggestionsElement = root.get("suggestions");
        if (suggestionsElement == null || !suggestionsElement.isJsonArray()) {
            throw new IllegalArgumentException("方案缺少建议列表");
        }
        JsonArray array = suggestionsElement.getAsJsonArray();
        if (array.size() > MAX_SUGGESTIONS) {
            throw new IllegalArgumentException("方案建议超过 " + MAX_SUGGESTIONS + " 条");
        }
        List<Suggestion> suggestions = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("建议条目格式不对");
            JsonObject object = element.getAsJsonObject();
            String output = string(object, "out", "");
            if (output.isBlank() || !validItem(output)) {
                throw new IllegalArgumentException("产出物品无效：" + output);
            }
            int outCount = clamp(integer(object, "outCount", 1), 1, 9999);
            JsonElement inputsElement = object.get("inputs");
            if (inputsElement == null || !inputsElement.isJsonArray()) {
                throw new IllegalArgumentException("建议缺少原料列表");
            }
            JsonArray inputs = inputsElement.getAsJsonArray();
            if (inputs.size() > MAX_INGREDIENTS) {
                throw new IllegalArgumentException("单条建议的原料过多");
            }
            List<Ingredient> ingredients = new ArrayList<>(inputs.size());
            for (JsonElement input : inputs) {
                if (!input.isJsonObject()) throw new IllegalArgumentException("原料格式不对");
                JsonObject ing = input.getAsJsonObject();
                String item = string(ing, "item", "");
                if (item.isBlank() || !validItem(item)) {
                    throw new IllegalArgumentException("原料物品无效：" + item);
                }
                ingredients.add(new Ingredient(item, clamp(integer(ing, "count", 1), 1, 64)));
            }
            suggestions.add(new Suggestion(output, outCount,
                    string(object, "station", ""), string(object, "recipe", ""),
                    string(object, "target", target),
                    clamp(integer(object, "targetCount", 1), 1, 99_999),
                    List.copyOf(ingredients)));
        }
        return new Plan(name, integer64(root, "created", System.currentTimeMillis()),
                target, clamp(integer(root, "targetCount", 1), 1, 99_999),
                root.has("list") && root.get("list").getAsBoolean(),
                List.copyOf(suggestions));
    }

    public static String toJsonList(List<Plan> plans) {
        JsonArray array = new JsonArray();
        for (Plan plan : plans) array.add(JsonParser.parseString(toJson(plan)));
        return array.toString();
    }

    /** 存档里的方案列表可能被人改坏：坏的那条直接跳过，不影响其它方案。 */
    public static List<Plan> fromJsonList(String json) {
        List<Plan> out = new ArrayList<>();
        if (json == null || json.isBlank()) return out;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonArray()) return out;
            for (JsonElement element : parsed.getAsJsonArray()) {
                if (!element.isJsonObject()) continue;
                try {
                    out.add(fromJson(element.toString()));
                } catch (RuntimeException ignored) {
                    // 跳过坏方案
                }
                if (out.size() >= MAX_PLANS) break;
            }
        } catch (RuntimeException ignored) {
            return List.of();
        }
        return out;
    }

    /** 方案库里用的简短描述，不依赖客户端语言（物品显示名由客户端渲染）。 */
    public static String describe(Plan plan) {
        return plan.name() + " · " + plan.suggestions().size() + " 条建议";
    }

    private static String string(JsonObject object, String key, String fallback) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
    }

    private static int integer(JsonObject object, String key, int fallback) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        try {
            return value.getAsInt();
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static long integer64(JsonObject object, String key, long fallback) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        try {
            return value.getAsLong();
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static boolean validItem(String id) {
        try {
            ResourceLocation location = ResourceLocation.parse(id);
            return BuiltInRegistries.ITEM.getOptional(location).isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String itemId(Item item) {
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        return key == null ? "" : key.toString();
    }

    private static String displayName(ItemStack stack) {
        return stack.getHoverName().getString();
    }
}
