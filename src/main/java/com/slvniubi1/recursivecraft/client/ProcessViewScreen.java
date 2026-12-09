package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.network.ProcessView;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 工序视图（0.14）。
 *
 * <p>把合成树压成一张线性清单：按依赖顺序排好每一步，可切到「按工作站分组」，
 * 把同一站的所有操作放在一起做。点击一行打勾，方便真的照着清单动手。</p>
 *
 * <p>这里只读服务端已经发来的树快照，不发新包、不改存档；勾选只存在本次会话。</p>
 */
public final class ProcessViewScreen extends RcScreen {

    private static final int MAX_WIDTH = 480;
    private static final int MAX_HEIGHT = 330;
    private static final int HEADER = 34;
    private static final int FOOTER = 24;
    private static final int STEP_ROW = 26;
    private static final int SMALL_ROW = 16;
    private static final int PAD = 10;

    private final CraftTreePayload data;
    private final Screen parent;
    private final ProcessView.Result view;
    private boolean grouped = true;
    private boolean undoneOnly;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private int contentHeight;
    private String status = "";
    private long statusUntil;

    private final List<Row> rows = new ArrayList<>();
    private int hoveredStepIndex = -1;
    private int hoveredX;
    private int hoveredY;

    private record Row(int y, int h, int kind, ProcessView.Step step,
                       ProcessView.Group group, CraftTreePayload.BaseEntry base,
                       int index, String note) {
        static Row stepRow(int y, ProcessView.Step step, int index) {
            return new Row(y, STEP_ROW, 1, step, null, null, index, "");
        }
        static Row groupRow(int y, ProcessView.Group group) {
            return new Row(y, SMALL_ROW, 0, null, group, null, -1, "");
        }
        static Row baseRow(int y, CraftTreePayload.BaseEntry base) {
            return new Row(y, SMALL_ROW, 2, null, null, base, -1, "");
        }
        static Row noteRow(int y, String note) {
            return new Row(y, SMALL_ROW, 3, null, null, null, -1, note);
        }
    }

    public ProcessViewScreen(CraftTreePayload data, Screen parent) {
        super(Component.literal("工序视图"));
        this.data = data;
        this.parent = parent;
        this.view = ProcessView.of(data);
    }

