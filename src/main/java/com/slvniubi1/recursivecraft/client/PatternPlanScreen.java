package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.PatternPlan;
import com.slvniubi1.recursivecraft.network.PatternPlanActionPayload;
import com.slvniubi1.recursivecraft.network.PatternPlanListPayload;
import com.slvniubi1.recursivecraft.network.PlansToListPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 样板方案库（0.16）。
 *
 * <p>方案是样板体检建议的 JSON 文本，存在玩家自己的存档里。0.19 起可以多选方案，
 * 把它们的目标物品合并进合成清单，或接着一次提交给 RS。</p>
 */
public final class PatternPlanScreen extends RcScreen {

    private static final int MAX_WIDTH = 460;
    private static final int MAX_HEIGHT = 310;
    private static final int ROW = 22;
    private static final int PAD = 10;

    private final Screen parent;
    private List<PatternPlan.Plan> plans = new ArrayList<>();
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private int selected = -1;
    /** 0.19：多选方案，用于「→清单 / 清单+提交」 */
    private final Set<String> selectedNames = new HashSet<>();
    private boolean importOpen;
    private EditBox importBox;
    private String status = "";
    private long statusUntil;

    public PatternPlanScreen(PatternPlanListPayload payload, Screen parent) {
        super(Component.literal("样板方案库"));
        this.parent = parent;
        onPlans(payload);
    }

    @Override
    protected void init() {
        panelW = Math.max(240, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(160, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 46;
        listBottom = top + panelH - 46;

        int actionY = top + panelH - 42;
        Button toList = Button.builder(Component.literal("→清单"), b -> sendPlans(false))
                .bounds(left + PAD, actionY, 80, 16)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(
                        Component.literal("把选中方案的目标累加进合成清单")))
                .build();
        addRenderableWidget(toList);
        Button toSubmit = Button.builder(Component.literal("清单+提交"), b -> sendPlans(true))
                .bounds(left + PAD + 86, actionY, 100, 16)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(
                        Component.literal("合并进清单后立刻整单提交 RS 自动合成")))
                .build();
        addRenderableWidget(toSubmit);
        if (panelW >= 340) {
            Button view = Button.builder(Component.literal("查看"), b -> viewSelected())
                    .bounds(left + panelW - PAD - 96, actionY, 36, 16).build();
            addRenderableWidget(view);
        }

        int right = left + panelW - PAD;
        right -= 32;
        Button delete = Button.builder(Component.literal("删除"), b -> deleteSelected())
                .bounds(right, top + 24, 30, 15).build();
        addRenderableWidget(delete);

        right -= 32;
        Button export = Button.builder(Component.literal("导出"), b -> exportSelected())
                .bounds(right, top + 24, 30, 15).build();
        addRenderableWidget(export);

        right -= 36;
        Button add = Button.builder(Component.literal("导入"), b -> toggleImport())
                .bounds(right, top + 24, 34, 15).build();
        addRenderableWidget(add);

        importBox = new EditBox(font, left + PAD, top + 46, panelW - PAD * 2, 16,
                Component.literal("方案 JSON"));
        importBox.setHint(Component.literal("把导出的 JSON 粘贴到这里，回车导入"));
        importBox.setMaxLength(PatternPlan.MAX_JSON);
        importBox.setVisible(importOpen);
        addRenderableWidget(importBox);

        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        graphics.drawString(font, "样板方案库 · " + plans.size() + "/" + PatternPlan.MAX_PLANS,
                left + PAD, top + 6, 0xFFFFFF, false);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "点一条查看 · 导入 / 导出都是 JSON 文本，不写 RS 网络";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, top + 27, statusUntil > System.currentTimeMillis()
                        ? 0x55FF55 : 0x9E9E9E, false);

        if (importOpen) {
            graphics.drawString(font, "粘贴 JSON 后按回车保存（同名会覆盖）",
                    left + PAD, top + 64, 0xFFFF55, false);
        }

