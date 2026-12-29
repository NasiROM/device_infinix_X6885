#!/usr/bin/env bash
# Idempotent patch & addon installer for Infinix Hot 60 Pro (X6885-OP).
# Usage:
#   ./apply_patches.sh [--root /path/to/rom] [--check]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROM_ROOT="$(cd "$SCRIPT_DIR/../../.." 2>/dev/null && pwd || pwd)"
CHECK_ONLY=0

while [ $# -gt 0 ]; do
  case "$1" in
    --root)
      ROM_ROOT="$2"
      shift 2
      ;;
    --check|--dry-run)
      CHECK_ONLY=1
      shift
      ;;
    -h|--help)
      echo "Usage: $0 [--root /path/to/rom] [--check]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

echo "X6885 patch installer"
echo "  Device tree : $SCRIPT_DIR"
echo "  ROM root    : $ROM_ROOT"
echo "  Mode        : $([ "$CHECK_ONLY" = 1 ] && echo 'CHECK ONLY' || echo 'APPLY')"

STATUS=0

apply_git_patch() {
  local repo_rel="$1"
  local patch_file="$2"
  local repo_dir="$ROM_ROOT/$repo_rel"

  if [ ! -d "$repo_dir" ]; then
    echo "[$repo_rel] SKIP (directory missing)"
    return 0
  fi
  if [ ! -f "$patch_file" ]; then
    echo "[$repo_rel] ERROR (patch missing: $patch_file)" >&2
    STATUS=1
    return 0
  fi

  if git -C "$repo_dir" apply --reverse --check "$patch_file" >/dev/null 2>&1; then
    echo "[$repo_rel] ALREADY APPLIED ($(basename "$patch_file"))"
  elif git -C "$repo_dir" apply --check "$patch_file" >/dev/null 2>&1; then
    if [ "$CHECK_ONLY" = 1 ]; then
      echo "[$repo_rel] READY TO APPLY ($(basename "$patch_file"))"
    else
      git -C "$repo_dir" apply "$patch_file"
      echo "[$repo_rel] APPLIED ($(basename "$patch_file"))"
    fi
  else
    echo "[$repo_rel] CONFLICT / CONTEXT DRIFT ($(basename "$patch_file")) - inspect manually" >&2
    STATUS=1
  fi
}

# 1. frameworks/base: copy X6885FodHelper.java + apply frameworks_base.patch
FB_HELPER_DST="$ROM_ROOT/frameworks/base/services/core/java/com/android/server/biometrics/sensors/fingerprint/aidl/X6885FodHelper.java"
FB_HELPER_SRC="$SCRIPT_DIR/patches/X6885FodHelper.java"
if [ -d "$ROM_ROOT/frameworks/base" ]; then
  if [ -f "$FB_HELPER_DST" ] && cmp -s "$FB_HELPER_SRC" "$FB_HELPER_DST"; then
    echo "[frameworks/base] ALREADY INSTALLED (X6885FodHelper.java)"
  elif [ "$CHECK_ONLY" = 1 ]; then
    echo "[frameworks/base] READY TO COPY (X6885FodHelper.java)"
  else
    mkdir -p "$(dirname "$FB_HELPER_DST")"
    cp "$FB_HELPER_SRC" "$FB_HELPER_DST"
    echo "[frameworks/base] COPIED (X6885FodHelper.java)"
  fi
fi
apply_git_patch "frameworks/base" "$SCRIPT_DIR/patches/frameworks_base.patch"

# 2. packages/apps/Settings: optical FOD enroll flow fixes
apply_git_patch "packages/apps/Settings" "$SCRIPT_DIR/patches/packages_apps_Settings.patch"

