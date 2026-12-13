package com.slvniubi1.recursivecraft.network;

import com.slvniubi1.recursivecraft.autocraft.AutocraftGateway;
import com.slvniubi1.recursivecraft.autocraft.AutocraftPreview;
import com.slvniubi1.recursivecraft.autocraft.AutocraftResult;
import com.slvniubi1.recursivecraft.autocraft.AutocraftTask;
import com.slvniubi1.recursivecraft.autocraft.MachineExecutionTask;
import com.slvniubi1.recursivecraft.autocraft.MachineExecutionTaskManager;
import com.slvniubi1.recursivecraft.plan.CraftList;
import com.slvniubi1.recursivecraft.plan.CraftListStore;
import com.slvniubi1.recursivecraft.plan.CraftBatches;
import com.slvniubi1.recursivecraft.plan.CraftBatchStore;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import com.slvniubi1.recursivecraft.plan.MaterialGuide;
import com.slvniubi1.recursivecraft.plan.RestockList;
import com.slvniubi1.recursivecraft.plan.RestockStore;
import com.slvniubi1.recursivecraft.plan.RecipeChoiceStore;
import com.slvniubi1.recursivecraft.plan.RecipeStep;
import com.slvniubi1.recursivecraft.plan.RecipeComparison;
import com.slvniubi1.recursivecraft.stock.ExternalStock;
import com.slvniubi1.recursivecraft.stock.ExternalStockLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;

/**
 * 服务端侧的合成树入口：把「玩家点了某个物品」翻译成完整的树快照。
 *
 * <p>与命令共用同一套库存逻辑（背包 + 当前网格 / 附近 RS 网络），只是入口不同。</p>
 *
 * <p>0.8 起提交也走这里：先按 RS 自己的规则预演，通过后直接调用网格菜单的
 * {@code startTask}，结果用 {@link AutocraftReplyPayload} 回传给界面就地显示。</p>
 */
public final class TreeService {

    /** 最近一次有效规划中的首个机器工序；短期缓存并且只允许成功入队一次。 */
    private record CachedMachineStep(RecipeStep step, List<ItemStack> selectedInputs,
                                     long crafts, long createdTick) {
        private CachedMachineStep {
            selectedInputs = selectedInputs == null ? List.of()
                    : selectedInputs.stream().filter(stack -> stack != null && !stack.isEmpty())
                            .map(ItemStack::copy).toList();
        }
    }
    private static final Map<UUID, CachedMachineStep> MACHINE_PLAN_STEPS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long MACHINE_PLAN_TTL = 1_200L;

    private TreeService() {}

    public static void sendTree(ServerPlayer player, ItemStack target, int count) {
        sendTree(player, target, count, false, false, List.of());
    }

    /**
     * 统一的出树入口（0.11，0.13 增加聚合开关）。
     *
     * @param list      按玩家清单出树（多目标），此时 target/count 忽略
     * @param aggregate 是否把当前网格网络与附近其它 RS 网络合并计算
     * @param choices   玩家手动指定的配方，改数量/下钻/刷新时原样带回
     */
    public static void sendTree(ServerPlayer player, ItemStack target, int count,
                                boolean list, boolean aggregate,
                                List<RequestCraftTreePayload.Choice> choices) {
        List<ItemStack> targets;
        if (list) {
            targets = CraftListStore.get(player);
        } else {
            if (target.isEmpty()) return;
            count = Math.max(1, Math.min(99_999, count));
            ItemStack single = target.copy();
            single.setCount(count);
            targets = List.of(single);
        }
        if (targets.isEmpty()) {
            PacketDistributor.sendToPlayer(player, CraftTreePayload.emptyList());
            return;
        }

        // 0.17：请求里带的是本次会话手动改过的项；空 recipeId 表示「恢复自动配方」。
        // 先把它们合并进存档，再整表生效，这样关窗 / 重启后配方选择还在。
        Map<Item, String> saved = RecipeChoiceStore.get(player);
        if (mergeChoices(saved, choices)) RecipeChoiceStore.save(player, saved);

        ExternalStock external = ExternalStockLoader.refinedStorage(player, aggregate).orElse(null);
        CraftPlanner planner = new CraftPlanner(player.level(), player,
                external == null ? null : external.contents());
        if (external != null) {
            planner.setStockLabel("背包 + " + external.label());
        }
        List<CraftTreePayload.Choice> effective = new ArrayList<>(saved.size());
        for (Map.Entry<Item, String> entry : saved.entrySet()) {
            planner.forceRecipe(entry.getKey(), entry.getValue());
            effective.add(new CraftTreePayload.Choice(new ItemStack(entry.getKey()), entry.getValue()));
        }

        CraftPlanner.Plan plan = planner.run(targets);
        cacheFirstMachineStep(player, plan);
        if (plan.error != null) {
            player.displayClientMessage(Component.literal(plan.error)
                    .withStyle(ChatFormatting.RED), false);
            return;
        }

        Set<Item> patterned = AutocraftGateway.patterned(player, plan.craftItems).orElse(null);
        CraftTreePayload payload = list
                ? CraftTreePayload.fromList(plan, targets, patterned, external, effective)
                : CraftTreePayload.from(plan, target, count, patterned, external, effective);
        PacketDistributor.sendToPlayer(player, payload);
    }

