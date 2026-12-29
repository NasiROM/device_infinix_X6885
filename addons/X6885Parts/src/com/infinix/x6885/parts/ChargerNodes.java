/*
 * SPDX-FileCopyrightText: 2026 Silly_p48m
 * SPDX-License-Identifier: Apache-2.0
 */

package com.infinix.x6885.parts;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.ServiceManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class ChargerNodes {
    private static final String TAG = "X6885Parts";

    public static final String NODE_CHGSPEED_CTL =
            "/sys/devices/platform/charger/chgspeed_ctl";
    public static final String NODE_BYPASS_CHARGER =
            "/sys/devices/platform/charger/bypass_charger";
    /**
     * Stock TranBatteryChargingProtection node: "0" = charging enabled, "1" = disabled.
     * Kernel 6.12 returns -EIO on read, so callers must track enabled state in memory.
     */
    public static final String NODE_CUSTOM_DISABLE_CHARGER =
            "/sys/devices/platform/charger/tran_custom_disable_charger";

    public static final String SPEED_HYPER = "1:1";
    public static final String SPEED_SMART = "1:2";
    public static final String SPEED_LOW_TEMP = "1:3";
    public static final String DEFAULT_SPEED = SPEED_SMART;

    public static final String LINEAGE_HEALTH_SERVICE = "lineagehealth";

    private static final String PREFS_NAME = "x6885_parts";
    public static final String KEY_CHARGING_SPEED = "charging_speed";
    public static final String KEY_BYPASS_CHARGING = "bypass_charging";
    public static final String KEY_CHARGE_LIMIT = "charge_limit_fallback";
    public static final String CHARGE_LIMIT_CUSTOM_VALUE = "custom";
    public static final int MIN_CHARGE_LIMIT = 40;
    public static final int MAX_CHARGE_LIMIT = 100;
    public static final int CHARGE_LIMIT_HYSTERESIS_PCT = 3;

    private ChargerNodes() {
    }

    public static SharedPreferences getPrefs(Context context) {
        Context storageContext = context.isDeviceProtectedStorage()
                ? context
                : context.createDeviceProtectedStorageContext();
        return storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isLineageHealthAvailable() {
        return ServiceManager.checkService(LINEAGE_HEALTH_SERVICE) != null;
    }

    public static String getSavedSpeedMode(Context context) {
        return normalizeSpeedMode(getPrefs(context).getString(KEY_CHARGING_SPEED, DEFAULT_SPEED));
    }

    public static void saveSpeedMode(Context context, String mode) {
        getPrefs(context).edit().putString(KEY_CHARGING_SPEED, normalizeSpeedMode(mode)).apply();
    }

    public static String normalizeSpeedMode(String mode) {
        if (SPEED_HYPER.equals(mode) || SPEED_SMART.equals(mode) || SPEED_LOW_TEMP.equals(mode)) {
            return mode;
        }
        return DEFAULT_SPEED;
    }

    /**
     * Parses live chgspeed_ctl output ("<flag>:<mode>", e.g. "0:2" at boot default)
     * into the corresponding write value ("1:1", "1:2", or "1:3").
     */
    public static String readSpeedMode(Context context) {
        String raw = readLine(NODE_CHGSPEED_CTL);
        if (raw != null) {
            int sep = raw.indexOf(':');
            String modeToken = (sep >= 0 && sep + 1 < raw.length())
                    ? raw.substring(sep + 1).trim()
                    : raw.trim();
            switch (modeToken) {
                case "1":
                    return SPEED_HYPER;
                case "2":
                    return SPEED_SMART;
                case "3":
                    return SPEED_LOW_TEMP;
                default:
                    Log.w(TAG, "Unexpected chgspeed_ctl value: " + raw);
                    break;
            }
        }
        return getSavedSpeedMode(context);
    }

    public static boolean writeSpeedMode(String mode) {
        return writeValue(NODE_CHGSPEED_CTL, normalizeSpeedMode(mode));
    }

    public static String nextSpeedMode(String current) {
        switch (normalizeSpeedMode(current)) {
            case SPEED_HYPER:
                return SPEED_SMART;
            case SPEED_SMART:
                return SPEED_LOW_TEMP;
            case SPEED_LOW_TEMP:
            default:
                return SPEED_HYPER;
        }
    }

    public static int getSpeedLabelRes(String mode) {
        switch (normalizeSpeedMode(mode)) {
            case SPEED_HYPER:
                return R.string.charging_speed_hyper;
            case SPEED_LOW_TEMP:
                return R.string.charging_speed_low_temp;
            case SPEED_SMART:
            default:
                return R.string.charging_speed_smart;
        }
    }

    public static boolean readBypassEnabled(Context context) {
        String raw = readLine(NODE_BYPASS_CHARGER);
        if ("1".equals(raw)) {
            return true;
        }
        if ("0".equals(raw)) {
            return false;
        }
        return getPrefs(context).getBoolean(KEY_BYPASS_CHARGING, false);
    }

    public static boolean writeBypassEnabled(boolean enabled) {
        return writeValue(NODE_BYPASS_CHARGER, enabled ? "1" : "0");
    }

    public static void saveBypassEnabled(Context context, boolean enabled) {
        getPrefs(context).edit().putBoolean(KEY_BYPASS_CHARGING, enabled).apply();
    }

    /**
     * Writes tran_custom_disable_charger ("0" = enabled, "1" = disabled).
     * Never attempts to read the node because it returns -EIO on kernel 6.12.
     */
    public static boolean setChargingEnabled(boolean enabled) {
        return writeValue(NODE_CUSTOM_DISABLE_CHARGER, enabled ? "0" : "1");
    }

    public static boolean isValidChargeLimit(int limit) {
        return limit >= MIN_CHARGE_LIMIT && limit <= MAX_CHARGE_LIMIT;
    }

    public static boolean isPresetChargeLimit(int limit) {
        return limit == 0 || limit == 80 || limit == 85 || limit == 90 || limit == 95;
    }

    public static int getChargeLimit(Context context) {
        String raw = getPrefs(context).getString(KEY_CHARGE_LIMIT, "0");
        try {
            int val = Integer.parseInt(raw);
            if (isValidChargeLimit(val)) {
                return val;
            }
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }

    public static void saveChargeLimit(Context context, int limit) {
        int normalized = isValidChargeLimit(limit) ? limit : 0;
        getPrefs(context).edit().putString(KEY_CHARGE_LIMIT, String.valueOf(normalized)).apply();
    }

    private static String readLine(String path) {
        File file = new File(path);
        if (!file.exists()) {
            return null;
        }
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line = br.readLine();
            return line != null ? line.trim() : null;
        } catch (IOException e) {
            Log.e(TAG, "Failed to read " + path, e);
            return null;
        }
    }

    private static boolean writeValue(String path, String value) {
        File file = new File(path);
        if (!file.exists()) {
            Log.w(TAG, "Node does not exist: " + path);
            return false;
        }
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(value.getBytes(StandardCharsets.US_ASCII));
            fos.flush();
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed to write '" + value + "' to " + path, e);
            return false;
        }
    }
}
