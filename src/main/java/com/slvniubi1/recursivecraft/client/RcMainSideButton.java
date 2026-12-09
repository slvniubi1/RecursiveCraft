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
 * RS 网格界面右侧的**统一入口按钮**（0.26）。
 *
 * <p>原来合成树 / 清单 / 任务占三个侧边按钮，小分辨率或大 UI 缩放下容易被挤出屏幕。
 * 这里合成一个：点开是一个小菜单，四个入口都在里面。R / T / H 快捷键仍可直接用。</p>
 */
public final class RcMainSideButton extends AbstractSideButtonWidget {

    private static final MutableComponent TITLE = Component.literal("Recursive Craft");

    public RcMainSideButton(Runnable onPress) {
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
        return List.of(Component.literal("合成树 / 清单 / 任务 / 工作站").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        boolean hoveredNow = isHovered();
        graphics.fill(x, y, x + width, y + height, hoveredNow ? 0xFF5C5C5C : 0xFF333333);
        graphics.renderItem(new ItemStack(Items.CRAFTING_TABLE), x + 1, y + 1);

        if (hoveredNow) {
            graphics.renderComponentTooltip(Minecraft.getInstance().font,
                    List.of(TITLE.copy(),
                            Component.literal("点开选择：合成树 / 合成清单 / 自动合成任务 / 工作站管理 / 帮助")
                                    .withStyle(ChatFormatting.GRAY),
                            Component.literal("快捷键 R 合成树 · T 任务 · H 帮助 · 1–5 选择")
                                    .withStyle(ChatFormatting.DARK_GRAY)),
                    mouseX, mouseY);
        }
    }
}
