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

/** RS 网格界面右侧的「自动合成任务」按钮（0.18）。 */
public final class TasksSideButton extends AbstractSideButtonWidget {

    private static final MutableComponent TITLE = Component.literal("自动合成任务");

    public TasksSideButton(Runnable onPress) {
        super(button -> onPress.run());
    }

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
        return List.of(Component.literal("查看进度 / 取消").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        boolean hoveredNow = isHovered();
        graphics.fill(x, y, x + width, y + height, hoveredNow ? 0xFF5C5C5C : 0xFF333333);
        graphics.renderItem(new ItemStack(Items.CLOCK), x + 1, y + 1);

        if (hoveredNow) {
            graphics.renderComponentTooltip(Minecraft.getInstance().font,
                    List.of(TITLE.copy(),
                            Component.literal("当前网格网络的自动合成任务")
                                    .withStyle(ChatFormatting.GRAY),
                            Component.literal("每 2 秒自动刷新，可一键取消全部")
                                    .withStyle(ChatFormatting.DARK_GRAY)),
                    mouseX, mouseY);
        }
    }
}
