package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.plan.CraftPlanner;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 执行前确认（0.31）：把目标、库存来源、材料缺口、机器步骤和样板覆盖放在一页，
 * 避免在合成树里误点「提交 RS 自动合成」直接开任务。
 */
public final class ConfirmCraftScreen extends RcScreen {

    private static final int MAX_WIDTH = 460;
    private static final int MAX_HEIGHT = 300;
    private static final int PAD = 14;
    private static final int ROW = 18;

    private final CraftTreeScreen parent;
    private final CraftTreePayload data;
    private final int count;

    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int bodyTop;
    private int bodyBottom;

    public ConfirmCraftScreen(CraftTreeScreen parent, CraftTreePayload data, int count) {
        super(Component.literal("确认合成计划"));
        this.parent = parent;
        this.data = data;
        this.count = Math.max(1, Math.min(99_999, count));
    }

    @Override
    protected void init() {
        panelW = Math.max(280, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(190, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        bodyTop = top + 42;
        bodyBottom = top + panelH - 42;

        int y = top + panelH - 28;
        Button confirm = Button.builder(Component.literal("确认提交"), b -> confirm())
                .bounds(left + PAD, y, 92, 20)
                .tooltip(Tooltip.create(Component.literal("按当前计划向 RS 网络提交自动合成；提交多少就再合成多少")))
                .build();
        addRenderableWidget(confirm);

        Button back = Button.builder(Component.literal("返回检查"), b -> onClose())
                .bounds(left + PAD + 100, y, 92, 20)
                .tooltip(Tooltip.create(Component.literal("回到合成树继续调整数量或配方")))
                .build();
        addRenderableWidget(back);

        Button copy = Button.builder(Component.literal("复制计划"), b -> copyPlan())
                .bounds(left + panelW - PAD - 86, y, 86, 20)
                .tooltip(Tooltip.create(Component.literal("把材料缺口复制到剪贴板")))
                .build();
        addRenderableWidget(copy);
    }

    private void confirm() {
        if (minecraft == null) return;
        parent.confirmSubmit();
        minecraft.setScreen(parent);
    }

    private void copyPlan() {
        if (minecraft == null) return;
        minecraft.keyboardHandler.setClipboard(summaryText());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF050607);
        graphics.fill(left, top, left + panelW, top + panelH, RcTheme.PANEL);
        graphics.fill(left, top, left + panelW, top + 40, RcTheme.HEADER);
        graphics.fill(left, top, left + panelW, top + 2, RcTheme.ACCENT);
        graphics.fill(left + 1, top + 40, left + panelW - 1, top + 41, RcTheme.BORDER);

        graphics.drawString(font, "执行前确认", left + PAD, top + 9, 0xFFFFFFFF, true);
        graphics.drawString(font, "数量表示本次再合成多少；已有库存不会被抵扣",
                left + PAD, top + 24, 0xFFB8C2CC, true);

        int x = left + PAD;
        int y = bodyTop;
        int right = left + panelW - PAD;

        drawLine(graphics, x, y, "制作数量", targetText(), 0xFFFFFFFF);
        y += ROW;
        drawLine(graphics, x, y, "库存来源", sourceText(), 0xFFB8C2CC);
        y += ROW;
        drawLine(graphics, x, y, "执行内容", stepText(), 0xFFB8C2CC);
        y += ROW;
        long missing = missingCount();
        drawLine(graphics, x, y, "材料缺口",
                missing > 0 ? missing + " 件" : "已齐", missing > 0 ? 0xFFFF77 : 0x55FF55);
        y += ROW;

        if (data.truncated()) {
            drawLine(graphics, x, y, "警告", "计划过长，只显示了部分步骤", 0xFFFF55);
            y += ROW;
        }

        y += 4;
        graphics.drawString(font, "基础材料", x, y, 0x8FD8FF, true);
        y += ROW;
        List<CraftTreePayload.Entry> bases = baseEntries();
        int shown = 0;
        for (CraftTreePayload.Entry entry : bases) {
            if (y + 10 > bodyBottom - 12 || shown >= 6) break;
            long lack = Math.max(0, entry.total() - entry.stock());
            String line = entry.stack().getHoverName().getString()
                    + "  需 " + entry.total() + " / 有 " + Math.max(0, entry.stock())
                    + (lack > 0 ? "  缺 " + lack : "  已齐");
            graphics.drawString(font, font.plainSubstrByWidth(line, right - x),
                    x + 6, y, lack > 0 ? 0xFFFFCC : 0xFF9ED89E, true);
            y += ROW;
            shown++;
        }
        if (bases.isEmpty()) {
            graphics.drawString(font, "无基础材料（可能全部由库存覆盖）",
                    x + 6, y, 0xFF9ED89E, true);
            y += ROW;
        } else if (bases.size() > shown) {
            graphics.drawString(font, "… 还有 " + (bases.size() - shown) + " 种材料",
                    x + 6, y, 0xFF777777, true);
            y += ROW;
        }

        if (!data.stations().isEmpty() && y + 10 <= bodyBottom) {
            y += 2;
            graphics.drawString(font, "工作站", x, y, 0x8FD8FF, true);
            y += ROW;
            int stationShown = 0;
            for (CraftTreePayload.StationEntry station : data.stations()) {
                if (y + 10 > bodyBottom || stationShown >= 3) break;
                String line = station.name() + " × " + station.crafts() + " 次"
                        + (station.fuel().isEmpty() ? "" : " · " + station.fuel());
                graphics.drawString(font, font.plainSubstrByWidth(line, right - x),
                        x + 6, y, 0xFFB8C2CC, true);
                y += ROW;
                stationShown++;
            }
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawLine(GuiGraphics graphics, int x, int y, String label, String value, int color) {
        graphics.drawString(font, label, x, y, 0xFF8FD8FF, true);
        graphics.drawString(font, font.plainSubstrByWidth(value, panelW - PAD * 2 - 62),
                x + 62, y, color, true);
    }

    private String targetText() {
        if (!data.list()) {
            return data.target().getHoverName().getString() + " × " + count;
        }
        long total = 0;
        for (CraftTreePayload.TargetEntry target : data.targets()) {
            total += Math.max(1, target.count());
        }
        return data.targets().size() + " 项 / 合计 " + total + " 件";
    }

    private String sourceText() {
        String source = data.stockLabel() == null ? "背包" : data.stockLabel();
        return data.aggregated() ? source + "（聚合规划）" : source;
    }

    private String stepText() {
        int machineSteps = 0;
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.CRAFT.ordinal()
                    && entry.machineTarget() != null) {
                machineSteps++;
            }
        }
        String text = data.craftSteps() + " 个合成步骤";
        if (machineSteps > 0) text += "，其中 " + machineSteps + " 个机器步骤";
        if (data.patternedSteps() >= 0) {
            text += "；样板 " + data.patternedSteps() + "/" + data.craftSteps();
        }
        return text;
    }

    private long missingCount() {
        long missing = 0;
        for (CraftTreePayload.Entry entry : baseEntries()) {
            missing += Math.max(0, entry.total() - entry.stock());
        }
        return missing;
    }

    private List<CraftTreePayload.Entry> baseEntries() {
        List<CraftTreePayload.Entry> bases = new ArrayList<>();
        for (CraftTreePayload.Entry entry : data.entries()) {
            if (entry.kind() == CraftPlanner.Kind.BASE.ordinal()) bases.add(entry);
        }
        return bases;
    }

    private String summaryText() {
        StringBuilder sb = new StringBuilder();
        sb.append("合成计划\n");
        sb.append("制作数量：").append(targetText()).append('\n');
        sb.append("来源：").append(sourceText()).append('\n');
        sb.append("步骤：").append(stepText()).append('\n');
        sb.append("材料：\n");
        for (CraftTreePayload.Entry entry : baseEntries()) {
            long lack = Math.max(0, entry.total() - entry.stock());
            sb.append("  ").append(entry.stack().getHoverName().getString())
                    .append(" 需 ").append(entry.total())
                    .append(" 有 ").append(Math.max(0, entry.stock()));
            if (lack > 0) sb.append(" 缺 ").append(lack);
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
