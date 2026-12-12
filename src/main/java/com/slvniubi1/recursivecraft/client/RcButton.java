package com.slvniubi1.recursivecraft.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Flat RecursiveCraft button; avoids the vanilla gray texture. */
public final class RcButton extends Button {
    public enum Kind { PRIMARY, SECONDARY, DANGER, GHOST }

    private final Kind kind;

    public RcButton(int x, int y, int width, int height, Component message,
                    OnPress onPress, Kind kind, Tooltip tooltip) {
        super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        this.kind = kind == null ? Kind.SECONDARY : kind;
        if (tooltip != null) setTooltip(tooltip);
    }

    public RcButton(int x, int y, int width, int height, Component message,
                    OnPress onPress, Kind kind) {
        this(x, y, width, height, message, onPress, kind, null);
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean hover = isHoveredOrFocused() && active;
        int bg;
        int border;
        int text;
        switch (kind) {
            case PRIMARY -> {
                bg = hover ? 0xFF9CFFD9 : RcTheme.ACCENT;
                border = RcTheme.ACCENT_STRONG;
                text = 0xFF07100C;
            }
            case DANGER -> {
                bg = hover ? 0x33E58D8D : 0x191D0D0D;
                border = RcTheme.DANGER;
                text = active ? RcTheme.DANGER : 0xFF6A5A5A;
            }
            case GHOST -> {
                bg = hover ? 0x22294031 : 0x00000000;
                border = hover ? RcTheme.BORDER : 0x00000000;
                text = active ? RcTheme.MUTED : 0xFF5D6A62;
            }
            default -> {
                bg = hover ? RcTheme.PANEL_RAISED : 0xFF1A2B24;
                border = hover ? RcTheme.ACCENT : RcTheme.BORDER_SOFT;
                text = active ? RcTheme.TEXT : 0xFF66756C;
            }
        }
        g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), bg);
        g.fill(getX(), getY(), getX() + getWidth(), getY() + 1, border);
        g.fill(getX(), getY() + getHeight() - 1, getX() + getWidth(), getY() + getHeight(), border);
        g.fill(getX(), getY(), getX() + 1, getY() + getHeight(), border);
        g.fill(getX() + getWidth() - 1, getY(), getX() + getWidth(), getY() + getHeight(), border);
        g.drawCenteredString(Minecraft.getInstance().font, getMessage(),
                getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, text);
    }
}