    /** 将最近一次规划中的首个机器工序提交到服务端任务队列。 */
    public static Optional<MachineExecutionTask> queueNextMachineStep(ServerPlayer player) {
        if (player == null || player.getServer() == null || !player.getServer().isSameThread()) {
            return Optional.empty();
        }
        CachedMachineStep cached = MACHINE_PLAN_STEPS.get(player.getUUID());
        if (cached == null) {
            player.displayClientMessage(Component.literal("当前合成计划没有可排队的机器工序"), true);
            return Optional.empty();
        }
        long tick = player.serverLevel().getGameTime();
        if (tick < cached.createdTick() || tick - cached.createdTick() > MACHINE_PLAN_TTL) {
            MACHINE_PLAN_STEPS.remove(player.getUUID(), cached);
            player.displayClientMessage(Component.literal("机器工序计划已过期，请重新计算合成树"), true);
            return Optional.empty();
        }
        Optional<MachineExecutionTask> queued = MachineExecutionTaskManager.enqueue(
                player, cached.step(), cached.selectedInputs(), cached.crafts());
        if (queued.isPresent()) {
            MACHINE_PLAN_STEPS.remove(player.getUUID(), cached);
            player.displayClientMessage(Component.literal("机器工序已加入队列：" + cached.step().station()), true);
        } else {
            player.displayClientMessage(Component.literal("排队失败：请检查工作站绑定、区块加载及重复任务"), true);
        }
        return queued;
    }

    private static void cacheFirstMachineStep(ServerPlayer player, CraftPlanner.Plan plan) {
        if (player == null) return;
        MACHINE_PLAN_STEPS.remove(player.getUUID());
        if (plan == null || plan.error != null) return;
        for (CraftPlanner.Line line : plan.lines) {
            if (line.kind() != CraftPlanner.Kind.CRAFT || line.machineTarget() == null
                    || line.recipeId() == null || line.recipeId().isBlank()
                    || line.crafts() < 1 || line.ingredients() == null) continue;
            List<ItemStack> selectedInputs = line.ingredients().stream()
                    .filter(stack -> stack != null && !stack.isEmpty())
                    .map(ItemStack::copy).toList();
            List<net.minecraft.world.item.crafting.Ingredient> inputs = selectedInputs.stream()
                    .map(stack -> net.minecraft.world.item.crafting.Ingredient.of(stack.copy()))
                    .toList();
            RecipeStep step = new RecipeStep(line.recipeId(), line.stack().copy(), inputs,
                    line.station(), line.machineTarget());
            MACHINE_PLAN_STEPS.put(player.getUUID(), new CachedMachineStep(step, selectedInputs,
                    line.crafts(), player.serverLevel().getGameTime()));
            return;
        }
    }

    /** 玩家登出时丢弃未消费的短期规划缓存。 */
    public static void clearMachinePlan(ServerPlayer player) {
        if (player != null) MACHINE_PLAN_STEPS.remove(player.getUUID());
    }

    /**
     * 把本次请求的手动选择合并进存档表。{@code recipeId} 为空表示恢复自动配方。
     * 抽成纯函数，方便无头自检验证「覆盖 / 删除 / 新增」三种语义。
     *
     * @return 是否真的发生了变化
     */
    public static boolean mergeChoices(Map<Item, String> saved,
                                       List<RequestCraftTreePayload.Choice> choices) {
        boolean changed = false;
        if (choices == null) return false;
        for (RequestCraftTreePayload.Choice choice : choices) {
            if (choice == null || choice.item() == null || choice.item().isEmpty()) continue;
            Item item = choice.item().getItem();
            String recipeId = choice.recipeId() == null ? "" : choice.recipeId().trim();
            if (recipeId.isEmpty()) {
                changed |= saved.remove(item) != null;
            } else if (!recipeId.equals(saved.get(item))) {
                saved.put(item, recipeId);
                changed = true;
            }
        }
        return changed;
    }

    public static CraftPlanner.Plan buildPlan(ServerPlayer player, ItemStack target, int count) {
        return buildPlan(player, target, count, false);
    }

    public static CraftPlanner.Plan buildPlan(ServerPlayer player, ItemStack target, int count,
                                              boolean aggregate) {
        ExternalStock external = ExternalStockLoader.refinedStorage(player, aggregate).orElse(null);
        CraftPlanner planner = new CraftPlanner(player.level(), player,
                external == null ? null : external.contents());
        if (external != null) {
            planner.setStockLabel("背包 + " + external.label());
        }
        return planner.run(target, count);
    }

    // ------------------------------------------------------------------
    // 配方对比（0.12）
    // ------------------------------------------------------------------

    /**
     * 把同一产物的候选配方各算一棵树，摊开给客户端并排比较。
     *
     * <p>对比用 {@code ignoreStock=true} 的规划器：库存会把每个方案的缺口都抹成
     * 0，玩家就看不出「哪条更省料」了。样板覆盖只查一次（所有方案的合成物品并集），
     * 避免一个界面触发多次 RS 网络扫描。</p>
     */
    public static void compare(ServerPlayer player, ItemStack target, int count, String currentId) {
        if (target.isEmpty()) return;
        int amount = Math.max(1, Math.min(99_999, count));
        Item item = target.getItem();

        CraftPlanner planner = new CraftPlanner(player.level(), player, null, true);
        RecipeComparison.Result result = RecipeComparison.compare(planner, item, amount, currentId,
                items -> AutocraftGateway.patterned(player, items).orElse(null));
        PacketDistributor.sendToPlayer(player, RecipeComparisonPayload.from(result));
    }

