package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.RestockActionPayload;
import com.slvniubi1.recursivecraft.network.RestockListPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * 补料清单界面（0.22）。
 *
 * <p>把精算出的缺口材料带在身上：备齐一项就点一下打勾，勾选状态存在玩家存档里，
 * 关窗、退出、重启都保留。「复制」输出纯文本，方便贴聊天或发给队友。</p>
 */
public final class RestockListScreen extends RcScreen {

    private static final int MAX_WIDTH = 450;
    private static final int MAX_HEIGHT = 320;
    private static final int ROW = 24;
    private static final int PAD = 10;

    private final Screen parent;
    private RestockListPayload data;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private int selected = -1;
    private String status = "";
    private long statusUntil;
    private String hoveredHint = "";

    public RestockListScreen(RestockListPayload payload, Screen parent) {
        super(Component.literal("补料清单"));
        this.parent = parent;
        this.data = payload;
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(180, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 26;
        listBottom = top + panelH - 46;

        int actionY = top + panelH - 42;
        Button clearDone = Button.builder(Component.literal("清勾选"), b -> {
                    PacketDistributor.sendToServer(RestockActionPayload.clearDone());
                    setStatus("已提交清除勾选", true);
                })
                .bounds(left + PAD, actionY, 46, 16).build();
        addRenderableWidget(clearDone);

        Button clearAll = Button.builder(Component.literal("全清"), b -> {
                    PacketDistributor.sendToServer(RestockActionPayload.clearAll());
                    setStatus("已提交清空清单", true);
                })
                .bounds(left + PAD + 52, actionY, 40, 16)
                .tooltip(Tooltip.create(Component.literal("删除清单里的全部条目")))
                .build();
        addRenderableWidget(clearAll);

        Button remove = Button.builder(Component.literal("删除"), b -> {
                    if (selected < 0 || selected >= data.entries().size()) {
                        setStatus("先点一行选中", false);
                        return;
                    }
                    PacketDistributor.sendToServer(RestockActionPayload.remove(selected));
                    setStatus("已提交删除", true);
                })
                .bounds(left + PAD + 98, actionY, 40, 16).build();
        addRenderableWidget(remove);

        Button copy = Button.builder(Component.literal("复制"), b -> copyText())
                .bounds(left + panelW - PAD - 34, actionY, 30, 16)
                .tooltip(Tooltip.create(Component.literal("复制纯文本清单（Ctrl+C）")))
                .build();
        addRenderableWidget(copy);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        int done = 0;
        long needed = 0;
        for (RestockListPayload.Entry entry : data.entries()) {
            if (entry.done()) done++;
            needed += entry.needed();
        }
        graphics.drawString(font, "补料清单 · " + data.entries().size() + " 项 · 已备 "
                + done + " · 共 " + needed + " 件", left + PAD, top + 6, 0xFFFFFF, false);

        hoveredHint = "";
        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        if (data.entries().isEmpty()) {
            graphics.drawString(font, "清单是空的：在整单精算面板点「→补料清单」导入缺口",
                    left + PAD, listTop + 10, 0x9E9E9E, false);
            graphics.drawString(font, "也可以从合成树按 E 再做一次精算",
                    left + PAD, listTop + 24, 0x7F7F7F, false);
        }
        int y = listTop + 2 - scroll;
        for (int i = 0; i < data.entries().size(); i++) {
            RestockListPayload.Entry entry = data.entries().get(i);
            if (y + ROW > listTop && y < listBottom) {
                drawEntry(graphics, entry, y, i, mouseX, mouseY);
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "点行打勾 · 右键看材料定位 · Esc 返回";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, listBottom + 6, statusUntil > System.currentTimeMillis()
                        ? 0x55FF55 : 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);

        if (!hoveredHint.isEmpty()) {
            graphics.renderTooltip(font, Component.literal(hoveredHint), mouseX, mouseY);
        }
    }

    private void drawEntry(GuiGraphics graphics, RestockListPayload.Entry entry,
                           int y, int index, int mouseX, int mouseY) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        graphics.fill(x, y, right, y + ROW - 1,
                index == selected ? 0xFF2C3C50 : 0xFF242424);

        int boxX = x + 4;
        int boxY = y + 7;
        graphics.fill(boxX, boxY, boxX + 10, boxY + 10, 0xFF111111);
        graphics.fill(boxX + 1, boxY + 1, boxX + 9, boxY + 9,
                entry.done() ? 0xFF55AA55 : 0xFF444444);
        if (entry.done()) graphics.drawString(font, "✓", boxX + 2, boxY + 1, 0xFFFFFF, false);

        graphics.renderItem(entry.stack(), x + 18, y + 3);
        int nameColor = entry.done() ? 0x777777 : 0xFFFFFF;
        graphics.drawString(font,
                font.plainSubstrByWidth(entry.stack().getHoverName().getString(), panelW - 110),
                x + 38, y + 8, nameColor, false);
        String amount = "×" + entry.needed();
        graphics.drawString(font, amount, right - font.width(amount) - 4, y + 8,
                entry.done() ? 0x666666 : 0xFFFF55, false);

        if (!entry.hint().isEmpty()
                && mouseX >= x && mouseX <= right && mouseY >= y && mouseY < y + ROW) {
            hoveredHint = entry.stack().getHoverName().getString() + "：" + entry.hint();
        }
    }

    /** 服务端回包后原地刷新，不重开界面。 */
    public void onList(RestockListPayload payload) {
        data = payload;
        if (selected >= data.entries().size()) selected = -1;
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    private void copyText() {
        if (minecraft == null) return;
        StringBuilder sb = new StringBuilder("[补料清单]\n");
        int done = 0;
        for (RestockListPayload.Entry entry : data.entries()) {
            sb.append(entry.done() ? "[✓] " : "[ ] ")
                    .append(entry.stack().getHoverName().getString())
                    .append(" × ").append(entry.needed());
            if (!entry.hint().isEmpty()) sb.append(" · ").append(entry.hint());
            sb.append('\n');
            if (entry.done()) done++;
        }
        sb.append("已备 ").append(done).append('/').append(data.entries().size()).append('\n');
        minecraft.keyboardHandler.setClipboard(sb.toString());
        setStatus("已复制补料清单", true);
    }

    private void setStatus(String text, boolean ok) {
        status = text;
        statusUntil = System.currentTimeMillis() + 2200;
    }

    private int maxScroll() {
        return Math.max(0, data.entries().size() * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= listTop && mouseY < listBottom) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW);
            if (index >= 0 && index < data.entries().size()) {
                selected = index;
                PacketDistributor.sendToServer(RestockActionPayload.toggle(index));
                return true;
            }
        }
        // 右键：查看材料定位（不切换勾选）
        if (button == 1 && mouseY >= listTop && mouseY < listBottom && minecraft != null) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW);
            if (index >= 0 && index < data.entries().size()) {
                var entry = data.entries().get(index);
                minecraft.setScreen(new MaterialLocatorScreen(entry.stack(),
                        "需 " + entry.needed(), this));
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
        if (keyCode == GLFW.GLFW_KEY_R) {
            PacketDistributor.sendToServer(RestockActionPayload.open());
            return true;
        }
        return switch (keyCode) {
            case GLFW.GLFW_KEY_DOWN -> {
                if (selected < data.entries().size() - 1) selected++;
                scroll = Mth.clamp(scroll + ROW, 0, maxScroll());
                yield true;
            }
            case GLFW.GLFW_KEY_UP -> {
                if (selected > 0) selected--;
                scroll = Mth.clamp(scroll - ROW, 0, maxScroll());
                yield true;
            }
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
