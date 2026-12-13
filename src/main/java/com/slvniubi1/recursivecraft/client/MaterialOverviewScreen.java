package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * 材料总览：把当前计划摊平成「缺料 / 待加工 / 可消耗库存」三组卡片，
 * 右侧是制作计划侧栏。数据完全来自服务端已经算好的 {@link CraftTreePayload}，
 * 这里不偷偷改配方，也不新增网络字段。
 */
public final class MaterialOverviewScreen extends RcScreen {

    private static final int MAX_WIDTH = 820;
    private static final int MAX_HEIGHT = 460;
    private static final int HEADER = 58;
    private static final int FOOTER = 46;
    private static final int SIDEBAR = 252;
    private static final int PAD = 12;
    private static final int CARD_H = 44;
    private static final int SECTION_H = 26;
    private static final int DETAIL_H = 88;

    private static final int PANEL = RcTheme.PANEL;
    private static final int HEADER_BG = RcTheme.HEADER;
    private static final int CARD = RcTheme.PANEL_RAISED;
    private static final int ACCENT = RcTheme.ACCENT;
    private static final int TEXT = RcTheme.TEXT;
    private static final int MUTED = RcTheme.MUTED;
    private static final int DANGER = RcTheme.DANGER;
    private static final int WARN = RcTheme.WARNING;

    private final CraftTreeScreen parent;
    private final CraftTreePayload data;
    private final int count;

    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int bodyTop;
    private int bodyBottom;
    private int listBottom;
    private int mainRight;
    private int columns = 2;
    private int scroll;
    private int contentHeight;

    private EditBox searchBox;
    private Button sourceButton;
    private Button machineButton;
    private String filter = "";
    private int filterMode;
    private List<Line> lines = List.of();
    private List<CraftTreePayload.Entry> craftEntries = List.of();
    private List<String> cachedWarnings = List.of();
    private String headerTitle = "";
    private int cachedMachineSteps;
    private final List<CardHit> cardHits = new ArrayList<>();
    private CraftTreePayload.Entry selected;

    private int shortageCount;
    private int craftCount;
    private int stockedCount;
    private long missingTotal;

    public MaterialOverviewScreen(CraftTreeScreen parent, CraftTreePayload data, int count) {
        super(Component.literal("材料总览"));
        this.parent = parent;
        this.data = data;
        this.count = Math.max(1, count);
    }

