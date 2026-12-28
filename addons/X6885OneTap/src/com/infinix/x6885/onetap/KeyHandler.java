/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.onetap;

import android.app.KeyguardManager;
import android.app.SearchManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.session.MediaSessionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;

import com.android.internal.os.DeviceKeyHandler;
import com.android.internal.util.ScreenshotHelper;

/**
 * Loaded into system_server by PhoneWindowManager via config_deviceKeyHandlerLibs.
 * Uses pure framework APIs only (no AndroidX/app resource references).
 */
public class KeyHandler implements DeviceKeyHandler {

    private static final String TAG = "X6885OneTapKeyHandler";

    private static final String DEVICE_GPIO_KEYS = "odm:gpio_keys";
    private static final String DEVICE_TRAN_KEYS = "tran-keys";

    static final String KEY_ENABLED = "x6885_onetap_enabled";
    static final String KEY_VIBRATE = "x6885_onetap_vibrate";
    static final String KEY_SHORT_ACTION = "x6885_onetap_short_action";
    static final String KEY_DOUBLE_ACTION = "x6885_onetap_double_action";
    static final String KEY_LONG_ACTION = "x6885_onetap_long_action";
    static final String KEY_SHORT_APP = "x6885_onetap_short_app";
    static final String KEY_DOUBLE_APP = "x6885_onetap_double_app";
    static final String KEY_LONG_APP = "x6885_onetap_long_app";

    static final String ACTION_NONE = "none";
    static final String ACTION_FLASHLIGHT = "flashlight";
    static final String ACTION_CAMERA = "camera";
    static final String ACTION_ASSISTANT = "assistant";
    static final String ACTION_RINGER_CYCLE = "ringer_cycle";
    static final String ACTION_SCREENSHOT = "screenshot";
    static final String ACTION_MEDIA_PLAY_PAUSE = "media_play_pause";
    static final String ACTION_APP = "app";

    static final String DEFAULT_SHORT_ACTION = ACTION_FLASHLIGHT;
    static final String DEFAULT_DOUBLE_ACTION = ACTION_CAMERA;
    static final String DEFAULT_LONG_ACTION = ACTION_ASSISTANT;

    private static final long DOUBLE_TAP_TIMEOUT_MS = 300L;

    private final Context mContext;
    private final Handler mHandler;
    private final ScreenshotHelper mScreenshotHelper;
    private final long mLongPressTimeoutMs;

    private CameraManager mCameraManager;
    private String mTorchCameraId;
    private boolean mTorchOn;
    private boolean mTorchCallbackRegistered;

    private boolean mKeyDown;
    private boolean mLongFired;
    private int mTapCount;

    private final Runnable mLongPressRunnable = () -> {
        if (!mKeyDown) {
            return;
        }
        mLongFired = true;
        mTapCount = 0;
        triggerAction(KEY_LONG_ACTION, KEY_LONG_APP, DEFAULT_LONG_ACTION);
    };

    private final Runnable mSingleTapRunnable = () -> {
        if (mTapCount == 1 && !mKeyDown) {
            mTapCount = 0;
            triggerAction(KEY_SHORT_ACTION, KEY_SHORT_APP, DEFAULT_SHORT_ACTION);
        }
    };

    private final CameraManager.TorchCallback mTorchCallback =
            new CameraManager.TorchCallback() {
                @Override
                public void onTorchModeChanged(String cameraId, boolean enabled) {
                    if (cameraId.equals(mTorchCameraId)) {
                        mTorchOn = enabled;
                    }
                }

                @Override
                public void onTorchModeUnavailable(String cameraId) {
                    if (cameraId.equals(mTorchCameraId)) {
                        mTorchOn = false;
                    }
                }
            };

    public KeyHandler(Context context) {
        mContext = context;
        HandlerThread thread = new HandlerThread("X6885OneTap");
        thread.start();
        mHandler = new Handler(thread.getLooper());
        mScreenshotHelper = new ScreenshotHelper(context);
        mLongPressTimeoutMs = Math.max(300L, ViewConfiguration.getLongPressTimeout());
    }

