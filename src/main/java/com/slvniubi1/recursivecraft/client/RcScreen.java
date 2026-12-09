package com.slvniubi1.recursivecraft.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * RecursiveCraft 所有界面的公共基类。
 *
 * <p>1.21.1 的 {@link Screen#render} 内部会自行调用一次 {@link #renderBackground}，
 * 而本模组的界面又在 {@code render} 开头手工调用了一次。两次调用叠在一起的结果是：
 * <ol>
 *   <li>第一次：模糊世界画面，叠一层 {@code 0xC0101010} 深色；</li>
 *   <li>接着画面板、文字、物品图标；</li>
 *   <li>第二次（来自 {@code super.render}）：把「世界 + 面板 + 文字」整帧再模糊一遍——
 *       菜单模糊开启（默认 5）时整个界面糊成一片；</li>
 *   <li>再叠一层深色遮罩，界面整体发暗。</li>
 * </ol>
 *
 * <p>这里用一个「本帧已画过背景」的标记挡掉重复调用：首次调用真正绘制，
 * {@code super.render} 里的那次直接跳过。模糊关闭时同样生效，只是表现为去掉多余的一层遮罩。
 */
public abstract class RcScreen extends Screen {

    private boolean backgroundPainted;

    protected RcScreen(Component title) {
        super(title);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (backgroundPainted) {
            return;
        }
        backgroundPainted = true;
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 子类在 render 末尾调用 super.render，这里负责渲染控件并结束本帧
        super.render(graphics, mouseX, mouseY, partialTick);
        backgroundPainted = false;
    }

    @Override
    protected void init() {
        super.init();
        backgroundPainted = false;
    }
}
