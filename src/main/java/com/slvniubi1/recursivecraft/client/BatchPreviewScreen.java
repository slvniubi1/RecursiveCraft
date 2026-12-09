package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.BatchPreviewPayload;
import com.slvniubi1.recursivecraft.network.CraftListActionPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * 提交前预演总览（0.20）。
 *
 * <p>对清单里的每个目标（或当前单个目标）分别问 RS 一次「能不能做、缺什么、最多做多少」，
 * 汇总成一屏。点击某条回到树里定位；「提交可行的」走已有的清单提交逻辑，
 * 它本身也会跳过无样板项。</p>
 */
public final class BatchPreviewScreen extends RcScreen {

    private static final int MAX_WIDTH = 470;
    private static final int MAX_HEIGHT = 330;
    private static final int ROW = 40;
    private static final int PAD = 10;

    private final Screen parent;
    private BatchPreviewPayload data;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private int hovered = -1;
    private String status = "";
    private long statusUntil;

    public BatchPreviewScreen(BatchPreviewPayload payload, Screen parent) {
        super(Component.literal("提交前预演"));
        this.parent = parent;
        this.data = payload;
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(170, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 54;
        listBottom = top + panelH - 46;

        Button submit = Button.builder(Component.literal("提交可行的"), b -> submitReady())
                .bounds(left + PAD, top + panelH - 42, 96, 16)
                .tooltip(Tooltip.create(Component.literal(
                        "按已有清单提交逻辑执行：没有样板的项会被跳过")))
                .build();
        addRenderableWidget(submit);

        Button refresh = Button.builder(Component.literal("刷新"), b -> refresh())
                .bounds(left + PAD + 102, top + panelH - 42, 40, 16)
                .tooltip(Tooltip.create(Component.literal("重新向 RS 预演一次")))
                .build();
        addRenderableWidget(refresh);

        Button close = Button.builder(Component.literal("返回"), b -> onClose())
                .bounds(left + panelW - PAD - 40, top + panelH - 42, 40, 16).build();
        addRenderableWidget(close);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        graphics.drawString(font, (data.list() ? "清单预演 · " : "目标预演 · ")
                + data.entries().size() + " 项", left + PAD, top + 6, 0xFFFFFF, false);

        String summary = "可提交 " + data.readyCount() + " · 缺样板 " + data.noPatternCount()
                + " · 缺材料 " + data.missingCount() + " · 其它 "
                + (data.problemCount() - data.noPatternCount() - data.missingCount());
        int color = data.readyCount() == data.entries().size() && !data.entries().isEmpty()
                ? 0x55FF55 : 0xFFFF55;
        graphics.drawString(font, font.plainSubstrByWidth(summary, panelW - 20),
                left + PAD, top + 20, color, false);

        String hint = System.currentTimeMillis() < statusUntil ? status
                : "预演只读取 RS 网络，不会提交任何任务";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, top + 36, 0x9E9E9E, false);

        hovered = -1;
        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        if (data.entries().isEmpty()) {
            graphics.drawString(font, "没有可预演的目标：先在树里点「＋清单」",
                    left + PAD, listTop + 10, 0x9E9E9E, false);
        }
        int y = listTop + 2 - scroll;
        for (int i = 0; i < data.entries().size(); i++) {
            BatchPreviewPayload.PreviewEntry entry = data.entries().get(i);
            if (y + ROW > listTop && y < listBottom) {
                drawEntry(graphics, entry, y, mouseX, mouseY, i);
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        graphics.drawString(font, "点击条目回树定位 · Esc 返回",
                left + PAD, top + panelH - 19, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawEntry(GuiGraphics graphics, BatchPreviewPayload.PreviewEntry entry,
                           int y, int mouseX, int mouseY, int index) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        boolean over = mouseX >= x && mouseX <= right && mouseY >= y && mouseY < y + ROW;
        graphics.fill(x, y, right, y + ROW - 1, over ? 0xFF2E2A20 : 0xFF242424);
        if (over) {
            hovered = index;
        }

        graphics.drawString(font,
                font.plainSubstrByWidth(entry.label() + " × " + entry.count(), panelW - 110),
                x + 4, y + 4, 0xFFFFFF, false);
        String state = friendlyType(entry.type());
        graphics.drawString(font, state, right - font.width(state) - 4, y + 4,
                typeColor(entry.type()), false);

        StringBuilder detail = new StringBuilder();
        if ("SUCCESS".equals(entry.type())) {
            detail.append("最多可做 ").append(entry.maxAmount() < 0 ? "?" : entry.maxAmount())
                    .append(" 个 · 合成 ").append(entry.craftKinds()).append(" 种");
        } else if (!entry.missing().isEmpty()) {
            detail.append("缺 ");
            List<BatchPreviewPayload.Missing> missing = entry.missing();
            for (int i = 0; i < missing.size() && i < 4; i++) {
                if (i > 0) detail.append("、");
                detail.append(missing.get(i).label()).append("×").append(missing.get(i).amount());
            }
            if (missing.size() > 4) detail.append(" …");
        } else if (!entry.detail().isEmpty()) {
            detail.append(entry.detail());
        } else {
            detail.append("RS 无法完成这条目标");
        }
        graphics.drawString(font, font.plainSubstrByWidth(detail.toString(), panelW - 30),
                x + 4, y + 18, 0xFFAA66, false);
        graphics.drawString(font, font.plainSubstrByWidth(entry.type(), panelW - 30),
                x + 4, y + 29, 0x7F7F7F, false);
    }

    private static String friendlyType(String type) {
        return switch (type) {
            case "SUCCESS" -> "✓ 可提交";
            case "NO_PATTERN" -> "缺样板";
            case "MISSING" -> "缺材料";
            case "NO_NETWORK" -> "无网络";
            case "NO_COMPONENT" -> "无组件";
            case "CYCLE" -> "循环依赖";
            case "OVERFLOW" -> "数量溢出";
            case "CANCELLED" -> "已取消";
            case "NOT_AVAILABLE" -> "不可计算";
            default -> "错误";
        };
    }

    private static int typeColor(String type) {
        return switch (type) {
            case "SUCCESS" -> 0x55FF55;
            case "NO_PATTERN", "MISSING" -> 0xFFFF55;
            default -> 0xFF5555;
        };
    }

    /** 服务端结果到达后原地刷新。 */
    public void onPreview(BatchPreviewPayload payload) {
        data = payload;
        scroll = Mth.clamp(scroll, 0, maxScroll());
        status = "预演已更新";
        statusUntil = System.currentTimeMillis() + 1800;
    }

    private void refresh() {
        if (parent instanceof CraftTreeScreen tree) {
            if (data.list()) {
                ClientTreeHook.requestBatchPreview(true, net.minecraft.world.item.ItemStack.EMPTY,
                        0, tree);
            } else {
                ClientTreeHook.requestBatchPreview(false, tree.targetStack(), tree.targetCount(), tree);
            }
        } else if (data.list()) {
            ClientTreeHook.requestBatchPreview(true,
                    net.minecraft.world.item.ItemStack.EMPTY, 0, parent);
        } else {
            status = "单目标请从合成树里重新预演";
            statusUntil = System.currentTimeMillis() + 2200;
            return;
        }
        status = "正在重新预演…";
        statusUntil = System.currentTimeMillis() + 2500;
    }

    private void submitReady() {
        if (data.readyCount() == 0) {
            status = "没有可以直接提交的目标";
            statusUntil = System.currentTimeMillis() + 2200;
            return;
        }
        if (!data.list()) {
            status = "单目标请用合成树里的「提交 RS 自动合成」";
            statusUntil = System.currentTimeMillis() + 2600;
            return;
        }
        PacketDistributor.sendToServer(CraftListActionPayload.submit());
        status = "已提交清单";
        statusUntil = System.currentTimeMillis() + 2200;
    }

    private int maxScroll() {
        return Math.max(0, data.entries().size() * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= listTop && mouseY < listBottom) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW);
            if (index >= 0 && index < data.entries().size()) {
                if (minecraft != null) {
                    minecraft.setScreen(parent);
                    if (parent instanceof CraftTreeScreen tree) {
                        tree.focusSearch(data.entries().get(index).label());
                    }
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll = Mth.clamp(scroll - (int) (vertical * ROW / 2), 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_R || keyCode == GLFW.GLFW_KEY_F5) {
            refresh();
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
