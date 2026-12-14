#!/usr/bin/env bash
set -euo pipefail
./gradlew --stacktrace connectedDebugAndroidTest
adb pull /sdcard/Download/ERNEYS-CODE-Screenshots dist/screenshots
