package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.network.PatternAudit;
import com.slvniubi1.recursivecraft.network.PatternPlan;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.Map;

/**
 * 样板体检面板（0.15）。
 *
 * <p>把树里「没有 RS 样板」的合成步骤挑出来，按影响范围排序，并给出可以直接照着摆的
 * 样板建议（产出几个、每个槽放什么）。点一条就回树里定位到那个物品。</p>
 *
 * <p>只读当前树快照，不写 RS 网络：RS 2.0.9 没有公开的添加样板 API，绕过界面硬写
 * 样板供应器有破坏玩家网络的风险，所以这里只给建议。</p>
 */
public final class PatternAuditScreen extends RcScreen {

    private static final int MAX_WIDTH = 470;
    private static final int MAX_HEIGHT = 320;
    private static final int HEADER = 40;
    private static final int FOOTER = 24;
    private static final int ROW = 38;
    private static final int PAD = 10;

    private final CraftTreePayload data;
    private final Screen parent;
    private final PatternAudit.Result result;

    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private String status = "";
    private long statusUntil;
    private int hovered = -1;
    private int hoveredX;
    private int hoveredY;

    public PatternAuditScreen(CraftTreePayload data, Screen parent) {
        super(Component.literal("样板体检"));
        this.data = data;
        this.parent = parent;
        this.result = PatternAudit.of(data);
    }

    @Override
    protected void init() {
        panelW = Math.max(220, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(150, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + HEADER;
        listBottom = top + panelH - FOOTER;

        Button consistent = Button.builder(Component.literal("一致性"), b -> openMatch())
                .bounds(left + PAD, top + 21, 40, 14)
                .tooltip(Tooltip.create(Component.literal(
                        "检查树里选的配方与网络样板是否一致（M）")))
                .build();
        addRenderableWidget(consistent);

        Button library = Button.builder(Component.literal("方案库"), b -> openLibrary())
                .bounds(left + panelW - PAD - 106, top + 21, 34, 14)
                .tooltip(Tooltip.create(Component.literal("样板方案库：导入 / 导出 / 查看（L）")))
                .build();
        addRenderableWidget(library);

        Button exportJson = Button.builder(Component.literal("导出"), b -> exportJson())
                .bounds(left + panelW - PAD - 70, top + 21, 32, 14)
                .tooltip(Tooltip.create(Component.literal("把体检建议导出为方案 JSON")))
                .build();
        addRenderableWidget(exportJson);

        Button copy = Button.builder(Component.literal("复制"), b -> copyText())
                .bounds(left + panelW - PAD - 34, top + 21, 30, 14)
                .tooltip(Tooltip.create(Component.literal("复制缺样板清单与建议（Ctrl+C）")))
                .build();
        addRenderableWidget(copy);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        String title = data.list() ? "样板体检 · 合成清单"
                : "样板体检 · " + data.target().getHoverName().getString() + " × " + data.count();
        graphics.drawString(font, font.plainSubstrByWidth(title, panelW - 20),
                left + PAD, top + 5, 0xFFFFFF, false);

        String summary = "共 " + result.total() + " 步 · 有样板 " + result.ready()
                + " · 缺样板 " + result.missingCount();
        if (result.unknown() > 0) summary += " · 未知 " + result.unknown();
        int summaryColor = !result.auditable() ? 0xFF5555
                : result.missing().isEmpty() ? 0x55FF55 : 0xFFFF55;
        graphics.drawString(font, font.plainSubstrByWidth(summary, panelW - 120),
                left + PAD, top + 19, summaryColor, false);

        hovered = -1;
        if (!result.auditable()) {
            String message = result.total() == 0
                    ? "这张计划没有需要合成的步骤"
                    : "样板状态未知：没有连上 RS 网络，或当前界面查不到网络";
            graphics.drawString(font, font.plainSubstrByWidth(message, panelW - 20),
                    left + PAD, listTop + 10, 0xFF5555, false);
        } else if (result.missing().isEmpty()) {
            graphics.drawString(font, "✓ 全部 " + result.total() + " 个合成步骤都已有样板",
                    left + PAD, listTop + 10, 0x55FF55, false);
            graphics.drawString(font, "可以直接提交 RS 自动合成，或回树里继续看依赖",
                    left + PAD, listTop + 24, 0x9E9E9E, false);
        } else {
            graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
            int y = listTop + 2 - scroll;
            for (int i = 0; i < result.missing().size(); i++) {
                PatternAudit.Missing item = result.missing().get(i);
                if (y + ROW > listTop && y < listBottom) {
                    drawItem(graphics, item, y, mouseX, mouseY, i);
                }
                y += ROW;
            }
            graphics.disableScissor();
        }

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        String hint = "点击定位 · Ctrl+C 复制 · L 方案库 · Esc 返回合成树";
        if (System.currentTimeMillis() < statusUntil) hint = status;
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, listBottom + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);

        if (hovered >= 0 && hovered < result.missing().size()) {
            graphics.renderTooltip(font, tooltip(result.missing().get(hovered)),
                    hoveredX, hoveredY);
        }
    }

    private void drawItem(GuiGraphics graphics, PatternAudit.Missing item, int y,
                          int mouseX, int mouseY, int index) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        boolean hover = mouseX >= x && mouseX <= right && mouseY >= y && mouseY < y + ROW;
        graphics.fill(x, y, right, y + ROW - 1, hover ? 0xFF2E2A20 : 0xFF242424);
        if (hover) {
            hovered = index;
            hoveredX = mouseX;
            hoveredY = mouseY;
        }

        graphics.drawString(font, "!", x + 4, y + 6, 0xFFFF55, false);
        graphics.renderItem(item.stack(), x + 14, y + 3);

        String name = item.stack().getHoverName().getString();
        String amount = "×" + item.total();
        int amountW = font.width(amount);
        graphics.drawString(font, font.plainSubstrByWidth(name, right - x - 44 - amountW),
                x + 34, y + 5, 0xFFFFFF, false);
        graphics.drawString(font, amount, right - 4 - amountW, y + 5, 0xFFFFFF, false);

        String meta = item.station() + " " + item.crafts() + " 次 · 影响 " + item.dependents() + " 步";
        graphics.drawString(font, font.plainSubstrByWidth(meta, right - x - 40),
                x + 34, y + 17, 0x8FD8FF, false);

        StringBuilder suggestion = new StringBuilder("样板：产出 ×")
                .append(Math.max(1, item.perCraft()));
        Map<Item, Integer> counts = item.ingredientCounts();
        if (!counts.isEmpty()) {
            suggestion.append(" ｜ 输入 ");
            boolean first = true;
            for (Map.Entry<Item, Integer> e : counts.entrySet()) {
                if (!first) suggestion.append("、");
                suggestion.append(new ItemStack(e.getKey()).getHoverName().getString())
                        .append("×").append(e.getValue());
                first = false;
            }
        }
        graphics.drawString(font, font.plainSubstrByWidth(suggestion.toString(), right - x - 36),
                x + 34, y + 28, 0xFFAA66, false);
    }

