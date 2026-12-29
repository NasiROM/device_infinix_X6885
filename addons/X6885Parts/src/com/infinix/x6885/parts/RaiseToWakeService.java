/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.TriggerEvent;
import android.hardware.TriggerEventListener;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Log;

/**
 * crDroid-only Raise-to-Wake / Pick-up helper for Infinix Hot 60 Pro (X6885-OP).
 *
 * <p>X6885 exposes Transsion's one-shot wake-up pickup sensor
 * ({@code android.sensor.pickup}, type 65635) and MediaTek's SCP wake-up tilt detector
 * ({@code android.sensor.tilt_detector}, type 22) with no standard TYPE_WAKE_GESTURE (23)
 * or TYPE_PICK_UP_GESTURE (25). Live testing showed {@code android.sensor.pickup} can stay
 * armed on SCP without emitting events, so this service arms both {@code pickup} via
 * {@code requestTriggerSensor()} (primary, matching stock XOS {@code WakeGestureListener},
 * ignoring {@code event.values}) and {@code tilt} via {@code registerListener()} (fallback,
 * gated by a short screen-off cooldown and a one-shot proximity pocket check on trigger).
 * Stays strictly disabled outside crDroid (EvoX patches WakeGestureListener, DozeSensors,
 * and LiftToWakePreferenceController directly).
 */
public class RaiseToWakeService extends Service {
    private static final String TAG = "X6885RaiseToWake";
    private static final String PROP_CRDROID_VERSION = "ro.crdroid.version";
    private static final String PICKUP_SENSOR_TYPE = "android.sensor.pickup";

    private static final String KEY_RAISE_TO_WAKE = "raise_to_wake_gesture";
    private static final String KEY_DOZE_PICK_UP = "doze_pick_up_gesture";
    private static final String KEY_DOZE_VIBRATE_MS = "doze_gesture_vibrate";
    private static final String ACTION_DOZE_PULSE = "com.android.systemui.doze.pulse";

    private static final long DEBOUNCE_MS = 2500L;
    private static final long SCREEN_OFF_COOLDOWN_MS = 1500L;
    private static final long PROX_CHECK_TIMEOUT_MS = 250L;
    private static final long WAKELOCK_TIMEOUT_MS = 1000L;

    // Eminent mn79911_ps emits 0.0 when covered (near) and 1.0 (or initial 5.0) when uncovered.
    private static final float PROX_NEAR_THRESHOLD = 0.5f;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private PowerManager mPowerManager;
    private PowerManager.WakeLock mWakeLock;
    private SensorManager mSensorManager;
    private Vibrator mVibrator;
    private Sensor mPickupSensor;
    private Sensor mTiltSensor;
    private Sensor mProximitySensor;

    private boolean mRegistered = false;
    private boolean mTriggerArmed = false;
    private boolean mTiltRegistered = false;
    private boolean mProxCheckPending = false;
    private long mLastTriggerElapsedMs = -DEBOUNCE_MS;
    private long mLastScreenOffElapsedMs = -SCREEN_OFF_COOLDOWN_MS;

    private final Runnable mRearmRunnable = this::updateTriggerState;
    private final Runnable mProxTimeoutRunnable = () -> finishTiltProxCheck(false, -1.0f, true);

