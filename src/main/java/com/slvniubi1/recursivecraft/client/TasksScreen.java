package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.TaskActionPayload;
import com.slvniubi1.recursivecraft.network.TasksPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * RS 自动合成任务面板（0.18）。
 *
 * <p>把 {@code /rccraft tasks} 与 {@code /rccraft cancel} 搬进界面：从 RS 网格侧按钮
 * 或合成树的 T 快捷键打开，看当前网络的任务进度、状态，一键取消全部。</p>
 *
 * <p>每 2 秒自动向服务端请求一次最新列表；进度由 RS 自己推进，这里只读。</p>
 */
public final class TasksScreen extends RcScreen {

    private static final int MAX_WIDTH = 450;
    private static final int MAX_HEIGHT = 300;
    private static final int ROW = 32;
    private static final int HEADER = 44;
    private static final int FOOTER = 24;
    private static final int PAD = 10;
    private static final long REFRESH_MS = 2000L;

    private final Screen parent;
    private List<TasksPayload.TaskEntry> tasks = new ArrayList<>();
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private boolean autoRefresh = true;
    private long nextRefresh;
    private String status = "";
    private long statusUntil;

    public TasksScreen(TasksPayload payload, Screen parent) {
        super(Component.literal("自动合成任务"));
        this.parent = parent;
        onTasks(payload);
        nextRefresh = System.currentTimeMillis() + REFRESH_MS;
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(160, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + HEADER;
        listBottom = top + panelH - FOOTER;

        Button cancel = Button.builder(Component.literal("取消全部"), b -> cancelAll())
                .bounds(left + panelW - PAD - 48, top + 23, 46, 15)
                .tooltip(Tooltip.create(Component.literal("取消当前 RS 网络里的全部自动合成任务")))
                .build();
        addRenderableWidget(cancel);

        Button refresh = Button.builder(Component.literal("刷新"), b -> refresh())
                .bounds(left + panelW - PAD - 84, top + 23, 32, 15)
                .tooltip(Tooltip.create(Component.literal("立即向服务端请求最新任务列表")))
                .build();
        addRenderableWidget(refresh);

        Button toggle = Button.builder(Component.literal(autoRefresh ? "自动✓" : "手动"), b -> {
                    autoRefresh = !autoRefresh;
                    b.setMessage(Component.literal(autoRefresh ? "自动✓" : "手动"));
                })
                .bounds(left + panelW - PAD - 126, top + 23, 38, 15)
                .tooltip(Tooltip.create(Component.literal("每 2 秒自动刷新一次进度")))
                .build();
        addRenderableWidget(toggle);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        if (autoRefresh && System.currentTimeMillis() >= nextRefresh) {
            refresh();
        }

        graphics.drawString(font, "自动合成任务 · " + tasks.size() + " 个",
                left + PAD, top + 6, 0xFFFFFF, false);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "任务属于当前网格所在的 RS 网络，聚合库存不会改变提交目标";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 140),
                left + PAD, top + 25, statusUntil > System.currentTimeMillis()
                        ? 0x55FF55 : 0x9E9E9E, false);

        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        if (tasks.isEmpty()) {
            graphics.drawString(font, "当前网络没有正在进行的自动合成任务",
                    left + PAD, listTop + 10, 0x9E9E9E, false);
            graphics.drawString(font, "在合成树里点「提交 RS 自动合成」后，进度会显示在这里",
                    left + PAD, listTop + 24, 0x7F7F7F, false);
        }
        int y = listTop + 2 - scroll;
        for (TasksPayload.TaskEntry task : tasks) {
            if (y + ROW > listTop && y < listBottom) {
                drawTask(graphics, task, y);
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        graphics.drawString(font, "Esc 返回 · R 强制刷新 · 每 2 秒自动更新",
                left + PAD, listBottom + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawTask(GuiGraphics graphics, TasksPayload.TaskEntry task, int y) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        graphics.fill(x, y, right, y + ROW - 1, 0xFF242424);

        graphics.drawString(font,
                font.plainSubstrByWidth(task.label(), panelW - 110),
                x + 4, y + 4, 0xFFFFFF, false);
        String meta = "×" + task.amount() + " · " + task.state();
        graphics.drawString(font, meta, right - font.width(meta) - 4, y + 4,
                stateColor(task.state()), false);

        int barX = x + 4;
        int barY = y + 17;
        int barW = right - x - 50;
        graphics.fill(barX, barY, barX + barW, barY + 8, 0xFF111111);
        graphics.fill(barX, barY,
                barX + Math.max(0, barW * task.percent() / 100), barY + 8, 0xFF55CC55);
        String percent = task.percent() + "%";
        graphics.drawString(font, percent, right - font.width(percent) - 4, barY - 1,
                0xDDDDDD, false);
    }

    private static int stateColor(String state) {
        if (state == null) return 0xAAAAAA;
        String s = state.toUpperCase(java.util.Locale.ROOT);
        if (s.contains("CANCEL") || s.contains("FAILED") || s.contains("ERROR")) return 0xFF5555;
        if (s.contains("READY") || s.contains("RUNNING") || s.contains("PROCESSING")) return 0x55FF55;
        return 0xFFFF55;
    }

    /** 服务端列表到达后原地刷新；自动刷新时不重开界面。 */
    public void onTasks(TasksPayload payload) {
        tasks = payload == null || payload.tasks() == null
                ? List.of() : new ArrayList<>(payload.tasks());
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    private void refresh() {
        nextRefresh = System.currentTimeMillis() + REFRESH_MS;
        PacketDistributor.sendToServer(TaskActionPayload.refresh());
    }

    private void cancelAll() {
        if (tasks.isEmpty()) {
            status = "当前没有任务可取消";
            statusUntil = System.currentTimeMillis() + 2200;
            return;
        }
        PacketDistributor.sendToServer(TaskActionPayload.cancelAll());
        nextRefresh = System.currentTimeMillis() + REFRESH_MS;
        status = "已提交取消请求";
        statusUntil = System.currentTimeMillis() + 2200;
    }

    private int maxScroll() {
        return Math.max(0, tasks.size() * ROW - (listBottom - listTop));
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
        return switch (keyCode) {
            case GLFW.GLFW_KEY_DOWN -> { scroll = Mth.clamp(scroll + ROW, 0, maxScroll()); yield true; }
            case GLFW.GLFW_KEY_UP -> { scroll = Mth.clamp(scroll - ROW, 0, maxScroll()); yield true; }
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
