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
import java.util.UUID;

/** 三栏式机器运行监控；仅展示服务端快照中真实存在的数据。 */
public final class MachineTasksScreen extends RcScreen {
    private static final int MAX_WIDTH = 900;
    private static final int MAX_HEIGHT = 520;
    private static final int PAD = 12;
    private static final int ROW = 48;
    private static final int VISIBLE = 7;

    private static MachineTasksScreen active;
    private final Screen parent;
    private List<MachineTasksPayload.Entry> tasks = List.of();
    private UUID selectedId;
    private int panelW, panelH, left, top, listTop, scroll;
    private int ticksSinceRefresh, ticksAwaitingReply;
    private boolean awaitingUpdate, activeOnly;
    private Button refreshButton;
    private Button cancelButton;
    private List<PrerequisiteHit> prerequisiteHits = List.of();

    private record PrerequisiteHit(UUID taskId, int left, int top, int right, int bottom) {}

    private MachineTasksScreen(Screen parent) {
        super(Component.literal("Recursive Craft · 运行监控"));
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
        if (active.selectedId == null || active.findSelected() == null) {
            active.selectedId = active.tasks.isEmpty() ? null : active.tasks.get(0).id();
        }
        active.awaitingUpdate = false;
        active.ticksAwaitingReply = 0;
        active.ticksSinceRefresh = 0;
        active.rebuild();
    }

    @Override
    protected void init() {
        panelW = Math.max(320, Math.min(MAX_WIDTH, width - 16));
        panelH = Math.max(240, Math.min(MAX_HEIGHT, height - 16));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 82;
        rebuild();
    }

    private MachineTasksPayload.Entry findSelected() {
        if (selectedId == null) return null;
        for (var task : tasks) if (selectedId.equals(task.id())) return task;
        return null;
    }

    private List<MachineTasksPayload.Entry> visibleTasks() {
        return activeOnly ? tasks.stream().filter(t -> !terminal(t.state())).toList() : tasks;
    }

