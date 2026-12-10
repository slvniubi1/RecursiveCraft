package com.slvniubi1.recursivecraft.client;

import com.refinedmods.refinedstorage.common.api.grid.view.GridResource;
import com.refinedmods.refinedstorage.common.grid.screen.AbstractGridScreen;
import com.refinedmods.refinedstorage.common.grid.view.ItemGridResource;
import com.slvniubi1.recursivecraft.RecursiveCraft;
import com.slvniubi1.recursivecraft.network.CraftListActionPayload;
import com.slvniubi1.recursivecraft.network.RequestCraftTreePayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 把合成树入口接进 Refined Storage 的网格界面。
 *
 * <ul>
 *   <li>网格右侧一个「Recursive Craft」按钮，点开统一入口菜单（0.26 起）</li>
 *   <li>鼠标悬停物品后按 <b>R</b> 直接打开合成树，按 <b>T</b> 打开任务面板，
 *       <b>H</b> 打开帮助</li>
 * </ul>
 *
 * <p>RS 的 {@code getCurrentGridResource()} 只在鼠标位于物品格上时有效，
 * 所以在每帧渲染时缓存「最后一次悬停的物品」，点击按钮/按 R 时复用。</p>
 */
@EventBusSubscriber(modid = RecursiveCraft.MOD_ID, value = Dist.CLIENT)
public final class RsGridIntegration {

    private static final Map<Screen, ItemStack> LAST_HOVERED = new WeakHashMap<>();

    private RsGridIntegration() {}

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof AbstractGridScreen<?> grid) {
            // 0.26：三个侧边按钮合并成一个统一入口，小屏幕不会被挤出
            grid.addSideButton(new RcMainSideButton(() -> openMenu(grid)));
        }
    }

    /** 打开统一入口菜单：合成树 / 清单 / 任务 / 工作站 / 帮助。 */
    private static void openMenu(AbstractGridScreen<?> grid) {
        Minecraft client = Minecraft.getInstance();
        List<MainMenuScreen.Item> items = List.of(
                new MainMenuScreen.Item("合成树", new ItemStack(net.minecraft.world.item.Items.CRAFTING_TABLE),
                        "R", () -> openForLastHovered(grid)),
                new MainMenuScreen.Item("合成清单", new ItemStack(net.minecraft.world.item.Items.CHEST),
                        "2", RsGridIntegration::openList),
                new MainMenuScreen.Item("自动合成任务", new ItemStack(net.minecraft.world.item.Items.CLOCK),
                        "T", RsGridIntegration::openTasks),
                new MainMenuScreen.Item("远程终端", new ItemStack(net.minecraft.world.item.Items.COMPASS),
                        "4", () -> WorkstationScreen.open(grid)),
                new MainMenuScreen.Item("模组机器管理", new ItemStack(net.minecraft.world.item.Items.ANVIL),
                        "6", () -> MachineWorkstationScreen.open(grid)),
                new MainMenuScreen.Item("机器任务", new ItemStack(net.minecraft.world.item.Items.HOPPER),
                        "7", () -> MachineTasksScreen.open(grid)),
                new MainMenuScreen.Item("帮助与快捷键", new ItemStack(net.minecraft.world.item.Items.BOOK),
                        "5", () -> client.setScreen(new HelpScreen(grid))));
        client.setScreen(new MainMenuScreen(grid, items));
    }

    @SubscribeEvent
    public static void onRender(ScreenEvent.Render.Post event) {
        if (!(event.getScreen() instanceof AbstractGridScreen<?> grid)) return;

        GridResource resource = grid.getCurrentGridResource();
        if (resource instanceof ItemGridResource item && !item.getItemStack().isEmpty()) {
            LAST_HOVERED.put(grid, item.getItemStack().copy());
        }
    }

    @SubscribeEvent
    public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (event.getKeyCode() == GLFW.GLFW_KEY_T) {
            if (!(event.getScreen() instanceof AbstractGridScreen<?>)) return;
            if (event.getScreen().getFocused() instanceof net.minecraft.client.gui.components.EditBox) return;
            openTasks();
            event.setCanceled(true);
            return;
        }
        if (event.getKeyCode() == GLFW.GLFW_KEY_H) {
            if (!(event.getScreen() instanceof AbstractGridScreen<?>)) return;
            if (event.getScreen().getFocused() instanceof net.minecraft.client.gui.components.EditBox) return;
            Minecraft.getInstance().setScreen(new HelpScreen(event.getScreen()));
            event.setCanceled(true);
            return;
        }
        if (event.getKeyCode() != GLFW.GLFW_KEY_R) return;
        if (!(event.getScreen() instanceof AbstractGridScreen<?> grid)) return;
        // 只在搜索框里打字时让出 R；按钮获得焦点不应阻止快捷键
        if (event.getScreen().getFocused() instanceof net.minecraft.client.gui.components.EditBox) return;

        ItemStack stack = LAST_HOVERED.get(grid);
        if (stack == null || stack.isEmpty()) return;

        request(stack);
        event.setCanceled(true);
    }

    private static void openForLastHovered(AbstractGridScreen<?> grid) {
        ItemStack stack = LAST_HOVERED.get(grid);
        if (stack == null || stack.isEmpty()) {
            if (Minecraft.getInstance().player != null) {
                Minecraft.getInstance().player.displayClientMessage(
                        Component.literal("先把鼠标悬停在 RS 里的物品上，再点这个按钮")
                                .withStyle(ChatFormatting.GRAY), true);
            }
            return;
        }
        request(stack);
    }

    private static void request(ItemStack stack) {
        // 从网格打开是新的根：清掉上一次的下钻历史
        ClientTreeHook.reset();
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(new RequestCraftTreePayload(stack.copy(), 1));
    }

    /** 打开合成清单（多目标合并树）。 */
    private static void openList() {
        ClientTreeHook.reset();
        ClientTreeHook.beginRequest();
        PacketDistributor.sendToServer(CraftListActionPayload.open());
    }

    /** 打开自动合成任务面板（0.18）。 */
    private static void openTasks() {
        ClientTreeHook.requestTasks(Minecraft.getInstance().screen);
    }
}