    private final BroadcastReceiver mScreenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final String action = intent.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(action)) {
                mHandler.removeCallbacks(mRearmRunnable);
                cancelProxCheck();
                disarmSensors("screen_on");
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                mLastScreenOffElapsedMs = SystemClock.elapsedRealtime();
                updateTriggerState();
            } else if (Intent.ACTION_USER_SWITCHED.equals(action)) {
                updateTriggerState();
            }
        }
    };

    private final ContentObserver mSettingsObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange, Uri uri) {
            updateTriggerState();
        }
    };

    private final TriggerEventListener mTriggerListener = new TriggerEventListener() {
        @Override
        public void onTrigger(TriggerEvent event) {
            final boolean hasValues = event.values != null && event.values.length > 0;
            final float value = hasValues ? event.values[0] : Float.NaN;
            mHandler.post(() -> handlePickupTrigger(hasValues, value));
        }
    };

    private final SensorEventListener mTiltListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            final float value = (event.values != null && event.values.length > 0)
                    ? event.values[0]
                    : Float.NaN;
            mHandler.post(() -> handleTiltTrigger(value));
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    private final SensorEventListener mProxListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            final float dist = (event.values != null && event.values.length > 0)
                    ? event.values[0]
                    : Float.NaN;
            mHandler.post(() -> {
                if (!mProxCheckPending) {
                    return;
                }
                final float nearCutoff = Math.min(
                        PROX_NEAR_THRESHOLD, mProximitySensor.getMaximumRange());
                final boolean isNear = !Float.isNaN(dist) && dist < nearCutoff;
                finishTiltProxCheck(isNear, dist, false);
            });
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    public static boolean isCrDroid() {
        return !SystemProperties.get(PROP_CRDROID_VERSION, "").isEmpty();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isCrDroid()) {
            Log.i(TAG, "Non-crDroid ROM detected; stopping RaiseToWakeService");
            stopSelf();
            return;
        }

        mPowerManager = getSystemService(PowerManager.class);
        mSensorManager = getSystemService(SensorManager.class);
        mVibrator = getSystemService(Vibrator.class);
        if (mVibrator != null && !mVibrator.hasVibrator()) {
            mVibrator = null;
        }
        if (mPowerManager != null) {
            mWakeLock = mPowerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG);
            mWakeLock.setReferenceCounted(false);
        }

        mPickupSensor = findPickupSensor();
        mTiltSensor = findTiltSensor();
        mProximitySensor = (mSensorManager != null)
                ? mSensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY, true)
                : null;
        if (mProximitySensor == null && mSensorManager != null) {
            mProximitySensor = mSensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        }
        if (mPickupSensor == null && mTiltSensor == null) {
            Log.w(TAG, "Neither one-shot wake-up " + PICKUP_SENSOR_TYPE
                    + " nor wake-up TYPE_TILT_DETECTOR found; stopping");
            stopSelf();
            return;
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        registerReceiver(mScreenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);

        ContentResolver cr = getContentResolver();
        cr.registerContentObserver(
                Settings.Secure.getUriFor(KEY_RAISE_TO_WAKE),
                false,
                mSettingsObserver,
                UserHandle.USER_ALL);
        cr.registerContentObserver(
                Settings.Secure.getUriFor(KEY_DOZE_PICK_UP),
                false,
                mSettingsObserver,
                UserHandle.USER_ALL);

        mRegistered = true;
        Log.i(TAG, "Started pickup=" + sensorName(mPickupSensor)
                + " tilt=" + sensorName(mTiltSensor)
                + " prox=" + sensorName(mProximitySensor)
                + " interactive=" + isInteractive());
        updateTriggerState();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isCrDroid() || (mPickupSensor == null && mTiltSensor == null)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        updateTriggerState();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacksAndMessages(null);
        cancelProxCheck();
        disarmSensors("destroy");
        if (mRegistered) {
            try {
                unregisterReceiver(mScreenReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            getContentResolver().unregisterContentObserver(mSettingsObserver);
            mRegistered = false;
        }
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static String sensorName(Sensor sensor) {
        return sensor != null ? sensor.getName() + "(" + sensor.getStringType() + ")" : "null";
    }

    private Sensor findPickupSensor() {
        if (mSensorManager == null) {
            return null;
        }
        for (Sensor sensor : mSensorManager.getSensorList(Sensor.TYPE_ALL)) {
            if (sensor != null
                    && PICKUP_SENSOR_TYPE.equals(sensor.getStringType())
                    && sensor.isWakeUpSensor()
                    && sensor.getReportingMode() == Sensor.REPORTING_MODE_ONE_SHOT) {
                return sensor;
            }
        }
        return null;
    }

    private Sensor findTiltSensor() {
        if (mSensorManager == null) {
            return null;
        }
        Sensor tilt = mSensorManager.getDefaultSensor(Sensor.TYPE_TILT_DETECTOR, true);
        if (tilt != null) {
            return tilt;
        }
        for (Sensor sensor : mSensorManager.getSensorList(Sensor.TYPE_TILT_DETECTOR)) {
            if (sensor != null && sensor.isWakeUpSensor()) {
                return sensor;
            }
        }
        return null;
    }

    private boolean isInteractive() {
        return mPowerManager != null && mPowerManager.isInteractive();
    }

    private boolean isRaiseToWakeEnabled() {
        return Settings.Secure.getIntForUser(
                getContentResolver(),
                KEY_RAISE_TO_WAKE,
                0,
                UserHandle.USER_CURRENT) == 1;
    }

    private boolean isDozePickupEnabled() {
        return Settings.Secure.getIntForUser(
                getContentResolver(),
                KEY_DOZE_PICK_UP,
                0,
                UserHandle.USER_CURRENT) == 1;
    }

    private void updateTriggerState() {
        if (mSensorManager == null) {
            return;
        }
        final boolean raiseEnabled = isRaiseToWakeEnabled();
        final boolean pickupEnabled = isDozePickupEnabled();
        final boolean interactive = isInteractive();
        final boolean shouldArm = !interactive && (raiseEnabled || pickupEnabled);

        if (shouldArm) {
            armSensors(raiseEnabled, pickupEnabled);
        } else {
            mHandler.removeCallbacks(mRearmRunnable);
            cancelProxCheck();
            disarmSensors(interactive ? "interactive" : "disabled");
        }
    }

    private void armSensors(boolean raiseEnabled, boolean pickupEnabled) {
        if (mPickupSensor != null && !mTriggerArmed) {
            final boolean ok = mSensorManager.requestTriggerSensor(mTriggerListener, mPickupSensor);
            mTriggerArmed = ok;
            Log.i(TAG, "arm requestTriggerSensor(" + mPickupSensor.getName() + ") ok=" + ok
                    + " raise=" + raiseEnabled + " pickup=" + pickupEnabled);
        }
        if (mTiltSensor != null && !mTiltRegistered) {
            final boolean ok = mSensorManager.registerListener(
                    mTiltListener,
                    mTiltSensor,
                    SensorManager.SENSOR_DELAY_NORMAL,
                    0,
                    mHandler);
            mTiltRegistered = ok;
            Log.i(TAG, "arm registerListener(" + mTiltSensor.getName() + ") ok=" + ok
                    + " raise=" + raiseEnabled + " pickup=" + pickupEnabled);
        }
    }

    private void disarmSensors(String reason) {
        if (mSensorManager == null) {
            return;
        }
        if (mTriggerArmed && mPickupSensor != null) {
            final boolean ok = mSensorManager.cancelTriggerSensor(mTriggerListener, mPickupSensor);
            mTriggerArmed = false;
            Log.i(TAG, "cancel trigger (" + reason + ") ok=" + ok);
        }
        if (mTiltRegistered && mTiltSensor != null) {
            mSensorManager.unregisterListener(mTiltListener, mTiltSensor);
            mTiltRegistered = false;
            Log.i(TAG, "unregister tilt (" + reason + ")");
        }
    }

    private void handlePickupTrigger(boolean hasValues, float value) {
        // One-shot trigger sensors automatically cancel upon delivery.
        mTriggerArmed = false;

        if (isInteractive()) {
            Log.i(TAG, "pickup ignored: display already interactive (val=" + value + ")");
            return;
        }

        final boolean raiseEnabled = isRaiseToWakeEnabled();
        final boolean pickupEnabled = isDozePickupEnabled();
        if (!raiseEnabled && !pickupEnabled) {
            Log.i(TAG, "pickup ignored: both settings disabled");
            return;
        }

        // Match stock XOS WakeGestureListener$1.onTrigger: do not filter event.values.
        Log.i(TAG, "pickup trigger hasValues=" + hasValues + " val=" + value);
        fireWakeOrPulse("pickup", raiseEnabled);
    }

    private void handleTiltTrigger(float value) {
        if (isInteractive()) {
            return;
        }
        final boolean raiseEnabled = isRaiseToWakeEnabled();
        final boolean pickupEnabled = isDozePickupEnabled();
        if (!raiseEnabled && !pickupEnabled) {
            return;
        }

        final long nowElapsed = SystemClock.elapsedRealtime();
        final long sinceScreenOff = nowElapsed - mLastScreenOffElapsedMs;
        if (sinceScreenOff < SCREEN_OFF_COOLDOWN_MS) {
            Log.i(TAG, "tilt ignored: screen_off cooldown (" + sinceScreenOff + "ms < "
                    + SCREEN_OFF_COOLDOWN_MS + "ms, val=" + value + ")");
            return;
        }

        final long elapsedSinceLast = nowElapsed - mLastTriggerElapsedMs;
        if (elapsedSinceLast < DEBOUNCE_MS) {
            Log.i(TAG, "tilt debounced (" + elapsedSinceLast + "ms < " + DEBOUNCE_MS + "ms)");
            return;
        }

        if (mProximitySensor == null) {
            Log.i(TAG, "tilt trigger val=" + value + " (no proximity sensor)");
            fireWakeOrPulse("tilt", raiseEnabled);
            return;
        }

        if (mProxCheckPending) {
            return;
        }
        if (mWakeLock != null) {
            mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        }
        final boolean ok = mSensorManager.registerListener(
                mProxListener,
                mProximitySensor,
                SensorManager.SENSOR_DELAY_FASTEST,
                0,
                mHandler);
        if (!ok) {
            Log.w(TAG, "tilt prox register failed; firing wake directly");
            fireWakeOrPulse("tilt", raiseEnabled);
            return;
        }
        mProxCheckPending = true;
        mHandler.postDelayed(mProxTimeoutRunnable, PROX_CHECK_TIMEOUT_MS);
    }

    private void finishTiltProxCheck(boolean isNear, float dist, boolean timedOut) {
        if (!mProxCheckPending) {
            return;
        }
        cancelProxCheck();

        if (isInteractive()) {
            releaseWakeLock();
            return;
        }
        final boolean raiseEnabled = isRaiseToWakeEnabled();
        final boolean pickupEnabled = isDozePickupEnabled();
        if (!raiseEnabled && !pickupEnabled) {
            releaseWakeLock();
            return;
        }

        if (isNear) {
            Log.i(TAG, "tilt ignored: proximity near=" + dist);
            releaseWakeLock();
            return;
        }
        Log.i(TAG, "tilt trigger prox=" + dist + " timedOut=" + timedOut);
        fireWakeOrPulse("tilt", raiseEnabled);
    }

    private void releaseWakeLock() {
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
        }
    }

    private void cancelProxCheck() {
        mHandler.removeCallbacks(mProxTimeoutRunnable);
        if (mProxCheckPending && mSensorManager != null && mProximitySensor != null) {
            mSensorManager.unregisterListener(mProxListener, mProximitySensor);
        }
        mProxCheckPending = false;
    }

    private void fireWakeOrPulse(String source, boolean raiseEnabled) {
        final long nowElapsed = SystemClock.elapsedRealtime();
        final long elapsedSinceLast = nowElapsed - mLastTriggerElapsedMs;
        if (elapsedSinceLast < DEBOUNCE_MS) {
            long waitMs = DEBOUNCE_MS - elapsedSinceLast;
            Log.i(TAG, source + " debounced (" + elapsedSinceLast + "ms < " + DEBOUNCE_MS + "ms)");
            if ("pickup".equals(source)) {
                scheduleRearm(waitMs);
            }
            return;
        }
        mLastTriggerElapsedMs = nowElapsed;

        if (raiseEnabled) {
            Log.i(TAG, source + " -> wakeUp(WAKE_REASON_GESTURE)");
            if (mWakeLock != null) {
                mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
            }
            mPowerManager.wakeUp(
                    SystemClock.uptimeMillis(),
                    PowerManager.WAKE_REASON_GESTURE,
                    TAG);
            maybeVibrate();
            // Re-arm defensively in case wakeUp() was suppressed (e.g. proximity lock);
            // ACTION_SCREEN_ON cancels mRearmRunnable and disarms if the wake succeeds.
            scheduleRearm(DEBOUNCE_MS);
        } else {
            Log.i(TAG, source + " -> broadcast " + ACTION_DOZE_PULSE);
            if (mWakeLock != null) {
                mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
            }
            Intent pulseIntent = new Intent(ACTION_DOZE_PULSE);
            pulseIntent.setPackage("com.android.systemui");
            sendBroadcastAsUser(pulseIntent, UserHandle.CURRENT);
            maybeVibrate();
            scheduleRearm(DEBOUNCE_MS);
        }
    }

    private void scheduleRearm(long delayMs) {
        mHandler.removeCallbacks(mRearmRunnable);
        mHandler.postDelayed(mRearmRunnable, Math.max(0L, delayMs));
    }

    private void maybeVibrate() {
        if (mVibrator == null) {
            return;
        }
        final int vibrateMs = Settings.Secure.getIntForUser(
                getContentResolver(),
                KEY_DOZE_VIBRATE_MS,
                0,
                UserHandle.USER_CURRENT);
        if (vibrateMs > 0) {
            mVibrator.vibrate(VibrationEffect.createOneShot(
                    vibrateMs, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }
}
