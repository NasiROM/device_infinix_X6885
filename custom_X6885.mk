#
# SPDX-FileCopyrightText: 2026 Silly_p48m
# SPDX-License-Identifier: Apache-2.0
#

# Inherit from 64-bit-only AOSP telephony base (MT6789/X6885 vendor is arm64-v8a only)
$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit_only.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/full_base_telephony.mk)

# Inherit PixelOS (17.2 / Android 17 QPR2) common config + built-in Pixel GApps
$(call inherit-product, vendor/custom/config/common_full_phone.mk)

# Inherit device configuration (includes vendor/infinix/X6885 + vendor/mediatek/ims)
$(call inherit-product, device/infinix/X6885/device.mk)

# Device identifiers
PRODUCT_DEVICE := X6885
PRODUCT_NAME := custom_X6885
PRODUCT_BRAND := Infinix
PRODUCT_MODEL := Infinix X6885
PRODUCT_MANUFACTURER := Infinix

PRODUCT_GMS_CLIENTID_BASE := android-transsion
TARGET_BOOT_ANIMATION_RES := 1080
TARGET_SCREEN_WIDTH := 1080

# Build fingerprint (stock XOS X6885-OP)
PRODUCT_BUILD_PROP_OVERRIDES += \
    BuildDesc="X6885-OP-user 16 BP2A.250605.031.A3 301550021 release-keys" \
    BuildFingerprint="Infinix/X6885-OP/Infinix-X6885:16/BP2A.250605.031.A3/301550021:user/release-keys" \
    DeviceName="Infinix-X6885" \
    DeviceProduct="X6885-OP"