        int y = listTop + (importOpen ? 22 : 0) - scroll;
        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        if (plans.isEmpty()) {
            graphics.drawString(font, "还没有方案：在样板体检里点「导出 JSON」复制，再回来导入",
                    left + PAD, y + 6, 0x9E9E9E, false);
        }
        for (int i = 0; i < plans.size(); i++) {
            PatternPlan.Plan plan = plans.get(i);
            boolean checked = selectedNames.contains(plan.name());
            boolean active = i == selected;
            graphics.fill(left + PAD, y, left + panelW - PAD, y + ROW - 1,
                    checked ? 0xFF2C4C38 : (active ? 0xFF2C3C50 : 0xFF242424));
            int boxX = left + PAD + 4;
            graphics.fill(boxX, y + 5, boxX + 10, y + 15, 0xFF111111);
            graphics.fill(boxX + 1, y + 6, boxX + 9, y + 14, checked ? 0xFF55AA55 : 0xFF444444);
            if (checked) graphics.drawString(font, "✓", boxX + 2, y + 6, 0xFFFFFF, false);
            graphics.drawString(font,
                    font.plainSubstrByWidth(plan.name(), panelW - 150),
                    left + PAD + 20, y + 6, active ? 0xFFFFFF : 0xDDDDDD, false);
            String count = plan.suggestions().size() + " 条";
            graphics.drawString(font, count, left + panelW - PAD - font.width(count) - 4,
                    y + 6, 0x8FD8FF, false);
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        graphics.drawString(font, "点行多选 · Shift+点查看 · →清单 合并目标 · Esc 返回",
                left + PAD, top + panelH - 18, 0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    /** 服务端的权威列表到达后原地刷新，不重开界面。 */
    public void onPlans(PatternPlanListPayload payload) {
        List<PatternPlan.Plan> parsed = new ArrayList<>();
        if (payload != null) {
            for (String json : payload.plans()) {
                try {
                    parsed.add(PatternPlan.fromJson(json));
                } catch (IllegalArgumentException ignored) {
                    // 服务端已经校验过，这里只防手改存档
                }
            }
        }
        plans = parsed;
        if (selected >= plans.size()) selected = plans.isEmpty() ? -1 : 0;
        Set<String> existing = new HashSet<>();
        for (PatternPlan.Plan plan : plans) existing.add(plan.name());
        selectedNames.retainAll(existing);
    }

    private void toggleImport() {
        importOpen = !importOpen;
        if (importBox != null) {
            importBox.setVisible(importOpen);
            importBox.setFocused(importOpen);
        }
    }

    private void importJson() {
        if (importBox == null) return;
        String json = importBox.getValue().trim();
        if (json.isEmpty()) {
            setStatus("先粘贴一段方案 JSON", false);
            return;
        }
        try {
            PatternPlan.Plan plan = PatternPlan.fromJson(json);
            PacketDistributor.sendToServer(PatternPlanActionPayload.save(plan));
            importBox.setValue("");
            importOpen = false;
            importBox.setVisible(false);
            setStatus("已提交导入：" + plan.name(), true);
        } catch (IllegalArgumentException e) {
            setStatus("导入失败：" + e.getMessage(), false);
        }
    }

    private void exportSelected() {
        if (selected < 0 || selected >= plans.size() || minecraft == null) {
            setStatus("先选中一份方案", false);
            return;
        }
        minecraft.keyboardHandler.setClipboard(PatternPlan.toJson(plans.get(selected)));
        setStatus("已复制方案 JSON 到剪贴板", true);
    }

    private void sendPlans(boolean submit) {
        if (selectedNames.isEmpty()) {
            setStatus("先点行选中至少一份方案", false);
            return;
        }
        List<String> names = new ArrayList<>(selectedNames);
        PacketDistributor.sendToServer(PlansToListPayload.of(names, submit));
        setStatus(submit ? "已提交合并+自动合成" : "已提交合并进清单", true);
    }

    private void viewSelected() {
        if (selected < 0 || selected >= plans.size()) {
            setStatus("先选中一份方案", false);
            return;
        }
        if (minecraft != null) {
            minecraft.setScreen(new PatternPlanDetailScreen(plans.get(selected), this));
        }
    }

    private void deleteSelected() {
        if (selected < 0 || selected >= plans.size()) {
            setStatus("先选中一份方案", false);
            return;
        }
        String name = plans.get(selected).name();
        PacketDistributor.sendToServer(PatternPlanActionPayload.delete(name));
        setStatus("已提交删除：" + name, true);
    }

    private void setStatus(String text, boolean ok) {
        status = text;
        statusUntil = System.currentTimeMillis() + 2600;
    }

    private int maxScroll() {
        return Math.max(0, plans.size() * ROW - (listBottom - listTop - (importOpen ? 22 : 0)));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && !importOpen && mouseY >= listTop && mouseY < listBottom) {
            int offset = importOpen ? 22 : 0;
            int index = (int) ((mouseY - listTop - offset + scroll) / ROW);
            if (index >= 0 && index < plans.size()) {
                selected = index;
                String name = plans.get(index).name();
                if (hasShiftDown()) {
                    if (minecraft != null) {
                        minecraft.setScreen(new PatternPlanDetailScreen(plans.get(index), this));
                    }
                } else if (!selectedNames.add(name)) {
                    selectedNames.remove(name);
                }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll = Mth.clamp(scroll - (int) (vertical * ROW / 2), 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (importBox != null && importBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                importJson();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                toggleImport();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            exportSelected();
            return true;
        }
        return switch (keyCode) {
            case GLFW.GLFW_KEY_DOWN -> {
                if (selected < plans.size() - 1) selected++;
                scroll = Mth.clamp(scroll + ROW, 0, maxScroll());
                yield true;
            }
            case GLFW.GLFW_KEY_UP -> {
                if (selected > 0) selected--;
                scroll = Mth.clamp(scroll - ROW, 0, maxScroll());
                yield true;
            }
            default -> super.keyPressed(keyCode, scanCode, modifiers);
        };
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
