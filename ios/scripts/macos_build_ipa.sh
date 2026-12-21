#!/bin/zsh
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds the iOS companion as an unsigned .ipa on macOS.
#
# The output is deliberately NOT code-signed: iDroid's idroid-installd ad-hoc
# signs unsigned main executables itself and gives them the keychain access
# group entitlements, which is exactly what a development skeleton wants.
# For a real iPhone, re-sign with your own identity:
#   codesign --force --sign - Payload/XinyiCompanion.app   # ad-hoc
#
# Usage: scripts/macos_build_ipa.sh          # -> build/XinyiCompanion-unsigned.ipa
#        IOS_TARGET=arm64-apple-ios18.0 scripts/macos_build_ipa.sh
set -euo pipefail
cd "$(dirname "$0")/.."

TARGET="${IOS_TARGET:-arm64-apple-ios27.0}"
SDK="$(xcrun --sdk iphoneos --show-sdk-path)"
APP="build/Payload/XinyiCompanion.app"

# Kotlin Multiplatform rule engine (smscode-core :rule). The static framework
# is linked straight into the main executable, so nothing is embedded in
# Frameworks/ -- which suits iDroid, whose installd only ad-hoc signs the main
# binary. Absent framework degrades the build to the Swift-only skeleton
# (sources guard every use with #if canImport(SmsCodeRules)).
SMSRULES_DIR="${SMSRULES_DIR:-$HOME/play/xinyi-relay-kmp/smscode/core/rule/build/bin/iosArm64/releaseFramework}"
SWIFTC_FLAGS=()
if [[ -d "$SMSRULES_DIR/SmsCodeRules.framework" ]]; then
  echo "linking SmsCodeRules from $SMSRULES_DIR"
  SWIFTC_FLAGS+=(-F "$SMSRULES_DIR" -framework SmsCodeRules)
else
  echo "NOTE: no SmsCodeRules.framework in $SMSRULES_DIR; building without the rule engine"
fi

rm -rf build
mkdir -p "$APP/Supporting Files"

xcrun --sdk iphoneos swiftc \
  -sdk "$SDK" \
  -target "$TARGET" \
  -parse-as-library \
  -O \
  "${SWIFTC_FLAGS[@]}" \
  companion/*.swift \
  -o "$APP/XinyiCompanion"

cp companion/Info.plist "$APP/Info.plist"
# Version axis: CFBundleShortVersionString tracks the Android relay
# (gradle/libs.versions.toml versionName); releases only re-stamp the
# build number with the current timestamp.
plutil -replace CFBundleVersion -string "$(date +%Y%m%d%H%M)" "$APP/Info.plist"
plutil -lint "$APP/Info.plist"

# Minimal bundle metadata the installer expects to find.
touch "$APP/PkgInfo"
printf 'APPL????' > "$APP/PkgInfo"

cd build
rm -f ../XinyiCompanion-unsigned.ipa
zip -qry ../XinyiCompanion-unsigned.ipa Payload
cd ..

ls -l XinyiCompanion-unsigned.ipa
file build/Payload/XinyiCompanion.app/XinyiCompanion | cat
vtool -show-build build/Payload/XinyiCompanion.app/XinyiCompanion | cat
echo "done: $(pwd)/XinyiCompanion-unsigned.ipa"
