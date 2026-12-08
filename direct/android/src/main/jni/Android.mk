LOCAL_PATH := $(call my-dir)
MOONTONE_CORE := ../../../../../echolink-app/app/src/main/jni/moonlight-core

include $(CLEAR_VARS)
LOCAL_MODULE := direct-opus
LOCAL_SRC_FILES := $(MOONTONE_CORE)/libopus/$(TARGET_ARCH_ABI)/libopus.a
include $(PREBUILT_STATIC_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := phonon
LOCAL_SRC_FILES := ../../../third_party/steam-audio/lib/$(TARGET_ARCH_ABI)/libphonon.so
include $(PREBUILT_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := direct-decoder
LOCAL_SRC_FILES := decoder.c spatial.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/$(MOONTONE_CORE)/libopus/include $(LOCAL_PATH)/../../../third_party/steam-audio/include
LOCAL_STATIC_LIBRARIES := direct-opus
LOCAL_SHARED_LIBRARIES := phonon
# NDK r27 needs explicit ELF segment alignment for 16 KiB page devices.
LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
include $(BUILD_SHARED_LIBRARY)
