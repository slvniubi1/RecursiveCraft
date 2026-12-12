package com.slvniubi1.recursivecraft.client;

import com.slvniubi1.recursivecraft.RecursiveCraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.fml.ModList;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置帮助与快捷键总览（0.25 起，0.30 补版本号与工作站章节）。
 *
 * <p>功能多了之后快捷键散落在各个界面里，玩家记不住。这里按界面分类列出所有按钮与
 * 快捷键，任何界面按 {@code H} 都能打开，{@code Esc} 回到原处。</p>
 *
 * <p>纯客户端界面，不读不写任何数据。</p>
 */
public final class HelpScreen extends RcScreen {

    private static final int MAX_WIDTH = 560;
    private static final int MAX_HEIGHT = 380;
    private static final int ROW = 18;
    private static final int PAD = 12;

    private final Screen parent;
    private final List<Line> lines = new ArrayList<>();
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int listTop;
    private int listBottom;
    private int scroll;

    private record Line(String text, int kind) {
        static Line section(String text) {
            return new Line(text, 0);
        }
        static Line item(String text) {
            return new Line(text, 1);
        }
    }

    public HelpScreen(Screen parent) {
        super(Component.literal("帮助与快捷键"));
        this.parent = parent;
        buildLines();
    }

    private void buildLines() {
        lines.add(Line.section("── RS 网格界面 ──"));
        lines.add(Line.item("R        鼠标悬停物品时打开合成树"));
        lines.add(Line.item("T        打开自动合成任务面板"));
        lines.add(Line.item("H        打开本帮助"));
        lines.add(Line.item("右侧「Recursive Craft」按钮：点开统一入口菜单"));
        lines.add(Line.item("菜单 5 项：合成树 / 清单 / 任务 / 工作站 / 帮助"));
        lines.add(Line.item("菜单里按 1–5 直接选中对应项"));

        lines.add(Line.section("── 工作站管理（0.29） ──"));
        lines.add(Line.item("潜行 + 右键机器：快速绑定这台工作站"));
        lines.add(Line.item("菜单「工作站管理」：查看 / 切换 / 移除绑定"));
        lines.add(Line.item("最多 8 台；绑定只记录位置，不改机器本身"));
        lines.add(Line.item("/rccraft station bind <名称>  绑定准星指向的 RS 网络"));
        lines.add(Line.item("/rccraft station list / use / remove  查看 / 切换 / 移除"));

        lines.add(Line.section("── 合成树 / 合成清单 ──"));
        lines.add(Line.item("P        工序视图：按依赖顺序或工作站分组，逐条打勾"));
        lines.add(Line.item("B        样板体检：缺哪些样板、每个该放什么"));
        lines.add(Line.item("V        提交前预演：逐目标看 RS 能否自动合成"));
        lines.add(Line.item("E        整单精算：按材料合并缺口、核对样板"));
        lines.add(Line.item("G        补料清单：带出门逐条勾选的缺口材料"));
        lines.add(Line.item("M        配方 / 样板一致性检查"));
        lines.add(Line.item("K        批次库：保存 / 加载 / 导出 / 导入整份清单"));
        lines.add(Line.item("Ctrl+F   树内搜索（保留祖先链、高亮命中）"));
        lines.add(Line.item("Ctrl+C   复制缺料清单"));
        lines.add(Line.item("F5       按当前库存重新展开"));
        lines.add(Line.item("C / 右键 对比悬停行的所有配方"));
        lines.add(Line.item("Shift+点配方徽标  恢复该物品的默认自动配方"));
        lines.add(Line.item("点合成行 下钻；← 返回上一级；Enter 提交 RS 自动合成"));

        lines.add(Line.section("── 工序视图 ──"));
        lines.add(Line.item("G        切换「按工作站分组 / 按依赖顺序」"));
        lines.add(Line.item("U        只看未完成"));
        lines.add(Line.item("点一行   打勾 / 取消；Ctrl+C 复制文本"));

        lines.add(Line.section("── 样板体检 / 方案库 ──"));
        lines.add(Line.item("L        打开样板方案库（体检面板内）"));
        lines.add(Line.item("M        配方 / 样板一致性检查"));
        lines.add(Line.item("体检面板「→补料」把缺口材料导入补料清单"));
        lines.add(Line.item("方案库：点行多选，Shift+点查看，→清单 / 清单+提交"));
        lines.add(Line.item("方案库「导出」复制 JSON，导入框粘贴后回车"));

        lines.add(Line.section("── 预演 / 精算 / 补料 ──"));
        lines.add(Line.item("R        刷新（任务、预演、精算、补料面板通用）"));
        lines.add(Line.item("Ctrl+C   复制当前面板结果"));
        lines.add(Line.item("点条目   打开材料定位：来源、用在哪些步骤、能否合成"));
        lines.add(Line.item("定位面板：复制 @id 粘到 JEI / REI 搜索框；JEI / EMI 配方页可直接开树"));
        lines.add(Line.item("定位面板 J 回树定位；补料清单右键看定位、点行打勾"));

        lines.add(Line.section("── 配方对比 ──"));
        lines.add(Line.item("1–9      选中当前页对应列"));
        lines.add(Line.item("← / →    翻页查看更多候选"));
        lines.add(Line.item("Esc      返回合成树"));

        lines.add(Line.section("── 通用 ──"));
        lines.add(Line.item("H        打开本帮助"));
        lines.add(Line.item("Esc      返回上一层界面"));
        lines.add(Line.item("鼠标滚轮 / ↑↓ 滚动长列表"));
    }

