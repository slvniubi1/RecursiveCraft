package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.api.support.network.item.NetworkItemContext;
import com.refinedmods.refinedstorage.common.grid.AbstractGridContainerMenu;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.slvniubi1.recursivecraft.plan.BoundWorkstationStore;
import com.slvniubi1.recursivecraft.stock.ExternalStock;
import com.slvniubi1.recursivecraft.stock.MergedStock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Refined Storage 库存读取（0.2，0.8 起优先走网格菜单，0.13 支持多网络聚合）。
 *
 * <p>两条路径：</p>
 * <ol>
 *   <li><b>打开的网格</b>（有线 / 无线 / 便携）：直接读
 *       {@link AbstractGridContainerMenu} 里那份真实网络仓库。无线网格在基地
 *       几十格外使用时，按坐标扫描根本找不到网络，菜单路径才是正确的；</li>
 *   <li><b>没有开网格</b>：退回按玩家坐标扫描附近网络（0.4 的原有行为）。</li>
 * </ol>
 *
 * <p>0.13 的聚合模式会把「当前网格的网络」与玩家周围 16 格内其它互不相连的
 * 网络并成一张快照。网络对象按引用去重，所以同一条线缆被扫到多次也不会重复计数；
 * 当前网格的网络如果也在扫描范围内，会先被识别出来并跳过。</p>
 *
 * <p><b>聚合只用于规划。</b>RS 的自动合成只能提交到当前网格所在的网络，
 * 所以样板标记与提交路径都不做跨网络合并。</p>
 *
 * <p>本类只在 refinedstorage 已加载时被反射加载，因此可以直接引用 RS 类型。</p>
 */
public final class RefinedStorageStock implements ExternalStock {

    /** 一次最多聚合几张网络：再多就不像「基地里的几张网」了，也避免树标签过长 */
    static final int MAX_SOURCES = 8;

    private final Map<Item, Long> contents;
    private final String label;
    private final List<Source> sources;

