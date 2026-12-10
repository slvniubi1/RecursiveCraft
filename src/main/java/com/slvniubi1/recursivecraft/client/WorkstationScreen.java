package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.WorkstationActionPayload;
import com.slvniubi1.recursivecraft.network.WorkstationListPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/**
 * RS 终端绑定与远程网络选择界面。
 * 绑定记录只保存网络终端坐标；真正的网络解析和操作始终在服务端完成。
 */
public final class WorkstationScreen extends RcScreen {
    private static final int PANEL_WIDTH = 420;
    private static final int PANEL_HEIGHT = 370;
    private static final int PAGE_SIZE = 6;

    private static WorkstationScreen active;
    private final Screen parent;
    private List<WorkstationListPayload.Entry> entries = List.of();
    private String selected = "";
    private int top;
    private int left;
    private int scroll;
    private EditBox nameInput;
    private String pendingName = "";

    private WorkstationScreen(Screen parent) {
        super(Component.literal("Recursive Craft · 远程终端"));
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
        active.scroll = Math.min(active.scroll, Math.max(0, active.entries.size() - PAGE_SIZE));
        active.rebuildStationWidgets();
    }

    @Override
    protected void init() {
        left = (width - PANEL_WIDTH) / 2;
        top = (height - PANEL_HEIGHT) / 2;
        rebuildStationWidgets();
    }

    private void rebuildStationWidgets() {
        clearWidgets();
        int visible = Math.min(PAGE_SIZE, Math.max(0, entries.size() - scroll));
        for (int i = 0; i < visible; i++) {
            WorkstationListPayload.Entry entry = entries.get(scroll + i);
            int y = top + 72 + i * 34;
            String name = entry.name();
            addRenderableWidget(Button.builder(Component.literal("远程使用"), b ->
                    PacketDistributor.sendToServer(new WorkstationActionPayload("use", name)))
                    .bounds(left + 258, y + 3, 76, 22).build());
            addRenderableWidget(Button.builder(Component.literal("解绑"), b ->
                    PacketDistributor.sendToServer(new WorkstationActionPayload("remove", name)))
                    .bounds(left + 338, y + 3, 68, 22).build());
        }

        nameInput = new EditBox(font, left + 12, top + 294, 224, 22,
                Component.literal("终端名称"));
        nameInput.setMaxLength(24);
        nameInput.setValue(pendingName);
        nameInput.setHint(Component.literal("例如：主基地终端"));
        nameInput.setResponder(value -> pendingName = value);
        addRenderableWidget(nameInput);

        addRenderableWidget(Button.builder(Component.literal("绑定准星终端"), b -> {
            String name = nameInput.getValue().trim();
            if (!name.isEmpty()) {
                PacketDistributor.sendToServer(new WorkstationActionPayload("bind", name));
            }
        }).bounds(left + 242, top + 294, 164, 22).build());

        addRenderableWidget(Button.builder(Component.literal("刷新列表"), b ->
                PacketDistributor.sendToServer(new WorkstationActionPayload("list", "")))
                .bounds(left + 12, top + 338, 92, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + 326, top + 338, 80, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(left - 1, top - 1, left + PANEL_WIDTH + 1, top + PANEL_HEIGHT + 1, 0xFF080808);
        g.fill(left, top, left + PANEL_WIDTH, top + PANEL_HEIGHT, 0xF0181D22);
        g.fill(left, top, left + PANEL_WIDTH, top + 2, 0xFF55B8E8);

        g.drawCenteredString(font, "Recursive Craft · 远程终端", width / 2, top + 12, 0xFFFFFFFF);
        g.drawString(font, "绑定 RS 网络终端后，可从任意已连接的 RS 网格远程使用",
                left + 12, top + 34, 0xFFB7C8D4, false);
        g.drawString(font, "已绑定 " + entries.size() + " / 8",
                left + 12, top + 52, 0xFF80D8FF, false);
        g.drawString(font, "终端 / 网络位置", left + 16, top + 62, 0xFF8EA6B5, false);

        if (entries.isEmpty()) {
            g.fill(left + 10, top + 76, left + PANEL_WIDTH - 10, top + 276, 0xFF20272D);
            g.drawCenteredString(font, "尚未绑定远程终端", width / 2, top + 143, 0xFFE0E8EE);
            g.drawCenteredString(font, "先关闭此界面，将准星对准已连接网络的 RS 终端",
                    width / 2, top + 164, 0xFF9FB2BF);
            g.drawCenteredString(font, "重新打开后输入名称并点击「绑定准星终端」",
                    width / 2, top + 181, 0xFF9FB2BF);
        } else {
            for (int i = 0; i < Math.min(PAGE_SIZE, entries.size() - scroll); i++) {
                WorkstationListPayload.Entry entry = entries.get(scroll + i);
                int y = top + 72 + i * 34;
                boolean current = entry.name().equalsIgnoreCase(selected);
                g.fill(left + 10, y, left + PANEL_WIDTH - 10, y + 30,
                        current ? 0xFF1D493D : 0xFF252D33);
                g.fill(left + 10, y, left + 13, y + 30,
                        current ? 0xFF69E0A6 : 0xFF52616B);
                g.drawString(font, (current ? "● " : "○ ") + entry.name(),
                        left + 20, y + 3, current ? 0xFF83F0B8 : 0xFFE5EDF2, false);
                g.drawString(font, entry.dimension() + "  " + entry.x() + ", "
                                + entry.y() + ", " + entry.z(),
                        left + 20, y + 16, 0xFF9BAAB4, false);
            }
        }

        g.drawString(font, "远程终端绑定", left + 12, top + 281, 0xFF80D8FF, false);
        g.drawString(font, "准星指向目标 RS 终端后再绑定；远程操作不会强制加载区块。",
                left + 12, top + 320, 0xFF9BAAB4, false);
        g.drawString(font, "列表 " + (entries.isEmpty() ? 0 : scroll + 1) + "-"
                        + Math.min(entries.size(), scroll + PAGE_SIZE) + " / " + entries.size()
                        + "（滚轮翻页）",
                left + 116, top + 344, 0xFF9BAAB4, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (mouseX < left || mouseX > left + PANEL_WIDTH
                || mouseY < top + 68 || mouseY > top + 278) {
            return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
        }
        int max = Math.max(0, entries.size() - PAGE_SIZE);
        int next = Math.max(0, Math.min(max, scroll + (deltaY < 0 ? 1 : -1)));
        if (next != scroll) {
            scroll = next;
            rebuildStationWidgets();
        }
        return true;
    }

    @Override
    public void onClose() {
        active = null;
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() { return false; }
}