    @Override
    public KeyEvent handleKeyEvent(KeyEvent event) {
        if (!isOneTapEvent(event)) {
            return event;
        }
        if (Settings.Secure.getIntForUser(
                mContext.getContentResolver(), KEY_ENABLED, 1, UserHandle.USER_CURRENT) == 0) {
            return event;
        }

        final int action = event.getAction();
        final boolean canceled = event.isCanceled();
        final int repeatCount = event.getRepeatCount();

        if (action == KeyEvent.ACTION_DOWN) {
            if (repeatCount == 0 && !canceled) {
                mHandler.post(this::onKeyDown);
            }
            return null;
        }
        if (action == KeyEvent.ACTION_UP) {
            if (canceled) {
                mHandler.post(this::resetState);
            } else {
                mHandler.post(this::onKeyUp);
            }
            return null;
        }
        return null;
    }

    private boolean isOneTapEvent(KeyEvent event) {
        final int keyCode = event.getKeyCode();
        if (keyCode != KeyEvent.KEYCODE_STEM_PRIMARY && keyCode != KeyEvent.KEYCODE_F11) {
            return false;
        }
        final InputDevice device = event.getDevice();
        if (device == null) {
            return false;
        }
        final String name = device.getName();
        if (keyCode == KeyEvent.KEYCODE_STEM_PRIMARY) {
            return DEVICE_GPIO_KEYS.equals(name);
        }
        return DEVICE_TRAN_KEYS.equals(name);
    }

    private void onKeyDown() {
        mHandler.removeCallbacks(mSingleTapRunnable);
        mHandler.removeCallbacks(mLongPressRunnable);
        mKeyDown = true;
        mLongFired = false;
        mTapCount++;
        if (mTapCount == 1) {
            mHandler.postDelayed(mLongPressRunnable, mLongPressTimeoutMs);
        }
    }

    private void onKeyUp() {
        mHandler.removeCallbacks(mLongPressRunnable);
        if (!mKeyDown) {
            return;
        }
        mKeyDown = false;
        if (mLongFired) {
            mLongFired = false;
            mTapCount = 0;
            return;
        }
        if (mTapCount >= 2) {
            mHandler.removeCallbacks(mSingleTapRunnable);
            mTapCount = 0;
            triggerAction(KEY_DOUBLE_ACTION, KEY_DOUBLE_APP, DEFAULT_DOUBLE_ACTION);
            return;
        }
        String doubleAction = readSetting(KEY_DOUBLE_ACTION, DEFAULT_DOUBLE_ACTION);
        if (ACTION_NONE.equals(doubleAction)) {
            mTapCount = 0;
            triggerAction(KEY_SHORT_ACTION, KEY_SHORT_APP, DEFAULT_SHORT_ACTION);
        } else {
            mHandler.postDelayed(mSingleTapRunnable, DOUBLE_TAP_TIMEOUT_MS);
        }
    }

    private void resetState() {
        mHandler.removeCallbacks(mLongPressRunnable);
        mHandler.removeCallbacks(mSingleTapRunnable);
        mKeyDown = false;
        mLongFired = false;
        mTapCount = 0;
    }

    private String readSetting(String key, String fallback) {
        String val = Settings.Secure.getStringForUser(
                mContext.getContentResolver(), key, UserHandle.USER_CURRENT);
        return (val == null || val.isEmpty()) ? fallback : val;
    }

    private void triggerAction(String actionKey, String appKey, String defaultAction) {
        final String action = readSetting(actionKey, defaultAction);
        if (ACTION_NONE.equals(action)) {
            return;
        }
        vibrateIfEnabled();
        try {
            switch (action) {
                case ACTION_FLASHLIGHT:
                    toggleFlashlight();
                    break;
                case ACTION_CAMERA:
                    launchCamera();
                    break;
                case ACTION_ASSISTANT:
                    launchAssistant();
                    break;
                case ACTION_RINGER_CYCLE:
                    cycleRingerMode();
                    break;
                case ACTION_SCREENSHOT:
                    takeScreenshot();
                    break;
                case ACTION_MEDIA_PLAY_PAUSE:
                    dispatchPlayPause();
                    break;
                case ACTION_APP:
                    launchApp(readSetting(appKey, ""));
                    break;
                default:
                    if (action.startsWith("app:")) {
                        launchApp(action.substring(4));
                    } else {
                        Log.w(TAG, "Unknown One-Tap action: " + action);
                    }
                    break;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed executing One-Tap action: " + action, e);
        }
    }

    private void vibrateIfEnabled() {
        final ContentResolver cr = mContext.getContentResolver();
        if (Settings.Secure.getIntForUser(cr, KEY_VIBRATE, 1, UserHandle.USER_CURRENT) == 0) {
            return;
        }
        Vibrator vibrator = mContext.getSystemService(Vibrator.class);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
        }
    }