    @Override
    protected void init() {
        panelW = Math.max(200, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(140, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + HEADER;
        listBottom = top + panelH - FOOTER;
        if (listBottom < listTop + SMALL_ROW) listBottom = listTop + SMALL_ROW;

        int right = left + panelW - PAD;
        right -= 36;
        Button clear = Button.builder(Component.literal("清勾选"), b -> {
                    ClientTreeHook.clearDone();
                    setStatus("已清空勾选", 0xAAAAAA, 1800);
                })
                .bounds(right, top + 15, 34, 14).build();
        addRenderableWidget(clear);

        right -= 36;
        Button copy = Button.builder(Component.literal("复制"), b -> copyText())
                .bounds(right, top + 15, 30, 14)
                .tooltip(Tooltip.create(Component.literal("复制整份工序清单（Ctrl+C）")))
                .build();
        addRenderableWidget(copy);

        right -= 40;
        Button filter = Button.builder(Component.literal(undoneOnly ? "全部" : "未完成"), b -> {
                    undoneOnly = !undoneOnly;
                    b.setMessage(Component.literal(undoneOnly ? "全部" : "未完成"));
                    scroll = 0;
                })
                .bounds(right, top + 15, 38, 14).build();
        addRenderableWidget(filter);

        right -= 40;
        Button group = Button.builder(Component.literal(grouped ? "顺序" : "分组"), b -> {
                    grouped = !grouped;
                    b.setMessage(Component.literal(grouped ? "顺序" : "分组"));
                    scroll = 0;
                })
                .bounds(right, top + 15, 38, 14)
                .tooltip(Tooltip.create(Component.literal("切换「按工作站分组 / 按依赖顺序」")))
                .build();
        addRenderableWidget(group);

        scroll = Mth.clamp(scroll, 0, Math.max(0, contentHeight - (listBottom - listTop)));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        String title = data.list() ? "工序视图 · 合成清单"
                : "工序视图 · " + data.target().getHoverName().getString() + " × " + data.count();
        graphics.drawString(font, font.plainSubstrByWidth(title, panelW - 20),
                left + PAD, top + 5, 0xFFFFFF, false);
        String subtitle = "共 " + view.ordered().size() + " 步 · " + view.totalCrafts()
                + " 次操作 · " + (grouped ? "按工作站分组" : "按依赖顺序");
        graphics.drawString(font, font.plainSubstrByWidth(subtitle, panelW - 20),
                left + PAD, top + 19, 0x9E9E9E, false);

        layout();
        hoveredStepIndex = -1;

        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        for (Row row : rows) {
            if (row.y() + row.h() <= listTop || row.y() >= listBottom) continue;
            drawRow(graphics, row, mouseX, mouseY);
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        String hint = grouped
                ? "分组便于集中操作，按步号看依赖顺序 · G 切换 · Esc 返回"
                : "按依赖顺序执行 · G 切到工作站分组 · Esc 返回合成树";
        if (System.currentTimeMillis() < statusUntil) hint = status;
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, listBottom + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);

        // 悬停详情延后到按钮之后画，免得被顶栏控件盖住
        if (hoveredStepIndex >= 0 && hoveredStepIndex < view.ordered().size()) {
            graphics.renderTooltip(font, tooltip(view.ordered().get(hoveredStepIndex)),
                    hoveredX, hoveredY);
        }
    }

    private void layout() {
        rows.clear();
        int y = listTop + 2 - scroll;

        if (view.ordered().isEmpty()) {
            rows.add(Row.noteRow(y, "这张计划没有需要合成的工序，直接去拿基础材料即可"));
            y += SMALL_ROW;
        } else if (grouped) {
            for (ProcessView.Group group : view.groups()) {
                List<ProcessView.Step> steps = visibleSteps(group.steps());
                if (steps.isEmpty()) continue;
                rows.add(Row.groupRow(y, group));
                y += SMALL_ROW;
                for (ProcessView.Step step : steps) {
                    rows.add(Row.stepRow(y, step, step.no() - 1));
                    y += STEP_ROW;
                }
            }
        } else {
            for (ProcessView.Step step : view.ordered()) {
                if (undoneOnly && ClientTreeHook.isDone(step.stack().getItem())) continue;
                rows.add(Row.stepRow(y, step, step.no() - 1));
                y += STEP_ROW;
            }
        }

        rows.add(Row.noteRow(y, view.bases().isEmpty()
                ? "基础材料已齐，无需额外准备"
                : "还需准备的基础材料（" + view.bases().size() + " 种）"));
        y += SMALL_ROW;
        for (CraftTreePayload.BaseEntry base : view.bases()) {
            rows.add(Row.baseRow(y, base));
            y += SMALL_ROW;
        }
        if (view.truncated()) {
            rows.add(Row.noteRow(y, "（树已截断，工序可能不完整）"));
            y += SMALL_ROW;
        }
        contentHeight = y - listTop + scroll + 4;
    }

    private List<ProcessView.Step> visibleSteps(List<ProcessView.Step> steps) {
        if (!undoneOnly) return steps;
        List<ProcessView.Step> out = new ArrayList<>();
        for (ProcessView.Step step : steps) {
            if (!ClientTreeHook.isDone(step.stack().getItem())) out.add(step);
        }
        return out;
    }

    private void drawRow(GuiGraphics graphics, Row row, int mouseX, int mouseY) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        switch (row.kind()) {
            case 0 -> {
                ProcessView.Group group = row.group();
                graphics.fill(x, row.y(), right, row.y() + SMALL_ROW, 0xFF2A3540);
                String label = "【" + group.station() + "】 " + group.crafts() + " 次";
                graphics.drawString(font, label, x + 4, row.y() + 3, 0x8FD8FF, false);
                if (!group.fuel().isEmpty()) {
                    graphics.drawString(font, group.fuel(), right - font.width(group.fuel()) - 4,
                            row.y() + 3, 0xFFAA66, false);
                }
            }
            case 1 -> {
                ProcessView.Step step = row.step();
                boolean done = ClientTreeHook.isDone(step.stack().getItem());
                graphics.fill(x, row.y(), right, row.y() + STEP_ROW - 1,
                        done ? 0xFF1C2A1C : 0xFF232323);
                if (mouseX >= x && mouseX <= right && mouseY >= row.y()
                        && mouseY < row.y() + STEP_ROW) {
                    hoveredStepIndex = row.index();
                    hoveredX = mouseX;
                    hoveredY = mouseY;
                    graphics.fill(x, row.y(), right, row.y() + STEP_ROW - 1, 0x20FFFFFF);
                }

                int boxX = x + 4;
                int boxY = row.y() + 6;
                graphics.fill(boxX, boxY, boxX + 10, boxY + 10, 0xFF111111);
                graphics.fill(boxX + 1, boxY + 1, boxX + 9, boxY + 9, done ? 0xFF55AA55 : 0xFF444444);
                if (done) graphics.drawString(font, "✓", boxX + 2, boxY + 1, 0xFFFFFF, false);

                String no = String.format("%02d", step.no());
                graphics.drawString(font, no, x + 19, row.y() + 6, 0x7F7F7F, false);
                graphics.renderItem(step.stack(), x + 40, row.y() + 4);

                int textX = x + 62;
                int rightX = right - 4;
                String amount = "×" + step.total() + " · " + step.crafts() + " 次";
                int amountW = font.width(amount);
                int nameRoom = Math.max(12, rightX - amountW - textX - 6);
                int nameColor = done ? 0x777777 : 0xFFFFFF;
                graphics.drawString(font,
                        font.plainSubstrByWidth(step.stack().getHoverName().getString(), nameRoom),
                        textX, row.y() + 5, nameColor, false);
                graphics.drawString(font, amount, rightX - amountW, row.y() + 5,
                        done ? 0x666666 : 0xFFFFFF, false);

                StringBuilder inputs = new StringBuilder("原料：");
                if (step.inputs().isEmpty()) {
                    inputs.append("—");
                } else {
                    for (int i = 0; i < step.inputs().size(); i++) {
                        if (i > 0) inputs.append('、');
                        inputs.append(step.inputs().get(i).getHoverName().getString());
                    }
                }
                if (step.covered() > 0) {
                    inputs.append("  · 库存抵 ").append(step.covered());
                }
                if (step.patternKnown()) {
                    inputs.append("  · ").append(step.hasPattern() ? "有样板" : "无样板");
                }
                graphics.drawString(font,
                        font.plainSubstrByWidth(inputs.toString(), rightX - textX),
                        textX, row.y() + 17, done ? 0x555555 : 0x9E9E9E, false);
            }
            case 2 -> {
                CraftTreePayload.BaseEntry base = row.base();
                graphics.renderItem(base.stack(), x + 2, row.y());
                graphics.drawString(font,
                        font.plainSubstrByWidth(base.stack().getHoverName().getString(), 180),
                        x + 22, row.y() + 3, 0xFFFF55, false);
                String amount = "×" + base.amount();
                graphics.drawString(font, amount, right - font.width(amount) - 2,
                        row.y() + 3, 0xFFFFFF, false);
            }
            case 3 -> graphics.drawString(font, font.plainSubstrByWidth(row.note(), panelW - 20),
                    x + 2, row.y() + 3, 0x9E9E9E, false);
            default -> {
            }
        }
    }

    private Component tooltip(ProcessView.Step step) {
        StringBuilder sb = new StringBuilder();
        sb.append("第 ").append(step.no()).append(" 步：")
                .append(step.stack().getHoverName().getString()).append(" × ").append(step.total());
        sb.append("\n工作站：").append(step.station()).append(" · 操作 ").append(step.crafts()).append(" 次");
        if (step.covered() > 0) sb.append("\n库存可抵 ").append(step.covered()).append(" 件");
        if (step.patternKnown()) sb.append("\nRS 样板：").append(step.hasPattern() ? "已有" : "缺失");
        if (!step.inputs().isEmpty()) {
            sb.append("\n原料：");
            for (ItemStack input : step.inputs()) {
                sb.append(input.getHoverName().getString()).append('、');
            }
            sb.setLength(sb.length() - 1);
        }
        sb.append("\n点击打勾，Esc 回到合成树");
        return Component.literal(sb.toString());
    }

    private void copyText() {
        if (minecraft == null) return;
        minecraft.keyboardHandler.setClipboard(
                ProcessView.toText(data, view));
        setStatus("已复制工序清单到剪贴板", 0x55FF55, 2200);
    }

    private void setStatus(String text, int ignoredColor, long millis) {
        status = text;
        statusUntil = System.currentTimeMillis() + millis;
    }

    private int maxScroll() {
        return Math.max(0, contentHeight - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);
        if (mouseY >= listTop && mouseY < listBottom) {
            for (Row row : rows) {
                if (row.kind() != 1) continue;
                if (mouseY >= row.y() && mouseY < row.y() + STEP_ROW) {
                    ProcessView.Step step = row.step();
                    ClientTreeHook.toggleDone(step.stack().getItem());
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll = Mth.clamp(scroll - (int) (vertical * 12), 0, maxScroll());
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
        if (keyCode == GLFW.GLFW_KEY_G && modifiers == 0) {
            grouped = !grouped;
            scroll = 0;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_U && modifiers == 0) {
            undoneOnly = !undoneOnly;
            scroll = 0;
            return true;
        }
        return switch (keyCode) {
            case GLFW.GLFW_KEY_DOWN -> { scroll = Mth.clamp(scroll + STEP_ROW, 0, maxScroll()); yield true; }
            case GLFW.GLFW_KEY_UP -> { scroll = Mth.clamp(scroll - STEP_ROW, 0, maxScroll()); yield true; }
            case GLFW.GLFW_KEY_PAGE_DOWN -> {
                scroll = Mth.clamp(scroll + Math.max(STEP_ROW, listBottom - listTop - STEP_ROW), 0, maxScroll());
                yield true;
            }
            case GLFW.GLFW_KEY_PAGE_UP -> {
                scroll = Mth.clamp(scroll - Math.max(STEP_ROW, listBottom - listTop - STEP_ROW), 0, maxScroll());
                yield true;
            }
            case GLFW.GLFW_KEY_HOME -> { scroll = 0; yield true; }
            case GLFW.GLFW_KEY_END -> { scroll = maxScroll(); yield true; }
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