# 3. packages/apps/DolbyAtmos: install bundled source if missing, else patch PresetSelector.kt + DE/profiles/IEQ
DOLBY_DST="$ROM_ROOT/packages/apps/DolbyAtmos"
DOLBY_SRC="$SCRIPT_DIR/addons/DolbyAtmos"
DOLBY_PATCH="$SCRIPT_DIR/patches/packages_apps_DolbyAtmos/0001-PresetSelector-remove-extra-import.patch"
DOLBY_DE_PATCH="$SCRIPT_DIR/patches/packages_apps_DolbyAtmos/0002-fix-de-profiles-ieq.patch"
if [ -d "$DOLBY_DST" ]; then
  if [ -e "$DOLBY_DST/.git" ]; then
    apply_git_patch "packages/apps/DolbyAtmos" "$DOLBY_PATCH"
  elif grep -q 'import androidx.compose.material3.ExposedDropdownMenu$' "$DOLBY_DST/src/co/aospa/dolby/geq/ui/PresetSelector.kt" 2>/dev/null; then
    if [ "$CHECK_ONLY" = 1 ]; then
      echo "[packages/apps/DolbyAtmos] READY TO PATCH (PresetSelector.kt)"
    else
      sed -i '/^import androidx.compose.material3.ExposedDropdownMenu$/d' "$DOLBY_DST/src/co/aospa/dolby/geq/ui/PresetSelector.kt"
      echo "[packages/apps/DolbyAtmos] PATCHED (PresetSelector.kt)"
    fi
  else
    echo "[packages/apps/DolbyAtmos] ALREADY PATCHED (PresetSelector.kt)"
  fi
  apply_git_patch "packages/apps/DolbyAtmos" "$DOLBY_DE_PATCH"
elif [ -d "$DOLBY_SRC" ]; then
  if [ "$CHECK_ONLY" = 1 ]; then
    echo "[packages/apps/DolbyAtmos] READY TO INSTALL (from addons/DolbyAtmos)"
  else
    mkdir -p "$DOLBY_DST"
    cp -a "$DOLBY_SRC/." "$DOLBY_DST/"
    mv "$DOLBY_DST/Android.bp.in" "$DOLBY_DST/Android.bp"
    echo "[packages/apps/DolbyAtmos] INSTALLED (from addons/DolbyAtmos, PresetSelector.kt fix included)"
  fi
fi

# 4. vendor/mediatek/ims: privapp permissions + ImsService.apk classes2.dex verification
IMS_DIR="$ROM_ROOT/vendor/mediatek/ims"
apply_git_patch "vendor/mediatek/ims" "$SCRIPT_DIR/patches/vendor_mediatek_ims/0001-privapp-permissions.patch"
if [ -f "$IMS_DIR/proprietary/system/priv-app/ImsService/ImsService.apk" ]; then
  if python3 - "$IMS_DIR/proprietary/system/priv-app/ImsService/ImsService.apk" << 'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    sys.exit(0 if "classes2.dex" in z.namelist() else 1)
PY
  then
    echo "[vendor/mediatek/ims] OK (ImsService.apk contains classes2.dex shim)"
  else
    echo "[vendor/mediatek/ims] NOTE: ImsService.apk lacks Android 17 TelephonyMetrics classes2.dex shim; see patches/vendor_mediatek_ims/README.md"
  fi
fi

# 5. packages/apps/GameSpace: refresh rate lock via MIN/PEAK_REFRESH_RATE
apply_git_patch "packages/apps/GameSpace" "$SCRIPT_DIR/patches/packages_apps_GameSpace/0001-fix-refresh-rate-lock.patch"

# 6. lineage-sdk: X6885 Charging Control sysfs fallback + null-safe HealthInterfaceService + 40-100% custom limit floor
apply_git_patch "lineage-sdk" "$SCRIPT_DIR/patches/lineage_sdk/0001-x6885-charging-control-sysfs.patch"
apply_git_patch "lineage-sdk" "$SCRIPT_DIR/patches/lineage_sdk/0002-charging-limit-floor-40.patch"

# 7. packages/apps/LineageParts: custom typed 40-100% charging limit dialog
apply_git_patch "packages/apps/LineageParts" "$SCRIPT_DIR/patches/packages_apps_LineageParts/0001-custom-charging-limit.patch"

# 8. frameworks/native: cache unsupported MTK Gralloc5 getDataspace (fixes Mapper error: 7 spam)
apply_git_patch "frameworks/native" "$SCRIPT_DIR/patches/frameworks_native.patch"

exit "$STATUS"
