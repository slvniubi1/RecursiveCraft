package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.MachineStatusPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/** 只读机器状态页面。 */
public final class MachineStatusScreen extends RcScreen {
    private static MachineStatusScreen active;
    private final Screen parent;
    private final String machineName;
    private String heading = "正在读取机器状态…";
    private List<String> lines = List.of();
    private int scrollOffset;

    private MachineStatusScreen(Screen parent, String machineName) {
        super(Component.literal("Recursive Craft · 机器状态"));
        this.parent = parent;
        this.machineName = machineName;
    }

    public static void open(Screen parent, String machineName) {
        active = new MachineStatusScreen(parent, machineName);
        Minecraft.getInstance().setScreen(active);
        PacketDistributor.sendToServer(
                new com.slvniubi1.recursivecraft.network.MachineWorkstationActionPayload("inspect", machineName));
    }

    public static void update(MachineStatusPayload payload) {
        if (active == null || Minecraft.getInstance().screen != active
                || !active.machineName.equals(payload.machineName())) return;
        active.heading = payload.heading();
        active.lines = payload.lines();
        active.scrollOffset = 0;
    }

    @Override
    protected void init() {
        int left = (width - 360) / 2;
        int top = (height - 240) / 2;
        addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
                .bounds(left + 282, top + 208, 70, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        int left = (width - 360) / 2;
        int top = (height - 240) / 2;
        g.fill(left - 1, top - 1, left + 361, top + 241, 0xFF080808);
        g.fill(left, top, left + 360, top + 240, 0xF01B1B1B);
        g.drawCenteredString(font, "机器状态 · " + machineName, width / 2, top + 12, 0xFFFFFF);
        g.drawString(font, heading, left + 12, top + 38, 0x80DDB0, false);
        int visibleLines = 9;
        int maxOffset = Math.max(0, lines.size() - visibleLines);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxOffset));
        int y = top + 58;
        for (int i = scrollOffset; i < Math.min(lines.size(), scrollOffset + visibleLines); i++) {
            g.drawString(font, lines.get(i), left + 12, y, 0xE0E0E0, false);
            y += 14;
        }
        if (lines.size() > visibleLines) {
            g.drawString(font, "滚动查看 " + (scrollOffset + 1) + "-" +
                    Math.min(lines.size(), scrollOffset + visibleLines) + " / " + lines.size(),
                    left + 12, top + 196, 0xA0A0A0, false);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int left = (width - 360) / 2;
        int top = (height - 240) / 2;
        int visibleLines = 9;
        int maxOffset = Math.max(0, lines.size() - visibleLines);

        // 只在状态文本视口内响应滚轮，避免鼠标位于返回按钮或面板外时意外滚动。
        boolean insideTextViewport = mouseX >= left + 8 && mouseX <= left + 352
                && mouseY >= top + 54 && mouseY <= top + 188;
        if (!insideTextViewport || maxOffset == 0 || scrollY == 0) {
            return false;
        }

        int previousOffset = scrollOffset;
        scrollOffset = Math.max(0, Math.min(maxOffset,
                scrollOffset - (int) Math.signum(scrollY) * 3));
        return scrollOffset != previousOffset;
    }

    @Override public void onClose() {
        active = null;
        if (minecraft != null) minecraft.setScreen(parent);
    }
    @Override public boolean isPauseScreen() { return false; }
}
