package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.AutocraftReplyPayload;
import com.slvniubi1.recursivecraft.network.CraftListActionPayload;
import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.network.CompareRecipesPayload;
import com.slvniubi1.recursivecraft.network.RequestAutocraftPayload;
import com.slvniubi1.recursivecraft.network.RequestCraftTreePayload;
import com.slvniubi1.recursivecraft.network.MachineTaskActionPayload;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import com.slvniubi1.recursivecraft.plan.RecipeOption;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 可视化合成树 / 合成清单（0.6 引入，0.10 扩展）。
 *
 * <p>纯原版 Screen 绘制，不依赖 JEI/REI：左边物品图标，按深度缩进，
 * 颜色区分「可合成 / 基础材料 / 库存足够 / 循环 / 重复引用」；底部汇总缺料、
 * 工作站、燃料与 RS 样板覆盖。</p>
 *
 * <p>0.9：样板标记、燃料估算、缺口过滤、面板自适应缩放、键盘滚动。</p>
 *
 * <p>0.10：</p>
 * <ul>
 *   <li>合成清单：多个目标合并成一棵树，材料与缺口按总量计算；</li>
 *   <li>「＋清单」把当前目标加进去，清单里每行可单独删除；</li>
 *   <li>数量输入框：不想按 60 次 +64 时直接打字，回车重算；</li>
 *   <li>「复制」或 Ctrl+C 把缺料清单贴进剪贴板；F5 刷新库存；</li>
 *   <li>提交结果超过一行时自动换行显示，不再被截成一句半。</li>
 * </ul>
 *
 * <p>0.11：</p>
 * <ul>
 *   <li>树内搜索（Ctrl+F / 「搜索」按钮）：输入名称过滤，自动保留匹配项的祖先链，
 *       匹配文字黄色高亮；</li>
 *   <li>手动换配方：同一产物有多条配方时行尾显示「配方 2/5」，点击循环切换，
 *       改数量 / 下钻 / 刷新都会保留选择。</li>
 * </ul>
 *
 * <p>0.12：右键任意合成行（或按 C）打开配方对比面板，并排看几条方案的总消耗。</p>
 *
 * <p>0.13：顶栏「聚合 / 单网」切换库存来源。聚合会把当前网格网络与附近其它
 * 互不相连的 RS 网络合并计算，只影响规划；提交仍走当前网格所在的网络。
 * 悬停副标题可以看到每张网络的规模。</p>
 *
 * <p>0.14：顶栏「工序」或 P 打开线性工序视图：按依赖顺序 / 工作站分组看每一步，
 * 逐条打勾照着做。</p>
 *
 * <p>0.15：顶栏「样板」或 B 打开样板体检：列出缺 RS 样板的步骤，按影响排序，
 * 并给出每个样板该放什么。</p>
 *
 * <p>0.17：手动换过的配方存进玩家存档，关窗与重启后仍生效；Shift+点击徽标
 * 恢复该物品的默认配方。</p>
 *
 * <p>0.18：T 键打开 RS 自动合成任务面板，看进度、取消任务。</p>
 *
 * <p>0.20：V 键打开提交前批量预演总览，逐目标看 RS 能否自动合成。</p>
 *
 * <p>0.21：E 键打开整单材料精算，按材料合并缺口并核对样板覆盖。</p>
 *
 * <p>0.22：G 键打开补料清单，把缺口材料带出门并按条目勾选。</p>
 *
 * <p>0.24：M 键检查树里选的配方与网络样板是否一致。</p>
 *
 * <p>0.25：H 键打开帮助与快捷键总览。</p>
 *
 * <p>0.28：K 键打开合成清单批次库，保存 / 加载整份清单；清单模式顶栏也有「批次」按钮。</p>
 */
public final class CraftTreeScreen extends RcScreen {

    private static final int MAX_WIDTH = 760;
    private static final int MAX_HEIGHT = 430;
    private static final int ROW = 34;
    private static final int HEADER = 64;
    private static final int FOOTER = 58;
    private static final int MAX_INDENT = 8;
    private static final int MIN_COUNT = 1;
    private static final int MAX_COUNT = 99_999;

    private final CraftTreePayload data;
    private final boolean listMode;

    private int count;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int contentRight;
    private int sideLeft;
    private final List<int[]> dashboardMissingBounds = new ArrayList<>();
    private final List<ItemStack> dashboardMissingStacks = new ArrayList<>();
    private final List<int[]> dashboardTargetBounds = new ArrayList<>();
    private final List<ItemStack> dashboardTargetStacks = new ArrayList<>();
    private final List<int[]> dashboardStationBounds = new ArrayList<>();
    private final List<String> dashboardStationNames = new ArrayList<>();
    /** 由不可变 payload 预聚合，避免每帧绘制概览时重复扫描所有树节点。 */
    private final Map<Item, Long> dashboardBaseStock = new HashMap<>();
    private final Map<String, DashboardStationSummary> dashboardStationSummary = new HashMap<>();

    private static final class DashboardStationSummary {
        private int steps;
        private long crafts;

        private void add(long amount) {
            if (steps < Integer.MAX_VALUE) steps++;
            crafts = crafts > Long.MAX_VALUE - amount ? Long.MAX_VALUE : crafts + amount;
        }
    }
    private int listTop;
    private int listBottom;
    private int controlsY;
    private int scroll;
    /** 右侧概览栏独立滚动位置，不影响左侧配方树。 */
    private int dashboardScroll;
    /** 右侧概览滚动条拖动状态。 */
    private boolean dashboardScrollbarDragging;
    private int dashboardScrollbarDragOffset;
    /** 当前帧右侧概览栏的悬停提示，延后到控件绘制后显示。 */
    private ItemStack dashboardHoveredStack;
    private String dashboardHoveredText;

    private boolean gapsOnly;
    private List<CraftTreePayload.Entry> visible = List.of();
    /** 与 {@link #visible} 平行：这一行是清单里的第几项，-1 表示不是根节点 */
    private List<Integer> visibleRoots = List.of();

    private Button submitButton;
    private Button filterButton;
    private Button listButton;
    private Button copyButton;
    private Button searchButton;
    private Button aggregateButton;
    private Button processButton;
    private Button auditButton;
    private EditBox countBox;
    private EditBox searchBox;
    private boolean searchOpen;
    /** 搜索框里当前的文字（小写比较在过滤时做），空串表示不过滤 */
    private String searchText = "";
    /** 命中行数（不含为了显示祖先链而保留的行） */
    private int searchMatches;
    /** 每次重绘重建：配方徽标的点击热区，key 是 visible 下标 */
    private final Map<Integer, int[]> recipeBadgeBounds = new HashMap<>();
    /** 悬停行延后到控件之后画 tooltip，避免被按钮/搜索框盖住 */
    private CraftTreePayload.Entry hoveredEntry;
    private int hoveredTargetIndex = -1;
    /** 悬停行在 visible 里的下标；C 键用它打开配方对比 */
    private int hoveredVisibleIndex = -1;
    private int hoveredMouseX;
    private int hoveredMouseY;
    /** 副标题（库存行）是否悬停：延后画来源明细，避免被标题按钮盖住 */
    private boolean subtitleHovered;
    private String countText;
    private boolean submitting;
    private long submitDeadline;
    private String statusText = "";
    private int statusColor = 0xFFFFFF;
    private long statusUntil;
    /** 最近一次从概览栏定位到的树行，短暂强调以便快速找到。 */
    private int focusedTreeRow = -1;
    private long focusedTreeUntil;
    /** 上次从概览定位的材料及其行号，用于重复点击时循环定位同种材料。 */
    private ItemStack lastFocusedItem = ItemStack.EMPTY;
    private int lastFocusedItemRow = -1;
    /** 上次定位的工作站及其行号，用于重复点击时循环定位。 */
    private String lastFocusedStation = "";
    private int lastFocusedStationRow = -1;

