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

/**
 * RS 网格界面右侧的「合成清单」按钮（0.10）。
 *
 * <p>清单是跨物品的：先把铁镐、火把、箱子逐个加进去，再一次性看合并后的
 * 材料缺口，所以入口不能挂在某个悬停物品上，单独一个按钮最直接。</p>
 */
public final class CraftListSideButton extends AbstractSideButtonWidget {

    private static final MutableComponent TITLE = Component.literal("合成清单");

    public CraftListSideButton(Runnable onPress) {
        super(button -> onPress.run());
    }

    /** 自绘图标，仍需实现抽象方法 */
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
        return List.of(Component.literal("多目标合并").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        boolean hoveredNow = isHovered();

        graphics.fill(x, y, x + width, y + height, hoveredNow ? 0xFF5C5C5C : 0xFF333333);
        graphics.renderItem(new ItemStack(Items.CHEST), x + 1, y + 1);

        if (hoveredNow) {
            graphics.renderComponentTooltip(Minecraft.getInstance().font,
                    List.of(TITLE.copy(),
                            Component.literal("把多个目标合并成一张材料总账单")
                                    .withStyle(ChatFormatting.GRAY),
                            Component.literal("在合成树里点「＋清单」添加")
                                    .withStyle(ChatFormatting.DARK_GRAY)),
                    mouseX, mouseY);
        }
    }
}
