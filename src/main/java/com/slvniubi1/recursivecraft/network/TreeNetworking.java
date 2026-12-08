package com.slvniubi1.recursivecraft.network;

import net.minecraft.server.level.ServerPlayer;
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

    public static void register(RegisterPayloadHandlersEvent event) {
        // 通道版本 19：0.29 新增剪贴板批次导入
        // （0.28 为 18；0.29 前版本客户端不能连接此版本服务端）
        PayloadRegistrar registrar = event.registrar("19");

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