    // ------------------------------------------------------------------
    // 合成清单（0.10）：多目标合并成一张材料总账单
    // ------------------------------------------------------------------

    public static void listAction(ServerPlayer player, CraftListActionPayload payload) {
        switch (payload.action()) {
            case ADD -> {
                CraftList.PutResult result = CraftListStore.put(player, payload.target(),
                        payload.count());
                int size = CraftListStore.get(player).size();
                String name = payload.target().getHoverName().getString();
                switch (result) {
                    case ADDED -> reply(player, AutocraftReplyPayload.Kind.SUCCESS,
                            "已加入清单：" + name + " × " + payload.count() + "（共 " + size + " 项）");
                    case UPDATED -> reply(player, AutocraftReplyPayload.Kind.SUCCESS,
                            "已更新清单数量：" + name + " × " + payload.count() + "（共 " + size + " 项）");
                    case FULL -> reply(player, AutocraftReplyPayload.Kind.WARN,
                            "清单已满（最多 " + CraftList.MAX_ITEMS + " 项），请先删掉几项");
                    case INVALID -> reply(player, AutocraftReplyPayload.Kind.ERROR, "无效的数量");
                }
            }
            case REMOVE -> {
                if (CraftListStore.remove(player, payload.index())) {
                    // 不在这里直接回树：客户端紧接着会用 RequestCraftTreePayload 重新请求，
                    // 这样玩家之前手动换过的配方不会在删除一项后被重置
                    reply(player, AutocraftReplyPayload.Kind.SUCCESS, "已从清单移除");
                } else {
                    reply(player, AutocraftReplyPayload.Kind.WARN, "这一项已经不在清单里了");
                }
            }
            case CLEAR -> {
                CraftListStore.clear(player);
                reply(player, AutocraftReplyPayload.Kind.SUCCESS, "清单已清空");
            }
            case OPEN -> sendList(player);
            case SUBMIT -> submitList(player);
        }
    }

    /** 清单树：多根合并，库存与样板统计与单目标树一致。 */
    public static void sendList(ServerPlayer player) {
        sendList(player, false);
    }

    public static void sendList(ServerPlayer player, boolean aggregate) {
        List<ItemStack> targets = CraftListStore.get(player);
        if (targets.isEmpty()) {
            PacketDistributor.sendToPlayer(player, CraftTreePayload.emptyList());
            return;
        }

        ExternalStock external = ExternalStockLoader.refinedStorage(player, aggregate).orElse(null);
        CraftPlanner planner = new CraftPlanner(player.level(), player,
                external == null ? null : external.contents());
        if (external != null) {
            planner.setStockLabel("背包 + " + external.label());
        }
        // 0.19：清单树同样应用并回带存档里的配方选择，避免和单目标树不一致
        List<CraftTreePayload.Choice> choices = new ArrayList<>();
        for (Map.Entry<Item, String> entry : RecipeChoiceStore.get(player).entrySet()) {
            planner.forceRecipe(entry.getKey(), entry.getValue());
            choices.add(new CraftTreePayload.Choice(
                    new ItemStack(entry.getKey()), entry.getValue()));
        }
        CraftPlanner.Plan plan = planner.run(targets);
        PacketDistributor.sendToPlayer(player, CraftTreePayload.fromList(plan, targets,
                AutocraftGateway.patterned(player, plan.craftItems).orElse(null), external, choices));
    }

    /**
     * 清单整体提交。
     *
     * <p>先一次性查样板覆盖，没有样板的项直接跳过——提交它们必然失败，
     * 提前跳过能让「全部提交」对部分清单也可用。跳过项会在回执里点名。</p>
     */
    public static void submitList(ServerPlayer player) {
        List<ItemStack> targets = CraftListStore.get(player);
        if (targets.isEmpty()) {
            reply(player, AutocraftReplyPayload.Kind.WARN, "清单是空的");
            return;
        }
        if (!AutocraftGateway.present()) {
            reply(player, AutocraftReplyPayload.Kind.ERROR, "未安装 Refined Storage，无法提交自动合成");
            return;
        }

        reply(player, AutocraftReplyPayload.Kind.PENDING,
                "正在提交清单（" + targets.size() + " 项）…");

        List<Item> items = new ArrayList<>(targets.size());
        for (ItemStack target : targets) items.add(target.getItem());
        Set<Item> patterned = AutocraftGateway.patterned(player, items).orElse(null);

        int submitted = 0;
        int running = 0;
        List<String> failed = new ArrayList<>();
        List<String> noPattern = new ArrayList<>();

        for (ItemStack target : targets) {
            Item item = target.getItem();
            String name = target.getHoverName().getString();
            // 无样板的目标也交给提交网关：它会尝试原版工作台免样板执行，
            // 只有找不到可执行配方时才会作为失败返回。
            Optional<AutocraftResult> result = AutocraftGateway.submit(player, item,
                    target.getCount());
            if (result.isEmpty()) {
                failed.add(name + "（接口不可用）");
                continue;
            }
            switch (result.get().status()) {
                case SUBMITTED -> submitted++;
                case ALREADY_RUNNING -> running++;
                default -> failed.add(name);
            }
        }

        StringBuilder message = new StringBuilder("清单：");
        message.append(submitted).append(" 项已提交");
        if (running > 0) message.append("，").append(running).append(" 项已并入现有任务");
        if (!noPattern.isEmpty()) {
            message.append("，").append(noPattern.size()).append(" 项无样板跳过（")
                    .append(previewNames(noPattern)).append("）");
        }
        if (!failed.isEmpty()) {
            message.append("，").append(failed.size()).append(" 项失败（")
                    .append(previewNames(failed)).append("）");
        }

        AutocraftReplyPayload.Kind kind = submitted + running > 0
                ? (noPattern.isEmpty() && failed.isEmpty()
                        ? AutocraftReplyPayload.Kind.SUCCESS
                        : AutocraftReplyPayload.Kind.WARN)
                : AutocraftReplyPayload.Kind.ERROR;
        reply(player, kind, message.toString());
    }

