# LightsService 12-bit Backlight Bypass Patch (X6885-OP)

Stock Infinix Hot 60 Pro (`vendor/bin/hw/android.hardware.lights-service.mediatek`) reads
`ro.odm.tr_light.backlight.hal.optimization.feature.support=1`.

When enabled, `LightsService$LightImpl.setBrightness(float, int)` must pass the 12-bit
tuple `(color=raw, flashMode=2, flashOnMs=100, flashOffMs=100, brightnessMode=0)` where:
- `b <= 0.0f` -> `raw = 0` (panel OFF)
- `b > 0.0f` -> `raw = max(12, Math.round(MathUtils.constrainedMap(0.00293041f, 4095.0f, 0.0f, 1.0f, b)))`

This drives `/sys/class/leds/lcd-backlight/brightness` with true 12-bit smoothness (0..4095)
matching stock XOS (`X6885-16.3.0.155SP15(OP006PF001AZ)`) and prevents the 8-bit floor black-screen bug.
