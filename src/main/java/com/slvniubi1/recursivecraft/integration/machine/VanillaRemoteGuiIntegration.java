package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * 无状态原版工作站的远程 GUI（0.33）。
 *
 * <p>工作台、切石机、锻造台、铁砧、砂轮、织布机、制图台本身没有需要同步的方块库存。
 * 这里用 {@code ContainerLevelAccess.NULL} 打开一个原版菜单：服务端菜单不再按距离
 * 校验 {@code stillValid}，客户端仍使用原版 MenuType，因此远程打开不会立即关闭。</p>
 *
 * <p>熔炉/高炉/烟熏炉/酿造台持有实际库存，需要方块实体的 ContainerData 代理；
 * 不在这里用距离校验会直接关窗的原版 MenuProvider，留到后续适配器处理。</p>
 */
public final class VanillaRemoteGuiIntegration {

    private VanillaRemoteGuiIntegration() {}

    public static void register() {
        register(Blocks.CRAFTING_TABLE, (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new CraftingMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(Blocks.CRAFTING_TABLE))).isPresent());

        register(Blocks.STONECUTTER, (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new StonecutterMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(Blocks.STONECUTTER))).isPresent());

        register(Blocks.SMITHING_TABLE, (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new SmithingMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(Blocks.SMITHING_TABLE))).isPresent());

        register(Blocks.ANVIL, anvil(Blocks.ANVIL));
        register(Blocks.CHIPPED_ANVIL, anvil(Blocks.CHIPPED_ANVIL));
        register(Blocks.DAMAGED_ANVIL, anvil(Blocks.DAMAGED_ANVIL));

        register(Blocks.GRINDSTONE, (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new GrindstoneMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(Blocks.GRINDSTONE))).isPresent());

        register(Blocks.LOOM, (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new LoomMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(Blocks.LOOM))).isPresent());

        register(Blocks.CARTOGRAPHY_TABLE, (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new CartographyTableMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(Blocks.CARTOGRAPHY_TABLE))).isPresent());
    }

    private static MachineAdapterRegistry.RemoteGuiAdapter anvil(Block block) {
        return (player, level, pos, blockEntity) ->
                player.openMenu(new SimpleMenuProvider(
                        (id, inventory, p) -> new AnvilMenu(id, inventory,
                                net.minecraft.world.inventory.ContainerLevelAccess.NULL),
                        title(block))).isPresent();
    }

    private static void register(Block block, MachineAdapterRegistry.RemoteGuiAdapter adapter) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        MachineAdapterRegistry.registerRemoteGui(id, adapter);
    }

    private static Component title(Block block) {
        return Component.translatable(block.getDescriptionId());
    }
}
