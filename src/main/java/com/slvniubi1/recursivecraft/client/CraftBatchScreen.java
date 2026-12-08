package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.network.CraftBatchActionPayload;
import com.slvniubi1.recursivecraft.network.CraftBatchListPayload;
import com.slvniubi1.recursivecraft.plan.CraftBatches;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 合成清单批次库（0.28）。
 *
 * <p>把整份合成清单存成可命名的批次，一键载入替换当前清单。这样多个项目可以各存一份，
 * 不必每次重新点目标。所有操作走服务端权威列表：增删改后服务端回一份最新列表重绘本界面；
 * 加载成功还会顺带回一棵清单树，界面立刻切换过去。</p>
 */
public final class CraftBatchScreen extends Screen {

    private static final int MAX_WIDTH = 460;
    private static final int MAX_HEIGHT = 320;
    private static final int ROW = 22;
    private static final int PAD = 10;

    private final Screen parent;
    private CraftBatchListPayload data;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;
    private EditBox nameBox;
    private String status = "";
    private long statusUntil;
    private final List<Button> rowButtons = new ArrayList<>();

    public CraftBatchScreen(CraftBatchListPayload payload, Screen parent) {
        super(Component.literal("清单批次库"));
        this.data = payload;
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.max(260, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(200, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 52;
        listBottom = top + panelH - 18;

        nameBox = new EditBox(font, left + PAD, top + 28, panelW - PAD * 2 - 66, 16,
                Component.literal("批次名"));
        nameBox.setHint(Component.literal("给当前合成清单起个名字"));
        nameBox.setMaxLength(CraftBatches.MAX_NAME);
        addRenderableWidget(nameBox);

        Button save = Button.builder(Component.literal("保存当前"), b -> saveCurrent())
                .bounds(left + panelW - PAD - 60, top + 28, 60, 16)
                .tooltip(Tooltip.create(Component.literal(
                        "把当前合成清单存成这个批次（同名覆盖，最多 "
                                + CraftBatches.MAX_BATCHES + " 份）")))
                .build();
        addRenderableWidget(save);

        rebuildRowButtons();
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    /** 每个批次一行：「加载」「删除」两个按钮，随列表重建。 */
    private void rebuildRowButtons() {
        for (Button b : rowButtons) removeWidget(b);
        rowButtons.clear();
        for (int i = 0; i < data.batches().size(); i++) {
            CraftBatches.Batch batch = data.batches().get(i);
            int y = listTop + i * ROW - scroll;
            if (y + ROW < listTop || y > listBottom) continue;
            int right = left + panelW - PAD;

            Button load = Button.builder(Component.literal("加载"),
                            b -> PacketDistributor.sendToServer(
                                    CraftBatchActionPayload.load(batch.name())))
                    .bounds(right - 62, y + 2, 30, 16)
                    .tooltip(Tooltip.create(Component.literal(
                            "把这个批次的清单载入，替换当前清单")))
                    .build();
            Button delete = Button.builder(Component.literal("删除"),
                            b -> PacketDistributor.sendToServer(
                                    CraftBatchActionPayload.delete(batch.name())))
                    .bounds(right - 30, y + 2, 30, 16)
                    .tooltip(Tooltip.create(Component.literal("删除这个批次")))
                    .build();
            rowButtons.add(load);
            rowButtons.add(delete);
            addRenderableWidget(load);
            addRenderableWidget(delete);
        }
    }

    private void saveCurrent() {
        String name = nameBox == null ? "" : nameBox.getValue().trim();
        PacketDistributor.sendToServer(CraftBatchActionPayload.save(name));
    }

    /** 服务端回包：更新数据并重绘行按钮。 */
    public void onBatches(CraftBatchListPayload payload) {
        this.data = payload;
        rebuildRowButtons();
    }

    private int maxScroll() {
        return Math.max(0, data.batches().size() * ROW - (listBottom - listTop));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, 0xF01C1C1C);

        graphics.drawString(font, "清单批次库 · " + data.batches().size()
                        + "/" + CraftBatches.MAX_BATCHES,
                left + PAD, top + 6, 0xFFFFFF, false);
        String hint = System.currentTimeMillis() < statusUntil ? status
                : "保存当前清单为命名批次 · 加载会替换当前清单 · 存于玩家存档";
        graphics.drawString(font, font.plainSubstrByWidth(hint, panelW - 20),
                left + PAD, top + 43, statusUntil > System.currentTimeMillis()
                        ? 0x55FF55 : 0x9E9E9E, false);

        int y = listTop - scroll;
        if (data.batches().isEmpty()) {
            graphics.drawString(font, "还没有批次：上面输入名字，点「保存当前」",
                    left + PAD + 4, y + 4, 0x7F7F7F, false);
        } else {
            for (int i = 0; i < data.batches().size(); i++) {
                int ry = listTop + i * ROW - scroll;
                if (ry + ROW < listTop || ry > listBottom) continue;
                CraftBatches.Batch batch = data.batches().get(i);
                graphics.fill(left + PAD, ry, left + panelW - PAD, ry + ROW - 1,
                        i % 2 == 0 ? 0xFF242424 : 0xFF1C1C1C);
                String label = batch.name();
                graphics.drawString(font, font.plainSubstrByWidth(label, panelW - 130),
                        left + PAD + 4, ry + 6, 0xFFFFFF, false);
                String count = batch.kinds() + " 项 / " + batch.total() + " 件";
                graphics.drawString(font, count, left + panelW - PAD - 68 - font.width(count),
                        ry + 6, 0x8FD8FF, false);
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        int before = scroll;
        scroll = Mth.clamp(scroll - (int) (vertical * ROW), 0, maxScroll());
        if (scroll != before) rebuildRowButtons();
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (nameBox != null && nameBox.isFocused()) {
                nameBox.setFocused(false);
                setFocused(null);
            } else {
                onClose();
            }
            return true;
        }
        if (nameBox != null && nameBox.isFocused()
                && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            saveCurrent();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
