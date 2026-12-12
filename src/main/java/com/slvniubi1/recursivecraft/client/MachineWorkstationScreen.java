package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.MachineWorkstationActionPayload;
import com.slvniubi1.recursivecraft.network.MachineWorkstationListPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** 模组机器管理界面；与 RS 网络绑定界面完全分离。 */
public final class MachineWorkstationScreen extends RcScreen {
    private static final int PANEL_W = 560;
    private static final int PANEL_H = 380;
    private static final int ROW_H = 28;
    private static final int VISIBLE = 8;

    private static MachineWorkstationScreen active;
    private final Screen parent;
    private List<MachineWorkstationListPayload.Entry> entries = List.of();
    private String selected = "";
    private String searchQuery = "";
    private String capabilityFilter = "全部";
    private EditBox searchBox;
    private int left, top, scroll;

    private MachineWorkstationScreen(Screen parent) {
        super(Component.literal("Recursive Craft · 模组机器"));
        this.parent = parent;
    }

    public static void open(Screen parent) {
        active = new MachineWorkstationScreen(parent);
        Minecraft.getInstance().setScreen(active);
        PacketDistributor.sendToServer(new MachineWorkstationActionPayload("list", ""));
    }

    public static void update(MachineWorkstationListPayload payload) {
        if (active == null || Minecraft.getInstance().screen != active) return;
        active.entries = payload.entries();
        active.selected = payload.selected();
        active.rebuild();
    }

