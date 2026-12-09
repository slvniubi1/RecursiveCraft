package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional, reflection-only read adapter for Iron's Spells 'n Spellbooks.
 * No third-party classes are linked at class-load time, so the dependency remains optional.
 */
public final class IronsSpellbooksCauldronIntegration {
    private static final ResourceLocation CAULDRON =
            ResourceLocation.fromNamespaceAndPath("irons_spellbooks", "alchemist_cauldron");

    private IronsSpellbooksCauldronIntegration() {}

    public static void register() {
        MachineRecipeAdapterRegistry.register(CAULDRON,
                IronsSpellbooksCauldronIntegration::inspect);
    }

    private static MachineRecipeAdapterRegistry.MachineSnapshot inspect(
            ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity) {
        if (!blockEntity.getClass().getName().equals(
                "io.redspace.ironsspellbooks.block.alchemist_cauldron.AlchemistCauldronTile")) {
            return null;
        }
        try {
            Field inputField = blockEntity.getClass().getField("inputItems");
            Object rawInputs = inputField.get(blockEntity);
            if (!(rawInputs instanceof Iterable<?> slots)) return null;

            List<ItemStack> inputs = new ArrayList<>();
            List<String> details = new ArrayList<>();
            int slot = 0;
            for (Object value : slots) {
                if (value instanceof ItemStack stack && !stack.isEmpty()) {
                    inputs.add(stack.copy());
                    details.add("物品槽 " + (slot + 1) + "：" +
                            stack.getHoverName().getString() + " × " + stack.getCount());
                } else {
                    details.add("物品槽 " + (slot + 1) + "：空");
                }
                slot++;
            }

            Method getFluidAmount = blockEntity.getClass().getMethod("getFluidAmount");
            int totalFluid = ((Number) getFluidAmount.invoke(blockEntity)).intValue();
            Field inventoryField = blockEntity.getClass().getField("fluidInventory");
            Object inventory = inventoryField.get(blockEntity);
            Method fluidsMethod = inventory.getClass().getMethod("fluids");
            Object rawFluids = fluidsMethod.invoke(inventory);
            int fluidIndex = 0;
            if (rawFluids instanceof Iterable<?> fluids) {
                for (Object fluidStack : fluids) {
                    Method amountMethod = fluidStack.getClass().getMethod("getAmount");
                    Method fluidMethod = fluidStack.getClass().getMethod("getFluid");
                    int amount = ((Number) amountMethod.invoke(fluidStack)).intValue();
                    Fluid fluid = (Fluid) fluidMethod.invoke(fluidStack);
                    ResourceLocation fluidId = BuiltInRegistries.FLUID.getKey(fluid);
                    details.add("流体槽 " + (++fluidIndex) + "：" + fluidId + " · " + amount + " mB");
                }
            }
            if (fluidIndex == 0) details.add("流体库存：空");
            details.add("流体总量：" + totalFluid + " / 1000 mB");
            details.add("说明：只读快照；未读取或改变配方、物品和流体库存。");

            return new MachineRecipeAdapterRegistry.MachineSnapshot(
                    inputs, List.of(), 0, 0, totalFluid > 0, List.of(), details);
        } catch (ReflectiveOperationException | ClassCastException error) {
            throw new IllegalStateException("Unable to inspect Iron's Spells alchemist cauldron", error);
        }
    }
}
