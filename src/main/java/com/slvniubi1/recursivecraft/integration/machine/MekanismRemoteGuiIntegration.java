package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Optional remote GUI bridge for Mekanism machines (0.38).
 *
 * <p>Mekanism is not linked at class-load time. Bound machines in the known
 * workstation set are opened through the tile's own {@code openGui(Player)} entry,
 * which is the same path used by the block's normal interaction. This keeps the
 * native menu, security checks and container synchronization in Mekanism's hands
 * instead of copying its menu classes.</p>
 */
public final class MekanismRemoteGuiIntegration {

    private static final List<String> MACHINES = List.of(
            "mekanism:energized_smelter",
            "mekanism:enrichment_chamber",
            "mekanism:crusher",
            "mekanism:osmium_compressor",
            "mekanism:combiner",
            "mekanism:purification_chamber",
            "mekanism:chemical_injection_chamber",
            "mekanism:metallurgic_infuser",
            "mekanism:formulaic_assemblicator"
    );

    private MekanismRemoteGuiIntegration() {}

    public static void register() {
        for (String id : MACHINES) {
            MachineAdapterRegistry.registerRemoteGui(ResourceLocation.parse(id),
                    MekanismRemoteGuiIntegration::open);
        }
    }

    private static boolean open(ServerPlayer player, ServerLevel level, BlockPos pos,
                                BlockEntity blockEntity) {
        if (blockEntity == null
                || !blockEntity.getClass().getName().startsWith("mekanism.common.tile.")) {
            return false;
        }
        try {
            Method hasGui = findMethod(blockEntity.getClass(), "hasGui");
            if (hasGui == null || !Boolean.TRUE.equals(hasGui.invoke(blockEntity))) return false;
            Method openGui = findMethod(blockEntity.getClass(), "openGui",
                    net.minecraft.world.entity.player.Player.class);
            if (openGui == null) return false;
            Object result = openGui.invoke(blockEntity, player);
            return result == InteractionResult.SUCCESS || result == InteractionResult.CONSUME;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... parameterTypes) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                Method method = current.getDeclaredMethod(name, parameterTypes);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }
}
