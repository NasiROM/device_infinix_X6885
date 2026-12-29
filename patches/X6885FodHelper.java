package com.android.server.biometrics.sensors.fingerprint.aidl;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;
import android.hardware.biometrics.SensorLocationInternal;
import android.hardware.display.DisplayManager;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.PowerManager;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;
import android.view.Display;
import android.view.SurfaceControl;

import com.android.server.biometrics.sensors.fingerprint.Udfps;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Hardware UDFPS + DT2W helper for Infinix Hot 60 Pro (X6885-OP, jiiov/ANC_HAL + VTDR6126A).
 * Matches proven HyperOS v16 ANC_HAL lifecycle, adapted for AOSP SystemUI UdfpsController:
 *   - Writes /proc/fingerprint_status ("1"/"0") for kernel TP/FP arming
 *   - Deduplicates IExSessionV2(10, 1/0) and resets cmd10(0) on finger lift & sample capture
 *   - Handles screen-off ANC_HAL touch events from focaltech_ft3683g EV_KEY 195 (raw=7, vendor=2/3):
 *       wakes display via PowerManager.wakeUp(WAKE_REASON_WAKE_KEY), waits for Display.STATE_ON,
 *       then triggers SystemUI UdfpsController illumination via sentinel onAcquired(9901/9902)
 *   - Controls hardware LHBM via /sys/kernel/tran_display/lcm_hbm_state ("1\n"/"0\n") ONLY after
 *       UdfpsController calls onPointerDown() (post STATE_ON + white dot illumination)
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

    // Transsion ANC_HAL raw AcquiredInfo.VENDOR (7) touch codes from focaltech_ft3683g EV_KEY 195.
    public static final int HAL_ACQUIRED_VENDOR = 7;
    public static final int HAL_VENDOR_FINGER_DOWN = 2;
    public static final int HAL_VENDOR_FINGER_UP = 3;
    public static final int HAL_VENDOR_TOUCH_EXTRA = 20;

    // Private IUdfpsOverlayController.onAcquired(sensorId, acquiredInfo) sentinels intercepted at
    // the top of SystemUI UdfpsController.UdfpsOverlayController.onAcquired() before error/lockout.
    public static final int ACQUIRED_SYNTHETIC_FINGER_DOWN = 9901;
    public static final int ACQUIRED_SYNTHETIC_FINGER_UP = 9902;

    private static final int DEFAULT_X = 540;
    private static final int DEFAULT_Y = 2173;
    private static final int DEFAULT_R = 75;
    private static final long UI_READY_DELAY_MS = 35L;
    private static final long HBM_MODE_COOLDOWN_MS = 600L;
    private static final long MODE_FLUSH_DELAY_MS = 650L;
    private static final long DISPLAY_ON_POLL_MS = 25L;
    private static final int DISPLAY_ON_MAX_ATTEMPTS = 24; // 600ms (SF.setDisplayPowerMode ~220ms)
    private static final long OVERLAY_SETTLE_DELAY_MS = 32L;
    private static final long DOZE_TOUCH_GRACE_MS = 30L;

    private static volatile IBinder sExtBinder;
    private static volatile Udfps sActiveClient;
    private static volatile boolean sFingerDown = false;
    private static volatile boolean sHalFingerDown = false;
    private static volatile boolean sSyntheticDownSent = false;
    private static volatile boolean sSendingUiReady = false;
    private static volatile long sModeLockUntil = 0L;

    private static int sActiveUserId = 0;
    private static int sWakeGeneration = 0;
    private static IntConsumer sOverlayEventSender;

    private static boolean sHbmOn = true; // force clean "0\n" reset on first start/stop
    private static boolean sFpStatusOn = false;
    private static boolean sCmd10On = false;
    private static Handler sHandler;
    private static Runnable sUiReadyRunnable;
    private static Runnable sScreenOnPollRunnable;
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

    public static void onClientStart(@Nullable Udfps client) {
        onClientStart(client, 0, null);
    }

    public static synchronized void onClientStart(
            @Nullable Udfps client, int userId, @Nullable IntConsumer overlayEventSender) {
        if (!isFodDevice()) {
            return;
        }
        Slog.i(TAG, "onClientStart("
                + (client != null ? client.getClass().getSimpleName() : "null")
                + ", user=" + userId
                + ", overlayHook=" + (overlayEventSender != null) + ")");
        cancelUiReadyLocked();
        cancelScreenOnPollLocked();
        sWakeGeneration++;
        sActiveClient = client;
        sActiveUserId = userId;
        sOverlayEventSender = overlayEventSender;
        sFingerDown = false;
        sHalFingerDown = false;
        sSyntheticDownSent = false;
        setHbmLocked(false);
        setFpStatusLocked(true);
        setCmd10Locked(true);
    }

    public static void onClientStop() {
        if (!isFodDevice()) {
            return;
        }
        final IntConsumer notifyUp;
        synchronized (X6885FodHelper.class) {
            Slog.i(TAG, "onClientStop");
            cancelUiReadyLocked();
            cancelScreenOnPollLocked();
            sWakeGeneration++;
            notifyUp = sSyntheticDownSent ? sOverlayEventSender : null;
            sFingerDown = false;
            sHalFingerDown = false;
            sSyntheticDownSent = false;
            sActiveClient = null;
            sOverlayEventSender = null;
            setHbmLocked(false);
            setFpStatusLocked(false);
            setCmd10Locked(false);
            scheduleFlushDeferredModeSpecsLocked();
        }
        dispatchOverlayEvent(notifyUp, ACQUIRED_SYNTHETIC_FINGER_UP);
    }

    public static synchronized void onFingerDown(@Nullable Udfps client) {
        if (!isFodDevice()) {
            return;
        }
        if (client != null) {
            sActiveClient = client;
        }
        cancelScreenOnPollLocked();
        if (sFingerDown) {
            Slog.i(TAG, "onFingerDown (already down; ignored)");
            return;
        }
        Slog.i(TAG, "onFingerDown");
        sFingerDown = true;
        sModeLockUntil = SystemClock.uptimeMillis() + HBM_MODE_COOLDOWN_MS;
        setFpStatusLocked(true);
        setHbmLocked(true);
        setCmd10Locked(true);
        cancelUiReadyLocked();
        final int gen = ++sWakeGeneration;
        Handler h = getHandler();
        final Udfps target = sActiveClient;
        sUiReadyRunnable = () -> {
            synchronized (X6885FodHelper.class) {
                if (!sFingerDown || sWakeGeneration != gen) {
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
        cancelScreenOnPollLocked();
        sWakeGeneration++;
        sFingerDown = false;
        sSyntheticDownSent = false;
        setHbmLocked(false);
        setCmd10Locked(false);
        scheduleFlushDeferredModeSpecsLocked();
    }

    public static void onSampleCaptured() {
        if (!isFodDevice()) {
            return;
        }
        final IntConsumer notifyUp;
        synchronized (X6885FodHelper.class) {
            Slog.i(TAG, "onSampleCaptured");
            cancelUiReadyLocked();
            cancelScreenOnPollLocked();
            sWakeGeneration++;
            notifyUp = sSyntheticDownSent ? sOverlayEventSender : null;
            sFingerDown = false;
            sSyntheticDownSent = false;
            setHbmLocked(false);
            setCmd10Locked(false);
            scheduleFlushDeferredModeSpecsLocked();
        }
        dispatchOverlayEvent(notifyUp, ACQUIRED_SYNTHETIC_FINGER_UP);
    }

    /**
     * Intercepts raw ANC_HAL vendor touch events from AidlResponseHandler.onAcquired(byte, int).
     * Returns true when consumed so raw (6, 2/3/20) never reach SystemUI toast/lockout paths.
     */
    public static boolean onHalAcquired(@Nullable Context context, int rawInfo, int vendorCode) {
        if (!isFodDevice() || rawInfo != HAL_ACQUIRED_VENDOR) {
            return false;
        }
        if (vendorCode == HAL_VENDOR_TOUCH_EXTRA) {
            return true;
        }
        if (vendorCode == HAL_VENDOR_FINGER_DOWN) {
            final Context ctx = resolveContext(context);
            final int gen;
            final int userId;
            synchronized (X6885FodHelper.class) {
                if (sActiveClient == null) {
                    return true;
                }
                sHalFingerDown = true;
                if (sFingerDown) {
                    return true;
                }
                cancelScreenOnPollLocked();
                gen = ++sWakeGeneration;
                userId = sActiveUserId;
            }
            getHandler().post(() -> handleHalFingerDown(ctx, userId, gen));
            return true;
        }
        if (vendorCode == HAL_VENDOR_FINGER_UP) {
            final IntConsumer notifyUp;
            synchronized (X6885FodHelper.class) {
                sHalFingerDown = false;
                cancelScreenOnPollLocked();
                sWakeGeneration++;
                notifyUp = sSyntheticDownSent ? sOverlayEventSender : null;
                sSyntheticDownSent = false;
                if (sFingerDown) {
                    cancelUiReadyLocked();
                    sFingerDown = false;
                    setHbmLocked(false);
                    setCmd10Locked(false);
                    scheduleFlushDeferredModeSpecsLocked();
                }
            }
            dispatchOverlayEvent(notifyUp, ACQUIRED_SYNTHETIC_FINGER_UP);
            return true;
        }
        return false;
    }

    private static Context resolveContext(@Nullable Context context) {
        if (context == null) {
            return null;
        }
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }

    private static void handleHalFingerDown(@Nullable Context ctx, int userId, int gen) {
        synchronized (X6885FodHelper.class) {
            if (!sHalFingerDown || sFingerDown || sActiveClient == null || sWakeGeneration != gen) {
                return;
            }
        }
        if (ctx == null) {
            Slog.w(TAG, "halFingerDown dropped: null Context");
            return;
        }
        PowerManager pm = null;
        boolean interactive = false;
        try {
            pm = ctx.getSystemService(PowerManager.class);
            if (pm != null) {
                interactive = pm.isInteractive();
            }
        } catch (Throwable t) {
            Slog.w(TAG, "isInteractive check failed", t);
        }
        boolean dispOn = isDisplayOn(ctx);
        if (interactive && dispOn) {
            // Normal screen-ON path: SystemUI touch arrives within ~6ms and calls onPointerDown().
            return;
        }
        if (!isScreenOffUnlockEnabled(ctx, userId)) {
            Slog.i(TAG, "halFingerDown ignored: screen-off UDFPS disabled for user " + userId);
            return;
        }
        if (dispOn) {
            // Already STATE_ON in DOZE policy: give SystemUI's direct touch a short grace window
            // before sending a synthetic illumination trigger.
            scheduleSyntheticTrigger(gen, DOZE_TOUCH_GRACE_MS);
            return;
        }
        Slog.i(TAG, "halFingerDown (screen OFF/doze) -> wakeUp(WAKE_REASON_WAKE_KEY) + poll STATE_ON");
        if (pm != null) {
            try {
                pm.wakeUp(SystemClock.uptimeMillis(),
                        PowerManager.WAKE_REASON_WAKE_KEY, "X6885Fod");
            } catch (Throwable t) {
                Slog.w(TAG, "wakeUp failed", t);
                return;
            }
        } else {
            Slog.w(TAG, "halFingerDown aborted: PowerManager null");
            return;
        }
        scheduleScreenOnPoll(ctx, gen, 0);
    }

    private static void scheduleScreenOnPoll(@NonNull Context ctx, int gen, int attempt) {
        final Runnable poll = () -> {
            synchronized (X6885FodHelper.class) {
                if (!sHalFingerDown || sFingerDown || sActiveClient == null
                        || sWakeGeneration != gen) {
                    return;
                }
            }
            if (isDisplayOn(ctx)) {
                Slog.i(TAG, "screen STATE_ON reached after "
                        + (attempt * DISPLAY_ON_POLL_MS) + "ms -> settle & illuminate");
                scheduleSyntheticTrigger(gen, OVERLAY_SETTLE_DELAY_MS);
                return;
            }
            if (attempt < DISPLAY_ON_MAX_ATTEMPTS) {
                scheduleScreenOnPoll(ctx, gen, attempt + 1);
            } else {
                Slog.w(TAG, "screen STATE_ON timeout after "
                        + (DISPLAY_ON_MAX_ATTEMPTS * DISPLAY_ON_POLL_MS) + "ms");
            }
        };
        synchronized (X6885FodHelper.class) {
            if (sWakeGeneration != gen) {
                return;
            }
            cancelScreenOnPollLocked();
            sScreenOnPollRunnable = poll;
        }
        getHandler().postDelayed(poll, DISPLAY_ON_POLL_MS);
    }

    private static void scheduleSyntheticTrigger(int gen, long delayMs) {
        final Runnable trigger = () -> {
            final IntConsumer sender;
            synchronized (X6885FodHelper.class) {
                sScreenOnPollRunnable = null;
                if (!sHalFingerDown || sFingerDown || sActiveClient == null
                        || sWakeGeneration != gen) {
                    return;
                }
                sender = sOverlayEventSender;
                if (sender == null) {
                    Slog.w(TAG, "synthetic FOD down skipped: no overlayEventSender");
                    return;
                }
                sSyntheticDownSent = true;
            }
            Slog.i(TAG, "dispatch synthetic FOD down (" + ACQUIRED_SYNTHETIC_FINGER_DOWN + ")");
            dispatchOverlayEvent(sender, ACQUIRED_SYNTHETIC_FINGER_DOWN);
        };
        synchronized (X6885FodHelper.class) {
            if (sWakeGeneration != gen) {
                return;
            }
            cancelScreenOnPollLocked();
            sScreenOnPollRunnable = trigger;
        }
        getHandler().postDelayed(trigger, delayMs);
    }

    private static void dispatchOverlayEvent(@Nullable IntConsumer sender, int acquiredSentinel) {
        if (sender == null) {
            return;
        }
        try {
            sender.accept(acquiredSentinel);
        } catch (Throwable t) {
            Slog.w(TAG, "dispatchOverlayEvent(" + acquiredSentinel + ") failed", t);
        }
    }

    private static boolean isDisplayOn(@NonNull Context ctx) {
        try {
            DisplayManager dm = ctx.getSystemService(DisplayManager.class);
            if (dm != null) {
                Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (d != null) {
                    return d.getState() == Display.STATE_ON;
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "isDisplayOn check failed", t);
        }
        return false;
    }

    private static boolean isScreenOffUnlockEnabled(@NonNull Context ctx, int userId) {
        try {
            boolean supported = ctx.getResources().getBoolean(
                    com.android.internal.R.bool.config_screen_off_udfps_enabled);
            if (!supported) {
                return false;
            }
            int defaultEnabled = ctx.getResources().getBoolean(
                    com.android.internal.R.bool.config_screen_off_udfps_default_on) ? 1 : 0;
            return Settings.Secure.getIntForUser(
                    ctx.getContentResolver(),
                    Settings.Secure.SCREEN_OFF_UNLOCK_UDFPS_ENABLED,
                    defaultEnabled,
                    userId) != 0;
        } catch (Throwable t) {
            Slog.w(TAG, "isScreenOffUnlockEnabled lookup failed; defaulting false", t);
            return false;
        }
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

    private static void cancelScreenOnPollLocked() {
        if (sScreenOnPollRunnable != null && sHandler != null) {
            sHandler.removeCallbacks(sScreenOnPollRunnable);
            sScreenOnPollRunnable = null;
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
