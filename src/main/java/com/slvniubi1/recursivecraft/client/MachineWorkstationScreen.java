package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.MachineWorkstationActionPayload;
import com.slvniubi1.recursivecraft.network.MachineWorkstationListPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** 模组机器管理界面；与 RS 网络绑定界面完全分离。 */
public final class MachineWorkstationScreen extends RcScreen {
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
        left = (width - 360) / 2;
        top = (height - 300) / 2;
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        List<MachineWorkstationListPayload.Entry> filtered = filteredEntries();
        int visible = Math.min(8, Math.max(0, filtered.size() - scroll));
        searchBox = new EditBox(font, left + 10, top + 29, 154, 18, Component.literal("搜索机器"));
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
        addRenderableWidget(Button.builder(Component.literal("能力：" + capabilityFilter), b -> {
            capabilityFilter = switch (capabilityFilter) {
                case "全部" -> "可执行";
                case "可执行" -> "远程GUI";
                case "远程GUI" -> "可读配方";
                default -> "全部";
            };
            scroll = 0;
            rebuild();
        }).bounds(left + 170, top + 29, 94, 18).build());
        for (int i = 0; i < visible; i++) {
            var entry = filtered.get(scroll + i);
            int y = top + 55 + i * 25;
            Button openButton = Button.builder(Component.literal("打开"), b ->
                    PacketDistributor.sendToServer(new MachineWorkstationActionPayload("open", entry.name())))
                    .bounds(left + 184, y, 42, 20).build();
            openButton.active = entry.remoteGui();
            addRenderableWidget(openButton);
            addRenderableWidget(Button.builder(Component.literal("状态"), b ->
                    MachineStatusScreen.open(this, entry.name()))
                    .bounds(left + 228, y, 42, 20).build());
            addRenderableWidget(Button.builder(Component.literal("选中"), b ->
                    PacketDistributor.sendToServer(new MachineWorkstationActionPayload("use", entry.name())))
                    .bounds(left + 272, y, 42, 20).build());
            addRenderableWidget(Button.builder(Component.literal("移除"), b ->
                    PacketDistributor.sendToServer(new MachineWorkstationActionPayload("remove", entry.name())))
                    .bounds(left + 316, y, 42, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("刷新"), b ->
                PacketDistributor.sendToServer(new MachineWorkstationActionPayload("list", "")))
                .bounds(left + 8, top + 268, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("机器任务"), b ->
                MachineTasksScreen.open(this))
                .bounds(left + 84, top + 268, 72, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left + 282, top + 268, 70, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(left - 2, top - 2, left + 362, top + 302, 0xFF070A0D);
        g.fill(left, top, left + 360, top + 300, 0xF0151C24);
        g.fill(left, top, left + 360, top + 3, 0xFF55C9A5);
        g.fill(left, top + 22, left + 360, top + 23, 0xFF344451);
        g.drawString(font, "模组机器管理", left + 12, top + 8, 0xFFFFFFFF, true);
        g.drawString(font, "RECURSIVE CRAFT", left + 360 - 12 - font.width("RECURSIVE CRAFT"),
                top + 8, 0xFF77DCC0, true);
        List<MachineWorkstationListPayload.Entry> filtered = filteredEntries();
        g.drawString(font, "已绑定 " + entries.size() + " / 32 · 当前筛选 " + filtered.size(),
                left + 184, top + 33, 0xFF9EADB9, false);
        g.drawString(font, "Shift + 右键绑定机器", left + 12, top + 286, 0xFF77DCC0, false);
        g.drawString(font, "点击选中 · Enter 打开/查看 · ↑↓ 切换 · F5 刷新",
                left + 12, top + 49, 0x80DDB0, false);
        g.drawString(font, "能力标识：只读配方 · 远程 GUI · 自动执行",
                left + 12, top + 254, 0xFF9EADB9, false);
        if (filtered.isEmpty()) {
            g.drawString(font, searchQuery.isBlank() ? "还没有绑定机器" : "没有符合条件的机器",
                    left + 14, top + 64, 0xFF9AA5B1, false);
        }
        for (int i = 0; i < Math.min(8, Math.max(0, filtered.size() - scroll)); i++) {
            var entry = filtered.get(scroll + i);
            int y = top + 55 + i * 25;
            boolean current = entry.name().equalsIgnoreCase(selected);
            boolean hovered = mouseX >= left + 8 && mouseX <= left + 178
                    && mouseY >= y && mouseY <= y + 21;
            g.fill(left + 8, y, left + 178, y + 21,
                    current ? 0xFF244638 : hovered ? 0xFF303E49 : 0xFF202A33);
            g.fill(left + 8, y, left + 10, y + 21, current ? 0xFF69D6B2 : 0xFF3A4A56);
            g.drawString(font, (current ? "▶ " : "") + font.plainSubstrByWidth(entry.name(), 150),
                    left + 14, y + 2, current ? 0xFF9CFFD9 : 0xFFE2EAF0, false);
            String capabilities = (entry.recipeRead() ? "只读✓" : "只读—")
                    + "  " + (entry.remoteGui() ? "远程GUI✓" : "远程GUI—")
                    + "  " + (entry.execution() ? "执行✓" : "执行—");
            g.drawString(font, capabilities, left + 14, y + 12,
                    entry.execution() ? 0x80DDB0 : 0x909090, false);
        }
        g.drawString(font, "滚动 " + (filtered.isEmpty() ? 0 : scroll + 1) + "-"
                        + Math.min(filtered.size(), scroll + 8) + " / " + filtered.size(),
                left + 100, top + 274, 0xA0A0A0, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        int max = Math.max(0, filteredEntries().size() - 8);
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
        if (index >= scroll + 8) scroll = index - 7;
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
        if (button == 0 && mouseX >= left + 8 && mouseX <= left + 178) {
            int row = (int) ((mouseY - top - 55) / 25);
            int index = scroll + row;
            if (row >= 0 && row < 8 && index < filteredEntries().size()
                    && mouseY >= top + 55 && mouseY < top + 55 + 8 * 25) {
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