    /** 从 mod 元数据读版本号，避免帮助页写着写死的旧版本。 */
    private static String version() {
        return ModList.get().getModContainerById(RecursiveCraft.MOD_ID)
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("0.30.1");
    }

    @Override
    protected void init() {
        panelW = Math.max(260, Math.min(MAX_WIDTH, width - 12));
        panelH = Math.max(180, Math.min(MAX_HEIGHT, height - 12));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        listTop = top + 26;
        listBottom = top + panelH - 22;
        scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xFF0E0E0E);
        graphics.fill(left, top, left + panelW, top + panelH, RcTheme.PANEL);

        graphics.drawString(font, "帮助与快捷键 · Recursive Craft " + version(),
                left + PAD, top + 8, 0xFFFFFF, false);

        graphics.enableScissor(left + 2, listTop, left + panelW - 2, listBottom);
        int y = listTop - scroll;
        for (Line line : lines) {
            if (y + ROW > listTop && y < listBottom) {
                int color = line.kind() == 0 ? 0x8FD8FF : 0xDDDDDD;
                graphics.drawString(font,
                        font.plainSubstrByWidth(line.text(), panelW - PAD * 2),
                        left + PAD + (line.kind() == 0 ? 0 : 6), y + 3, color, false);
            }
            y += ROW;
        }
        graphics.disableScissor();

        graphics.fill(left + PAD, listBottom, left + panelW - PAD, listBottom + 1, 0xFF3A3A3A);
        graphics.drawString(font, "Esc 返回 · 滚轮 / ↑↓ 滚动", left + PAD, listBottom + 5,
                0x7F7F7F, false);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private int maxScroll() {
        return Math.max(0, lines.size() * ROW - (listBottom - listTop));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll = Mth.clamp(scroll - (int) (vertical * ROW), 0, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_H) {
            onClose();
            return true;
        }
        return switch (keyCode) {
            case GLFW.GLFW_KEY_DOWN -> { scroll = Mth.clamp(scroll + ROW, 0, maxScroll()); yield true; }
            case GLFW.GLFW_KEY_UP -> { scroll = Mth.clamp(scroll - ROW, 0, maxScroll()); yield true; }
            case GLFW.GLFW_KEY_PAGE_DOWN -> {
                scroll = Mth.clamp(scroll + Math.max(ROW, listBottom - listTop - ROW), 0, maxScroll());
                yield true;
            }
            case GLFW.GLFW_KEY_PAGE_UP -> {
                scroll = Mth.clamp(scroll - Math.max(ROW, listBottom - listTop - ROW), 0, maxScroll());
                yield true;
            }
            case GLFW.GLFW_KEY_HOME -> { scroll = 0; yield true; }
            case GLFW.GLFW_KEY_END -> { scroll = maxScroll(); yield true; }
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
