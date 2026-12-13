package com.slvniubi1.recursivecraft.integration;

import com.refinedmods.refinedstorage.api.autocrafting.Ingredient;
import com.refinedmods.refinedstorage.api.autocrafting.Pattern;
import com.refinedmods.refinedstorage.api.autocrafting.PatternLayout;
import com.refinedmods.refinedstorage.api.autocrafting.calculation.CancellationToken;
import com.refinedmods.refinedstorage.api.autocrafting.preview.Preview;
import com.refinedmods.refinedstorage.api.autocrafting.preview.PreviewItem;
import com.refinedmods.refinedstorage.api.autocrafting.preview.PreviewType;
import com.refinedmods.refinedstorage.api.autocrafting.preview.PreviewProvider;
import com.refinedmods.refinedstorage.api.autocrafting.status.TaskStatus;
import com.refinedmods.refinedstorage.api.autocrafting.task.TaskId;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.autocrafting.AutocraftingNetworkComponent;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.network.impl.autocrafting.TimeoutableCancellationToken;
import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.api.resource.ResourceKey;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.api.grid.Grid;
import com.refinedmods.refinedstorage.common.api.storage.PlayerActor;
import com.refinedmods.refinedstorage.common.api.support.network.item.NetworkItemContext;
import com.refinedmods.refinedstorage.common.api.support.resource.PlatformResourceKey;
import com.refinedmods.refinedstorage.common.grid.AbstractGridContainerMenu;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import com.slvniubi1.recursivecraft.autocraft.AutocraftTask;
import com.slvniubi1.recursivecraft.plan.BoundWorkstationStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Refined Storage 自动合成接入（0.4）。
 *
 * <p>核心是 {@link AutocraftingNetworkComponent#ensureTask}——RS 自己就会递归展开样板、
 * 扣除网络库存、把缺口拆成任务。本模组只负责把「想要多少」翻译过去，
 * 不做重复实现。</p>
 *
 * <p>两个必须注意的行为（实测 RS 2.0.9）：</p>
 * <ul>
 *   <li>{@code ensureTask} 的数量参数是本次要计算的合成量，不会自动扣掉
 *       网络里已有的目标物品。本类的 {@link #submitOn} 先扣除目标库存，
 *       所以对外语义仍是「保证网络里最终有这么多」。网络已有 3 个、要 5 个，
 *       只提交 2 个。</li>
 *   <li>目标物品没有对应样板时，{@code ensureTask} 直接抛
 *       {@code IllegalStateException("No pattern found for ...")}，
 *       不是返回 {@code MISSING_RESOURCES}。所以调用前必须先查
 *       {@link AutocraftingNetworkComponent#getPatternsByOutput}。</li>
 * </ul>
 *
 * <p>本类只在 refinedstorage 已加载时被反射加载。</p>
 */
public final class RefinedStorageAutocrafting {

    private RefinedStorageAutocrafting() {}

    /** 当前选中绑定工作站的网络；null 表示玩家尚未绑定工作站。 */
    private static Network selectedNetwork(ServerPlayer player) {
        BoundWorkstationStore.Station station = BoundWorkstationStore.selected(player);
        if (station == null || player == null || player.getServer() == null) return null;
        ServerLevel level = player.getServer().getLevel(
                net.minecraft.resources.ResourceKey.create(Registries.DIMENSION, station.dimension()));
        return level == null ? null : RsNetworks.at(level, station.pos());
    }

    /** 由 {@code AutocraftGateway} 反射调用。 */
    public static AutocraftResult submit(ServerPlayer player, Item item, long amount) {
        BoundWorkstationStore.Station selected = BoundWorkstationStore.selected(player);
        if (selected != null) {
            Network network = selectedNetwork(player);
            if (network == null) return AutocraftResult.of(AutocraftResult.Status.NO_NETWORK, 0, 0);
            return submitOn(network, player.serverLevel(), item, amount, new PlayerActor(player));
        }
        // 未绑定工作站时沿用当前网格 / 附近网络行为。
        PreviewProvider provider = gridProvider(player);
        if (provider != null) {
            Network menuNetwork = currentGridNetwork(player);
            if (menuNetwork != null) {
                return submitOn(menuNetwork, player.serverLevel(), item, amount, new PlayerActor(player));
            }
            return submitOnProvider(provider, player, item, amount);
        }
        Actor actor = new PlayerActor(player);
        return submitAt(player.serverLevel(), player.blockPosition(), item, amount, actor);
    }

    /** 玩家当前打开的原版/无线/便携网格；不是网格界面时返回 null。 */
    private static PreviewProvider gridProvider(ServerPlayer player) {
        if (player == null) return null;
        return player.containerMenu instanceof PreviewProvider provider ? provider : null;
    }

    // ------------------------------------------------------------------
    // 样板覆盖（0.9）：这棵树里哪些步骤 RS 已经能自动做
    // ------------------------------------------------------------------

    /**
     * 由 {@code AutocraftGateway} 反射调用。
     *
     * @return 候选物品中有样板的那些；无法判断（RS 缺席、网络未成形）时返回 {@code null}，
     *         界面据此不显示任何标记，避免把「查不到」说成「没有样板」
     */
    public static Set<Item> patternedAmong(ServerPlayer player, Collection<Item> candidates) {
        if (player == null) return null;
        if (BoundWorkstationStore.selected(player) != null) {
            Network selected = selectedNetwork(player);
            return selected == null ? null : patternedOn(selected, candidates);
        }
        // 未绑定时开着网格：用网格自己的那张网络，无线网格离基地再远也准
        if (player.containerMenu instanceof AbstractGridContainerMenu menu) {
            Grid grid = gridOf(menu);
            if (grid != null && grid.isGridActive()) {
                try {
                    return filterItems(grid.getAutocraftableResources(), candidates);
                } catch (RuntimeException ignored) {
                    // 网格正在关闭 / 网络重建
                }
            }
            // 网格读不到时不要拿「附近网络」冒充：那可能是另一张网络，会标错样板
            return null;
        }
        Network network = RsNetworks.find(player.serverLevel(), player.blockPosition());
        return network == null ? null : patternedOn(network, candidates);
    }

    /** 无头自检入口：精确读某个方块所属的网络（不按范围挑最大）。 */
    public static Set<Item> patternedAt(Level level, BlockPos pos, Collection<Item> candidates) {
        Network network = RsNetworks.at(level, pos);
        return network == null ? null : patternedOn(network, candidates);
    }

    private static Set<Item> patternedOn(Network network, Collection<Item> candidates) {
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return null;

        Set<Item> out = new HashSet<>();
        for (Item item : candidates) {
            if (!component.getPatternsByOutput(new ItemResource(item)).isEmpty()) {
                out.add(item);
            }
        }
        return out;
    }

    /** {@code Grid#getAutocraftableResources} 拿到的是一张全量集合，过滤成候选物品。 */
    private static Set<Item> filterItems(Set<PlatformResourceKey> resources,
                                         Collection<Item> candidates) {
        Set<Item> wanted = new HashSet<>(candidates);
        Set<Item> out = new HashSet<>();
        for (PlatformResourceKey key : resources) {
            if (key instanceof ItemResource resource && wanted.contains(resource.item())) {
                out.add(resource.item());
            }
        }
        return out;
    }

    /**
     * 从当前打开的 RS 网格菜单解析实际网络。无线终端不在玩家附近，
     * 必须从菜单持有的 NetworkItemContext 解析，不能按玩家坐标扫描。
     */
    private static Network currentGridNetwork(ServerPlayer player) {
        if (player == null || !(player.containerMenu instanceof AbstractGridContainerMenu menu)) {
            return null;
        }
        try {
            Field field = AbstractGridContainerMenu.class.getDeclaredField("grid");
            field.setAccessible(true);
            Object grid = field.get(menu);
            if (grid instanceof BlockEntity blockEntity) {
                return RsNetworks.at(player.serverLevel(), blockEntity.getBlockPos());
            }
            if (grid != null) {
                Field contextField = grid.getClass().getDeclaredField("context");
                contextField.setAccessible(true);
                Object context = contextField.get(grid);
                if (context instanceof NetworkItemContext networkContext) {
                    return networkContext.resolveNetwork().orElse(null);
                }
            }
        } catch (Throwable ignored) {
            // 网格关闭、字段变化或便携网格：按坐标回退
        }
        return null;
    }

    /**
     * {@code AbstractGridContainerMenu} 没有公开的 {@code getGrid()}，
     * 只能读私有字段。失败就退回按坐标找网络，不会影响主流程。
     */
    private static volatile Field gridField;

    private static Grid gridOf(AbstractGridContainerMenu menu) {
        try {
            Field field = gridField;
            if (field == null) {
                field = AbstractGridContainerMenu.class.getDeclaredField("grid");
                field.setAccessible(true);
                gridField = field;
            }
            return (Grid) field.get(menu);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 通过网格菜单提交。{@code startTask} 是 RS 自己给「开始合成」按钮用的入口，
     * 语义与 {@code ensureTask} 一致，但不需要我们先定位 Network 对象。
     *
     * <p>RS 的 {@code PreviewProvider#startTask} 只返回 {@code Optional<TaskId>}，
     * 失败原因被吞掉了；因此生产路径一定先做预览，这里返回空只可能是
     * 材料/样板在预览之后发生了变化。</p>
     */
    private static AutocraftResult submitOnProvider(PreviewProvider provider, ServerPlayer player,
                                                    Item item, long amount) {
        try {
            Optional<TaskId> task = provider.startTask(new ItemResource(item), amount,
                    new PlayerActor(player), false, new TimeoutableCancellationToken());
            if (task.isPresent()) {
                // 菜单路径拿不到样板数量，用 -1 表示「未知」
                return new AutocraftResult(AutocraftResult.Status.SUBMITTED, -1, -1, "");
            }
            return new AutocraftResult(AutocraftResult.Status.MISSING_RESOURCES, -1, -1,
                    "startTask 返回空（预览后材料或样板发生变化）");
        } catch (RuntimeException e) {
            return AutocraftResult.error(e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
    }

    /** 与 {@link #submit} 同一套逻辑，供无头自检直接指定位置与 Actor。 */
    static AutocraftResult submitAt(Level level, BlockPos center, Item item, long amount, Actor actor) {
        Network network = RsNetworks.find(level, center);
        if (network == null) {
            return AutocraftResult.of(AutocraftResult.Status.NO_NETWORK, 0, 0);
        }
        if (!(level instanceof ServerLevel serverLevel)) {
            return AutocraftResult.error("免样板合成只能在服务端世界执行");
        }
        return submitOn(network, serverLevel, item, amount, actor);
    }

    /** 在指定网络上提交；自检需要直接锁定某个网络对象时也走这里。 */
    static AutocraftResult submitOn(Network network, ServerLevel level, Item item,
                                    long amount, Actor actor) {
        if (network == null) {
            return AutocraftResult.of(AutocraftResult.Status.NO_NETWORK, 0, 0);
        }
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) {
            AutocraftResult crafting = PatternlessCrafting.submit(network, level, item, amount, actor);
            if (crafting.status() != AutocraftResult.Status.ERROR
                    || !crafting.detail().contains("没有样板，也没有匹配的原版工作台配方")) {
                return crafting;
            }
            return submitPatternless(network, level, item, amount, actor);
        }

        ItemResource resource = new ItemResource(item);
        List<Pattern> forTarget = component.getPatternsByOutput(resource);
        int total = component.getPatterns().size();
        if (forTarget.isEmpty()) {
            AutocraftResult crafting = PatternlessCrafting.submit(network, level, item, amount, actor);
            if (crafting.status() != AutocraftResult.Status.ERROR
                    || !crafting.detail().contains("没有样板，也没有匹配的原版工作台配方")) {
                return crafting;
            }
            return submitPatternless(network, level, item, amount, actor);
        }

        // RS 的 ensureTask 负责建任务和展开样板，但不会把网络里已有的目标物品
        // 当成“已满足”的最终数量；这里先把库存从请求量中扣掉，确保提交 N
        // 的结果是“补齐到 N”，而不是“再合成 N”。运行中的任务仍交给 ensureTask 合并。
        long requested = amount;
        StorageNetworkComponent storage = network.getComponent(StorageNetworkComponent.class);
        if (storage != null) {
            long stored = Math.max(0L, storage.get(resource));
            if (stored >= amount) return AutocraftResult.satisfied(stored);
            requested = Math.max(1L, amount - stored);
        }

        try {
            AutocraftingNetworkComponent.EnsureResult result =
                    component.ensureTask(resource, requested, actor, CancellationToken.NONE);
            return switch (result) {
                case TASK_CREATED -> AutocraftResult.of(
                        AutocraftResult.Status.SUBMITTED, forTarget.size(), total);
                case TASK_ALREADY_RUNNING -> AutocraftResult.of(
                        AutocraftResult.Status.ALREADY_RUNNING, forTarget.size(), total);
                case MISSING_RESOURCES -> AutocraftResult.of(
                        AutocraftResult.Status.MISSING_RESOURCES, forTarget.size(), total);
            };
        } catch (RuntimeException e) {
            return AutocraftResult.error(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static AutocraftResult submitPatternless(Network network, ServerLevel level,
                                                        Item item, long amount, Actor actor) {
        return PatternlessRecipeAdapters.submit(network, level, item, amount, actor);
    }

    private static AutocraftPreview previewPatternless(Network network, ServerLevel level,
                                                        Item item, long amount) {
        return PatternlessRecipeAdapters.preview(network, level, item, amount);
    }

    /**
     * 预演一次自动合成：不建任务、不扣材料，只回答「能不能做、缺什么、最多能做多少」。
     *
     * <p>RS 的 {@code getPreview} / {@code getMaxAmount} 都返回
     * {@link CompletableFuture}，在 RS 自己的线程池上执行；结果是不可变模型，
     * 通过 {@link MinecraftServer#execute} 切回主线程再交给回调。</p>
     *
     * <p>两个请求并行发出：不能写成「预览完成后再查上限」的串行链，
     * 否则在单线程执行器上会自我等待。</p>
     *
     * @param callback 必定在主线程执行
     */
    public static void preview(ServerPlayer player, Item item, long amount,
                               Consumer<AutocraftPreview> callback) {
        // 玩家选中绑定工作站后，预演必须针对该工作站所属网络。
        if (BoundWorkstationStore.selected(player) != null) {
            Network selected = selectedNetwork(player);
            if (selected == null) {
                callback.accept(AutocraftPreview.of(AutocraftPreview.Type.NO_NETWORK));
                return;
            }
            AutocraftingNetworkComponent component =
                    selected.getComponent(AutocraftingNetworkComponent.class);
            if (component == null || component.getPatternsByOutput(new ItemResource(item)).isEmpty()) {
                callback.accept(previewPatternless(selected, player.serverLevel(), item, amount));
                return;
            }
            ItemResource resource = new ItemResource(item);
            runPreview(player,
                    () -> component.getPreview(resource, amount, CancellationToken.NONE),
                    () -> component.getMaxAmount(resource, CancellationToken.NONE),
                    callback);
            return;
        }
        // 未绑定时沿用当前网格 / 附近网络。
        PreviewProvider provider = gridProvider(player);
        if (provider != null) {
            Network menuNetwork = currentGridNetwork(player);
            if (menuNetwork != null) {
                AutocraftingNetworkComponent component =
                        menuNetwork.getComponent(AutocraftingNetworkComponent.class);
                if (component == null || component.getPatternsByOutput(new ItemResource(item)).isEmpty()) {
                    callback.accept(previewPatternless(menuNetwork, player.serverLevel(), item, amount));
                    return;
                }
            } else if (player.containerMenu instanceof AbstractGridContainerMenu menu) {
                // A grid screen can remain open after its network disconnects. In that
                // state PreviewProvider returns an empty preview, which otherwise gets
                // translated into the misleading generic "no recipe" message.
                Grid grid = gridOf(menu);
                if (grid != null && !grid.isGridActive()) {
                    callback.accept(AutocraftPreview.of(AutocraftPreview.Type.NO_NETWORK));
                    return;
                }
            }
            ItemResource resource = new ItemResource(item);
            runPreview(player,
                    () -> provider.getPreview(resource, amount, CancellationToken.NONE),
                    () -> provider.getMaxAmount(resource, CancellationToken.NONE),
                    callback);
            return;
        }

        Network network = RsNetworks.find(player.serverLevel(), player.blockPosition());
        if (network == null) {
            callback.accept(AutocraftPreview.of(AutocraftPreview.Type.NO_NETWORK));
            return;
        }
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null || component.getPatternsByOutput(new ItemResource(item)).isEmpty()) {
            callback.accept(previewPatternless(network, player.serverLevel(), item, amount));
            return;
        }

        ItemResource resource = new ItemResource(item);

        runPreview(player,
                () -> component.getPreview(resource, amount, CancellationToken.NONE),
                () -> component.getMaxAmount(resource, CancellationToken.NONE),
                callback);
    }

    /**
     * 并行发起预览与上限查询，合并后切回主线程。
     *
     * <p>两个 future 必须都在 {@code thenCombine} 之前启动：串行链在单线程
     * 执行器上会自我等待。</p>
     */
    private static void runPreview(ServerPlayer player,
                                   Supplier<CompletableFuture<Optional<Preview>>> previewFactory,
                                   Supplier<CompletableFuture<Long>> maxFactory,
                                   Consumer<AutocraftPreview> callback) {
        // 只在调用线程读取玩家所属服务器；异步完成线程不再访问玩家对象。
        MinecraftServer server = player.getServer();
        if (server == null) {
            callback.accept(AutocraftPreview.of(AutocraftPreview.Type.CANCELLED));
            return;
        }
        CompletableFuture<AutocraftPreview> combined;
        try {
            CompletableFuture<Optional<Preview>> previewFuture = previewFactory.get();
            // 上限查询失败不影响主结论，降级成 -1
            CompletableFuture<Long> maxFuture = maxFactory.get().exceptionally(err -> -1L);
            combined = previewFuture.thenCombine(maxFuture, RefinedStorageAutocrafting::toModel);
        } catch (RuntimeException e) {
            callback.accept(AutocraftPreview.error(e.getClass().getSimpleName() + ": " + e.getMessage()));
            return;
        }

        combined.orTimeout(10, TimeUnit.SECONDS)
                .exceptionally(RefinedStorageAutocrafting::failed)
                .thenAccept(result -> {
                    try {
                        server.execute(() -> callback.accept(result));
                    } catch (RuntimeException ignored) {
                        // 服务端正在关闭，丢弃结果即可
                    }
                });
    }

    /** 供无头自检使用的同步版本；只在自检路径调用，会阻塞当前线程至多 timeoutMs。 */
    public static AutocraftPreview previewBlocking(Level level, BlockPos center, Item item, long amount,
                                            long timeoutMs) {
        return previewBlockingOn(RsNetworks.find(level, center), item, amount, timeoutMs);
    }

    /** 与 {@link #previewBlocking} 同一套逻辑，自检可直接锁定某个网络对象。 */
    static AutocraftPreview previewBlockingOn(Network network, Item item, long amount, long timeoutMs) {
        if (network == null) return AutocraftPreview.of(AutocraftPreview.Type.NO_NETWORK);
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return AutocraftPreview.of(AutocraftPreview.Type.NO_COMPONENT);

        ItemResource resource = new ItemResource(item);
        if (component.getPatternsByOutput(resource).isEmpty()) {
            return AutocraftPreview.of(AutocraftPreview.Type.NO_PATTERN);
        }
        try {
            CompletableFuture<Optional<Preview>> previewFuture =
                    component.getPreview(resource, amount, CancellationToken.NONE);
            CompletableFuture<Long> maxFuture = component
                    .getMaxAmount(resource, CancellationToken.NONE)
                    .exceptionally(err -> -1L);
            return previewFuture.thenCombine(maxFuture, RefinedStorageAutocrafting::toModel)
                    .get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return failed(e);
        }
    }

    private static AutocraftPreview toModel(Optional<Preview> optional, Long maxAmount) {
        if (optional == null || optional.isEmpty()) {
            return AutocraftPreview.of(AutocraftPreview.Type.NOT_AVAILABLE);
        }
        Preview preview = optional.get();
        List<AutocraftPreview.Entry> entries = new ArrayList<>();
        for (PreviewItem item : preview.items()) {
            entries.add(new AutocraftPreview.Entry(
                    label(item.resource()), item.available(), item.missing(), item.toCraft()));
        }
        AutocraftPreview.Type type = switch (preview.type()) {
            case SUCCESS -> AutocraftPreview.Type.SUCCESS;
            case MISSING_RESOURCES -> AutocraftPreview.Type.MISSING;
            case CYCLE_DETECTED -> AutocraftPreview.Type.CYCLE;
            case OVERFLOW -> AutocraftPreview.Type.OVERFLOW;
            case CANCELLED -> AutocraftPreview.Type.CANCELLED;
            case NOT_AVAILABLE -> AutocraftPreview.Type.NOT_AVAILABLE;
        };
        String detail = "";
        if (type == AutocraftPreview.Type.CYCLE) {
            detail = cycleText(preview.outputsOfPatternWithCycle());
        }
        return new AutocraftPreview(type, entries, maxAmount == null ? -1L : maxAmount, detail);
    }

    private static String cycleText(List<ResourceAmount> outputs) {
        if (outputs == null || outputs.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (ResourceAmount amount : outputs) {
            if (sb.length() > 0) sb.append(" → ");
            sb.append(label(amount.resource()));
        }
        return sb.toString();
    }

    /** 解包异步链上的异常，转成可展示的失败模型。 */
    private static AutocraftPreview failed(Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof java.util.concurrent.TimeoutException) {
            return AutocraftPreview.of(AutocraftPreview.Type.CANCELLED);
        }
        return AutocraftPreview.error(cause.getClass().getSimpleName()
                + (cause.getMessage() == null ? "" : ": " + cause.getMessage()));
    }

    /**
     * 读取网络里每个产物对应的样板输入物品（0.24）。
     *
     * <p>只取第一条有配方的样板：玩家在样板网格里通常只摆一条主线配方，
     * 多条样板时以第一条为准，并在界面里提示这是「网络样板」而非玩家选择的配方。</p>
     */
    public static java.util.Map<Item, List<ItemStack>> patternInputs(ServerPlayer player,
                                                                     Collection<Item> items) {
        java.util.Map<Item, List<ItemStack>> out = new java.util.HashMap<>();
        Network network = BoundWorkstationStore.selected(player) != null
                ? selectedNetwork(player)
                : currentGridNetwork(player);
        if (network == null && BoundWorkstationStore.selected(player) == null) {
            network = RsNetworks.find(player.serverLevel(), player.blockPosition());
        }
        if (network == null) return out;
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return out;

        for (Item item : items) {
            List<Pattern> patterns = component.getPatternsByOutput(new ItemResource(item));
            if (patterns.isEmpty()) continue;
            for (Pattern pattern : patterns) {
                PatternLayout layout = pattern.layout();
                if (layout == null || layout.ingredients().isEmpty()) continue;
                List<ItemStack> inputs = new ArrayList<>();
                for (Ingredient ing : layout.ingredients()) {
                    for (ResourceKey key : ing.inputs()) {
                        if (key instanceof ItemResource itemResource) {
                            ItemStack stack = itemResource.toItemStack();
                            if (!stack.isEmpty()) {
                                stack.setCount(1);
                                inputs.add(stack);
                            }
                        }
                    }
                }
                if (!inputs.isEmpty()) {
                    out.put(item, inputs);
                    break;
                }
            }
        }
        return out;
    }

    /** 列出网络里正在进行的任务；附近没有网络时返回空列表。 */
    public static List<AutocraftTask> tasks(ServerPlayer player) {
        Network network = BoundWorkstationStore.selected(player) != null
                ? selectedNetwork(player)
                : currentGridNetwork(player);
        if (network == null && BoundWorkstationStore.selected(player) == null) {
            network = RsNetworks.find(player.serverLevel(), player.blockPosition());
        }
        if (network == null) return List.of();
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return List.of();

        List<AutocraftTask> out = new ArrayList<>();
        for (TaskStatus status : component.getStatuses()) {
            out.add(new AutocraftTask(
                    label(status.info().resource()),
                    status.info().amount(),
                    status.state().name(),
                    percent(status.percentageCompleted())));
        }
        return out;
    }

    /** 取消网络里全部自动合成任务，返回取消数量。 */
    public static int cancelAll(ServerPlayer player) {
        Network network = BoundWorkstationStore.selected(player) != null
                ? selectedNetwork(player)
                : currentGridNetwork(player);
        if (network == null && BoundWorkstationStore.selected(player) == null) {
            network = RsNetworks.find(player.serverLevel(), player.blockPosition());
        }
        if (network == null) return 0;
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return 0;

        int count = component.getStatuses().size();
        if (count > 0) component.cancelAll();
        return count;
    }

    /**
     * 无头自检：直接走生产代码的提交入口（{@link #submitAt}），验证三条分支。
     *
     * <ol>
     *   <li>无样板物品 → 期望 {@code NO_PATTERN}，而不是抛异常；</li>
     *   <li>库存已覆盖的物品 → 期望能真正建出任务（{@code SUBMITTED}）；</li>
     *   <li>建出任务后 → {@code getStatuses()} 应能看到，{@code cancelAll()} 应能清掉。</li>
     * </ol>
     *
     * <p>无头环境无法编码样板，所以「有样板时的真实合成」仍需玩家在游戏内验证。</p>
     */
    public static String selfTest(Level level, BlockPos center, Item item) {
        Network network = RsNetworks.find(level, center);
        if (network == null) return "network=null";
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return "component=null";

        int patterns = component.getPatterns().size();
        int tasksBefore = component.getStatuses().size();

        AutocraftResult noPattern = submitAt(level, center, item, 1, Actor.EMPTY);
        // 网络里刚写入 64 钻石（由库存自检完成），这里请求「保证有 64 个」
        AutocraftResult covered = submitAt(level, center, Items.DIAMOND, 64, Actor.EMPTY);
        int tasksAfter = component.getStatuses().size();
        int forTarget = component.getPatternsByOutput(new ItemResource(item)).size();

        StringBuilder out = new StringBuilder();
        out.append("patterns=").append(patterns)
                .append(", forTarget=").append(forTarget)
                .append(", tasks=").append(tasksBefore)
                .append(", noPattern=").append(noPattern.status())
                .append(", covered=").append(covered.status())
                .append(", tasksAfter=").append(tasksAfter);
        if (covered.status() == AutocraftResult.Status.ERROR) {
            out.append(", coveredError=").append(covered.detail());
        }
        if (tasksAfter > 0) {
            out.append(", cancel=").append(cancelAll(level, center));
        }
        return out.toString();
    }

    /**
     * 无头自检：样板覆盖查询。注入样板后，期望「有样板的 = true、没有的 = false」。
     */
    public static String selfTestPatterns(Level level, BlockPos center, Item expected, Item absent) {
        Set<Item> set = patternedAt(level, center, List.of(expected, absent));
        if (set == null) return "null";
        return label(new ItemResource(expected)) + "=" + set.contains(expected)
                + ", " + label(new ItemResource(absent)) + "=" + set.contains(absent);
    }

    private static int cancelAll(Level level, BlockPos center) {        Network network = RsNetworks.find(level, center);
        if (network == null) return 0;
        AutocraftingNetworkComponent component =
                network.getComponent(AutocraftingNetworkComponent.class);
        if (component == null) return 0;
        int count = component.getStatuses().size();
        if (count > 0) component.cancelAll();
        return count;
    }

    /** RS 不同版本可能返回 0–1 或 0–100，这里统一成整数百分比 */
    private static int percent(double value) {
        double normalized = value <= 1.0D ? value * 100.0D : value;
        return (int) Math.round(Math.max(0.0D, Math.min(100.0D, normalized)));
    }

    private static String label(ResourceKey resource) {
        if (resource instanceof ItemResource itemResource) {
            ItemStack stack = itemResource.toItemStack();
            if (!stack.isEmpty()) return stack.getHoverName().getString();
        }
        return resource.toString();
    }
}
