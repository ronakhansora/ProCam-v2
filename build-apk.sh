#!/usr/bin/env bash
set -euo pipefail

echo "=== Building Pro Cam v2.0 Android APK ==="
if [ -x "./gradlew" ]; then
  ./gradlew assembleDebug
elif command -v gradle >/dev/null 2>&1; then
  gradle assembleDebug
else
  echo "Gradle not found in PATH."
  echo "Option 1 (Fastest): Upload to GitHub -> Actions -> Build Pro Cam Android APK -> Download ProCam-v2.0.apk"
  echo "Option 2: Open this folder in Android Studio -> Build -> Build APK(s)"
  exit 1
fi

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ -f "$APK_PATH" ]; then
  cp "$APK_PATH" "./ProCam-v2.0.apk"
  echo "SUCCESS! Installable APK ready at: ./ProCam-v2.0.apk"
fi
