package com.slvniubi1.recursivecraft.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Small drawing primitives used by the themed screens. */
public final class RcUi {
    private RcUi() {}

    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0xFF050A08);
        g.fill(x, y, x + w, y + h, RcTheme.PANEL);
        g.fill(x, y, x + w, y + 2, RcTheme.ACCENT);
        g.fill(x, y, x + w, y + 1, RcTheme.ACCENT_STRONG);
        g.fill(x, y + h - 1, x + w, y + h, RcTheme.BORDER_SOFT);
    }

    public static void header(GuiGraphics g, Font font, int x, int y, int w,
                              String title, String subtitle) {
        g.fill(x, y, x + w, y + 50, RcTheme.HEADER);
        g.fill(x, y + 50, x + w, y + 51, RcTheme.BORDER);
        g.drawString(font, title, x + 12, y + 8, RcTheme.TEXT, true);
        if (subtitle != null && !subtitle.isEmpty()) {
            g.drawString(font, subtitle, x + 12, y + 23, RcTheme.MUTED, false);
        }
    }

    public static void section(GuiGraphics g, Font font, int x, int y, int w,
                               String label, String detail) {
        g.drawString(font, label, x, y, RcTheme.ACCENT, true);
        if (detail != null && !detail.isEmpty()) {
            g.drawString(font, detail, x + font.width(label) + 8, y, RcTheme.MUTED, false);
        }
        g.fill(x, y + 12, x + w, y + 13, RcTheme.BORDER_SOFT);
    }

    public static void chip(GuiGraphics g, Font font, int x, int y, int w, String text, int color) {
        g.fill(x, y, x + w, y + 14, 0xFF15231D);
        g.fill(x, y, x + 2, y + 14, color);
        g.drawString(font, text, x + 7, y + 3, color, false);
    }

    public static void progress(GuiGraphics g, int x, int y, int w, float ratio, int color) {
        float r = Math.max(0.0F, Math.min(1.0F, ratio));
        g.fill(x, y, x + w, y + 4, 0xFF09100D);
        g.fill(x, y, x + Math.round(w * r), y + 4, color);
    }

    public static void scrollbar(GuiGraphics g, int x, int y, int h, int offset, int total,
                                 int visible) {
        if (total <= visible || h <= 0) return;
        g.fill(x, y, x + 2, y + h, 0xFF09100D);
        int thumbH = Math.max(18, h * visible / total);
        int max = Math.max(1, total - visible);
        int thumbY = y + (h - thumbH) * Math.max(0, Math.min(offset, max)) / max;
        g.fill(x, thumbY, x + 2, thumbY + thumbH, RcTheme.ACCENT);
    }

    public static void empty(GuiGraphics g, Font font, int x, int y, int w, String text) {
        g.drawCenteredString(font, text, x + w / 2, y, RcTheme.MUTED);
    }
}
