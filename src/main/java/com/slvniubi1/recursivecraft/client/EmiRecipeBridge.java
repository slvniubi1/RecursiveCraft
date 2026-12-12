package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.network.RequestCraftTreePayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * EMI 配方页的 Recursive Craft 按钮（0.37）。
 *
 * <p>EMI 是可选依赖，这里不链接任何 dev.emi 类；只在客户端事件里按屏幕类名识别
 * EMI 的 RecipeScreen，用反射读取鼠标悬停的 EmiIngredient。按钮绘制在屏幕右上角，
 * 悬停到配方产物后点击即可生成合成树。EMI 未安装、类结构变化或没有悬停物品时
 * 整个处理器静默跳过。</p>
 */
@EventBusSubscriber(modid = RecursiveCraft.MOD_ID, value = Dist.CLIENT)
public final class EmiRecipeBridge {

    private static final String EMI_RECIPE_SCREEN = "dev.emi.emi.screen.RecipeScreen";
    private static final int BUTTON_SIZE = 16;

    private EmiRecipeBridge() {}

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        Screen screen = event.getScreen();
        if (!isEmiRecipeScreen(screen)) return;
        if (!hasHoveredItem(screen)) return;
        int x = buttonX(screen);
        int y = buttonY(screen);
        GuiGraphics graphics = event.getGuiGraphics();
        graphics.fill(x, y, x + BUTTON_SIZE, y + BUTTON_SIZE, 0xF01A2B24);
        graphics.fill(x, y, x + BUTTON_SIZE, y + 1, 0xFF77DCC0);
        graphics.drawString(Minecraft.getInstance().font, "RC", x + 3, y + 4,
                0xFFE0EEE6, false);
    }

    @SubscribeEvent
    public static void onMouse(ScreenEvent.MouseButtonPressed.Pre event) {
        Screen screen = event.getScreen();
        if (!isEmiRecipeScreen(screen) || event.getButton() != 0) return;
        int x = buttonX(screen);
        int y = buttonY(screen);
        int mouseX = (int) event.getMouseX();
        int mouseY = (int) event.getMouseY();
        if (mouseX < x || mouseX >= x + BUTTON_SIZE || mouseY < y || mouseY >= y + BUTTON_SIZE) {
            return;
        }
        event.setCanceled(true);
        ItemStack target = hoveredItem(screen);
        if (target.isEmpty()) {
            message("把鼠标悬停在 EMI 配方产物上，再点 RC");
            return;
        }
        ClientTreeHook.reset();
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(new RequestCraftTreePayload(target.copy(), 1));
    }

    private static boolean isEmiRecipeScreen(Screen screen) {
        return screen != null && EMI_RECIPE_SCREEN.equals(screen.getClass().getName());
    }

    private static int buttonX(Screen screen) {
        return Math.max(4, screen.width - BUTTON_SIZE - 6);
    }

    private static int buttonY(Screen screen) {
        return 6;
    }

    private static boolean hasHoveredItem(Screen screen) {
        return !hoveredItem(screen).isEmpty();
    }

    private static ItemStack hoveredItem(Screen screen) {
        try {
            Method hovered = screen.getClass().getMethod("getHoveredStack");
            Object ingredient = hovered.invoke(screen);
            if (ingredient == null) return ItemStack.EMPTY;
            Method getStacks = ingredient.getClass().getMethod("getEmiStacks");
            Object rawStacks = getStacks.invoke(ingredient);
            List<?> stacks = rawStacks instanceof List<?> list ? list
                    : rawStacks instanceof Iterable<?> iterable ? copy(iterable) : List.of();
            for (Object stack : stacks) {
                if (stack == null) continue;
                Method getItemStack = stack.getClass().getMethod("getItemStack");
                Object raw = getItemStack.invoke(stack);
                if (raw instanceof ItemStack item && !item.isEmpty()) return item.copy();
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // EMI 版本差异或没有悬停物品：静默隐藏按钮。
        }
        return ItemStack.EMPTY;
    }

    private static List<Object> copy(Iterable<?> source) {
        List<Object> values = new ArrayList<>();
        for (Object value : source) values.add(value);
        return values;
    }

    private static void message(String text) {
        if (Minecraft.getInstance().player != null) {
            Minecraft.getInstance().player.displayClientMessage(
                    Component.literal(text).withStyle(ChatFormatting.GRAY), true);
        }
    }
}
