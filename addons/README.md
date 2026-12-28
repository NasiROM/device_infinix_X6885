# Bundled Addons

## `DolbyAtmos` (`co.aospa.dolby`)
Apache-2.0 Dolby Atmos equalizer app (LineageOS / Paranoid Android) paired with
stock XOS `155SP15` `vendor_a` `libswdapaidl.so` + `odm_a` `vendor.dolby.dms.service`.
Includes the Compose Material3 `PresetSelector.kt` import fix required on Android 17.

`Android.bp` is stored as `Android.bp.in` so Soong never parses a duplicate module
inside `device/infinix/X6885/`. Running `./apply_patches.sh` copies it to
`packages/apps/DolbyAtmos/` and activates `Android.bp` automatically if missing.
