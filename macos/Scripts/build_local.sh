#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

echo "==> Checking bilingual Localizable.xcstrings parity"
python3 "${ROOT_DIR}/Scripts/check_l10n.py"

echo "==> Running Sparkle appcast script tests"
python3 -m unittest discover -s "${ROOT_DIR}/Scripts" -p "test_*.py" -v

echo "==> Running XmusicCore unit tests"
(cd "${ROOT_DIR}/Packages/XmusicCore" && swift test)

if command -v xcodegen >/dev/null 2>&1 && xcodebuild -version >/dev/null 2>&1; then
  echo "==> Generating Xcode project via XcodeGen"
  (cd "${ROOT_DIR}" && xcodegen generate)
  echo "==> Building XmusicMac (unsigned)"
  xcodebuild \
    -project "${ROOT_DIR}/XmusicMac.xcodeproj" \
    -scheme XmusicMac \
    -configuration Debug \
    CODE_SIGNING_ALLOWED=NO \
    build
else
  echo "==> Skipping XcodeGen/xcodebuild (install full Xcode + xcodegen to build XmusicMac.app locally)"
fi
