package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.PatternMatchPayload;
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
 * 配方与样板一致性面板（0.24）。
 *
 * <p>树里的配方是你选的，RS 网络里的样板才是提交时真正执行的。这里把两边用的原料
 * 并排列出来，不一致时告诉你「树上选的」和「样板摆的」各是什么，避免白等一场。</p>
 */
public final class PatternMatchScreen extends RcScreen {

    private static final int MAX_WIDTH = 470;
    private static final int MAX_HEIGHT = 330;
    private static final int ROW = 42;
    private static final int PAD = 10;

    private final Screen parent;
    private PatternMatchPayload data;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private int selected = -1;
    private String status = "";
    private long statusUntil;

    public PatternMatchScreen(PatternMatchPayload payload, Screen parent) {
        super(Component.literal("配方 / 样板一致性"));
        this.parent = parent;
        this.data = payload;
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(180, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 46;
        listBottom = top + panelH - 46;

        int actionY = top + panelH - 42;
        Button copy = Button.builder(Component.literal("复制"), b -> copyText())
                .bounds(left + PAD, actionY, 36, 16)
                .tooltip(Tooltip.create(Component.literal("复制检查结果（Ctrl+C）")))
                .build();
        addRenderableWidget(copy);

        Button refresh = Button.builder(Component.literal("刷新"), b -> {
                    if (parent instanceof CraftTreeScreen tree) {
                        ClientTreeHook.requestPatternMatch(data.list(), tree.targetStack(),
                                tree.targetCount(), tree);
                    } else {
                        ClientTreeHook.requestPatternMatch(data.list(),
                                net.minecraft.world.item.ItemStack.EMPTY, 0, parent);
                    }
                    status = "正在重新检查…";
                    statusUntil = System.currentTimeMillis() + 2200;
                })
                .bounds(left + PAD + 42, actionY, 36, 16).build();
        addRenderableWidget(refresh);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        graphics.drawString(font, "配方 / 样板一致性 · 检查 " + data.checked() + " 步",
                left + PAD, top + 6, 0xFFFFFF, false);
        String summary;
        int color;
        if (!data.networkFound()) {
            summary = "查不到 RS 网络：无法读取样板内容";
            color = 0xFF5555;
        } else if (data.patternedCount() == 0) {
            summary = "网络里没有任何合成样板，无需对比";
            color = 0xFF5555;
        } else if (data.readCount() == 0) {
            summary = "查到了样板但读不到内容：无线网格可能离基地太远";
            color = 0xFFFF55;
        } else if (data.mismatches().isEmpty()) {
            summary = "✓ 所有合成步骤的配方与网络样板一致";
            color = 0x55FF55;
        } else {
            summary = "⚠ " + data.mismatches().size() + " 步不一致：提交时 RS 会按样板走";
            color = 0xFFFF55;
        }
        graphics.drawString(font, font.plainSubstrByWidth(summary, panelW - 20),
                left + PAD, top + 22, color, false);

        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        if (data.networkFound() && data.mismatches().isEmpty()) {
            graphics.drawString(font, "树里选的配方与网络里的样板用同一批原料，可以放心提交",
                    left + PAD, listTop + 10, 0x9E9E9E, false);
        }
        int y = listTop + 2 - scroll;
        for (int i = 0; i < data.mismatches().size(); i++) {
            PatternMatchPayload.Mismatch mismatch = data.mismatches().get(i);
            if (y + ROW > listTop && y < listBottom) {
                drawMismatch(graphics, mismatch, y, i, mouseX, mouseY);
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "点条目回树定位 · Esc 返回";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, listBottom + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawMismatch(GuiGraphics graphics, PatternMatchPayload.Mismatch mismatch,
                              int y, int index, int mouseX, int mouseY) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        graphics.fill(x, y, right, y + ROW - 1,
                index == selected ? 0xFF2C3C50 : 0xFF2E2820);
        if (mouseX >= x && mouseX <= right && mouseY >= y && mouseY < y + ROW) {
            selected = index;
        }

        graphics.renderItem(mismatch.stack(), x + 2, y + 12);
        String head = mismatch.stack().getHoverName().getString() + " × "
                + mismatch.crafts() + " 次";
        graphics.drawString(font, font.plainSubstrByWidth(head, panelW - 30),
                x + 24, y + 3, 0xFFFFFF, false);
        graphics.drawString(font,
                font.plainSubstrByWidth("树里选的：" + names(mismatch.planned()), panelW - 30),
                x + 24, y + 15, 0x8FD8FF, false);
        graphics.drawString(font,
                font.plainSubstrByWidth("网络样板：" + names(mismatch.patterned()), panelW - 30),
                x + 24, y + 28, 0xFFAA66, false);
    }

    private static String names(List<ItemStack> stacks) {
        if (stacks.isEmpty()) return "—";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stacks.size(); i++) {
            if (i > 0) sb.append('、');
            sb.append(stacks.get(i).getHoverName().getString());
        }
        return sb.toString();
    }

    /** 服务端结果到达后原地刷新。 */
    public void onMatch(PatternMatchPayload payload) {
        data = payload;
        if (selected >= data.mismatches().size()) selected = -1;
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    private void copyText() {
        if (minecraft == null) return;
        StringBuilder sb = new StringBuilder("[配方 / 样板一致性] 检查 ").append(data.checked())
                .append(" 步，不一致 ").append(data.mismatches().size()).append(" 步\n");
        if (!data.networkFound()) sb.append("查不到 RS 网络\n");
        for (PatternMatchPayload.Mismatch mismatch : data.mismatches()) {
            sb.append("· ").append(mismatch.stack().getHoverName().getString())
                    .append(" × ").append(mismatch.crafts()).append(" 次\n");
            sb.append("  树里选的：").append(names(mismatch.planned())).append('\n');
            sb.append("  网络样板：").append(names(mismatch.patterned())).append('\n');
        }
        minecraft.keyboardHandler.setClipboard(sb.toString());
        status = "已复制检查结果";
        statusUntil = System.currentTimeMillis() + 2200;
    }

    private int maxScroll() {
        return Math.max(0, data.mismatches().size() * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= listTop && mouseY < listBottom) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW);
            if (index >= 0 && index < data.mismatches().size() && minecraft != null) {
                minecraft.setScreen(parent);
                if (parent instanceof CraftTreeScreen tree) {
                    tree.focusSearch(data.mismatches().get(index).stack().getHoverName().getString());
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
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            copyText();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_R) {
            if (parent instanceof CraftTreeScreen tree) {
                ClientTreeHook.requestPatternMatch(data.list(), tree.targetStack(),
                        tree.targetCount(), tree);
            } else {
                ClientTreeHook.requestPatternMatch(data.list(),
                        net.minecraft.world.item.ItemStack.EMPTY, 0, parent);
            }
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
