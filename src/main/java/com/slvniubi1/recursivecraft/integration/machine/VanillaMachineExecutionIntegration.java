package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;

/** Registers native furnace execution only when Refined Storage is installed. */
public final class VanillaMachineExecutionIntegration {
    private VanillaMachineExecutionIntegration() {}

    public static void register() {
        register(Blocks.FURNACE);
        register(Blocks.BLAST_FURNACE);
        register(Blocks.SMOKER);
    }

    private static void register(net.minecraft.world.level.block.Block block) {
        var id = BuiltInRegistries.BLOCK.getKey(block);
        MachineExecutionAdapterRegistry.registerLifecycle(id, new VanillaFurnaceLifecycleAdapter());
        System.out.println("[RCC] Native furnace lifecycle adapter registered: " + id);
    }
}
