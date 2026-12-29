#!/usr/bin/env bash
# Only the throwaway x86_64 API 34 CI image. No provider accounts or live HTTP.
set -euo pipefail
test "$(adb shell getprop ro.kernel.qemu)" = 1
test "$(adb shell getprop ro.build.version.sdk)" = 34
pkg=com.mytube.android.dev
suite=com.mytube.android
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
adb logcat -c
trap 'adb logcat -d -s MyTubeBench:I TestRunner:I AndroidRuntime:E' EXIT

run_fixture() {
  local test_class="$1" expected="$2"
  timeout 260 adb shell am instrument -w -e ephemeral true -e preview "$variant" -e retain true \
    -e class "$suite.$test_class" "$runner" | tee "$RUNNER_TEMP/result.txt"
  grep -Eq "OK \\($expected tests?\\)" "$RUNNER_TEMP/result.txt"
}

for variant in baseline candidate; do
  apk=base
  version=12
  if [[ "$variant" == candidate ]]; then
    # Preserve the generated baseline files through the previous Preview source as well.
    adb install -r -t "$RUNNER_TEMP/previous.apk" | grep Success
    adb shell dumpsys package "$pkg" | grep "versionCode=13 "
    adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$pkg/$suite.MainActivity"
    variant=previous
    run_fixture bench.LegacyFailureTest 1
    variant=candidate
    adb shell am force-stop "$pkg"
    apk=head
    version=14
  fi
  adb install -r -t "$RUNNER_TEMP/$apk.apk" | grep Success
  adb shell dumpsys package "$pkg" | grep "versionCode=$version "
  if [[ "$variant" == baseline ]]; then
    adb install -r -t "$RUNNER_TEMP/tests.apk" | grep Success
  fi
  adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
  adb shell cmd package compile -m speed -f "$pkg" | grep Success
  adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$pkg/$suite.MainActivity"
  adb shell am force-stop "$pkg"
  if [[ "$variant" == candidate ]]; then run_fixture bench.LegacyFailureTest 1; fi
  run_fixture bench.DirectFileTest 1
done
run_fixture bench.VideoRecoveryTest 1
run_fixture download.DirectValidationTest 4
run_fixture bench.DirectGalleryTest 1
adb logcat -d -s MyTubeBench:I > "$RUNNER_TEMP/measurements.txt"
grep 'retained_pngs=3 bytes=exact' "$RUNNER_TEMP/measurements.txt"
grep 'gallery_open=readable_image_intent_intercepted' "$RUNNER_TEMP/measurements.txt"
