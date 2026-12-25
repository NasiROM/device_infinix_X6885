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

# Kernel (prebuilt GKI 6.12.38-android16-5, header v4)
BOARD_BOOT_HEADER_VERSION := 4
BOARD_KERNEL_PAGESIZE := 4096
BOARD_KERNEL_BASE := 0x40000000
BOARD_RAMDISK_OFFSET := 0x26f00000
BOARD_MKBOOTIMG_ARGS += --header_version $(BOARD_BOOT_HEADER_VERSION)
TARGET_NO_KERNEL := false
BOARD_PREBUILT_DTBOIMAGE := kernel/infinix/X6885/dtbo.img
PRODUCT_COPY_FILES += \
    kernel/infinix/X6885/boot.img:$(PRODUCT_OUT)/boot.img \
    kernel/infinix/X6885/vendor_boot.img:$(PRODUCT_OUT)/vendor_boot.img \
    kernel/infinix/X6885/dtbo.img:$(PRODUCT_OUT)/dtbo.img

# Partitions (exact MT6789_Android_scatter.xml sizes)
BOARD_FLASH_BLOCK_SIZE := 262144
BOARD_BOOTIMAGE_PARTITION_SIZE := 67108864
BOARD_VENDOR_BOOTIMAGE_PARTITION_SIZE := 67108864
BOARD_DTBOIMG_PARTITION_SIZE := 8388608
BOARD_SUPER_PARTITION_SIZE := 12934782976
BOARD_SUPER_PARTITION_GROUPS := infinix_dynamic_partitions
BOARD_INFINIX_DYNAMIC_PARTITIONS_PARTITION_LIST := system system_ext product
BOARD_INFINIX_DYNAMIC_PARTITIONS_SIZE := 12932685824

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
BOARD_EROFS_COMPRESSOR := lz4hc,9
BOARD_EROFS_PCLUSTER_SIZE := 262144

TARGET_COPY_OUT_PRODUCT := product
TARGET_COPY_OUT_SYSTEM_EXT := system_ext
TARGET_COPY_OUT_VENDOR := vendor
TARGET_COPY_OUT_ODM := odm

# Verified Boot (AVB)
BOARD_AVB_ENABLE := true
BOARD_AVB_MAKE_VBMETA_IMAGE_ARGS += --flags 3
BOARD_AVB_SYSTEM_ADD_HASHTREE_FOOTER_ARGS += --do_not_generate_fec
BOARD_AVB_SYSTEM_EXT_ADD_HASHTREE_FOOTER_ARGS += --do_not_generate_fec
BOARD_AVB_PRODUCT_ADD_HASHTREE_FOOTER_ARGS += --do_not_generate_fec

# Treble / VINTF
PRODUCT_FULL_TREBLE_OVERRIDE := true
BOARD_VNDK_VERSION := current
TARGET_OTA_ASSERT_DEVICE := X6885,Infinix-X6885,X6885-OP

# Display
TARGET_SCREEN_DENSITY := 440

# SELinux (permissive during initial bringup; switch to enforcing once denials are resolved)
BOARD_KERNEL_CMDLINE += androidboot.selinux=permissive
BOARD_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/vendor
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/private

# Properties
TARGET_SYSTEM_PROP += $(DEVICE_PATH)/system.prop
TARGET_PRODUCT_PROP += $(DEVICE_PATH)/product.prop
TARGET_SYSTEM_EXT_PROP += $(DEVICE_PATH)/system_ext.prop

# Prebuilt vendor/odm/dlkm integration
-include vendor/infinix/X6885/BoardConfigVendor.mk
