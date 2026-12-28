# `vendor/mediatek/ims` Patches for X6885-OP

Base repository: `https://github.com/xiaomi-mediatek-devs/android_vendor_mediatek_ims.git`
Tested commit: `bd54a921e1bd801dd647da1eba809686ddf1a3d1`

1. **`0001-privapp-permissions.patch`** — Adds `READ_DEVICE_CONFIG` and
   `MANAGE_MEDIA_PROJECTION` to `privapp-permissions-com.mediatek.ims.xml`.
   Applied automatically by `apply_patches.sh`.

2. **`TelephonyMetrics.java` (Android 17+ `ImsService.apk` shim)** —
   On Android 17+, legacy `com.android.internal.telephony.metrics.TelephonyMetrics`
   methods referenced by `ImsService.apk` were removed. Compiling
   `TelephonyMetrics.java` with `d8 --min-api 33` into `classes2.dex` (`1,272` B)
   and inserting it into `proprietary/system/priv-app/ImsService/ImsService.apk`
   restores clean VoLTE / VoWiFi startup.
   - Original APK SHA-256: `fca8d69f1d9e79d9162ce9e2ab58cd138abf377bc4246419548099e249ceac4b` (`7,608,129` B)
   - Patched APK SHA-256:  `6699ca430652e6aa15b445a10441dff1078aaf672da90692a3d8b70ab214a710` (`7,609,053` B)
