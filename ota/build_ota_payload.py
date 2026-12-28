#!/usr/bin/env python3
"""Generate Virtual A/B payload.bin OTA zips for Infinix Hot 60 Pro (X6885-OP).

Supports both FULL and INCREMENTAL DELTA OTAs via AOSP's `delta_generator`.
Outputs an uncompressed (ZIP_STORED) payload.bin OTA zip compatible with
Android `update_engine` (Settings -> System -> Updater -> Local update or HTTP).

Note: Verify boot_control slot A<->B switching on real X6885-OP hardware before
publishing OTAs to users.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import os
import re
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

SUPER_GROUP = "main"
SUPER_GROUP_SIZE = 12932685824  # Exact BOARD_MAIN_SIZE from BoardConfig.mk
DYNAMIC_PARTITIONS = {
    "odm",
    "odm_dlkm",
    "product",
    "system",
    "system_dlkm",
    "system_ext",
    "vendor",
    "vendor_dlkm",
}
DEFAULT_PARTITIONS = (
    "boot,dtbo,odm,odm_dlkm,product,system,system_dlkm,system_ext,vendor,vendor_boot,vendor_dlkm"
)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while chunk := f.read(8 * 1024 * 1024):
            h.update(chunk)
    return h.hexdigest()


def resolve_image(directory: Path, part: str) -> Path:
    for candidate in (f"{part}.img", f"{part}_a.img", f"{part}_a_audio_dolby.img"):
        p = directory / candidate
        if p.is_file():
            return p
    raise FileNotFoundError(f"Missing image for partition '{part}' in {directory}")


def is_sparse_img(path: Path) -> bool:
    with open(path, "rb") as f:
        return f.read(4) == b"\x3a\xff\x26\xed"


def write_dynamic_partition_info(path: Path, parts: list[str], old_mode: bool = False) -> None:
    dyn = [p for p in parts if p in DYNAMIC_PARTITIONS]
    lines = [
        f"super_partition_groups={SUPER_GROUP}",
        f"{SUPER_GROUP}_size={SUPER_GROUP_SIZE}",
        f"{SUPER_GROUP}_partition_list={' '.join(dyn)}",
    ]
    if not old_mode:
        lines.extend(
            [
                "virtual_ab=true",
                "virtual_ab_compression=true",
                "virtual_ab_compression_method=lz4",
                "virtual_ab_cow_version=2",
            ]
        )
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def parse_payload_header_size(payload_path: Path) -> int:
    """Return total byte length of CrAU payload metadata (header + manifest + sig)."""
    with open(payload_path, "rb") as f:
        magic, version, manifest_len, sig_len = struct.unpack(">4sQQI", f.read(24))
    if magic != b"CrAU":
        raise ValueError(f"Invalid payload magic: {magic!r}")
    if version != 2:
        raise ValueError(f"Expected payload major version 2, got {version}")
    return 24 + manifest_len + sig_len


def read_zip_data_offset(zip_path: Path, info: zipfile.ZipInfo) -> tuple[int, int]:
    """Return exact (data_offset, data_size) inside zip_path for ota-property-files."""
    with open(zip_path, "rb") as f:
        f.seek(info.header_offset)
        lh = f.read(30)
        sig, _, _, _, _, _, _, _, _, fname_len, extra_len = struct.unpack("<4sHHHHHIIIHH", lh)
        if sig != b"PK\x03\x04":
            raise ValueError(f"Bad local header signature for {info.filename}")
        data_offset = info.header_offset + 30 + fname_len + extra_len
    return data_offset, info.file_size


def compute_payload_properties(payload_path: Path, metadata_size: int) -> str:
    file_size = payload_path.stat().st_size
    file_hash = base64.b64encode(bytes.fromhex(sha256_file(payload_path))).decode("ascii")
    h_meta = hashlib.sha256()
    with open(payload_path, "rb") as f:
        rem = metadata_size
        while rem > 0:
            chunk = f.read(min(1024 * 1024, rem))
            if not chunk:
                raise EOFError("Truncated payload metadata")
            h_meta.update(chunk)
            rem -= len(chunk)
    meta_hash = base64.b64encode(h_meta.digest()).decode("ascii")
    return (
        f"FILE_HASH={file_hash}\n"
        f"FILE_SIZE={file_size}\n"
        f"METADATA_HASH={meta_hash}\n"
        f"METADATA_SIZE={metadata_size}\n"
    )


def find_delta_generator(explicit: str | None) -> str:
    if explicit:
        return explicit
    for candidate in (
        "delta_generator",
        str(Path.home() / "evox/out/host/linux-x86/bin/delta_generator"),
    ):
        if Path(candidate).is_file():
            return candidate
    return "delta_generator"


def probe_dg_flags(dg: str) -> set[str]:
    proc = subprocess.run([dg, "--help"], capture_output=True, text=True)
    text = (proc.stdout or "") + "\n" + (proc.stderr or "")
    return set(re.findall(r"--([a-z0-9_]+)", text))


def main() -> int:
    ap = argparse.ArgumentParser(description="Build Virtual A/B payload.bin OTA zip for X6885-OP")
    ap.add_argument("--new-dir", required=True, type=Path, help="Directory with new partition images")
    ap.add_argument("--old-dir", type=Path, default=None, help="Old partition images for delta OTA")
    ap.add_argument("--out-zip", required=True, type=Path, help="Output OTA zip path")
    ap.add_argument("--partitions", default=DEFAULT_PARTITIONS, help="Comma-separated partitions")
    ap.add_argument("--device", default="X6885", help="Device codename (default: X6885)")
    ap.add_argument("--timestamp", required=True, type=int, help="ro.build.date.utc of new build")
    ap.add_argument("--old-timestamp", type=int, default=None, help="ro.build.date.utc of old build")
    ap.add_argument("--security-patch", default="", help="Security patch level (YYYY-MM-DD)")
    ap.add_argument("--sdk-level", default="37", help="Android SDK level")
    ap.add_argument("--max-timestamp", type=int, default=None, help="Override max_timestamp in payload")
    ap.add_argument("--delta-generator", default=None, help="Path to delta_generator binary")
    ap.add_argument("--private-key", type=Path, default=None, help="Optional RSA private key PEM")
    ap.add_argument("--work-dir", type=Path, default=None, help="Scratch directory for payload.bin")
    ap.add_argument("--keep-payload", action="store_true", help="Keep raw payload.bin next to out_zip")
    args = ap.parse_args()

    parts = [p.strip() for p in args.partitions.split(",") if p.strip()]
    new_imgs = [resolve_image(args.new_dir, p) for p in parts]
    for p, img in zip(parts, new_imgs):
        if is_sparse_img(img):
            raise ValueError(f"Partition '{p}' image {img} is sparse; convert with simg2img first")
    old_imgs: list[Path] = []
    if args.old_dir is not None:
        old_imgs = [resolve_image(args.old_dir, p) for p in parts]
        for p, img in zip(parts, old_imgs):
            if is_sparse_img(img):
                raise ValueError(f"Old partition '{p}' image {img} is sparse; convert with simg2img first")

    dg = find_delta_generator(args.delta_generator)
    flags = probe_dg_flags(dg)
    is_delta = args.old_dir is not None

    ctx = tempfile.TemporaryDirectory(prefix="x6885_ota_") if args.work_dir is None else None
    work_dir = args.work_dir if args.work_dir is not None else Path(ctx.name)
    work_dir.mkdir(parents=True, exist_ok=True)
    try:
        payload_path = work_dir / "payload.bin"
        dyn_info = work_dir / "dynamic_partitions_info.txt"
        write_dynamic_partition_info(dyn_info, parts, old_mode=False)

        cmd = [
            dg,
            f"--out_file={payload_path}",
            f"--partition_names={':'.join(parts)}",
            f"--new_partitions={':'.join(str(p) for p in new_imgs)}",
            "--major_version=2",
            f"--minor_version={'8' if is_delta else '0'}",
            f"--max_timestamp={args.max_timestamp if args.max_timestamp is not None else args.timestamp}",
        ]
        if "dynamic_partition_info_file" in flags:
            cmd.append(f"--dynamic_partition_info_file={dyn_info}")
        if is_delta:
            cmd.append(f"--old_partitions={':'.join(str(p) for p in old_imgs)}")
        if "is_partial_update" in flags and set(parts) != set(DEFAULT_PARTITIONS.split(",")):
            cmd.append("--is_partial_update=true")
        if args.private_key is not None:
            cmd.append(f"--private_key={args.private_key}")
            if "calculate_payload_hash" in flags:
                cmd.append("--calculate_payload_hash=true")

        print(f"Running ({'DELTA' if is_delta else 'FULL'}, {len(parts)} partitions): {' '.join(cmd)}", flush=True)
        subprocess.run(cmd, check=True)

        metadata_size = parse_payload_header_size(payload_path)
        props_text = compute_payload_properties(payload_path, metadata_size)
        props_bytes = props_text.encode("utf-8")

        args.out_zip.parent.mkdir(parents=True, exist_ok=True)
        tmp_zip = args.out_zip.with_suffix(".zip.tmp")
        if tmp_zip.exists():
            tmp_zip.unlink()

        # Pass 1: store payload.bin + payload_properties.txt + placeholder metadata
        meta_lines = [
            "ota-required-cache=0",
            "ota-type=AB",
            f"post-build-incremental={args.timestamp}",
            f"post-sdk-level={args.sdk_level}",
            f"post-timestamp={args.timestamp}",
            f"pre-device={args.device}",
        ]
        if args.security_patch:
            meta_lines.append(f"post-security-patch-level={args.security_patch}")
        if is_delta and args.old_timestamp is not None:
            meta_lines.append(f"pre-build-incremental={args.old_timestamp}")

        use_zip64 = payload_path.stat().st_size >= 0xEFFFFFFF
        with zipfile.ZipFile(tmp_zip, "w", allowZip64=use_zip64) as z:
            z.writestr("META-INF/com/android/metadata", ("\n".join(meta_lines) + "\n").encode("utf-8"), zipfile.ZIP_STORED)
            z.writestr("payload_properties.txt", props_bytes, zipfile.ZIP_STORED)
            z.write(payload_path, arcname="payload.bin", compress_type=zipfile.ZIP_STORED)

        # Compute exact uncompressed byte offsets for HTTP range streaming / update_engine
        with zipfile.ZipFile(tmp_zip, "r") as zr:
            p_off, p_sz = read_zip_data_offset(tmp_zip, zr.getinfo("payload.bin"))
            pr_off, pr_sz = read_zip_data_offset(tmp_zip, zr.getinfo("payload_properties.txt"))
            m_off, m_sz = read_zip_data_offset(tmp_zip, zr.getinfo("META-INF/com/android/metadata"))

        prop_files = (
            f"payload_metadata.bin:{p_off}:{metadata_size},"
            f"payload.bin:{p_off}:{p_sz},"
            f"payload_properties.txt:{pr_off}:{pr_sz},"
            f"metadata:{m_off}:{m_sz}"
        )
        # Re-write metadata cleanly with ota-property-files (keep identical offsets by writing metadata LAST)
        if tmp_zip.exists():
            tmp_zip.unlink()
        final_meta_base = "\n".join(meta_lines) + "\n"
        with zipfile.ZipFile(tmp_zip, "w", allowZip64=use_zip64) as z:
            z.write(payload_path, arcname="payload.bin", compress_type=zipfile.ZIP_STORED)
            z.writestr("payload_properties.txt", props_bytes, zipfile.ZIP_STORED)
            z.writestr("META-INF/com/android/metadata", final_meta_base.encode("utf-8"), zipfile.ZIP_STORED)

        with zipfile.ZipFile(tmp_zip, "r") as zr:
            p_off, p_sz = read_zip_data_offset(tmp_zip, zr.getinfo("payload.bin"))
            pr_off, pr_sz = read_zip_data_offset(tmp_zip, zr.getinfo("payload_properties.txt"))
            m_off, _ = read_zip_data_offset(tmp_zip, zr.getinfo("META-INF/com/android/metadata"))

        # Since metadata is last, adding ota-property-files does not shift payload or properties!
        meta_with_offsets = final_meta_base + f"ota-property-files=payload_metadata.bin:{p_off}:{metadata_size},payload.bin:{p_off}:{p_sz},payload_properties.txt:{pr_off}:{pr_sz}\n"
        with zipfile.ZipFile(tmp_zip, "w", allowZip64=use_zip64) as z:
            z.write(payload_path, arcname="payload.bin", compress_type=zipfile.ZIP_STORED)
            z.writestr("payload_properties.txt", props_bytes, zipfile.ZIP_STORED)
            z.writestr("META-INF/com/android/metadata", meta_with_offsets.encode("utf-8"), zipfile.ZIP_STORED)

        with zipfile.ZipFile(tmp_zip, "r") as zr:
            assert zr.testzip() is None, "ZIP CRC check failed"
            p_off2, p_sz2 = read_zip_data_offset(tmp_zip, zr.getinfo("payload.bin"))
            pr_off2, pr_sz2 = read_zip_data_offset(tmp_zip, zr.getinfo("payload_properties.txt"))
            m_off2, m_sz2 = read_zip_data_offset(tmp_zip, zr.getinfo("META-INF/com/android/metadata"))
            assert (p_off2, p_sz2, pr_off2, pr_sz2) == (p_off, p_sz, pr_off, pr_sz)
            ota_prop_files = (
                f"payload_metadata.bin:{p_off2}:{metadata_size},"
                f"payload.bin:{p_off2}:{p_sz2},"
                f"payload_properties.txt:{pr_off2}:{pr_sz2},"
                f"metadata:{m_off2}:{m_sz2}"
            )

        os.replace(tmp_zip, args.out_zip)
        if args.keep_payload:
            dst_p = args.out_zip.with_suffix(".payload.bin")
            dst_p.write_bytes(payload_path.read_bytes())
        zip_sha = sha256_file(args.out_zip)
        zip_sz = args.out_zip.stat().st_size

        print("=== OTA PAYLOAD BUILT & VERIFIED ===")
        print(f"OUT_ZIP={args.out_zip}")
        print(f"SIZE={zip_sz}")
        print(f"SHA256={zip_sha}")
        print(f"PAYLOAD_SIZE={p_sz2}")
        print(f"METADATA_SIZE={metadata_size}")
        print(f"OTA_PROPERTY_FILES={ota_prop_files}")
        print("--- payload_properties.txt ---")
        print(props_text, end="")
        return 0
    finally:
        if ctx is not None:
            ctx.cleanup()


if __name__ == "__main__":
    raise SystemExit(main())
