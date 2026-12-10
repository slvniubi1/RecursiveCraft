package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;

/**
 * 无状态原版工作站的远程 GUI（0.33）。
 *
 * <p>工作台、切石机、锻造台、铁砧、砂轮、织布机、制图台本身没有需要同步的方块库存。
 * 这里用 {@code ContainerLevelAccess.NULL} 打开一个原版菜单：服务端菜单不再按距离
 * 校验 {@code stillValid}，客户端仍使用原版 MenuType，因此远程打开不会立即关闭。</p>
 *
 * <p>熔炉/高炉/烟熏炉/酿造台持有实际库存，用 {@link RemoteContainer} 关闭距离校验，
 * 并通过反射找到方块实体的 {@link ContainerData} 代理，让进度条与库存继续同步。</p>
 */
public final class VanillaRemoteGuiIntegration {

    private VanillaRemoteGuiIntegration() {}

    public static void register() {
        register(Blocks.FURNACE, furnaceMenu(Blocks.FURNACE, FurnaceKind.FURNACE));
        register(Blocks.BLAST_FURNACE, furnaceMenu(Blocks.BLAST_FURNACE, FurnaceKind.BLAST));
        register(Blocks.SMOKER, furnaceMenu(Blocks.SMOKER, FurnaceKind.SMOKER));
        register(Blocks.BREWING_STAND, (player, level, pos, blockEntity) -> {
            if (!(blockEntity instanceof Container container)) return false;
            ContainerData data = findContainerData(blockEntity);
            if (data == null) return false;
            return open(player, title(Blocks.BREWING_STAND), (id, inventory) ->
                    new BrewingStandMenu(id, inventory, new RemoteContainer(container),
                            new RemoteContainerData(data)));
        });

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

    private enum FurnaceKind { FURNACE, BLAST, SMOKER }

    private static MachineAdapterRegistry.RemoteGuiAdapter furnaceMenu(Block block, FurnaceKind kind) {
        return (player, level, pos, blockEntity) -> {
            if (!(blockEntity instanceof Container container)) return false;
            ContainerData data = findContainerData(blockEntity);
            if (data == null) return false;
            return open(player, title(block), (id, inventory) -> switch (kind) {
                case FURNACE -> new FurnaceMenu(id, inventory, new RemoteContainer(container),
                        new RemoteContainerData(data));
                case BLAST -> new BlastFurnaceMenu(id, inventory, new RemoteContainer(container),
                        new RemoteContainerData(data));
                case SMOKER -> new SmokerMenu(id, inventory, new RemoteContainer(container),
                        new RemoteContainerData(data));
            });
        };
    }

    @FunctionalInterface
    private interface MenuFactory {
        AbstractContainerMenu create(int id, Inventory inventory);
    }

    private static boolean open(ServerPlayer player, Component title, MenuFactory factory) {
        return player.openMenu(new SimpleMenuProvider(
                (id, inventory, p) -> factory.create(id, inventory), title)).isPresent();
    }

    /**
     * 找到方块实体里的 ContainerData。按字段类型查找，不依赖字段名，
     * 避免生产环境映射名变化；熔炉和酿造台都各只有一个 ContainerData 字段。
     */
    private static ContainerData findContainerData(BlockEntity blockEntity) {
        Class<?> type = blockEntity.getClass();
        while (type != null && type != Object.class) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != ContainerData.class) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(blockEntity);
                    if (value instanceof ContainerData data) return data;
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // 继续向上找；某些子类可能声明了同名辅助字段。
                }
            }
            type = type.getSuperclass();
        }
        return null;
    }

    /** 只取消距离校验，槽位读写仍然委托给真实方块实体。 */
    private static final class RemoteContainer implements Container {
        private final Container delegate;

        private RemoteContainer(Container delegate) {
            this.delegate = delegate;
        }

        @Override public int getContainerSize() { return delegate.getContainerSize(); }
        @Override public boolean isEmpty() { return delegate.isEmpty(); }
        @Override public ItemStack getItem(int slot) { return delegate.getItem(slot); }
        @Override public ItemStack removeItem(int slot, int amount) {
            return delegate.removeItem(slot, amount);
        }
        @Override public ItemStack removeItemNoUpdate(int slot) {
            return delegate.removeItemNoUpdate(slot);
        }
        @Override public void setItem(int slot, ItemStack stack) { delegate.setItem(slot, stack); }
        @Override public void setChanged() { delegate.setChanged(); }
        @Override public boolean stillValid(Player player) { return true; }
        @Override public void clearContent() { delegate.clearContent(); }
        @Override public int getMaxStackSize() { return delegate.getMaxStackSize(); }
        @Override public boolean canPlaceItem(int slot, ItemStack stack) {
            return delegate.canPlaceItem(slot, stack);
        }
    }

    private static final class RemoteContainerData implements ContainerData {
        private final ContainerData delegate;

        private RemoteContainerData(ContainerData delegate) {
            this.delegate = delegate;
        }

        @Override public int get(int index) { return delegate.get(index); }
        @Override public void set(int index, int value) { delegate.set(index, value); }
        @Override public int getCount() { return delegate.getCount(); }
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
