package ov.dash;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 环境诊断：adb 通道 / 目录可达性 / 关键文件 / 关键 prop 快照 → Download/ov.dash/diag.txt。
 * 纯探测，不依赖本程序内部状态；只读不写（不 setprop、不 setTcp），整个方法不抛异常。
 */
final class Diag {
    private static final String TAG = "OVDASH";

    /** adb 启停 + USB 配置 + 安全状态 + 设备标识。 */
    private static final String[] PROPS = {
            "init.svc.adbd", "sys.usb.config", "sys.usb.state",
            "service.adb.tcp.port", "persist.adb.tcp.port",
            "persist.sys.usb.config", "persist.vendor.usb.config",
            "ro.adb.secure", "ro.debuggable", "ro.secure",
            "ro.boot.flash.locked", "ro.boot.verifiedbootstate", "ro.build.tags",
            "ro.build.display.id", "ro.serialno", "ro.product.model"
    };

    /** 目录可达性。 */
    private static final String[] DIRS = {
            "/sdcard", "/sdcard/Download", "/sdcard/Download/ov.dash",
            "/sdcard/Android/media", "/sdcard/Android/media/ov.dash"
    };

    /** adb 相关的系统文件（是否存在/可读）。 */
    private static final String[] ADB_FILES = {
            "/apex/com.android.adbd/bin/adbd", "/system/bin/adbd",
            "/dev/socket/adbd", "/data/misc/adb/adb_keys", "/data/misc/adb/adbkey",
            "/system/bin/getprop", "/system/bin/setprop", "/system/bin/sh"
    };

    /** 页面/配置关键文件是否还在。 */
    private static final String[] FILES = {
            "/sdcard/Download/ov.dash/config.json",
            "/sdcard/Android/media/ov.dash/config.json",
            "/sdcard/Android/media/ov.dash/ui-main.html",
            "/sdcard/Android/media/ov.dash/.asset-ver",
            "/sdcard/Android/media/ov.dash/themes"
    };

    private Diag() {
    }

    /** 采集并写文件；返回实际写入路径（写不了返回 null）。 */
    static String write(Context ctx) {
        String text;
        try {
            text = collect(ctx);
        } catch (Throwable t) {
            text = "collect fail: " + t + "\n";
        }
        String path = save(ctx, text);
        Log.e(TAG, "diag -> " + path);
        return path;
    }

    private static String collect(Context ctx) {
        StringBuilder b = new StringBuilder();
        b.append("ov.dash 环境诊断 ").append(now()).append('\n');

        b.append("\n[device]\n");
        b.append("Build.MODEL           = ").append(Build.MODEL).append('\n');
        b.append("Build.VERSION.RELEASE = ").append(Build.VERSION.RELEASE).append('\n');
        b.append("Build.VERSION.SDK_INT = ").append(Build.VERSION.SDK_INT).append('\n');
        b.append("selinux enforce       = ").append(oneLine(readSmall("/sys/fs/selinux/enforce"))).append('\n');

        b.append("\n[adb]\n");
        b.append("tcp 127.0.0.1:5555    = ").append(probeAdb()).append('\n');
        b.append("settings adb_enabled = ").append(adbEnabled(ctx)).append('\n');
        b.append("exec id               = ").append(oneLine(sh("id"))).append('\n');
        b.append("exec getenforce       = ").append(oneLine(sh("getenforce"))).append('\n');
        for (int i = 0; i < PROPS.length; i++) {
            String k = PROPS[i];
            b.append("prop ").append(k).append(" = ")
                    .append(oneLine(sysProp(k))).append("  | getprop: ")
                    .append(oneLine(sh("getprop " + k))).append('\n');
        }
        b.append("adb files:\n");
        for (int i = 0; i < ADB_FILES.length; i++) {
            b.append("  ").append(stat(ADB_FILES[i], ADB_FILES[i].startsWith("/data/misc"))).append('\n');
        }

        b.append("\n[paths]\n");
        for (int i = 0; i < DIRS.length; i++) {
            b.append("  ").append(stat(DIRS[i])).append('\n');
        }
        b.append("  写测试:\n");
        b.append("    /sdcard/Download/ov.dash      : ")
                .append(writeTest("/sdcard/Download/ov.dash")).append('\n');
        b.append("    /sdcard/Android/media/ov.dash : ")
                .append(writeTest("/sdcard/Android/media/ov.dash")).append('\n');

        b.append("\n[files]\n");
        for (int i = 0; i < FILES.length; i++) {
            b.append("  ").append(stat(FILES[i])).append('\n');
        }
        return b.toString();
    }

    /** 读 Settings.Global 的 adb_enabled（MG4X 工具箱拿它当开启依据），读不到记错误。 */
    private static String adbEnabled(Context ctx) {
        try {
            return String.valueOf(android.provider.Settings.Global.getInt(
                    ctx.getContentResolver(), "adb_enabled"));
        } catch (Throwable t) {
            return "读不到: " + t;
        }
    }

