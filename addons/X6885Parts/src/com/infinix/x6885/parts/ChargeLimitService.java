/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.IBinder;
import android.util.Log;

/**
 * Fallback charge-limit monitor used only when Lineage Health (lineagehealth)
 * is absent (e.g. crDroid). Stops charging at limit% and resumes at (limit - 3)%
 * via tran_custom_disable_charger. Never modifies bypass_charger.
 */
public class ChargeLimitService extends Service {
    private static final String TAG = "X6885ChargeLimit";
    private static final int HYSTERESIS_PCT = ChargerNodes.CHARGE_LIMIT_HYSTERESIS_PCT;

    private boolean mReceiverRegistered;
    // tran_custom_disable_charger returns -EIO on read, so state is tracked in memory.
    private boolean mChargingEnabled = true;
    private int mLastLimit = -1;

    private final BroadcastReceiver mBatteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final String action = intent.getAction();
            if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                ensureChargingEnabled();
                return;
            }
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                evaluateBatteryIntent(intent);
            }
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (ChargerNodes.isLineageHealthAvailable()) {
            Log.i(TAG, "lineagehealth active; stopping fallback ChargeLimitService");
            stopSelf();
            return START_NOT_STICKY;
        }

        int limit = ChargerNodes.getChargeLimit(this);
        if (limit <= 0) {
            ensureChargingEnabled();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!mReceiverRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_BATTERY_CHANGED);
            filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
            registerReceiver(mBatteryReceiver, filter, Context.RECEIVER_EXPORTED);
            mReceiverRegistered = true;
        }

        Intent sticky = registerReceiver(
                null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_EXPORTED);
        if (sticky != null) {
            evaluateBatteryIntent(sticky);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (mReceiverRegistered) {
            unregisterReceiver(mBatteryReceiver);
            mReceiverRegistered = false;
        }
        if (!ChargerNodes.isLineageHealthAvailable()) {
            ensureChargingEnabled();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void evaluateBatteryIntent(Intent intent) {
        if (ChargerNodes.isLineageHealthAvailable()) {
            stopSelf();
            return;
        }

        int limit = ChargerNodes.getChargeLimit(this);
        if (limit <= 0) {
            ensureChargingEnabled();
            stopSelf();
            return;
        }

        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        if (plugged == 0) {
            mLastLimit = limit;
            ensureChargingEnabled();
            return;
        }

        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) {
            return;
        }
        int pct = (level * 100) / scale;

        if (mLastLimit != limit) {
            mLastLimit = limit;
            if (pct < limit && !mChargingEnabled) {
                ensureChargingEnabled();
                return;
            }
        }

        if (pct >= limit && mChargingEnabled) {
            if (ChargerNodes.setChargingEnabled(false)) {
                mChargingEnabled = false;
                Log.i(TAG, "Charge limit reached (" + pct + "% >= " + limit + "%), paused");
            }
        } else if (pct <= limit - HYSTERESIS_PCT && !mChargingEnabled) {
            ensureChargingEnabled();
        }
    }

    private void ensureChargingEnabled() {
        if (!mChargingEnabled) {
            if (ChargerNodes.setChargingEnabled(true)) {
                mChargingEnabled = true;
                Log.i(TAG, "Charging resumed");
            }
        }
    }
}
