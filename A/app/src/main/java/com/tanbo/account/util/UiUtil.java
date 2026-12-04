package com.tanbo.account.util;

import android.content.Context;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** 界面小工具 */
public final class UiUtil {

    private UiUtil() {
    }

    public static void toast(Context context, String message) {
        if (context == null || message == null || message.isEmpty()) {
            return;
        }
        Toast.makeText(context.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }

    public static void hideKeyboard(Context context, View view) {
        if (context == null || view == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) context.getSystemService(
                Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    /**
     * 把服务端时间（RFC3339，如 2025-01-01T10:00:00+08:00）显示成
     * 「2025-01-01 10:00」。无法识别时原样返回。
     */
    public static String formatTime(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String value = raw.trim();
        // 去掉时区后缀，只保留 yyyy-MM-ddTHH:mm:ss
        String candidate = value;
        if (candidate.indexOf('T') > 0 && candidate.length() > 19) {
            candidate = candidate.substring(0, 19);
        }
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat parser = new SimpleDateFormat(pattern, Locale.CHINA);
                parser.setLenient(true);
                Date date = parser.parse(candidate);
                if (date != null) {
                    SimpleDateFormat output = new SimpleDateFormat("yyyy-MM-dd HH:mm",
                            Locale.CHINA);
                    output.setTimeZone(TimeZone.getDefault());
                    return output.format(date);
                }
            } catch (Exception ignored) {
                // 尝试下一个格式
            }
        }
        return value.length() >= 16 ? value.substring(0, 16).replace('T', ' ') : value;
    }

    /**
     * 解析服务端 RFC3339 时间（如 2025-01-08T10:00:00+08:00、...Z、带毫秒）为毫秒时间戳。
     * 解析失败返回 0（调用方需自行判断）。minSdk 23 无法使用 java.time，这里手工拆解。
     */
    public static long parseServerTime(String raw) {
        if (raw == null) {
            return 0L;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return 0L;
        }
        String timeZoneId = "GMT+00:00";
        if (value.endsWith("Z") || value.endsWith("z")) {
            value = value.substring(0, value.length() - 1);
        } else {
            int zoneIndex = -1;
            for (int i = value.length() - 1; i > 9; i--) {
                char c = value.charAt(i);
                if (c == '+' || c == '-') {
                    zoneIndex = i;
                    break;
                }
            }
            if (zoneIndex > 0) {
                String zone = value.substring(zoneIndex);
                value = value.substring(0, zoneIndex);
                timeZoneId = "GMT" + zone;
            }
        }
        int dot = value.indexOf('.');
        if (dot > 0) {
            value = value.substring(0, dot);
        }
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat parser = new SimpleDateFormat(pattern, Locale.US);
                parser.setLenient(true);
                parser.setTimeZone(TimeZone.getTimeZone(timeZoneId));
                Date date = parser.parse(value);
                if (date != null) {
                    return date.getTime();
                }
            } catch (Exception ignored) {
                // 尝试下一个格式
            }
        }
        return 0L;
    }

    /** 毫秒时间戳 → 本地日期 yyyy-MM-dd */
    public static String formatDate(long millis) {
        if (millis <= 0) {
            return "";
        }
        SimpleDateFormat output = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        output.setTimeZone(TimeZone.getDefault());
        return output.format(new Date(millis));
    }

    /**
     * 服务端「日期」字段（记录页的 date 为 yyyy-MM-dd，也可能带时间）：
     * 纯日期原样返回，避免跨时区把日期算错；带时间的按本地时区转成 yyyy-MM-dd。
     */
    public static String formatServerDate(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        if (value.length() == 10 && value.charAt(4) == '-' && value.charAt(7) == '-') {
            return value;
        }
        long millis = parseServerTime(value);
        return millis > 0 ? formatDate(millis) : value;
    }
}
