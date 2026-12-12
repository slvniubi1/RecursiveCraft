package com.slvniubi1.recursivecraft.plan;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.List;

/**
 * 与配方类型无关的一步合成。
 *
 * <p>把工作台、熔炉/高炉/烟熏炉/营火、切石机、锻造台统一成
 * 「产出 + 原料 + 工作站」三要素，规划器只面向这个模型。</p>
 *
 * <p>0.11 起带上配方 id：同一种产物可能有多条配方（例如台阶既能用工作台
 * 也能用切石机），玩家在树里手动换配方时，用 id 指代选中的那一条，
 * 比用下标稳定——配方重载后下标可能指向别的配方。</p>
 */
public record RecipeStep(String id, ItemStack result, List<Ingredient> inputs, String station,
                         MachineTarget machineTarget) {

    /** 机器工序的稳定执行目标；原版配方的 machineTarget 为 null。 */
    public record MachineTarget(String name, ResourceLocation dimension, BlockPos pos,
                                ResourceLocation blockId) {
        public MachineTarget {
            pos = pos == null ? null : pos.immutable();
        }
    }

    /** 保留原版工作站调用方式，避免影响现有配方转换逻辑。 */
    public RecipeStep(String id, ItemStack result, List<Ingredient> inputs, String station) {
        this(id, result, inputs, station, null);
    }

    public boolean isMachineStep() {
        return machineTarget != null;
    }

    /** 单次操作的产出数量 */
    public int perCraft() {
        return Math.max(1, result.getCount());
    }

    /** 每产出 1 件需要几个原料槽位：用来在多个配方里挑更省料的那条 */
    public double costPerItem() {
        int slots = 0;
        for (Ingredient ingredient : inputs) {
            if (!ingredient.isEmpty()) slots++;
        }
        return slots / (double) perCraft();
    }

    /**
     * 给玩家看的简短配方描述，例如「切石机 · 石头 ×1」。
     * 同工作站的多条配方靠原料名区分，否则列表里全是「切石机 ×1」没法选。
     *
     * <p>原料名保留为 Component（翻译键），客户端会用自己的语言解析；
     * 如果这里提前 {@code getString()}，中文客户端会看到服务端的英文物品名。</p>
     */
    public Component label() {
        ItemStack material = ItemStack.EMPTY;
        int extra = 0;
        for (Ingredient ingredient : inputs) {
            if (ingredient.isEmpty()) continue;
            if (material.isEmpty()) {
                ItemStack[] options = ingredient.getItems();
                if (options.length > 0) material = options[0];
            } else {
                extra++;
            }
        }
        MutableComponent label = Component.literal(station);
        if (!material.isEmpty()) {
            label.append(Component.literal(" · ")).append(material.getHoverName());
        }
        if (extra > 0) label.append(Component.literal(" 等 " + (extra + 1) + " 料"));
        label.append(Component.literal(" ×" + perCraft()));
        return label;
    }
}
