/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.onetap;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settingslib.widget.MainSwitchPreference;
import com.android.settingslib.widget.SettingsBasePreferenceFragment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class OneTapSettingsFragment extends SettingsBasePreferenceFragment {

    private MainSwitchPreference mEnabledPref;
    private SwitchPreferenceCompat mVibratePref;
    private ListPreference mShortActionPref;
    private Preference mShortAppPref;
    private ListPreference mDoubleActionPref;
    private Preference mDoubleAppPref;
    private ListPreference mLongActionPref;
    private Preference mLongAppPref;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.onetap_settings, rootKey);

        mEnabledPref = findPreference("onetap_enabled");
        mVibratePref = findPreference("onetap_vibrate");
        mShortActionPref = findPreference("onetap_short_action");
        mShortAppPref = findPreference("onetap_short_app");
        mDoubleActionPref = findPreference("onetap_double_action");
        mDoubleAppPref = findPreference("onetap_double_app");
        mLongActionPref = findPreference("onetap_long_action");
        mLongAppPref = findPreference("onetap_long_app");

        bindEnabledSwitch();
        bindVibrateSwitch();
        bindGesture(mShortActionPref, mShortAppPref,
                KeyHandler.KEY_SHORT_ACTION, KeyHandler.KEY_SHORT_APP,
                KeyHandler.DEFAULT_SHORT_ACTION);
        bindGesture(mDoubleActionPref, mDoubleAppPref,
                KeyHandler.KEY_DOUBLE_ACTION, KeyHandler.KEY_DOUBLE_APP,
                KeyHandler.DEFAULT_DOUBLE_ACTION);
        bindGesture(mLongActionPref, mLongAppPref,
                KeyHandler.KEY_LONG_ACTION, KeyHandler.KEY_LONG_APP,
                KeyHandler.DEFAULT_LONG_ACTION);
    }

    private void bindEnabledSwitch() {
        final ContentResolver cr = requireContext().getContentResolver();
        boolean enabled = Settings.Secure.getIntForUser(
                cr, KeyHandler.KEY_ENABLED, 1, UserHandle.USER_CURRENT) != 0;
        mEnabledPref.setChecked(enabled);
        updateDependents(enabled);
        mEnabledPref.addOnSwitchChangeListener((buttonView, isChecked) -> {
            Settings.Secure.putIntForUser(
                    cr, KeyHandler.KEY_ENABLED, isChecked ? 1 : 0, UserHandle.USER_CURRENT);
            updateDependents(isChecked);
        });
    }

    private void bindVibrateSwitch() {
        final ContentResolver cr = requireContext().getContentResolver();
        boolean vib = Settings.Secure.getIntForUser(
                cr, KeyHandler.KEY_VIBRATE, 1, UserHandle.USER_CURRENT) != 0;
        mVibratePref.setChecked(vib);
        mVibratePref.setOnPreferenceChangeListener((pref, newValue) -> {
            Settings.Secure.putIntForUser(
                    cr, KeyHandler.KEY_VIBRATE,
                    Boolean.TRUE.equals(newValue) ? 1 : 0, UserHandle.USER_CURRENT);
            return true;
        });
    }

    private void bindGesture(ListPreference actionPref, Preference appPref,
            String actionKey, String appKey, String defaultAction) {
        final ContentResolver cr = requireContext().getContentResolver();
        String cur = Settings.Secure.getStringForUser(cr, actionKey, UserHandle.USER_CURRENT);
        if (cur == null || cur.isEmpty()) {
            cur = defaultAction;
        }
        actionPref.setValue(cur);
        updateAppPref(appPref, cur, appKey);

        actionPref.setOnPreferenceChangeListener((pref, newValue) -> {
            String value = String.valueOf(newValue);
            Settings.Secure.putStringForUser(cr, actionKey, value, UserHandle.USER_CURRENT);
            updateAppPref(appPref, value, appKey);
            return true;
        });

        appPref.setOnPreferenceClickListener(pref -> {
            showAppPicker(appPref, appKey);
            return true;
        });
    }

    private void updateDependents(boolean enabled) {
        mVibratePref.setEnabled(enabled);
        mShortActionPref.setEnabled(enabled);
        mDoubleActionPref.setEnabled(enabled);
        mLongActionPref.setEnabled(enabled);
        mShortAppPref.setEnabled(enabled && KeyHandler.ACTION_APP.equals(mShortActionPref.getValue()));
        mDoubleAppPref.setEnabled(enabled && KeyHandler.ACTION_APP.equals(mDoubleActionPref.getValue()));
        mLongAppPref.setEnabled(enabled && KeyHandler.ACTION_APP.equals(mLongActionPref.getValue()));
    }

    private void updateAppPref(Preference appPref, String actionValue, String appKey) {
        boolean isApp = KeyHandler.ACTION_APP.equals(actionValue);
        appPref.setVisible(isApp);
        appPref.setEnabled(isApp && mEnabledPref.isChecked());
        if (isApp) {
            String pkg = Settings.Secure.getStringForUser(
                    requireContext().getContentResolver(), appKey, UserHandle.USER_CURRENT);
            appPref.setSummary(resolveAppLabel(pkg));
        }
    }

    private String resolveAppLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return getString(R.string.onetap_app_none);
        }
        PackageManager pm = requireContext().getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void showAppPicker(Preference appPref, String appKey) {
        final Context context = requireContext();
        final PackageManager pm = context.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);

        List<AppEntry> entries = new ArrayList<>();
        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null) {
                continue;
            }
            String pkg = ri.activityInfo.packageName;
            if (entries.stream().anyMatch(e -> e.packageName.equals(pkg))) {
                continue;
            }
            entries.add(new AppEntry(ri.loadLabel(pm).toString(), pkg));
        }
        entries.sort(Comparator.comparing(a -> a.label.toLowerCase()));

        CharSequence[] labels = new CharSequence[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            labels[i] = entries.get(i).label;
        }

        new AlertDialog.Builder(context)
                .setTitle(R.string.onetap_choose_app)
                .setItems(labels, (dialog, which) -> {
                    AppEntry picked = entries.get(which);
                    Settings.Secure.putStringForUser(
                            context.getContentResolver(), appKey,
                            picked.packageName, UserHandle.USER_CURRENT);
                    appPref.setSummary(picked.label);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static final class AppEntry {
        final String label;
        final String packageName;

        AppEntry(String label, String packageName) {
            this.label = label;
            this.packageName = packageName;
        }
    }
}
