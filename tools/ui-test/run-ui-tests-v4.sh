#!/usr/bin/env bash
set -euo pipefail
cd ~/android-ui-test

cleanup() {
  adb -s 127.0.0.1:5555 shell am force-stop com.startips.xmusic </dev/null >/dev/null 2>&1 || true
  adb -s 127.0.0.1:5555 shell "rm -f /sdcard/ui_*.xml" </dev/null >/dev/null 2>&1 || true
}
trap cleanup EXIT

python3 -u tests/ui_test_runner_v4.py "$@"
