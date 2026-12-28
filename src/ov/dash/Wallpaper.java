package ov.dash;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** 桌面壁纸切换：读 launcher_wallpaper_opus_code → 查壁纸列表算 next/prev → 写回 settings 触发 launcher。 */
final class Wallpaper {
    private static final String TAG = "OVDASH";
    private static final String KEY = "launcher_wallpaper_opus_code";
    private static final Uri URI =
            Uri.parse("content://com.zone.service.miscserver.wallpaper.provider/Wallpapers");

    static String current(Context c) {
        String s = Settings.Global.getString(c.getContentResolver(), KEY);
        return s == null ? "" : s;
    }

    /** isDeleted=0 的 opusCode 列表，createTime DESC —— 与 launcher 的翻页顺序一致（日志 position 已核对） */
    static List<String> list(Context c) {
        List<String> out = new ArrayList<>();
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(URI, new String[]{"opusCode"},
                    "isDeleted=0", null, "createTime DESC");
            while (cur != null && cur.moveToNext()) {
                String s = cur.getString(0);
                if (s != null && !s.isEmpty()) {
                    out.add(s);
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "wallpaper list fail: " + t);
        } finally {
            if (cur != null) {
                try { cur.close(); } catch (Throwable ignore) {}
            }
        }
        return out;
    }

    /** dir = next / prev；首尾回卷；当前值不在列表（壁纸被删）→ 落到第 1 张 */
    static String step(Context c, String dir) {
        List<String> ls = list(c);
        if (ls.isEmpty()) {
            return "{\"ok\":false,\"reason\":\"no wallpaper\"}";
        }
        String cur = current(c);
        int n = ls.size();
        int idx = ls.indexOf(cur);
        if (idx < 0) {
            idx = 0;
        }
        int ni = "prev".equals(dir) ? (idx + n - 1) % n : (idx + 1) % n;
        String to = ls.get(ni);
        return put(c, cur, to, ls);
    }

    /** 直接指定 opusCode（位数校验，防命令注入） */
    static String set(Context c, String code) {
        if (code == null || !code.matches("[0-9A-Za-z_]{1,4}")) {
            return "{\"ok\":false,\"reason\":\"bad code\"}";
        }
        return put(c, current(c), code, null);
    }

    private static String put(Context c, String cur, String to, List<String> ls) {
        try {
            AdbShell.exec(c, "settings put global " + KEY + " " + to, 4000);
            Log.e(TAG, "wallpaper: " + cur + " -> " + to);
            StringBuilder sb = new StringBuilder();
            sb.append("{\"ok\":true,\"from\":\"").append(cur).append("\",\"to\":\"").append(to).append('"');
            if (ls != null) {
                sb.append(",\"list\":\"");
                for (int i = 0; i < ls.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append(ls.get(i));
                }
                sb.append('"');
            }
            sb.append('}');
            return sb.toString();
        } catch (Throwable t) {
            return "{\"ok\":false,\"reason\":\"" + String.valueOf(t).replace('"', '\'') + "\"}";
        }
    }
}
