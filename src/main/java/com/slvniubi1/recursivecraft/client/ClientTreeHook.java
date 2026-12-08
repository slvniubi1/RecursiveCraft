package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.AutocraftReplyPayload;
import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.network.RecipeComparisonPayload;
import com.slvniubi1.recursivecraft.network.RequestCraftTreePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 客户端入口：收到服务端快照后打开界面，并维护「下钻」历史。
 *
 * <p>历史只存 payload（一棵树就是一份完整快照），返回时不需要再问服务端。</p>
 *
 * <p>另外记录「已发出、尚未回来」的树请求：玩家发出请求后立刻关窗时，
 * 迟到的响应会被丢弃，不会在关窗后又弹一个界面出来。</p>
 */
public final class ClientTreeHook {

    private static final int MAX_HISTORY = 16;

    private static final Deque<CraftTreePayload> HISTORY = new ArrayDeque<>();
    /**
     * 玩家手动换过的配方：物品 -> 配方 id。
     *
     * <p>界面上每次换配方只改一条，但请求必须带全量选择——服务端是无状态的，
     * 只认这次请求里写了什么。改数量、下钻、刷新时复用这张表。</p>
     */
    private static final Map<Item, String> RECIPE_CHOICES = new LinkedHashMap<>();
    /** 请求包里的选择上限，与服务端解码上限保持一致（留一点余量） */
    private static final int MAX_RECIPE_CHOICES = 96;
    /**
     * 玩家真正手动换过的物品。只有这些会被固定，其余节点保持自动择优：
     * 往网络里补了新矿后按 F5，未被手动干预的步骤仍然会重新挑更合适的配方。
     */
    private static final Set<Item> PINNED = new HashSet<>();
    /** Shift+点击徽标后，下一次请求要显式告诉服务端「删掉这条存档选择」 */
    private static final Set<Item> PENDING_RESETS = new HashSet<>();
    /** 树内搜索词：界面重开（改数量 / 换配方后）时恢复，重新从网格打开才清空 */
    private static String SEARCH_QUERY = "";
    /**
     * 0.13：库存是否需要合并附近多张 RS 网络。
     *
     * <p>这是「规划视图」的开关，不是提交通道：RS 的自动合成仍然只走
     * 当前网格所在的网络。默认关闭，玩家在树顶栏点「聚合」才打开。</p>
     */
    private static boolean STOCK_AGGREGATE;
    /**
     * 0.14：工序视图里玩家勾掉的步骤。按物品记，同一种产物在树里只有一道工序；
     * 只存在本次会话，关窗或重新从网格打开都会清空。
     */
    private static final Set<net.minecraft.world.item.Item> DONE_STEPS = new HashSet<>();

    /** 样板方案库：最近一次服务端列表，以及打开它时所在的界面 */
    private static com.slvniubi1.recursivecraft.network.PatternPlanListPayload LAST_PLANS;
    private static net.minecraft.client.gui.screens.Screen PLAN_PARENT;
    /** 任务面板：打开它时所在的界面 */
    private static net.minecraft.client.gui.screens.Screen TASK_PARENT;
    /** 批量预演面板：打开它时所在的界面 */
    private static net.minecraft.client.gui.screens.Screen PREVIEW_PARENT;
    /** 整单精算面板：打开它时所在的界面 */
    private static net.minecraft.client.gui.screens.Screen AUDIT_PARENT;
    /** 补料清单面板：打开它时所在的界面 */
    private static net.minecraft.client.gui.screens.Screen RESTOCK_PARENT;
    /** 一致性检查面板：打开它时所在的界面 */
    private static net.minecraft.client.gui.screens.Screen MATCH_PARENT;
    /** 合成清单批次库：打开它时所在的界面 */
    private static net.minecraft.client.gui.screens.Screen BATCH_PARENT;

    private static CraftTreePayload current;

    /** 0.27：给材料定位面板读当前这棵树（可能是 null，调用方要判空）。 */
    public static CraftTreePayload currentTree() {
        return current;
    }

