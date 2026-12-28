# Device Tree for Infinix Hot 60 Pro (`X6885-OP`)

Source-built Android 16 / Android 17 device tree for **Infinix Hot 60 Pro (`X6885-OP`)** — **NOT a GSI**.
Targets stock XOS firmware base **`X6885-16.3.0.155SP15(OP006PF001AZ)`** (Android 16, SDK 36, `target-level="202504"`).

## Hardware Specs
- **SoC:** MediaTek Helio G200 (`MT6789`, `arm64-v8a` only, `cortex-a55`)
- **Display:** 6.78" FHD+ `1080x2400` @ `144Hz` `VTDR6126A` AMOLED (`max_brightness=5119`, true 12-bit `0..4095` HAL bypass)
- **Fingerprint:** Optical UDFPS at `(540, 2173)`, `r=75px` (`X6885FodHelper` HBM + refresh-rate lock + backlight-write freeze)
- **Battery:** `5160 mAh` (`5160000` uAh scaling in `HealthServiceWrapperAidl` / `Utils.java`)
- **Audio:** Dual speaker + FourSemi `FS1599N` SmartPA (`speaker_pga=10`, `besloudness=0x2`, 15-step call volume) + Dolby Atmos (`co.aospa.dolby` + stock `DAX3_3.14.1.14.r1`)
- **IMS / VoLTE / VoWiFi:** `vendor/mediatek/ims` (`mtkIms`, `mwis`, `wfo`, `vodata`)
- **Kernel:** Stock GKI `6.12.38-android16-5-gb575a0b6e647-ab14355190-4k` (header v4, prebuilt in `kernel/infinix/X6885`)
- **Dynamic Partitions:** `super = 12,934,782,976 B`, EROFS (`lz4hc,9`)
- **Maintainer:** `@Silly_p48m`

## Repositories
Drop `local_manifest.xml` into `.repo/local_manifests/x6885.xml` (adjusting remote URLs if self-hosted):
- `device/infinix/X6885` (this repo — unified for Evolution X / crDroid / LineageOS / PixelOS / Infinity-X)
- `vendor/infinix/X6885` (prebuilt `vendor_a`, `odm_a`, `vendor_dlkm_a`, `odm_dlkm_a`, `system_dlkm_a` Makefiles + `extract-images.sh` + `audio_dolby/` + stock `proprietary-files-*.txt`)
- `kernel/infinix/X6885` (prebuilt `boot.img`, `vendor_boot.img`, `dtbo.img` + `extract-kernel.sh` + `SHA256SUMS.txt`)
- `vendor/mediatek/ims` (`xiaomi-mediatek-devs/android_vendor_mediatek_ims` @ `bd54a921e1bd801dd647da1eba809686ddf1a3d1`)

## Setup & Build
```bash
# 1. Extract prebuilt kernel & vendor images from stock XOS 155SP15 dump (optional if swapping super externally)
./kernel/infinix/X6885/extract-kernel.sh /path/to/155SP15_dump
./vendor/infinix/X6885/extract-images.sh /path/to/155SP15_dump/super.img

# 2. Apply framework/Settings/IMS patches & install bundled DolbyAtmos addon
./device/infinix/X6885/apply_patches.sh --check   # preview
./device/infinix/X6885/apply_patches.sh           # apply

# 3. Build (AndroidProducts.mk auto-selects targets matching installed ROM tree)
source build/envsetup.sh
lunch lineage_X6885-cp2a-userdebug   # Evolution X 12.5 / crDroid 13.2 / LineageOS
# OR: lunch custom_X6885-userdebug   # PixelOS 17.2
# OR: lunch infinity_X6885-userdebug # Project Infinity-X
mka bacon
```
*(Override `WITH_GMS=false` before `lunch` for vanilla LineageOS/crDroid builds.)*

