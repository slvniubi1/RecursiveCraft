package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.MachineWorkstationActionPayload;
import com.slvniubi1.recursivecraft.network.MachineWorkstationListPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** 模组机器管理界面；与 RS 网络绑定界面完全分离。 */
public final class MachineWorkstationScreen extends RcScreen {
    private static MachineWorkstationScreen active;
    private final Screen parent;
    private List<MachineWorkstationListPayload.Entry> entries = List.of();
    private String selected = "";
    private int left, top, scroll;

    private MachineWorkstationScreen(Screen parent) {
        super(Component.literal("Recursive Craft · 模组机器"));
        this.parent = parent;
    }

    public static void open(Screen parent) {
        active = new MachineWorkstationScreen(parent);
        Minecraft.getInstance().setScreen(active);
        PacketDistributor.sendToServer(new MachineWorkstationActionPayload("list", ""));
    }

    public static void update(MachineWorkstationListPayload payload) {
        if (active == null || Minecraft.getInstance().screen != active) return;
        active.entries = payload.entries();
        active.selected = payload.selected();
        active.rebuild();
    }

    @Override
    protected void init() {
        left = (width - 360) / 2;
        top = (height - 300) / 2;
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        int visible = Math.min(8, Math.max(0, entries.size() - scroll));
        for (int i = 0; i < visible; i++) {
            var entry = entries.get(scroll + i);
            int y = top + 55 + i * 25;
            Button openButton = Button.builder(Component.literal("打开"), b ->
                    PacketDistributor.sendToServer(new MachineWorkstationActionPayload("open", entry.name())))
                    .bounds(left + 184, y, 42, 20).build();
            openButton.active = entry.remoteGui();
            addRenderableWidget(openButton);
            addRenderableWidget(Button.builder(Component.literal("状态"), b ->
                    MachineStatusScreen.open(this, entry.name()))
                    .bounds(left + 228, y, 42, 20).build());
            addRenderableWidget(Button.builder(Component.literal("选中"), b ->
                    PacketDistributor.sendToServer(new MachineWorkstationActionPayload("use", entry.name())))
                    .bounds(left + 272, y, 42, 20).build());
            addRenderableWidget(Button.builder(Component.literal("移除"), b ->
                    PacketDistributor.sendToServer(new MachineWorkstationActionPayload("remove", entry.name())))
                    .bounds(left + 316, y, 42, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("刷新"), b ->
                PacketDistributor.sendToServer(new MachineWorkstationActionPayload("list", "")))
                .bounds(left + 8, top + 268, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("机器任务"), b ->
                MachineTasksScreen.open(this))
                .bounds(left + 84, top + 268, 72, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + 282, top + 268, 70, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(left - 1, top - 1, left + 361, top + 301, 0xFF080808);
        g.fill(left, top, left + 360, top + 300, 0xF01B1B1B);
        g.drawCenteredString(font, "模组机器管理", width / 2, top + 10, 0xFFFFFF);
        g.drawString(font, "已绑定 " + entries.size() + " / 32    Shift + 右键机器可绑定",
                left + 10, top + 31, 0xA0A0A0, false);
        g.drawString(font, "机器（点击行选中 · Enter 打开/查看 · ↑↓ 切换 · F5 刷新）", left + 12, top + 47, 0x80DDB0, false);
        g.drawString(font, "只读：配方/状态    远程GUI：可打开    执行：可自动加工", left + 12, top + 265, 0x909090, false);
        for (int i = 0; i < Math.min(8, Math.max(0, entries.size() - scroll)); i++) {
            var entry = entries.get(scroll + i);
            int y = top + 55 + i * 25;
            boolean current = entry.name().equalsIgnoreCase(selected);
            g.fill(left + 8, y, left + 178, y + 21, current ? 0xFF244638 : 0xFF252525);
            g.drawString(font, (current ? "▶ " : "") + entry.name(),
                    left + 14, y + 2, current ? 0x77FFAA : 0xFFFFFF, false);
            String capabilities = (entry.recipeRead() ? "只读✓" : "只读—")
                    + "  " + (entry.remoteGui() ? "远程GUI✓" : "远程GUI—")
                    + "  " + (entry.execution() ? "执行✓" : "执行—");
            g.drawString(font, capabilities, left + 14, y + 12,
                    entry.execution() ? 0x80DDB0 : 0x909090, false);
        }
        g.drawString(font, "滚动 " + (entries.isEmpty() ? 0 : scroll + 1) + "-"
                        + Math.min(entries.size(), scroll + 8) + " / " + entries.size(),
                left + 100, top + 274, 0xA0A0A0, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        int max = Math.max(0, entries.size() - 8);
        int next = Math.max(0, Math.min(max, scroll + (deltaY < 0 ? 1 : -1)));
        if (next != scroll) {
            scroll = next;
            rebuild();
        }
        return true;
    }

    private int selectedIndex() {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).name().equalsIgnoreCase(selected)) return i;
        }
        return -1;
    }

    private void selectEntry(int index) {
        if (index < 0 || index >= entries.size()) return;
        selected = entries.get(index).name();
        if (index < scroll) scroll = index;
        if (index >= scroll + 8) scroll = index - 7;
        rebuild();
        PacketDistributor.sendToServer(new MachineWorkstationActionPayload("use", selected));
    }

    private void openSelected() {
        int index = selectedIndex();
        if (index < 0) return;
        var entry = entries.get(index);
        if (entry.remoteGui()) {
            PacketDistributor.sendToServer(new MachineWorkstationActionPayload("open", entry.name()));
        } else {
            MachineStatusScreen.open(this, entry.name());
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= left + 8 && mouseX <= left + 178) {
            int row = (int) ((mouseY - top - 55) / 25);
            int index = scroll + row;
            if (row >= 0 && row < 8 && index < entries.size()
                    && mouseY >= top + 55 && mouseY < top + 55 + 8 * 25) {
                selectEntry(index);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_F5) {
            PacketDistributor.sendToServer(new MachineWorkstationActionPayload("list", ""));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            openSelected();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP || keyCode == GLFW.GLFW_KEY_DOWN) {
            if (entries.isEmpty()) return true;
            int current = selectedIndex();
            int next = current < 0 ? 0 : Math.max(0, Math.min(entries.size() - 1,
                    current + (keyCode == GLFW.GLFW_KEY_DOWN ? 1 : -1)));
            selectEntry(next);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        active = null;
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() { return false; }
}