    /** 下一次收到的树是否来自下钻/改数量（需要把当前树压栈） */
    private static boolean pendingChild;
    /** 已发出、还没收到响应的树请求数 */
    private static int awaiting;
    /** 关窗时仍未回来的请求数，响应到达后直接丢弃 */
    private static int discard;

    private ClientTreeHook() {}

    public static void open(CraftTreePayload payload) {
        if (discard > 0) {
            // 玩家在响应到达前已经关掉了界面
            discard--;
            return;
        }
        if (awaiting > 0) awaiting--;

        if (pendingChild && current != null) {
            HISTORY.push(current);
            while (HISTORY.size() > MAX_HISTORY) HISTORY.removeLast();
        }
        pendingChild = false;
        current = payload;
        restoreChoices(payload);
        rememberRecipes(payload);
        Minecraft.getInstance().setScreen(new CraftTreeScreen(payload));
    }

    /** 服务端存档里的配方选择是权威的：开树时用它重建会话里的 PINNED 集合。 */
    private static void restoreChoices(CraftTreePayload payload) {
        RECIPE_CHOICES.clear();
        PINNED.clear();
        if (payload.choices() == null) return;
        for (CraftTreePayload.Choice choice : payload.choices()) {
            if (choice == null || choice.item() == null || choice.item().isEmpty()) continue;
            if (choice.recipeId() == null || choice.recipeId().isBlank()) continue;
            Item item = choice.item().getItem();
            PINNED.add(item);
            rememberRecipe(item, choice.recipeId());
        }
    }

    /** 把玩家手动换过的物品的「当前配方」同步回来，后续请求原样带回。 */
    private static void rememberRecipes(CraftTreePayload payload) {
        if (PINNED.isEmpty()) return;
        for (CraftTreePayload.Entry entry : payload.entries()) {
            if (!entry.switchable() || entry.recipeId().isEmpty()) continue;
            if (entry.stack().isEmpty()) continue;
            Item item = entry.stack().getItem();
            if (PINNED.contains(item)) {
                rememberRecipe(item, entry.recipeId());
            }
        }
    }

    /** 全量配方选择，供请求包使用；超过上限时保留最近换过的那些。 */
    public static List<RequestCraftTreePayload.Choice> recipeChoices() {
        List<Map.Entry<Item, String>> entries = new ArrayList<>(RECIPE_CHOICES.entrySet());
        int start = Math.max(0, entries.size() - MAX_RECIPE_CHOICES);
        List<RequestCraftTreePayload.Choice> choices = new ArrayList<>(entries.size() - start);
        for (int i = start; i < entries.size(); i++) {
            Map.Entry<Item, String> entry = entries.get(i);
            choices.add(new RequestCraftTreePayload.Choice(new ItemStack(entry.getKey()),
                    entry.getValue()));
        }
        // 空 recipeId 是「恢复自动配方」的标记，服务端会删掉存档里的那条
        for (Item item : PENDING_RESETS) {
            if (choices.size() >= MAX_RECIPE_CHOICES) break;
            choices.add(new RequestCraftTreePayload.Choice(new ItemStack(item), ""));
        }
        PENDING_RESETS.clear();
        return choices;
    }

    public static void chooseRecipe(Item item, String recipeId) {
        if (item == null || recipeId == null || recipeId.isBlank()) return;
        PINNED.add(item);
        rememberRecipe(item, recipeId);
    }

    /** Shift+点击徽标：这条物品恢复自动配方，并清掉服务端存档里的选择。 */
    public static void resetRecipe(Item item) {
        if (item == null) return;
        PINNED.remove(item);
        RECIPE_CHOICES.remove(item);
        PENDING_RESETS.add(item);
    }

    private static void rememberRecipe(Item item, String recipeId) {
        if (item == null || recipeId == null || recipeId.isBlank()) return;
        if (RECIPE_CHOICES.containsKey(item)) {
            if (RECIPE_CHOICES.get(item).equals(recipeId)) return;
            RECIPE_CHOICES.remove(item);
        }
        RECIPE_CHOICES.put(item, recipeId);
    }

    public static String searchQuery() {
        return SEARCH_QUERY;
    }

