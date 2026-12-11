package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/**
 * Transaction destination for one real slot in a vanilla/Container-backed machine.
 *
 * <p>The adapter must construct one instance per physical input slot. Instances
 * for the same container and slot must not be duplicated in a transfer plan.</p>
 */
public final class ContainerMachineInputDestination implements MachineMaterialTransaction.Destination {
    private final Container container;
    private final int slot;

    public ContainerMachineInputDestination(Container container, int slot) {
        if (container == null || slot < 0 || slot >= container.getContainerSize()) {
            throw new IllegalArgumentException("invalid machine input slot");
        }
        this.container = container;
        this.slot = slot;
    }

    @Override
    public boolean canAccept(ItemStack stack) {
        if (stack == null || stack.isEmpty() || slot >= container.getContainerSize()) return false;
        ItemStack current = container.getItem(slot);
        if (current.isEmpty()) return stack.getCount() <= stack.getMaxStackSize();
        if (!ItemStack.isSameItemSameComponents(current, stack)) return false;
        long combined = (long) current.getCount() + stack.getCount();
        return combined <= Math.min(current.getMaxStackSize(), stack.getMaxStackSize());
    }

    @Override
    public ItemStack insert(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !canAccept(stack)) {
            return stack == null ? ItemStack.EMPTY : stack.copy();
        }
        ItemStack current = container.getItem(slot);
        if (current.isEmpty()) {
            container.setItem(slot, stack.copy());
            container.setChanged();
            return ItemStack.EMPTY;
        }
        ItemStack merged = current.copy();
        merged.grow(stack.getCount());
        container.setItem(slot, merged);
        container.setChanged();
        return ItemStack.EMPTY;
    }

    @Override
    public boolean sameTarget(MachineMaterialTransaction.Destination other) {
        return other instanceof ContainerMachineInputDestination destination
                && destination.container == container && destination.slot == slot;
    }

    @Override
    public ItemStack remove(ItemStack expected) {
        if (expected == null || expected.isEmpty() || slot >= container.getContainerSize()) {
            return ItemStack.EMPTY;
        }
        ItemStack current = container.getItem(slot);
        if (current.isEmpty() || !ItemStack.isSameItemSameComponents(current, expected)
                || current.getCount() < expected.getCount()) {
            return ItemStack.EMPTY;
        }
        ItemStack removed = current.copy();
        removed.setCount(expected.getCount());
        current.shrink(expected.getCount());
        container.setItem(slot, current.isEmpty() ? ItemStack.EMPTY : current);
        container.setChanged();
        return removed;
    }
}
