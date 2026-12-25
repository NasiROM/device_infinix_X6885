# Device Tree for Infinix Hot 60 Pro (`X6885-OP`)

True source-built Android 16 (Project Infinity-X) device tree — **NOT a GSI**.

## Hardware Specs
- **SoC:** MediaTek Helio G200 (`MT6789`, `arm64-v8a` only, `cortex-a55`)
- **Display:** 6.78" FHD+ `1080x2400` @ `144Hz` `VTDR6126A` AMOLED (`max_brightness=5119`, true 12-bit `0..4095` HAL bypass)
- **Audio:** Dual speaker + FourSemi `FS1599N` SmartPA (`SPK_PATH_LO`, `speaker_pga=4` = `+4 dB`, 15-step call volume)
- **Kernel:** Stock GKI `6.12.38-android16-5` (header v4, prebuilt in `kernel/infinix/X6885`)
- **Dynamic Partitions:** `super = 12,934,782,976 B`, EROFS (`lz4hc,9`)
- **Maintainer:** `@Silly_p48m`

## Repos
- `device/infinix/X6885` (this repo)
- `vendor/infinix/X6885` (prebuilt stock `vendor`, `odm`, `vendor_dlkm`, `odm_dlkm`, `system_dlkm` Makefiles)
- `kernel/infinix/X6885` (prebuilt stock `boot.img`, `vendor_boot.img`, `dtbo.img` metadata)

## Build
```bash
source build/envsetup.sh
lunch infinity_X6885-userdebug
mka bacon
```
*(Requires applying the documented 12-bit `LightsService` bypass in `patches/0001-lights-12bit-bypass-notes.md` for full stock XOS brightness precision.)*
