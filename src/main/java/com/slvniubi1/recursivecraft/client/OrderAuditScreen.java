package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.network.OrderAuditPayload;
import com.slvniubi1.recursivecraft.network.RestockActionPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * 整单材料精算（0.21）。
 *
 * <p>把清单里所有目标的基础材料需求合并，与提交网络库存对账；再列出没有 RS 样板的
 * 合成步骤。回答「还缺什么、哪几步要手搓」，而不是 0.20 那种逐目标独立的结论。</p>
 */
public final class OrderAuditScreen extends RcScreen {

    private static final int MAX_WIDTH = 470;
    private static final int MAX_HEIGHT = 340;
    private static final int ROW = 20;
    private static final int PAD = 10;
    private static final int BANNER = 38;

    private final Screen parent;
    private OrderAuditPayload data;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private String status = "";
    private long statusUntil;
    private String hoveredHint = "";
    private int hoveredX;
    private int hoveredY;

    public OrderAuditScreen(OrderAuditPayload payload, Screen parent) {
        super(Component.literal("整单精算"));
        this.parent = parent;
        this.data = payload;
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(180, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 88;
        listBottom = top + panelH - 26;

        Button restock = Button.builder(Component.literal("→补料"), b -> addToRestock())
                .bounds(left + PAD, top + 22, 42, 15)
                .tooltip(Tooltip.create(Component.literal(
                        "把还缺的基础材料加入补料清单，可勾选存档")))
                .build();
        addRenderableWidget(restock);

        Button copy = Button.builder(Component.literal("复制"), b -> copyText())
                .bounds(left + panelW - PAD - 34, top + 22, 30, 15)
                .tooltip(Tooltip.create(Component.literal("把精算结果复制到剪贴板（Ctrl+C）")))
                .build();
        addRenderableWidget(copy);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        graphics.drawString(font, (data.list() ? "清单精算 · " : "目标精算 · ")
                + data.targetCount() + " 项", left + PAD, top + 6, 0xFFFFFF, false);
        String sub = "库存：" + data.stockLabel();
        graphics.drawString(font, font.plainSubstrByWidth(sub, panelW - 110),
                left + PAD + 50, top + 25, 0x9E9E9E, false);

        drawBanner(graphics);

        hoveredHint = "";
        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        int y = listTop + 2 - scroll;
        graphics.drawString(font, "基础材料账单（需求 / 库存抵 / 还缺）",
                left + PAD, y, 0x8FD8FF, false);
        y += ROW;
        if (data.materials().isEmpty()) {
            graphics.drawString(font, "✓ 没有需要额外准备的基础材料",
                    left + PAD, y, 0x55FF55, false);
            y += ROW;
        }
        for (OrderAuditPayload.MaterialEntry entry : data.materials()) {
            if (y + ROW > listTop && y < listBottom) {
                drawMaterial(graphics, entry, y, mouseX, mouseY);
            }
            y += ROW;
        }

        y += 6;
        graphics.drawString(font, "没有 RS 样板的合成步骤（" + data.patternGaps().size() + " 步）",
                left + PAD, y, 0x8FD8FF, false);
        y += ROW;
        if (!data.patternKnown()) {
            graphics.drawString(font, "样板状态未知：没有连上 RS 网络，或当前界面查不到网络",
                    left + PAD, y, 0xFF5555, false);
            y += ROW;
        } else if (data.patternGaps().isEmpty()) {
            graphics.drawString(font, "✓ 所有合成步骤都有样板",
                    left + PAD, y, 0x55FF55, false);
            y += ROW;
        } else {
            int x = left + PAD;
            for (ItemStack stack : data.patternGaps()) {
                if (x + 20 > left + panelW - PAD) {
                    x = left + PAD;
                    y += ROW;
                }
                if (y + ROW > listTop && y < listBottom) {
                    graphics.renderItem(stack, x, y + 1);
                    graphics.drawString(font, font.plainSubstrByWidth(
                            stack.getHoverName().getString(), 54), x + 19, y + 5, 0xFFFF55, false);
                }
                x += 76;
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "点击材料查看详情 / 定位 · Esc 返回";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, listBottom + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);

        if (!hoveredHint.isEmpty()) {
            graphics.renderTooltip(font, Component.literal(hoveredHint), hoveredX, hoveredY);
        }
    }

    private void drawBanner(GuiGraphics graphics) {
        int x = left + PAD;
        int y = top + 44;
        int right = left + panelW - PAD;
        boolean ok = data.fullyFeasible();
        graphics.fill(x, y, right, y + BANNER - 8,
                ok ? 0xFF1C3820 : 0xFF3C2C1C);
        String line1 = ok ? "✓ 整单材料齐、样板全，可直接提交"
                : "还缺 " + data.shortfallKinds() + " 种材料（" + data.totalShortfall() + " 件）";
        graphics.drawString(font, font.plainSubstrByWidth(line1, panelW - 24),
                x + 6, y + 4, ok ? 0x55FF55 : 0xFFFF55, false);

        String line2;
        if (!data.stockAvailable()) {
            line2 = "没有读到 RS 网络库存：缺口按背包单独估算";
        } else if (!data.patternKnown()) {
            line2 = "样板状态未知：无法判断哪些步骤要手搓";
        } else if (data.missingPatternKinds() > 0) {
            line2 = "其中 " + data.missingPatternKinds() + " 步没有样板，需要手搓或先补样板";
        } else {
            line2 = "合成步骤样板齐全 · 总需求 " + data.totalNeed()
                    + " 件 · 库存抵 " + data.totalCovered() + " 件";
        }
        graphics.drawString(font, font.plainSubstrByWidth(line2, panelW - 24),
                x + 6, y + 17, 0xDDDDDD, false);
    }

    private void drawMaterial(GuiGraphics graphics, OrderAuditPayload.MaterialEntry entry,
                              int y, int mouseX, int mouseY) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        graphics.renderItem(entry.stack(), x, y + 1);
        graphics.drawString(font,
                font.plainSubstrByWidth(entry.stack().getHoverName().getString(), 130),
                x + 22, y + 5, 0xFFFFFF, false);

        String amounts = entry.need() + " / " + entry.covered() + " / " + entry.shortfall();
        graphics.drawString(font, amounts, right - font.width(amounts) - 4, y + 5,
                entry.shortfall() > 0 ? 0xFFFF55 : 0x55FF55, false);

        if (entry.pattern() == CraftTreePayload.PATTERN_READY) {
            graphics.drawString(font, "样板✓", x + 150, y + 5, 0x55FF55, false);
        } else if (entry.pattern() == CraftTreePayload.PATTERN_NONE) {
            graphics.drawString(font, "无样板", x + 150, y + 5, 0xFF8855, false);
        }

        if (!entry.hint().isEmpty()
                && mouseX >= x && mouseX <= right && mouseY >= y && mouseY < y + ROW) {
            hoveredHint = entry.stack().getHoverName().getString() + "：" + entry.hint();
            hoveredX = mouseX;
            hoveredY = mouseY;
        }
    }

    private void addToRestock() {
        List<ItemStack> stacks = new java.util.ArrayList<>();
        List<Integer> counts = new java.util.ArrayList<>();
        for (OrderAuditPayload.MaterialEntry entry : data.materials()) {
            if (entry.shortfall() <= 0) continue;
            stacks.add(entry.stack().copy());
            counts.add((int) Math.min(Integer.MAX_VALUE, entry.shortfall()));
        }
        if (stacks.isEmpty()) {
            status = "没有需要补的基础材料";
            statusUntil = System.currentTimeMillis() + 2200;
            return;
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                RestockActionPayload.addMissing(stacks, counts));
        status = "已提交 " + stacks.size() + " 项缺口到补料清单";
        statusUntil = System.currentTimeMillis() + 2600;
    }

    private void copyText() {
        if (minecraft == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("[整单精算] ").append(data.targetCount()).append(" 项\n");
        sb.append("库存：").append(data.stockLabel()).append('\n');
        sb.append("总需求 ").append(data.totalNeed()).append(" 件 · 库存抵 ")
                .append(data.totalCovered()).append(" 件 · 还缺 ")
                .append(data.totalShortfall()).append(" 件\n");
        if (!data.stockAvailable()) sb.append("没有读到 RS 网络库存\n");
        if (data.patternKnown()) {
            sb.append("缺样板 ").append(data.missingPatternKinds()).append(" 步\n");
        } else {
            sb.append("样板状态未知\n");
        }
        sb.append("基础材料：\n");
        for (OrderAuditPayload.MaterialEntry entry : data.materials()) {
            sb.append("  ").append(entry.stack().getHoverName().getString())
                    .append(" 需 ").append(entry.need())
                    .append(" 抵 ").append(entry.covered())
                    .append(" 缺 ").append(entry.shortfall());
            if (!entry.hint().isEmpty()) sb.append(" · ").append(entry.hint());
            sb.append('\n');
        }
        if (!data.patternGaps().isEmpty()) {
            sb.append("缺样板的合成步骤：\n");
            for (ItemStack stack : data.patternGaps()) {
                sb.append("  ").append(stack.getHoverName().getString()).append('\n');
            }
        }
        minecraft.keyboardHandler.setClipboard(sb.toString());
        status = "已复制精算结果";
        statusUntil = System.currentTimeMillis() + 2200;
    }

    /** 服务端结果到达后原地刷新。 */
    public void onAudit(OrderAuditPayload payload) {
        data = payload;
        scroll = Mth.clamp(scroll, 0, maxScroll());
        status = "精算已更新";
        statusUntil = System.currentTimeMillis() + 1800;
    }

    private int maxScroll() {
        int rows = data.materials().size() + data.patternGaps().size() / 4 + 8;
        return Math.max(0, rows * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= listTop + ROW && mouseY < listBottom) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW) - 1;
            if (index >= 0 && index < data.materials().size() && minecraft != null) {
                var entry = data.materials().get(index);
                String amount = "需 " + entry.need() + " · 缺 " + entry.shortfall();
                minecraft.setScreen(new MaterialLocatorScreen(entry.stack(), amount, this));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll = Mth.clamp(scroll - (int) (vertical * ROW), 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            copyText();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