    /** 连 5555：区分「连不上」与「连上了但没 banner」（adb 协议是客户端先发 CNXN）。 */
    private static String probeAdb() {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", 5555), 1500);
            try {
                s.setSoTimeout(800);
                byte[] b = new byte[4];
                int n = s.getInputStream().read(b);
                if (n <= 0) {
                    return "port ok（已连上），无数据";
                }
                return "port ok（已连上），first=" + new String(b, 0, n);
            } catch (java.net.SocketTimeoutException te) {
                /* 正常：connect 通就说明 adbd 在监听，只是它等客户端先发 CNXN */
                return "port ok（已连上），无 banner（adbd 等客户端先发 CNXN）";
            }
        } catch (Throwable t) {
            return "连不上: " + t;
        } finally {
            try {
                s.close();
            } catch (Throwable ignore) {
                // ignore
            }
        }
    }

    /** 目录/文件状态：存在、目录、可读、可写、条目数。
     *  hidden=true：权限目录（如 /data/misc/adb），“不存在”很可能是看不到，标注一下。 */
    private static String stat(String path) {
        return stat(path, false);
    }

    private static String stat(String path, boolean hidden) {
        try {
            File f = new File(path);
            if (!f.exists()) {
                return path + " : 不存在" + (hidden ? "（无权限看不到？）" : "");
            }
            StringBuilder b = new StringBuilder(path).append(" : 存在");
            if (f.isDirectory()) {
                File[] fs = f.listFiles();
                b.append(" 目录 可读=").append(f.canRead()).append(" 可写=").append(f.canWrite())
                        .append(" 条目=").append(fs == null ? "null" : String.valueOf(fs.length));
            } else {
                b.append(" 文件 ").append(f.length()).append("B 可读=").append(f.canRead());
            }
            return b.toString();
        } catch (Throwable t) {
            return path + " : ERR " + t;
        }
    }

    /** 真实写一下再删：canWrite 有时骗人。 */
    private static String writeTest(String dir) {
        try {
            File d = new File(dir);
            if (!d.isDirectory()) {
                return "目录不存在";
            }
            File f = new File(d, ".diag_write_test");
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(49);
            fo.close();
            boolean del = f.delete();
            return "可写" + (del ? "（已清理）" : "（临时文件删不掉）");
        } catch (Throwable t) {
            return "不可写: " + t;
        }
    }

    /** 系统属性（可能被白名单拦，异常也记下来）。 */
    private static String sysProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class).invoke(null, key);
            return v == null ? "null" : v.toString();
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    /** 跑一条 shell 命令（4s 超时），返回 stdout+stderr。 */
    private static String sh(String cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            final InputStream in = p.getInputStream();
            final ByteArrayOutputStream bo = new ByteArrayOutputStream();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            bo.write(buf, 0, n);
                        }
                    } catch (Throwable ignore) {
                        // ignore
                    }
                }
            }, "diag-read");
            t.setDaemon(true);
            t.start();
            boolean done = p.waitFor(4, TimeUnit.SECONDS);
            if (!done) {
                p.destroy();
            }
            t.join(500);
            String out = new String(bo.toByteArray(), "UTF-8").trim();
            return out + " (exit=" + (done ? p.exitValue() : -1) + ")";
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignore) {
                    // ignore
                }
            }
        }
    }

    private static String readSmall(String path) {
        try {
            File f = new File(path);
            if (!f.exists()) {
                return "不存在";
            }
            byte[] b = new byte[64];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(b);
            in.close();
            return new String(b, 0, Math.max(n, 0)).trim();
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    private static String oneLine(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\r", " ").replace("\n", " / ").trim();
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    /** 写文件：先 Download/ov.dash，写不了退外部私有目录、再退内部目录。 */
    private static String save(Context ctx, String text) {
        File[] targets = new File[3];
        targets[0] = new File(Paths.backupDir(), "diag.txt");
        if (ctx != null) {
            File ext = ctx.getExternalFilesDir(null);
            targets[1] = ext == null ? null : new File(ext, "diag.txt");
            targets[2] = new File(ctx.getFilesDir(), "diag.txt");
        }
        for (int i = 0; i < targets.length; i++) {
            File f = targets[i];
            if (f == null) {
                continue;
            }
            try {
                File d = f.getParentFile();
                if (d != null && !d.isDirectory()) {
                    d.mkdirs();
                }
                FileOutputStream fo = new FileOutputStream(f);
                try {
                    fo.write(text.getBytes("UTF-8"));
                } finally {
                    fo.close();
                }
                return f.getAbsolutePath();
            } catch (Throwable t) {
                Log.e(TAG, "diag write fail " + f + ": " + t);
            }
        }
        return null;
    }
}
