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
 * 材料总览（0.35）：把当前计划摊平成「缺料 / 待加工 / 可消耗库存」三组卡片，
 * 右侧保留来源、样板、机器和提交入口。数据完全来自服务端已经算好的 CraftTreePayload，
 * 不额外发请求，也不会在这里偷偷改配方。
 */
public final class MaterialOverviewScreen extends RcScreen {

    private static final int MAX_WIDTH = 760;
    private static final int MAX_HEIGHT = 430;
    private static final int HEADER = 58;
    private static final int FOOTER = 44;
    private static final int SIDEBAR = 218;
    private static final int PAD = 12;
    private static final int CARD_H = 42;
    private static final int SECTION_H = 24;

    private static final int BG = RcTheme.BACKDROP;
    private static final int PANEL = RcTheme.PANEL;
    private static final int HEADER_BG = RcTheme.HEADER;
    private static final int CARD = RcTheme.PANEL_RAISED;
    private static final int CARD_ALT = 0xFF14221C;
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
    private int mainRight;
    private int scroll;
    private int contentHeight;

    private EditBox searchBox;
    private Button sourceButton;
    private Button machineButton;
    private String filter = "";
    private List<Line> lines = List.of();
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
        bodyTop = top + HEADER + 30;
        bodyBottom = top + panelH - FOOTER;
        mainRight = left + panelW - SIDEBAR - 12;

        searchBox = new EditBox(font, left + PAD, top + HEADER + 8,
                Math.min(250, mainRight - left - PAD * 2), 16, Component.literal("筛选材料"));
        searchBox.setHint(Component.literal("筛选材料…"));
        searchBox.setMaxLength(32);
        searchBox.setResponder(value -> {
            filter = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
            scroll = 0;
            rebuild();
        });
        addRenderableWidget(searchBox);

        addRenderableWidget(new RcButton(left + 126, top + 36, 54, 18,
                Component.literal("合成树"), b -> onClose(), RcButton.Kind.GHOST,
                Tooltip.create(Component.literal("返回分类合成树"))));

        int by = top + panelH - 32;
        addRenderableWidget(new RcButton(left + PAD, by, 86, 20,
                Component.literal("返回合成树"), b -> onClose(), RcButton.Kind.GHOST));
        sourceButton = new RcButton(left + PAD + 92, by, 78, 20,
                Component.literal(sourceButtonLabel()), b -> parent.toggleStockAggregateFromOverview(),
                RcButton.Kind.SECONDARY,
                Tooltip.create(Component.literal("切换当前 RS 网络 / 聚合附近网络，然后重算计划")));
        addRenderableWidget(sourceButton);
        machineButton = new RcButton(left + PAD + 176, by, 78, 20,
                Component.literal("机器管理"), b -> MachineWorkstationScreen.open(this),
                RcButton.Kind.SECONDARY,
                Tooltip.create(Component.literal("打开绑定机器列表，选中机器后返回刷新计划")));
        addRenderableWidget(machineButton);
        addRenderableWidget(new RcButton(left + panelW - SIDEBAR + 4, by, 88, 20,
                Component.literal("提交计划"), b -> parent.requestSubmit(), RcButton.Kind.PRIMARY,
                Tooltip.create(Component.literal("打开执行前确认页，再提交到 RS 网络"))));
        addRenderableWidget(new RcButton(left + panelW - SIDEBAR + 96, by, 82, 20,
                Component.literal("复制缺料"), b -> copyShortages(), RcButton.Kind.SECONDARY));

        rebuild();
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

