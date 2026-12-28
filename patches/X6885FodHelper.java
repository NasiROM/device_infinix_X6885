package com.android.server.biometrics.sensors.fingerprint.aidl;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.hardware.biometrics.SensorLocationInternal;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.util.Slog;
import android.view.SurfaceControl;

import com.android.server.biometrics.sensors.fingerprint.Udfps;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Hardware UDFPS + DT2W helper for Infinix Hot 60 Pro (X6885-OP, jiiov/silead + VTDR6126A).
 * Matches proven HyperOS v16 / Infinity-X v10 ANC_HAL lifecycle:
 *   - Writes /proc/fingerprint_status ("1"/"0") for kernel TP/FP arming
 *   - Deduplicates IExSessionV2(10, 1/0) and resets cmd10(0) on finger lift & sample capture
 *   - Controls hardware LHBM via /sys/kernel/tran_display/lcm_hbm_state ("1\n"/"0\n")
 *   - Suppresses premature SystemUI UDFPS_UI_READY and fires a single settled cmd(13,1)+onUiReady
 *   - Defers display mode spec switches during FOD/HBM (+600ms cooldown) to prevent DSI glitches
 * Only active when ro.hardware.fp.fod=true.
 */
public final class X6885FodHelper {
    private static final String TAG = "X6885FodHelper";
    private static final String HBM_NODE = "/sys/kernel/tran_display/lcm_hbm_state";
    private static final String FP_STATUS_NODE = "/proc/fingerprint_status";
    private static final String GESTURE_NODE = "/proc/gesture_function";
    private static final String MAIN_GESTURE_NODE = "/proc/main_gesture_function";
    private static final String GESTURE_FLAG_NODE = "/proc/gesture_flag";
    private static final String MAIN_GESTURE_FLAG_NODE = "/proc/main_gesture_flag";
    private static final String FP_SERVICE =
            "android.hardware.biometrics.fingerprint.IFingerprint/default";
    private static final String EXT_DESCRIPTOR =
            "vendor.hardware.biometrics.extension.fingerprint.IExSessionV2";

    private static final int DEFAULT_X = 540;
    private static final int DEFAULT_Y = 2173;
    private static final int DEFAULT_R = 75;
    private static final long UI_READY_DELAY_MS = 35L;
    private static final long HBM_MODE_COOLDOWN_MS = 600L;
    private static final long MODE_FLUSH_DELAY_MS = 650L;

    private static volatile IBinder sExtBinder;
    private static volatile Udfps sActiveClient;
    private static volatile boolean sFingerDown = false;
    private static volatile boolean sSendingUiReady = false;
    private static volatile long sModeLockUntil = 0L;

    private static boolean sHbmOn = true; // force clean "0\n" reset on first start/stop
    private static boolean sFpStatusOn = false;
    private static boolean sCmd10On = false;
    private static Handler sHandler;
    private static Runnable sUiReadyRunnable;
    private static Runnable sFlushModeRunnable;

    private static IBinder sDeferredDisplayToken;
    private static SurfaceControl.DesiredDisplayModeSpecs[] sDeferredModeSpecs;
    private static int sDeferredBacklightRaw = -1;
    private static IntConsumer sBacklightFlusher;

    private X6885FodHelper() {}

    public static boolean isFodDevice() {
        return SystemProperties.getBoolean("ro.hardware.fp.fod", false);
    }

    private static synchronized Handler getHandler() {
        if (sHandler == null) {
            HandlerThread ht = new HandlerThread("X6885Fod");
            ht.start();
            sHandler = new Handler(ht.getLooper());
        }
        return sHandler;
    }

