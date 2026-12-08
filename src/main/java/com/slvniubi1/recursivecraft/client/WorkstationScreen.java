package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.WorkstationActionPayload;
import com.slvniubi1.recursivecraft.network.WorkstationListPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/** RS 网格内的已绑定工作站管理界面。 */
public final class WorkstationScreen extends Screen {
    private static WorkstationScreen active;
    private final Screen parent;
    private List<WorkstationListPayload.Entry> entries = List.of();
    private String selected = "";
    private int top;
    private int left;
    private EditBox nameInput;

    private WorkstationScreen(Screen parent) {
        super(Component.literal("Recursive Craft · 工作站"));
        this.parent = parent;
    }

    public static void open(Screen parent) {
        WorkstationScreen screen = new WorkstationScreen(parent);
        active = screen;
        Minecraft.getInstance().setScreen(screen);
        PacketDistributor.sendToServer(new WorkstationActionPayload("list", ""));
    }

    public static void update(WorkstationListPayload payload) {
        if (active == null || Minecraft.getInstance().screen != active) return;
        active.entries = payload.entries();
        active.selected = payload.selected();
        active.rebuildStationWidgets();
    }

    @Override
    protected void init() {
        left = (width - 310) / 2;
        top = (height - 360) / 2;
        rebuildStationWidgets();
    }

    private void rebuildStationWidgets() {
        clearWidgets();
        int y = top + 52;
        for (WorkstationListPayload.Entry entry : entries) {
            final String name = entry.name();
            addRenderableWidget(Button.builder(Component.literal("切换"), b ->
                    PacketDistributor.sendToServer(new WorkstationActionPayload("use", name)))
                    .bounds(left + 190, y, 52, 20).build());
            addRenderableWidget(Button.builder(Component.literal("移除"), b ->
                    PacketDistributor.sendToServer(new WorkstationActionPayload("remove", name)))
                    .bounds(left + 246, y, 52, 20).build());
            y += 28;
        }
        nameInput = new EditBox(font, left + 8, top + 286, 170, 20, Component.literal("工作站名称"));
        nameInput.setMaxLength(24);
        addRenderableWidget(nameInput);
        addRenderableWidget(Button.builder(Component.literal("绑定准星目标"), b -> {
            String name = nameInput.getValue().trim();
            if (!name.isEmpty()) PacketDistributor.sendToServer(new WorkstationActionPayload("bind", name));
        }).bounds(left + 184, top + 286, 118, 20).build());
        addRenderableWidget(Button.builder(Component.literal("刷新"), b ->
                PacketDistributor.sendToServer(new WorkstationActionPayload("list", "")))
                .bounds(left + 8, top + 330, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + 232, top + 330, 70, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(left - 1, top - 1, left + 311, top + 361, 0xFF080808);
        g.fill(left, top, left + 310, top + 360, 0xF01B1B1B);
        g.drawCenteredString(font, "Recursive Craft · 工作站管理", width / 2, top + 10, 0xFFFFFF);
        g.drawString(font, "已绑定 " + entries.size() + " / 8（绿色为当前工作站）",
                left + 10, top + 30, 0xA0A0A0, false);
        if (entries.isEmpty()) {
            g.drawCenteredString(font, "暂无绑定工作站", width / 2, top + 82, 0xB0B0B0);
            g.drawCenteredString(font, "准星对准 RS 网络方块后使用命令绑定：", width / 2, top + 101, 0x909090);
            g.drawCenteredString(font, "也可在下方输入名称后绑定准星目标", width / 2, top + 116, 0x55CCFF);
        } else {
            int y = top + 58;
            for (WorkstationListPayload.Entry entry : entries) {
                boolean current = entry.name().equals(selected);
                g.fill(left + 8, y - 4, left + 184, y + 20, current ? 0xFF244638 : 0xFF292929);
                g.drawString(font, (current ? "▶ " : "") + entry.name(), left + 14, y, current ? 0x77FFAA : 0xFFFFFF, false);
                g.drawString(font, entry.dimension() + "  " + entry.x() + "," + entry.y() + "," + entry.z(),
                        left + 14, y + 11, 0x909090, false);
                y += 28;
            }
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        active = null;
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() { return false; }
}
