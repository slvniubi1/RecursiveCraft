package com.slvniubi1.recursivecraft.integration.machine;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 可选模组机器远程 GUI 适配器注册表。
 *
 * <p>适配器必须自行创建适合远程访问的菜单；直接复用通常带距离校验的原版
 * MenuProvider 可能导致菜单立即关闭，因此这里不提供不安全的通用强制打开逻辑。</p>
 */
public final class MachineAdapterRegistry {
    @FunctionalInterface
    public interface RemoteGuiAdapter {
        /** 成功创建远程菜单并打开时返回 true。仅在服务端主线程调用。 */
        boolean open(ServerPlayer player, ServerLevel level, BlockPos pos, BlockEntity blockEntity);
    }

    private static final Map<ResourceLocation, RemoteGuiAdapter> GUI_ADAPTERS =
            new ConcurrentHashMap<>();

    private MachineAdapterRegistry() {}

    public static void registerRemoteGui(ResourceLocation blockId, RemoteGuiAdapter adapter) {
        if (blockId == null || adapter == null) throw new IllegalArgumentException("adapter arguments");
        GUI_ADAPTERS.put(blockId, adapter);
    }

    public static boolean hasRemoteGui(ResourceLocation blockId) {
        return blockId != null && GUI_ADAPTERS.containsKey(blockId);
    }

    public static boolean openRemoteGui(ServerPlayer player, ServerLevel level, BlockPos pos,
                                        ResourceLocation blockId, BlockEntity blockEntity) {
        RemoteGuiAdapter adapter = GUI_ADAPTERS.get(blockId);
        return adapter != null && adapter.open(player, level, pos, blockEntity);
    }
}
