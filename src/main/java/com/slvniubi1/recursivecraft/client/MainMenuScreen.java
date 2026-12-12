package com.slvniubi1.recursivecraft.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * RS 网格侧边「统一入口」点开的小菜单（0.26）。
 *
 * <p>入口列表由调用方给出（0.32 起为 7 项：合成树、合成清单、自动合成任务、
 * 远程终端、模组机器管理、机器任务、帮助）。菜单是纯客户端界面，点某一项后关掉菜单，
 * 执行对应动作。</p>
 */
public final class MainMenuScreen extends RcScreen {

    private static final int WIDTH = 176;
    private static final int ROW = 30;
    private static final int PAD = 8;

    /** 菜单项：显示名、图标、快捷键提示、点击动作 */
    public record Item(String name, ItemStack icon, String key, Runnable action) {}

    private final Screen parent;
    private final List<Item> items;
    private int left;
    private int top;
    private int selected = -1;

    public MainMenuScreen(Screen parent, List<Item> items) {
        super(Component.literal("Recursive Craft"));
        this.parent = parent;
        this.items = items;
    }

    @Override
    protected void init() {
        left = (width - WIDTH) / 2;
        top = (height - items.size() * ROW - 22) / 2;
        selected = -1;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        int bottom = top + items.size() * ROW + 12;
        graphics.fill(left - 1, top - 1, left + WIDTH + 1, bottom + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + WIDTH, bottom, 0xF01C1C1C);

        selected = -1;
        int y = top + 6;
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            boolean over = mouseX >= left + PAD && mouseX <= left + WIDTH - PAD
                    && mouseY >= y && mouseY < y + ROW - 2;
            graphics.fill(left + PAD, y, left + WIDTH - PAD, y + ROW - 2,
                    over ? 0xFF3C4C5C : 0xFF282828);
            if (over) {
                selected = i;
                // 左侧强调条，鼠标在哪一行一眼能看出来
                graphics.fill(left + PAD, y, left + PAD + 2, y + ROW - 2, 0xFFFFC94A);
            }
            graphics.renderItem(item.icon(), left + PAD + 4, y + 6);
            graphics.drawString(font, item.name(), left + PAD + 26, y + 6, 0xFFFFFF, false);
            graphics.drawString(font, item.key(), left + WIDTH - PAD - font.width(item.key()) - 5,
                    y + 6, 0x7F7F7F, false);
            y += ROW;
        }

        graphics.drawString(font, "Esc / H 关闭", left + PAD, bottom - 14, 0x7F7F7F, false);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void choose(int index) {
        if (index < 0 || index >= items.size()) return;
        if (minecraft != null) minecraft.setScreen(parent);
        items.get(index).action().run();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int index = (int) ((mouseY - top - 6) / ROW);
            if (index >= 0 && index < items.size()
                    && mouseX >= left + PAD && mouseX <= left + WIDTH - PAD) {
                choose(index);
                return true;
            }
            if (mouseX < left || mouseX > left + WIDTH
                    || mouseY < top || mouseY > top + items.size() * ROW + 12) {
                onClose();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_H) {
            onClose();
            return true;
        }
        // 1-9 按位置选择；具体条目数由调用方决定（0.29 起是 5 项）
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_9) {
            int index = keyCode - GLFW.GLFW_KEY_1;
            if (index < items.size()) {
                choose(index);
                return true;
            }
        }
        return switch (keyCode) {
            case GLFW.GLFW_KEY_R -> { choose(0); yield true; }
            case GLFW.GLFW_KEY_T -> { choose(2); yield true; }
            default -> super.keyPressed(keyCode, scanCode, modifiers);
        };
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
