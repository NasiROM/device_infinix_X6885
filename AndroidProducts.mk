#
# SPDX-FileCopyrightText: 2026 Silly_p48m
# SPDX-License-Identifier: Apache-2.0
#

PRODUCT_MAKEFILES := \
    $(if $(wildcard vendor/lineage/config/common_full_phone.mk),$(LOCAL_DIR)/lineage_X6885.mk) \
    $(if $(wildcard vendor/custom/config/common_full_phone.mk),$(LOCAL_DIR)/custom_X6885.mk) \
    $(if $(wildcard vendor/infinity/config/common_full_phone.mk),$(LOCAL_DIR)/infinity_X6885.mk)

COMMON_LUNCH_CHOICES := \
    $(if $(wildcard vendor/lineage/config/common_full_phone.mk),lineage_X6885-cp2a-user lineage_X6885-cp2a-userdebug lineage_X6885-cp2a-eng) \
    $(if $(wildcard vendor/custom/config/common_full_phone.mk),custom_X6885-user custom_X6885-userdebug custom_X6885-eng) \
    $(if $(wildcard vendor/infinity/config/common_full_phone.mk),infinity_X6885-user infinity_X6885-userdebug infinity_X6885-eng)
