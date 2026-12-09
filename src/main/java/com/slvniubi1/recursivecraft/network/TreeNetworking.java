package com.slvniubi1.recursivecraft.network;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import com.slvniubi1.recursivecraft.plan.BoundWorkstationStore;
import com.slvniubi1.recursivecraft.plan.BoundMachineStore;
import com.slvniubi1.recursivecraft.autocraft.AutocraftGateway;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.List;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * 网络通道注册。
 *
 * <ul>
 *   <li>客户端 → 服务端：合成树请求、自动合成提交请求</li>
 *   <li>服务端 → 客户端：整棵树快照、提交结果回执</li>
 * </ul>
 *
 * <p>提交请求直接走自定义通道，不再借用 {@code /rccraft auto} 命令。</p>
 */
public final class TreeNetworking {

    private TreeNetworking() {}

    private static void openBoundMachineGui(ServerPlayer player, String name) {
        BoundMachineStore.Machine machine = BoundMachineStore.get(player).stream()
                .filter(m -> m.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (machine == null) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("找不到这台绑定机器"), true);
            return;
        }
        var server = player.getServer();
        if (server == null) return;
        var dimensionKey = net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION, machine.dimension());
        var level = server.getLevel(dimensionKey);
        if (level == null || !level.hasChunkAt(machine.pos())) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "机器所在维度或区块当前不可用；为避免强制加载区块，已取消打开"), true);
            return;
        }
        var actualBlockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(level.getBlockState(machine.pos()).getBlock());
        if (!machine.blockId().equals(actualBlockId)) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "绑定位置的方块已改变，请重新绑定机器"), true);
            return;
        }
        var blockEntity = level.getBlockEntity(machine.pos());
        if (blockEntity == null) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "机器方块实体不存在或尚未加载"), true);
            return;
        }
        boolean opened;
        try {
            opened = com.slvniubi1.recursivecraft.integration.machine.MachineAdapterRegistry
                    .openRemoteGui(player, level, machine.pos(), machine.blockId(), blockEntity);
        } catch (Throwable error) {
            System.err.println("[RCC] remote machine GUI adapter failed for "
                    + machine.blockId() + ": " + error);
            opened = false;
        }
        if (!opened) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "这台机器尚未安装远程 GUI 适配器；不会强行打开不兼容的界面"), true);
        }
    }

    private static void inspectBoundMachine(ServerPlayer player, String name) {
        BoundMachineStore.Machine machine = BoundMachineStore.get(player).stream()
                .filter(m -> m.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (machine == null) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "查询失败",
                    List.of("找不到这台绑定机器。")));
            return;
        }
        var server = player.getServer();
        var level = server == null ? null : server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION, machine.dimension()));
        if (level == null || !level.hasChunkAt(machine.pos())) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "机器不可用",
                    List.of("机器所在维度或区块未加载。为避免强制加载区块，已停止查询。")));
            return;
        }
        var actualBlockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(level.getBlockState(machine.pos()).getBlock());
        if (!machine.blockId().equals(actualBlockId)) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "绑定已失效",
                    List.of("绑定位置的方块已改变，请重新绑定机器。")));
            return;
        }
        var blockEntity = level.getBlockEntity(machine.pos());
        if (blockEntity == null) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "机器不可用",
                    List.of("机器方块实体不存在。")));
            return;
        }
        try {
            var snapshot = com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .inspect(player, level, machine.pos(), machine.blockId(), blockEntity);
            if (snapshot == null) {
                PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "暂不支持读取",
                        List.of("该机器尚未注册状态/配方适配器。", "当前不会修改机器内容。")));
                return;
            }
            java.util.ArrayList<String> lines = new java.util.ArrayList<>();
            lines.add("状态：" + (snapshot.active() ? "运行中" : "空闲"));
            lines.add("进度：" + snapshot.progress() + " / " + snapshot.totalProgress());
            lines.add("输入槽：");
            snapshot.inputs().stream().limit(8).forEach(s ->
                    lines.add("  " + s.getHoverName().getString() + " × " + s.getCount()));
            lines.add("输出槽：");
            snapshot.outputs().stream().limit(8).forEach(s ->
                    lines.add("  " + s.getHoverName().getString() + " × " + s.getCount()));
            lines.add("可用配方：" + snapshot.availableRecipes().size());
            snapshot.availableRecipes().stream().limit(4).forEach(recipe ->
                    lines.add("  " + recipe.id() + "（" + recipe.durationTicks() + " tick）"));
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "读取成功 · 只读快照",
                    lines.stream().limit(12).toList()));
        } catch (Throwable error) {
            System.err.println("[RCC] machine status adapter failed for " + machine.blockId() + ": " + error);
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "读取失败",
                    List.of("机器适配器发生异常；请检查服务端日志。")));
        }
    }

    private static void inspectBoundMachine(ServerPlayer player, String name) {
        BoundMachineStore.Machine machine = BoundMachineStore.get(player).stream()
                .filter(m -> m.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (machine == null) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name, "找不到这台绑定机器", List.of()));
            return;
        }
        var server = player.getServer();
        var level = server == null ? null : server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION, machine.dimension()));
        if (level == null || !level.hasChunkAt(machine.pos())) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name,
                    "机器所在维度或区块未加载；为避免强制加载，已停止读取", List.of()));
            return;
        }
        var actualBlockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(level.getBlockState(machine.pos()).getBlock());
        if (!machine.blockId().equals(actualBlockId)) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name,
                    "绑定位置的方块已改变，请重新绑定", List.of()));
            return;
        }
        var blockEntity = level.getBlockEntity(machine.pos());
        if (blockEntity == null) {
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name,
                    "机器方块实体不存在或尚未加载", List.of()));
            return;
        }
        try {
            var snapshot = com.slvniubi1.recursivecraft.integration.machine.MachineRecipeAdapterRegistry
                    .inspect(player, level, machine.pos(), machine.blockId(), blockEntity);
            if (snapshot == null) {
                PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name,
                        "暂不支持读取：该机器尚未注册配方适配器",
                        List.of("机器方块：" + machine.blockId(), "当前仅支持已实现专用适配器的机器。")));
                return;
            }
            List<String> lines = new java.util.ArrayList<>();
            lines.add("运行状态：" + (snapshot.active() ? "运行中" : "空闲"));
            lines.add("加工进度：" + snapshot.progress() + " / " + snapshot.totalProgress()
                    + (snapshot.totalProgress() > 0 ? " (" + (snapshot.progress() * 100 / snapshot.totalProgress()) + "%)" : ""));
            lines.add("输入：");
            appendMachineStacks(lines, snapshot.inputs());
            lines.add("输出：");
            appendMachineStacks(lines, snapshot.outputs());
            lines.add("可用配方：");
            for (var recipe : snapshot.availableRecipes().stream().limit(6).toList()) {
                String resultText = recipe.results().stream().limit(2)
                        .map(stack -> stack.getHoverName().getString() + " ×" + stack.getCount())
                        .collect(java.util.stream.Collectors.joining(", "));
                lines.add(recipe.id() + " → " + (resultText.isEmpty() ? "无结果描述" : resultText)
                        + "；耗时 " + recipe.durationTicks() + " tick");
            }
            if (snapshot.availableRecipes().isEmpty()) lines.add("适配器未提供可用配方列表");
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name,
                    "读取成功 · " + machine.blockId(), lines));
        } catch (Throwable error) {
            System.err.println("[RCC] machine recipe adapter failed for " + machine.blockId() + ": " + error);
            PacketDistributor.sendToPlayer(player, new MachineStatusPayload(name,
                    "读取失败：机器适配器发生异常", List.of("请检查对应模组适配器日志。")));
        }
    }

    private static void appendMachineStacks(List<String> lines, List<net.minecraft.world.item.ItemStack> stacks) {
        int shown = 0;
        for (var stack : stacks) {
            if (stack == null || stack.isEmpty()) continue;
            if (shown++ >= 6) break;
            lines.add("  " + stack.getHoverName().getString() + " ×" + stack.getCount());
        }
        if (shown == 0) lines.add("  （空）");
        else if (stacks.size() > 6) lines.add("  ……");
    }

    public static void sendMachineWorkstations(ServerPlayer player) {
        List<MachineWorkstationListPayload.Entry> entries = BoundMachineStore.get(player).stream()
                .map(m -> new MachineWorkstationListPayload.Entry(m.name(), m.dimension().toString(),
                        m.pos().getX(), m.pos().getY(), m.pos().getZ(), m.blockId().toString()))
                .toList();
        BoundMachineStore.Machine selected = BoundMachineStore.selected(player);
        PacketDistributor.sendToPlayer(player, new MachineWorkstationListPayload(entries,
                selected == null ? "" : selected.name()));
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        // 通道版本 20：RS 网络管理与模组机器管理拆分为独立请求和列表
        // （0.24 为 17；0.25 / 0.26 / 0.27 纯客户端改动沿用 17）
        PayloadRegistrar registrar = event.registrar("20");

        registrar.playToServer(WorkstationActionPayload.TYPE, WorkstationActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (!(context.player() instanceof ServerPlayer player)) return;
                    switch (payload.action()) {
                        case "use" -> BoundWorkstationStore.select(player, payload.name());
                        case "remove" -> BoundWorkstationStore.remove(player, payload.name());
                        case "bind" -> {
                            HitResult hit = player.pick(8.0D, 0.0F, false);
                            if (hit instanceof BlockHitResult blockHit
                                    && hit.getType() == HitResult.Type.BLOCK
                                    && AutocraftGateway.hasNetworkAt(player, blockHit.getBlockPos())) {
                                BoundWorkstationStore.bind(player, payload.name(),
                                        player.serverLevel().dimension().location(), blockHit.getBlockPos());
                            }
                        }
                        default -> { }
                    }
                    List<WorkstationListPayload.Entry> entries = BoundWorkstationStore.get(player).stream()
                            .map(s -> new WorkstationListPayload.Entry(s.name(), s.dimension().toString(),
                                    s.pos().getX(), s.pos().getY(), s.pos().getZ()))
                            .toList();
                    BoundWorkstationStore.Station selected = BoundWorkstationStore.selected(player);
                    PacketDistributor.sendToPlayer(player, new WorkstationListPayload(entries,
                            selected == null ? "" : selected.name()));
                }));

        registrar.playToServer(MachineWorkstationActionPayload.TYPE, MachineWorkstationActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (!(context.player() instanceof ServerPlayer player)) return;
                    switch (payload.action()) {
                        case "use" -> BoundMachineStore.select(player, payload.name());
                        case "remove" -> BoundMachineStore.remove(player, payload.name());
                        case "open" -> openBoundMachineGui(player, payload.name());
                        case "inspect" -> inspectBoundMachine(player, payload.name());
                        default -> { }
                    }
                    sendMachineWorkstations(player);
                }));

        registrar.playToServer(RequestCraftTreePayload.TYPE, RequestCraftTreePayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.sendTree(player, payload.target(), payload.count(),
                                payload.list(), payload.aggregate(), payload.choices());
                    }
                }));

        registrar.playToServer(CompareRecipesPayload.TYPE, CompareRecipesPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.compare(player, payload.target(), payload.count(),
                                payload.recipeId());
                    }
                }));

        registrar.playToServer(CraftListActionPayload.TYPE, CraftListActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.listAction(player, payload);
                    }
                }));

        registrar.playToServer(CraftBatchActionPayload.TYPE, CraftBatchActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.craftBatchAction(player, payload);
                    }
                }));

        // 0.29：粘贴 JSON 导入批次库，客户端只做解析，合并仍由服务端权威执行
        registrar.playToServer(CraftBatchImportPayload.TYPE, CraftBatchImportPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.importCraftBatches(player, payload);
                    }
                }));

        registrar.playToServer(PatternPlanActionPayload.TYPE, PatternPlanActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.patternPlanAction(player, payload);
                    }
                }));

        registrar.playToServer(TaskActionPayload.TYPE, TaskActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.taskAction(player, payload);
                    }
                }));

        registrar.playToServer(RequestPatternMatchPayload.TYPE, RequestPatternMatchPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.patternMatch(player, payload);
                    }
                }));

        registrar.playToServer(RestockActionPayload.TYPE, RestockActionPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.restockAction(player, payload);
                    }
                }));

        registrar.playToServer(RequestOrderAuditPayload.TYPE, RequestOrderAuditPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.auditOrder(player, payload);
                    }
                }));

        registrar.playToServer(RequestBatchPreviewPayload.TYPE, RequestBatchPreviewPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.batchPreview(player, payload);
                    }
                }));

        registrar.playToServer(PlansToListPayload.TYPE, PlansToListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.plansToList(player, payload);
                    }
                }));

        registrar.playToServer(RequestAutocraftPayload.TYPE, RequestAutocraftPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        TreeService.submit(player, payload.target(), payload.count());
                    }
                }));

        registrar.playToClient(MachineStatusPayload.TYPE, MachineStatusPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.machineStatus(payload)));

        registrar.playToClient(MachineWorkstationListPayload.TYPE, MachineWorkstationListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.machineWorkstations(payload)));

        registrar.playToClient(MachineStatusPayload.TYPE, MachineStatusPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.machineStatus(payload)));

        registrar.playToClient(WorkstationListPayload.TYPE, WorkstationListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.workstations(payload)));

        registrar.playToClient(CraftTreePayload.TYPE, CraftTreePayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.open(payload)));

        registrar.playToClient(RecipeComparisonPayload.TYPE, RecipeComparisonPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.openCompare(payload)));

        registrar.playToClient(PatternPlanListPayload.TYPE, PatternPlanListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.plans(payload)));

        registrar.playToClient(PatternMatchPayload.TYPE, PatternMatchPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.patternMatch(payload)));

        registrar.playToClient(RestockListPayload.TYPE, RestockListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.restock(payload)));

        registrar.playToClient(CraftBatchListPayload.TYPE, CraftBatchListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.craftBatches(payload)));

        registrar.playToClient(OrderAuditPayload.TYPE, OrderAuditPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.orderAudit(payload)));

        registrar.playToClient(BatchPreviewPayload.TYPE, BatchPreviewPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.batchPreview(payload)));

        registrar.playToClient(TasksPayload.TYPE, TasksPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.tasks(payload)));

        registrar.playToClient(AutocraftReplyPayload.TYPE, AutocraftReplyPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.reply(payload)));
    }
}
