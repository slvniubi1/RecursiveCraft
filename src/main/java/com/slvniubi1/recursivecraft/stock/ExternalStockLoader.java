package com.slvniubi1.recursivecraft.stock;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * 外部库存探测入口。
 *
 * <p>Refined Storage 是可选依赖：这里只做「模组是否加载」的判断，
 * 真正的 RS 类型引用被隔离在 {@code integration.RefinedStorageStock} 里，
 * 通过反射加载。这样即使整合包里没有 RS，本模组也能正常启动，
 * 不会在类加载阶段抛 NoClassDefFoundError。</p>
 */
public final class ExternalStockLoader {

    private static final String RS_BRIDGE = "com.slvniubi1.recursivecraft.integration.RefinedStorageStock";

    /** 一旦确认 RS 不可用（未安装 / 桥接类缺失），就不再重复尝试 */
    private static boolean rsUnavailable;

    private ExternalStockLoader() {}

    public static Optional<ExternalStock> refinedStorage(ServerPlayer player) {
        return refinedStorage(player, false);
    }

    /**
     * @param aggregate 0.13：是否合并当前网格网络与附近其它互不相连的网络
     */
    public static Optional<ExternalStock> refinedStorage(ServerPlayer player, boolean aggregate) {
        if (player == null || rsUnavailable) return Optional.empty();
        if (!ModList.get().isLoaded("refinedstorage")) {
            rsUnavailable = true;
            return Optional.empty();
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            // 0.8 起 find 会优先读玩家打开的网格菜单，再退回坐标扫描
            Method find = bridge.getMethod("find", ServerPlayer.class, boolean.class);
            Object result = find.invoke(null, player, aggregate);
            return Optional.ofNullable((ExternalStock) result);
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            // RS 在，但桥接类加载失败：说明版本 API 不兼容，静默降级
            rsUnavailable = true;
            return Optional.empty();
        } catch (Throwable t) {
            // 反射调用本身出错（例如 RS 尚未初始化网络能力）——只影响本次
            return Optional.empty();
        }
    }

    /** 仅用于 /rccraft stock 的提示文案 */
    public static boolean refinedStoragePresent() {
        return ModList.get().isLoaded("refinedstorage");
    }
}
