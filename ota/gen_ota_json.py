#!/usr/bin/env python3
"""Generate Updater JSON manifests for X6885-OP (Evolution X, crDroid, PixelOS)."""

from __future__ import annotations

import argparse
import hashlib
import json
import zipfile
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while chunk := f.read(8 * 1024 * 1024):
            h.update(chunk)
    return h.hexdigest()


def extract_ota_property_files(ota_zip: Path) -> str:
    with zipfile.ZipFile(ota_zip, "r") as z:
        if "META-INF/com/android/metadata" not in z.namelist():
            return ""
        text = z.read("META-INF/com/android/metadata").decode("utf-8", "replace")
    for line in text.splitlines():
        if line.startswith("ota-property-files="):
            return line.split("=", 1)[1].strip()
    return ""


def main() -> int:
    ap = argparse.ArgumentParser(description="Emit X6885.json for ROM Updater apps")
    ap.add_argument("--rom", choices=("evox", "crdroid", "pixelos"), required=True)
    ap.add_argument("--ota-zip", required=True, type=Path)
    ap.add_argument("--download-url", required=True, help="Direct HTTPS URL to the OTA zip")
    ap.add_argument("--version", required=True, help="ROM version (e.g. 12.5, 13.2, 17.2)")
    ap.add_argument("--timestamp", required=True, type=int, help="ro.build.date.utc")
    ap.add_argument("--security-patch", default="", help="YYYY-MM-DD")
    ap.add_argument("--sdk-level", type=int, default=37)
    ap.add_argument("--maintainer", default="silly_p48m")
    ap.add_argument("--buildtype", default="Unofficial")
    ap.add_argument("--donate-url", default="https://sociabuzz.com/p48m")
    ap.add_argument("--firmware-url", default="https://github.com/p48m/X6885-OTA#firmware")
    ap.add_argument("--forum-url", default="https://github.com/p48m/device_infinix_X6885")
    ap.add_argument("--out-json", required=True, type=Path)
    args = ap.parse_args()

    size = args.ota_zip.stat().st_size
    sha256 = sha256_file(args.ota_zip)
    filename = args.ota_zip.name
    ota_props = extract_ota_property_files(args.ota_zip)

    if args.rom == "evox":
        entry = {
            "buildtype": args.buildtype,
            "download": args.download_url,
            "filename": filename,
            "firmware": args.firmware_url,
            "forum": args.forum_url,
            "maintainer": args.maintainer,
            "paypal": args.donate_url,
            "sha256": sha256,
            "size": size,
            "timestamp": args.timestamp,
            "version": args.version,
            "os_sdk_level": args.sdk_level,
        }
        if args.security_patch:
            entry["os_patch_level"] = args.security_patch
        if ota_props:
            entry["ota_property_files"] = ota_props
        payload = {"response": [entry]}
    elif args.rom == "crdroid":
        payload = {
            "response": [
                {
                    "maintainer": args.maintainer,
                    "oem": "Infinix",
                    "device": "X6885",
                    "filename": filename,
                    "download": args.download_url,
                    "timestamp": args.timestamp,
                    "md5": "",
                    "sha256": sha256,
                    "size": size,
                    "version": args.version,
                    "buildtype": args.buildtype,
                    "forum": args.forum_url,
                    "gapps": "",
                    "firmware": args.firmware_url,
                    "modem": "",
                    "bootloader": "",
                    "recovery": "",
                    "paypal": args.donate_url,
                    "telegram": "",
                    "dt": "https://github.com/p48m/device_infinix_X6885",
                    "common-dt": "",
                    "kernel": "https://github.com/p48m/kernel_infinix_X6885",
                }
            ]
        }
    else:  # pixelos
        payload = {
            "response": [
                {
                    "datetime": args.timestamp,
                    "filename": filename,
                    "id": sha256,
                    "romtype": args.buildtype.lower(),
                    "size": size,
                    "url": args.download_url,
                    "version": args.version,
                }
            ]
        }

    args.out_json.parent.mkdir(parents=True, exist_ok=True)
    args.out_json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(f"WROTE {args.out_json} (rom={args.rom}, size={size}, sha256={sha256[:16]}...)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