    public static void setSearchQuery(String query) {
        SEARCH_QUERY = query == null ? "" : query;
    }

    public static boolean stockAggregate() {
        return STOCK_AGGREGATE;
    }

    public static void setStockAggregate(boolean aggregate) {
        STOCK_AGGREGATE = aggregate;
    }

    /** 从任意界面请求批次库；回包到达后打开批次面板。 */
    public static void requestBatches(net.minecraft.client.gui.screens.Screen parent) {
        BATCH_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                com.slvniubi1.recursivecraft.network.CraftBatchActionPayload.open());
    }

    public static void craftBatches(com.slvniubi1.recursivecraft.network.CraftBatchListPayload payload) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof CraftBatchScreen screen) {
            screen.onBatches(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = BATCH_PARENT;
        BATCH_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new CraftBatchScreen(payload, parent));
    }

    /** 从任意界面请求方案库；回包到达后回到请求它的那个界面。 */
    public static void requestPlans(net.minecraft.client.gui.screens.Screen parent) {
        PLAN_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                com.slvniubi1.recursivecraft.network.PatternPlanActionPayload.open());
    }

    public static void plans(com.slvniubi1.recursivecraft.network.PatternPlanListPayload payload) {
        LAST_PLANS = payload;
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof PatternPlanScreen screen) {
            screen.onPlans(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = PLAN_PARENT;
        PLAN_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new PatternPlanScreen(payload, parent));
    }

    /** 从网格或合成树打开任务面板。 */
    public static void requestTasks(net.minecraft.client.gui.screens.Screen parent) {
        TASK_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                com.slvniubi1.recursivecraft.network.TaskActionPayload.refresh());
    }

    public static void tasks(com.slvniubi1.recursivecraft.network.TasksPayload payload) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof TasksScreen screen) {
            screen.onTasks(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = TASK_PARENT;
        TASK_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new TasksScreen(payload, parent));
    }

    /** 从合成树 / 清单打开批量预演面板。 */
    public static void requestBatchPreview(boolean list, net.minecraft.world.item.ItemStack target,
                                           int count, net.minecraft.client.gui.screens.Screen parent) {
        PREVIEW_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                list ? com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.ofList()
                        : com.slvniubi1.recursivecraft.network.RequestBatchPreviewPayload.of(target, count));
    }

    public static void batchPreview(com.slvniubi1.recursivecraft.network.BatchPreviewPayload payload) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof BatchPreviewScreen screen) {
            screen.onPreview(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = PREVIEW_PARENT;
        PREVIEW_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new BatchPreviewScreen(payload, parent));
    }

    /** 从合成树 / 清单打开整单精算。 */
    public static void requestOrderAudit(boolean list, net.minecraft.world.item.ItemStack target,
                                         int count, net.minecraft.client.gui.screens.Screen parent) {
        AUDIT_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                list ? com.slvniubi1.recursivecraft.network.RequestOrderAuditPayload.ofList()
                        : com.slvniubi1.recursivecraft.network.RequestOrderAuditPayload.of(target, count));
    }

    public static void orderAudit(com.slvniubi1.recursivecraft.network.OrderAuditPayload payload) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof OrderAuditScreen screen) {
            screen.onAudit(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = AUDIT_PARENT;
        AUDIT_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new OrderAuditScreen(payload, parent));
    }

    /** 从任意界面打开补料清单。 */
    public static void requestRestock(net.minecraft.client.gui.screens.Screen parent) {
        RESTOCK_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                com.slvniubi1.recursivecraft.network.RestockActionPayload.open());
    }

    public static void restock(com.slvniubi1.recursivecraft.network.RestockListPayload payload) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof RestockListScreen screen) {
            screen.onList(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = RESTOCK_PARENT;
        RESTOCK_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new RestockListScreen(payload, parent));
    }

    /** 从合成树 / 清单 / 样板体检打开配方一致性检查。 */
    public static void requestPatternMatch(boolean list, net.minecraft.world.item.ItemStack target,
                                           int count, net.minecraft.client.gui.screens.Screen parent) {
        MATCH_PARENT = parent;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                list ? com.slvniubi1.recursivecraft.network.RequestPatternMatchPayload.ofList()
                        : com.slvniubi1.recursivecraft.network.RequestPatternMatchPayload.of(target, count));
    }

    public static void patternMatch(com.slvniubi1.recursivecraft.network.PatternMatchPayload payload) {
        net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof PatternMatchScreen screen) {
            screen.onMatch(payload);
            return;
        }
        net.minecraft.client.gui.screens.Screen parent = MATCH_PARENT;
        MATCH_PARENT = null;
        if (parent == null) {
            if (minecraft.screen == null) return;
            parent = minecraft.screen;
        }
        minecraft.setScreen(new PatternMatchScreen(payload, parent));
    }

    public static boolean isDone(net.minecraft.world.item.Item item) {
        return item != null && DONE_STEPS.contains(item);
    }

    public static void toggleDone(net.minecraft.world.item.Item item) {
        if (item == null) return;
        if (!DONE_STEPS.remove(item)) DONE_STEPS.add(item);
    }

    public static void clearDone() {
        DONE_STEPS.clear();
    }

    /** 发出树请求前调用，用于配对迟到的响应。 */
    public static void beginRequest() {
        awaiting++;
    }

    /** 下钻或改数量前调用：新树到达后可以「←」返回当前这棵。 */
    public static void expectNextAsChild() {
        pendingChild = true;
    }

    /** 从网格重新打开：清空历史。 */
    public static void reset() {
        HISTORY.clear();
        current = null;
        pendingChild = false;
        awaiting = 0;
        discard = 0;
        RECIPE_CHOICES.clear();
        PINNED.clear();
        SEARCH_QUERY = "";
        STOCK_AGGREGATE = false;
        DONE_STEPS.clear();
        LAST_PLANS = null;
        PLAN_PARENT = null;
        TASK_PARENT = null;
        PREVIEW_PARENT = null;
        AUDIT_PARENT = null;
        RESTOCK_PARENT = null;
        MATCH_PARENT = null;
        BATCH_PARENT = null;
        PENDING_RESETS.clear();
    }

    /** 玩家主动关窗：历史作废，未回来的请求标记为丢弃。 */
    public static void onScreenClosed() {
        discard += awaiting;
        awaiting = 0;
        HISTORY.clear();
        current = null;
        pendingChild = false;
        RECIPE_CHOICES.clear();
        PINNED.clear();
        SEARCH_QUERY = "";
        STOCK_AGGREGATE = false;
        DONE_STEPS.clear();
        LAST_PLANS = null;
        PLAN_PARENT = null;
        TASK_PARENT = null;
        PREVIEW_PARENT = null;
        AUDIT_PARENT = null;
        RESTOCK_PARENT = null;
        MATCH_PARENT = null;
        BATCH_PARENT = null;
        PENDING_RESETS.clear();
    }

    public static boolean canGoBack() {
        return !HISTORY.isEmpty();
    }

    public static void goBack() {
        if (HISTORY.isEmpty()) return;
        CraftTreePayload previous = HISTORY.pop();
        current = previous;
        pendingChild = false;
        rememberRecipes(previous);
        Minecraft.getInstance().setScreen(new CraftTreeScreen(previous));
    }

    /** 服务端回执：交给当前打开的合成树界面就地显示。 */
    public static void reply(AutocraftReplyPayload payload) {
        if (Minecraft.getInstance().screen instanceof CraftTreeScreen screen) {
            screen.onReply(payload);
        }
    }

    /**
     * 配方对比结果。
     *
     * <p>只有玩家还停在合成树上时才打开对比面板：请求发出后玩家可能已经关窗，
     * 迟到的响应不该再弹一个界面出来。</p>
     */
    public static void openCompare(RecipeComparisonPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!(minecraft.screen instanceof CraftTreeScreen parent)) return;
        if (payload.options().size() < 2) {
            parent.onCompareUnavailable();
            return;
        }
        minecraft.setScreen(new RecipeCompareScreen(payload, parent));
    }
}
