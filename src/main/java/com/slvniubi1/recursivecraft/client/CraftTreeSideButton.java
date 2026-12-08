package com.slvniubi1.recursivecraft.client;

import com.refinedmods.refinedstorage.common.support.widget.AbstractSideButtonWidget;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.function.Supplier;

/**
 * RS 网格界面右侧的「合成树」按钮。
 *
 * <p>外观是 18×18 的深色方块；有悬停物品时直接画那个物品，
 * 玩家一眼就能确认「点下去会展开什么」。</p>
 */
public final class CraftTreeSideButton extends AbstractSideButtonWidget {

    private static final MutableComponent TITLE = Component.literal("合成树");

    private final Supplier<ItemStack> hovered;

    public CraftTreeSideButton(Supplier<ItemStack> hovered, Runnable onPress) {
        super(button -> onPress.run());
        this.hovered = hovered;
    }

    /** 自绘，不依赖 RS 的图标资源；仍需实现抽象方法 */
    @Override
    protected ResourceLocation getSprite() {
        return ResourceLocation.withDefaultNamespace("widget/button");
    }

    @Override
    protected MutableComponent getTitle() {
        return TITLE.copy();
    }

    @Override
    protected List<MutableComponent> getSubText() {
        return List.of(Component.literal("R").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        boolean hoveredNow = isHovered();

        graphics.fill(x, y, x + width, y + height, hoveredNow ? 0xFF5C5C5C : 0xFF333333);

        ItemStack stack = hovered == null ? ItemStack.EMPTY : hovered.get();
        graphics.renderItem(stack.isEmpty() ? new ItemStack(Items.CRAFTING_TABLE) : stack, x + 1, y + 1);

        if (hoveredNow) {
            MutableComponent target = stack.isEmpty()
                    ? Component.literal("先把鼠标悬停在物品上").withStyle(ChatFormatting.GRAY)
                    : Component.literal("展开 ").withStyle(ChatFormatting.GRAY)
                            .append(stack.getHoverName().copy().withStyle(ChatFormatting.WHITE))
                            .append(Component.literal(" 的合成树").withStyle(ChatFormatting.GRAY));
            graphics.renderComponentTooltip(Minecraft.getInstance().font,
                    List.of(TITLE.copy(), target,
                            Component.literal("快捷键 R").withStyle(ChatFormatting.DARK_GRAY)),
                    mouseX, mouseY);
        }
    }
}
