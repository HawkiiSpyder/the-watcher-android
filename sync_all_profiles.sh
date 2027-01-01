#!/usr/bin/env bash
# Deploy JEV Watcher APK across EVERY Android user profile on a connected device
# while preserving all existing Accessibility Services on each profile.
set -euo pipefail

APK_PATH="${1:-$(dirname "$0")/app/build/outputs/apk/debug/app-debug.apk}"
SVC="com.hawkii.jevwatcher/com.hawkii.jevwatcher.service.JevAccessibilityService"

if [[ ! -f "$APK_PATH" ]]; then
  echo "APK not found at $APK_PATH. Run gradle assembleDebug first." >&2
  exit 1
fi

USERS=$(adb shell pm list users | sed -n 's/.*UserInfo{\([0-9]*\):.*/\1/p')
if [[ -z "$USERS" ]]; then
  echo "No Android users detected. Check adb devices." >&2
  exit 1
fi

for U in $USERS; do
  echo "=== Installing JEV Watcher for Android user $U ==="
  adb install --user "$U" -r "$APK_PATH"
  adb shell pm grant --user "$U" com.hawkii.jevwatcher android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  adb shell appops set --user "$U" com.hawkii.jevwatcher SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
  adb shell appops set --user "$U" com.hawkii.jevwatcher PROJECT_MEDIA allow 2>/dev/null || true

  CUR=$(adb shell settings --user "$U" get secure enabled_accessibility_services | tr -d '\r')
  if [[ -z "$CUR" || "$CUR" == "null" ]]; then
    NEW="$SVC"
  elif [[ ":$CUR:" == *":$SVC:"* ]]; then
    NEW="$CUR"
  else
    NEW="$CUR:$SVC"
  fi
  adb shell settings --user "$U" put secure enabled_accessibility_services "$NEW"
  adb shell settings --user "$U" put secure accessibility_enabled 1
  echo "User $U ready."
done

echo "Done! JEV Watcher is active across all profiles."

