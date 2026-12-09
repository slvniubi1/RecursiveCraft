package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftTreePayload;
import com.slvniubi1.recursivecraft.network.MaterialLocator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * 材料定位（0.27）。
 *
 * <p>点精算 / 补料清单里的一种缺口材料，这里从当前合成树里找出：它出现在哪几步、
 * 它自己能不能合成、用什么配方；再给出来源提示与注册名。提供一个「复制 @id」按钮——
 * JEI / REI 的搜索框都支持 {@code @注册名} 精确过滤，粘贴即可查看该物品的配方与用法。</p>
 *
 * <p>不硬依赖 JEI / REI：只检测安装状态给出对应提示，不进行反射调用或接口引用，
 * 没装查看器的玩家同样能用「树中定位」与复制功能。</p>
 */
public final class MaterialLocatorScreen extends RcScreen {

    private static final int MAX_WIDTH = 470;
    private static final int MAX_HEIGHT = 330;
    private static final int PAD = 10;
    private static final int ROW = 16;

    private final Screen parent;
    private final ItemStack stack;
    private final String amountLabel;
    private final MaterialLocator.Located located;
    private final boolean jei;
    private final boolean rei;

    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private String status = "";
    private long statusUntil;

    public MaterialLocatorScreen(ItemStack stack, String amountLabel, Screen parent) {
        super(Component.literal("材料定位"));
        this.stack = stack.copy();
        this.amountLabel = amountLabel == null ? "" : amountLabel;
        this.parent = parent;
        CraftTreePayload tree = ClientTreeHook.currentTree();
        this.located = tree == null || stack.isEmpty()
                ? new MaterialLocator.Located(this.stack, "", "", List.of(),
                        null, "", "", CraftTreePayload.PATTERN_UNKNOWN, List.of())
                : MaterialLocator.of(tree, stack.getItem());
        this.jei = ModList.get().isLoaded("jei");
        this.rei = ModList.get().isLoaded("rei");
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(200, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 96;
        listBottom = top + panelH - 24;

        int btnY = top + panelH - 20;
        Button copy = Button.builder(Component.literal("复制 @id"), b -> copyQuery())
                .bounds(left + PAD, btnY, 66, 15)
                .tooltip(Tooltip.create(Component.literal(
                        "复制查看器可识别的查询词，粘贴到 JEI / REI 搜索框即可查看配方与用法")))
                .build();
        addRenderableWidget(copy);

        Button locate = Button.builder(Component.literal("树中定位"), b -> locateInTree())
                .bounds(left + PAD + 72, btnY, 66, 15)
                .tooltip(Tooltip.create(Component.literal("回到合成树并搜索该材料（J）")))
                .build();
        addRenderableWidget(locate);

        String backLabel = "返回";
        Button back = Button.builder(Component.literal(backLabel), b -> onClose())
                .bounds(left + panelW - PAD - 40, btnY, 40, 15).build();
        addRenderableWidget(back);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF0101010);

        graphics.drawString(font, located.stack().getHoverName().copy()
                        .withStyle(net.minecraft.ChatFormatting.GOLD),
                left + PAD, top + 8, 0xFFFFFF, false);
        graphics.renderItem(located.stack(), left + PAD, top + 22);
        if (!amountLabel.isEmpty()) {
            graphics.drawString(font, amountLabel, left + PAD + 22, top + 26, 0xFFFF55, false);
        }

        String hint = located.hint();
        if (!hint.isEmpty()) {
            graphics.drawString(font, font.plainSubstrByWidth("来源：" + hint, panelW - PAD * 2),
                    left + PAD, top + 46, 0x9ED8FF, false);
        }
        graphics.drawString(font, font.plainSubstrByWidth("ID：" + located.itemId(), panelW - PAD * 2),
                left + PAD, top + 60, 0x8E8E8E, false);

        String viewers;
        if (jei || rei) {
            StringBuilder found = new StringBuilder("查看器：");
            if (jei) found.append("JEI");
            if (jei && rei) found.append(" + ");
            if (rei) found.append("REI");
            found.append(" 已安装 · 点「复制 @id」粘贴到搜索框");
            viewers = found.toString();
        } else {
            viewers = "未检测到 JEI / REI · 仍可复制 ID 或回树定位";
        }
        graphics.drawString(font, font.plainSubstrByWidth(viewers, panelW - PAD * 2),
                left + PAD, top + 74, jei || rei ? 0x55FF55 : 0x9E9E9E, false);

        int y = listTop - 2 - scroll;
        // 被用到的步骤
        graphics.drawString(font, "用到这一步的材料（" + located.uses().size() + "）",
                left + PAD, y, 0xFFFFAA, false);
        y += ROW;
        if (located.uses().isEmpty()) {
            graphics.drawString(font, "树里没有步骤把它当原料", left + PAD + 6, y, 0x7F7F7F, false);
            y += ROW;
        } else {
            for (MaterialLocator.Use use : located.uses()) {
                if (y >= listTop && y < listBottom) {
                    String line = "· 深度 " + use.depth() + " → "
                            + use.product().getHoverName().getString()
                            + (use.station().isEmpty() ? "" : " @" + use.station())
                            + " ×" + use.inputCount();
                    graphics.drawString(font, font.plainSubstrByWidth(line, panelW - PAD * 2),
                            left + PAD + 4, y, 0xDDDDDD, false);
                }
                y += ROW;
            }
        }

        // 产出配方
        y += 4;
        graphics.drawString(font, "它自己能否合成", left + PAD, y, 0xFFFFAA, false);
        y += ROW;
        if (!located.producedInTree()) {
            graphics.drawString(font, "树里没有合成它的步骤（视为基础材料）",
                    left + PAD + 6, y, 0x55FF55, false);
        } else {
            String prod = located.producer().getHoverName().getString()
                    + (located.producerStation().isEmpty() ? "" : " @" + located.producerStation());
            graphics.drawString(font, font.plainSubstrByWidth(prod, panelW - PAD * 2),
                    left + PAD + 6, y, 0xFFFFFF, false);
            y += ROW;
            StringBuilder ing = new StringBuilder("原料：");
            for (ItemStack item : located.producerIngredients()) {
                if (ing.length() > 6) ing.append("、");
                ing.append(item.getHoverName().getString()).append('×').append(item.getCount());
            }
            graphics.drawString(font, font.plainSubstrByWidth(ing.toString(), panelW - PAD * 2),
                    left + PAD + 6, y, 0xBBBBBB, false);
        }

        String msg = System.currentTimeMillis() < statusUntil ? status : "";
        if (!msg.isEmpty()) {
            graphics.drawString(font, font.plainSubstrByWidth(msg, panelW - PAD * 2),
                    left + PAD, top + panelH - 33, 0x55FF55, false);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void copyQuery() {
        if (minecraft == null || located.itemId().isEmpty()) return;
        minecraft.keyboardHandler.setClipboard(MaterialLocator.viewerQuery(stack.getItem()));
        setStatus("已复制 " + MaterialLocator.viewerQuery(stack.getItem()));
    }

    private void locateInTree() {
        if (minecraft == null) return;
        minecraft.setScreen(parent);
        if (parent instanceof CraftTreeScreen tree) {
            tree.focusSearch(located.stack().getHoverName().getString());
        }
    }

    private void setStatus(String text) {
        this.status = text;
        this.statusUntil = System.currentTimeMillis() + 2200;
    }

    private int maxScroll() {
        int rows = 3 + located.uses().size() + 4;
        return Math.max(0, rows * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll = Mth.clamp(scroll - (int) (vertical * ROW), 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_J) {
            locateInTree();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            copyQuery();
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
}
