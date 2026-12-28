package com.android.internal.telephony.metrics;

/**
 * Minimal compatibility shim injected as classes2.dex into
 * vendor/mediatek/ims/proprietary/system/priv-app/ImsService/ImsService.apk
 * for Android 17+, where these legacy TelephonyMetrics hooks were removed.
 */
public final class TelephonyMetrics {
    private static final TelephonyMetrics sInstance = new TelephonyMetrics();

    public static TelephonyMetrics getInstance() {
        return sInstance;
    }

    public void writeOnRilSolicitedResponse(
            int phoneId, int serial, int error, int request, Object ret) {}

    public void writeOnRilTimeoutResponse(int phoneId, int serial, int request) {}

    public void writeRilAnswer(int phoneId, int rilSerial) {}

    public void writeRilSendSms(
            int phoneId, int rilSerial, int tech, int format, long messageId) {}
}
