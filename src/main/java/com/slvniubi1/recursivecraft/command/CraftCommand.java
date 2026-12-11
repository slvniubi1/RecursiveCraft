package com.slvniubi1.recursivecraft.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.slvniubi1.recursivecraft.autocraft.AutocraftGateway;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import com.slvniubi1.recursivecraft.autocraft.AutocraftTask;
import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import com.slvniubi1.recursivecraft.plan.BoundWorkstationStore;
import com.slvniubi1.recursivecraft.stock.ExternalStock;
import com.slvniubi1.recursivecraft.stock.ExternalStockLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class CraftCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext buildContext) {
        dispatcher.register(Commands.literal("rccraft")
                .requires(src -> src.hasPermission(0))
                .then(Commands.literal("station")
                        .then(Commands.literal("bind")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(CraftCommand::bindStation)))
                        .then(Commands.literal("list")
                                .executes(CraftCommand::listStations))
                        .then(Commands.literal("use")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(CraftCommand::useStation)))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(CraftCommand::removeStation))))
                .then(Commands.literal("stock")
                        .executes(CraftCommand::showStock))
                .then(Commands.literal("profile")
                        .then(Commands.argument("item", ItemArgument.item(buildContext))
                                .executes(ctx -> profile(ctx, 1))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 99999))
                                        .executes(ctx -> profile(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.literal("tasks")
                        .executes(CraftCommand::showTasks))
                .then(Commands.literal("cancel")
                        .executes(CraftCommand::cancelTasks))
                .then(Commands.literal("auto")
                        .then(Commands.argument("item", ItemArgument.item(buildContext))
                                .executes(ctx -> autoCraft(ctx, 1))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 99999))
                                        .executes(ctx -> autoCraft(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.literal("preview")
                        .then(Commands.argument("item", ItemArgument.item(buildContext))
                                .executes(ctx -> preview(ctx, 1))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 99999))
                                        .executes(ctx -> preview(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.literal("tree")
                        .then(Commands.argument("item", ItemArgument.item(buildContext))
                                .executes(ctx -> openTree(ctx, 1))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 99999))
                                        .executes(ctx -> openTree(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"))))))
                .then(Commands.argument("item", ItemArgument.item(buildContext))
                        .executes(ctx -> execute(ctx, 1, true, false))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 99999))
                                .executes(ctx -> execute(ctx,
                                        IntegerArgumentType.getInteger(ctx, "count"), true, false))
                                .then(Commands.literal("backpack")
                                        .executes(ctx -> execute(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"),
                                                false, false)))
                                .then(Commands.literal("all")
                                        .executes(ctx -> execute(ctx,
                                                IntegerArgumentType.getInteger(ctx, "count"),
                                                true, true))))));
    }

    // ------------------------------------------------------------------
    // /rccraft tree <item> [count] —— 打开可视化合成树
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 工作站绑定：准星指向 RS 网络中的任意节点后登记
    // ------------------------------------------------------------------

    private static int bindStation(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("工作站绑定只能由玩家执行"));
            return 0;
        }
        String name = StringArgumentType.getString(ctx, "name");
        HitResult hit = player.pick(8.0D, 0.0F, false);
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
            ctx.getSource().sendFailure(Component.literal("请将准星对准 RS 网络中的方块（8 格内）"));
            return 0;
        }
        net.minecraft.core.BlockPos pos = blockHit.getBlockPos();
        if (!AutocraftGateway.hasNetworkAt(player, pos)) {
            ctx.getSource().sendFailure(Component.literal("准星所指方块不属于已连接的 RS 网络"));
            return 0;
        }
        boolean saved = BoundWorkstationStore.bind(player, name,
                player.serverLevel().dimension().location(), pos);
        if (!saved) {
            ctx.getSource().sendFailure(Component.literal("绑定失败：名称无效或已达到最多 "
                    + BoundWorkstationStore.MAX_STATIONS + " 个工作站"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("已绑定工作站「" + name
                + "」；使用 /rccraft station use " + name + " 切换"), false);
        return 1;
    }

    private static int listStations(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("工作站列表只能由玩家查看"));
            return 0;
        }
        List<BoundWorkstationStore.Station> stations = BoundWorkstationStore.get(player);
        if (stations.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "还没有绑定工作站。准星对准 RS 网络方块后执行 /rccraft station bind <名称>"), false);
            return 1;
        }
        BoundWorkstationStore.Station selected = BoundWorkstationStore.selected(player);
        ctx.getSource().sendSuccess(() -> Component.literal("已绑定工作站（"
                + stations.size() + "/" + BoundWorkstationStore.MAX_STATIONS + "）："), false);
        for (BoundWorkstationStore.Station station : stations) {
            boolean active = selected != null && selected.name().equals(station.name());
            String line = (active ? "▶ " : "  ") + station.name() + " — "
                    + station.dimension() + " @ " + station.pos().getX() + ", "
                    + station.pos().getY() + ", " + station.pos().getZ();
            ctx.getSource().sendSuccess(() -> Component.literal(line)
                    .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.GRAY), false);
        }
        return 1;
    }

    private static int useStation(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("工作站切换只能由玩家执行"));
            return 0;
        }
        String name = StringArgumentType.getString(ctx, "name");
        BoundWorkstationStore.Station station = BoundWorkstationStore.get(player).stream()
                .filter(s -> s.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (station == null) {
            ctx.getSource().sendFailure(Component.literal("没有名为「" + name + "」的绑定工作站"));
            return 0;
        }
        BoundWorkstationStore.select(player, station.name());
        ctx.getSource().sendSuccess(() -> Component.literal("当前工作站已切换为「"
                + station.name() + "」；后续库存规划与自动合成将使用它"), false);
        return 1;
    }

    private static int removeStation(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("工作站移除只能由玩家执行"));
            return 0;
        }
        String name = StringArgumentType.getString(ctx, "name");
        if (!BoundWorkstationStore.remove(player, name)) {
            ctx.getSource().sendFailure(Component.literal("没有名为「" + name + "」的绑定工作站"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal("已移除工作站「" + name + "」"), false);
        return 1;
    }

    private static int openTree(CommandContext<CommandSourceStack> ctx, int count)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ItemStack target = targetOf(ctx);

        if (target.isEmpty()) {
            source.sendFailure(Component.literal("无效的物品"));
            return 0;
        }

        Planned planned = planned(source, target, count, true, false);
        CraftPlanner.Plan plan = planned.plan();
        ExternalStock stock = planned.stock();
        if (plan.error != null) {
            source.sendFailure(Component.literal(plan.error));
            return 0;
        }

        ServerPlayer player = source.getPlayer();
        if (player == null) {
            // 控制台 / 命令方块没有客户端界面，退回聊天文本
            printPlan(source, plan);
            return 1;
        }

        PacketDistributor.sendToPlayer(player,
                CraftTreePayload.from(plan, target, count, null, stock));
        source.sendSuccess(() -> Component.literal("◈ 合成树已打开：" + plan.lines.size() + " 个节点")
                .withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    // ------------------------------------------------------------------
    // /rccraft <item> [count] [backpack] —— 出计划
    // ------------------------------------------------------------------

    /**
     * @param useExternal 是否尝试把附近 RS 网络的库存计入可用材料
     * @param aggregate   是否合并附近所有互不相连的网络（0.13）
     */
    private static int execute(CommandContext<CommandSourceStack> ctx, int count,
                               boolean useExternal, boolean aggregate)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ItemStack target = targetOf(ctx);

        if (target.isEmpty()) {
            source.sendFailure(Component.literal("无效的物品"));
            return 0;
        }

        CraftPlanner.Plan plan = plan(source, target, count, useExternal, aggregate);
        if (plan.error != null) {
            source.sendFailure(Component.literal(plan.error));
            return 0;
        }
        printPlan(source, plan);
        return 1;
    }

    private static CraftPlanner.Plan plan(CommandSourceStack source, ItemStack target,
                                          int count, boolean useExternal, boolean aggregate) {
        return planned(source, target, count, useExternal, aggregate).plan();
    }

    /** 出计划时顺手把库存快照带出来，`/rccraft tree` 的包需要来源明细。 */
    private record Planned(CraftPlanner.Plan plan, ExternalStock stock,
                           CraftPlanner.PlannerDiagnostics diagnostics) {}

    private static Planned planned(CommandSourceStack source, ItemStack target,
                                   int count, boolean useExternal, boolean aggregate) {
        ServerPlayer player = source.getPlayer();
        ExternalStock external = null;
        if (useExternal && player != null) {
            external = ExternalStockLoader.refinedStorage(player, aggregate).orElse(null);
        }
        CraftPlanner planner = new CraftPlanner(source.getLevel(), player,
                external == null ? null : external.contents());
        if (external != null) {
            planner.setStockLabel("背包 + " + external.label());
        }
        CraftPlanner.Plan result = planner.run(target, count);
        return new Planned(result, external, planner.diagnostics());
    }

    /** /rccraft profile：执行一次真实规划并输出本次规划器热点计数。 */
    private static int profile(CommandContext<CommandSourceStack> ctx, int count)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ItemStack target = targetOf(ctx);
        if (target.isEmpty()) {
            source.sendFailure(Component.literal("无效的物品"));
            return 0;
        }
        Planned planned = planned(source, target, count, true, false);
        CraftPlanner.Plan plan = planned.plan();
        CraftPlanner.PlannerDiagnostics d = planned.diagnostics();
        source.sendSuccess(() -> Component.literal("┌─ 规划性能诊断 · "
                + target.getHoverName().getString() + " × " + count)
                .withStyle(ChatFormatting.AQUA), false);
        if (plan.error != null) {
            source.sendSuccess(() -> Component.literal("│ 规划结果：" + plan.error)
                    .withStyle(ChatFormatting.RED), false);
        } else {
            source.sendSuccess(() -> Component.literal("│ 规划结果：成功")
                    .withStyle(ChatFormatting.GREEN), false);
        }
        source.sendSuccess(() -> Component.literal("│ 配方索引：" + d.indexedRecipes()
                + " 条（机器配方 " + d.machineRecipes() + "），索引耗时 "
                + String.format(java.util.Locale.ROOT, "%.3f", d.indexNanos() / 1_000_000.0)
                + " ms").withStyle(ChatFormatting.GRAY), false);
        source.sendSuccess(() -> Component.literal("│ 规划耗时："
                + String.format(java.util.Locale.ROOT, "%.3f", d.planningNanos() / 1_000_000.0)
                + " ms（含递归展开与渲染）")
                .withStyle(ChatFormatting.GRAY), false);
        source.sendSuccess(() -> Component.literal("│ 展开节点：" + d.expansions()
                + "，候选评估：" + d.candidateEvaluations()
                + "，输出行数：" + d.renderedLines())
                .withStyle(ChatFormatting.GRAY), false);
        source.sendSuccess(() -> Component.literal("│ 候选缓存：命中 " + d.candidateCacheHits()
                + " / 未命中 " + d.candidateCacheMisses()
                + "；原料评估缓存：命中 " + d.inputCacheHits()
                + " / 未命中 " + d.inputCacheMisses())
                .withStyle(ChatFormatting.GRAY), false);
        source.sendSuccess(() -> Component.literal("│ Ingredient 快照缓存：命中 "
                + d.ingredientCacheHits() + " / 未命中 " + d.ingredientCacheMisses()
                + "；原料选择缓存：命中 " + d.chosenInputCacheHits()
                + " / 未命中 " + d.chosenInputCacheMisses())
                .withStyle(ChatFormatting.GRAY), false);
        source.sendSuccess(() -> Component.literal("└─ 详细合成树请使用 /rccraft tree "
                + target.getItem() + " " + count).withStyle(ChatFormatting.DARK_GRAY), false);
        return 1;
    }

    private static void printPlan(CommandSourceStack source, CraftPlanner.Plan plan) {
        String stockNote = plan.stockLabel + "（" + plan.stockKinds + " 种物品）";
        source.sendSuccess(() -> Component.literal("┌─ 合成树 ")
                .withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal("(递归展开，库存 = " + stockNote + ")")
                        .withStyle(ChatFormatting.DARK_GRAY)), false);

        for (CraftPlanner.Line line : plan.lines) {
            MutableComponent prefix = Component.literal("│ " + "  ".repeat(Math.max(0, line.depth() - 1)))
                    .withStyle(ChatFormatting.DARK_GRAY);
            if (line.kind() == CraftPlanner.Kind.CRAFT) {
                prefix.append(Component.literal("├ ").withStyle(ChatFormatting.DARK_GRAY));
            } else if (line.kind() == CraftPlanner.Kind.BASE) {
                prefix.append(Component.literal("◆ ").withStyle(ChatFormatting.YELLOW));
            } else if (line.kind() == CraftPlanner.Kind.STOCK) {
                prefix.append(Component.literal("● ").withStyle(ChatFormatting.GREEN));
            } else if (line.kind() == CraftPlanner.Kind.CYCLE) {
                prefix.append(Component.literal("↺ ").withStyle(ChatFormatting.RED));
            } else if (line.kind() == CraftPlanner.Kind.REPEAT) {
                prefix.append(Component.literal("↑ ").withStyle(ChatFormatting.DARK_GRAY));
            } else {
                prefix.append(Component.literal("▶ ").withStyle(ChatFormatting.GOLD));
            }
            MutableComponent full = prefix.append(line.text());
            source.sendSuccess(() -> full, false);
        }

        if (plan.truncated) {
            source.sendSuccess(() -> Component.literal("│ … 输出过长，已截断")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        }

        source.sendSuccess(() -> Component.literal("└─ 还缺的材料 ")
                .withStyle(ChatFormatting.DARK_GRAY), false);

        if (plan.baseNeeded.isEmpty()) {
            source.sendSuccess(() -> Component.literal("   ✓ " + plan.stockLabel + "里的材料已经够了，直接合成即可")
                    .withStyle(ChatFormatting.GREEN), false);
        } else {
            printMissing(source, plan);
        }

        if (!plan.stationUses.isEmpty()) {
            StringBuilder stations = new StringBuilder();
            plan.stationUses.forEach((station, times) -> {
                if (stations.length() > 0) stations.append(" · ");
                stations.append(station).append(" ").append(times).append(" 次");
                String fuel = plan.stationFuel.get(station);
                if (fuel != null) stations.append("（").append(fuel).append("）");
            });
            source.sendSuccess(() -> Component.literal("   ⚒ " + stations)
                    .withStyle(ChatFormatting.DARK_AQUA), false);
        }
    }

    private static void printMissing(CommandSourceStack source, CraftPlanner.Plan plan) {
        for (Map.Entry<Item, Long> e : plan.baseNeeded.entrySet()) {
            MutableComponent row = Component.literal("   • ")
                    .withStyle(ChatFormatting.DARK_GRAY)
                    .append(new ItemStack(e.getKey()).getHoverName().copy().withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(" × " + e.getValue()).withStyle(ChatFormatting.WHITE));
            source.sendSuccess(() -> row, false);
        }
    }

    // ------------------------------------------------------------------
    // /rccraft auto <item> [count] —— 先预演，通过后交给 RS 自动合成
    // ------------------------------------------------------------------

    private static int autoCraft(CommandContext<CommandSourceStack> ctx, int count)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("/rccraft auto 只能由玩家执行（需要在 RS 网络旁边）"));
            return 0;
        }
        if (!AutocraftGateway.present()) {
            source.sendFailure(Component.literal("未安装 Refined Storage，无法提交自动合成任务"));
            return 0;
        }

        ItemStack target = targetOf(ctx);
        if (target.isEmpty()) {
            source.sendFailure(Component.literal("无效的物品"));
            return 0;
        }
        Item item = target.getItem();
        String name = target.getHoverName().getString();

        // 预览在 RS 线程池算，回调已由网关切回主线程
        boolean started = AutocraftGateway.preview(player, item, count, preview -> {
            if (player.hasDisconnected()) return;
            if (preview.canSubmit()) {
                submitNow(source, player, item, name, count);
            } else {
                printPreview(source, name, count, preview);
                source.sendSuccess(() -> Component.literal("   已中止，未提交任务")
                        .withStyle(ChatFormatting.DARK_GRAY), false);
            }
        });
        if (!started) {
            source.sendFailure(Component.literal("RS 自动合成接口不可用（版本不兼容）"));
            return 0;
        }

        // 计算是异步的，先给一条即时反馈
        source.sendSuccess(() -> Component.literal("… 正在预演 " + name + " × " + count)
                .withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** 预览通过后真正提交，并渲染提交结果。 */
    private static void submitNow(CommandSourceStack source, ServerPlayer player,
                                  Item item, String name, int count) {
        Optional<AutocraftResult> submitted = AutocraftGateway.submit(player, item, count);
        if (submitted.isEmpty()) {
            source.sendFailure(Component.literal("RS 自动合成接口不可用（版本不兼容）"));
            return;
        }

        AutocraftResult result = submitted.get();
        switch (result.status()) {
            case SUBMITTED -> {
                MutableComponent line = Component.literal("✓ 已提交自动合成：")
                        .withStyle(ChatFormatting.GREEN)
                        .append(Component.literal(name + " × " + count).withStyle(ChatFormatting.WHITE));
                if (result.patternsForTarget() >= 0) {
                    line.append(Component.literal("（匹配样板 " + result.patternsForTarget()
                            + " / 网络共 " + result.patternsTotal() + " 个）")
                            .withStyle(ChatFormatting.DARK_GRAY));
                }
                source.sendSuccess(() -> line, false);
                source.sendSuccess(() -> Component.literal("   用 /rccraft tasks 查看进度")
                        .withStyle(ChatFormatting.DARK_GRAY), false);
            }
            case ALREADY_SATISFIED -> {
                long stored = 0L;
                try { stored = Long.parseLong(result.detail()); } catch (NumberFormatException ignored) { }
                final long available = stored;
                source.sendSuccess(() -> Component.literal("✓ 网络已有 " + name + " ×" + available
                                + "，满足请求 ×" + count + "，无需合成")
                        .withStyle(ChatFormatting.GREEN), false);
            }
            case ALREADY_RUNNING -> {
                source.sendSuccess(() -> Component.literal("○ 已有同类任务在运行，RS 会合并数量")
                        .withStyle(ChatFormatting.YELLOW), false);
                source.sendSuccess(() -> Component.literal("   目标：" + name + " × " + count)
                        .withStyle(ChatFormatting.GRAY), false);
            }
            case NO_PATTERN -> {
                source.sendFailure(Component.literal("RS 网络里没有「" + name + "」的样板"));
                source.sendSuccess(() -> Component.literal("   网络当前共 " + result.patternsTotal()
                                + " 个样板，没有一个产出该物品")
                        .withStyle(ChatFormatting.GRAY), false);
                source.sendSuccess(() -> Component.literal("   需要先在样板终端编码样板并放进样板供应器")
                        .withStyle(ChatFormatting.GRAY), false);
            }
            case MISSING_RESOURCES -> {
                source.sendFailure(Component.literal("网络材料不足，RS 算不出可执行的合成方案"));
                ItemStack target = new ItemStack(item);
                CraftPlanner.Plan fallback = plan(source, target, count, true, false);
                if (fallback.error == null && !fallback.baseNeeded.isEmpty()) {
                    source.sendSuccess(() -> Component.literal("   本模组按原版配方算出的缺口：")
                            .withStyle(ChatFormatting.DARK_GRAY), false);
                    printMissing(source, fallback);
                }
            }
            case NO_NETWORK -> {
                source.sendFailure(Component.literal("附近 16 格内没有找到已成网的 RS 控制网络"));
                source.sendSuccess(() -> Component.literal("   提示：需要站在 controller / 存储方块旁边，且网络已供电")
                        .withStyle(ChatFormatting.DARK_GRAY), false);
            }
            case NO_COMPONENT -> source.sendFailure(
                    Component.literal("该网络缺少自动合成组件（网络可能未成形）"));
            case ERROR -> source.sendFailure(Component.literal("RS 拒绝执行：" + result.detail()));
            default -> source.sendFailure(Component.literal("提交失败：" + result.status()));
        }
    }

    // ------------------------------------------------------------------
    // /rccraft preview <item> [count] —— 只预演，不提交
    // ------------------------------------------------------------------

    private static int preview(CommandContext<CommandSourceStack> ctx, int count)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("/rccraft preview 只能由玩家执行（需要在 RS 网络旁边）"));
            return 0;
        }
        if (!AutocraftGateway.present()) {
            source.sendFailure(Component.literal("未安装 Refined Storage，无法预演自动合成"));
            return 0;
        }

        ItemStack target = targetOf(ctx);
        if (target.isEmpty()) {
            source.sendFailure(Component.literal("无效的物品"));
            return 0;
        }
        Item item = target.getItem();
        String name = target.getHoverName().getString();

        boolean started = AutocraftGateway.preview(player, item, count, preview -> {
            if (player.hasDisconnected()) return;
            printPreview(source, name, count, preview);
        });
        if (!started) {
            source.sendFailure(Component.literal("RS 自动合成接口不可用（版本不兼容）"));
            return 0;
        }

        source.sendSuccess(() -> Component.literal("… 正在预演 " + name + " × " + count)
                .withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** 把预览结果渲染成聊天栏报告。 */
    private static void printPreview(CommandSourceStack source, String name, int count,
                                     AutocraftPreview preview) {
        source.sendSuccess(() -> Component.literal("┌─ 预演 · " + name + " × " + count)
                .withStyle(ChatFormatting.DARK_GRAY), false);

        switch (preview.type()) {
            case SUCCESS -> {
                source.sendSuccess(() -> Component.literal("│  ✓ 材料齐备，可以提交")
                        .withStyle(ChatFormatting.GREEN), false);
                if (preview.craftKinds() > 0) {
                    source.sendSuccess(() -> Component.literal("│  计划合成 "
                                    + preview.craftKinds() + " 种中间产物")
                            .withStyle(ChatFormatting.GRAY), false);
                }
            }
            case MISSING -> {
                List<AutocraftPreview.Entry> missing = preview.missingEntries();
                source.sendSuccess(() -> Component.literal("│  ✗ 缺 " + missing.size() + " 种材料")
                        .withStyle(ChatFormatting.RED), false);
                missing.stream().limit(8).forEach(e -> {
                    MutableComponent row = Component.literal("│   ◆ ")
                            .withStyle(ChatFormatting.DARK_GRAY)
                            .append(Component.literal(e.label()).withStyle(ChatFormatting.AQUA))
                            .append(Component.literal("  已有 " + e.available()
                                    + " / 缺 " + e.missing()).withStyle(ChatFormatting.WHITE));
                    source.sendSuccess(() -> row, false);
                });
                if (missing.size() > 8) {
                    source.sendSuccess(() -> Component.literal("│   · … 其余 "
                                    + (missing.size() - 8) + " 种略")
                            .withStyle(ChatFormatting.DARK_GRAY), false);
                }
                if (preview.craftKinds() > 0) {
                    source.sendSuccess(() -> Component.literal("│  另需合成 "
                                    + preview.craftKinds() + " 种中间产物")
                            .withStyle(ChatFormatting.GRAY), false);
                }
            }
            case CYCLE -> {
                source.sendSuccess(() -> Component.literal("│  ↺ 样板之间形成循环依赖，RS 无法展开")
                        .withStyle(ChatFormatting.RED), false);
                if (!preview.detail().isEmpty()) {
                    source.sendSuccess(() -> Component.literal("│   " + preview.detail())
                            .withStyle(ChatFormatting.GRAY), false);
                }
            }
            case OVERFLOW -> source.sendSuccess(() -> Component.literal(
                            "│  ✗ 请求量超出可计算范围，请降低数量")
                    .withStyle(ChatFormatting.RED), false);
            case CANCELLED -> source.sendSuccess(() -> Component.literal(
                            "│  ○ 计算超时或被取消（网络可能过大）")
                    .withStyle(ChatFormatting.YELLOW), false);
            case NO_PATTERN -> {
                source.sendSuccess(() -> Component.literal("│  ✗ 网络里没有这个物品的样板")
                        .withStyle(ChatFormatting.RED), false);
                source.sendSuccess(() -> Component.literal("│   需要先在样板终端编码样板并放进样板供应器")
                        .withStyle(ChatFormatting.GRAY), false);
            }
            case NOT_AVAILABLE -> source.sendSuccess(() -> Component.literal(
                            "│  ○ RS 无法给出方案（没有该物品的样板，或网络正在重建）")
                    .withStyle(ChatFormatting.YELLOW), false);
            case NO_NETWORK -> {
                source.sendSuccess(() -> Component.literal("│  ✗ 没有找到成网的 RS 系统")
                        .withStyle(ChatFormatting.RED), false);
                source.sendSuccess(() -> Component.literal("│   打开 RS 网格，或站到 controller / 存储方块旁边再试")
                        .withStyle(ChatFormatting.GRAY), false);
            }
            case NO_COMPONENT -> source.sendSuccess(() -> Component.literal(
                            "│  ✗ 该网络缺少自动合成组件")
                    .withStyle(ChatFormatting.RED), false);
            case ERROR -> {
                source.sendSuccess(() -> Component.literal("│  ✗ RS 计算失败")
                        .withStyle(ChatFormatting.RED), false);
                if (!preview.detail().isEmpty()) {
                    source.sendSuccess(() -> Component.literal("│   " + preview.detail())
                            .withStyle(ChatFormatting.DARK_GRAY), false);
                }
            }
        }

        if (preview.maxAmount() >= 0) {
            long max = preview.maxAmount();
            ChatFormatting color = max >= count ? ChatFormatting.DARK_AQUA : ChatFormatting.YELLOW;
            source.sendSuccess(() -> Component.literal("│  网络最多可做 " + max + " 个")
                    .withStyle(color), false);
        }

        if (preview.canSubmit()) {
            source.sendSuccess(() -> Component.literal("└─ 运行 /rccraft auto 提交")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        } else {
            source.sendSuccess(() -> Component.literal("└─ 补齐条件后再预演")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        }
    }

    // ------------------------------------------------------------------
    // /rccraft tasks · /rccraft cancel
    // ------------------------------------------------------------------

    private static int showTasks(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("/rccraft tasks 只能由玩家执行"));
            return 0;
        }
        if (!AutocraftGateway.present()) {
            source.sendFailure(Component.literal("未安装 Refined Storage"));
            return 0;
        }

        List<AutocraftTask> tasks = AutocraftGateway.tasks(player);
        if (tasks.isEmpty()) {
            source.sendSuccess(() -> Component.literal("当前没有进行中的自动合成任务")
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }

        source.sendSuccess(() -> Component.literal("● 自动合成任务：" + tasks.size() + " 个")
                .withStyle(ChatFormatting.AQUA), false);
        tasks.stream().limit(10).forEach(task -> source.sendSuccess(() -> Component.literal("   · ")
                .withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(task.label()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" × " + task.amount()).withStyle(ChatFormatting.GRAY))
                .append(Component.literal("  " + task.state() + " " + task.percent() + "%")
                        .withStyle(ChatFormatting.DARK_AQUA)), false));
        if (tasks.size() > 10) {
            source.sendSuccess(() -> Component.literal("   · … 其余 " + (tasks.size() - 10) + " 个略")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        }
        return 1;
    }

    private static int cancelTasks(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("/rccraft cancel 只能由玩家执行"));
            return 0;
        }
        if (!AutocraftGateway.present()) {
            source.sendFailure(Component.literal("未安装 Refined Storage"));
            return 0;
        }

        int cancelled = AutocraftGateway.cancelAll(player);
        if (cancelled == 0) {
            source.sendSuccess(() -> Component.literal("没有可取消的任务")
                    .withStyle(ChatFormatting.GRAY), false);
        } else {
            source.sendSuccess(() -> Component.literal("已取消 " + cancelled + " 个自动合成任务")
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return 1;
    }

    // ------------------------------------------------------------------
    // /rccraft stock
    // ------------------------------------------------------------------

    /** /rccraft stock —— 看看本次能读到哪些库存 */
    private static int showStock(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("/rccraft stock 只能由玩家执行"));
            return 0;
        }

        Map<Item, Long> bag = CraftPlanner.snapshotInventory(player);
        long bagTotal = bag.values().stream().mapToLong(Long::longValue).sum();
        source.sendSuccess(() -> Component.literal("● 背包：")
                .withStyle(ChatFormatting.GREEN)
                .append(Component.literal(bag.size() + " 种 / " + bagTotal + " 件")
                        .withStyle(ChatFormatting.WHITE)), false);

        if (!ExternalStockLoader.refinedStoragePresent()) {
            source.sendSuccess(() -> Component.literal("○ RS 网络：未安装 Refined Storage")
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }

        // 0.13：stock 用聚合视图，顺便告诉玩家每张网络各有多少
        Optional<ExternalStock> rs = ExternalStockLoader.refinedStorage(player, true);
        if (rs.isEmpty()) {
            source.sendSuccess(() -> Component.literal("○ RS 网络：附近 16 格内没有找到已成网的控制网络")
                    .withStyle(ChatFormatting.GRAY), false);
            source.sendSuccess(() -> Component.literal("   提示：需要站在 controller / 存储方块旁边，且网络已供电")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
            return 1;
        }

        ExternalStock stock = rs.get();
        source.sendSuccess(() -> Component.literal("● " + stock.label() + "：")
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal(stock.contents().size() + " 种 / " + stock.total() + " 件")
                        .withStyle(ChatFormatting.WHITE)), false);

        if (stock.sources().size() > 1) {
            for (ExternalStock.Source part : stock.sources()) {
                source.sendSuccess(() -> Component.literal("   · ")
                        .withStyle(ChatFormatting.DARK_GRAY)
                        .append(Component.literal(part.label()).withStyle(ChatFormatting.AQUA))
                        .append(Component.literal("：" + part.kinds() + " 种 / " + part.total() + " 件")
                                .withStyle(ChatFormatting.GRAY)), false);
            }
            source.sendSuccess(() -> Component.literal(
                            "   多张网络互不相连；聚合只用于规划，自动合成仍走当前网格")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
            source.sendSuccess(() -> Component.literal(
                            "   合成树里点「聚合」，或命令加 all（/rccraft <物品> <数量> all）")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        }

        stock.contents().entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(8)
                .forEach(e -> source.sendSuccess(() -> Component.literal("   · ")
                        .withStyle(ChatFormatting.DARK_GRAY)
                        .append(new ItemStack(e.getKey()).getHoverName().copy().withStyle(ChatFormatting.AQUA))
                        .append(Component.literal(" × " + e.getValue()).withStyle(ChatFormatting.WHITE)), false));
        if (stock.contents().size() > 8) {
            source.sendSuccess(() -> Component.literal("   · … 其余 "
                    + (stock.contents().size() - 8) + " 种略")
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        }
        return 1;
    }

    private static ItemStack targetOf(CommandContext<CommandSourceStack> ctx)
            throws CommandSyntaxException {
        ItemInput input = ctx.getArgument("item", ItemInput.class);
        return input.createItemStack(1, false);
    }
}
