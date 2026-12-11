package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

/**
 * Atomic input-slot adapter for vanilla furnace-family block entities.
 *
 * <p>Only slot 0 is managed. Fuel and output slots are never changed. Existing
 * input contents are never merged or overwritten. All calls must run on the
 * logical server thread and the furnace must remain loaded for the duration of
 * the transaction.</p>
 */
public final class VanillaFurnaceInputDestination implements MachineMaterialTransaction.Destination {

    private final AbstractFurnaceBlockEntity furnace;

    public VanillaFurnaceInputDestination(AbstractFurnaceBlockEntity furnace) {
        if (furnace == null || furnace.getContainerSize() < 3) {
            throw new IllegalArgumentException("需要有效的原版熔炉容器");
        }
        this.furnace = furnace;
    }

    @Override
    public boolean canAccept(ItemStack stack) {
        if (!valid(stack) || !furnace.getItem(0).isEmpty()) return false;
        return furnace.canPlaceItem(0, stack);
    }

    /**
     * Insert is all-or-nothing. If the slot changes after preflight, no item is
     * written and the entire stack is returned to the transaction for rollback.
     */
    @Override
    public ItemStack insert(ItemStack stack) {
        if (!canAccept(stack)) return copy(stack);
        ItemStack staged = stack.copy();
        furnace.setItem(0, staged);
        furnace.setChanged();
        ItemStack after = furnace.getItem(0);
        if (sameExact(after, stack)) return ItemStack.EMPTY;

        // Unexpected container behavior: only clear the slot if it still
        // contains exactly the stack written by this adapter. Never erase
        // unrelated items inserted by another actor.
        if (sameExact(after, staged)) {
            furnace.setItem(0, ItemStack.EMPTY);
            furnace.setChanged();
            return copy(stack);
        }
        return copy(stack);
    }

    /**
     * Remove only the exact stack owned by this transaction. If a player or
     * another process changed the slot, refuse to remove anything.
     */
    @Override
    public boolean sameTarget(MachineMaterialTransaction.Destination other) {
        return other instanceof VanillaFurnaceInputDestination destination
                && destination.furnace == furnace;
    }

    @Override
    public ItemStack remove(ItemStack expected) {
        if (!valid(expected)) return ItemStack.EMPTY;
        ItemStack current = furnace.getItem(0);
        if (!sameExact(current, expected)) return ItemStack.EMPTY;
        ItemStack removed = current.copy();
        furnace.setItem(0, ItemStack.EMPTY);
        furnace.setChanged();
        return removed;
    }

    private static boolean valid(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && stack.getCount() <= stack.getMaxStackSize();
    }

    private static boolean sameExact(ItemStack first, ItemStack second) {
        return valid(first) && valid(second)
                && first.getCount() == second.getCount()
                && ItemStack.isSameItemSameComponents(first, second);
    }

    private static ItemStack copy(ItemStack stack) {
        return stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    /** Pure stack-ownership checks used by the startup self-test. */
    public static boolean selfTest() {
        ItemStack iron = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 8);
        ItemStack same = iron.copy();
        ItemStack partial = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 7);
        ItemStack gold = new ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 8);
        return sameExact(iron, same)
                && !sameExact(iron, partial)
                && !sameExact(iron, gold)
                && !sameExact(ItemStack.EMPTY, iron)
                && copy(iron) != iron
                && copy(ItemStack.EMPTY).isEmpty();
    }
}
