package com.slvniubi1.recursivecraft.client;

/** Shared visual tokens for the RecursiveCraft UI. */
public final class RcTheme {
    private RcTheme() {}

    public static final int BACKDROP = 0xFF0B1210;
    public static final int PANEL = 0xFF101C17;
    public static final int PANEL_RAISED = 0xFF16271F;
    public static final int HEADER = 0xFF1B2E26;
    public static final int BORDER = 0xFF355547;
    public static final int BORDER_SOFT = 0xFF2A4236;
    public static final int ACCENT = 0xFF79D9B0;
    public static final int ACCENT_STRONG = 0xFF9CFFD9;
    public static final int TEXT = 0xFFE4EFE9;
    public static final int MUTED = 0xFF9DB5A8;
    public static final int WARNING = 0xFFE4BE73;
    public static final int DANGER = 0xFFE58D8D;
    public static final int INFO = 0xFF75C7D9;

    public static int stateColor(String state) {
        if (state == null) return MUTED;
        return switch (state.toUpperCase(java.util.Locale.ROOT)) {
            case "RUNNING" -> ACCENT;
            case "PREPARING" -> INFO;
            case "QUEUED" -> WARNING;
            case "COMPLETED" -> 0xFF80D59A;
            case "FAILED" -> DANGER;
            case "CANCELLED" -> 0xFF8A938D;
            default -> MUTED;
        };
    }
}
