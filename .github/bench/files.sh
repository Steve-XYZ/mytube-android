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
    adb shell am force-stop "$pkg"
    adb install -r -t "$RUNNER_TEMP/before.apk" | grep Success
    adb shell dumpsys package "$pkg" | grep "versionCode=14 "
    variant=seed-old
    run_fixture bench.BeforePublicationTest 1
    adb shell am force-stop "$pkg"
    variant=verify-old
    run_fixture bench.BeforePublicationTest 1
    adb shell am force-stop "$pkg"
    variant=candidate
    apk=head
    version=15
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
run_fixture bench.DirectBackoffTest 1
run_fixture download.DirectValidationTest 5
run_fixture download.ChangedDestinationTest 4
run_fixture bench.NotificationCancelTest 1
run_fixture bench.DirectGalleryTest 1
adb logcat -d -s MyTubeBench:I > "$RUNNER_TEMP/measurements.txt"
grep -E 'BEFORE_VISIBLE|backoff cases=|direct .*offline_retry|direct .*pause_restart' "$RUNNER_TEMP/measurements.txt" || true
grep 'retained_pngs=3 bytes=exact' "$RUNNER_TEMP/measurements.txt"
grep 'gallery_open=readable_image_intent_intercepted' "$RUNNER_TEMP/measurements.txt"

# Kill the disposable emulator process only after all outstanding writes reach
# their designated recovery boundaries. The seed is deliberately not allowed to finish.
for interruption in stop reboot; do
  echo "Recovery trial $interruption"
  adb logcat -c
  timeout 180 adb shell am instrument -w -e ephemeral true -e trial "$interruption" -e phase seed \
    -e class "$suite.bench.PublicationDeathTest" "$runner" > "$RUNNER_TEMP/seed.txt" &
  seed=$!
  for i in {1..90}; do
    adb logcat -d -s MyTubeBench:I > "$RUNNER_TEMP/receipt.txt"
    if grep 'PUBLICATION_SEEDED' "$RUNNER_TEMP/receipt.txt"; then break; fi
    if ! kill -0 "$seed" 2>/dev/null; then cat "$RUNNER_TEMP/seed.txt"; exit 1; fi
    sleep 1
  done
  grep -q PUBLICATION_SEEDED "$RUNNER_TEMP/receipt.txt"
  adb shell am force-stop "$pkg"
  wait "$seed" || true
  if [[ "$interruption" == reboot ]]; then
    test "$(adb shell getprop ro.kernel.qemu)" = 1
    before=$(adb shell settings get global boot_count)
    adb reboot
    sleep 6
    timeout 120 adb wait-for-device
    for i in {1..90}; do
      if [[ "$(adb shell getprop sys.boot_completed 2>/dev/null)" == 1 ]] &&
          adb shell pm path android | grep -q package; then break; fi
      sleep 2
    done
    test "$(adb shell getprop sys.boot_completed)" = 1
    after=$(adb shell settings get global boot_count)
    echo "Emulator boot count $before -> $after"
    test "$after" -gt "$before"
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard
  fi
  timeout 120 adb shell am instrument -w -e ephemeral true -e trial "$interruption" -e phase verify \
    -e class "$suite.bench.PublicationDeathTest" "$runner" | tee "$RUNNER_TEMP/recovered.txt"
  grep -F 'OK (1 test)' "$RUNNER_TEMP/recovered.txt"
  adb logcat -d -s MyTubeBench:I | grep 'PUBLICATION_VERIFIED'
done
