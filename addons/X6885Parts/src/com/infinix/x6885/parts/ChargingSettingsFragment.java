/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.quicksettings.TileService;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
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
                final String raw = String.valueOf(newValue);
                if (ChargerNodes.CHARGE_LIMIT_CUSTOM_VALUE.equals(raw)) {
                    showCustomLimitDialog();
                    return false;
                }
                int limit = parseLimit(raw);
                applyChargeLimit(requireContext(), limit);
                updateLimitPreferenceUi(limit);
                return false;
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
                updateLimitPreferenceUi(ChargerNodes.getChargeLimit(context));
            }
        }
    }

    private void applyChargeLimit(Context context, int limit) {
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
    }

    private void updateLimitPreferenceUi(int limit) {
        if (mLimitPref == null) {
            return;
        }
        final String targetValue = ChargerNodes.isPresetChargeLimit(limit)
                ? String.valueOf(limit)
                : ChargerNodes.CHARGE_LIMIT_CUSTOM_VALUE;
        mLimitPref.setValue(targetValue);
        final int displayLimit = limit;
        // Use a fresh SummaryProvider (never android:summary="%s") so custom summaries like
        // "Custom (65%)" bypass ListPreference's String.format() and always refresh on edit.
        mLimitPref.setSummaryProvider(new Preference.SummaryProvider<ListPreference>() {
            @Override
            public CharSequence provideSummary(ListPreference preference) {
                return formatLimitSummary(preference.getContext(), displayLimit);
            }
        });
    }

    private String formatLimitSummary(Context context, int limit) {
        if (limit <= 0) {
            return context.getString(R.string.charge_limit_off);
        }
        if (ChargerNodes.isPresetChargeLimit(limit)) {
            return limit + "%";
        }
        return context.getString(R.string.charge_limit_custom_summary, limit);
    }

    private void showCustomLimitDialog() {
        final Context context = getContext();
        if (context == null || !isAdded()) {
            return;
        }

        final int min = ChargerNodes.MIN_CHARGE_LIMIT;
        final int max = ChargerNodes.MAX_CHARGE_LIMIT;
        final int current = ChargerNodes.getChargeLimit(context);

        final EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setFilters(new InputFilter[] { new InputFilter.LengthFilter(3) });
        input.setHint(context.getString(R.string.charge_limit_custom_hint, min, max));
        input.setSelectAllOnFocus(true);
        if (current > 0) {
            String initial = String.valueOf(current);
            input.setText(initial);
            input.setSelection(initial.length());
        }

        final int padH = dpToPx(context, 24);
        final int padTop = dpToPx(context, 8);
        final FrameLayout container = new FrameLayout(context);
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL);
        lp.leftMargin = padH;
        lp.rightMargin = padH;
        lp.topMargin = padTop;
        container.addView(input, lp);

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.charge_limit_custom_dialog_title)
                .setMessage(context.getString(
                        R.string.charge_limit_custom_dialog_message,
                        min, max, ChargerNodes.CHARGE_LIMIT_HYSTERESIS_PCT))
                .setView(container)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        final Runnable submit = () -> {
            if (!isAdded()) {
                dialog.dismiss();
                return;
            }
            final Context ctx = getContext();
            if (ctx == null) {
                dialog.dismiss();
                return;
            }
            final String text = input.getText() != null
                    ? input.getText().toString().trim()
                    : "";
            int parsed = -1;
            try {
                parsed = Integer.parseInt(text);
            } catch (NumberFormatException ignored) {
            }
            if (!ChargerNodes.isValidChargeLimit(parsed)) {
                final String err = ctx.getString(R.string.charge_limit_custom_error_range, min, max);
                input.setError(err);
                Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show();
                return;
            }
            applyChargeLimit(ctx, parsed);
            updateLimitPreferenceUi(parsed);
            dialog.dismiss();
        };

        dialog.setOnShowListener(d -> {
            final Button okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (okButton != null) {
                okButton.setOnClickListener(v -> submit.run());
            }
            input.requestFocus();
        });

        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });

        final Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dialog.show();
    }

    private static int dpToPx(Context context, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
    }

    private void requestTileRefresh(Class<?> tileClass) {
        final Context context = requireContext();
        TileService.requestListeningState(context, new ComponentName(context, tileClass));
    }

    private static int parseLimit(String raw) {
        try {
            int val = Integer.parseInt(raw);
            if (ChargerNodes.isValidChargeLimit(val)) {
                return val;
            }
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }
}
