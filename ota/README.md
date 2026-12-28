# Virtual A/B `payload.bin` OTA Pipeline (`X6885-OP`)

Generates uncompressed (`ZIP_STORED`) `payload.bin` Virtual A/B OTA packages
(both **full** and **incremental delta** OTAs) and Updater JSON manifests for:
- **Evolution X 12.5** (`evolution.updater.uri` -> `evox/builds/X6885.json`)
- **crDroid 13.2** (`crdroid/builds/X6885.json`)
- **PixelOS 17.2** (`pixelos/builds/X6885.json`)

> **Important:** Stock `155SP15` `vendor_a` enables full Virtual A/B compression
> (`ro.virtual_ab.enabled=true`, `userspace.snapshots`, `xor`, `io_uring`) and
> exposes AIDL `android.hardware.boot-service.mtk`. Always live-test an OTA
> slot `A <-> B` flip and rollback on real `X6885-OP` hardware before publishing
> an OTA feed to users.

## Requirements
- Built `delta_generator` host binary (in `~/evox`: `mka delta_generator`).
- Target ROM built with `update_engine`, `update_engine_client`, `update_verifier`,
  and `otapreopt_script` in `device.mk` (included in this tree).
  *(Earlier builds produced before adding these packages to `device.mk` do not
  include `/system/bin/update_engine` and cannot apply `payload.bin` OTAs.)*
- Raw (non-sparse) partition images for all partitions in `--partitions`.

## Build a Full OTA Zip
```bash
python3 ota/build_ota_payload.py \
  --new-dir /path/to/new_images \
  --out-zip EvolutionX-12.5-X6885-OTA.zip \
  --timestamp 1798422931 \
  --security-patch 2026-12-01 \
  --sdk-level 37
```

## Build a Small Incremental Delta OTA Zip
```bash
python3 ota/build_ota_payload.py \
  --old-dir /path/to/previous_images \
  --new-dir /path/to/new_images \
  --old-timestamp 1798422931 \
  --timestamp 1798500000 \
  --security-patch 2026-12-01 \
  --out-zip EvolutionX-12.5-X6885-delta.zip
```

## Generate `X6885.json` for Updater
```bash
python3 ota/gen_ota_json.py \
  --rom evox \
  --ota-zip EvolutionX-12.5-X6885-OTA.zip \
  --download-url https://github.com/p48m/X6885-OTA/releases/download/evox-12.5/EvolutionX-12.5-X6885-OTA.zip \
  --version 12.5 \
  --timestamp 1798422931 \
  --security-patch 2026-12-01 \
  --out-json evox/builds/X6885.json
```
*(Evolution X 12.5 Updater natively reads `evolution.updater.uri` set in `lineage_X6885.mk`.)*