    /** 回执只有一行，名字最多列两个，超出用省略号。 */
    private static String previewNames(List<String> names) {
        if (names.size() <= 2) return String.join("、", names);
        return names.get(0) + "、" + names.get(1) + " 等 " + names.size() + " 项";
    }

    // ------------------------------------------------------------------
    // 提交自动合成：预演 → 通过 → startTask → 回执
    // ------------------------------------------------------------------

    public static void submit(ServerPlayer player, ItemStack target, int count) {
        if (target.isEmpty() || count <= 0) return;

        Item item = target.getItem();
        String name = target.getHoverName().getString();

        if (!AutocraftGateway.present()) {
            reply(player, AutocraftReplyPayload.Kind.ERROR,
                    "未安装 Refined Storage，无法提交自动合成");
            return;
        }

        reply(player, AutocraftReplyPayload.Kind.PENDING,
                "正在预演 " + name + " × " + count + " …");

        // 记下当前菜单：玩家中途关掉网格/合成树时不要偷偷把任务提交出去
        int menuId = player.containerMenu == null ? -1 : player.containerMenu.containerId;

        // 预演在 RS 线程池执行，回调已被网关切回主线程
        boolean started = AutocraftGateway.preview(player, item, count, preview -> {
            if (player.hasDisconnected()) return;
            if (player.containerMenu == null || player.containerMenu.containerId != menuId) {
                reply(player, AutocraftReplyPayload.Kind.WARN,
                        "已取消：网格界面已关闭");
                return;
            }
            if (!preview.canSubmit()) {
                reply(player, AutocraftReplyPayload.Kind.ERROR,
                        explain(name, count, preview));
                return;
            }
            AutocraftGateway.submit(player, item, count).ifPresentOrElse(
                    result -> reply(player,
                            result.status() == AutocraftResult.Status.SUBMITTED
                                    ? AutocraftReplyPayload.Kind.SUCCESS
                                    : AutocraftReplyPayload.Kind.WARN,
                            describe(name, count, result)),
                    () -> reply(player, AutocraftReplyPayload.Kind.ERROR,
                            "RS 自动合成接口不可用（版本不兼容）"));
        });

        if (!started) {
            reply(player, AutocraftReplyPayload.Kind.ERROR,
                    "RS 自动合成接口不可用（版本不兼容）");
        }
    }

    private static void reply(ServerPlayer player, AutocraftReplyPayload.Kind kind, String message) {
        PacketDistributor.sendToPlayer(player, AutocraftReplyPayload.of(kind, message));
    }

    // ------------------------------------------------------------------
    // 0.24 配方与样板一致性
    // ------------------------------------------------------------------

    /**
     * 对比「树里选的配方」与「RS 网络里摆的样板」是否用同一批原料。
     * 只比物品种类与数量，忽略槽位顺序；RS 的 fuzzy 模式可能把多个物品塞进一个槽，
     * 这里按展开后的物品逐项比。
     */
    public static boolean sameInputs(List<ItemStack> planned, List<ItemStack> patterned) {
        if (planned == null || patterned == null) return false;
        if (planned.size() != patterned.size()) return false;
        List<String> a = new ArrayList<>(planned.size());
        List<String> b = new ArrayList<>(patterned.size());
        for (ItemStack stack : planned) {
            if (stack.isEmpty()) return false;
            var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            a.add(key == null ? "" : key.toString());
        }
        for (ItemStack stack : patterned) {
            if (stack.isEmpty()) return false;
            var key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            b.add(key == null ? "" : key.toString());
        }
        a.sort(String::compareTo);
        b.sort(String::compareTo);
        return a.equals(b);
    }

