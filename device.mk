#
# SPDX-FileCopyrightText: 2026 Silly_p48m
# SPDX-License-Identifier: Apache-2.0
#

$(call inherit-product, vendor/infinix/X6885/X6885-vendor.mk)

# Dynamic partitions
PRODUCT_USE_DYNAMIC_PARTITIONS := true

# Shipping / Target API (stock XOS Android 16)
PRODUCT_SHIPPING_API_LEVEL := 36

# Screen resolution & density (1080x2400 @ 144Hz VTDR6126A AMOLED)
PRODUCT_AAPT_CONFIG := normal
PRODUCT_AAPT_PREF_CONFIG := xxhdpi

# Soong namespaces
PRODUCT_SOONG_NAMESPACES += \
    $(LOCAL_PATH)

# Overlays (true source-built RROs — zero treble-overlay-* / PHH hacks)
DEVICE_PACKAGE_OVERLAYS += \
    $(LOCAL_PATH)/overlay

# DisplayConfig: exact 18-point stock XOS VTDR6126A brightness curve
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/displayconfig/display_id_4627039422300187648.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/displayconfig/display_id_4627039422300187648.xml

# Touch / FOD / DT2W wake keylayout (verified on X6885-OP)
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/keylayout/mtk-tpd.kl:$(TARGET_COPY_OUT_SYSTEM)/usr/keylayout/mtk-tpd.kl

# Fastbootd for dynamic partitions
PRODUCT_PACKAGES += \
    fastbootd

# Use prebuilt stock vendor_boot.img (kernel/infinix/X6885/vendor_boot.img)
PRODUCT_BUILD_VENDOR_BOOT_IMAGE := false

# Static product RRO (priority 999) beating vendor FrameworkResOverlay & statusbar overlay
PRODUCT_PACKAGES += \
    X6885FrameworkOverlay

# Face Unlock setup overlay (priority 600; routes config_face_enroll to co.aospa.sense/.activities.EnrollActivity)
PRODUCT_PACKAGES += \
    FaceUnlockOverlay

# Hardware DT2W procfs sync (triggered by PowerManagerService via sys.x6885.dt2w)
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/init/init.x6885.rc:$(TARGET_COPY_OUT_SYSTEM)/etc/init/init.x6885.rc

# Original MediaTek IMS (AOSP 16 self-contained IMtkRadioExIms ImsService + VoLTE/VoWiFi RROs)
$(call inherit-product, vendor/mediatek/ims/ims.mk)

# Dolby Atmos (pairs with stock vendor_a libswdapaidl.so + odm_a vendor.dolby.dms.service)
PRODUCT_PACKAGES += \
    DolbyAtmos

# Native X6885 One-Tap side button KeyHandler + Settings UI
PRODUCT_PACKAGES += \
    X6885OneTap \
    privapp-permissions-x6885-onetap.xml

# Native X6885 Charging Speed, Bypass, Charge Limit fallback & crDroid Raise-to-Wake
PRODUCT_PACKAGES += \
    X6885Parts \
    privapp-permissions-x6885-parts.xml

# Pre-compile key system apps (Dialer, ExactCalculator, DeskClock, Settings, SettingsIntelligence) to speed
PRODUCT_DEXPREOPT_SPEED_APPS += \
    DeskClock \
    Dialer \
    ExactCalculator \
    Settings \
    SettingsIntelligence

# Virtual A/B OTA runtime (required by Settings -> System -> Updater)
PRODUCT_PACKAGES += \
    checkpoint_gc \
    otapreopt_script \
    update_engine \
    update_engine_client \
    update_engine_sideload \
    update_verifier