    @Override
    protected void init() {
        left = (width - PANEL_W) / 2;
        top = (height - PANEL_H) / 2;
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        List<MachineWorkstationListPayload.Entry> filtered = filteredEntries();
        int max = Math.max(0, filtered.size() - VISIBLE);
        scroll = Math.max(0, Math.min(scroll, max));
        int visible = Math.min(VISIBLE, Math.max(0, filtered.size() - scroll));

        searchBox = new EditBox(font, left + 12, top + 54, 250, 18, Component.literal("搜索机器"));
        searchBox.setMaxLength(32);
        searchBox.setHint(Component.literal("名称 / 方块 ID"));
        searchBox.setValue(searchQuery);
        searchBox.setResponder(value -> {
            searchQuery = value;
            scroll = 0;
            int cursor = searchBox.getCursorPosition();
            rebuild();
            searchBox.setCursorPosition(Math.min(cursor, searchBox.getValue().length()));
            setFocused(searchBox);
        });
        addRenderableWidget(searchBox);
        addRenderableWidget(new RcButton(left + 268, top + 54, 118, 18,
                Component.literal("能力 · " + capabilityFilter), b -> {
            capabilityFilter = switch (capabilityFilter) {
                case "全部" -> "可执行";
                case "可执行" -> "远程GUI";
                case "远程GUI" -> "可读配方";
                default -> "全部";
            };
            scroll = 0;
            rebuild();
        }, RcButton.Kind.SECONDARY));

        for (int i = 0; i < visible; i++) {
            var entry = filtered.get(scroll + i);
            int y = top + 84 + i * ROW_H;
            Button openButton = new RcButton(left + 348, y + 4, 38, 20,
                    Component.literal("打开"), b -> PacketDistributor.sendToServer(
                    new MachineWorkstationActionPayload("open", entry.name())), RcButton.Kind.PRIMARY);
            openButton.active = entry.remoteGui();
            addRenderableWidget(openButton);
            addRenderableWidget(new RcButton(left + 390, y + 4, 38, 20,
                    Component.literal("状态"), b -> MachineStatusScreen.open(this, entry.name()),
                    RcButton.Kind.SECONDARY));
            addRenderableWidget(new RcButton(left + 432, y + 4, 38, 20,
                    Component.literal("选中"), b -> PacketDistributor.sendToServer(
                    new MachineWorkstationActionPayload("use", entry.name())), RcButton.Kind.SECONDARY));
            addRenderableWidget(new RcButton(left + 474, y + 4, 38, 20,
                    Component.literal("移除"), b -> PacketDistributor.sendToServer(
                    new MachineWorkstationActionPayload("remove", entry.name())), RcButton.Kind.DANGER));
        }

        addRenderableWidget(new RcButton(left + 12, top + PANEL_H - 30, 64, 20,
                Component.literal("刷新"), b -> PacketDistributor.sendToServer(
                new MachineWorkstationActionPayload("list", "")), RcButton.Kind.SECONDARY));
        addRenderableWidget(new RcButton(left + 82, top + PANEL_H - 30, 80, 20,
                Component.literal("机器任务"), b -> MachineTasksScreen.open(this),
                RcButton.Kind.SECONDARY));
        addRenderableWidget(new RcButton(left + PANEL_W - 80, top + PANEL_H - 30, 68, 20,
                Component.literal("关闭"), b -> onClose(), RcButton.Kind.GHOST));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        RcUi.panel(g, left, top, PANEL_W, PANEL_H);
        g.fill(left, top, left + PANEL_W, top + 50, RcTheme.HEADER);
        g.fill(left, top, left + PANEL_W, top + 2, RcTheme.ACCENT);
        g.fill(left, top + 50, left + PANEL_W, top + 51, RcTheme.BORDER);
        g.drawString(font, "机器集成中心", left + 12, top + 9, RcTheme.TEXT, true);
        g.drawString(font, "RECURSIVE CRAFT", left + PANEL_W - 12 - font.width("RECURSIVE CRAFT"),
                top + 9, RcTheme.ACCENT, true);
        List<MachineWorkstationListPayload.Entry> filtered = filteredEntries();
        g.drawString(font, "已绑定 " + entries.size() + " / 32", left + 12, top + 26,
                RcTheme.MUTED, false);
        g.drawString(font, "筛选 " + filtered.size() + " 台", left + 396, top + 26,
                RcTheme.MUTED, false);

        g.drawString(font, "机器", left + 12, top + 75, RcTheme.ACCENT, true);
        g.drawString(font, "能力", left + 190, top + 75, RcTheme.MUTED, false);
        if (filtered.isEmpty()) {
            RcUi.empty(g, font, left + 12, top + 150, PANEL_W - 24,
                    searchQuery.isBlank() ? "还没有绑定机器" : "没有符合条件的机器");
        }

        int visible = Math.min(VISIBLE, Math.max(0, filtered.size() - scroll));
        for (int i = 0; i < visible; i++) {
            var entry = filtered.get(scroll + i);
            int y = top + 84 + i * ROW_H;
            boolean current = entry.name().equalsIgnoreCase(selected);
            boolean hovered = mouseX >= left + 8 && mouseX <= left + PANEL_W - 8
                    && mouseY >= y && mouseY < y + ROW_H;
            int bg = current ? 0xFF244638 : hovered ? RcTheme.PANEL_RAISED : 0xFF17251F;
            g.fill(left + 8, y, left + PANEL_W - 8, y + ROW_H - 2, bg);
            g.fill(left + 8, y, left + 11, y + ROW_H - 2,
                    current ? RcTheme.ACCENT_STRONG : RcTheme.BORDER);
            g.renderItem(machineIcon(entry), left + 14, y + 5);
            g.drawString(font, font.plainSubstrByWidth(entry.name(), 140),
                    left + 36, y + 5, current ? RcTheme.ACCENT_STRONG : RcTheme.TEXT, false);
            g.drawString(font, font.plainSubstrByWidth(entry.blockId(), 140),
                    left + 36, y + 15, RcTheme.MUTED, false);
            capability(g, left + 190, y + 5, "只读", entry.recipeRead(), RcTheme.INFO);
            capability(g, left + 236, y + 5, "远程", entry.remoteGui(), RcTheme.ACCENT);
            capability(g, left + 282, y + 5, "执行", entry.execution(), RcTheme.WARNING);
        }

        RcUi.scrollbar(g, left + PANEL_W - 5, top + 84, VISIBLE * ROW_H, scroll,
                Math.max(1, filtered.size()), VISIBLE);
        g.drawString(font, "Shift + 右键绑定 · Enter 打开 · F5 刷新",
                left + 12, top + PANEL_H - 42, RcTheme.MUTED, false);
        g.drawString(font, "滚动 " + (filtered.isEmpty() ? 0 : scroll + 1) + "-"
                        + Math.min(filtered.size(), scroll + VISIBLE) + " / " + filtered.size(),
                left + 350, top + PANEL_H - 42, RcTheme.MUTED, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    private static void capability(GuiGraphics g, int x, int y, String label,
                                   boolean enabled, int color) {
        g.drawString(Minecraft.getInstance().font, label, x, y,
                enabled ? color : RcTheme.MUTED, false);
        g.fill(x, y + 11, x + 36, y + 12, enabled ? color : RcTheme.BORDER_SOFT);
    }

    private static ItemStack machineIcon(MachineWorkstationListPayload.Entry entry) {
        try {
            var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(entry.blockId()));
            if (block != null) return new ItemStack(block.asItem());
        } catch (RuntimeException ignored) {
            // Unknown/custom block ids simply use an empty icon slot.
        }
        return ItemStack.EMPTY;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        int max = Math.max(0, filteredEntries().size() - VISIBLE);
        int next = Math.max(0, Math.min(max, scroll + (deltaY < 0 ? 1 : -1)));
        if (next != scroll) {
            scroll = next;
            rebuild();
        }
        return true;
    }

    private List<MachineWorkstationListPayload.Entry> filteredEntries() {
        String query = searchQuery == null ? "" : searchQuery.trim().toLowerCase(java.util.Locale.ROOT);
        return entries.stream().filter(entry -> {
            boolean matchesQuery = query.isEmpty()
                    || entry.name().toLowerCase(java.util.Locale.ROOT).contains(query)
                    || entry.blockId().toLowerCase(java.util.Locale.ROOT).contains(query);
            boolean matchesCapability = switch (capabilityFilter) {
                case "可执行" -> entry.execution();
                case "远程GUI" -> entry.remoteGui();
                case "可读配方" -> entry.recipeRead();
                default -> true;
            };
            return matchesQuery && matchesCapability;
        }).toList();
    }

    private int selectedIndex() {
        List<MachineWorkstationListPayload.Entry> filtered = filteredEntries();
        for (int i = 0; i < filtered.size(); i++) {
            if (filtered.get(i).name().equalsIgnoreCase(selected)) return i;
        }
        return -1;
    }

    private void selectEntry(int index) {
        List<MachineWorkstationListPayload.Entry> filtered = filteredEntries();
        if (index < 0 || index >= filtered.size()) return;
        selected = filtered.get(index).name();
        if (index < scroll) scroll = index;
        if (index >= scroll + VISIBLE) scroll = index - (VISIBLE - 1);
        rebuild();
        PacketDistributor.sendToServer(new MachineWorkstationActionPayload("use", selected));
    }

    private void openSelected() {
        int index = selectedIndex();
        if (index < 0) return;
        var entry = filteredEntries().get(index);
        if (entry.remoteGui()) {
            PacketDistributor.sendToServer(new MachineWorkstationActionPayload("open", entry.name()));
        } else {
            MachineStatusScreen.open(this, entry.name());
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= left + 8 && mouseX <= left + 330) {
            int row = (int) ((mouseY - top - 84) / ROW_H);
            int index = scroll + row;
            if (row >= 0 && row < VISIBLE && index < filteredEntries().size()
                    && mouseY >= top + 84 && mouseY < top + 84 + VISIBLE * ROW_H) {
                selectEntry(index);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_F5) {
            PacketDistributor.sendToServer(new MachineWorkstationActionPayload("list", ""));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            openSelected();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP || keyCode == GLFW.GLFW_KEY_DOWN) {
            if (filteredEntries().isEmpty()) return true;
            int current = selectedIndex();
            int next = current < 0 ? 0 : Math.max(0, Math.min(filteredEntries().size() - 1,
                    current + (keyCode == GLFW.GLFW_KEY_DOWN ? 1 : -1)));
            selectEntry(next);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        active = null;
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() { return false; }
}
