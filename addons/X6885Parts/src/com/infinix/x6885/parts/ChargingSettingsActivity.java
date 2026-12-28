/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.os.Bundle;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;

public class ChargingSettingsActivity extends CollapsingToolbarBaseActivity {

    private static final String TAG = "ChargingSettingsActivity";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(
                            com.android.settingslib.collapsingtoolbar.R.id.content_frame,
                            new ChargingSettingsFragment(),
                            TAG)
                    .commit();
        }
    }
}