    @Override
    protected void init() {
        panelW = Math.max(420, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(250, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        bodyTop = top + HEADER + 32;
        bodyBottom = top + panelH - FOOTER;
        listBottom = bodyBottom - DETAIL_H;
        mainRight = left + panelW - SIDEBAR - 10;
        boolean wide = panelW >= 700;

        int searchW = wide ? 230 : Math.max(80, mainRight - left - PAD * 2);
        searchBox = new EditBox(font, left + PAD, top + HEADER + 8,
                searchW, 16, Component.literal("筛选材料"));
        searchBox.setHint(Component.literal("筛选材料…"));
        searchBox.setMaxLength(32);
        searchBox.setResponder(value -> {
            filter = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
            scroll = 0;
            rebuild();
        });
        addRenderableWidget(searchBox);

        if (wide) {
            int fx = left + PAD + 240;
            String[] labels = {"全部", "缺料", "待加工", "库存"};
            for (int i = 0; i < labels.length; i++) {
                final int mode = i;
                addRenderableWidget(new RcButton(fx + i * 56, top + HEADER + 6, 52, 18,
                        Component.literal(labels[i]), b -> {
                            filterMode = mode;
                            scroll = 0;
                            rebuild();
                        }, RcButton.Kind.SECONDARY));
            }
            addRenderableWidget(new RcButton(left + 160, top + 10, 92, 20,
                    Component.literal("材料总览"), b -> {}, RcButton.Kind.PRIMARY));
            addRenderableWidget(new RcButton(left + 256, top + 10, 76, 20,
                    Component.literal("合成树"), b -> onClose(), RcButton.Kind.GHOST));
        }

        int by = top + panelH - 32;
        addRenderableWidget(new RcButton(left + PAD, by, 82, 20,
                Component.literal("返回合成树"), b -> onClose(), RcButton.Kind.GHOST));
        addRenderableWidget(new RcButton(left + PAD + 88, by, 60, 20,
                Component.literal("刷新"), b -> parent.refreshFromOverview(),
                RcButton.Kind.SECONDARY));
        if (panelW >= 620) {
            addRenderableWidget(new RcButton(left + PAD + 154, by, 96, 20,
                    Component.literal("尝试其他路线"), b -> onClose(), RcButton.Kind.SECONDARY,
                    Tooltip.create(Component.literal("回到合成树切换配方或路线"))));
        }
        addRenderableWidget(new RcButton(left + panelW - PAD - 96, by, 96, 20,
                Component.literal("提交计划"), b -> parent.requestSubmit(), RcButton.Kind.PRIMARY,
                Tooltip.create(Component.literal("打开执行前确认页，再提交到 RS 网络"))));
        if (panelW >= 620) {
            addRenderableWidget(new RcButton(left + panelW - PAD - 178, by, 76, 20,
                    Component.literal("复制缺料"), b -> copyShortages(), RcButton.Kind.SECONDARY));
        }

        initSidebarWidgets();
        rebuild();
    }

    private void initSidebarWidgets() {
        int sx = left + panelW - SIDEBAR + 10;
        int sw = SIDEBAR - 20;
        int sy = top + HEADER + 12;
        int[] deltas = {-1, 1, 10, 64, 0};
        String[] labels = {"−1", "+1", "+10", "+64", "MAX"};
        int bw = (sw - 16) / 5;
        for (int i = 0; i < labels.length; i++) {
            final int delta = deltas[i];
            RcButton button = new RcButton(sx + i * (bw + 4), sy + 58, bw, 18,
                    Component.literal(labels[i]), b -> {
                int next = delta == 0 ? 99999 : count + delta;
                parent.requestCountFromOverview(Mth.clamp(next, 1, 99999));
            }, RcButton.Kind.SECONDARY,
                    Tooltip.create(Component.literal(delta == 0 ? "把目标数量设为 99999" : "按倍率调整制作次数")));
            button.active = !data.list();
            addRenderableWidget(button);
        }

        sourceButton = new RcButton(sx, sy + 88, sw, 20,
                Component.literal(sourceButtonLabel()),
                b -> parent.toggleStockAggregateFromOverview(), RcButton.Kind.SECONDARY,
                Tooltip.create(Component.literal("切换当前 RS 网络 / 聚合附近网络，然后重算计划")));
        addRenderableWidget(sourceButton);
        machineButton = new RcButton(sx, sy + 112, sw, 20,
                Component.literal("机器集成中心"), b -> MachineWorkstationScreen.open(this),
                RcButton.Kind.SECONDARY,
                Tooltip.create(Component.literal("打开绑定机器列表，查看机器步骤与能力")));
        addRenderableWidget(machineButton);
    }

    private void rebuild() {
        List<CraftTreePayload.Entry> shortages = new ArrayList<>();
        List<CraftTreePayload.Entry> crafts = new ArrayList<>();
        List<CraftTreePayload.Entry> stocked = new ArrayList<>();
        missingTotal = 0;
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (!matches(entry)) continue;
            if (entry.kind() == CraftPlanner.Kind.BASE.ordinal()) {
                if (entry.total() > entry.stock()) {
                    shortages.add(entry);
                    missingTotal += entry.total() - entry.stock();
                } else {
                    stocked.add(entry);
                }
            } else if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal()) {
                crafts.add(entry);
            }
        }
        shortageCount = shortages.size();
        craftCount = crafts.size();
        stockedCount = stocked.size();
        craftEntries = List.copyOf(crafts);
        headerTitle = titleText();
        cachedMachineSteps = machineSteps();
        cachedWarnings = buildWarnings();
        columns = mainRight - left - PAD * 2 >= 380 ? 2 : 1;

        List<Line> out = new ArrayList<>();
        if (filterMode == 0 || filterMode == 1) {
            addSection(out, "缺少材料", shortages, "计划里没有足够库存的基础材料");
        }
        if (filterMode == 0 || filterMode == 2) {
            addSection(out, "待加工步骤", crafts, "按当前配方需要执行的合成步骤");
        }
        if (filterMode == 0 || filterMode == 3) {
            addSection(out, "消耗现有库存", stocked, "库存足够、只会被计划消耗的材料");
        }
        lines = out;
        contentHeight = 0;
        for (Line line : lines) contentHeight += line.height();
        int view = Math.max(0, listBottom - bodyTop);
        scroll = Mth.clamp(scroll, 0, Math.max(0, contentHeight - view));
    }