    private RefinedStorageStock(Map<Item, Long> contents, String label) {
        this.contents = contents;
        this.label = label;
        this.sources = List.of(new Source(label, contents.size(), sum(contents)));
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public Map<Item, Long> contents() {
        return contents;
    }

    @Override
    public List<Source> sources() {
        return sources;
    }

    /**
     * 由 {@link com.slvniubi1.recursivecraft.stock.ExternalStockLoader} 反射调用。
     *
     * <p>先看玩家当前打开的是不是 RS 网格；不是的话再扫描附近网络。</p>
     */
    public static ExternalStock find(ServerPlayer player) {
        return find(player, false);
    }

    /**
     * 0.13 的统一入口。
     *
     * @param aggregate 是否把当前网格网络与附近其它网络合并
     */
    public static ExternalStock find(ServerPlayer player, boolean aggregate) {
        if (player == null) return null;
        // 玩家显式选择了绑定工作站时，以它为准；不可用时不静默退回当前网格。
        BoundWorkstationStore.Station selected = BoundWorkstationStore.selected(player);
        if (selected != null) {
            ServerLevel selectedLevel = player.getServer().getLevel(
                    ResourceKey.create(Registries.DIMENSION, selected.dimension()));
            if (selectedLevel == null) return null;
            Network selectedNetwork = RsNetworks.at(selectedLevel, selected.pos());
            if (selectedNetwork == null) return null;
            ExternalStock primary = snapshot(selectedNetwork, "工作站：" + selected.name());
            if (!aggregate) return primary;
            List<ExternalStock> parts = new ArrayList<>();
            if (!primary.contents().isEmpty()) parts.add(primary);
            List<Network> nearby = RsNetworks.findAll(selectedLevel, selected.pos(), MAX_SOURCES);
            int scanned = 0;
            for (Network network : nearby) {
                if (network == null || network == selectedNetwork) continue;
                ExternalStock part = snapshot(network, "");
                if (part.contents().isEmpty()) continue;
                scanned++;
                parts.add(new RefinedStorageStock(new HashMap<>(part.contents()),
                        "附近 RS 网络 #" + scanned));
            }
            if (parts.isEmpty()) return primary;
            if (parts.size() == 1) return parts.get(0);
            return MergedStock.of(parts, "工作站：" + selected.name() + " + "
                    + (parts.size() - 1) + " 网络");
        }

        Level level = player.serverLevel();

        AbstractGridContainerMenu menu = player.containerMenu instanceof AbstractGridContainerMenu m
                ? m : null;
        ExternalStock menuStock = menu == null ? null : fromGridMenu(menu);
        boolean useMenu = menuStock != null && !menuStock.contents().isEmpty();

        if (!aggregate) {
            if (useMenu) return menuStock;
            ExternalStock nearby = readAt(level, player.blockPosition());
            return nearby != null ? nearby : menuStock;
        }

        // 当前网格的网络：它可能在基地另一头（无线网格），也可能就在扫描范围里。
        // 识别出来是为了从「附近网络」里排除掉，避免同一张网络算两遍。
        Network menuNetwork = menu == null ? null : networkOf(menu, level);

        List<ExternalStock> parts = new ArrayList<>();
        if (useMenu) parts.add(menuStock);

        List<Network> nearby = RsNetworks.findAll(level, player.blockPosition(), MAX_SOURCES);
        int scanned = 0;
        for (Network network : nearby) {
            if (network == null || network == menuNetwork) continue;
            ExternalStock part = snapshot(network, "");
            // 空的子网络（例如独立的自动合成器）不该占一个来源名额
            if (part.contents().isEmpty()) continue;
            scanned++;
            parts.add(new RefinedStorageStock(new HashMap<>(part.contents()),
                    "RS 网络 #" + scanned));
        }

        if (parts.isEmpty()) return menuStock;
        if (parts.size() == 1) {
            return useMenu ? parts.get(0) : ExternalStock.of("RS 网络", parts.get(0).contents());
        }
        String label = useMenu
                ? "RS 网格 + " + (parts.size() - 1) + " 网络"
                : "RS 聚合 " + parts.size() + " 网络";
        return MergedStock.of(parts, label);
    }

    /** 兼容旧入口，等价于 {@link #find(ServerPlayer)}。 */
    public static ExternalStock findNearby(ServerPlayer player) {
        return find(player);
    }

    /**
     * 读玩家当前打开的网格所展示的那张网络。
     *
     * <p>用 {@code copyBackingList()} 而不是 {@code getViewList()}：
     * 后者会被搜索框、资源类型过滤，玩家搜了「铁」之后库存就只剩铁了。</p>
     *
     * @return 没开网格时返回 null；网格菜单尚未同步时返回空快照
     */
    private static ExternalStock fromGridMenu(AbstractGridContainerMenu menu) {
        try {
            Map<Item, Long> items = new HashMap<>();
            for (ResourceAmount amount : menu.getRepository().copyBackingList().copyState()) {
                if (amount.resource() instanceof ItemResource resource && amount.amount() > 0) {
                    items.merge(resource.item(), amount.amount(), RefinedStorageStock::saturatingAdd);
                }
            }
            return new RefinedStorageStock(items, "RS 网格");
        } catch (Throwable t) {
            // 菜单正在关闭 / 被其他模组替换：本次当作没开网格
            return null;
        }
    }

    /**
     * 识别网格菜单背后的 Network 对象，只用于聚合去重。
     *
     * <p>有线网格的 {@code grid} 字段就是方块实体本身，按坐标取网络即可；
     * 无线网格包着一层 {@link NetworkItemContext}，调用它的
     * {@code resolveNetwork()}。便携网格是独立磁盘存储，本来就不属于任何网络，
     * 识别失败返回 null 也不会造成重复计数。</p>
     */
    private static Network networkOf(AbstractGridContainerMenu menu, Level level) {
        Object grid = gridOf(menu);
        if (grid == null) return null;

        if (grid instanceof BlockEntity blockEntity) {
            return RsNetworks.at(level, blockEntity.getBlockPos());
        }

        try {
            Field context = grid.getClass().getDeclaredField("context");
            context.setAccessible(true);
            Object value = context.get(grid);
            if (value instanceof NetworkItemContext itemContext) {
                return itemContext.resolveNetwork().orElse(null);
            }
        } catch (Throwable ignored) {
            // API 变动 / 未知网格类型：当作识别不到，最多在扫描里多算一次
        }
        return null;
    }

    /** {@code AbstractGridContainerMenu#getGrid()} 不存在，只能读私有字段。 */
    private static volatile Field gridField;

    private static Object gridOf(AbstractGridContainerMenu menu) {
        try {
            Field field = gridField;
            if (field == null) {
                field = AbstractGridContainerMenu.class.getDeclaredField("grid");
                field.setAccessible(true);
                gridField = field;
            }
            return field.get(menu);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 检查指定方块是否仍属于有效 RS 网络，供玩家绑定时验证。 */
    public static boolean hasNetworkAt(Level level, BlockPos pos) {
        return level != null && pos != null && RsNetworks.at(level, pos) != null;
    }

    /** 从任意位置读取（无玩家时供自检使用） */
    public static ExternalStock readAt(Level level, BlockPos center) {
        Network network = RsNetworks.find(level, center);
        return network == null ? null : snapshot(network, "RS 网络");
    }

    /**
     * 读取范围内所有互不相连的网络并合并（0.13）。
     *
     * @return 没有网络时返回 null；只有一张时就是那张网络的普通快照
     */
    public static ExternalStock readAllAt(Level level, BlockPos center, int limit) {
        List<Network> networks = RsNetworks.findAll(level, center,
                Math.max(1, Math.min(MAX_SOURCES, limit)));
        if (networks.isEmpty()) return null;

        List<ExternalStock> parts = new ArrayList<>(networks.size());
        for (Network network : networks) {
            ExternalStock part = snapshot(network, "");
            if (part.contents().isEmpty()) continue;
            parts.add(part);
        }
        if (parts.isEmpty()) return null;
        if (parts.size() == 1) {
            return ExternalStock.of("RS 网络", parts.get(0).contents());
        }
        for (int i = 0; i < parts.size(); i++) {
            parts.set(i, ExternalStock.of("RS 网络 #" + (i + 1), parts.get(i).contents()));
        }
        return MergedStock.of(parts, "RS 聚合 " + parts.size() + " 网络");
    }

    /** 把一张网络读成快照；网络没有存储组件时返回空快照，而不是 null。 */
    private static ExternalStock snapshot(Network network, String label) {
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        Map<Item, Long> items = new HashMap<>();
        if (storage != null) {
            for (ResourceAmount amount : storage.getAll()) {
                if (amount.resource() instanceof ItemResource resource && amount.amount() > 0) {
                    items.merge(resource.item(), amount.amount(), RefinedStorageStock::saturatingAdd);
                }
            }
        }
        return new RefinedStorageStock(items, label);
    }

    private static long saturatingAdd(long a, long b) {
        if (b > 0 && a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        if (b < 0 && a < Long.MIN_VALUE - b) return Long.MIN_VALUE;
        return a + b;
    }

    private static long sum(Map<Item, Long> contents) {
        long sum = 0;
        for (long value : contents.values()) sum = saturatingAdd(sum, value);
        return sum;
    }

    /**
     * 无头自检：找到网络 → 向网络写入一个物品 → 读回快照，验证整条链路。
     *
     * @return 人类可读的结果描述
     */
    public static String selfTest(Level level, BlockPos center, Item item, long amount) {
        Network network = RsNetworks.find(level, center);
        if (network == null) return "network=null";

        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage == null) return "storage=null";

        ItemResource resource = new ItemResource(item);
        long inserted = storage.insert(resource, amount, Action.EXECUTE, Actor.EMPTY);
        long read = storage.get(resource);

        ExternalStock snapshot = readAt(level, center);
        long fromSnapshot = snapshot == null ? -1 : snapshot.contents().getOrDefault(item, 0L);

        // 用这份快照跑一次规划：钻石镐的钻石应当被网络库存抵掉，只剩原木
        com.slvniubi1.recursivecraft.plan.CraftPlanner.Plan plan =
                new com.slvniubi1.recursivecraft.plan.CraftPlanner(
                        level, null, snapshot == null ? null : snapshot.contents())
                        .run(new net.minecraft.world.item.ItemStack(
                                net.minecraft.world.item.Items.DIAMOND_PICKAXE), 1);
        StringBuilder remaining = new StringBuilder();
        plan.baseNeeded.forEach((key, qty) -> {
            if (remaining.length() > 0) remaining.append(", ");
            remaining.append(net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(key).getPath()).append(" x").append(qty);
        });

        return "inserted=" + inserted + ", read=" + read + ", snapshot=" + fromSnapshot
                + ", pickaxeNeeds=[" + remaining + "]";
    }

    /**
     * 0.13 聚合自检：两张互不相连的网络各放一种物品，验证合并结果 =
     * 各网络之和、来源数正确、没有把同一张网络算两遍。
     *
     * <p>调用方负责先把两张网络搭好并等它们成形；这里只往第二张网络注入
     * 一个只存在于它里面的物品，然后从第一张网络的位置做范围扫描。</p>
     */
    public static String aggregateSelfTest(Level level, BlockPos firstPos, BlockPos secondPos,
                                           Item marker, long amount) {
        Network first = RsNetworks.at(level, firstPos);
        Network second = RsNetworks.at(level, secondPos);
        if (first == null || second == null || first == second) {
            return "networks=" + (first != null) + "/" + (second != null)
                    + " distinct=" + (first != second);
        }

        StorageNetworkComponent secondStorage = second.getComponent(StorageNetworkComponent.class);
        if (secondStorage == null) return "storage2=null";
        long inserted = secondStorage.insert(new ItemResource(marker), amount,
                Action.EXECUTE, Actor.EMPTY);

        ExternalStock single = snapshot(first, "first");
        ExternalStock merged = readAllAt(level, firstPos, MAX_SOURCES);
        if (merged == null) return "merged=null";

        long before = single.contents().getOrDefault(marker, 0L);
        long after = merged.contents().getOrDefault(marker, 0L);
        boolean added = inserted > 0 && after - before >= inserted;

        List<Network> networks = RsNetworks.findAll(level, firstPos, MAX_SOURCES);
        long sum = 0;
        int active = 0;
        for (Network network : networks) {
            StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
            if (storage == null) continue;
            long networkTotal = 0;
            for (ResourceAmount resourceAmount : storage.getAll()) {
                if (resourceAmount.resource() instanceof ItemResource && resourceAmount.amount() > 0) {
                    networkTotal = saturatingAdd(networkTotal, resourceAmount.amount());
                }
            }
            if (networkTotal > 0) active++;
            sum = saturatingAdd(sum, networkTotal);
        }

        boolean sourcesOk = active >= 2 && merged.sources().size() == active;
        boolean sumOk = merged.total() == sum;
        boolean labelOk = merged.label().contains("聚合");

        boolean ok = added && sourcesOk && sumOk && labelOk;
        return (ok ? "OK" : "MISMATCH")
                + " networks=" + networks.size()
                + " active=" + active
                + " sources=" + merged.sources().size()
                + " inserted=" + inserted
                + " added=" + (after - before)
                + " merged=" + merged.total()
                + " sum=" + sum
                + " label=" + merged.label();
    }
}
