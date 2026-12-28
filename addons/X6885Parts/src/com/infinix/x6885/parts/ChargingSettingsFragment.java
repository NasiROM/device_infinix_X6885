/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.quicksettings.TileService;

import androidx.preference.ListPreference;
import androidx.preference.PreferenceCategory;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settingslib.widget.SettingsBasePreferenceFragment;

public class ChargingSettingsFragment extends SettingsBasePreferenceFragment {

    private static final String KEY_CATEGORY_LIMIT = "charging_limit_category";

    private ListPreference mSpeedPref;
    private SwitchPreferenceCompat mBypassPref;
    private PreferenceCategory mLimitCategory;
    private ListPreference mLimitPref;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.charging_settings, rootKey);

        mSpeedPref = findPreference(ChargerNodes.KEY_CHARGING_SPEED);
        mBypassPref = findPreference(ChargerNodes.KEY_BYPASS_CHARGING);
        mLimitCategory = findPreference(KEY_CATEGORY_LIMIT);
        mLimitPref = findPreference(ChargerNodes.KEY_CHARGE_LIMIT);

        if (mSpeedPref != null) {
            mSpeedPref.setOnPreferenceChangeListener((pref, newValue) -> {
                String mode = ChargerNodes.normalizeSpeedMode(String.valueOf(newValue));
                if (!ChargerNodes.writeSpeedMode(mode)) {
                    return false;
                }
                ChargerNodes.saveSpeedMode(requireContext(), mode);
                requestTileRefresh(ChargingSpeedTileService.class);
                return true;
            });
        }

        if (mBypassPref != null) {
            mBypassPref.setOnPreferenceChangeListener((pref, newValue) -> {
                boolean enabled = Boolean.TRUE.equals(newValue);
                if (!ChargerNodes.writeBypassEnabled(enabled)) {
                    return false;
                }
                ChargerNodes.saveBypassEnabled(requireContext(), enabled);
                requestTileRefresh(BypassChargingTileService.class);
                return true;
            });
        }

        if (mLimitPref != null) {
            mLimitPref.setOnPreferenceChangeListener((pref, newValue) -> {
                final Context context = requireContext();
                int limit = parseLimit(String.valueOf(newValue));
                ChargerNodes.saveChargeLimit(context, limit);
                if (!ChargerNodes.isLineageHealthAvailable()) {
                    Intent serviceIntent = new Intent(context, ChargeLimitService.class);
                    if (limit > 0) {
                        context.startService(serviceIntent);
                    } else {
                        context.stopService(serviceIntent);
                        ChargerNodes.setChargingEnabled(true);
                    }
                }
                return true;
            });
        }

        refreshState();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshState();
    }

    private void refreshState() {
        final Context context = requireContext();
        if (mSpeedPref != null) {
            mSpeedPref.setValue(ChargerNodes.readSpeedMode(context));
        }
        if (mBypassPref != null) {
            mBypassPref.setChecked(ChargerNodes.readBypassEnabled(context));
        }
        boolean showFallbackLimit = !ChargerNodes.isLineageHealthAvailable();
        if (mLimitCategory != null) {
            mLimitCategory.setVisible(showFallbackLimit);
        }
        if (mLimitPref != null) {
            mLimitPref.setVisible(showFallbackLimit);
            if (showFallbackLimit) {
                mLimitPref.setValue(String.valueOf(ChargerNodes.getChargeLimit(context)));
            }
        }
    }

    private void requestTileRefresh(Class<?> tileClass) {
        final Context context = requireContext();
        TileService.requestListeningState(context, new ComponentName(context, tileClass));
    }

    private static int parseLimit(String raw) {
        try {
            int val = Integer.parseInt(raw);
            if (val == 80 || val == 85 || val == 90 || val == 95) {
                return val;
            }
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }
}
