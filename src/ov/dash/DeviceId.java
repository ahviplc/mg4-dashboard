package ov.dash;

import android.content.Context;
import android.provider.Settings;

/**
 * 设备唯一标识：ro.serialno 优先，取不到才回退 Settings.Secure.ANDROID_ID。
 *
 * MG4X（ro.product.model=zs3em_mce）上 app 域读 ro.serialno 被 SELinux 挡，拿到的是空串
 * （shell 域能读到），所以第二级借内置 adb 的 shell 身份再读一次；
 * adb 也不可用时才回退 ANDROID_ID（按设备 + 签名密钥 + 用户生成，恢复出厂会变）。
 *
 * 结果缓存：同一进程只解析一次，既避免 /json 这类高频调用反复起 shell，
 * 也避免两次取值落到不同来源上。
 */
final class DeviceId {

    private static volatile String cached;

    private DeviceId() {
    }

    /** 解析设备标识，取不到返回空串。 */
    static String get(Context ctx) {
        String v = cached;
        if (v != null) {
            return v;
        }
        v = serialnoProp();
        if (v.isEmpty() && ctx != null) {
            v = serialnoAdb(ctx);
        }
        if (v.isEmpty() && ctx != null) {
            v = androidId(ctx);
        }
        if (!v.isEmpty()) {
            cached = v;
        }
        return v;
    }

    /** 直接读只读属性；app 域在 MG4X 上通常得到空串。 */
    private static String serialnoProp() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method gm = sp.getMethod("get", String.class);
            String s = (String) gm.invoke(null, "ro.serialno");
            return s == null ? "" : s.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 走内置 adb 的 shell 身份读，adb 没开/连不上返回空串。 */
    private static String serialnoAdb(Context ctx) {
        try {
            if (!AdbShell.reachable()) {
                return "";
            }
            String out = AdbShell.exec(ctx, "getprop ro.serialno", 3000);
            return out == null ? "" : out.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 兜底：ANDROID_ID，无需权限。 */
    private static String androidId(Context ctx) {
        try {
            String id = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ANDROID_ID);
            return id == null ? "" : id.trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
