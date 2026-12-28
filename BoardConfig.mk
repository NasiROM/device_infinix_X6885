#
# SPDX-FileCopyrightText: 2026 Silly_p48m
# SPDX-License-Identifier: Apache-2.0
#

DEVICE_PATH := device/infinix/X6885

# Architecture (64-bit only, matching stock vendor ro.vendor.product.cpu.abilist=arm64-v8a)
TARGET_ARCH := arm64
TARGET_ARCH_VARIANT := armv8-2a-dotprod
TARGET_CPU_ABI := arm64-v8a
TARGET_CPU_ABI2 :=
TARGET_CPU_VARIANT := generic
TARGET_CPU_VARIANT_RUNTIME := cortex-a55

# Platform
TARGET_BOARD_PLATFORM := mt6789
TARGET_BOOTLOADER_BOARD_NAME := X6885

# Prebuilt GKI kernel & boot images (6.12.38-android16-5, header v4)
BOARD_BOOT_HEADER_VERSION := 4
BOARD_KERNEL_PAGESIZE := 4096
BOARD_KERNEL_BASE := 0x40000000
BOARD_RAMDISK_OFFSET := 0x26f00000
TARGET_NO_KERNEL := true
TARGET_NO_KERNEL_OVERRIDE := true
ifneq ($(wildcard kernel/infinix/X6885/boot.img),)
BOARD_PREBUILT_BOOTIMAGE := kernel/infinix/X6885/boot.img
BOARD_PREBUILT_VENDOR_BOOTIMAGE := kernel/infinix/X6885/vendor_boot.img
BOARD_PREBUILT_DTBOIMAGE := kernel/infinix/X6885/dtbo.img
endif

# Partitions (exact MT6789_Android_scatter.xml sizes)
BOARD_FLASH_BLOCK_SIZE := 262144
BOARD_BOOTIMAGE_PARTITION_SIZE := 67108864
BOARD_VENDOR_BOOTIMAGE_PARTITION_SIZE := 67108864
BOARD_DTBOIMG_PARTITION_SIZE := 8388608
BOARD_SUPER_PARTITION_SIZE := 12934782976
BOARD_SUPER_PARTITION_GROUPS := main
BOARD_MAIN_PARTITION_LIST := system system_ext product vendor odm vendor_dlkm odm_dlkm system_dlkm
BOARD_MAIN_SIZE := 12932685824

# Dynamic A/B
AB_OTA_UPDATER := true
AB_OTA_PARTITIONS += \
    boot \
    dtbo \
    odm \
    odm_dlkm \
    product \
    system \
    system_dlkm \
    system_ext \
    vendor \
    vendor_boot \
    vendor_dlkm

# Filesystems (EROFS matching stock XOS)
BOARD_SYSTEMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_SYSTEM_EXTIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_PRODUCTIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_VENDORIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_ODMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_VENDOR_DLKMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_ODM_DLKMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_SYSTEM_DLKMIMAGE_FILE_SYSTEM_TYPE := erofs
BOARD_EROFS_COMPRESSOR := lz4hc,9
BOARD_EROFS_PCLUSTER_SIZE := 262144

TARGET_COPY_OUT_PRODUCT := product
TARGET_COPY_OUT_SYSTEM_EXT := system_ext
TARGET_COPY_OUT_VENDOR := vendor
TARGET_COPY_OUT_ODM := odm
TARGET_COPY_OUT_VENDOR_DLKM := vendor_dlkm
TARGET_COPY_OUT_ODM_DLKM := odm_dlkm
TARGET_COPY_OUT_SYSTEM_DLKM := system_dlkm

# Verified Boot (AVB)
BOARD_AVB_ENABLE := true
BOARD_AVB_MAKE_VBMETA_IMAGE_ARGS += --flags 3
BOARD_AVB_SYSTEM_ADD_HASHTREE_FOOTER_ARGS += --do_not_generate_fec
BOARD_AVB_SYSTEM_EXT_ADD_HASHTREE_FOOTER_ARGS += --do_not_generate_fec
BOARD_AVB_PRODUCT_ADD_HASHTREE_FOOTER_ARGS += --do_not_generate_fec

# Treble / VINTF
PRODUCT_FULL_TREBLE_OVERRIDE := true
# BOARD_VNDK_VERSION removed (cleared automatically in Android 16 build/make/core/config.mk)
TARGET_OTA_ASSERT_DEVICE := X6885,Infinix-X6885,X6885-OP

# Display
TARGET_SCREEN_DENSITY := 440

# SELinux (prebuilt user kernel ignores cmdline permissive; add rules in sepolicy/)
BOARD_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/vendor
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/private

# Properties
TARGET_SYSTEM_PROP += $(DEVICE_PATH)/system.prop
TARGET_PRODUCT_PROP += $(DEVICE_PATH)/product.prop
TARGET_SYSTEM_EXT_PROP += $(DEVICE_PATH)/system_ext.prop

# Mount points required by stock vendor/etc/fstab.mt6789 (first_stage_mount SwitchRoot & mount_all)
BOARD_USES_METADATA_PARTITION := true
BOARD_ROOT_EXTRA_FOLDERS += \
    mnt/vendor \
    mnt/vendor/cct \
    mnt/vendor/nvcfg \
    mnt/vendor/nvdata \
    mnt/vendor/persist \
    mnt/vendor/productinfo \
    mnt/vendor/protect_f \
    mnt/vendor/protect_s \
    mnt/vendor/tr_manifest \
    tranfs \
    tr_carrier \
    tr_company \
    tr_manifest \
    tr_misc \
    tr_overlayfs \
    tr_preload \
    tr_product \
    tr_region

# Prebuilt vendor/odm/dlkm integration
-include vendor/infinix/X6885/BoardConfigVendor.mk
