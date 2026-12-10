package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.common.api.support.network.InWorldNetworkNodeContainer;
import com.refinedmods.refinedstorage.common.api.support.network.NetworkNodeContainerProvider;
import com.refinedmods.refinedstorage.neoforge.api.RefinedStorageNeoForgeApi;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.BlockCapability;

import java.util.ArrayList;
import java.util.List;

/**
 * RS 网络定位（0.4 抽出，库存读取与自动合成共用）。
 *
 * <p>只依赖 RS 公开的 NeoForge 方块能力，不使用 mixin 或内部实现类。</p>
 *
 * <p>扫描范围内可能有多个互不相连的网络（例如基地里两套独立系统）。
 * 0.4 起不再「取第一个」，而是收集全部候选网络后按存储规模排序，
 * 取物品最丰富的那个——这通常是玩家的主网络。</p>
 */
final class RsNetworks {

    /** 水平扫描半径（格） */
    static final int HORIZONTAL_RANGE = 16;
    /** 垂直扫描半径（格） */
    static final int VERTICAL_RANGE = 8;

    private static BlockCapability<NetworkNodeContainerProvider, Direction> capability;
    private static boolean capabilityResolved;

    private RsNetworks() {}

    static BlockCapability<NetworkNodeContainerProvider, Direction> capability() {
        if (!capabilityResolved) {
            capabilityResolved = true;
            try {
                capability = RefinedStorageNeoForgeApi.INSTANCE.getNetworkNodeContainerProviderCapability();
            } catch (Throwable t) {
                capability = null;
            }
        }
        return capability;
    }

    /**
     * 从给定位置向外做一次立方体扫描，返回存储规模最大的网络。
     *
     * <p>先判断方块实体是否存在，再做能力查询——RS 的能力挂在方块实体上，
     * 这一步能过滤掉绝大多数空气方块。单次命令执行时扫描一次，不是每 tick。</p>
     */
    static Network find(Level level, BlockPos center) {
        List<Network> found = findAll(level, center, 1);
        return found.isEmpty() ? null : found.get(0);
    }

    /** 精确读取某个方块所属的网络（不做扫描） */
    static Network at(Level level, BlockPos pos) {
        // 绑定终端允许远程访问，但绝不为了远程查询强制加载区块。
        // 区块未加载时返回 null，由上层给出网络不可用提示。
        if (level == null || pos == null || !level.hasChunkAt(pos)) return null;
        BlockCapability<NetworkNodeContainerProvider, Direction> cap = capability();
        if (cap == null) return null;
        NetworkNodeContainerProvider provider = level.getCapability(cap, pos, null);
        if (provider == null) return null;
        for (InWorldNetworkNodeContainer container : provider.getContainers()) {
            Network network = container.getNode().getNetwork();
            if (network != null) return network;
        }
        return null;
    }

    /**
     * 收集扫描范围内所有互不相同的网络，按「物品种类数 → 物品总数」降序排列。
     * 同一网络会被多个方块重复命中，这里按对象去重。
     */
    static List<Network> findAll(Level level, BlockPos center, int limit) {
        List<Network> result = new ArrayList<>();
        BlockCapability<NetworkNodeContainerProvider, Direction> cap = capability();
        if (cap == null) return result;

        List<Network> seen = new ArrayList<>();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -HORIZONTAL_RANGE; dx <= HORIZONTAL_RANGE; dx++) {
            for (int dz = -HORIZONTAL_RANGE; dz <= HORIZONTAL_RANGE; dz++) {
                for (int dy = -VERTICAL_RANGE; dy <= VERTICAL_RANGE; dy++) {
                    cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    if (!level.hasChunkAt(cursor)) continue;
                    if (level.getBlockEntity(cursor) == null) continue;

                    NetworkNodeContainerProvider provider = level.getCapability(cap, cursor, null);
                    if (provider == null) continue;

                    for (InWorldNetworkNodeContainer container : provider.getContainers()) {
                        Network network = container.getNode().getNetwork();
                        if (network == null || seen.contains(network)) continue;
                        seen.add(network);
                    }
                }
            }
        }

        seen.sort((a, b) -> {
            int cmp = Integer.compare(kinds(b), kinds(a));
            if (cmp != 0) return cmp;
            return Long.compare(total(b), total(a));
        });
        for (int i = 0; i < seen.size() && i < limit; i++) {
            result.add(seen.get(i));
        }
        return result;
    }

    private static int kinds(Network network) {
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return 0;
        int count = 0;
        for (ResourceAmount amount : storage.getAll()) {
            if (amount.amount() > 0) count++;
        }
        return count;
    }

    private static long total(Network network) {
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return 0;
        long sum = 0;
        for (ResourceAmount amount : storage.getAll()) {
            if (amount.amount() > 0) sum = com.slvniubi1.recursivecraft.stock.ExternalStock
                    .saturatingAdd(sum, amount.amount());
        }
        return sum;
    }
}
