package ov.dash;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 车机的 adb 开关在工程模式服务里（不是 setprop）：
 * bind EngineeringModeService → IEngineeringMode.getService("settings") 拿 ISettingsManager
 * → ISettingsManager.setAdbStatus(1)（transact 6，get 是 7）。
 * 任何一步失败都只返回 false（打日志），调用方继续走原来的逻辑。
 */
final class EngAdb {
    private static final String TAG = "OVDASH";
    private static final String PKG = "com.zone.hmi.engineeringmode";
    private static final String SVC = "com.zone.service.engineeringmode.EngineeringModeService";
    private static final String D_ENG = "com.zone.api.engineeringmode.IEngineeringMode";
    private static final String D_SET = "com.zone.api.engineeringmode.ISettingsManager";

    private EngAdb() {
    }

    /** 开 adb；成功返回 true。最多等 8 秒绑定。 */
    static boolean enable(Context ctx) {
        final IBinder[] got = new IBinder[1];
        final CountDownLatch latch = new CountDownLatch(1);
        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName n, IBinder b) {
                got[0] = b;
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(ComponentName n) {
                // 绑上之后的断开用不到，忽略
            }
        };
        boolean bound = false;
        try {
            Intent it = new Intent().setComponent(new ComponentName(PKG, SVC));
            bound = ctx.bindService(it, conn, Context.BIND_AUTO_CREATE);
            Log.e(TAG, "eng bind=" + bound);
            if (!bound) {
                return false;
            }
            if (!latch.await(8, TimeUnit.SECONDS) || got[0] == null) {
                Log.e(TAG, "eng bind 超时/回调 null");
                return false;
            }
            IBinder settings = getService(got[0], "settings");
            if (settings == null) {
                Log.e(TAG, "eng getService(settings)=null");
                return false;
            }
            boolean ok = setAdbStatus(settings, true);
            Log.e(TAG, "eng setAdbStatus(true) -> " + ok);
            return ok;
        } catch (Throwable t) {
            Log.e(TAG, "eng adb fail: " + t);
            return false;
        } finally {
            if (bound) {
                try {
                    ctx.unbindService(conn);
                } catch (Throwable ignore) {
                    // ignore
                }
            }
        }
    }

    /** IEngineeringMode.getService(name)，transact 1。 */
    private static IBinder getService(IBinder eng, String name) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(D_ENG);
            d.writeString(name);
            eng.transact(1, d, r, 0);
            r.readException();
            return r.readStrongBinder();
        } catch (Throwable t) {
            Log.e(TAG, "eng getService fail: " + t);
            return null;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** ISettingsManager.setAdbStatus(on)，transact 6（getAdbStatus 是 7）。 */
    private static boolean setAdbStatus(IBinder settings, boolean on) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(D_SET);
            d.writeInt(on ? 1 : 0);
            boolean ok = settings.transact(6, d, r, 0);
            r.readException();
            return ok;
        } catch (Throwable t) {
            Log.e(TAG, "eng setAdbStatus fail: " + t);
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }
}