    private void rebuild() {
        clearWidgets();
        List<MachineTasksPayload.Entry> visible = visibleTasks();
        int max = Math.max(0, visible.size() - VISIBLE);
        scroll = Math.max(0, Math.min(scroll, max));
        int count = Math.min(VISIBLE, Math.max(0, visible.size() - scroll));
        int sideW = Math.max(116, Math.min(178, panelW / 5));
        int rightW = Math.max(150, Math.min(250, panelW / 3));
        int footerY = top + panelH - 34;

        // 顶部导航：当前监控页与机器管理页。
        addRenderableWidget(Button.builder(Component.literal("绑定机器"), b ->
                MachineWorkstationScreen.open(this))
                .bounds(left + panelW / 2 + 50, top + 12, 96, 22).build());
        addRenderableWidget(Button.builder(Component.literal("×"), b -> onClose())
                .bounds(left + panelW - 34, top + 10, 22, 22).build());

        addRenderableWidget(Button.builder(Component.literal(activeOnly ? "全部任务" : "仅活动"), b -> {
            activeOnly = !activeOnly;
            scroll = 0;
            rebuild();
        }).bounds(left + panelW - rightW - 8, top + 66, rightW, 20).build());

        cancelButton = Button.builder(Component.literal("取消选中"), b -> {
            var task = findSelected();
            if (task != null && !terminal(task.state())) cancel(task.id());
        }).bounds(left + PAD, footerY, 104, 22).build();
        var selected = findSelected();
        cancelButton.active = selected != null && !terminal(selected.state()) && !awaitingUpdate;
        addRenderableWidget(cancelButton);

        Button recoveryButton = Button.builder(Component.literal("标记已核对"), b -> {
            var task = findSelected();
            if (task != null && "RECOVERY_REQUIRED".equals(task.recoveryStatus())) acknowledgeRecovery(task.id());
        }).bounds(left + PAD + 184, footerY, 92, 22).build();
        recoveryButton.active = selected != null && !selected.recoveryItems().isEmpty()
                && "RECOVERY_REQUIRED".equals(selected.recoveryStatus()) && !awaitingUpdate;
        addRenderableWidget(recoveryButton);

        refreshButton = Button.builder(Component.literal(awaitingUpdate ? "同步中…" : "刷新"), b -> requestRefresh())
                .bounds(left + PAD + 110, footerY, 68, 22).build();
        refreshButton.active = !awaitingUpdate;
        addRenderableWidget(refreshButton);
        addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
                .bounds(left + panelW - PAD - 76, footerY, 76, 22).build());

    }

    private int countState(String... states) {
        int count = 0;
        for (var task : tasks) for (String state : states) {
            if (state.equalsIgnoreCase(task.state())) { count++; break; }
        }
        return count;
    }

    private static String stateLabel(String state) {
        if (state == null) return "未知";
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "RUNNING" -> "正在加工";
            case "PREPARING" -> "准备中";
            case "QUEUED" -> "等待执行";
            case "COMPLETED" -> "已完成";
            case "FAILED" -> "失败";
            case "CANCELLED" -> "已取消";
            default -> state;
        };
    }

    private static int stateColor(String state) {
        if (state == null) return 0xFF9AA8A0;
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "RUNNING" -> 0xFF72D6A7;
            case "PREPARING" -> 0xFF70CFE0;
            case "QUEUED" -> 0xFFE0C56D;
            case "COMPLETED" -> 0xFF80D59A;
            case "FAILED" -> 0xFFE58D8D;
            case "CANCELLED" -> 0xFF9AA8A0;
            default -> 0xFFB8C7BF;
        };
    }

    private static boolean terminal(String state) {
        return "COMPLETED".equalsIgnoreCase(state) || "FAILED".equalsIgnoreCase(state)
                || "CANCELLED".equalsIgnoreCase(state);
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

    private void cancel(UUID id) {
        if (awaitingUpdate) return;
        awaitingUpdate = true;
        ticksAwaitingReply = 0;
        ticksSinceRefresh = 0;
        PacketDistributor.sendToServer(MachineTaskActionPayload.cancel(id));
        rebuild();
    }

    private void acknowledgeRecovery(UUID id) {
        if (awaitingUpdate) return;
        awaitingUpdate = true;
        ticksAwaitingReply = 0;
        ticksSinceRefresh = 0;
        PacketDistributor.sendToServer(MachineTaskActionPayload.acknowledgeRecovery(id));
        rebuild();
    }

    @Override
    public void tick() {
        super.tick();
        if (awaitingUpdate) {
            if (++ticksAwaitingReply >= 100) {
                awaitingUpdate = false;
                ticksAwaitingReply = 0;
                rebuild();
            }
            return;
        }
        if (++ticksSinceRefresh >= 40) requestRefresh();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        int sideW = Math.max(116, Math.min(178, panelW / 5));
        int rightW = Math.max(150, Math.min(250, panelW / 3));
        int gap = 10;
        int bodyTop = top + 58;
        int bodyBottom = top + panelH - 44;
        int centerX = left + PAD + sideW + gap;
        int rightX = left + panelW - PAD - rightW;
        int centerW = Math.max(100, rightX - centerX - gap);

        // 外框、标题栏与底栏。
        g.fill(left - 2, top - 2, left + panelW + 2, top + panelH + 2, 0xFF050A08);
        g.fill(left, top, left + panelW, top + panelH, 0xFF101C17);
        g.fill(left, top, left + panelW, top + 3, 0xFF79D9B0);
        g.fill(left, top + 43, left + panelW, top + 44, 0xFF40564B);
        g.fill(left, top + panelH - 40, left + panelW, top + panelH - 39, 0xFF40564B);
        g.drawString(font, "▥  运行监控 · RS 增强", left + PAD, top + 8, 0xFFE0EEE6, true);
        int tabX = left + panelW / 2 - 174;
        g.fill(tabX, top + 10, tabX + 104, top + 34, 0xFF101A15);
        g.drawString(font, "计划列表  " + tasks.size(), tabX + 10, top + 18, 0xFF9DB5A8, false);
        g.fill(tabX + 108, top + 10, tabX + 220, top + 34, 0xFF244638);
        g.fill(tabX + 108, top + 10, tabX + 220, top + 12, 0xFF79D9B0);
        g.drawString(font, "运行监控  " + countState("RUNNING", "PREPARING"), tabX + 116, top + 18, 0xFFDFF7EA, true);
        g.drawString(font, countState("RUNNING", "PREPARING") + " 个任务进行中",
                left + PAD, top + 23, 0xFF9DB5A8, false);
        String sync = awaitingUpdate ? "正在同步…" : "自动刷新 · 2 秒";
        g.drawString(font, sync, left + panelW - PAD - font.width(sync), top + 26,
                awaitingUpdate ? 0xFFE0C56D : 0xFF8FA69A, false);

        // 三栏背景。
        g.fill(left + PAD, bodyTop, left + PAD + sideW, bodyBottom, 0xFF0B1511);
        g.fill(centerX, bodyTop, centerX + centerW, bodyBottom, 0xFF0B1511);
        g.fill(rightX, bodyTop, rightX + rightW, bodyBottom, 0xFF0B1511);
        g.drawString(font, "任务", left + PAD + 2, bodyTop + 6, 0xFFAFC4B8, true);
        g.drawString(font, "材料与中间产物", centerX + 8, bodyTop + 6, 0xFFDCEBE2, true);
        g.drawString(font, "步骤与诊断", rightX + 8, bodyTop + 6, 0xFFDCEBE2, true);

        List<MachineTasksPayload.Entry> visible = visibleTasks();
        int count = Math.min(VISIBLE, Math.max(0, visible.size() - scroll));
        for (int i = 0; i < count; i++) {
            var task = visible.get(scroll + i);
            int y = listTop + i * ROW;
            boolean chosen = task.id().equals(selectedId);
            boolean hovered = mouseX >= left + PAD && mouseX <= left + PAD + sideW
                    && mouseY >= y && mouseY <= y + ROW - 4;
            int edge = stateColor(task.state());
            g.fill(left + PAD + 2, y, left + PAD + sideW - 6, y + ROW - 4,
                    chosen ? 0xFF29483B : hovered ? 0xFF25382F : 0xFF1A2A22);
            g.fill(left + PAD + 2, y, left + PAD + 5, y + ROW - 4, chosen ? 0xFF83E0B7 : edge);
            String machine = shortId(task.blockId());
            String title = font.plainSubstrByWidth(machine, sideW - 22);
            g.drawString(font, title, left + PAD + 11, y + 6, chosen ? 0xFF72E7D8 : 0xFFE0EEE6, true);
            g.drawString(font, stateLabel(task.state()), left + PAD + 11, y + 20, edge, false);
            g.drawString(font, "产出 " + task.completedCrafts() + "/" + task.totalCrafts(),
                    left + PAD + 11, y + 32, 0xFF9DB5A8, false);
        }
        if (visible.isEmpty()) {
            g.drawString(font, "暂无任务", left + PAD + 12, listTop + 12, 0xFF9DB5A8, true);
            g.drawString(font, "提交机器工序后将在此显示", left + PAD + 12, listTop + 28, 0xFF71877B, false);
        }
        if (visible.size() > VISIBLE) {
            g.drawString(font, (scroll + 1) + "-" + (scroll + count) + "/" + visible.size(),
                    left + PAD + 8, bodyBottom - 13, 0xFF82988C, false);
        }

        prerequisiteHits = List.of();
        var task = findSelected();
        if (task == null) {
            drawEmptyCenter(g, centerX, bodyTop, centerW);
            drawEmptyDiagnostics(g, rightX, bodyTop, rightW);
        } else {
            drawTaskOverview(g, task, centerX, bodyTop, centerW, bodyBottom);
            drawDiagnostics(g, task, rightX, bodyTop, rightW, bodyBottom);
        }

        // 底部操作区提示。
        String hint = "选择左侧任务查看详情 · 右侧显示执行状态与诊断";
        g.drawString(font, hint, centerX, top + panelH - 26, 0xFF8FA69A, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawTaskOverview(GuiGraphics g, MachineTasksPayload.Entry task,
                                  int x, int y, int w, int bottom) {
        int innerX = x + 8, innerW = w - 16;
        int cardY = y + 24;
        int color = stateColor(task.state());
        g.fill(innerX, cardY, innerX + innerW, cardY + 52, 0xFF1A3026);
        g.fill(innerX, cardY, innerX + 3, cardY + 52, color);
        String heading = shortId(task.recipeId());
        g.drawString(font, font.plainSubstrByWidth(heading, innerW - 16),
                innerX + 10, cardY + 8, 0xFF70E4D5, true);
        g.drawString(font, stateLabel(task.state()) + " · " + task.completedCrafts()
                        + "/" + task.totalCrafts() + " 次",
                innerX + 10, cardY + 25, color, false);
        int barY = cardY + 41;
        g.fill(innerX + 10, barY, innerX + innerW - 10, barY + 4, 0xFF09120E);
        int pct = percent(task);
        g.fill(innerX + 10, barY, innerX + 10 + (innerW - 20) * pct / 100, barY + 4, color);

        g.drawString(font, "任务信息", innerX, cardY + 64, 0xFFBFD4C8, true);
        int gridY = cardY + 80;
        int gap = 5;
        int cellW = (innerW - gap * 2) / 3;
        String[][] cells = {
                {"总制作数", String.valueOf(task.totalCrafts())},
                {"已完成", String.valueOf(task.completedCrafts())},
                {"完成率", pct + "%"},
                {"机器", shortId(task.blockId())},
                {"配方", shortId(task.recipeId())},
                {"维度", task.dimension()},
                {"X 坐标", String.valueOf(task.x())},
                {"Y 坐标", String.valueOf(task.y())},
                {"Z 坐标", String.valueOf(task.z())}
        };
        for (int i = 0; i < cells.length; i++) {
            int col = i % 3, row = i / 3;
            int cx = innerX + col * (cellW + gap);
            int cy = gridY + row * 48;
            g.fill(cx, cy, cx + cellW, cy + 43, 0xFF20362B);
            g.fill(cx, cy, cx + 2, cy + 43, 0xFF547967);
            g.drawString(font, cells[i][0], cx + 7, cy + 6, 0xFF8FA99A, false);
            g.drawString(font, font.plainSubstrByWidth(cells[i][1], cellW - 12),
                    cx + 7, cy + 22, 0xFFE1EEE6, true);
        }
        String id = task.id().toString();
        g.drawString(font, "任务 ID", innerX, gridY + 3 * 48 + 3, 0xFF8FA99A, false);
        g.drawString(font, font.plainSubstrByWidth(id, innerW - 4),
                innerX, gridY + 3 * 48 + 17, 0xFFB8C9BF, false);
        if (!task.message().isBlank()) {
            int msgY = Math.min(bottom - 24, gridY + 3 * 48 + 38);
            g.drawString(font, "最近状态信息", innerX, msgY, 0xFF8FA99A, false);
            g.drawString(font, font.plainSubstrByWidth(task.message(), innerW - 4),
                    innerX, msgY + 14, "FAILED".equalsIgnoreCase(task.state())
                            ? 0xFFE58D8D : 0xFFB8C9BF, false);
        }
    }

    private void drawDiagnostics(GuiGraphics g, MachineTasksPayload.Entry task,
                                 int x, int y, int w, int bottom) {
        int innerX = x + 8, innerW = w - 16;
        int color = stateColor(task.state());
        g.fill(innerX, y + 24, innerX + innerW, y + 49, 0xFF20362B);
        g.drawCenteredString(font, stateLabel(task.state()), x + w / 2, y + 32, color);
        g.drawString(font, "执行进度  " + percent(task) + "%", innerX, y + 57, 0xFFAFC4B8, false);

        g.drawString(font, "递归前置步骤 · " + task.prerequisites().size(), innerX, y + 82, 0xFFBFD4C8, true);
        int stageY = y + 100;
        int rowHeight = 29;
        int maxRows = Math.max(0, Math.min(8, (bottom - stageY - 70) / rowHeight));
        int rows = Math.min(maxRows, task.prerequisites().size());
        List<PrerequisiteHit> hits = new java.util.ArrayList<>();
        for (int i = 0; i < rows; i++) {
            UUID prerequisiteId = task.prerequisites().get(i);
            MachineTasksPayload.Entry prerequisite = tasks.stream().filter(candidate -> candidate.id().equals(prerequisiteId)).findFirst().orElse(null);
            String label = prerequisite == null ? "前置任务 · " + prerequisiteId.toString().substring(0, 8)
                    : shortId(prerequisite.recipeId()) + " · " + stateLabel(prerequisite.state());
            int rowY = stageY + i * rowHeight;
            if (prerequisite != null) hits.add(new PrerequisiteHit(prerequisiteId, innerX, rowY, innerX + innerW, rowY + 24));
            int rowColor = prerequisite == null ? 0xFF899B90 : stateColor(prerequisite.state());
            g.fill(innerX, rowY, innerX + innerW, rowY + 24, 0xFF17271F);
            g.fill(innerX, rowY, innerX + 3, rowY + 24, rowColor);
            g.drawString(font, font.plainSubstrByWidth(label, innerW - 16), innerX + 9, rowY + 8, 0xFFDDEBE2, false);
        }
        if (task.prerequisites().isEmpty()) g.drawString(font, "无前置机器任务", innerX + 8, stageY + 8, 0xFF81968A, false);
        else if (task.prerequisites().size() > rows) g.drawString(font, "另有 " + (task.prerequisites().size() - rows) + " 个前置步骤未显示", innerX, stageY + rows * rowHeight + 4, 0xFF81968A, false);
        prerequisiteHits = List.copyOf(hits);
        int infoY = Math.min(bottom - 64, stageY + rows * rowHeight + 16);
        g.drawString(font, "诊断", innerX, infoY, 0xFFBFD4C8, true);
        String message = task.message().isBlank()
                ? (terminal(task.state()) ? "当前任务已结束。" : "暂无异常；任务状态以服务端快照为准。")
                : task.message();
        g.drawString(font, font.plainSubstrByWidth(message, innerW - 4),
                innerX, infoY + 16, "FAILED".equalsIgnoreCase(task.state())
                        ? 0xFFE58D8D : 0xFF9DB5A8, false);
        if (!task.recoveryItems().isEmpty()) {
            int recoveryY = Math.min(bottom - 42, infoY + 34);
            g.fill(innerX, recoveryY - 4, innerX + innerW, bottom - 8, 0xFF332622);
            g.fill(innerX, recoveryY - 4, innerX + 3, bottom - 8, 0xFFE58D8D);
            String recoveryLabel = "REVIEWED".equals(task.recoveryStatus()) ? "已核对记录 · " : "待核对物品 · ";
            g.drawString(font, recoveryLabel + task.recoveryItems().size(), innerX + 8,
                    recoveryY, "REVIEWED".equals(task.recoveryStatus()) ? 0xFF91D7AE : 0xFFFFB3A7, true);
            int lineY = recoveryY + 14;
            for (String item : task.recoveryItems()) {
                if (lineY + 10 > bottom - 10) break;
                g.drawString(font, font.plainSubstrByWidth(item, innerW - 18),
                        innerX + 8, lineY, 0xFFE7D2C9, false);
                lineY += 11;
            }
        }
    }

    private void drawEmptyCenter(GuiGraphics g, int x, int y, int w) {
        g.drawCenteredString(font, "选择左侧任务", x + w / 2, y + 72, 0xFF9DB5A8);
        g.drawCenteredString(font, "这里将显示机器、配方、产出与执行进度",
                x + w / 2, y + 91, 0xFF71877B);
    }

    private void drawEmptyDiagnostics(GuiGraphics g, int x, int y, int w) {
        g.drawCenteredString(font, "步骤与诊断", x + w / 2, y + 72, 0xFF9DB5A8);
        g.drawCenteredString(font, "暂无选中的任务", x + w / 2, y + 91, 0xFF71877B);
    }

    private static int percent(MachineTasksPayload.Entry task) {
        if (task.totalCrafts() <= 0) return 0;
        return (int) Math.max(0, Math.min(100,
                Math.floor((double) task.completedCrafts() / task.totalCrafts() * 100.0)));
    }

    private static String shortId(String id) {
        if (id == null) return "?";
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (PrerequisiteHit hit : prerequisiteHits) {
                if (mouseX >= hit.left() && mouseX <= hit.right()
                        && mouseY >= hit.top() && mouseY <= hit.bottom()) {
                    selectedId = hit.taskId();
                    rebuild();
                    return true;
                }
            }
        }
        int sideW = Math.max(116, Math.min(178, panelW / 5));
        if (button == 0 && mouseX >= left + PAD && mouseX <= left + PAD + sideW) {
            int row = (int) ((mouseY - listTop) / ROW);
            List<MachineTasksPayload.Entry> visible = visibleTasks();
            int index = scroll + row;
            if (row >= 0 && row < VISIBLE && index < visible.size()
                    && mouseY >= listTop && mouseY < listTop + VISIBLE * ROW) {
                selectedId = visible.get(index).id();
                rebuild();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (deltaY == 0 || visibleTasks().size() <= VISIBLE) return false;
        int next = Math.max(0, Math.min(visibleTasks().size() - VISIBLE,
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

    @Override public boolean isPauseScreen() { return false; }
}
