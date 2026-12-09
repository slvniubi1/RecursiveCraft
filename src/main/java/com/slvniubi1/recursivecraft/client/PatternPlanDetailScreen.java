package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.PatternPlan;
import com.slvniubi1.recursivecraft.network.PlansToListPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * 单份样板方案的详情（0.16）：逐条显示「产出 / 输入」，可复制单条或整份 JSON。
 */
public final class PatternPlanDetailScreen extends RcScreen {

    private static final int MAX_WIDTH = 460;
    private static final int MAX_HEIGHT = 320;
    private static final int ROW = 34;
    private static final int PAD = 10;

    private final PatternPlan.Plan plan;
    private final Screen parent;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private int hovered = -1;
    private int hoveredX;
    private int hoveredY;
    private String status = "";
    private long statusUntil;

    public PatternPlanDetailScreen(PatternPlan.Plan plan, Screen parent) {
        super(Component.literal("方案详情"));
        this.plan = plan;
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(160, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 44;
        listBottom = top + panelH - 24;

        Button toList = Button.builder(Component.literal("→清单"), b -> {
                    PacketDistributor.sendToServer(
                            PlansToListPayload.of(List.of(plan.name()), false));
                    status = "已提交合并进清单";
                    statusUntil = System.currentTimeMillis() + 2200;
                })
                .bounds(left + PAD, top + 23, 80, 15)
                .tooltip(Tooltip.create(Component.literal("把这份方案的目标加进合成清单")))
                .build();
        addRenderableWidget(toList);

        Button submit = Button.builder(Component.literal("清单+提交"), b -> {
                    PacketDistributor.sendToServer(
                            PlansToListPayload.of(List.of(plan.name()), true));
                    status = "已提交合并+自动合成";
                    statusUntil = System.currentTimeMillis() + 2200;
                })
                .bounds(left + PAD + 86, top + 23, 100, 15)
                .tooltip(Tooltip.create(Component.literal("加进清单后立刻整单提交 RS")))
                .build();
        addRenderableWidget(submit);

        if (panelW >= 360) {
            Button copy = Button.builder(Component.literal("复制整份"), b -> copyAll())
                    .bounds(left + panelW - PAD - 48, top + 23, 46, 15)
                    .tooltip(Tooltip.create(Component.literal("复制整份方案的 JSON（Ctrl+C）")))
                    .build();
            addRenderableWidget(copy);
        }

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        graphics.drawString(font, font.plainSubstrByWidth(plan.name(), panelW - 70),
                left + PAD, top + 6, 0xFFFFFF, false);
        String sub = "目标 " + display(plan.target()) + " × " + plan.targetCount()
                + " · " + plan.suggestions().size() + " 条建议";
        graphics.drawString(font, font.plainSubstrByWidth(sub, panelW - 20),
                left + PAD, top + 25, 0x9E9E9E, false);

        hovered = -1;
        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        int y = listTop + 2 - scroll;
        for (int i = 0; i < plan.suggestions().size(); i++) {
            PatternPlan.Suggestion suggestion = plan.suggestions().get(i);
            if (y + ROW > listTop && y < listBottom) {
                drawSuggestion(graphics, suggestion, y, mouseX, mouseY, i);
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "点击一条复制它的文本 · Esc 返回方案库";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, listBottom + 6, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);

        if (hovered >= 0 && hovered < plan.suggestions().size()) {
            graphics.renderTooltip(font, Component.literal(tooltip(plan.suggestions().get(hovered))),
                    hoveredX, hoveredY);
        }
    }

    private void drawSuggestion(GuiGraphics graphics, PatternPlan.Suggestion suggestion,
                                int y, int mouseX, int mouseY, int index) {
        int x = left + PAD;
        int right = left + panelW - PAD;
        boolean over = mouseX >= x && mouseX <= right && mouseY >= y && mouseY < y + ROW;
        graphics.fill(x, y, right, y + ROW - 1, over ? 0xFF2E2A20 : 0xFF242424);
        if (over) {
            hovered = index;
            hoveredX = mouseX;
            hoveredY = mouseY;
        }
        String head = "#" + (index + 1) + "  " + display(suggestion.output())
                + " × " + suggestion.outputCount();
        graphics.drawString(font, font.plainSubstrByWidth(head, panelW - 30),
                x + 4, y + 3, 0xFFFFFF, false);
        graphics.drawString(font, font.plainSubstrByWidth("工作站：" + suggestion.station(), panelW - 30),
                x + 4, y + 14, 0x8FD8FF, false);

        StringBuilder inputs = new StringBuilder("输入：");
        for (PatternPlan.Ingredient ing : suggestion.inputs()) {
            inputs.append(display(ing.item())).append('×').append(ing.count()).append('、');
        }
        if (!suggestion.inputs().isEmpty()) inputs.setLength(inputs.length() - 1);
        else inputs.append("—");
        graphics.drawString(font, font.plainSubstrByWidth(inputs.toString(), panelW - 30),
                x + 4, y + 25, 0xFFAA66, false);
    }

    private String tooltip(PatternPlan.Suggestion suggestion) {
        StringBuilder sb = new StringBuilder();
        sb.append("产出 ").append(display(suggestion.output())).append(" × ")
                .append(suggestion.outputCount());
        sb.append("\n工作站 ").append(suggestion.station());
        sb.append("\n目标 ").append(display(suggestion.target())).append(" × ")
                .append(suggestion.targetCount());
        if (!suggestion.recipeId().isEmpty()) sb.append("\n配方 ").append(suggestion.recipeId());
        return sb.toString();
    }

    private void copyAll() {
        if (minecraft == null) return;
        minecraft.keyboardHandler.setClipboard(PatternPlan.toJson(plan));
        status = "已复制整份方案 JSON";
        statusUntil = System.currentTimeMillis() + 2200;
    }

    private int maxScroll() {
        return Math.max(0, plan.suggestions().size() * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= listTop && mouseY < listBottom && minecraft != null) {
            int index = (int) ((mouseY - listTop - 2 + scroll) / ROW);
            if (index >= 0 && index < plan.suggestions().size()) {
                PatternPlan.Suggestion s = plan.suggestions().get(index);
                StringBuilder text = new StringBuilder("样板：产出 ")
                        .append(display(s.output())).append(" × ").append(s.outputCount());
                for (PatternPlan.Ingredient ing : s.inputs()) {
                    text.append("；输入 ").append(display(ing.item())).append(" × ").append(ing.count());
                }
                minecraft.keyboardHandler.setClipboard(text.toString());
                status = "已复制第 " + (index + 1) + " 条建议";
                statusUntil = System.currentTimeMillis() + 2200;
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
            copyAll();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** 方案里存的是注册名，显示时交给客户端按本机语言渲染。 */
    private static String display(String id) {
        try {
            net.minecraft.world.item.Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.parse(id));
            if (item != net.minecraft.world.item.Items.AIR) {
                return new net.minecraft.world.item.ItemStack(item).getHoverName().getString();
            }
        } catch (RuntimeException ignored) {
            // 坏 id 就显示原文
        }
        return id;
    }
}
