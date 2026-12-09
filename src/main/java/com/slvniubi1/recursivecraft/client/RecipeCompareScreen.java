package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.RecipeComparisonPayload;
import com.slvniubi1.recursivecraft.network.RequestCraftTreePayload;
import com.slvniubi1.recursivecraft.plan.RecipeComparison;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 配方对比面板（0.12）。
 *
 * <p>从合成树里右键任意合成行（或按 C）打开：把同一产物的几条候选配方
 * 并排摊开，比较「从零开始各要多少基础材料、几步合成、几处要手搓、烧多少燃料」。
 * 每条方案下方按钮可直接切换，切换后回到树里继续看。</p>
 *
 * <p>对比不计库存，和树底部的「还缺」是两回事：这里回答的是「哪条配方更省」，
 * 而不是「我现在还差多少」。</p>
 */
public final class RecipeCompareScreen extends RcScreen {

    private static final int MAX_WIDTH = 520;
    private static final int MAX_HEIGHT = 320;
    private static final int PAD = 10;
    private static final int GAP = 6;
    private static final int HEADER = 38;
    private static final int FOOTER = 22;
    private static final int ROW = 18;
    /** 每列底部固定区域：合成/手搓两行 + 工作站一行 + 按钮 */
    private static final int FOOT_BLOCK = 62;
    private static final int MIN_COL = 84;

    private final RecipeComparisonPayload data;
    private final Screen parent;

    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int columns;
    private int colW;
    /** 0.25：候选多于 columns 时分页浏览 */
    private int page;

    public RecipeCompareScreen(RecipeComparisonPayload data, Screen parent) {
        super(Component.literal("配方对比"));
        this.data = data;
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.max(180, Math.min(MAX_WIDTH, width - 8));
        panelH = Math.max(150, Math.min(MAX_HEIGHT, height - 8));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + HEADER;
        listBottom = top + panelH - FOOTER;

        int n = data.options().size();
        int fit = Math.max(1, (panelW - PAD * 2 + GAP) / (MIN_COL + GAP));
        columns = n == 0 ? 0 : Math.min(n, fit);
        colW = columns == 0 ? panelW - PAD * 2
                : (panelW - PAD * 2 - GAP * (columns - 1)) / columns;
        page = Mth.clamp(page, 0, Math.max(0, pageCount() - 1));

        // 每列底部一个「用这条」按钮；当前方案显示为不可点
        for (int i = 0; i < columns; i++) {
            int index = i;
            Button button = Button.builder(Component.literal("用这条"), b -> applyAt(index))
                    .bounds(columnX(i) + 5, listBottom - 20, Math.max(20, colW - 10), 16)
                    .build();
            addRenderableWidget(button);
        }

        if (pageCount() > 1) {
            int btnY = top + 3;
            Button prev = Button.builder(Component.literal("←"), b -> turnPage(-1))
                    .bounds(left + panelW - PAD - 44, btnY, 18, 14).build();
            prev.active = page > 0;
            addRenderableWidget(prev);
            Button next = Button.builder(Component.literal("→"), b -> turnPage(1))
                    .bounds(left + panelW - PAD - 22, btnY, 18, 14).build();
            next.active = page < pageCount() - 1;
            addRenderableWidget(next);
        }
    }

    private int pageCount() {
        return columns == 0 ? 1 : (int) Math.ceil((double) data.options().size() / columns);
    }

    private int pageStart() {
        return page * columns;
    }

    /** 这一页实际有几条（最后一页可能不足 columns）。 */
    private int pageVisible() {
        return Math.max(0, Math.min(columns, data.options().size() - pageStart()));
    }

    private RecipeComparison.Option optionAt(int column) {
        return data.options().get(pageStart() + column);
    }

    private void turnPage(int delta) {
        int next = Mth.clamp(page + delta, 0, Math.max(0, pageCount() - 1));
        if (next == page) return;
        page = next;
        rebuildWidgets();
    }

    private void applyAt(int column) {
        if (column < 0 || column >= pageVisible()) return;
        apply(optionAt(column));
    }

    private int columnX(int index) {
        return left + PAD + index * (colW + GAP);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);

        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        String title = "配方对比 · " + data.target().getHoverName().getString()
                + " × " + data.count();
        graphics.drawString(font, font.plainSubstrByWidth(title, panelW - 20),
                left + PAD, top + 6, 0xFFFFFF, false);

        String sub = "不计库存 · " + data.options().size() + " 条方案";
        if (pageCount() > 1) {
            sub += "（第 " + (page + 1) + "/" + pageCount() + " 页，← → 翻页）";
        }
        graphics.drawString(font, font.plainSubstrByWidth(sub, panelW - 20),
                left + PAD, top + 20, 0x9E9E9E, false);

        if (data.options().isEmpty()) {
            graphics.drawString(font, "这个物品没有可展开的配方", left + PAD, listTop + 10,
                    0xFFFF55, false);
        }
        for (int i = 0; i < pageVisible(); i++) {
            drawColumn(graphics, i);
        }

        graphics.fill(left + PAD, top + panelH - FOOTER, left + panelW - PAD,
                top + panelH - FOOTER + 1, 0xFF3A3A3A);
        String hint = columns > 0 && !data.switchable()
                ? "只有一条配方"
                : "点击「用这条」切换配方 · Esc 返回合成树";
        graphics.drawString(font, hint, left + PAD, top + panelH - FOOTER + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);

