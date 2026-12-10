package com.slvniubi1.recursivecraft.integration;

import net.minecraft.world.item.ItemStack;

/** Guards item-only RS resources against recipes that require specific stack components. */
public final class PatternlessItemSupport {
    private PatternlessItemSupport() {}

    /**
     * Patternless execution currently stores and extracts by item identity only.
     * Such a resource cannot distinguish an enchanted, damaged, renamed, or otherwise
     * component-modified stack from a default stack of the same item.
     */
    static boolean isRepresentableByItemResource(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && ItemStack.isSameItemSameComponents(stack, new ItemStack(stack.getItem()));
    }
    /** Server-safe regression check for capacity-aware patternless ingredient assignment. */
    public static boolean ingredientMatchingSelfTest() {
        return PatternlessCrafting.ingredientMatchingSelfTest();
    }

    /** Server-safe regression check for ordinary, renamed, and damaged stacks. */
    public static boolean selfTest() {
        ItemStack plain = new ItemStack(net.minecraft.world.item.Items.DIAMOND_SWORD);
        ItemStack renamed = plain.copy();
        renamed.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
                net.minecraft.network.chat.Component.literal("custom"));
        ItemStack damaged = plain.copy();
        damaged.setDamageValue(1);
        return isRepresentableByItemResource(plain)
                && !isRepresentableByItemResource(renamed)
                && !isRepresentableByItemResource(damaged)
                && !isRepresentableByItemResource(ItemStack.EMPTY);
    }

}
