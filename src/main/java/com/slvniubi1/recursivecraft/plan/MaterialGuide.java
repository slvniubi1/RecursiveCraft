package com.slvniubi1.recursivecraft.plan;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 缺口材料的「去哪弄」提示（0.23）。
 *
 * <p>没有可靠的通用 API 能问出「这个物品从哪来」，所以这里用物品注册名做启发式：
 * 只给常见原版命名规律一个明确方向，匹配不到就老实说「探索 / 挖矿 / 交易」。
 * 提示是建议，不是保证——模组物品的命名若不遵循原版习惯，以实际游戏为准。</p>
 */
public final class MaterialGuide {

    public enum Confidence { HIGH, MEDIUM, LOW }

    public record Guide(String text, Confidence confidence) {
        public String label() {
            return confidence == Confidence.LOW ? "?" : "";
        }
    }

    private static final Map<String, String> EXACT = new LinkedHashMap<>();
    private static final Map<String, String> SUFFIX = new LinkedHashMap<>();
    private static final Map<String, String> PREFIX = new LinkedHashMap<>();

    static {
        // 精确匹配：常见原版基础材料
        EXACT.put("minecraft:oak_log", "砍橡树，或找村民交易木材");
        EXACT.put("minecraft:spruce_log", "砍云杉（针叶林 / 泰加群系）");
        EXACT.put("minecraft:birch_log", "砍白桦（森林群系）");
        EXACT.put("minecraft:jungle_log", "砍丛林树（丛林群系）");
        EXACT.put("minecraft:acacia_log", "砍金合欢（热带草原）");
        EXACT.put("minecraft:dark_oak_log", "砍深色橡树（深色森林）");
        EXACT.put("minecraft:coal", "挖煤矿石，或烧炼原木做木炭");
        EXACT.put("minecraft:iron_ingot", "挖铁矿 → 熔炉烧炼粗铁");
        EXACT.put("minecraft:gold_ingot", "挖金矿 → 熔炉烧炼粗金");
        EXACT.put("minecraft:diamond", "深层挖钻石矿（Y ≤ 15，铁镐以上）");
        EXACT.put("minecraft:emerald", "山地挖绿宝石矿，或与牧师村民交易");
        EXACT.put("minecraft:lapis_lazuli", "深层挖青金石矿");
        EXACT.put("minecraft:redstone", "挖红石矿（Y ≤ 15）");
        EXACT.put("minecraft:quartz", "下界挖石英矿");
        EXACT.put("minecraft:netherite_scrap", "下界远古残骸（Y=8~22，用床或炸药挖）");
        EXACT.put("minecraft:flint", "挖砂砾有概率掉落，或和村民交易");
        EXACT.put("minecraft:leather", "杀牛 / 哞菇掉落生皮革，烧炼成皮革");
        EXACT.put("minecraft:feather", "杀鸡掉落");
        EXACT.put("minecraft:bone", "杀骷髅掉落，或骨块分解");
        EXACT.put("minecraft:string", "破坏蜘蛛网 / 杀蜘蛛 / 打草");
        EXACT.put("minecraft:wool", "剪羊，或杀羊掉落");
        EXACT.put("minecraft:wheat", "种小麦种子，或破坏农田草丛");
        EXACT.put("minecraft:carrot", "搜刮村庄农田，或种胡萝卜");
        EXACT.put("minecraft:potato", "偷村庄农田，或种马铃薯");
        EXACT.put("minecraft:egg", "鸡下蛋，或杀鸡少量掉落");

        SUFFIX.put("_ore", "挖矿石（深层更多，注意镐子等级）");
        SUFFIX.put("_ingot", "通常由对应粗矿 / 矿石烧炼得到");
        SUFFIX.put("_nugget", "由对应锭分解得到");
        SUFFIX.put("_log", "砍对应的树");
        SUFFIX.put("_wood", "由对应原木加工成木板");
        SUFFIX.put("_planks", "把对应原木放进工作台合成");
        SUFFIX.put("_slab", "把对应方块切成台阶");
        SUFFIX.put("_stairs", "把对应方块做成楼梯");
        SUFFIX.put("_dust", "挖矿或由对应矿物加工");
        SUFFIX.put("_gem", "挖矿或探索遗迹");

        PREFIX.put("raw_", "挖矿掉落的粗矿，可直接烧炼成锭");
        PREFIX.put("cracked_", "把对应方块放进熔炉烧裂");
        PREFIX.put("mossy_", "寻找苔石 / 苔砖，或用苔藓转化");
    }

    private MaterialGuide() {}

    /** 给一个物品生成获取提示；{@code stack} 为空时返回「未知」。 */
    public static Guide of(Item item) {
        if (item == null) return new Guide("未知物品", Confidence.LOW);
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return new Guide("未知物品", Confidence.LOW);
        String key = id.toString();

        String exact = EXACT.get(key);
        if (exact != null) return new Guide(exact, Confidence.HIGH);

        String path = id.getPath();
        for (Map.Entry<String, String> e : PREFIX.entrySet()) {
            if (path.startsWith(e.getKey())) {
                return new Guide(e.getValue(), Confidence.MEDIUM);
            }
        }
        for (Map.Entry<String, String> e : SUFFIX.entrySet()) {
            if (path.endsWith(e.getKey())) {
                return new Guide(e.getValue(), Confidence.MEDIUM);
            }
        }
        if (path.contains("log") || path.contains("wood")) {
            return new Guide("砍树或找村民交易木材", Confidence.MEDIUM);
        }
        if (path.contains("ore") || path.contains("deepslate")) {
            return new Guide("地下挖矿，深层产量更高", Confidence.MEDIUM);
        }
        if (path.contains("sand") || path.contains("gravel") || path.contains("dirt")
                || path.contains("cobble") || path.contains("stone")) {
            return new Guide("地表或洞穴常见，直接挖", Confidence.MEDIUM);
        }
        if (path.contains("seed") || path.contains("crop") || path.contains("wheat")
                || path.contains("carrot") || path.contains("potato")
                || path.contains("beetroot")) {
            return new Guide("种植或搜刮村庄农田", Confidence.MEDIUM);
        }
        if (path.contains("leather") || path.contains("hide") || path.contains("feather")
                || path.contains("bone") || path.contains("string") || path.contains("wool")
                || path.contains("flesh") || path.contains("spider")) {
            return new Guide("动物或怪物掉落", Confidence.MEDIUM);
        }
        if (path.contains("smithing_template") || path.contains("armor_trim")
                || path.contains("pottery_sherd") || path.contains("pattern")) {
            return new Guide("探索遗迹 / 结构，或与村民交易", Confidence.MEDIUM);
        }
        return new Guide("探索、挖矿或与村民交易（按名称推测）", Confidence.LOW);
    }

    /** 文本版，用于补料清单与精算结果导出。 */
    public static String text(Item item) {
        Guide guide = of(item);
        return guide.text() + (guide.confidence() == Confidence.LOW ? "（推测）" : "");
    }
}
