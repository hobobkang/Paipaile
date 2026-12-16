package com.kang.metronome;

/** Pure accent-beat logic, desktop-testable. Bit i = beat i (0-based) is accented. */
final class AccentMask {
    static final int MAX_BEATS = 6;
    private AccentMask() {}

    static int defaultMask(boolean legacyAccentOn) {
        return legacyAccentOn ? 1 : 0;
    }
    static int sanitize(int mask) {
        return mask & ((1 << MAX_BEATS) - 1);
    }
    static int toggle(int mask, int beat) {
        if (beat < 0 || beat >= MAX_BEATS) return sanitize(mask);
        return sanitize(mask ^ (1 << beat));
    }
    static boolean isAccent(int mask, int beat) {
        return beat >= 0 && beat < MAX_BEATS && (mask & (1 << beat)) != 0;
    }
    /** Accent label within current time signature, e.g. 第1、3拍 / 無 */
    static String label(int mask, int beats) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < beats && i < MAX_BEATS; i++) {
            if (isAccent(mask, i)) {
                if (sb.length() > 0) sb.append("、");
                sb.append(i + 1);
            }
        }
        return sb.length() == 0 ? "無" : "第" + sb + "拍";
    }
}
