#
# SPDX-FileCopyrightText: 2026 Silly_p48m
# SPDX-License-Identifier: Apache-2.0
#

# Inherit from 64-bit-only AOSP telephony base (MT6789/X6885 vendor is arm64-v8a only)
$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit_only.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/full_base_telephony.mk)

# Evolution X 12.5 (cnb) / crDroid 13.2 / LineageOS 24.x common config
# Override WITH_GMS=false for vanilla builds.
WITH_GMS ?= true
EVO_BUILD_TYPE ?= Unofficial
EVO_MAINTAINER ?= silly_p48m
# Set WITH_TRANSSION_CAMERA=true only when shipping an external TranssionCamera package
# so default GitHub source builds keep Aperture.
ifeq ($(WITH_TRANSSION_CAMERA),true)
PRODUCT_NO_CAMERA := true
endif
$(call inherit-product, vendor/lineage/config/common_full_phone.mk)

# Inherit device configuration (includes DolbyAtmos, vendor/mediatek/ims, overlays, DT2W, displayconfig)
$(call inherit-product, device/infinix/X6885/device.mk)

# Device identifiers
PRODUCT_DEVICE := X6885
PRODUCT_NAME := lineage_X6885
PRODUCT_BRAND := Infinix
PRODUCT_MODEL := Infinix X6885
PRODUCT_MANUFACTURER := Infinix

PRODUCT_GMS_CLIENTID_BASE := android-transsion
TARGET_BOOT_ANIMATION_RES := 1080
TARGET_SCREEN_WIDTH := 1080

# Evolution X 12.5 Updater feed (override per ROM/fork as needed)
PRODUCT_PRODUCT_PROPERTIES += \
    evolution.updater.uri=https://raw.githubusercontent.com/p48m/X6885-OTA/main/evox/builds/X6885.json

# Build fingerprint (stock XOS X6885-OP Android 16)
PRODUCT_BUILD_PROP_OVERRIDES += \
    BuildDesc="X6885-OP-user 16 BP2A.250605.031.A3 301550021 release-keys" \
    BuildFingerprint="Infinix/X6885-OP/Infinix-X6885:16/BP2A.250605.031.A3/301550021:user/release-keys" \
    DeviceName="Infinix-X6885" \
    DeviceProduct="X6885-OP"
