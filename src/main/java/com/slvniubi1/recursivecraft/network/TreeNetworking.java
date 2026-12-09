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

        registrar.playToClient(MachineWorkstationListPayload.TYPE, MachineWorkstationListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ClientBridge.machineWorkstations(payload)));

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
