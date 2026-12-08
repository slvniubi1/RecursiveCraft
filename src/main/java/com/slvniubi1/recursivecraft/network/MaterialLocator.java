package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import com.slvniubi1.recursivecraft.plan.MaterialGuide;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 材料定位（0.27）。
 *
 * <p>补料清单与精算告诉你「缺什么、去哪弄」，但玩家还想知道「这张树里到底哪几步用到它、
 * 它自己能不能合成、用什么配方」。这里从已有的树快照里把这些位置找出来——纯只读，
 * 不发新包、不写存档。同时给出物品注册名，供 JEI / REI 的搜索框按 {@code @id} 精确过滤。</p>
 *
 * <p>为什么不是「自动打开 JEI / REI 的配方界面」：那需要编译期依赖它们的 API，
 * 会让没装查看器的玩家崩溃；而且无头自检环境里根本加载不了客户端 GUI。这里选择
 * 「检测安装 + 一键复制查看器能识别的查询词」——真实可用、可自检、零强制依赖。</p>
 */
public final class MaterialLocator {

    /** 材料被某一个合成步骤用作原料 */
    public record Use(int depth, ItemStack product, String station, long inputCount) {}

    public record Located(ItemStack stack, String itemId, String hint,
                          List<Use> uses, ItemStack producer, String producerStation,
                          String producerRecipeId, byte producerPattern,
                          List<ItemStack> producerIngredients) {

        public boolean hasUses() {
            return !uses.isEmpty();
        }

        public boolean producedInTree() {
            return producer != null && !producer.isEmpty();
        }
    }

    private MaterialLocator() {}

    /**
     * 在树里定位一个物品。
     *
     * @param tree 当前合成树快照（不能为空）
     * @param item 要定位的物品
     */
    public static Located of(CraftTreePayload tree, Item item) {
        List<Use> uses = new ArrayList<>();
        ItemStack producer = null;
        String producerStation = "";
        String producerRecipeId = "";
        byte producerPattern = CraftTreePayload.PATTERN_UNKNOWN;
        List<ItemStack> producerIngredients = List.of();

        for (CraftTreePayload.Entry entry : tree.entries()) {
            int kind = entry.kind();
            boolean craft = kind == CraftPlanner.Kind.CRAFT.ordinal()
                    || kind == CraftPlanner.Kind.ROOT.ordinal();
            if (craft && entry.ingredients() != null) {
                long used = 0;
                for (ItemStack input : entry.ingredients()) {
                    if (!input.isEmpty() && input.getItem() == item) {
                        used += input.getCount();
                    }
                }
                if (used > 0) {
                    uses.add(new Use(entry.depth(), entry.stack().copy(),
                            entry.station() == null ? "" : entry.station(), used));
                }
            }
            // 同一个产物在全局需求下只有一个生产步骤；找到即记下它的配方
            if (craft && producer == null && !entry.stack().isEmpty()
                    && entry.stack().getItem() == item) {
                producer = entry.stack().copy();
                producerStation = entry.station() == null ? "" : entry.station();
                producerRecipeId = entry.recipeId() == null ? "" : entry.recipeId();
                producerPattern = entry.pattern();
                producerIngredients = copyAll(entry.ingredients());
            }
        }

        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        return new Located(new ItemStack(item), id, MaterialGuide.text(item),
                List.copyOf(uses), producer, producerStation, producerRecipeId,
                producerPattern, producerIngredients);
    }

    /**
     * JEI / REI 搜索框都能识别的查询词：{@code @} 前缀表示按注册名过滤。
     * 粘贴后即可精确列出该物品及其配方 / 用法，不会被同名翻译干扰。
     */
    public static String viewerQuery(Item item) {
        return "@" + BuiltInRegistries.ITEM.getKey(item).toString();
    }

    private static List<ItemStack> copyAll(List<ItemStack> in) {
        if (in == null || in.isEmpty()) return List.of();
        List<ItemStack> out = new ArrayList<>(in.size());
        for (ItemStack stack : in) {
            out.add(stack == null ? ItemStack.EMPTY : stack.copy());
        }
        return List.copyOf(out);
    }
}
