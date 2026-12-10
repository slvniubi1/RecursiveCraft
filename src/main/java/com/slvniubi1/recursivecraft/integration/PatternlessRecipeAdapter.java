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
 * requested output. Implementations perform network-side conversion; they must
 * not imply that a physical machine was operated unless they actually schedule it.</p>
 */
public interface PatternlessRecipeAdapter {
    /** Stable identifier used to prevent duplicate registrations. */
    String id();

    /** Preview this output, or return an ERROR result when it is not supported. */
    AutocraftPreview preview(Network network, ServerLevel level, Item target, long amount);

    /** Submit this output, or return an ERROR result when it is not supported. */
    AutocraftResult submit(Network network, ServerLevel level, Item target, long amount, Actor actor);
}
