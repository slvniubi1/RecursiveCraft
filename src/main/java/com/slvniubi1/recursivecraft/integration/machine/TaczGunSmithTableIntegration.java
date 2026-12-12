package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

/**
 * Optional remote GUI bridge for TACZ gun/attachment workstations (0.39).
 *
 * <p>The TACZ table block entity already implements {@link MenuProvider}; its
 * menu's {@code stillValid} only checks that the player is alive, so opening the
 * provider from a validated bound-machine position is safe and uses TACZ's own
 * recipe and craft packets. TACZ classes are never linked at class-load time.</p>
 */
public final class TaczGunSmithTableIntegration {

    private static final List<String> TABLES = List.of(
            "tacz:gun_smith_table",
            "tacz:workbench_a",
            "tacz:workbench_b",
            "tacz:workbench_c"
    );

    private TaczGunSmithTableIntegration() {}

    public static void register() {
        for (String id : TABLES) {
            MachineAdapterRegistry.registerRemoteGui(ResourceLocation.parse(id),
                    TaczGunSmithTableIntegration::open);
        }
    }

    private static boolean open(ServerPlayer player, ServerLevel level, BlockPos pos,
                                BlockEntity blockEntity) {
        if (blockEntity == null
                || !blockEntity.getClass().getName().equals(
                        "com.tacz.guns.block.entity.GunSmithTableBlockEntity")) {
            return false;
        }
        if (!(blockEntity instanceof MenuProvider provider)) return false;
        try {
            return player.openMenu(provider).isPresent();
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }
}
