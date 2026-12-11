package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.MachineTaskActionPayload;
import com.slvniubi1.recursivecraft.network.MachineTasksPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Locale;

/**
 * 机器任务控制中心（0.32）：独立于 RS 自动合成任务的机器执行队列。
 *
 * <p>只读取有界的任务快照；取消操作仍由服务端任务管理器校验归属和状态。</p>
 */
public final class MachineTasksScreen extends RcScreen {

    private static final int MAX_WIDTH = 520;
    private static final int MAX_HEIGHT = 330;
    private static final int PAD = 12;
    private static final int ROW = 44;
    private static final int VISIBLE = 5;

    private static MachineTasksScreen active;

    private final Screen parent;
    private List<MachineTasksPayload.Entry> tasks = List.of();
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int scroll;
    private int ticksSinceRefresh;
    private int ticksAwaitingReply;
    private boolean awaitingUpdate;
    private Button refreshButton;

    private MachineTasksScreen(Screen parent) {
        super(Component.literal("机器任务"));
        this.parent = parent;
    }

    public static void open(Screen parent) {
        active = new MachineTasksScreen(parent);
        Minecraft.getInstance().setScreen(active);
        active.requestRefresh();
    }

    public static void update(MachineTasksPayload payload) {
        if (active == null || Minecraft.getInstance().screen != active) return;
        active.tasks = payload == null ? List.of() : payload.tasks();
        active.awaitingUpdate = false;
        active.ticksAwaitingReply = 0;
        active.ticksSinceRefresh = 0;
        active.rebuild();
    }

    @Override
    protected void init() {
        panelW = Math.max(300, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(210, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 60;
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        int max = Math.max(0, tasks.size() - VISIBLE);
        scroll = Math.max(0, Math.min(scroll, max));
        int count = Math.min(VISIBLE, Math.max(0, tasks.size() - scroll));
        for (int i = 0; i < count; i++) {
            MachineTasksPayload.Entry task = tasks.get(scroll + i);
            int y = listTop + i * ROW;
            if (!terminal(task.state())) {
                addRenderableWidget(Button.builder(Component.literal("取消"), b -> cancel(task.id()))
                        .bounds(left + panelW - PAD - 48, y + 7, 44, 18)
                        .build());
            }
        }
        refreshButton = Button.builder(Component.literal(awaitingUpdate ? "同步中…" : "刷新"), b -> refresh())
                .bounds(left + PAD, top + panelH - 28, 64, 20).build();
        refreshButton.active = !awaitingUpdate;
        addRenderableWidget(refreshButton);
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + panelW - PAD - 64, top + panelH - 28, 64, 20).build());
    }

