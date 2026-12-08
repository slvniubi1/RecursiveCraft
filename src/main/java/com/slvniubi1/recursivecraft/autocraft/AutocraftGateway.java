package com.slvniubi1.recursivecraft.autocraft;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 自动合成入口（反射隔离层）。
 *
 * <p>与库存读取同样的策略：Refined Storage 的类型只出现在
 * {@code integration.RefinedStorageAutocrafting} 里，本类只用反射调用，
 * 保证 RS 缺席时不会触发类加载失败。</p>
 */
public final class AutocraftGateway {

    private static final String RS_BRIDGE =
            "com.slvniubi1.recursivecraft.integration.RefinedStorageAutocrafting";

    private static boolean unavailable;

    private AutocraftGateway() {}

    /** RS 未安装时返回 empty，调用方据此给出提示。 */
    public static Optional<AutocraftResult> submit(ServerPlayer player, Item item, long amount) {
        if (player == null || unavailable) return Optional.empty();
        if (!ModList.get().isLoaded("refinedstorage")) {
            unavailable = true;
            return Optional.empty();
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            Method submit = bridge.getMethod("submit", ServerPlayer.class, Item.class, long.class);
            return Optional.of((AutocraftResult) submit.invoke(null, player, item, amount));
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            unavailable = true;
            return Optional.empty();
        } catch (Throwable t) {
            return Optional.of(AutocraftResult.of(
                    AutocraftResult.Status.NO_COMPONENT, 0, 0));
        }
    }

    /**
     * 发起一次异步预演。回调必定在主线程执行。
     *
     * @return false 表示 RS 未安装、无法委托，此时回调不会被调用
     */
    public static boolean preview(ServerPlayer player, Item item, long amount,
                                  Consumer<AutocraftPreview> callback) {
        if (player == null || unavailable) return false;
        if (!ModList.get().isLoaded("refinedstorage")) {
            unavailable = true;
            return false;
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            Method preview = bridge.getMethod("preview",
                    ServerPlayer.class, Item.class, long.class, Consumer.class);
            preview.invoke(null, player, item, amount, callback);
            return true;
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            unavailable = true;
            return false;
        } catch (Throwable t) {
            callback.accept(AutocraftPreview.error(t.getClass().getSimpleName()));
            return true;
        }
    }

    /**
     * 查这些物品在 RS 网络里有没有样板。
     *
     * @return 空 Optional 表示查不到（RS 缺席、没有网络、网格未同步），
     *         此时界面不显示任何样板标记，不能当成「没有样板」
     */
    @SuppressWarnings("unchecked")
    public static Optional<Set<Item>> patterned(ServerPlayer player, Collection<Item> candidates) {
        if (player == null || candidates.isEmpty() || unavailable) return Optional.empty();
        if (!ModList.get().isLoaded("refinedstorage")) {
            unavailable = true;
            return Optional.empty();
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            Method method = bridge.getMethod("patternedAmong",
                    ServerPlayer.class, Collection.class);
            Object result = method.invoke(null, player, candidates);
            return result instanceof Set<?> set ? Optional.of((Set<Item>) set) : Optional.empty();
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            unavailable = true;
            return Optional.empty();
        } catch (Throwable t) {
            return Optional.empty();
        }
    }

    /** 读取网络样板的输入物品；RS 缺席 / 没有网络时返回空表。 */
    @SuppressWarnings("unchecked")
    public static Map<Item, List<ItemStack>> patternInputs(ServerPlayer player,
                                                           Collection<Item> items) {
        if (player == null || unavailable || items.isEmpty()) return Map.of();
        if (!ModList.get().isLoaded("refinedstorage")) {
            unavailable = true;
            return Map.of();
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            Method find = bridge.getMethod("patternInputs", ServerPlayer.class, Collection.class);
            Object result = find.invoke(null, player, items);
            return result instanceof Map<?, ?> map
                    ? (Map<Item, List<ItemStack>>) map : Map.of();
        } catch (Throwable t) {
            return Map.of();
        }
    }

    /** 附近没有网络、或 RS 缺席时返回空列表。 */
    @SuppressWarnings("unchecked")
    public static List<AutocraftTask> tasks(ServerPlayer player) {
        if (player == null || unavailable) return List.of();
        if (!ModList.get().isLoaded("refinedstorage")) {
            unavailable = true;
            return List.of();
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            Method tasks = bridge.getMethod("tasks", ServerPlayer.class);
            return (List<AutocraftTask>) tasks.invoke(null, player);
        } catch (Throwable t) {
            return List.of();
        }
    }

    /** 返回被取消的任务数；RS 缺席或没有网络时为 0。 */
    public static int cancelAll(ServerPlayer player) {
        if (player == null || unavailable) return 0;
        if (!ModList.get().isLoaded("refinedstorage")) {
            unavailable = true;
            return 0;
        }
        try {
            Class<?> bridge = Class.forName(RS_BRIDGE);
            Method cancel = bridge.getMethod("cancelAll", ServerPlayer.class);
            Object result = cancel.invoke(null, player);
            return result instanceof Integer i ? i : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 验证玩家准星指向的方块是否属于 RS 网络。 */
    public static boolean hasNetworkAt(ServerPlayer player, net.minecraft.core.BlockPos pos) {
        if (player == null || pos == null || unavailable
                || !ModList.get().isLoaded("refinedstorage")) return false;
        try {
            Class<?> bridge = Class.forName(
                    "com.slvniubi1.recursivecraft.integration.RefinedStorageStock");
            Method method = bridge.getMethod("hasNetworkAt",
                    net.minecraft.world.level.Level.class, net.minecraft.core.BlockPos.class);
            return Boolean.TRUE.equals(method.invoke(null, player.serverLevel(), pos));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean present() {
        return ModList.get().isLoaded("refinedstorage");
    }
}
