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
 * <p>X6885 exposes only Transsion's one-shot wake-up pickup sensor
 * ({@code android.sensor.pickup}, type 65635) with no standard TYPE_WAKE_GESTURE (23)
 * or TYPE_PICK_UP_GESTURE (25). crDroid's built-in {@code PickupSensor} calls
 * {@code SensorManager.registerListener()}, which SystemSensorManager rejects for
 * one-shot sensors. This service uses {@code requestTriggerSensor()} instead and
 * stays strictly disabled outside crDroid (EvoX already patches WakeGestureListener,
 * DozeSensors, and LiftToWakePreferenceController).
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
    private static final long WAKELOCK_TIMEOUT_MS = 1000L;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private PowerManager mPowerManager;
    private PowerManager.WakeLock mWakeLock;
    private SensorManager mSensorManager;
    private Vibrator mVibrator;
    private Sensor mPickupSensor;

    private boolean mRegistered = false;
    private boolean mTriggerArmed = false;
    private long mLastTriggerElapsedMs = -DEBOUNCE_MS;

    private final Runnable mRearmRunnable = this::updateTriggerState;

    private final BroadcastReceiver mScreenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final String action = intent.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(action)) {
                mHandler.removeCallbacks(mRearmRunnable);
                disarmTrigger("screen_on");
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)
                    || Intent.ACTION_USER_SWITCHED.equals(action)) {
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
            final float value = (event.values != null && event.values.length > 0)
                    ? event.values[0]
                    : 1.0f;
            final boolean hasValues = event.values != null && event.values.length > 0;
            mHandler.post(() -> handlePickupTrigger(hasValues, value));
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
        if (mPickupSensor == null) {
            Log.w(TAG, "One-shot wake-up " + PICKUP_SENSOR_TYPE + " not found; stopping");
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
        Log.i(TAG, "Started with sensor=" + mPickupSensor.getName()
                + " type=" + mPickupSensor.getStringType()
                + " interactive=" + isInteractive());
        updateTriggerState();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isCrDroid() || mPickupSensor == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        updateTriggerState();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacksAndMessages(null);
        disarmTrigger("destroy");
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
        if (mPickupSensor == null || mSensorManager == null) {
            return;
        }
        final boolean raiseEnabled = isRaiseToWakeEnabled();
        final boolean pickupEnabled = isDozePickupEnabled();
        final boolean interactive = isInteractive();
        final boolean shouldArm = !interactive && (raiseEnabled || pickupEnabled);

        if (shouldArm) {
            armTrigger(raiseEnabled, pickupEnabled);
        } else {
            mHandler.removeCallbacks(mRearmRunnable);
            disarmTrigger(interactive ? "interactive" : "disabled");
        }
    }

    private void armTrigger(boolean raiseEnabled, boolean pickupEnabled) {
        if (mTriggerArmed) {
            return;
        }
        final boolean ok = mSensorManager.requestTriggerSensor(mTriggerListener, mPickupSensor);
        mTriggerArmed = ok;
        Log.i(TAG, "arm requestTriggerSensor(" + mPickupSensor.getName() + ") ok=" + ok
                + " raise=" + raiseEnabled + " pickup=" + pickupEnabled);
    }

    private void disarmTrigger(String reason) {
        if (!mTriggerArmed || mSensorManager == null || mPickupSensor == null) {
            return;
        }
        final boolean ok = mSensorManager.cancelTriggerSensor(mTriggerListener, mPickupSensor);
        mTriggerArmed = false;
        Log.i(TAG, "cancel trigger (" + reason + ") ok=" + ok);
    }

    private void handlePickupTrigger(boolean hasValues, float value) {
        // One-shot trigger sensors automatically cancel upon delivery.
        mTriggerArmed = false;

        if (isInteractive()) {
            Log.i(TAG, "trigger ignored: display already interactive");
            return;
        }

        final boolean raiseEnabled = isRaiseToWakeEnabled();
        final boolean pickupEnabled = isDozePickupEnabled();
        if (!raiseEnabled && !pickupEnabled) {
            Log.i(TAG, "trigger ignored: both settings disabled");
            return;
        }

        if (hasValues && value == 0f) {
            Log.i(TAG, "trigger ignored: value=0.0");
            scheduleRearm(DEBOUNCE_MS);
            return;
        }

        final long nowElapsed = SystemClock.elapsedRealtime();
        final long elapsedSinceLast = nowElapsed - mLastTriggerElapsedMs;
        if (elapsedSinceLast < DEBOUNCE_MS) {
            long waitMs = DEBOUNCE_MS - elapsedSinceLast;
            Log.i(TAG, "trigger debounced (" + elapsedSinceLast + "ms < " + DEBOUNCE_MS + "ms)");
            scheduleRearm(waitMs);
            return;
        }
        mLastTriggerElapsedMs = nowElapsed;

        if (raiseEnabled) {
            Log.i(TAG, "trigger value=" + value + " -> wakeUp(WAKE_REASON_GESTURE)");
            if (mWakeLock != null) {
                mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
            }
            mPowerManager.wakeUp(
                    SystemClock.uptimeMillis(),
                    PowerManager.WAKE_REASON_GESTURE,
                    TAG);
            maybeVibrate();
        } else {
            Log.i(TAG, "trigger value=" + value + " -> broadcast " + ACTION_DOZE_PULSE);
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