    private boolean matches(CraftTreePayload.Entry entry) {
        if (filter.isEmpty()) return true;
        return entry.stack().getHoverName().getString().toLowerCase(java.util.Locale.ROOT)
                .contains(filter);
    }

    private void addSection(List<Line> out, String title, List<CraftTreePayload.Entry> entries,
                            String hint) {
        out.add(new Line(title, hint, null, null));
        if (entries.isEmpty()) {
            out.add(new Line("", "无", null, null));
            return;
        }
        for (int i = 0; i < entries.size(); i += columns) {
            out.add(new Line("", "",
                    entries.get(i),
                    columns > 1 && i + 1 < entries.size() ? entries.get(i + 1) : null));
        }
    }

    private void copyShortages() {
        if (minecraft == null) return;
        StringBuilder sb = new StringBuilder();
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() != CraftPlanner.Kind.BASE.ordinal()) continue;
            long lack = Math.max(0, entry.total() - entry.stock());
            if (lack <= 0) continue;
            sb.append(entry.stack().getHoverName().getString()).append(" × ").append(lack).append('\n');
        }
        minecraft.keyboardHandler.setClipboard(sb.toString().trim());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF030706);
        g.fill(left, top, left + panelW, top + panelH, PANEL);
        g.fill(left, top, left + panelW, top + HEADER, HEADER_BG);
        g.fill(left, top, left + panelW, top + 2, ACCENT);
        g.fill(left + 1, top + HEADER, left + panelW - 1, top + HEADER + 1, RcTheme.BORDER);

        int sideX = left + panelW - SIDEBAR;
        g.fill(sideX - 1, top + HEADER, sideX, top + panelH - FOOTER + 1, RcTheme.BORDER_SOFT);
        g.fill(sideX, top + HEADER + 1, left + panelW, top + panelH - FOOTER,
                RcTheme.PANEL_RAISED);

        int titleRight = panelW >= 700 ? left + 154 : left + panelW - PAD;
        int titleX = left + PAD;
        if (!data.target().isEmpty()) {
            g.renderItem(data.target(), left + PAD, top + 8);
            titleX += 24;
        }
        g.drawString(font, "材料总览", titleX, top + 9, TEXT, true);
        g.drawString(font, font.plainSubstrByWidth(headerTitle,
                        Math.max(40, titleRight - titleX - 8)),
                titleX, top + 25, MUTED, false);

        if (panelW >= 700) {
            int chipX = left + panelW - SIDEBAR - 122;
            drawChip(g, chipX, top + 10, 56, "缺料 " + shortageCount, DANGER);
            drawChip(g, chipX + 60, top + 10, 58, "步骤 " + craftCount, WARN);
            int fx = left + PAD + 240;
            for (int i = 0; i < 4; i++) {
                if (filterMode == i) {
                    g.fill(fx + i * 56, top + HEADER + 26, fx + i * 56 + 52,
                            top + HEADER + 28, ACCENT);
                }
            }
        }

        renderLines(g, mouseX, mouseY);
        renderDetail(g);
        renderSidebar(g);
        super.render(g, mouseX, mouseY, partialTick);
    }

    private static void drawChip(GuiGraphics g, int x, int y, int w, String text, int color) {
        g.fill(x, y, x + w, y + 18, 0x99111D18);
        g.fill(x, y, x + 2, y + 18, color);
        g.drawString(net.minecraft.client.Minecraft.getInstance().font,
                text, x + 7, y + 5, color, false);
    }

    private String sourceButtonLabel() {
        return ClientTreeHook.stockAggregate() ? "来源：聚合" : "来源：单网";
    }

    private String titleText() {
        if (data.list()) return "合成清单 · " + data.targets().size() + " 项目标";
        return data.target().getHoverName().getString() + " × " + count;
    }

    private void renderLines(GuiGraphics g, int mouseX, int mouseY) {
        cardHits.clear();
        g.enableScissor(left + PAD, bodyTop, mainRight, listBottom);
        int y = bodyTop - scroll;
        int gap = 8;
        int cardW = columns == 2
                ? (mainRight - left - PAD * 2 - gap) / 2
                : mainRight - left - PAD * 2;
        for (Line line : lines) {
            int h = line.height();
            if (y + h < bodyTop) {
                y += h;
                continue;
            }
            if (y > listBottom) break;
            if (line.left() == null && !line.title().isEmpty()) {
                g.drawString(font, line.title(), left + PAD + 2, y + 4, ACCENT, true);
                if (!line.hint().isEmpty()) {
                    g.drawString(font, font.plainSubstrByWidth(line.hint(),
                                    mainRight - left - 150), left + PAD + 86, y + 4, MUTED, false);
                }
                g.fill(left + PAD, y + SECTION_H - 2, mainRight, y + SECTION_H - 1,
                        RcTheme.BORDER_SOFT);
            } else if (line.left() == null) {
                g.drawString(font, line.hint(), left + PAD + 4, y + 7, MUTED, false);
            } else {
                drawCard(g, line.left(), left + PAD, y, cardW, mouseX, mouseY);
                if (line.right() != null) {
                    drawCard(g, line.right(), left + PAD + cardW + gap, y, cardW,
                            mouseX, mouseY);
                }
            }
            y += h;
        }
        g.disableScissor();

        if (contentHeight > Math.max(1, listBottom - bodyTop)) {
            RcUi.scrollbar(g, mainRight - 2, bodyTop, listBottom - bodyTop, scroll,
                    contentHeight, Math.max(1, listBottom - bodyTop));
        }
    }

    private void drawCard(GuiGraphics g, CraftTreePayload.Entry entry, int x, int y, int w,
                          int mouseX, int mouseY) {
        boolean hover = mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + CARD_H - 4;
        boolean active = selected == entry;
        g.fill(x, y, x + w, y + CARD_H - 4,
                active ? 0xFF244638 : hover ? 0xFF223A30 : CARD);
        if (active || hover) {
            g.fill(x, y, x + 3, y + CARD_H - 4, active ? RcTheme.ACCENT_STRONG : ACCENT);
        }
        if (active) {
            g.fill(x, y, x + w, y + 1, RcTheme.ACCENT);
        }
        g.renderItem(entry.stack(), x + 7, y + 9);

        int color = entry.kind() == CraftPlanner.Kind.BASE.ordinal()
                ? (entry.total() > entry.stock() ? DANGER : MUTED) : ACCENT;
        String name = font.plainSubstrByWidth(entry.stack().getHoverName().getString(),
                Math.max(30, w - 34));
        g.drawString(font, name, x + 30, y + 5, color, true);

        String detail;
        if (entry.kind() == CraftPlanner.Kind.BASE.ordinal()) {
            long lack = Math.max(0, entry.total() - entry.stock());
            detail = lack > 0 ? "需 " + entry.total() + " · 缺 " + lack
                    : "需 " + entry.total() + " · 库存 " + entry.stock();
        } else {
            detail = "需 " + entry.total() + " · "
                    + (entry.station().isEmpty() ? "合成" : entry.station());
        }
        g.drawString(font, font.plainSubstrByWidth(detail, Math.max(30, w - 38)),
                x + 30, y + 18, MUTED, false);

        if (entry.machineTarget() != null) {
            g.drawString(font, "机器", x + w - 28, y + 31, RcTheme.INFO, false);
        } else if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal()
                && entry.pattern() == CraftTreePayload.PATTERN_NONE) {
            g.drawString(font, "无样板", x + w - 42, y + 31, WARN, false);
        } else if (!entry.recipeId().isEmpty()) {
            g.drawString(font, "配方", x + w - 28, y + 31, MUTED, false);
        }
        g.fill(x + 30, y + CARD_H - 12, x + w - 7, y + CARD_H - 11, RcTheme.BORDER_SOFT);
        cardHits.add(new CardHit(x, y, x + w, y + CARD_H - 4, entry));
    }

    private void renderDetail(GuiGraphics g) {
        int x = left + PAD;
        int y = bodyBottom - DETAIL_H;
        int w = mainRight - left - PAD * 2;
        g.fill(x, y, x + w, bodyBottom, 0xFF14231C);
        g.fill(x, y, x + w, y + 1, RcTheme.BORDER);
        g.fill(x, y, x + 3, bodyBottom, selected == null ? RcTheme.BORDER_SOFT : ACCENT);

        if (selected != null) {
            g.renderItem(selected.stack(), x + 10, y + 10);
            g.drawString(font, "当前选择", x + 32, y + 9, ACCENT, true);
            String name = font.plainSubstrByWidth(selected.stack().getHoverName().getString(),
                    w - 44);
            g.drawString(font, name, x + 32, y + 22, TEXT, false);
            String line = selected.kind() == CraftPlanner.Kind.BASE.ordinal()
                    ? "基础材料 · 需 " + selected.total() + " · 库存 " + selected.stock()
                    : "合成步骤 · 需 " + selected.total() + " · "
                    + (selected.station().isEmpty() ? "合成" : selected.station());
            g.drawString(font, font.plainSubstrByWidth(line, w - 44), x + 10, y + 42,
                    MUTED, false);
            String line2 = "配方 " + (selected.recipeId().isEmpty() ? "—" : selected.recipeId())
                    + " · 样板 " + patternLabel(selected)
                    + (selected.machineTarget() == null ? "" : " · 机器步骤");
            g.drawString(font, font.plainSubstrByWidth(line2, w - 22), x + 10, y + 56,
                    RcTheme.INFO, false);
        } else {
            g.drawString(font, "路线摘要", x + 10, y + 9, ACCENT, true);
            List<CraftTreePayload.Entry> crafts = craftEntries;
            if (crafts.isEmpty()) {
                g.drawString(font, "当前计划没有待加工步骤，材料已齐备或目标已在库存中。",
                        x + 10, y + 28, MUTED, false);
            } else {
                int ly = y + 24;
                for (int i = 0; i < Math.min(3, crafts.size()); i++) {
                    CraftTreePayload.Entry entry = crafts.get(i);
                    String step = (i + 1) + ". " + entry.stack().getHoverName().getString()
                            + " × " + entry.total()
                            + (entry.station().isEmpty() ? "" : "  · " + entry.station());
                    g.drawString(font, font.plainSubstrByWidth(step, w - 20), x + 10, ly,
                            i == 0 ? TEXT : MUTED, false);
                    ly += 16;
                }
            }
        }
    }

    private void renderSidebar(GuiGraphics g) {
        int sx = left + panelW - SIDEBAR + 10;
        int sw = SIDEBAR - 20;
        int sy = top + HEADER + 12;
        g.drawString(font, "制作计划", sx, sy, TEXT, true);
        g.drawString(font, "目标数量", sx, sy + 24, MUTED, false);
        g.drawString(font, String.valueOf(count), sx + sw - font.width(String.valueOf(count)),
                sy + 21, ACCENT, true);

        boolean compact = panelH < 400;
        if (!compact) {
            g.drawString(font, "材料来源", sx, sy + 174, ACCENT, true);
            g.drawString(font, font.plainSubstrByWidth(data.stockLabel() == null
                    ? "背包 / 当前网络" : data.stockLabel(), sw), sx, sy + 188, MUTED, false);
            g.drawString(font, "当前来源 " + (ClientTreeHook.stockAggregate() ? "聚合" : "单网"),
                    sx, sy + 200, MUTED, false);

            g.drawString(font, "配方模式", sx, sy + 220, ACCENT, true);
            g.drawString(font, "严格配方匹配", sx, sy + 234, MUTED, false);
            g.drawString(font, "产物去向", sx, sy + 252, ACCENT, true);
            g.drawString(font, "RS 网络（当前实现）", sx, sy + 266, MUTED, false);
        } else {
            g.drawString(font, "来源 " + (ClientTreeHook.stockAggregate() ? "聚合" : "单网")
                    + " · 严格匹配", sx, sy + 138, MUTED, false);
        }

        int wy = compact ? Math.min(sy + 156, bodyBottom - 44) : sy + 290;
        g.drawString(font, "条件与提示", sx, wy, ACCENT, true);
        List<String> warnings = cachedWarnings;
        int wy2 = wy + 16;
        int limit = Math.min(warnings.size(), 3);
        for (int i = 0; i < limit && wy2 + 12 < bodyBottom; i++) {
            int color = i == 0 && missingTotal > 0 ? DANGER : MUTED;
            g.drawString(font, font.plainSubstrByWidth("· " + warnings.get(i), sw),
                    sx, wy2, color, false);
            wy2 += 14;
        }
        if (missingTotal > 0) {
            g.drawString(font, "阻断：缺少 " + missingTotal + " 件基础材料",
                    sx, bodyBottom - 12, DANGER, false);
        }
    }

    private static String patternLabel(CraftTreePayload.Entry entry) {
        return switch (entry.pattern()) {
            case CraftTreePayload.PATTERN_READY -> "已存在";
            case CraftTreePayload.PATTERN_NONE -> "缺失";
            default -> "未知";
        };
    }

    private List<String> buildWarnings() {
        List<String> warnings = new ArrayList<>();
        if (data.truncated()) warnings.add("计划过长，只显示了部分节点");
        if (missingTotal > 0) warnings.add("缺 " + missingTotal + " 件基础材料");
        int noPattern = 0;
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal()
                    && entry.pattern() == CraftTreePayload.PATTERN_NONE) noPattern++;
        }
        if (noPattern > 0) warnings.add(noPattern + " 个步骤没有 RS 样板");
        if (cachedMachineSteps > 0) warnings.add("机器工序由服务端校验输入槽");
        if (data.aggregated()) warnings.add("聚合来源只影响规划");
        if (warnings.isEmpty()) warnings.add("无阻断告警");
        return List.copyOf(warnings);
    }

    private int machineSteps() {
        int n = 0;
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal()
                    && entry.machineTarget() != null) n++;
        }
        return n;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (CardHit hit : cardHits) {
                if (mouseX >= hit.left() && mouseX <= hit.right()
                        && mouseY >= hit.top() && mouseY <= hit.bottom()) {
                    selected = hit.entry();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (mouseX < left + PAD || mouseX > mainRight || mouseY < bodyTop || mouseY > listBottom) {
            return false;
        }
        int view = Math.max(0, listBottom - bodyTop);
        int max = Math.max(0, contentHeight - view);
        if (max == 0 || deltaY == 0) return false;
        int next = Mth.clamp(scroll - (int) Math.signum(deltaY) * 28, 0, max);
        if (next == scroll) return false;
        scroll = next;
        return true;
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private record CardHit(int left, int top, int right, int bottom,
                           CraftTreePayload.Entry entry) {}

    /** 一行：section 标题，或最多两张材料卡。 */
    private record Line(String title, String hint, CraftTreePayload.Entry left,
                        CraftTreePayload.Entry right) {
        int height() {
            return left == null && !title.isEmpty() ? SECTION_H : CARD_H;
        }
    }
}