    @NonNull
    public static List<SensorLocationInternal> getSensorLocations() {
        int cx = DEFAULT_X;
        int cy = DEFAULT_Y;
        int r = DEFAULT_R;
        try {
            String xy = SystemProperties.get("persist.vendor.sys.fp.fod.location.X_Y", "");
            String wh = SystemProperties.get("persist.vendor.sys.fp.fod.size.width_height", "");
            if (!xy.isEmpty() && !wh.isEmpty()) {
                String[] xyParts = xy.split(",");
                String[] whParts = wh.split(",");
                if (xyParts.length == 2 && whParts.length == 2) {
                    int x0 = Integer.parseInt(xyParts[0].trim());
                    int y0 = Integer.parseInt(xyParts[1].trim());
                    int w = Integer.parseInt(whParts[0].trim());
                    int h = Integer.parseInt(whParts[1].trim());
                    if (w > 0 && h > 0) {
                        cx = x0 + (w / 2);
                        cy = y0 + (h / 2);
                        r = Math.min(w, h) / 2;
                    }
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "Failed to parse FOD location props; using defaults", t);
        }
        return Collections.singletonList(new SensorLocationInternal("", cx, cy, r));
    }

    public static boolean isDisplayModeChangeBlocked() {
        if (!isFodDevice()) {
            return false;
        }
        if (sActiveClient != null || sFingerDown || (sHbmOn && sModeLockUntil != 0L)) {
            return true;
        }
        return SystemClock.uptimeMillis() < sModeLockUntil;
    }

    public static boolean shouldDeferDisplayModeSpecs(
            IBinder displayToken, SurfaceControl.DesiredDisplayModeSpecs[] specs) {
        if (!isFodDevice()) {
            return false;
        }
        synchronized (X6885FodHelper.class) {
            if (isDisplayModeChangeBlocked()) {
                sDeferredDisplayToken = displayToken;
                sDeferredModeSpecs = specs;
                return true;
            }
            sDeferredDisplayToken = null;
            sDeferredModeSpecs = null;
            return false;
        }
    }

    private static synchronized void scheduleFlushDeferredModeSpecsLocked() {
        if (sDeferredDisplayToken == null || sDeferredModeSpecs == null) {
            return;
        }
        Handler h = getHandler();
        if (sFlushModeRunnable != null) {
            h.removeCallbacks(sFlushModeRunnable);
        }
        sFlushModeRunnable = X6885FodHelper::flushDeferredDisplayModeSpecs;
        h.postDelayed(sFlushModeRunnable, MODE_FLUSH_DELAY_MS);
    }

    private static void flushDeferredDisplayModeSpecs() {
        final IBinder token;
        final SurfaceControl.DesiredDisplayModeSpecs[] specs;
        synchronized (X6885FodHelper.class) {
            if (isDisplayModeChangeBlocked()) {
                return;
            }
            token = sDeferredDisplayToken;
            specs = sDeferredModeSpecs;
            sDeferredDisplayToken = null;
            sDeferredModeSpecs = null;
            sFlushModeRunnable = null;
        }
        if (token != null && specs != null) {
            try {
                SurfaceControl.setDesiredDisplayModeSpecs(token, specs);
            } catch (Throwable t) {
                Slog.w(TAG, "flushDeferredDisplayModeSpecs failed", t);
            }
        }
    }

    public static synchronized void onClientStart(@Nullable Udfps client) {
        if (!isFodDevice()) {
            return;
        }
        Slog.i(TAG, "onClientStart(" + (client != null ? client.getClass().getSimpleName() : "null") + ")");
        cancelUiReadyLocked();
        sActiveClient = client;
        sFingerDown = false;
        setHbmLocked(false);
        setFpStatusLocked(true);
        setCmd10Locked(true);
    }

    public static synchronized void onClientStop() {
        if (!isFodDevice()) {
            return;
        }
        Slog.i(TAG, "onClientStop");
        cancelUiReadyLocked();
        sFingerDown = false;
        sActiveClient = null;
        setHbmLocked(false);
        setFpStatusLocked(false);
        setCmd10Locked(false);
        scheduleFlushDeferredModeSpecsLocked();
    }

    public static synchronized void onFingerDown(@Nullable Udfps client) {
        if (!isFodDevice()) {
            return;
        }
        Slog.i(TAG, "onFingerDown");
        if (client != null) {
            sActiveClient = client;
        }
        sFingerDown = true;
        sModeLockUntil = SystemClock.uptimeMillis() + HBM_MODE_COOLDOWN_MS;
        setFpStatusLocked(true);
        setHbmLocked(true);
        setCmd10Locked(true);
        cancelUiReadyLocked();
        Handler h = getHandler();
        final Udfps target = sActiveClient;
        sUiReadyRunnable = () -> {
            synchronized (X6885FodHelper.class) {
                if (!sFingerDown) {
                    return;
                }
                Slog.i(TAG, "uiReady settled -> cmd(13,1) + session.onUiReady()");
                sendExtensionCommand(13, 1);
            }
            if (target != null) {
                sSendingUiReady = true;
                try {
                    target.onUdfpsUiEvent(FingerprintManager.UDFPS_UI_READY);
                } catch (Throwable t) {
                    Slog.w(TAG, "onUdfpsUiEvent(UI_READY) failed", t);
                } finally {
                    sSendingUiReady = false;
                }
            }
        };
        h.postDelayed(sUiReadyRunnable, UI_READY_DELAY_MS);
    }

    public static synchronized void onFingerUp() {
        if (!isFodDevice()) {
            return;
        }
        Slog.i(TAG, "onFingerUp");
        cancelUiReadyLocked();
        sFingerDown = false;
        setHbmLocked(false);
        setCmd10Locked(false);
        scheduleFlushDeferredModeSpecsLocked();
    }

    public static synchronized void onSampleCaptured() {
        if (!isFodDevice()) {
            return;
        }
        Slog.i(TAG, "onSampleCaptured");
        cancelUiReadyLocked();
        sFingerDown = false;
        setHbmLocked(false);
        setCmd10Locked(false);
        scheduleFlushDeferredModeSpecsLocked();
    }

    /**
     * Returns true if the event was handled/suppressed and caller should NOT forward to HAL.
     */
    public static boolean handleUdfpsUiEvent(int event) {
        if (!isFodDevice()) {
            return false;
        }
        if (event == FingerprintManager.UDFPS_UI_OVERLAY_SHOWN) {
            synchronized (X6885FodHelper.class) {
                setFpStatusLocked(true);
                setCmd10Locked(true);
            }
            return false;
        }
        if (event == FingerprintManager.UDFPS_UI_READY) {
            if (sSendingUiReady) {
                return false;
            }
            // Suppress premature SystemUI UI_READY; onFingerDown fires a single settled cmd(13,1)+UI_READY.
            return true;
        }
        return false;
    }

    public static void setDoubleTapWake(boolean enabled) {
        if (!isFodDevice()) {
            return;
        }
        String cmd = enabled ? "cc1" : "cc2";
        Slog.i(TAG, "setDoubleTapWake(" + enabled + ") -> " + cmd);
        writeNode(GESTURE_NODE, cmd);
        writeNode(MAIN_GESTURE_NODE, cmd);
        if (enabled) {
            writeNode(GESTURE_FLAG_NODE, "0");
            writeNode(MAIN_GESTURE_FLAG_NODE, "0");
        }
    }

    private static void cancelUiReadyLocked() {
        if (sUiReadyRunnable != null && sHandler != null) {
            sHandler.removeCallbacks(sUiReadyRunnable);
            sUiReadyRunnable = null;
        }
    }

    public static boolean deferBacklightIfHbm(int raw, IntConsumer flusher) {
        if (!isFodDevice()) {
            return false;
        }
        synchronized (X6885FodHelper.class) {
            if (!sHbmOn || sModeLockUntil == 0L) {
                return false;
            }
            sDeferredBacklightRaw = raw;
            sBacklightFlusher = flusher;
            return true;
        }
    }

    public static void clearDeferredBacklight() {
        if (!isFodDevice()) {
            return;
        }
        synchronized (X6885FodHelper.class) {
            sDeferredBacklightRaw = -1;
            sBacklightFlusher = null;
        }
    }

    private static void setHbmLocked(boolean enable) {
        if (sHbmOn == enable) {
            return;
        }
        sHbmOn = enable;
        if (!enable) {
            sModeLockUntil = SystemClock.uptimeMillis() + HBM_MODE_COOLDOWN_MS;
        }
        Slog.i(TAG, "setHbm(" + enable + ")");
        writeNode(HBM_NODE, enable ? "1\n" : "0\n");
        if (!enable && sDeferredBacklightRaw >= 0 && sBacklightFlusher != null) {
            final int raw = sDeferredBacklightRaw;
            final IntConsumer flusher = sBacklightFlusher;
            sDeferredBacklightRaw = -1;
            sBacklightFlusher = null;
            getHandler().post(() -> {
                try {
                    flusher.accept(raw);
                } catch (Throwable t) {
                    Slog.w(TAG, "flush deferred backlight failed", t);
                }
            });
        }
    }

    private static void setFpStatusLocked(boolean enable) {
        if (sFpStatusOn == enable) {
            return;
        }
        sFpStatusOn = enable;
        Slog.i(TAG, "setFpStatus(" + enable + ")");
        writeNode(FP_STATUS_NODE, enable ? "1" : "0");
    }

    private static void setCmd10Locked(boolean enable) {
        if (sCmd10On == enable) {
            return;
        }
        sCmd10On = enable;
        sendExtensionCommand(10, enable ? 1 : 0);
    }

    private static void writeNode(String path, String val) {
        try (FileOutputStream fos = new FileOutputStream(path)) {
            fos.write(val.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable t) {
            Slog.w(TAG, "Failed writing " + path, t);
        }
    }

    private static void sendExtensionCommand(int cmd, int arg) {
        try {
            IBinder ext = sExtBinder;
            if (ext == null || !ext.isBinderAlive()) {
                IBinder fp = ServiceManager.getService(FP_SERVICE);
                if (fp == null) {
                    Slog.w(TAG, "FP service null for cmd(" + cmd + "," + arg + ")");
                    return;
                }
                ext = fp.getExtension();
                sExtBinder = ext;
                if (ext == null) {
                    Slog.w(TAG, "FP extension null for cmd(" + cmd + "," + arg + ")");
                    return;
                }
            }
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(EXT_DESCRIPTOR);
                data.writeInt(cmd);
                data.writeInt(arg);
                boolean ok = ext.transact(1, data, reply, 0);
                reply.readException();
                Slog.i(TAG, "IExSessionV2(" + cmd + "," + arg + ") ok=" + ok);
            } finally {
                reply.recycle();
                data.recycle();
            }
        } catch (Throwable t) {
            Slog.w(TAG, "IExSessionV2(" + cmd + "," + arg + ") failed", t);
            sExtBinder = null;
        }
    }
}