    private Component tooltip(PatternAudit.Missing item) {
        StringBuilder sb = new StringBuilder();
        sb.append(item.stack().getHoverName().getString()).append(" × ").append(item.total());
        sb.append("\n工作站：").append(item.station()).append(" · 操作 ").append(item.crafts()).append(" 次");
        sb.append("\n影响：直接或间接依赖它的 ").append(item.dependents()).append(" 个合成步骤");
        sb.append("\n样板建议：产出 ×").append(Math.max(1, item.perCraft()));
        Map<Item, Integer> counts = item.ingredientCounts();
        if (!counts.isEmpty()) {
            sb.append("；输入 ");
            for (Map.Entry<Item, Integer> e : counts.entrySet()) {
                sb.append(new ItemStack(e.getKey()).getHoverName().getString())
                        .append("×").append(e.getValue()).append("、");
            }
            sb.setLength(sb.length() - 1);
        }
        sb.append("\n点击回到树中定位这个物品");
        return Component.literal(sb.toString());
    }

    private void copyText() {
        if (minecraft == null) return;
        minecraft.keyboardHandler.setClipboard(PatternAudit.toText(data, result));
        status = "已复制样板体检清单";
        statusUntil = System.currentTimeMillis() + 2200;
    }

    private void exportJson() {
        if (minecraft == null) return;
        PatternPlan.Plan plan = PatternPlan.fromAudit(data, result, "");
        minecraft.keyboardHandler.setClipboard(PatternPlan.toJson(plan));
        status = "已复制方案 JSON，可在方案库导入";
        statusUntil = System.currentTimeMillis() + 2600;
    }

    private void openLibrary() {
        ClientTreeHook.requestPlans(this);
    }

    private void openMatch() {
        if (minecraft == null) return;
        if (parent instanceof CraftTreeScreen tree) {
            ClientTreeHook.requestPatternMatch(false, tree.targetStack(), tree.targetCount(), tree);
        } else {
            ClientTreeHook.requestPatternMatch(false,
                    net.minecraft.world.item.ItemStack.EMPTY, 0, parent);
        }
    }

    private int maxScroll() {
        return Math.max(0, result.missing().size() * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= listTop && mouseY < listBottom) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW);
            if (index >= 0 && index < result.missing().size()) {
                ItemStack stack = result.missing().get(index).stack();
                if (minecraft != null) {
                    minecraft.setScreen(parent);
                    if (parent instanceof CraftTreeScreen tree) {
                        tree.focusSearch(stack.getHoverName().getString());
                    }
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
        if (keyCode == GLFW.GLFW_KEY_L && modifiers == 0) {
            openLibrary();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_M && modifiers == 0) {
            openMatch();
            return true;
        }
        return switch (keyCode) {
            case GLFW.GLFW_KEY_DOWN -> { scroll = Mth.clamp(scroll + ROW, 0, maxScroll()); yield true; }
            case GLFW.GLFW_KEY_UP -> { scroll = Mth.clamp(scroll - ROW, 0, maxScroll()); yield true; }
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
