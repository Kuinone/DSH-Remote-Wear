#!/usr/bin/env bash
# Capture a screenshot once the app has actually drawn something (the splash screen is ~16 KB).
set -u
ADB=/d/android-sdk/platform-tools/adb.exe
out=${1:-.shots/shot.png}
min=${2:-20000}
for i in $(seq 1 45); do
  "$ADB" exec-out screencap -p > "$out"
  size=$(stat -c %s "$out")
  if [ "$size" -ge "$min" ]; then
    echo "ready after ${i} polls (${size} bytes) -> $out"
    exit 0
  fi
  sleep 2
done
echo "still blank after 90s (${size} bytes)"
exit 1
