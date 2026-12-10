package com.slvniubi1.recursivecraft.integration;

import net.minecraft.world.item.ItemStack;

/** Guards item-only RS resources against recipes that require specific stack components. */
final class PatternlessItemSupport {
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
}
