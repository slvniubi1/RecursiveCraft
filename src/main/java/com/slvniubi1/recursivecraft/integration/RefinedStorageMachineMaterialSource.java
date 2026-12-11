package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.slvniubi1.recursivecraft.integration.machine.MachineMaterialTransaction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Real Refined Storage 2.x source for machine-material transactions.
 *
 * <p>All operations use the public StorageNetworkComponent storage contract:
 * SIMULATE before extraction, EXECUTE for the actual transfer, and EXECUTE
 * insertion for rollback. The caller must invoke this on the logical server
 * thread. No inventory snapshot is ever treated as a real item.</p>
 *
 * <p>ItemResource.ofItemStack is used instead of ItemResource(Item), so item
 * components are part of the resource identity and are preserved on transfer.</p>
 */
public final class RefinedStorageMachineMaterialSource
        implements MachineMaterialTransaction.Source {

    private final StorageNetworkComponent storage;

    private RefinedStorageMachineMaterialSource(StorageNetworkComponent storage) {
        this.storage = storage;
    }

    /**
     * Resolve a single nearby RS network without force-loading chunks. Ambiguous
     * locations are rejected rather than silently choosing between independent
     * storage systems.
     */
    public static RefinedStorageMachineMaterialSource nearby(Level level, BlockPos machinePosition) {
        if (level == null || machinePosition == null || !level.hasChunkAt(machinePosition)) {
            return null;
        }
        java.util.List<Network> networks = RsNetworks.findAll(level, machinePosition, 2);
        if (networks.size() != 1) return null;
        StorageNetworkComponent storage = networks.get(0).getComponent(StorageNetworkComponent.class);
        return storage == null ? null : new RefinedStorageMachineMaterialSource(storage);
    }

    /**
     * Resolve the exact network at an already-loaded machine position.
     * Does not scan or force-load chunks.
     */
    public static RefinedStorageMachineMaterialSource at(Level level, BlockPos networkPosition) {
        if (level == null || networkPosition == null || !level.hasChunkAt(networkPosition)) {
            return null;
        }
        Network network = RsNetworks.at(level, networkPosition);
        if (network == null) return null;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        return storage == null ? null : new RefinedStorageMachineMaterialSource(storage);
    }

    @Override
    public ItemStack simulateExtract(ItemStack requested) {
        if (!valid(requested)) return ItemStack.EMPTY;
        ItemResource resource = ItemResource.ofItemStack(requested);
        long amount = storage.extract(resource, requested.getCount(), Action.SIMULATE, Actor.EMPTY);
        return stackFor(resource, amount, requested.getCount());
    }

    @Override
    public ItemStack extract(ItemStack requested) {
        if (!valid(requested)) return ItemStack.EMPTY;
        ItemResource resource = ItemResource.ofItemStack(requested);
        long amount = storage.extract(resource, requested.getCount(), Action.EXECUTE, Actor.EMPTY);
        return stackFor(resource, amount, requested.getCount());
    }

    @Override
    public ItemStack restore(ItemStack stack) {
        if (!valid(stack)) return stack == null ? ItemStack.EMPTY : stack.copy();
        ItemResource resource = ItemResource.ofItemStack(stack);
        long inserted = storage.insert(resource, stack.getCount(), Action.EXECUTE, Actor.EMPTY);
        int accepted = (int) Math.max(0, Math.min((long) stack.getCount(), inserted));
        ItemStack remainder = stack.copy();
        remainder.shrink(accepted);
        return remainder;
    }

    /**
     * Check whether the complete output stack can be accepted without changing RS.
     * Used before removing verified output from a native machine.
     */
    public boolean canInsertFully(ItemStack stack) {
        if (!valid(stack)) return false;
        ItemResource resource = ItemResource.ofItemStack(stack);
        long accepted = storage.insert(resource, stack.getCount(), Action.SIMULATE, Actor.EMPTY);
        return accepted >= stack.getCount();
    }

    /**
     * Insert an output stack into RS and return the exact uninserted remainder.
     * The caller must retain or restore any non-empty remainder.
     */
    public ItemStack insert(ItemStack stack) {
        if (!valid(stack)) return stack == null ? ItemStack.EMPTY : stack.copy();
        ItemResource resource = ItemResource.ofItemStack(stack);
        long inserted = storage.insert(resource, stack.getCount(), Action.EXECUTE, Actor.EMPTY);
        int accepted = (int) Math.max(0, Math.min((long) stack.getCount(), inserted));
        ItemStack remainder = stack.copy();
        remainder.shrink(accepted);
        return remainder;
    }

    private static boolean valid(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && stack.getCount() <= stack.getMaxStackSize();
    }

    private static ItemStack stackFor(ItemResource resource, long amount, int requested) {
        int count = (int) Math.max(0, Math.min(Math.min(amount, requested), Integer.MAX_VALUE));
        if (count <= 0) return ItemStack.EMPTY;
        ItemStack result = resource.toItemStack(count);
        return result.isEmpty() ? ItemStack.EMPTY : result;
    }

    /** Pure API conversion checks; no network contents are modified. */
    public static boolean selfTest() {
        ItemStack plain = new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 7);
        ItemResource plainResource = ItemResource.ofItemStack(plain);
        ItemStack plainRoundTrip = plainResource.toItemStack(plain.getCount());

        ItemStack componentStack = new ItemStack(net.minecraft.world.item.Items.POTION, 1);
        ItemResource componentResource = ItemResource.ofItemStack(componentStack);
        ItemStack componentRoundTrip = componentResource.toItemStack(1);

        return !plainRoundTrip.isEmpty()
                && plainRoundTrip.getCount() == plain.getCount()
                && ItemStack.isSameItemSameComponents(plain, plainRoundTrip)
                && !componentRoundTrip.isEmpty()
                && ItemStack.isSameItemSameComponents(componentStack, componentRoundTrip);
    }
}