    public static void patternMatch(ServerPlayer player, RequestPatternMatchPayload payload) {
        List<ItemStack> targets;
        if (payload.list()) {
            targets = CraftListStore.get(player);
        } else {
            if (payload.target().isEmpty()) return;
            ItemStack single = payload.target().copy();
            single.setCount(Math.max(1, Math.min(99_999, payload.count())));
            targets = List.of(single);
        }
        if (targets.isEmpty()) {
            PacketDistributor.sendToPlayer(player,
                    new PatternMatchPayload(payload.list(), 0, false, 0, 0, List.of()));
            return;
        }

        ExternalStock external = ExternalStockLoader.refinedStorage(player, false).orElse(null);
        CraftPlanner planner = new CraftPlanner(player.level(), player,
                external == null ? null : external.contents());
        for (Map.Entry<Item, String> entry : RecipeChoiceStore.get(player).entrySet()) {
            planner.forceRecipe(entry.getKey(), entry.getValue());
        }
        CraftPlanner.Plan plan = planner.run(targets);
        if (plan.error != null) {
            player.displayClientMessage(Component.literal(plan.error)
                    .withStyle(ChatFormatting.RED), false);
            return;
        }

        java.util.Optional<Set<Item>> patternedOpt =
                AutocraftGateway.patterned(player, plan.craftItems);
        boolean networkFound = patternedOpt.isPresent();
        int patternedCount = patternedOpt.orElse(Set.of()).size();
        Map<Item, List<ItemStack>> inputs = AutocraftGateway.patternInputs(player, plan.craftItems);

        List<PatternMatchPayload.Mismatch> mismatches = new ArrayList<>();
        int checked = 0;
        for (CraftPlanner.Line line : plan.lines) {
            if (line.kind() != CraftPlanner.Kind.ROOT
                    && line.kind() != CraftPlanner.Kind.CRAFT) continue;
            if (line.station().isEmpty() || line.crafts() <= 0 || line.stack().isEmpty()) continue;
            checked++;
            List<ItemStack> patterned = inputs.get(line.stack().getItem());
            if (patterned == null || patterned.isEmpty()) continue;
            if (sameInputs(line.ingredients(), patterned)) continue;
            mismatches.add(new PatternMatchPayload.Mismatch(line.stack().copy(), line.crafts(),
                    copyInputs(line.ingredients()), copyInputs(patterned)));
        }
        PacketDistributor.sendToPlayer(player, new PatternMatchPayload(payload.list(), checked,
                networkFound, patternedCount, inputs.size(), List.copyOf(mismatches)));
    }

    private static List<ItemStack> copyInputs(List<ItemStack> inputs) {
        if (inputs == null || inputs.isEmpty()) return List.of();
        List<ItemStack> out = new ArrayList<>(inputs.size());
        for (ItemStack stack : inputs) out.add(stack.copy());
        return out;
    }

    // ------------------------------------------------------------------
    // 0.22 补料清单
    // ------------------------------------------------------------------

