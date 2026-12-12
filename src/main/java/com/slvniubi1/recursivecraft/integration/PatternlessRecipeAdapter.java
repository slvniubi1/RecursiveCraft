package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

/**
 * Extension point for network-side, patternless recipe execution.
 *
 * <p>Adapters must return an ERROR preview/result when they do not handle the
 * requested output. {@link #preview} is a read-only probe: it must not mutate
 * network storage, world state, or machine state. The registry may call it before
 * submission, and the preview can become stale before {@link #submit} runs, so
 * submit implementations must revalidate the recipe and available resources.</p>
 *
 * <p>Implementations perform network-side conversion; they must not imply that a
 * physical machine was operated unless they actually schedule it.</p>
 */
public interface PatternlessRecipeAdapter {
    /** Stable identifier used to prevent duplicate registrations. */
    String id();

    /** Read-only preview; return ERROR only when this adapter does not support the output. */
    AutocraftPreview preview(Network network, ServerLevel level, Item target, long amount);

    /** Revalidate current state, then submit; do not rely on an earlier preview remaining valid. */
    AutocraftResult submit(Network network, ServerLevel level, Item target, long amount, Actor actor);
}