    private int countState(String... states) {
        int count = 0;
        for (MachineTasksPayload.Entry task : tasks) {
            for (String state : states) {
                if (state.equalsIgnoreCase(task.state())) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    private static String stateLabel(String state) {
        if (state == null) return "未知";
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "RUNNING" -> "运行中";
            case "PREPARING" -> "准备中";
            case "QUEUED" -> "排队中";
            case "COMPLETED" -> "已完成";
            case "FAILED" -> "失败";
            case "CANCELLED" -> "已取消";
            default -> state;
        };
    }

    private void requestRefresh() {
        if (awaitingUpdate) return;
        awaitingUpdate = true;
        ticksAwaitingReply = 0;
        ticksSinceRefresh = 0;
        if (refreshButton != null) {
            refreshButton.active = false;
            refreshButton.setMessage(Component.literal("同步中…"));
        }
        PacketDistributor.sendToServer(MachineTaskActionPayload.refresh());
    }

    private void refresh() {
        requestRefresh();
    }

    private void cancel(java.util.UUID id) {
        if (awaitingUpdate) return;
        awaitingUpdate = true;
        ticksAwaitingReply = 0;
        ticksSinceRefresh = 0;
        if (refreshButton != null) {
            refreshButton.active = false;
            refreshButton.setMessage(Component.literal("同步中…"));
        }
        PacketDistributor.sendToServer(MachineTaskActionPayload.cancel(id));
    }

    @Override
    public void tick() {
        super.tick();
        if (awaitingUpdate) {
            ticksAwaitingReply++;
            // 超时后恢复手动刷新，避免网络异常时界面永久锁定。
            if (ticksAwaitingReply >= 100) {
                awaitingUpdate = false;
                ticksAwaitingReply = 0;
                if (refreshButton != null) {
                    refreshButton.active = true;
                    refreshButton.setMessage(Component.literal("重试刷新"));
                }
            }
            return;
        }
        if (++ticksSinceRefresh >= 40) {
            requestRefresh();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF05080B);
        g.fill(left, top, left + panelW, top + panelH, 0xFF141B23);
        g.fill(left, top, left + panelW, top + 42, 0xFF202C37);
        g.fill(left, top, left + panelW, top + 3, 0xFF62D5B2);
        g.fill(left + 1, top + 42, left + panelW - 1, top + 43, 0xFF3C5360);

        g.drawString(font, "RECURSIVE CRAFT", left + PAD, top + 7, 0xFF7EDFC2, true);
        g.drawString(font, "机器任务", left + PAD, top + 19, 0xFFFFFFFF, true);
        int running = countState("RUNNING", "PREPARING");
        int queued = countState("QUEUED");
        int completed = countState("COMPLETED");
        int failed = countState("FAILED");
        int cancelled = countState("CANCELLED");
        g.drawString(font, "共 " + tasks.size() + " 项  ·  运行 " + running
                        + "  ·  排队 " + queued + "  ·  完成 " + completed
                        + "  ·  失败 " + failed + "  ·  取消 " + cancelled,
                left + PAD, top + 34, 0xFFB8C7D2, true);
        String sync = awaitingUpdate ? "正在同步…" : "每 2 秒自动刷新";
        g.drawString(font, sync, left + panelW - PAD - font.width(sync),
                top + 9, awaitingUpdate ? 0xFFFFDD55 : 0xFF8A96A3, true);
        int chipX = left + PAD;
        String[] chipLabels = {"运行 " + running, "排队 " + queued,
                "完成 " + completed, "失败 " + failed, "取消 " + cancelled};
        int[] chipColors = {0xFF55DDFF, 0xFFFFDD55, 0xFF77DD77, 0xFFFF7777, 0xFF999999};
        for (int i = 0; i < chipLabels.length; i++) {
            int chipW = font.width(chipLabels[i]) + 12;
            g.fill(chipX, top + 46, chipX + chipW, top + 57, 0xFF26333E);
            g.fill(chipX, top + 46, chipX + 2, top + 57, chipColors[i]);
            g.drawString(font, chipLabels[i], chipX + 6, top + 48, 0xFFE1EAF0, false);
            chipX += chipW + 6;
        }

        if (tasks.isEmpty()) {
            g.fill(left + PAD, listTop, left + panelW - PAD, listTop + 48, 0xFF1B2832);
            g.fill(left + PAD, listTop, left + PAD + 3, listTop + 48, 0xFF62D5B2);
            g.drawString(font, "任务队列为空", left + PAD + 12, listTop + 8, 0xFFE6F0F5, true);
            g.drawString(font, "先在配方规划中选择机器工序，再提交执行。",
                    left + PAD + 12, listTop + 23, 0xFF9EADB8, false);
            g.drawString(font, "提交后可在此查看进度、状态与失败原因。",
                    left + PAD + 12, listTop + 35, 0xFF7F8D99, false);
        }

        int count = Math.min(VISIBLE, Math.max(0, tasks.size() - scroll));
        for (int i = 0; i < count; i++) {
            MachineTasksPayload.Entry task = tasks.get(scroll + i);
            int y = listTop + i * ROW;
            int color = stateColor(task.state());
            boolean hovered = mouseX >= left + PAD && mouseX <= left + panelW - PAD
                    && mouseY >= y && mouseY <= y + ROW - 3;
            g.fill(left + PAD, y, left + panelW - PAD, y + ROW - 3,
                    hovered ? 0xFF293541 : 0xFF1D2731);
            g.fill(left + PAD, y, left + PAD + 3, y + ROW - 3, color);

            String machine = shortId(task.blockId());
            String recipe = shortId(task.recipeId());
            String state = task.state();
            int textX = left + PAD + 9;
            int barW = Math.max(54, Math.min(104, panelW / 4));
            int barX = left + panelW - PAD - barW - 8;
            int detailWidth = Math.max(48, barX - textX - 8);
            String heading = machine + "  →  " + recipe;
            g.drawString(font, font.plainSubstrByWidth(heading, detailWidth),
                    textX, y + 4, 0xFFFFFFFF, true);
            String progress = stateLabel(state) + "  " + task.completedCrafts() + "/" + task.totalCrafts()
                    + "  (" + percent(task) + "%)";
            g.drawString(font, font.plainSubstrByWidth(progress, detailWidth),
                    textX, y + 16, color, true);
            String coords = task.dimension() + " " + task.x() + "," + task.y() + "," + task.z();
            g.drawString(font, font.plainSubstrByWidth(coords, detailWidth),
                    textX, y + 26, 0xFF8A96A3, true);
            if ("FAILED".equalsIgnoreCase(state) || "CANCELLED".equalsIgnoreCase(state)) {
                String reason = task.message().isBlank()
                        ? ("FAILED".equalsIgnoreCase(state) ? "任务失败，未提供原因" : "任务已取消")
                        : task.message();
                g.drawString(font, font.plainSubstrByWidth(reason, detailWidth),
                        textX, y + 35, 0xFFB9A5A5, false);
            }
            g.fill(barX, y + 27, barX + barW, y + 31, 0xFF0C0F13);
            g.fill(barX, y + 27, barX + (int) (barW * percent(task) / 100.0), y + 31, color);
            if (hovered && !task.message().isEmpty()) {
                g.renderTooltip(font, Component.literal(task.message()), mouseX, mouseY);
            }
        }

        if (tasks.size() > VISIBLE) {
            g.drawString(font, "滚动 " + (scroll + 1) + "-" + (scroll + count) + " / " + tasks.size(),
                    left + panelW / 2 - 35, top + panelH - 22, 0xFF909090, true);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private static int percent(MachineTasksPayload.Entry task) {
        if (task.totalCrafts() <= 0) return 0;
        if (task.completedCrafts() <= 0) return 0;
        double ratio = (double) task.completedCrafts() / (double) task.totalCrafts();
        return (int) Math.max(0, Math.min(100, Math.floor(ratio * 100.0)));
    }

    private static boolean terminal(String state) {
        return "COMPLETED".equals(state) || "FAILED".equals(state) || "CANCELLED".equals(state);
    }

    private static int stateColor(String state) {
        if (state == null) return 0xFFB8C2CC;
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "RUNNING" -> 0xFF55FF88;
            case "PREPARING" -> 0xFF55DDFF;
            case "QUEUED" -> 0xFFFFDD55;
            case "COMPLETED" -> 0xFF77DD77;
            case "FAILED" -> 0xFFFF6666;
            case "CANCELLED" -> 0xFF999999;
            default -> 0xFFB8C2CC;
        };
    }

    private static String shortId(String id) {
        if (id == null) return "?";
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (tasks.size() <= VISIBLE || deltaY == 0) return false;
        int next = Math.max(0, Math.min(tasks.size() - VISIBLE,
                scroll + (deltaY < 0 ? 1 : -1)));
        if (next == scroll) return false;
        scroll = next;
        rebuild();
        return true;
    }

    @Override
    public void onClose() {
        active = null;
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
