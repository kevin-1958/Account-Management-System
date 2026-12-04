package com.tanbo.account.util;

import android.graphics.Color;

/** 颜色工具：解析服务端返回的 #RRGGBB 状态色 */
public final class ColorUtil {

    /** 默认状态色（与 bg_dot 默认色一致） */
    public static final int DEFAULT_STATUS_COLOR = Color.parseColor("#94A3B8");

    private ColorUtil() {
    }

    public static int parse(String hex, int fallback) {
        if (hex == null) {
            return fallback;
        }
        String value = hex.trim();
        if (value.isEmpty()) {
            return fallback;
        }
        if (!value.startsWith("#")) {
            value = "#" + value;
        }
        try {
            return Color.parseColor(value);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    public static int parseStatus(String hex) {
        return parse(hex, DEFAULT_STATUS_COLOR);
    }

    /**
     * 浅色主题下把状态色压深，作为文字颜色使用（白底可读）。
     * 圆点仍使用原色，保持与服务端 statuses[].color 一致。
     */
    public static int ink(int color) {
        float ratio = 0.45f;
        int r = Math.round(Color.red(color) * (1 - ratio) + 15 * ratio);
        int g = Math.round(Color.green(color) * (1 - ratio) + 23 * ratio);
        int b = Math.round(Color.blue(color) * (1 - ratio) + 42 * ratio);
        return Color.rgb(r, g, b);
    }
}