        // 列头描述放不下时，悬停补全完整配方名
        for (int i = 0; i < pageVisible(); i++) {
            int x = columnX(i);
            if (mouseX >= x + 5 && mouseX <= x + colW - 5
                    && mouseY >= listTop + 16 && mouseY <= listTop + 28) {
                graphics.renderTooltip(font, optionAt(i).label(), mouseX, mouseY);
                break;
            }
        }
    }

    private void drawColumn(GuiGraphics graphics, int index) {
        RecipeComparison.Option option = optionAt(index);
        int x = columnX(index);
        int right = x + colW;

        graphics.fill(x, listTop, right, listBottom, 0xFF202020);
        int border = option.current() ? 0xFFFFD700 : (option.best() ? 0xFF55FF55 : 0xFF3C3C3C);
        graphics.fill(x, listTop, right, listTop + 1, border);
        graphics.fill(x, listBottom - 1, right, listBottom, border);
        graphics.fill(x, listTop, x + 1, listBottom, border);
        graphics.fill(right - 1, listTop, right, listBottom, border);

        // 标签行：当前 / 最省（可能同时成立）
        int tagX = x + 5;
        int tagY = listTop + 5;
        if (option.current()) {
            tagX = drawTag(graphics, "当前", tagX, tagY, 0xFFFFD700);
        }
        if (option.best()) {
            drawTag(graphics, "最省", tagX, tagY, 0xFF55FF55);
        }
        String number = "#" + (pageStart() + index + 1);
        graphics.drawString(font, number, right - 5 - font.width(number), tagY, 0x7F7F7F, false);

        // 配方描述：工作站 + 首个原料 + 产出数
        int labelY = listTop + 18;
        graphics.drawString(font, font.plainSubstrByWidth(option.label().getString(), colW - 10),
                x + 5, labelY, 0xFFFFFF, false);

        // 基础材料统计
        String summary = "原料 " + option.bases().size() + " 种 · 共 " + option.baseUnits() + " 件";
        graphics.drawString(font, font.plainSubstrByWidth(summary, colW - 10),
                x + 5, listTop + 32, 0xFFFF55, false);

        // 材料清单
        int baseTop = listTop + 46;
        int maxRows = Math.max(1, (listBottom - FOOT_BLOCK - baseTop) / ROW);
        int shown = Math.min(maxRows, option.bases().size());
        // 装不下时最后一行要留给「…还有 N 种」，别让两行文字叠在一起
        if (shown < option.bases().size() && shown >= maxRows) {
            shown = Math.max(1, maxRows - 1);
        }
        for (int i = 0; i < shown; i++) {
            RecipeComparison.Base base = option.bases().get(i);
            int ry = baseTop + i * ROW;
            ItemStack stack = base.stack();
            graphics.renderItem(stack, x + 4, ry + 1);
            String name = stack.getHoverName().getString();
            String amount = "×" + base.amount();
            int amountW = font.width(amount);
            int nameRoom = Math.max(10, colW - 24 - amountW - 4);
            graphics.drawString(font, font.plainSubstrByWidth(name, nameRoom),
                    x + 22, ry + 5, 0xDDDDDD, false);
            graphics.drawString(font, amount, right - 5 - amountW, ry + 5, 0xFFFFFF, false);
        }
        if (option.bases().size() > shown) {
            graphics.drawString(font, "…还有 " + (option.bases().size() - shown) + " 种",
                    x + 22, baseTop + shown * ROW + 5, 0x9E9E9E, false);
        }

        // 底部固定信息
        int infoY = listBottom - FOOT_BLOCK;
        String steps = "合成 " + option.craftSteps() + " 步";
        graphics.drawString(font, steps, x + 5, infoY, 0x55FFFF, false);
        if (option.manualSteps() >= 0) {
            String manual = "手搓 " + option.manualSteps() + " 步";
            int color = option.manualSteps() == 0 ? 0x55FF55 : 0xFF8855;
            graphics.drawString(font, manual, right - 5 - font.width(manual), infoY, color, false);
        }

        String stationLine = stationLine(option);
        graphics.drawString(font, font.plainSubstrByWidth(stationLine, colW - 10),
                x + 5, infoY + 12, 0xAAAAAA, false);
    }

    /** 材料超过服务端上限时只发了前面几条，「共 X 件」仍是完整总量 */
    private static String stationLine(RecipeComparison.Option option) {
        if (option.stations().isEmpty()) return "无需工作站";
        StringBuilder sb = new StringBuilder();
        for (RecipeComparison.Station station : option.stations()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(station.name()).append(' ').append(station.crafts()).append(" 次");
            if (!station.fuel().isEmpty()) sb.append('（').append(station.fuel()).append('）');
        }
        return sb.toString();
    }

    private int drawTag(GuiGraphics graphics, String text, int x, int y, int color) {
        int w = font.width(text) + 6;
        graphics.fill(x, y - 1, x + w, y + 9, (color & 0x00FFFFFF) | 0x40000000);
        graphics.drawString(font, text, x + 3, y, color, false);
        return x + w + 4;
    }

    /** 切到这条配方：记下选择、请求新树、回到原树界面（新树到达后会替换它）。 */
    private void apply(RecipeComparison.Option option) {
        if (option.current() || minecraft == null || data.target().isEmpty()) return;
        ClientTreeHook.chooseRecipe(data.target().getItem(), option.id());
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(new RequestCraftTreePayload(
                data.target().copy(), data.count(), false,
                ClientTreeHook.stockAggregate(), ClientTreeHook.recipeChoices()));
        minecraft.setScreen(parent);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        // 1-9 直接选中当前页对应列
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode < GLFW.GLFW_KEY_1 + pageVisible()) {
            applyAt(keyCode - GLFW.GLFW_KEY_1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_A) {
            turnPage(-1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_D) {
            turnPage(1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_H) {
            if (minecraft != null) minecraft.setScreen(new HelpScreen(this));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
