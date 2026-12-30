#!/usr/bin/env bash
# Preserve device and host diagnostics even if the emulator dies mid-test.
set -u
mkdir -p build/smoke
adb -e logcat -v threadtime > build/smoke/android-logcat.txt 2>&1 &
logger=$!
if [[ "${2:-}" == "language" ]]; then
  python3 scripts/smoke_android_language.py "$1"
else
  python3 scripts/smoke_android_chat.py "$@"
fi
result=$?
kill "$logger" 2>/dev/null || true
wait "$logger" 2>/dev/null || true
if [ "$result" -ne 0 ]; then
  adb devices -l > build/smoke/adb-devices.txt 2>&1 || true
  free -h > build/smoke/host-memory.txt 2>&1 || true
  sudo dmesg --ctime | tail -n 150 > build/smoke/host-kernel-tail.txt 2>&1 || true
  tail -n 40 build/smoke/host-kernel-tail.txt
  grep -E 'FATAL EXCEPTION|Fatal signal|OutOfMemory|EGL_BAD_ALLOC' build/smoke/android-logcat.txt | tail -n 30 || true
fi
exit "$result"