    public CraftTreeScreen(CraftTreePayload data) {
        super(Component.literal(data.list() ? "合成清单" : "合成树"));
        this.data = data;
        this.listMode = data.list();
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.BASE.ordinal()) {
                dashboardBaseStock.putIfAbsent(entry.stack().getItem(), entry.stock());
            }
            if (!entry.station().isEmpty()) {
                dashboardStationSummary.computeIfAbsent(entry.station(), ignored ->
                        new DashboardStationSummary()).add(entry.crafts());
            }
        }
        this.count = Math.max(MIN_COUNT, data.count());
    }

    @Override
    protected void init() {
        // 先按窗口收缩，再保证一个最小可用尺寸（180×110 小于任何正常 GUI 逻辑分辨率）
        panelW = Math.max(180, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(110, Math.min(MAX_HEIGHT, height - 12));
        // 窗口尺寸变化会重新初始化屏幕；避免旧布局下的拖动状态污染新布局。
        dashboardScrollbarDragging = false;
        dashboardScrollbarDragOffset = 0;
        dashboardScroll = Mth.clamp(dashboardScroll, 0, maxDashboardScroll());
        // init 可能由窗口缩放触发；首帧绘制前不能让旧布局的点击热区继续生效。
        dashboardMissingBounds.clear();
        dashboardMissingStacks.clear();
        dashboardTargetBounds.clear();
        dashboardTargetStacks.clear();
        dashboardStationBounds.clear();
        dashboardStationNames.clear();
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        contentRight = left + (panelW >= 560 ? panelW * 72 / 100 : panelW);
        sideLeft = contentRight + 2;
        listTop = top + HEADER;
        listBottom = top + panelH - FOOTER;
        if (listBottom < listTop + ROW) listBottom = listTop + ROW;
        controlsY = top + panelH - 24;

        if (!listMode) initCountControls();
        initHeaderButtons();
        initSearchBox();

        int submitW = listMode ? Math.min(136, panelW - 16) : submitWidth();
        int submitRight = panelW >= 560 ? contentRight : left + panelW;
        submitButton = Button.builder(Component.literal(submitLabel()), b -> submit())
                .bounds(submitRight - submitW - 8, controlsY, submitW, 20)
                .build();
        if (listMode && data.targets().isEmpty()) submitButton.active = false;
        addRenderableWidget(submitButton);

        refreshVisible();
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    private String submitLabel() {
        if (listMode) return "全部提交";
        return panelW >= 360 ? "提交 RS 自动合成" : "提交合成";
    }

    private int submitWidth() {
        if (panelW >= 380) return 142;
        if (panelW >= 250) return 108;
        return panelW - 16;
    }

    /** 数量控件：±1/±64 按钮 + 可直接输入的数字框（窄屏自动降级）。 */
    private void initCountControls() {
        if (panelW < 250) return; // 太窄：只在标题里显示数量

        if (panelW >= 380) {
            addRenderableWidget(Button.builder(Component.literal("-64"), b -> changeCount(-64))
                    .bounds(left + 10, controlsY, 32, 20).build());
            addRenderableWidget(Button.builder(Component.literal("-1"), b -> changeCount(-1))
                    .bounds(left + 44, controlsY, 26, 20).build());
            addRenderableWidget(Button.builder(Component.literal("+1"), b -> changeCount(1))
                    .bounds(left + 130, controlsY, 26, 20).build());
            addRenderableWidget(Button.builder(Component.literal("+64"), b -> changeCount(64))
                    .bounds(left + 160, controlsY, 32, 20).build());
            countBox = newCountBox(left + 74, 52);
        } else {
            addRenderableWidget(Button.builder(Component.literal("-1"), b -> changeCount(-1))
                    .bounds(left + 10, controlsY, 26, 20).build());
            addRenderableWidget(Button.builder(Component.literal("+1"), b -> changeCount(1))
                    .bounds(left + 88, controlsY, 26, 20).build());
            countBox = newCountBox(left + 40, 44);
        }
        addRenderableWidget(countBox);
    }

    private EditBox newCountBox(int x, int w) {
        EditBox box = new EditBox(font, x, controlsY, w, 20, Component.literal("数量"));
        box.setMaxLength(5);
        box.setFilter(s -> s.isEmpty() || s.chars().allMatch(Character::isDigit));
        box.setTooltip(Tooltip.create(Component.literal(
                "制作数量：本次再合成多少，已有同种库存不会抵扣")));
        String text = countText != null ? countText : String.valueOf(count);
        box.setValue(text);
        box.setResponder(s -> countText = s);
        return box;
    }

    /** 右上角小按钮：按宽度决定显示文字还是只留符号。 */
    private void initHeaderButtons() {
        boolean wide = panelW >= 340;
        int right = left + panelW - 8;

        if (panelW >= 520) {
            right -= 44;
            addRenderableWidget(Button.builder(Component.literal("总览"), b -> openOverview())
                    .bounds(right, top + 40, 40, 18)
                    .tooltip(Tooltip.create(Component.literal("材料总览：缺料、待加工、库存消耗分栏查看")))
                    .build());
        }
        right -= 18;
        if (ClientTreeHook.canGoBack()) {
            addRenderableWidget(Button.builder(Component.literal("←"), b -> ClientTreeHook.goBack())
                    .bounds(right, top + 40, 18, 18).build());
        }
        right -= 32;
        filterButton = Button.builder(Component.literal(gapsOnly ? "全部" : "缺口"), b -> toggleFilter())
                .bounds(right, top + 40, 28, 18).build();
        addRenderableWidget(filterButton);

        right -= 32;
        copyButton = Button.builder(Component.literal("复制"), b -> copyToClipboard())
                .bounds(right, top + 40, 28, 18)
                .tooltip(Tooltip.create(Component.literal("复制缺料清单（Ctrl+C）")))
                .build();
        addRenderableWidget(copyButton);

        if (panelW >= 300) {
            right -= 32;
            searchButton = Button.builder(Component.literal("搜索"), b -> toggleSearch())
                    .bounds(right, top + 40, 28, 18)
                    .tooltip(Tooltip.create(Component.literal("按名称过滤树（Ctrl+F）")))
                    .build();
            addRenderableWidget(searchButton);
        }

        if (panelW >= 300) {
            right -= 32;
            aggregateButton = Button.builder(Component.literal(stockModeLabel()), b -> toggleAggregate())
                    .bounds(right, top + 40, 28, 18)
                    .tooltip(Tooltip.create(Component.literal(
                            "库存来源：单网 / 聚合\n聚合会把附近其它互不相连的 RS 网络并入规划\n"
                                    + "（自动合成仍只走当前网格所在的网络）")))
                    .build();
            addRenderableWidget(aggregateButton);
        }

        if (panelW >= 480 && data.entries().stream().anyMatch(entry -> entry.machineTarget() != null)) {
            right -= 48;
            Button queueMachine = Button.builder(Component.literal("排队"), b -> {
                PacketDistributor.sendToServer(MachineTaskActionPayload.queueNextStep());
                setStatus("已发送首个机器工序排队请求", 0xFFE6C66A, 3000);
            }).bounds(right, top + 40, 44, 18)
                    .tooltip(Tooltip.create(Component.literal("将当前计划中的首个机器工序加入服务端任务队列")))
                    .build();
            addRenderableWidget(queueMachine);
        }

        if (panelW >= 320) {
            right -= 28;
            processButton = Button.builder(Component.literal("工序"), b -> openProcess())
                    .bounds(right, top + 40, 26, 18)
                    .tooltip(Tooltip.create(Component.literal(
                            "线性工序清单：按依赖顺序或工作站分组，逐条打勾（P）")))
                    .build();
            addRenderableWidget(processButton);
        }

        if (panelW >= 360) {
            right -= 28;
            auditButton = Button.builder(Component.literal("样板"), b -> openAudit())
                    .bounds(right, top + 40, 26, 18)
                    .tooltip(Tooltip.create(Component.literal(
                            "样板体检：列出没有 RS 样板的步骤，并给出样板建议（B）")))
                    .build();
            addRenderableWidget(auditButton);
        }

        if (listMode && panelW >= 400) {
            right -= 46;
            Button batches = Button.builder(Component.literal("批次"), b -> openBatches())
                    .bounds(right, top + 40, 44, 18)
                    .tooltip(Tooltip.create(Component.literal(
                            "合成清单批次库：保存 / 加载整份清单（K）")))
                    .build();
            addRenderableWidget(batches);
        }

        if (!wide) return;
        right -= 50;
        if (listMode) {
            listButton = Button.builder(Component.literal("清空"), b -> clearList())
                    .bounds(right, top + 40, 46, 18)
                    .tooltip(Tooltip.create(Component.literal("清空整份清单")))
                    .build();
        } else {
            listButton = Button.builder(Component.literal("＋清单"), b -> addToList())
                    .bounds(right, top + 40, 46, 18)
                    .tooltip(Tooltip.create(Component.literal("把这个目标加进合成清单，和其他目标合并计算")))
                    .build();
        }
        addRenderableWidget(listButton);
    }

    /**
     * 搜索框占第二行（原本显示库存/节点数的位置），打开时替换副标题。
     * 右侧留 52px 显示命中数，输入时不再重排布局。
     */
    private void initSearchBox() {
        if (panelW < 240) return;
        searchText = ClientTreeHook.searchQuery();
        int boxW = Math.max(80, Math.min(panelW >= 280 ? panelW - 20 - 52 : panelW - 20, contentRight - left - 72));
        searchBox = new EditBox(font, left + 10, top + 18, boxW, 13, Component.literal("搜索"));
        searchBox.setMaxLength(32);
        searchBox.setHint(Component.literal("搜索材料…"));
        searchBox.setValue(searchText);
        searchBox.setResponder(value -> {
            searchText = value;
            ClientTreeHook.setSearchQuery(value);
            refreshVisible();
            scroll = 0;
        });
        if (searchOpen || !searchText.isEmpty()) {
            searchOpen = true;
            searchBox.setVisible(true);
            if (searchButton != null) searchButton.setMessage(Component.literal("关闭"));
        } else {
            searchBox.setVisible(false);
        }
        addRenderableWidget(searchBox);
    }

    private void toggleSearch() {
        if (searchOpen) {
            closeSearch();
        } else {
            openSearch();
        }
    }

    /**
     * 外部界面（例如样板体检）请求把搜索词设成某个物品名，回到树里直接定位。
     * 窄屏没有搜索框时仍然按文字过滤，只是不显示输入框。
     */
    public void focusSearch(String query) {
        searchText = query == null ? "" : query;
        ClientTreeHook.setSearchQuery(searchText);
        searchOpen = !searchText.isEmpty();
        if (searchBox != null) {
            searchBox.setValue(searchText);
            searchBox.setVisible(searchOpen);
            if (searchButton != null) {
                searchButton.setMessage(Component.literal(searchOpen ? "关闭" : "搜索"));
            }
        }
        refreshVisible();
        scroll = 0;
    }

    private void openSearch() {
        if (searchBox == null) return;
        searchOpen = true;
        searchBox.setVisible(true);
        setFocused(searchBox);
        searchBox.setFocused(true);
        if (searchButton != null) searchButton.setMessage(Component.literal("关闭"));
        refreshVisible();
    }

    /** 关闭搜索并把树恢复成完整列表。 */
    private void closeSearch() {
        searchOpen = false;
        if (searchBox == null) {
            searchText = "";
            ClientTreeHook.setSearchQuery("");
            refreshVisible();
            scroll = 0;
            return;
        }
        searchBox.setVisible(false);
        searchBox.setFocused(false);
        setFocused(null);
        if (searchButton != null) searchButton.setMessage(Component.literal("搜索"));
        if (!searchText.isEmpty()) {
            searchText = "";
            searchBox.setValue("");
            ClientTreeHook.setSearchQuery("");
            refreshVisible();
            scroll = 0;
        }
    }

    private void toggleFilter() {
        gapsOnly = !gapsOnly;
        if (filterButton != null) {
            filterButton.setMessage(Component.literal(gapsOnly ? "全部" : "缺口"));
        }
        refreshVisible();
        scroll = 0;
    }

    // ------------------------------------------------------------------
    // 库存来源（0.13）
    // ------------------------------------------------------------------

    private static String stockModeLabel() {
        return ClientTreeHook.stockAggregate() ? "聚合" : "单网";
    }

    /**
     * 切换库存来源并重算。
     *
     * <p>只改规划用的库存，不改提交目标：RS 的自动合成永远提交到当前网格
     * 所在的那张网络。聚合结果会让「还缺多少」变小，但按提交按钮时
     * RS 的预演仍按自己那张网络算，这是有意为之。</p>
     */
    private void toggleAggregate() {
        ClientTreeHook.setStockAggregate(!ClientTreeHook.stockAggregate());
        if (aggregateButton != null) {
            aggregateButton.setMessage(Component.literal(stockModeLabel()));
        }
        refresh(ClientTreeHook.stockAggregate()
                ? "正在聚合附近网络…"
                : "正在切回单网络…");
    }

    private void refreshVisible() {
        // 可见行索引会因搜索/筛选变化而重排，避免旧索引误高亮另一条材料。
        clearTreeFocus();
        lastFocusedItem = ItemStack.EMPTY;
        lastFocusedItemRow = -1;
        lastFocusedStation = "";
        lastFocusedStationRow = -1;
        List<CraftTreePayload.Entry> entries = data.entries();
        String query = searchText == null ? "" : searchText.trim().toLowerCase(Locale.ROOT);
        boolean searching = !query.isEmpty();

        // 先标记命中行，再沿 depth 栈把祖先也保留下来：
        // 只显示一个孤零零的子节点会让人看不出它属于哪条链。
        int n = entries.size();
        boolean[] keep = new boolean[n];
        boolean[] match = new boolean[n];
        searchMatches = 0;
        if (searching && n > 0) {
            int[] lastAtDepth = new int[128];
            Arrays.fill(lastAtDepth, -1);
            for (int i = 0; i < n; i++) {
                CraftTreePayload.Entry entry = entries.get(i);
                int depth = Math.min(Math.max(0, entry.depth()), lastAtDepth.length - 1);
                if (matchesSearch(entry, query)) {
                    match[i] = true;
                    for (int d = depth; d >= 0; d--) {
                        int ancestor = lastAtDepth[d];
                        if (ancestor < 0) break;
                        keep[ancestor] = true;
                    }
                }
                lastAtDepth[depth] = i;
                for (int d = depth + 1; d < lastAtDepth.length; d++) lastAtDepth[d] = -1;
            }
        }

        List<CraftTreePayload.Entry> out = new ArrayList<>(n);
        List<Integer> roots = new ArrayList<>(n);
        int rootCursor = 0;
        for (int i = 0; i < n; i++) {
            CraftTreePayload.Entry entry = entries.get(i);
            int targetIndex = -1;
            if (entry.kind() == CraftPlanner.Kind.ROOT.ordinal()) {
                targetIndex = rootCursor++;
            }
            if (searching && !keep[i]) continue;
            if (gapsOnly && entry.kind() == CraftPlanner.Kind.STOCK.ordinal()) continue;
            if (searching && match[i]) searchMatches++;
            out.add(entry);
            roots.add(targetIndex);
        }
        visible = out;
        visibleRoots = roots;
    }

    /** 名称或注册名包含关键字（大小写不敏感），中英文客户端都能搜。 */
    private static boolean matchesSearch(CraftTreePayload.Entry entry, String query) {
        if (entry.stack().isEmpty()) return false;
        String name = entry.stack().getHoverName().getString().toLowerCase(Locale.ROOT);
        if (name.contains(query)) return true;
        var key = BuiltInRegistries.ITEM.getKey(entry.stack().getItem());
        return key != null && key.toString().toLowerCase(Locale.ROOT).contains(query);
    }

    // ------------------------------------------------------------------
    // 数量
    // ------------------------------------------------------------------

    /** 单个目标请求：带上当前库存来源与手动配方选择。 */
    private RequestCraftTreePayload requestFor(ItemStack target, int count) {
        return new RequestCraftTreePayload(target, count, false,
                ClientTreeHook.stockAggregate(), ClientTreeHook.recipeChoices());
    }

    /** 清单请求：同样保留库存来源与配方选择。 */
    private static RequestCraftTreePayload listRequest() {
        return RequestCraftTreePayload.ofList(ClientTreeHook.recipeChoices(),
                ClientTreeHook.stockAggregate());
    }

    /** 输入框里有合法数字就用它，否则用当前已应用的数量。 */
    /** 0.20：供批量预演面板复用当前目标与数量。 */
    public net.minecraft.world.item.ItemStack targetStack() {
        return data.target();
    }

    public int targetCount() {
        return effectiveCount();
    }

    private int effectiveCount() {
        if (countBox == null) return count;
        try {
            int value = Integer.parseInt(countBox.getValue());
            return value >= MIN_COUNT && value <= MAX_COUNT ? value : count;
        } catch (NumberFormatException e) {
            return count;
        }
    }

    private void changeCount(int delta) {
        changeCountTo(Mth.clamp(count + delta, MIN_COUNT, MAX_COUNT));
    }

    private void changeCountTo(int next) {
        int value = Mth.clamp(next, MIN_COUNT, MAX_COUNT);
        if (value == count) return;
        count = value;
        countText = String.valueOf(value);
        if (countBox != null) countBox.setValue(countText);
        // 新树到来后压栈，可以用「←」回到当前这棵
        ClientTreeHook.expectNextAsChild();
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(requestFor(data.target().copy(), value));
        setStatus("正在按 × " + value + " 重新展开…", 0xAAAAAA, 3000);
    }

    private void applyCountInput() {
        int value = effectiveCount();
        if (value == count) {
            setStatus("数量没有变化", 0xAAAAAA, 2000);
            return;
        }
        changeCountTo(value);
    }

    // ------------------------------------------------------------------
    // 清单
    // ------------------------------------------------------------------

    private void addToList() {
        if (data.target().isEmpty()) return;
        int amount = effectiveCount();
        // ADD 只回一条文字回执，不会发新树，所以不需要登记「等树」计数
        PacketDistributor.sendToServer(CraftListActionPayload.add(data.target().copy(), amount));
        setStatus("正在加入清单…", 0xAAAAAA, 2000);
    }

    private void clearList() {
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(CraftListActionPayload.clear());
        // 服务端只改存档、不回树；客户端紧接着重新请求，以保留手动配方选择
        PacketDistributor.sendToServer(listRequest());
    }

    private void removeListEntry(int index) {
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(CraftListActionPayload.remove(index));
        PacketDistributor.sendToServer(listRequest());
    }

    /**
     * 换配方：把这一行的候选列表往后挪一格，重新出树。
     *
     * <p>不做下钻，所以不压历史栈；新树到达后原地替换当前界面。</p>
     */
    private void cycleRecipe(int visibleIndex, boolean reset) {
        if (visibleIndex < 0 || visibleIndex >= visible.size()) return;
        CraftTreePayload.Entry entry = visible.get(visibleIndex);
        if (!entry.switchable()) return;

        String name = entry.stack().getHoverName().getString();
        String message;
        if (reset) {
            // Shift+点击：恢复自动配方，请求里带空 id 让服务端删掉存档选择
            ClientTreeHook.resetRecipe(entry.stack().getItem());
            message = "已恢复自动配方：" + name + "（存档选择已清除）";
        } else {
            List<RecipeOption> options = entry.recipes();
            int current = 0;
            for (int i = 0; i < options.size(); i++) {
                if (options.get(i).id().equals(entry.recipeId())) {
                    current = i;
                    break;
                }
            }
            RecipeOption next = options.get((current + 1) % options.size());
            ClientTreeHook.chooseRecipe(entry.stack().getItem(), next.id());
            message = "已换配方：" + name + " → " + next.label().getString()
                    + "（已保存到存档）";
        }
        ClientTreeHook.beginRequest();
        if (listMode) {
            PacketDistributor.sendToServer(listRequest());
        } else {
            PacketDistributor.sendToServer(requestFor(data.target().copy(), effectiveCount()));
        }
        setStatus(message, 0x55FF55, 3500);
    }

    /**
     * 配方对比（0.12）：把这行的候选配方交给服务端各算一棵树，摊开比较总消耗。
     *
     * <p>用这一行的需求数量而不是根目标数量：玩家关心的是「这一层要做这么多，
     * 哪条配方更省」。新树不会自动回来，对比结果由服务端单独回一个包。</p>
     */
    private void openCompare(CraftTreePayload.Entry entry) {
        if (entry == null || entry.stack().isEmpty()) return;
        if (!entry.switchable()) {
            setStatus("这个物品只有一条配方，没有可对比的方案", 0xFFFF55, 2500);
            return;
        }
        int amount = (int) Math.max(1, Math.min(MAX_COUNT, entry.total()));
        PacketDistributor.sendToServer(new CompareRecipesPayload(
                entry.stack().copy(), amount, entry.recipeId()));
        setStatus("正在对比 " + entry.stack().getHoverName().getString() + " 的 "
                + entry.recipes().size() + " 条配方…", 0xAAAAAA, 3000);
    }

    /** 服务端说这个物品没有第二条配方（候选可能在两次请求之间被配方重载改掉了）。 */
    public void onCompareUnavailable() {
        setStatus("这个物品只有一条配方，没有可对比的方案", 0xFFFF55, 3000);
    }

    // ------------------------------------------------------------------
    // 提交 / 刷新 / 复制
    // ------------------------------------------------------------------

    private void submit() {
        if (submitting || submitButton == null || !submitButton.active || minecraft == null) return;
        minecraft.setScreen(new ConfirmCraftScreen(this, data, effectiveCount()));
    }

    /** 材料总览页的“提交计划”入口，沿用同一套执行前确认。 */
    public void requestSubmit() {
        submit();
    }

    /** 材料总览页切换库存来源；重算完成后服务端会回传新的树。 */
    public void toggleStockAggregateFromOverview() {
        toggleAggregate();
    }

    /** 材料总览页修改制作次数；复用现有请求通道，不新增协议字段。 */
    public void requestCountFromOverview(int next) {
        if (listMode) return;
        int value = Mth.clamp(next, MIN_COUNT, MAX_COUNT);
        if (value == count) return;
        count = value;
        countText = String.valueOf(value);
        ClientTreeHook.expectNextAsChild();
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(requestFor(data.target().copy(), value));
    }

    /** 材料总览页重新检查库存与样板，结果仍回到合成树。 */
    public void refreshFromOverview() {
        refresh("正在重新检查计划…");
    }

    /** 0.35：材料总览分栏，纯客户端展示，不改变服务端规划。 */
    private void openOverview() {
        if (minecraft != null) {
            minecraft.setScreen(new MaterialOverviewScreen(this, data, effectiveCount()));
        }
    }

    /** 由确认页调用：真正把任务发给服务端。 */
    public void confirmSubmit() {
        if (submitting || submitButton == null) return;
        submitting = true;
        submitDeadline = System.currentTimeMillis() + 15_000;
        submitButton.active = false;
        submitButton.setMessage(Component.literal("提交中…"));
        if (listMode) {
            PacketDistributor.sendToServer(CraftListActionPayload.submit());
        } else {
            PacketDistributor.sendToServer(new RequestAutocraftPayload(data.target().copy(),
                    effectiveCount()));
        }
    }

    private void refresh() {
        refresh("正在刷新库存…");
    }

    private void refresh(String message) {
        if (data.target().isEmpty() && !listMode) return;
        ClientTreeHook.beginRequest();
        if (listMode) {
            PacketDistributor.sendToServer(listRequest());
        } else {
            PacketDistributor.sendToServer(requestFor(data.target().copy(), effectiveCount()));
        }
        setStatus(message, 0xAAAAAA, 2500);
    }

    private void copyToClipboard() {
        if (minecraft == null) return;
        minecraft.keyboardHandler.setClipboard(buildClipboardText());
        setStatus("已复制清单到剪贴板", 0x55FF55, 3000);
    }

    /** 0.28：打开合成清单批次库，保存 / 加载整份清单。 */
    private void openBatches() {
        if (minecraft != null) ClientTreeHook.requestBatches(this);
    }

    /** 0.14：把当前这棵树换成线性工序清单，只读快照，不发新包。 */
    private void openProcess() {
        if (minecraft == null) return;
        minecraft.setScreen(new ProcessViewScreen(data, this));
    }

    /** 0.15：样板体检，列出缺样板步骤与建议。 */
    private void openAudit() {
        if (minecraft == null) return;
        minecraft.setScreen(new PatternAuditScreen(data, this));
    }

    /** 0.18：RS 自动合成任务面板。 */
    private void openTasks() {
        if (minecraft != null) ClientTreeHook.requestTasks(this);
    }

    /** 0.20：提交前批量预演（清单模式预演整单，否则预演当前目标）。 */
    private void openPreview() {
        if (minecraft == null) return;
        if (listMode) {
            ClientTreeHook.requestBatchPreview(true, net.minecraft.world.item.ItemStack.EMPTY,
                    0, this);
        } else {
            ClientTreeHook.requestBatchPreview(false, data.target().copy(), effectiveCount(), this);
        }
    }

    /** 0.21：整单材料精算（按材料合并缺口与样板覆盖）。 */
    private void openOrderAudit() {
        if (minecraft == null) return;
        if (listMode) {
            ClientTreeHook.requestOrderAudit(true, net.minecraft.world.item.ItemStack.EMPTY, 0, this);
        } else {
            ClientTreeHook.requestOrderAudit(false, data.target().copy(), effectiveCount(), this);
        }
    }

    /** 0.22：打开补料清单。 */
    private void openRestock() {
        if (minecraft != null) ClientTreeHook.requestRestock(this);
    }

    /** 0.24：检查树里选的配方与网络样板是否一致。 */
    private void openPatternMatch() {
        if (minecraft == null) return;
        if (listMode) {
            ClientTreeHook.requestPatternMatch(true, net.minecraft.world.item.ItemStack.EMPTY, 0, this);
        } else {
            ClientTreeHook.requestPatternMatch(false, data.target().copy(), effectiveCount(), this);
        }
    }

    /** 0.25：帮助与快捷键总览。 */
    private void openHelp() {
        if (minecraft != null) minecraft.setScreen(new HelpScreen(this));
    }

    /** 纯文本：贴聊天、贴文档、发给队友都能直接看。 */
    private String buildClipboardText() {
        StringBuilder sb = new StringBuilder();
        if (listMode) {
            sb.append("[合成清单] ").append(data.targets().size()).append(" 项\n");
            for (CraftTreePayload.TargetEntry target : data.targets()) {
                sb.append("- ").append(target.stack().getHoverName().getString())
                        .append(" × ").append(target.count()).append('\n');
            }
        } else {
            sb.append("[合成树] ").append(data.target().getHoverName().getString())
                    .append(" × ").append(data.count()).append('\n');
        }
        sb.append("库存：").append(data.stockLabel());
        if (data.aggregated()) sb.append("（仅规划）");
        sb.append('\n');
        if (data.aggregated() && data.stockSources() != null) {
            for (CraftTreePayload.StockSource source : data.stockSources()) {
                sb.append("  · ").append(source.label()).append("：")
                        .append(source.kinds()).append(" 种 / ").append(source.total())
                        .append(" 件\n");
            }
        }

        if (data.bases().isEmpty()) {
            sb.append("材料已凑齐\n");
        } else {
            sb.append("还缺：\n");
            for (CraftTreePayload.BaseEntry base : data.bases()) {
                sb.append("  ").append(base.stack().getHoverName().getString())
                        .append(" × ").append(base.amount()).append('\n');
            }
        }
        if (!data.stations().isEmpty()) {
            sb.append("工作站：\n");
            for (CraftTreePayload.StationEntry station : data.stations()) {
                sb.append("  ").append(station.name()).append(" ").append(station.crafts()).append(" 次");
                if (!station.fuel().isEmpty()) sb.append("（").append(station.fuel()).append("）");
                sb.append('\n');
            }
        }
        if (data.patternedSteps() >= 0) {
            sb.append("样板：").append(data.patternedSteps()).append('/').append(data.craftSteps());
        }
        return sb.toString().trim();
    }

    /** 由客户端网络层在主线程调用。 */
    public void onReply(AutocraftReplyPayload reply) {
        switch (reply.kind()) {
            case PENDING -> setStatus(reply.message(), 0xAAAAAA, 6000);
            case SUCCESS -> {
                finishSubmit();
                setStatus(reply.message(), 0x55FF55, 10_000);
            }
            case WARN -> {
                finishSubmit();
                setStatus(reply.message(), 0xFFFF55, 10_000);
            }
            case ERROR -> {
                finishSubmit();
                setStatus(reply.message(), 0xFF5555, 10_000);
            }
        }
    }

    private void finishSubmit() {
        submitting = false;
        if (submitButton != null) {
            submitButton.active = !(listMode && data.targets().isEmpty());
            submitButton.setMessage(Component.literal(submitLabel()));
        }
    }

    private void setStatus(String text, int color, long millis) {
        statusText = text == null ? "" : text;
        statusColor = color;
        statusUntil = System.currentTimeMillis() + millis;
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);

        // 回执丢了也不能让按钮永远卡在「提交中」
        if (submitting && System.currentTimeMillis() > submitDeadline) {
            finishSubmit();
            setStatus("提交超时：网络可能过大，请稍后重试", 0xFFFF55, 6000);
        }

        graphics.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF050607);
        graphics.fill(left, top, left + panelW, top + panelH, 0xFF0C1714);
        if (panelW >= 560) {
            graphics.fill(contentRight, top + 2, left + panelW - 2, top + panelH - 2, 0xFF12231D);
            graphics.fill(contentRight, top + 2, contentRight + 1, top + panelH - 2, 0xFF376B58);
        }
        graphics.fill(left, top, left + panelW, top + HEADER, 0xFF14251F);
        graphics.fill(left, top, left + panelW, top + 2, 0xFF68C99A);
        graphics.fill(left + 1, top + HEADER, left + panelW - 1, top + HEADER + 1, 0xFF315747);
        graphics.fill(left, top + panelH - FOOTER, left + panelW, top + panelH, 0xFF1B2027);

        int reserve = headerReserve();
        String title = titleText();
        graphics.drawString(font, font.plainSubstrByWidth(title, panelW - reserve),
                left + 10, top + 8, 0xFFFFFFFF, true);

        if (searchOpen && searchBox != null) {
            subtitleHovered = false;
            if (!searchText.trim().isEmpty()) {
                String hits = searchMatches + " 项";
                int hitsX = left + panelW - 10 - font.width(hits);
                graphics.drawString(font, hits, hitsX, top + 21,
                        searchMatches > 0 ? 0xFFFF55 : 0xFF5555, true);
            }
        } else {
            String subtitle = subtitleText();
            String shownSubtitle = font.plainSubstrByWidth(subtitle, panelW - 20);
            graphics.drawString(font, shownSubtitle, left + 10, top + 22, 0xFFB8C2CC, true);
            subtitleHovered = mouseX >= left + 10 && mouseX <= left + 10 + font.width(shownSubtitle)
                    && mouseY >= top + 21 && mouseY <= top + 33;
        }

        hoveredEntry = null;
        hoveredVisibleIndex = -1;
        renderList(graphics, mouseX, mouseY);
        dashboardHoveredStack = null;
        dashboardHoveredText = null;
        if (panelW >= 560) renderDashboard(graphics, mouseX, mouseY);
        renderFooter(graphics);
        renderStatus(graphics);

        super.render(graphics, mouseX, mouseY, partialTick);

        if (hoveredEntry != null) {
            renderRowTooltip(graphics, hoveredEntry, hoveredMouseX, hoveredMouseY,
                    hoveredTargetIndex);
            hoveredEntry = null;
        } else if (subtitleHovered) {
            renderStockTooltip(graphics, mouseX, mouseY);
        } else if (dashboardHoveredStack != null && !dashboardHoveredStack.isEmpty()) {
            graphics.renderTooltip(font, dashboardHoveredStack, mouseX, mouseY);
        } else if (dashboardHoveredText != null && !dashboardHoveredText.isBlank()) {
            graphics.renderTooltip(font, Component.literal(dashboardHoveredText), mouseX, mouseY);
        }
    }

    private String titleText() {
        if (listMode) return "合成清单 · " + data.targets().size() + " 项";
        return "合成树 · " + data.target().getHoverName().getString() + " × " + count;
    }

    private String subtitleText() {
        StringBuilder sb = new StringBuilder("库存：").append(data.stockLabel());
        if (data.aggregated()) sb.append("（仅规划）");
        sb.append(" · ").append(visible.size()).append('/').append(data.entries().size())
                .append(" 个节点");
        if (data.truncated()) sb.append(" · 已截断");
        if (gapsOnly) {
            sb.append(" · 只看缺口");
        } else if (listMode) {
            sb.append(" · 数量为全部目标合计");
        } else {
            sb.append(" · 点合成行可继续展开");
        }
        return sb.toString();
    }

    /** 标题独占第一行；工具栏移到第二行后不再挤占标题宽度。 */
    private int headerReserve() {
        return 16;
    }

    private void renderList(GuiGraphics graphics, int mouseX, int mouseY) {
        recipeBadgeBounds.clear();
        if (visible.isEmpty()) {
            String empty = listMode
                    ? "清单是空的：在任意合成树里点「＋清单」"
                    : (gapsOnly ? "所有材料都已凑齐" : "没有可展开的配方");
            graphics.drawString(font, empty, left + 14, listTop + 8, 0xFFB8C2CC, true);
            return;
        }

        graphics.enableScissor(left + 4, listTop, contentRight - 4, listBottom);

        int y = listTop + 2 - scroll;
        for (int i = 0; i < visible.size(); i++) {
            if (y + ROW > listTop && y < listBottom) {
                if ((i & 1) == 1) {
                    graphics.fill(left + 4, y, contentRight - 4, y + ROW - 2, 0xFF1B3028);
                }
                int targetIndex = i < visibleRoots.size() ? visibleRoots.get(i) : -1;
                drawRow(graphics, visible.get(i), y, mouseX, mouseY, targetIndex, i);
            }
            y += ROW;
        }

        graphics.disableScissor();
        renderScrollbar(graphics);
    }

    private void drawRow(GuiGraphics graphics, CraftTreePayload.Entry entry, int y,
                         int mouseX, int mouseY, int targetIndex, int visibleIndex) {
        int maxIndent = panelW >= 360 ? MAX_INDENT : 5;
        int x = left + 12 + Math.min(entry.depth(), maxIndent) * 10;
        int textY = y + 7;

        boolean hovered = mouseX >= left + 4 && mouseX <= contentRight - 4
                && mouseY >= y && mouseY < y + ROW;
        boolean clickable = entry.kind() == CraftPlanner.Kind.ROOT.ordinal()
                || entry.kind() == CraftPlanner.Kind.CRAFT.ordinal();
        graphics.fill(left + 5, y + 1, contentRight - 7, y + ROW - 2,
                (visibleIndex & 1) == 0 ? 0xFF1B3028 : 0xFF172A23);
        graphics.fill(left + 5, y + 1, left + 7, y + ROW - 2,
                clickable ? 0xFF39765B : 0xFF294638);
        if (hovered && clickable) {
            graphics.fill(left + 5, y + 1, contentRight - 7, y + ROW - 2, 0x2238D9A0);
        }
        if (visibleIndex == focusedTreeRow) {
            long remaining = focusedTreeUntil - System.currentTimeMillis();
            if (remaining > 0) {
                boolean bright = (remaining / 180) % 2 == 0;
                graphics.fill(left + 5, y + 1, contentRight - 7, y + ROW - 2,
                        bright ? 0x5548DFA0 : 0x2A48DFA0);
                graphics.fill(left + 5, y + 1, left + 8, y + ROW - 2,
                        bright ? 0xFF72F0B4 : 0xFF48B987);
            } else {
                focusedTreeRow = -1;
            }
        }

        graphics.renderItem(entry.stack(), x, y + 3);

        boolean removable = listMode && targetIndex >= 0;
        int removeW = removable ? 14 : 0;

        // 先算右侧标记（样板、配方），名称/数量/工作站都按剩余宽度截断，避免叠在一起
        String badge = "";
        int badgeColor = 0;
        if (entry.pattern() == CraftTreePayload.PATTERN_READY) {
            badge = "样板✓";
            badgeColor = 0x55FF55;
        } else if (entry.pattern() == CraftTreePayload.PATTERN_NONE) {
            badge = "无样板";
            badgeColor = 0xFF8855;
        }
        int rightEdge = contentRight - 12 - removeW;
        int badgeX = rightEdge - (badge.isEmpty() ? 0 : font.width(badge));

        // 配方徽标：只有同产物存在多条配方时才出现
        String recipeText = "";
        int recipeX = badgeX;
        int recipeW = 0;
        if (entry.switchable() && panelW >= 300) {
            int index = 0;
            for (int i = 0; i < entry.recipes().size(); i++) {
                if (entry.recipes().get(i).id().equals(entry.recipeId())) {
                    index = i;
                    break;
                }
            }
            recipeText = "配方 " + (index + 1) + "/" + entry.recipes().size();
            recipeW = font.width(recipeText);
            int candidateX = badgeX - 6 - recipeW;
            // 至少给名称留 90px，否则这条徽标不如不显示
            if (candidateX - (x + 20) >= 90) {
                recipeX = candidateX;
                recipeBadgeBounds.put(visibleIndex, new int[]{recipeX, recipeX + recipeW, y, y + ROW});
            } else {
                recipeText = "";
                recipeW = 0;
            }
        }

        String name = entry.stack().getHoverName().getString();
        String countText = entry.kind() == CraftPlanner.Kind.BASE.ordinal()
                ? "× " + entry.total() + "（缺）"
                : "× " + entry.total();
        int color = colorOf(entry.kind());

        int contentRight = recipeText.isEmpty() ? badgeX : recipeX;
        int nameRoom = Math.max(28, contentRight - (x + 20) - font.width(countText) - 14);
        String shownName = font.plainSubstrByWidth(name, nameRoom);
        drawHighlighted(graphics, shownName, x + 20, textY, color);
        int countX = x + 20 + font.width(shownName) + 6;
        graphics.drawString(font, countText, countX, textY, 0xFFFFFF, true);

        if (!entry.station().isEmpty()) {
            String station = entry.station() + " " + entry.crafts() + " 次";
            int stationX = countX + font.width(countText) + 6;
            int room = contentRight - 6 - stationX;
            if (room > 12) {
                graphics.drawString(font, font.plainSubstrByWidth(station, room),
                        stationX, textY, 0x55FFFF, true);
            }
        }

        if (!recipeText.isEmpty()) {
            boolean onRecipe = hovered && mouseX >= recipeX && mouseX <= recipeX + recipeW;
            graphics.drawString(font, recipeText, recipeX, textY,
                    onRecipe ? 0xFFFF55 : 0xFFAA00, true);
        }

        if (!badge.isEmpty()) {
            graphics.drawString(font, badge, badgeX, textY, badgeColor, true);
        }

        if (removable) {
            boolean onRemove = hovered && mouseX >= left + panelW - 20;
            graphics.drawString(font, "×", left + panelW - 13, textY,
                    onRemove ? 0xFF5555 : 0x886666, true);
        }

        if (hovered) {
            hoveredEntry = entry;
            hoveredTargetIndex = targetIndex;
            hoveredVisibleIndex = visibleIndex;
            hoveredMouseX = mouseX;
            hoveredMouseY = mouseY;
        }
    }

    /** 搜索时把命中的那一段画成黄色；没有搜索词就整行原色。 */
    private void drawHighlighted(GuiGraphics graphics, String text, int x, int y, int color) {
        String query = searchText == null ? "" : searchText.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty() || text.isEmpty()) {
            graphics.drawString(font, text, x, y, color, true);
            return;
        }
        int hit = text.toLowerCase(Locale.ROOT).indexOf(query);
        if (hit < 0) {
            graphics.drawString(font, text, x, y, color, true);
            return;
        }
        int end = Math.min(text.length(), hit + query.length());
        String before = text.substring(0, hit);
        String middle = text.substring(hit, end);
        String after = text.substring(end);
        int cursor = x;
        if (!before.isEmpty()) {
            graphics.drawString(font, before, cursor, y, color, true);
            cursor += font.width(before);
        }
        if (!middle.isEmpty()) {
            graphics.drawString(font, middle, cursor, y, 0xFFFF55, true);
            cursor += font.width(middle);
        }
        if (!after.isEmpty()) {
            graphics.drawString(font, after, cursor, y, color, true);
        }
    }

    /** 悬停库存行：每张网络各有多少、聚合是否只影响规划。 */
    private void renderStockTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        List<Component> lines = new ArrayList<>(6);
        lines.add(Component.literal("库存来源").withStyle(ChatFormatting.GRAY));
        List<CraftTreePayload.StockSource> sources = data.stockSources();
        if (sources == null || sources.isEmpty()) {
            lines.add(Component.literal("只统计背包（没有连接到 RS 网络）")
                    .withStyle(ChatFormatting.DARK_GRAY));
        } else {
            for (CraftTreePayload.StockSource source : sources) {
                lines.add(Component.literal("· " + source.label() + "：" + source.kinds()
                        + " 种 / " + source.total() + " 件").withStyle(ChatFormatting.AQUA));
            }
            lines.add(Component.literal("背包另计，不包含在上面的网络里")
                    .withStyle(ChatFormatting.DARK_GRAY));
            if (data.aggregated()) {
                lines.add(Component.literal("聚合只影响规划；自动合成仍走当前网格所在的网络")
                        .withStyle(ChatFormatting.YELLOW));
            }
        }
        graphics.renderTooltip(font, lines, java.util.Optional.empty(), mouseX, mouseY);
    }

    /** 悬停详情：需求、已有、工作站、样板，以及清单里的删除提示。 */
    private void renderRowTooltip(GuiGraphics graphics, CraftTreePayload.Entry entry,
                                  int mouseX, int mouseY, int targetIndex) {
        List<Component> lines = new ArrayList<>(6);
        lines.add(entry.stack().getHoverName());
        lines.add(Component.literal("需求 × " + entry.total()).withStyle(ChatFormatting.GRAY));
        if (entry.stock() > 0) {
            lines.add(Component.literal("已有 × " + entry.stock()).withStyle(ChatFormatting.DARK_GRAY));
            lines.add(Component.literal("库存抵扣 × " + Math.min(entry.stock(), entry.total()))
                    .withStyle(ChatFormatting.GREEN));
        }
        if (entry.kind() == CraftPlanner.Kind.BASE.ordinal()) {
            lines.add(Component.literal("需要准备 × " + entry.total())
                    .withStyle(ChatFormatting.YELLOW));
        }
        if (entry.perCraft() > 0) {
            lines.add(Component.literal("每次产出 × " + entry.perCraft())
                    .withStyle(ChatFormatting.GRAY));
        }
        if (!entry.ingredients().isEmpty()) {
            lines.add(Component.literal("所选配方输入：").withStyle(ChatFormatting.GRAY));
            int shownInputs = Math.min(8, entry.ingredients().size());
            for (int i = 0; i < shownInputs; i++) {
                ItemStack ingredient = entry.ingredients().get(i);
                lines.add(Component.literal("· " + ingredient.getHoverName().getString())
                        .withStyle(ChatFormatting.DARK_AQUA));
            }
            if (entry.ingredients().size() > shownInputs) {
                lines.add(Component.literal("… 还有 " + (entry.ingredients().size() - shownInputs) + " 个输入槽")
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        if (!entry.station().isEmpty()) {
            lines.add(Component.literal(entry.station() + " " + entry.crafts() + " 次")
                    .withStyle(ChatFormatting.AQUA));
        }
        if (entry.machineTarget() != null) {
            var machine = entry.machineTarget();
            lines.add(Component.literal("绑定机器：" + machine.name())
                    .withStyle(ChatFormatting.AQUA));
            lines.add(Component.literal("位置：" + machine.dimension() + " "
                    + machine.pos().getX() + ", " + machine.pos().getY() + ", "
                    + machine.pos().getZ()).withStyle(ChatFormatting.GRAY));
            lines.add(Component.literal("方块：" + machine.blockId())
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        if (entry.pattern() == CraftTreePayload.PATTERN_READY) {
            lines.add(Component.literal("RS 样板：有").withStyle(ChatFormatting.GREEN));
        } else if (entry.pattern() == CraftTreePayload.PATTERN_NONE) {
            lines.add(Component.literal("RS 样板：无（这步要手搓）").withStyle(ChatFormatting.RED));
        }
        if (entry.switchable()) {
            lines.add(Component.literal("配方（点徽标换 · Shift+点恢复自动 · 右键/C 对比，选择会存进存档）")
                    .withStyle(ChatFormatting.GRAY));
            int shown = 0;
            for (RecipeOption option : entry.recipes()) {
                if (shown++ >= 10) {
                    lines.add(Component.literal("… 还有 " + (entry.recipes().size() - 10) + " 条")
                            .withStyle(ChatFormatting.DARK_GRAY));
                    break;
                }
                boolean active = option.id().equals(entry.recipeId());
                lines.add(Component.literal(active ? "▶ " : "   ")
                        .append(option.label())
                        .withStyle(active ? ChatFormatting.YELLOW : ChatFormatting.DARK_GRAY));
            }
        }
        if (targetIndex >= 0 && mouseX >= left + panelW - 20) {
            lines.add(Component.literal("点击 × 从清单移除").withStyle(ChatFormatting.GRAY));
        }
        graphics.renderTooltip(font, lines, java.util.Optional.empty(), mouseX, mouseY);
    }

    private void renderScrollbar(GuiGraphics graphics) {
        int view = listBottom - listTop;
        int content = visible.size() * ROW + 4;
        int max = Math.max(0, content - view);
        if (max <= 0) return;

        int barX = contentRight - 6;
        int barHeight = Math.max(16, view * view / content);
        int barY = listTop + (view - barHeight) * scroll / max;

        graphics.fill(barX, listTop, barX + 3, listBottom, 0xFF333333);
        graphics.fill(barX, barY, barX + 3, barY + barHeight, 0xFF9A9A9A);
    }

    private void renderFooter(GuiGraphics graphics) {
        int y = top + panelH - FOOTER;
        graphics.fill(left + 8, y, contentRight - 8, y + 1, 0xFF315747);

        if (listMode && data.targets().isEmpty()) {
            graphics.drawString(font, "清单是空的：在合成树里点「＋清单」添加目标",
                    left + 10, y + 6, 0x9E9E9E, false);
            return;
        }
        if (data.bases().isEmpty()) {
            String done = data.aggregated()
                    ? "✓ 聚合库存足够（自动合成仍按当前网格）"
                    : "✓ 库存足够，可直接合成";
            graphics.drawString(font, done, left + 10, y + 6, 0x55FF55, false);
        } else {
            StringBuilder missing = new StringBuilder("还缺：");
            int shown = Math.min(2, data.bases().size());
            for (int i = 0; i < shown; i++) {
                CraftTreePayload.BaseEntry base = data.bases().get(i);
                if (i > 0) missing.append("   ");
                missing.append(base.stack().getHoverName().getString()).append(" ×").append(base.amount());
            }
            if (data.bases().size() > shown) missing.append("   …");
            graphics.drawString(font, font.plainSubstrByWidth(missing.toString(), contentRight - left - 20),
                    left + 10, y + 6, 0xFFFF55, false);
        }

        StringBuilder line = new StringBuilder();
        if (listMode) {
            line.append(data.targets().size()).append(" 项");
        }
        if (!data.stations().isEmpty()) {
            if (line.length() > 0) line.append(" · ");
            line.append("⚒ ");
            for (int i = 0; i < data.stations().size(); i++) {
                CraftTreePayload.StationEntry station = data.stations().get(i);
                if (i > 0) line.append(" · ");
                line.append(station.name()).append(' ').append(station.crafts()).append(" 次");
                if (!station.fuel().isEmpty()) line.append("（").append(station.fuel()).append("）");
            }
        }
        if (data.patternedSteps() >= 0) {
            if (line.length() > 0) line.append("   ");
            line.append("样板 ").append(data.patternedSteps()).append('/').append(data.craftSteps());
            if (data.patternedSteps() < data.craftSteps()) line.append("（缺 ")
                    .append(data.craftSteps() - data.patternedSteps()).append(" 步）");
        }
        if (line.length() > 0) {
            graphics.drawString(font, font.plainSubstrByWidth(line.toString(), contentRight - left - 20),
                    left + 10, y + 18, 0x55FFFF, false);
        }
    }

    /** 右侧概览栏：独立滚动，左侧配方树位置不受影响。 */
    private void renderDashboard(GuiGraphics graphics, int mouseX, int mouseY) {
        dashboardMissingBounds.clear();
        dashboardMissingStacks.clear();
        dashboardTargetBounds.clear();
        dashboardTargetStacks.clear();
        dashboardStationBounds.clear();
        dashboardStationNames.clear();

        int x = sideLeft + 12;
        int right = left + panelW - 12;
        int viewTop = top + 12;
        int viewBottom = top + panelH - 58;
        int maxDashboardScroll = maxDashboardScroll();
        dashboardScroll = Mth.clamp(dashboardScroll, 0, maxDashboardScroll);

        graphics.enableScissor(x, viewTop, right, viewBottom);
        int y = viewTop - dashboardScroll;
        graphics.drawString(font, "制作概览", x, y, 0xFFE5FFF1, true);
        y += 20;
        drawDashboardMetric(graphics, x, right, y, "缺少材料",
                data.bases().size() + " 项",
                data.bases().isEmpty() ? 0xFF70D99A : 0xFFFF9188);
        y += 34;
        drawDashboardMetric(graphics, x, right, y, "待加工步骤",
                data.stations().stream().mapToLong(CraftTreePayload.StationEntry::crafts).sum() + " 次",
                0xFF8DDCC0);
        y += 34;
        drawDashboardMetric(graphics, x, right, y, "库存来源", data.stockLabel(), 0xFFB9DCCB);
        y += 34;
        String pattern = data.patternedSteps() < 0
                ? "未统计" : data.patternedSteps() + " / " + data.craftSteps();
        drawDashboardMetric(graphics, x, right, y, "RS 样板覆盖", pattern,
                data.patternedSteps() >= data.craftSteps() ? 0xFF70D99A : 0xFFFFC078);
        y += 36;

        if (!data.targets().isEmpty()) {
            graphics.drawString(font, "预计产出", x, y, 0xFF9BD9BB, true);
            y += 14;
            for (CraftTreePayload.TargetEntry target : data.targets()) {
                boolean rowHovered = dashboardRowHovered(mouseX, mouseY, x, right,
                        y - 3, y + 15, viewTop, viewBottom);
                graphics.fill(x, y - 3, right, y + 15,
                        rowHovered ? 0xFF315B46 : 0xFF203B30);
                if (rowHovered) graphics.fill(x, y - 3, x + 2, y + 15, 0xFF8DDBB5);
                graphics.renderItem(target.stack(), x, y - 2);
                if (addDashboardHitbox(dashboardTargetBounds, x, right, y - 3, y + 15,
                        viewTop, viewBottom)) {
                    dashboardTargetStacks.add(target.stack().copy());
                    if (mouseX >= x && mouseX <= right && mouseY >= Math.max(y - 3, viewTop)
                            && mouseY < Math.min(y + 15, viewBottom)) {
                        dashboardHoveredStack = target.stack().copy();
                    }
                }
                String label = target.stack().getHoverName().getString() + " ×" + target.count();
                graphics.drawString(font, font.plainSubstrByWidth(label, right - x - 26),
                        x + 24, y + 1, 0xFFB9E8D2, false);
                y += 20;
            }
            y += 4;
        }

        if (!data.stations().isEmpty()) {
            graphics.drawString(font, "工作站", x, y, 0xFF9BD9BB, true);
            y += 14;
            for (CraftTreePayload.StationEntry station : data.stations()) {
                boolean rowHovered = dashboardRowHovered(mouseX, mouseY, x, right,
                        y - 2, y + 15, viewTop, viewBottom);
                graphics.fill(x, y - 2, right, y + 15,
                        rowHovered ? 0xFF315B46 : 0xFF203B30);
                if (rowHovered) graphics.fill(x, y - 2, x + 2, y + 15, 0xFF8DDBB5);
                String label = station.name() + " ×" + station.crafts();
                if (!station.fuel().isEmpty()) label += " · " + station.fuel();
                graphics.drawString(font, font.plainSubstrByWidth(label, right - x - 8),
                        x + 5, y + 2, 0xFFB9E8D2, false);
                if (addDashboardHitbox(dashboardStationBounds, x, right, y - 2, y + 15,
                        viewTop, viewBottom)) {
                    dashboardStationNames.add(station.name());
                    if (mouseX >= x && mouseX <= right && mouseY >= Math.max(y - 2, viewTop)
                            && mouseY < Math.min(y + 15, viewBottom)) {
                        DashboardStationSummary summary = dashboardStationSummary.get(station.name());
                        int linkedSteps = summary == null ? 0 : summary.steps;
                        long linkedCrafts = summary == null ? 0 : summary.crafts;
                        dashboardHoveredText = label + "\n关联配方步骤：" + linkedSteps
                                + " 项\n合计操作次数：" + linkedCrafts
                                + "\n点击定位左侧对应步骤";
                    }
                }
                y += 19;
            }
            y += 4;
        }

        graphics.fill(x, y, right, y + 1, 0xFF315747);
        y += 8;
        graphics.drawString(font, "缺料清单", x, y, 0xFFFFA39A, true);
        y += 15;
        if (data.bases().isEmpty()) {
            graphics.drawString(font, "材料已齐", x, y, 0xFF70D99A, false);
        } else {
            long totalGap = data.bases().stream().mapToLong(CraftTreePayload.BaseEntry::amount)
                    .reduce(0L, (a, b) -> a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b);
            graphics.drawString(font, "共缺 " + totalGap + " 件材料",
                    x, y, 0xFFFFB1A8, false);
            y += 14;
            for (CraftTreePayload.BaseEntry base : data.bases()) {
                long available = Math.max(0,
                        dashboardBaseStock.getOrDefault(base.stack().getItem(), 0L));
                long demand = base.amount() > Long.MAX_VALUE - available
                        ? Long.MAX_VALUE : base.amount() + available;
                String label = base.stack().getHoverName().getString();
                boolean rowHovered = dashboardRowHovered(mouseX, mouseY, x, right,
                        y - 3, y + 25, viewTop, viewBottom);
                graphics.fill(x, y - 3, right, y + 25,
                        rowHovered ? 0xFF493A36 : 0xFF203B30);
                if (rowHovered) graphics.fill(x, y - 3, x + 2, y + 25, 0xFFFFA39A);
                graphics.renderItem(base.stack(), x, y - 1);
                if (addDashboardHitbox(dashboardMissingBounds, x, right, y - 3, y + 25,
                        viewTop, viewBottom)) {
                    dashboardMissingStacks.add(base.stack().copy());
                    if (mouseX >= x && mouseX <= right && mouseY >= Math.max(y - 3, viewTop)
                            && mouseY < Math.min(y + 25, viewBottom)) {
                        dashboardHoveredText = label + "\n总需求：" + demand
                                + "\n已有库存：" + available
                                + "\n尚缺材料：" + base.amount()
                                + "\n点击定位左侧对应材料";
                    }
                }
                graphics.drawString(font, font.plainSubstrByWidth(label, right - x - 26),
                        x + 24, y - 1, 0xFFFFD0C9, false);
                String detail = "需 " + demand + "  库 " + available + "  缺 " + base.amount();
                graphics.drawString(font, font.plainSubstrByWidth(detail, right - x - 26),
                        x + 24, y + 11, 0xFFFFA39A, false);
                y += 30;
            }
        }
        graphics.disableScissor();

        int footerY = top + panelH - 48;
        graphics.fill(x, footerY, right, footerY + 1, 0xFF315747);
        graphics.drawString(font, data.aggregated()
                ? "聚合库存仅用于规划" : "库存按当前 RS 网络统计",
                x, footerY + 9, 0xFF9BB7A8, false);
        String dashboardHint = font.plainSubstrByWidth(
                "滚轮 · Shift+↑↓滚动 Pg翻页 Home/End定位 · P工序 B样板", right - x);
        graphics.drawString(font, dashboardHint, x, footerY + 22, 0xFF83BFA5, false);

        int[] scrollbar = dashboardScrollbarGeometry();
        if (scrollbar != null) {
            int trackX = scrollbar[0];
            int trackTop = scrollbar[1];
            int trackBottom = scrollbar[2];
            int thumbHeight = scrollbar[3];
            int thumbY = scrollbar[4];
            graphics.fill(trackX, trackTop, trackX + 5, trackBottom, 0xFF263D33);
            graphics.fill(trackX, thumbY, trackX + 5, thumbY + thumbHeight,
                    dashboardScrollbarDragging ? 0xFFB0E8C9 : 0xFF78B99A);
        }
    }

    /**
     * 返回概览滚动条几何信息：轨道 X、顶部、底部、滑块高度、滑块 Y。
     * 与绘制和鼠标输入共用同一套计算，避免窄屏/缩放时热区错位。
     */
    private int[] dashboardScrollbarGeometry() {
        if (panelW < 560) return null;
        int trackX = left + panelW - 12 - 5;
        int trackTop = top + 12;
        int trackBottom = top + panelH - 58;
        int trackHeight = trackBottom - trackTop;
        int viewHeight = Math.max(24, trackHeight);
        int contentHeight = dashboardContentHeight();
        int max = maxDashboardScroll();
        if (max <= 0 || trackHeight <= 0) return null;
        int thumbHeight = Math.min(trackHeight,
                Math.max(18, trackHeight * viewHeight / contentHeight));
        int thumbY = trackTop + (trackHeight - thumbHeight) * dashboardScroll / max;
        return new int[]{trackX, trackTop, trackBottom, thumbHeight, thumbY, max};
    }

    private void setDashboardScrollFromThumbY(double thumbY, int[] geometry) {
        int travel = geometry[2] - geometry[1] - geometry[3];
        if (travel <= 0) {
            dashboardScroll = 0;
            return;
        }
        double progress = (thumbY - geometry[1]) / travel;
        dashboardScroll = Mth.clamp((int) Math.round(progress * geometry[5]), 0, geometry[5]);
    }

    /** 鼠标位于当前可视的概览条目内时启用悬停高亮。 */
    private static boolean dashboardRowHovered(double mouseX, double mouseY,
                                               int x1, int x2, int y1, int y2,
                                               int viewTop, int viewBottom) {
        return mouseX >= x1 && mouseX <= x2
                && mouseY >= Math.max(y1, viewTop)
                && mouseY < Math.min(y2, viewBottom);
    }

    /** 只让当前可视区域内的概览行响应点击，避免滚出视口的项目仍可被点中。 */
    private static boolean addDashboardHitbox(List<int[]> bounds, int x1, int x2,
                                               int y1, int y2, int viewTop, int viewBottom) {
        int clippedTop = Math.max(y1, viewTop);
        int clippedBottom = Math.min(y2, viewBottom);
        if (clippedBottom <= clippedTop) return false;
        bounds.add(new int[]{x1, x2, clippedTop, clippedBottom});
        return true;
    }

    /** 右侧概览栏可滚动的最大偏移，供绘制、滚轮、键盘和滚动条共用。 */
    private int maxDashboardScroll() {
        return Math.max(0, dashboardContentHeight() - Math.max(24, panelH - 70));
    }

    /** 右侧概览栏完整内容高度，用于独立滚动范围计算。 */
    private int dashboardContentHeight() {
        int height = 12 + 20 + 3 * 34 + 36;
        if (!data.targets().isEmpty()) height += 14 + data.targets().size() * 20 + 4;
        if (!data.stations().isEmpty()) height += 14 + data.stations().size() * 19 + 4;
        height += 8 + 15 + (data.bases().isEmpty() ? 12 : 14 + 12 + data.bases().size() * 30);
        return height;
    }

    /**
     * 定位失败时清除仅影响显示的搜索/缺口过滤，保留库存模式与配方选择。
     * 这样概览栏点击不会因为左侧当前筛选条件而失效。
     */
    private void revealAllTreeRows() {
        if (searchOpen || !searchText.isEmpty()) closeSearch();
        if (gapsOnly) {
            gapsOnly = false;
            if (filterButton != null) {
                filterButton.setMessage(Component.literal("缺口"));
            }
        }
        refreshVisible();
        scroll = 0;
    }

    /** 清除上一条定位状态，防止连续点击后残留旧目标。 */
    private void clearTreeFocus() {
        focusedTreeRow = -1;
        focusedTreeUntil = 0;
    }

    /** 记录定位目标，短暂闪烁强调后自动恢复普通行样式。 */
    private void focusTreeRow(int visibleIndex) {
        focusedTreeRow = visibleIndex;
        focusedTreeUntil = System.currentTimeMillis() + 1800;

        // 把目标行放在可视区域中央；首尾行则由边界自动钳制到顶部/底部。
        int viewHeight = Math.max(0, listBottom - listTop);
        int rowCenter = listTop + 2 + visibleIndex * ROW + ROW / 2;
        int viewportCenter = listTop + viewHeight / 2;
        scroll = Mth.clamp(rowCenter - viewportCenter, 0, maxScroll());
    }

    /** 点击右侧工作站卡片后，定位左侧对应的机器合成步骤。 */
    private void focusStationInTree(String stationName) {
        if (stationName == null || stationName.isBlank()) {
            clearTreeFocus();
            return;
        }
        boolean continuing = stationName.equals(lastFocusedStation);
        int previousRow = continuing ? lastFocusedStationRow : -1;
        clearTreeFocus();
        lastFocusedItem = ItemStack.EMPTY;
        lastFocusedItemRow = -1;

        for (int attempt = 0; attempt < 2; attempt++) {
            List<Integer> matches = new ArrayList<>();
            for (int i = 0; i < visible.size(); i++) {
                if (stationName.equals(visible.get(i).station())) matches.add(i);
            }
            if (!matches.isEmpty()) {
                int selected = matches.get(0);
                if (continuing && previousRow >= 0) {
                    for (int match : matches) {
                        if (match > previousRow) {
                            selected = match;
                            break;
                        }
                    }
                }
                int ordinal = matches.indexOf(selected) + 1;
                focusTreeRow(selected);
                lastFocusedStation = stationName;
                lastFocusedStationRow = selected;
                String suffix = matches.size() > 1
                        ? "（第 " + ordinal + "/" + matches.size() + " 处）" : "";
                setStatus("已定位工作站：" + stationName + suffix, 0xFF8DDBB5, 2600);
                return;
            }
            if (attempt == 0) {
                revealAllTreeRows();
                continuing = false;
                previousRow = -1;
            }
        }
        lastFocusedStation = "";
        lastFocusedStationRow = -1;
        setStatus("完整合成树中也没有该工作站的步骤", 0xFFFFC078, 3000);
    }

    /** 点击右侧材料卡片后，在左侧树中定位对应物品。 */
    private void focusItemInTree(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            clearTreeFocus();
            return;
        }
        lastFocusedStation = "";
        lastFocusedStationRow = -1;
        boolean continuing = !lastFocusedItem.isEmpty()
                && ItemStack.isSameItem(lastFocusedItem, stack);
        int previousRow = continuing ? lastFocusedItemRow : -1;
        clearTreeFocus();

        for (int attempt = 0; attempt < 2; attempt++) {
            List<Integer> matches = new ArrayList<>();
            for (int i = 0; i < visible.size(); i++) {
                if (ItemStack.isSameItem(visible.get(i).stack(), stack)) matches.add(i);
            }
            if (!matches.isEmpty()) {
                int selected = matches.get(0);
                if (continuing && previousRow >= 0) {
                    for (int match : matches) {
                        if (match > previousRow) {
                            selected = match;
                            break;
                        }
                    }
                }
                int ordinal = matches.indexOf(selected) + 1;
                focusTreeRow(selected);
                lastFocusedItem = stack.copy();
                lastFocusedItemRow = selected;
                String suffix = matches.size() > 1
                        ? "（第 " + ordinal + "/" + matches.size() + " 处）" : "";
                setStatus("已定位：" + stack.getHoverName().getString() + suffix,
                        0xFF8DDBB5, 2600);
                return;
            }
            if (attempt == 0) {
                revealAllTreeRows();
                continuing = false;
                previousRow = -1;
            }
        }
        lastFocusedItem = ItemStack.EMPTY;
        lastFocusedItemRow = -1;
        setStatus("完整合成树中也没有这个材料", 0xFFFFC078, 3000);
    }

    private void drawDashboardMetric(GuiGraphics graphics, int x, int right, int y, String label, String value, int valueColor) {
        graphics.fill(x, y, right, y + 28, 0xFF1B342A);
        graphics.fill(x, y, x + 2, y + 28, 0xFF39765B);
        graphics.drawString(font, label, x + 8, y + 4, 0xFF9BB7A8, false);
        graphics.drawString(font, font.plainSubstrByWidth(value, right - x - 16), x + 8, y + 15, valueColor, true);
    }

    /** 提交结果/重算提示：短暂覆盖在列表底部，最多三行，不挤占布局。 */
    private void renderStatus(GuiGraphics graphics) {
        if (statusText.isEmpty() || System.currentTimeMillis() > statusUntil) return;

        int boxW = Math.max(80, contentRight - left - 20);
        List<FormattedCharSequence> lines = font.split(Component.literal(statusText), boxW - 14);
        int shown = Math.min(3, lines.size());
        int boxH = shown * 10 + 8;
        int x = left + 10;
        int y = listBottom - boxH - 2;

        graphics.fill(x, y, x + boxW, y + boxH, 0xE0202020);
        graphics.fill(x, y, x + 2, y + boxH, statusColor);
        for (int i = 0; i < shown; i++) {
            graphics.drawString(font, lines.get(i), x + 8, y + 4 + i * 10, statusColor, false);
        }
    }

    private static int colorOf(int kind) {
        CraftPlanner.Kind[] kinds = CraftPlanner.Kind.values();
        return switch (kinds[Mth.clamp(kind, 0, kinds.length - 1)]) {
            case ROOT -> 0xFFD700;
            case CRAFT -> 0xFFFFFF;
            case BASE -> 0xFFFF55;
            case STOCK -> 0x55FF55;
            case CYCLE -> 0xFF5555;
            case REPEAT -> 0x9E9E9E;
        };
    }

    // ------------------------------------------------------------------
    // 输入
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // 右键：对比这一行的所有配方（0.12）
        if (button == 1) {
            int index = rowIndexAt(mouseX, mouseY);
            if (index >= 0) {
                CraftTreePayload.Entry entry = visible.get(index);
                if (entry.switchable()) {
                    openCompare(entry);
                } else {
                    setStatus("这个物品只有一条配方，没有可对比的方案", 0xFFFF55, 2500);
                }
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (button == 0) {
            if (panelW >= 560) {
                int[] scrollbar = dashboardScrollbarGeometry();
                if (scrollbar != null && mouseX >= scrollbar[0] - 3
                        && mouseX <= scrollbar[0] + 7
                        && mouseY >= scrollbar[1] && mouseY <= scrollbar[2]) {
                    dashboardScrollbarDragging = true;
                    if (mouseY >= scrollbar[4] && mouseY <= scrollbar[4] + scrollbar[3]) {
                        dashboardScrollbarDragOffset = (int) mouseY - scrollbar[4];
                    } else {
                        dashboardScrollbarDragOffset = scrollbar[3] / 2;
                        setDashboardScrollFromThumbY(mouseY - dashboardScrollbarDragOffset, scrollbar);
                    }
                    return true;
                }
            }
            if (panelW >= 560
                    && mouseX >= sideLeft && mouseX < left + panelW - 12
                    && mouseY >= top + 12 && mouseY < top + panelH - 58) {
                for (int i = 0; i < dashboardTargetBounds.size(); i++) {
                    int[] bounds = dashboardTargetBounds.get(i);
                    if (mouseX >= bounds[0] && mouseX <= bounds[1]
                            && mouseY >= bounds[2] && mouseY <= bounds[3]) {
                        focusItemInTree(dashboardTargetStacks.get(i));
                        return true;
                    }
                }
                for (int i = 0; i < dashboardStationBounds.size(); i++) {
                    int[] bounds = dashboardStationBounds.get(i);
                    if (mouseX >= bounds[0] && mouseX <= bounds[1]
                            && mouseY >= bounds[2] && mouseY <= bounds[3]) {
                        focusStationInTree(dashboardStationNames.get(i));
                        return true;
                    }
                }
                for (int i = 0; i < dashboardMissingBounds.size(); i++) {
                    int[] bounds = dashboardMissingBounds.get(i);
                    if (mouseX >= bounds[0] && mouseX <= bounds[1]
                            && mouseY >= bounds[2] && mouseY <= bounds[3]) {
                        focusItemInTree(dashboardMissingStacks.get(i));
                        return true;
                    }
                }
            }
            int index = rowIndexAt(mouseX, mouseY);
            if (index >= 0) {
                CraftTreePayload.Entry entry = visible.get(index);
                int targetIndex = index < visibleRoots.size() ? visibleRoots.get(index) : -1;

                // 行尾配方徽标：点击换下一条配方（优先于下钻）
                int[] recipeBounds = recipeBadgeBounds.get(index);
                if (recipeBounds != null
                        && mouseX >= recipeBounds[0] && mouseX <= recipeBounds[1]
                        && mouseY >= recipeBounds[2] && mouseY <= recipeBounds[3]) {
                    cycleRecipe(index, hasShiftDown());
                    return true;
                }

                // 清单里根节点最右侧的 ×：删除这一项
                if (listMode && targetIndex >= 0 && mouseX >= left + panelW - 20) {
                    removeListEntry(targetIndex);
                    return true;
                }

                boolean clickable = entry.kind() == CraftPlanner.Kind.ROOT.ordinal()
                        || entry.kind() == CraftPlanner.Kind.CRAFT.ordinal();
                if (clickable && !entry.stack().isEmpty()) {
                    int amount = 1;
                    if (listMode && targetIndex >= 0 && targetIndex < data.targets().size()) {
                        amount = Math.max(1, data.targets().get(targetIndex).count());
                    }
                    ClientTreeHook.expectNextAsChild();
                    ClientTreeHook.beginRequest();
                    PacketDistributor.sendToServer(requestFor(entry.stack().copy(), amount));
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private int rowIndexAt(double mouseX, double mouseY) {
        if (mouseX < left + 4 || mouseX > contentRight - 4) return -1;
        if (mouseY < listTop || mouseY >= listBottom) return -1;
        int index = (int) ((mouseY - listTop + scroll) / ROW);
        return index >= 0 && index < visible.size() ? index : -1;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button,
                                double dragX, double dragY) {
        if (dashboardScrollbarDragging && button == 0) {
            int[] scrollbar = dashboardScrollbarGeometry();
            if (scrollbar == null) {
                dashboardScrollbarDragging = false;
                dashboardScrollbarDragOffset = 0;
                return true;
            }
            setDashboardScrollFromThumbY(mouseY - dashboardScrollbarDragOffset, scrollbar);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && dashboardScrollbarDragging) {
            dashboardScrollbarDragging = false;
            dashboardScrollbarDragOffset = 0;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (panelW >= 560
                && mouseX >= sideLeft && mouseX < left + panelW
                && mouseY >= top + 12 && mouseY < top + panelH - 58) {
            int max = maxDashboardScroll();
            if (max <= 0) return false;
            dashboardScroll = Mth.clamp(
                    (int) Math.round(dashboardScroll - scrollY * ROW), 0, max);
            return true;
        }
        if (mouseX < left + 4 || mouseX >= contentRight - 4
                || mouseY < listTop || mouseY >= listBottom) {
            return false;
        }
        int max = maxScroll();
        if (max <= 0) return false;
        scroll = Mth.clamp((int) Math.round(scroll - scrollY * ROW * 2), 0, max);
        return true;
    }

    private int maxScroll() {
        int view = listBottom - listTop;
        int content = visible.size() * ROW + 4;
        return Math.max(0, content - view);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // 搜索框有焦点时接管 Esc / Enter，其余编辑键交给输入框
        if (searchBox != null && searchBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closeSearch();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                searchBox.setFocused(false);
                setFocused(null);
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (keyCode == GLFW.GLFW_KEY_F && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            openSearch();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && searchOpen) {
            closeSearch();
            return true;
        }

        // 输入框有焦点时，回车只应用数量，其余编辑键（退格/方向/Home/End/Ctrl+C）
        // 全部交给输入框自己处理，避免和列表滚动抢键
        if (countBox != null && countBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                applyCountInput();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        // Ctrl+C 复制清单
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            copyToClipboard();
            return true;
        }
        // P：线性工序视图（0.14）
        if (keyCode == GLFW.GLFW_KEY_P && modifiers == 0) {
            openProcess();
            return true;
        }
        // B：样板体检（0.15）
        if (keyCode == GLFW.GLFW_KEY_B && modifiers == 0) {
            openAudit();
            return true;
        }
        // T：RS 自动合成任务面板（0.18）
        if (keyCode == GLFW.GLFW_KEY_T && modifiers == 0) {
            openTasks();
            return true;
        }
        // V：提交前批量预演（0.20）
        if (keyCode == GLFW.GLFW_KEY_V && modifiers == 0) {
            openPreview();
            return true;
        }
        // E：整单材料精算（0.21）
        if (keyCode == GLFW.GLFW_KEY_E && modifiers == 0) {
            openOrderAudit();
            return true;
        }
        // G：补料清单（0.22）
        if (keyCode == GLFW.GLFW_KEY_G && modifiers == 0) {
            openRestock();
            return true;
        }
        // M：配方 / 样板一致性（0.24）
        if (keyCode == GLFW.GLFW_KEY_M && modifiers == 0) {
            openPatternMatch();
            return true;
        }
        // H：帮助与快捷键（0.25）
        if (keyCode == GLFW.GLFW_KEY_H && modifiers == 0) {
            openHelp();
            return true;
        }
        // K：合成清单批次库（0.28）
        if (keyCode == GLFW.GLFW_KEY_K && modifiers == 0) {
            openBatches();
            return true;
        }
        // C：对比鼠标指向的那一行配方
        if (keyCode == GLFW.GLFW_KEY_C && modifiers == 0) {
            if (hoveredVisibleIndex >= 0 && hoveredVisibleIndex < visible.size()) {
                openCompare(visible.get(hoveredVisibleIndex));
            } else {
                setStatus("先把鼠标指向一个合成行，再按 C 对比配方", 0xAAAAAA, 2500);
            }
            return true;
        }

        // Shift + 方向键控制右侧概览；普通方向键仍控制左侧配方树。
        if (panelW >= 560 && (modifiers & GLFW.GLFW_MOD_SHIFT) != 0) {
            int dashboardMax = maxDashboardScroll();
            switch (keyCode) {
                case GLFW.GLFW_KEY_UP -> {
                    dashboardScroll = Mth.clamp(dashboardScroll - ROW * 2, 0, dashboardMax);
                    return true;
                }
                case GLFW.GLFW_KEY_DOWN -> {
                    dashboardScroll = Mth.clamp(dashboardScroll + ROW * 2, 0, dashboardMax);
                    return true;
                }
                case GLFW.GLFW_KEY_PAGE_UP -> {
                    int pageStep = Math.max(ROW, panelH - 70 - ROW);
                    dashboardScroll = Mth.clamp(dashboardScroll - pageStep, 0, dashboardMax);
                    return true;
                }
                case GLFW.GLFW_KEY_PAGE_DOWN -> {
                    int pageStep = Math.max(ROW, panelH - 70 - ROW);
                    dashboardScroll = Mth.clamp(dashboardScroll + pageStep, 0, dashboardMax);
                    return true;
                }
                case GLFW.GLFW_KEY_HOME -> {
                    dashboardScroll = 0;
                    return true;
                }
                case GLFW.GLFW_KEY_END -> {
                    dashboardScroll = dashboardMax;
                    return true;
                }
                default -> { }
            }
        }

        switch (keyCode) {
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                submit();
                return true;
            }
            case GLFW.GLFW_KEY_F5 -> {
                refresh();
                return true;
            }
            case GLFW.GLFW_KEY_DOWN -> {
                scroll = Mth.clamp(scroll + ROW * 2, 0, maxScroll());
                return true;
            }
            case GLFW.GLFW_KEY_UP -> {
                scroll = Mth.clamp(scroll - ROW * 2, 0, maxScroll());
                return true;
            }
            case GLFW.GLFW_KEY_PAGE_DOWN -> {
                scroll = Mth.clamp(scroll + Math.max(ROW, listBottom - listTop - ROW), 0, maxScroll());
                return true;
            }
            case GLFW.GLFW_KEY_PAGE_UP -> {
                scroll = Mth.clamp(scroll - Math.max(ROW, listBottom - listTop - ROW), 0, maxScroll());
                return true;
            }
            case GLFW.GLFW_KEY_HOME -> {
                scroll = 0;
                return true;
            }
            case GLFW.GLFW_KEY_END -> {
                scroll = maxScroll();
                return true;
            }
            default -> {
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
        }
    }

    @Override
    public void onClose() {
        // 用户主动关窗：清掉下钻历史，丢弃还没回来的树请求
        ClientTreeHook.onScreenClosed();
        // 打开合成树时把网格界面替换掉了，但服务端的 containerMenu 还开着；
        // 这里显式发关闭包，避免回到游戏后客户端/服务端菜单状态不一致。
        if (minecraft != null && minecraft.player != null
                && minecraft.player.containerMenu != minecraft.player.inventoryMenu) {
            minecraft.player.closeContainer();
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}