        List<Line> out = new ArrayList<>();
        addSection(out, "缺少材料", shortages, "计划里没有足够库存的基础材料");
        addSection(out, "待加工步骤", crafts, "按当前配方需要执行的合成步骤");
        addSection(out, "消耗现有库存", stocked, "库存足够、只会被计划消耗的材料");
        lines = out;
        contentHeight = 0;
        for (Line line : lines) contentHeight += line.height();
        int view = bodyBottom - bodyTop;
        scroll = Mth.clamp(scroll, 0, Math.max(0, contentHeight - view));
    }

    private boolean matches(CraftTreePayload.Entry entry) {
        if (filter.isEmpty()) return true;
        return entry.stack().getHoverName().getString().toLowerCase(java.util.Locale.ROOT).contains(filter);
    }

    private void addSection(List<Line> out, String title, List<CraftTreePayload.Entry> entries, String hint) {
        out.add(new Line(title, hint, null, null));
        if (entries.isEmpty()) {
            out.add(new Line("", "无", null, null));
            return;
        }
        for (int i = 0; i < entries.size(); i += 2) {
            out.add(new Line("", "", entries.get(i), i + 1 < entries.size() ? entries.get(i + 1) : null));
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
        g.fill(left + 1, top + HEADER, left + panelW - 1, top + HEADER + 1, 0xFF2F4A3E);
        g.fill(left + panelW - SIDEBAR - 1, top + HEADER, left + panelW - SIDEBAR,
                top + panelH - FOOTER, 0xFF22352C);

        g.drawString(font, "材料总览", left + PAD, top + 9, TEXT, true);
        g.drawString(font, titleText(), left + PAD, top + 24, MUTED, true);

        int chipW = 96;
        int chipX = left + panelW - chipW - PAD;
        g.fill(chipX, top + 9, chipX + chipW, top + 33, 0xFF2A1A1A);
        g.drawString(font, "缺料 " + shortageCount, chipX + 10, top + 15, DANGER, true);
        g.drawString(font, "步骤 " + craftCount, chipX + 10, top + 23, WARN, true);

        g.fill(left + 58, top + 35, left + 122, top + 55, 0xFF2A4A3B);
        g.fill(left + 58, top + 53, left + 122, top + 55, ACCENT);
        g.drawString(font, "材料总览", left + 67, top + 41, ACCENT, true);

        renderLines(g, mouseX, mouseY);
        renderSidebar(g);

        super.render(g, mouseX, mouseY, partialTick);
    }

    private String sourceButtonLabel() {
        return ClientTreeHook.stockAggregate() ? "来源：聚合" : "来源：单网";
    }

    private String titleText() {
        if (data.list()) return "合成清单 · " + data.targets().size() + " 项目标";
        return data.target().getHoverName().getString() + " × " + count;
    }

    private void renderLines(GuiGraphics g, int mouseX, int mouseY) {
        g.enableScissor(left + PAD, bodyTop, mainRight, bodyBottom);
        int y = bodyTop - scroll;
        for (Line line : lines) {
            int h = line.height();
            if (y + h < bodyTop) {
                y += h;
                continue;
            }
            if (y > bodyBottom) break;
            if (line.left() == null && !line.title().isEmpty()) {
                g.drawString(font, line.title(), left + PAD + 2, y + 3, ACCENT, true);
                if (!line.hint().isEmpty()) {
                    g.drawString(font, line.hint(), left + PAD + 76, y + 3, MUTED, true);
                }
                g.fill(left + PAD, y + SECTION_H - 2, mainRight, y + SECTION_H - 1, 0xFF2A3F34);
            } else if (line.left() == null) {
                g.drawString(font, line.hint(), left + PAD + 4, y + 6, MUTED, true);
            } else {
                int gap = 8;
                int cardW = (mainRight - left - PAD * 2 - gap) / 2;
                drawCard(g, line.left(), left + PAD, y, cardW, mouseX, mouseY);
                if (line.right() != null) {
                    drawCard(g, line.right(), left + PAD + cardW + gap, y, cardW, mouseX, mouseY);
                }
            }
            y += h;
        }
        g.disableScissor();

        if (contentHeight > bodyBottom - bodyTop) {
            int trackX = mainRight - 3;
            int trackH = bodyBottom - bodyTop;
            g.fill(trackX, bodyTop, trackX + 2, bodyBottom, 0xFF0A110E);
            int thumbH = Math.max(16, trackH * trackH / contentHeight);
            int maxScroll = contentHeight - trackH;
            int thumbY = bodyTop + (trackH - thumbH) * scroll / Math.max(1, maxScroll);
            g.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, 0xFF3E6A58);
        }
    }

    private void drawCard(GuiGraphics g, CraftTreePayload.Entry entry, int x, int y, int w,
                          int mouseX, int mouseY) {
        boolean hover = mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + CARD_H - 4;
        g.fill(x, y, x + w, y + CARD_H - 4, hover ? 0xFF223A30 : CARD);
        if (hover) g.fill(x, y, x + 2, y + CARD_H - 4, ACCENT);
        g.renderItem(entry.stack(), x + 6, y + 8);

        int color = entry.kind() == CraftPlanner.Kind.BASE.ordinal()
                ? (entry.total() > entry.stock() ? DANGER : MUTED) : ACCENT;
        String name = font.plainSubstrByWidth(entry.stack().getHoverName().getString(), w - 30);
        g.drawString(font, name, x + 28, y + 5, color, true);

        String detail;
        if (entry.kind() == CraftPlanner.Kind.BASE.ordinal()) {
            long lack = Math.max(0, entry.total() - entry.stock());
            detail = lack > 0 ? "需 " + entry.total() + " · 缺 " + lack
                    : "需 " + entry.total() + " · 库存 " + entry.stock();
        } else {
            detail = "需 " + entry.total() + " · " + (entry.station().isEmpty() ? "合成" : entry.station());
        }
        g.drawString(font, font.plainSubstrByWidth(detail, w - 34), x + 28, y + 18, MUTED, true);

        if (entry.machineTarget() != null) {
            g.drawString(font, "机器", x + w - 26, y + 30, 0xFF9FD3FF, true);
        } else if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal() && entry.pattern() == CraftTreePayload.PATTERN_NONE) {
            g.drawString(font, "无样板", x + w - 38, y + 30, 0xFFFF9C6B, true);
        }
        g.fill(x + 28, y + CARD_H - 12, x + w - 6, y + CARD_H - 11, 0xFF2B3D34);
    }

    private void renderSidebar(GuiGraphics g) {
        int x = left + panelW - SIDEBAR + 8;
        int y = top + HEADER + 10;
        g.drawString(font, "计划摘要", x, y, TEXT, true);
        y += 18;
        drawStat(g, x, y, "目标", data.list() ? data.targets().size() + " 项" : count + " 件", TEXT); y += 18;
        drawStat(g, x, y, "来源", data.stockLabel() == null ? "背包" : data.stockLabel(), MUTED); y += 18;
        drawStat(g, x, y, "步骤", data.craftSteps() + " 合成 / " + machineSteps() + " 机器", TEXT); y += 18;
        drawStat(g, x, y, "样板", data.patternedSteps() >= 0
                ? data.patternedSteps() + " / " + data.craftSteps() : "未知", MUTED); y += 18;
        drawStat(g, x, y, "材料缺", missingTotal + " 件", missingTotal > 0 ? DANGER : 0xFF77DD88); y += 22;

        g.fill(x, y, left + panelW - PAD, y + 1, 0xFF2C4438);
        y += 10;
        g.drawString(font, "产物去向", x, y, ACCENT, true);
        y += 16;
        g.drawString(font, "RS 网络 / 当前网格", x, y, MUTED, true);
        y += 22;
        g.drawString(font, "机器步骤", x, y, ACCENT, true);
        y += 16;
        g.drawString(font, machineSteps() > 0 ? "已接入计划 · 可排队" : "当前无机器步骤",
                x, y, MUTED, true);

        y += 20;
        g.drawString(font, "条件与提示", x, y, ACCENT, true);
        y += 16;
        List<String> warnings = warnings();
        for (int i = 0; i < warnings.size() && y + 10 < bodyBottom - 18; i++) {
            g.drawString(font, font.plainSubstrByWidth("· " + warnings.get(i), SIDEBAR - 16),
                    x, y, i == 0 && warnings.size() > 1 ? WARN : MUTED, true);
            y += 14;
        }
        g.drawString(font, "材料总览不修改配方", x, bodyBottom - 8, MUTED, true);
    }

    private List<String> warnings() {
        List<String> warnings = new ArrayList<>();
        if (data.truncated()) warnings.add("计划过长，只显示了部分节点");
        if (missingTotal > 0) warnings.add("缺 " + missingTotal + " 件基础材料");
        int noPattern = 0;
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal()
                    && entry.pattern() == CraftTreePayload.PATTERN_NONE) noPattern++;
        }
        if (noPattern > 0) warnings.add(noPattern + " 个步骤没有 RS 样板");
        if (machineSteps() > 0) warnings.add("机器工序由服务端校验输入槽");
        if (data.aggregated()) warnings.add("聚合来源只影响规划");
        if (warnings.isEmpty()) warnings.add("无阻断告警");
        return warnings;
    }

    private void drawStat(GuiGraphics g, int x, int y, String label, String value, int color) {
        g.drawString(font, label, x, y, MUTED, true);
        g.drawString(font, font.plainSubstrByWidth(value, SIDEBAR - 62), x + 56, y, color, true);
    }

    private int machineSteps() {
        int n = 0;
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal() && entry.machineTarget() != null) n++;
        }
        return n;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        int view = bodyBottom - bodyTop;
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

    /** 一行：section 标题，或最多两张材料卡。 */
    private record Line(String title, String hint, CraftTreePayload.Entry left,
                        CraftTreePayload.Entry right) {
        int height() {
            return left == null && !title.isEmpty() ? SECTION_H : CARD_H;
        }
    }
}