## Included Patches & Addons
- `patches/frameworks_base.patch` — 18 files (compiled & built clean on Evolution X 12.5 `cnb` / `CP2A.260605.016`):
  - Optical FOD HBM + refresh-rate lock + deadlock-free **HBM backlight-write freeze** (`X6885FodHelper.java` + `LightsService.java`)
  - 12-bit backlight bypass (`LightsService.java`)
  - DT2W `/proc/gesture_function` sync (`PowerManagerService.java`)
  - Battery capacity `5160000` uAh scaling (`HealthRegCallbackAidl.java`, `HealthServiceWrapperAidl.java`, `Utils.java`)
  - QQS & lockscreen carrier alignment (`ShadeHeader.kt`, `qqs_header.xml`, `ShadeHeaderController.kt`, `KeyguardStatusBarView.java`)
  - Hardware keys (`Generic.kl`) & Force LTE CA default
- `patches/packages_apps_Settings.patch` — Gatekeeper HAT handling & optical FOD enroll UI (`FingerprintEnrollFindSensor.java`, `FingerprintEnrollIntroduction.java`; pairs with `config_useLegacyUdfpsUi=true`).
- `addons/DolbyAtmos/` — Bundled `co.aospa.dolby` app (Apache 2.0) with `PresetSelector.kt` Compose fix included.
- `patches/vendor_mediatek_ims/` — Privapp permissions patch + Android 17 `TelephonyMetrics.java` shim docs.
- `patches/modular/` — Historical per-feature patches (`0001..0007`) kept for reference.

## Build Verification Status
- **PixelOS 17.2 + Dolby/Audio:** Built & live-verified on `X6885-OP` (`Enforcing`, Dolby `DAP` active, `5160000`, DT2W, IMS).
- **crDroid 13.2 + Dolby/Audio (v1):** Built & live-verified on `X6885-OP` (`Enforcing`, Dolby `DAP` active, MindTheGapps).
- **Evolution X 12.5 (`cnb`, Android 17.0):** Built clean (`EVOX_BUILD2_EXIT=0`), `super` + recovery zip verified; awaiting first live boot test on hardware.
- **crDroid 13.2 v2 (`FaceUnlock` + SF `144 Hz` idle-flip disable):** `super` + recovery zip verified; awaiting live boot test on hardware.

## Notes
- **Stock Infinix Camera (`TranssionCamera`):** Not practically feasible to ship/port cleanly on AOSP (`138.7 MB` APK, `1,571` `com.transsion.hubsdk.*` classes across 51 packages, 108 additional `com.transsion.*` packages, 45 `libtrancam*.so`, `camerapostalgo`, 95 SELinux policy lines, and Transsion signature permissions). Keep `org.lineageos.aperture` as default alongside GCam (both run on prebuilt `ICameraProvider/internal/0`).
- **MatLog removal (crDroid only):** Live crDroid 13.2 ships `com.crdroid.logcat` at `/system_ext/app/MatLog/MatLog.apk` (absent from Evolution X 12.5). Remove `MatLog` from crDroid's `vendor/{lineage,crdroid}/config/common.mk` (or use a `system_ext_specific: true` module with `overrides: ["MatLog"]` if keeping ROM repos untouched, and confirm removal in `system_ext_intermediates/file_list.txt`).
- **Custom-kernel NFC requirements:** Prebuilt `odm_dlkm_a/lib/modules/nfc_i2c.ko` (`pn560` DDK, 62 symbol CRCs for `6.12.38-android16-5`) + `system_dlkm_a/lib/modules/nfc.ko` + `dtbo.img` / `vendor_boot.img` DT nodes must remain ABI-compatible or be rebuilt together. See `kernel_infinix_X6885/README.md` for full requirements and diagnostics.
- **Per-app refresh rate:** Already built in and enabled on Evolution X 12.5 (`Settings -> Display -> Screen refresh rate -> Per-app refresh rate config`, backed by `EvolutionSystemExService` / `DisplayRefreshRateController` / `REFRESH_RATE_CONFIG_CUSTOM`). On crDroid, only global `min_refresh_rate` / `peak_refresh_rate` exist unless the EvoX controller/UI is ported.
