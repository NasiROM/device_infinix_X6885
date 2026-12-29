/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.UserHandle;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "X6885PartsBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = intent.getAction();
        if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            return;
        }

        String speed = ChargerNodes.getSavedSpeedMode(context);
        boolean speedOk = ChargerNodes.writeSpeedMode(speed);
        Log.i(TAG, action + ": applied chgspeed_ctl=" + speed + " ok=" + speedOk);

        // Reset bypass charging to OFF once per boot on LOCKED_BOOT_COMPLETED so a
        // reboot never leaves the battery unexpectedly unable to charge.
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            if (ChargerNodes.writeBypassEnabled(false)) {
                ChargerNodes.saveBypassEnabled(context, false);
            }
        }

        if (!ChargerNodes.isLineageHealthAvailable() && ChargerNodes.getChargeLimit(context) > 0) {
            context.startServiceAsUser(
                    new Intent(context, ChargeLimitService.class), UserHandle.SYSTEM);
        }

        // crDroid-only Raise-to-Wake / Pick-up helper (gated on non-empty ro.crdroid.version).
        if (RaiseToWakeService.isCrDroid()) {
            context.startServiceAsUser(
                    new Intent(context, RaiseToWakeService.class), UserHandle.SYSTEM);
        }
    }
}