    private void wakeDevice() {
        PowerManager pm = mContext.getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) {
            pm.wakeUp(SystemClock.uptimeMillis(), PowerManager.WAKE_REASON_WAKE_KEY,
                    "x6885_onetap");
        }
    }

    private void toggleFlashlight() throws CameraAccessException {
        if (mCameraManager == null) {
            mCameraManager = mContext.getSystemService(CameraManager.class);
        }
        if (mCameraManager == null) {
            return;
        }
        if (mTorchCameraId == null) {
            for (String id : mCameraManager.getCameraIdList()) {
                CameraCharacteristics c = mCameraManager.getCameraCharacteristics(id);
                Boolean hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(hasFlash)
                        && facing != null
                        && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    mTorchCameraId = id;
                    break;
                }
            }
        }
        if (mTorchCameraId == null) {
            Log.w(TAG, "No rear flash camera found");
            return;
        }
        if (!mTorchCallbackRegistered) {
            mCameraManager.registerTorchCallback(mTorchCallback, mHandler);
            mTorchCallbackRegistered = true;
        }
        mCameraManager.setTorchMode(mTorchCameraId, !mTorchOn);
    }

    private void launchCamera() {
        wakeDevice();
        KeyguardManager km = mContext.getSystemService(KeyguardManager.class);
        boolean locked = km != null && km.isKeyguardLocked();
        Intent intent = new Intent(locked
                ? MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
                : MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        mContext.startActivityAsUser(intent, UserHandle.CURRENT);
    }

    private void launchAssistant() {
        wakeDevice();
        SearchManager sm = mContext.getSystemService(SearchManager.class);
        if (sm != null) {
            try {
                sm.launchAssist(null);
                return;
            } catch (Exception e) {
                Log.w(TAG, "SearchManager.launchAssist failed, falling back", e);
            }
        }
        Intent intent = new Intent(Intent.ACTION_VOICE_COMMAND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        mContext.startActivityAsUser(intent, UserHandle.CURRENT);
    }

    private void cycleRingerMode() {
        AudioManager am = mContext.getSystemService(AudioManager.class);
        if (am == null) {
            return;
        }
        int cur = am.getRingerModeInternal();
        int next;
        if (cur == AudioManager.RINGER_MODE_NORMAL) {
            next = AudioManager.RINGER_MODE_VIBRATE;
        } else if (cur == AudioManager.RINGER_MODE_VIBRATE) {
            next = AudioManager.RINGER_MODE_SILENT;
        } else {
            next = AudioManager.RINGER_MODE_NORMAL;
        }
        am.setRingerModeInternal(next);
    }

    private void takeScreenshot() {
        mScreenshotHelper.takeScreenshot(
                WindowManager.ScreenshotSource.SCREENSHOT_KEY_OTHER, mHandler, null);
    }

    private void dispatchPlayPause() {
        MediaSessionManager msm = mContext.getSystemService(MediaSessionManager.class);
        if (msm == null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0);
        KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0);
        msm.dispatchMediaKeyEvent(down, false);
        msm.dispatchMediaKeyEvent(up, false);
    }

    private void launchApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return;
        }
        PackageManager pm = mContext.getPackageManager();
        Intent intent = pm.getLaunchIntentForPackage(pkg);
        if (intent == null) {
            Log.w(TAG, "No launch intent for package: " + pkg);
            return;
        }
        wakeDevice();
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        mContext.startActivityAsUser(intent, UserHandle.CURRENT);
    }
}
