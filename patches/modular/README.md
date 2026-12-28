# Modular Feature Patches (Historical Reference)

Per-feature patches extracted during Android 16 / early Android 17 bringup
(Project Infinity-X & PixelOS 17.2).

For current builds (Evolution X 12.5 / Android 17.0 `cnb` and newer), use the
unified top-level patches applied by `apply_patches.sh`:
- `../frameworks_base.patch` (includes HBM backlight-write freeze + battery scale + QQS/lockscreen alignment + FOD + DT2W + `Generic.kl` + Force LTE CA)
- `../X6885FodHelper.java`
- `../packages_apps_Settings.patch`
- `../packages_apps_DolbyAtmos/0001-PresetSelector-remove-extra-import.patch`
- `../vendor_mediatek_ims/0001-privapp-permissions.patch`
