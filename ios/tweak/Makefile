THEOS_PACKAGE_SCHEME ?= rootless
TARGET := iphone:clang:latest:16.0
INSTALL_TARGET_PROCESSES = SpringBoard

include $(THEOS)/makefiles/common.mk

TWEAK_NAME = xinyiosnotify

xinyiosnotify_FILES = Tweak.x
xinyiosnotify_CFLAGS = -fobjc-arc
xinyiosnotify_FRAMEWORKS = Foundation

# Route B (0.5.0): the root spool uploader ships next to the tweak in the
# same deb; layout/DEBIAN/{postinst,prerm} bootstrap it with launchctl and
# layout/Library/LaunchDaemons carries its plist (layout is relative to the
# rootless prefix /var/jb). Build fat (ARCHS="arm64 arm64e") so the injected
# dylib loads and the daemon follows the same arch split.
TOOL_NAME = xinyiosnotifyd

xinyiosnotifyd_FILES = daemon/main.m
xinyiosnotifyd_CFLAGS = -fobjc-arc
xinyiosnotifyd_FRAMEWORKS = Foundation

# 0.5.1: link the shared KMP rule engine (same SmsCodeRules.framework the
# companion links, smscode-core :rule iosArm64). The engine has an arm64
# slice only, and the daemon does not need arm64e: launchd execs it as a
# standalone process, so an arm64 binary runs on arm64e devices (only the
# injected tweak dylib must match platform arches). Without the framework
# present the daemon still builds, degrading to the 0.5.0 smsCode="" wire.
SMSRULES_DIR ?= $(HOME)/play/xinyi-relay-kmp/smscode/core/rule/build/bin/iosArm64/releaseFramework
xinyiosnotifyd_ARCHS = arm64
ifneq ($(wildcard $(SMSRULES_DIR)/SmsCodeRules.framework),)
xinyiosnotifyd_CFLAGS += -F$(SMSRULES_DIR)
xinyiosnotifyd_LDFLAGS += -F$(SMSRULES_DIR) -framework SmsCodeRules
endif

include $(THEOS_MAKE_PATH)/tweak.mk
include $(THEOS_MAKE_PATH)/tool.mk