    public static void restockAction(ServerPlayer player, RestockActionPayload payload) {
        List<RestockList.Entry> entries = new ArrayList<>(RestockStore.get(player));
        boolean changed = false;
        switch (payload.action()) {
            case ADD_MISSING -> {
                int added = 0;
                for (int i = 0; i < payload.stacks().size(); i++) {
                    ItemStack stack = payload.stacks().get(i);
                    int count = i < payload.counts().size() ? payload.counts().get(i) : 1;
                    if (RestockList.add(entries, stack, count)) added++;
                }
                if (added > 0) changed = true;
                player.displayClientMessage(Component.literal(
                        added > 0 ? "已加入补料清单 " + added + " 项"
                                : "补料清单已满或没有有效缺口")
                        .withStyle(added > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
            }
            case TOGGLE -> changed = RestockList.toggle(entries, payload.index());
            case REMOVE -> changed = RestockList.remove(entries, payload.index());
            case CLEAR_DONE -> {
                int removed = RestockList.clearDone(entries);
                changed = removed > 0;
            }
            case CLEAR_ALL -> {
                if (!entries.isEmpty()) {
                    entries.clear();
                    changed = true;
                }
            }
            case OPEN -> {
                // 只回列表
            }
        }
        if (changed) RestockStore.save(player, entries);
        PacketDistributor.sendToPlayer(player, RestockListPayload.of(entries));
    }

    // ------------------------------------------------------------------
    // 0.21 整单材料精算
    // ------------------------------------------------------------------

    /**
     * 把整单的基础材料需求合并后与提交网络的库存 / 样板对账。
     *
     * <p>刻意不聚合网络：精算回答的是「提交到当前网格网络能不能成」，
     * 与 0.13 只用于规划的聚合视图不是一回事。</p>
     */
    public static void auditOrder(ServerPlayer player, RequestOrderAuditPayload payload) {
        List<ItemStack> targets;
        if (payload.list()) {
            targets = CraftListStore.get(player);
        } else {
            if (payload.target().isEmpty()) return;
            ItemStack single = payload.target().copy();
            single.setCount(Math.max(1, Math.min(99_999, payload.count())));
            targets = List.of(single);
        }
        if (targets.isEmpty()) {
            PacketDistributor.sendToPlayer(player, new OrderAuditPayload(payload.list(), 0,
                    "", List.of(), List.of(), 0, 0, 0, 0, 0, false, false));
            return;
        }

        ExternalStock external = ExternalStockLoader.refinedStorage(player, false).orElse(null);
        CraftPlanner planner = new CraftPlanner(player.level(), player,
                external == null ? null : external.contents());
        if (external != null) {
            planner.setStockLabel("背包 + " + external.label());
        }
        for (Map.Entry<Item, String> entry : RecipeChoiceStore.get(player).entrySet()) {
            planner.forceRecipe(entry.getKey(), entry.getValue());
        }

        CraftPlanner.Plan plan = planner.run(targets);
        if (plan.error != null) {
            player.displayClientMessage(Component.literal(plan.error)
                    .withStyle(ChatFormatting.RED), false);
            return;
        }

        java.util.Optional<Set<Item>> patternedOpt =
                AutocraftGateway.patterned(player, plan.craftItems);
        Set<Item> patterned = patternedOpt.orElse(null);

        List<OrderAuditPayload.MaterialEntry> materials = new ArrayList<>();
        long totalNeed = 0;
        long totalCovered = 0;
        long totalShortfall = 0;
        for (Map.Entry<Item, Long> entry : plan.baseDemand.entrySet()) {
            Item item = entry.getKey();
            long need = entry.getValue();
            long shortfall = plan.baseNeeded.getOrDefault(item, 0L);
            long covered = Math.max(0, need - shortfall);
            byte pattern = CraftTreePayload.PATTERN_UNKNOWN;
            if (patterned != null) {
                pattern = patterned.contains(item)
                        ? CraftTreePayload.PATTERN_READY : CraftTreePayload.PATTERN_NONE;
            }
            materials.add(new OrderAuditPayload.MaterialEntry(
                    new ItemStack(item), need, covered, shortfall, pattern,
                    MaterialGuide.text(item)));
            totalNeed += need;
            totalCovered += covered;
            totalShortfall += shortfall;
        }
        materials.sort(Comparator.comparingLong(
                (OrderAuditPayload.MaterialEntry e) -> e.shortfall()).reversed()
                .thenComparing(Comparator.comparingLong(
                        (OrderAuditPayload.MaterialEntry e) -> e.need()).reversed()));

        List<ItemStack> gaps = new ArrayList<>();
        int patternedCrafts = 0;
        if (patterned != null) {
            for (Item item : plan.craftItems) {
                if (patterned.contains(item)) patternedCrafts++;
                else gaps.add(new ItemStack(item));
            }
        }

        PacketDistributor.sendToPlayer(player, new OrderAuditPayload(payload.list(),
                targets.size(), planner.stockLabel(), List.copyOf(materials),
                List.copyOf(gaps), totalNeed, totalCovered, totalShortfall,
                plan.craftItems.size(), patternedCrafts,
                external != null, patterned != null));
    }

    // ------------------------------------------------------------------
    // 0.20 批量预演
    // ------------------------------------------------------------------

    private static final Map<UUID, Batch> BATCHES = new java.util.HashMap<>();

    private static final class Batch {
        final ServerPlayer player;
        final boolean list;
        final List<ItemStack> targets;
        final AutocraftPreview[] results;
        int remaining;
        boolean sent;

        Batch(ServerPlayer player, boolean list, List<ItemStack> targets) {
            this.player = player;
            this.list = list;
            this.targets = targets;
            this.results = new AutocraftPreview[targets.size()];
            this.remaining = targets.size();
        }
    }

    /** 对清单（或单个目标）逐条发起 RS 预演，全部完成后回一份汇总。 */
    public static void batchPreview(ServerPlayer player, RequestBatchPreviewPayload payload) {
        List<ItemStack> targets;
        if (payload.list()) {
            targets = CraftListStore.get(player);
        } else {
            if (payload.target().isEmpty()) return;
            ItemStack single = payload.target().copy();
            single.setCount(Math.max(1, Math.min(99_999, payload.count())));
            targets = List.of(single);
        }
        if (targets.isEmpty()) {
            PacketDistributor.sendToPlayer(player,
                    new BatchPreviewPayload(payload.list(), List.of(), System.currentTimeMillis()));
            return;
        }

        UUID uuid = player.getUUID();
        // 同一玩家已有批次时不重复发起 RS 任务；当前批次完成或超时后可再次刷新。
        if (BATCHES.containsKey(uuid)) return;
        Batch batch = new Batch(player, payload.list(), targets);
        BATCHES.put(uuid, batch);

        for (int i = 0; i < targets.size(); i++) {
            final int index = i;
            ItemStack target = targets.get(i);
            java.util.function.Consumer<AutocraftPreview> callback = preview -> {
                if (BATCHES.get(uuid) != batch || batch.sent) return;
                batch.results[index] = preview == null
                        ? AutocraftPreview.error("RS 返回空结果") : preview;
                if (--batch.remaining <= 0) finishBatch(batch);
            };
            boolean started = AutocraftGateway.preview(player, target.getItem(),
                    target.getCount(), callback);
            if (!started) {
                callback.accept(AutocraftPreview.of(AutocraftPreview.Type.ERROR));
            }
        }
    }

    /** 玩家断线时使未完成的批量预演失效，后续异步回调只会被丢弃。 */
    public static void clearBatchPreview(ServerPlayer player) {
        if (player == null) return;
        Batch batch = BATCHES.remove(player.getUUID());
        if (batch != null) batch.sent = true;
    }

    private static void finishBatch(Batch batch) {
        if (batch.sent) return;
        batch.sent = true;
        BATCHES.remove(batch.player.getUUID(), batch);
        if (batch.player.hasDisconnected()) return;
        List<AutocraftPreview> previews = new ArrayList<>(batch.targets.size());
        for (AutocraftPreview preview : batch.results) {
            previews.add(preview == null
                    ? AutocraftPreview.error("预演超时") : preview);
        }
        PacketDistributor.sendToPlayer(batch.player,
                BatchPreviewPayload.of(batch.list, batch.targets, previews));
    }

    /**
     * 0.19：把方案库里选中的方案目标合并进清单；{@code submit=true} 时接着整单提交。
     */
    public static void plansToList(ServerPlayer player, PlansToListPayload payload) {
        List<PatternPlan.Plan> plans = PatternPlanStore.get(player);
        int added = 0;
        int skipped = 0;
        for (String name : payload.names()) {
            PatternPlan.Plan found = null;
            for (PatternPlan.Plan plan : plans) {
                if (plan.name().equals(name)) {
                    found = plan;
                    break;
                }
            }
            // 即使方案里没有缺样板建议（全部已有样板），目标本身仍然有效，照样进清单
            if (found == null) {
                skipped++;
                continue;
            }
            try {
                net.minecraft.resources.ResourceLocation id =
                        net.minecraft.resources.ResourceLocation.parse(found.target());
                Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id);
                if (item == net.minecraft.world.item.Items.AIR) {
                    skipped++;
                    continue;
                }
                if (CraftListStore.merge(player, new ItemStack(item), found.targetCount())) {
                    added++;
                } else {
                    skipped++;
                }
            } catch (RuntimeException e) {
                skipped++;
            }
        }

        String message = "方案 → 清单：加入 " + added + " 项"
                + (skipped > 0 ? "，跳过 " + skipped + " 项（无效或清单已满）" : "");
        player.displayClientMessage(Component.literal(message)
                .withStyle(added > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);

        if (payload.submit() && !CraftListStore.get(player).isEmpty()) {
            submitList(player);
        } else {
            sendList(player, false);
        }
    }

    /** 任务面板：刷新或取消全部，随后总是回一份最新列表。 */
    public static void taskAction(ServerPlayer player, TaskActionPayload payload) {
        if (payload.action() == TaskActionPayload.Action.CANCEL_ALL) {
            int cancelled = AutocraftGateway.cancelAll(player);
            player.displayClientMessage(Component.literal(
                    cancelled > 0 ? "已取消 " + cancelled + " 个自动合成任务"
                            : "当前网络没有可取消的任务")
                    .withStyle(cancelled > 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY), false);
        }
        sendTasks(player);
    }

    public static void sendTasks(ServerPlayer player) {
        List<TasksPayload.TaskEntry> entries = new ArrayList<>();
        for (AutocraftTask task : AutocraftGateway.tasks(player)) {
            entries.add(new TasksPayload.TaskEntry(task.label(), task.amount(),
                    task.state(), task.percent()));
        }
        PacketDistributor.sendToPlayer(player, new TasksPayload(List.copyOf(entries)));
    }

    /** 样板方案库：保存 / 删除 / 请求列表，始终把最新列表回给客户端。 */
    public static void patternPlanAction(ServerPlayer player, PatternPlanActionPayload payload) {
        switch (payload.action()) {
            case SAVE -> {
                try {
                    PatternPlan.Plan plan = PatternPlan.fromJson(payload.json());
                    PatternPlanStore.PutResult result = PatternPlanStore.put(player, plan);
                    String message = switch (result) {
                        case ADDED -> "已保存方案：" + plan.name();
                        case UPDATED -> "已覆盖方案：" + plan.name();
                        case FULL -> "方案库已满（最多 " + PatternPlan.MAX_PLANS + " 份）";
                    };
                    player.displayClientMessage(Component.literal(message).withStyle(
                            result == PatternPlanStore.PutResult.FULL
                                    ? ChatFormatting.RED : ChatFormatting.GREEN), false);
                } catch (IllegalArgumentException e) {
                    player.displayClientMessage(Component.literal("方案导入失败：" + e.getMessage())
                            .withStyle(ChatFormatting.RED), false);
                }
            }
            case DELETE -> PatternPlanStore.remove(player, payload.name());
            case OPEN -> {
                // 只回列表，不刷屏
            }
        }
        PacketDistributor.sendToPlayer(player,
                PatternPlanListPayload.of(PatternPlanStore.get(player)));
    }

    /**
     * 批次库 JSON 导入（0.29）：客户端解析好的批次逐条合并，同名覆盖、满员跳过。
     *
     * <p>数量与条目都在服务端再裁一次，避免客户端发来超长清单或负数堆叠。</p>
     */
    public static void importCraftBatches(ServerPlayer player, CraftBatchImportPayload payload) {
        int added = 0;
        int updated = 0;
        int skipped = 0;
        for (CraftBatches.Batch batch : payload.batches()) {
            String name = CraftBatches.normalizeName(batch.name());
            List<ItemStack> items = new ArrayList<>();
            for (ItemStack stack : batch.items()) {
                if (stack == null || stack.isEmpty()) continue;
                int count = Math.max(1, Math.min(CraftList.MAX_COUNT, stack.getCount()));
                items.add(new ItemStack(stack.getItem(), count));
                if (items.size() >= CraftList.MAX_ITEMS) break;
            }
            if (name == null || items.isEmpty()) {
                skipped++;
                continue;
            }
            CraftBatches.PutResult result = CraftBatchStore.put(player, name, items);
            switch (result) {
                case ADDED -> added++;
                case UPDATED -> updated++;
                case FULL, INVALID -> skipped++;
            }
        }
        String message = "导入完成：新增 " + added + "，覆盖 " + updated;
        if (skipped > 0) message += "，跳过 " + skipped;
        player.displayClientMessage(Component.literal(message).withStyle(
                added + updated > 0 ? ChatFormatting.GREEN : ChatFormatting.RED), false);
        PacketDistributor.sendToPlayer(player,
                CraftBatchListPayload.of(CraftBatchStore.get(player)));
    }

    /**
     * 合成清单批次库（0.28）：保存当前清单 / 加载批次到清单 / 删除 / 请求列表。
     *
     * <p>始终回一份最新的批次列表；加载成功后再回一棵清单树，让界面立刻反映新清单。</p>
     */
    public static void craftBatchAction(ServerPlayer player, CraftBatchActionPayload payload) {
        String message = null;
        boolean loaded = false;
        switch (payload.action()) {
            case SAVE -> {
                String name = CraftBatches.normalizeName(payload.name());
                if (name == null) {
                    message = "批次名不能为空或超过 " + CraftBatches.MAX_NAME + " 字";
                    break;
                }
                List<ItemStack> current = CraftListStore.get(player);
                if (current.isEmpty()) {
                    message = "当前合成清单是空的，先加几个目标再保存";
                    break;
                }
                CraftBatches.PutResult result = CraftBatchStore.put(player, name, current);
                message = switch (result) {
                    case ADDED -> "已保存批次：" + name;
                    case UPDATED -> "已覆盖批次：" + name;
                    case FULL -> "批次库已满（最多 " + CraftBatches.MAX_BATCHES + " 份）";
                    case INVALID -> "批次名无效";
                };
            }
            case LOAD -> {
                CraftBatches.Batch batch = CraftBatches.find(
                        CraftBatchStore.get(player), payload.name());
                if (batch == null) {
                    message = "找不到批次：" + payload.name();
                } else {
                    CraftBatchStore.load(player, payload.name());
                    message = "已载入批次：" + batch.name()
                            + "（" + batch.kinds() + " 项 / " + batch.total() + " 件）";
                    loaded = true;
                }
            }
            case DELETE -> {
                boolean removed = CraftBatchStore.remove(player, payload.name());
                message = removed ? "已删除批次：" + payload.name() : "找不到批次";
            }
            case OPEN -> {
                // 只回列表，不刷屏
            }
        }
        if (message != null) {
            player.displayClientMessage(Component.literal(message).withStyle(
                    message.startsWith("已") ? ChatFormatting.GREEN : ChatFormatting.RED), false);
        }
        PacketDistributor.sendToPlayer(player,
                CraftBatchListPayload.of(CraftBatchStore.get(player)));
        if (loaded) sendList(player);
    }

    private static String explain(String name, int count, AutocraftPreview preview) {
        return switch (preview.type()) {
            case SUCCESS -> "";
            case MISSING -> {
                List<AutocraftPreview.Entry> missing = preview.missingEntries();
                if (missing.isEmpty()) {
                    yield name + " × " + count + "：材料不足";
                }
                AutocraftPreview.Entry first = missing.get(0);
                yield "缺 " + missing.size() + " 种材料，例如 "
                        + first.label() + " × " + first.missing();
            }
            case NO_PATTERN -> "RS 网络里没有「" + name + "」的样板";
            case NOT_AVAILABLE -> "RS 算不出方案：可能没有样板，或网络正在重建";
            case CYCLE -> "样板之间存在循环依赖，RS 无法展开";
            case OVERFLOW -> "数量超出 RS 可计算范围，请降低数量";
            case CANCELLED -> "预演超时，网络可能过大";
            case NO_NETWORK -> "没有找到 RS 网络：请打开网格，或站到网络旁边";
            case NO_COMPONENT -> "该网络缺少自动合成组件";
            case ERROR -> "RS 计算失败：" + preview.detail();
        };
    }

    private static String describe(String name, int count, AutocraftResult result) {
        return switch (result.status()) {
            case SUBMITTED -> "已提交：" + name + " × " + count + "（按库存补齐到目标）";
            case ALREADY_RUNNING -> "已有同类任务，RS 会把数量合并进去";
            case ALREADY_SATISFIED -> "网络库存已满足请求，无需合成";
            case MISSING_RESOURCES -> "提交失败：材料或样板在预演之后发生了变化";
            case NO_PATTERN -> "RS 网络里没有「" + name + "」的样板";
            case NO_NETWORK -> "没有找到 RS 网络";
            case NO_COMPONENT -> "该网络缺少自动合成组件";
            case ERROR -> "RS 拒绝执行：" + result.detail();
        };
    }
}
