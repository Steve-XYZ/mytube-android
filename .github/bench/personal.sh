#!/usr/bin/env bash
# Clean ephemeral runners only. No repository credentials or uploaded artifacts.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$GITHUB_EVENT_NAME" == pull_request ]]
lab="$RUNNER_TEMP/personal-test"
ids=(com.mytube.android com.mytube.android.preview com.mytube.android.personal)
if [[ "$1" == build ]]; then
  umask 077
  mkdir "$lab"
  export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
  # Exercise a real source upgrade from the first Personal release, rather
  # than changing only versionCode on two builds of the same sources.
  mkdir "$lab/first-personal"
  git archive a3ca97aaa1e0ad7d3b3eaba345c5ba91921c83fa | tar -x -C "$lab/first-personal"
  (cd "$lab/first-personal" && ./gradlew -PreleaseNumber=1 :app:assemblePersonal)
  for id in "${ids[@]}"; do
    work="$lab/$id"
    mkdir "$work"
    git archive HEAD | tar -x -C "$work"
    (
      cd "$work"
      variant=release
      code=7
      # In the exported lab copy only, aim the existing test runner at the
      # install under test. The Personal app's manifest and sources stay intact.
      suffix=${id#com.mytube.android}
      if [[ -n "$suffix" ]]; then
        sed -i "s/applicationIdSuffix = \".dev\"/applicationIdSuffix = \"$suffix\"/" app/build.gradle.kts
      else
        sed -i '/applicationIdSuffix = ".dev"/d' app/build.gradle.kts
      fi
      if [[ "$suffix" == .preview ]]; then
        # Simulate the existing Preview package, label and folder on this emulator.
        sed -i 's/applicationId = "com.mytube.android"/applicationId = "com.mytube.android.preview"/; /applicationIdSuffix = ".preview"/d' app/build.gradle.kts
        sed -i '/name="app_name"\|name="download_directory"/s/>MyTube</>MyTube Preview</' app/src/main/res/values/strings.xml
        code=15
      elif [[ "$suffix" == .personal ]]; then
        variant=personal
        code=2
      fi
      ./gradlew -PreleaseNumber="$code" ":app:assemble${variant^}" :app:assembleDebugAndroidTest
      # Generate the lab identity outside the checkout, only after the build.
      export MYTUBE_PERSONAL_VAULT="$lab/$id-test-only"
      v="$MYTUBE_PERSONAL_VAULT"
      mkdir "$v"
      openssl rand -hex 32 > "$v/password.txt"
      keytool -genkeypair -alias mytube-personal -dname 'CN=Ephemeral CI only' -validity 2 \
        -keystore "$v/personal.p12" -storetype PKCS12 -keyalg RSA -keysize 2048 -storepass:file "$v/password.txt"
      keytool -exportcert -keystore "$v/personal.p12" -storepass:file "$v/password.txt" \
        -alias mytube-personal | shasum -a 256 | cut -d' ' -f1 > "$v/certificate.sha256"
      sign_lab() {
        apksigner sign --ks "$v/personal.p12" --ks-pass "file:$v/password.txt" --out "$2" "$1"
        apksigner verify "$2"
      }
      apk="app/build/outputs/apk/$variant"
      first="$apk"
      if [[ "$variant" == personal ]]; then first="$lab/first-personal/$apk"; fi
      sign_lab "$first/app-x86_64-$variant-unsigned.apk" "$lab/$id.apk"
      sign_lab app/build/outputs/apk/androidTest/debug/*.apk "$lab/$id-test.apk"
      if [[ "$variant" == personal ]]; then
        arm="$first/app-arm64-v8a-personal-unsigned.apk"
        scripts/sign-personal.sh "$arm" "$lab/one.apk" FIRST-INSTALL
        if scripts/sign-personal.sh "$arm" "$lab/bad.apk" "$lab/one.apk"; then exit 1; fi
        arm="$apk/app-arm64-v8a-personal-unsigned.apk"
        sign_lab "$apk/app-x86_64-personal-unsigned.apk" "$lab/upgrade.apk"
        scripts/sign-personal.sh "$arm" "$lab/two.apk" "$lab/one.apk"
        if scripts/sign-personal.sh "$arm" "$lab/two.apk" FIRST-INSTALL; then exit 1; fi
        if scripts/sign-personal.sh "$arm" "$lab/bad.apk" FIRST-INSTALL; then exit 1; fi
        cp "$lab/com.mytube.android-test-only/certificate.sha256" "$v/certificate.sha256"
        if scripts/sign-personal.sh "$arm" "$lab/bad.apk" "$lab/one.apk"; then exit 1; fi
        test ! -e "$lab/bad.apk"
        echo "Ephemeral ARM64 sign and upgrade verified. Wrong pin, equal code and overwrite refused."
      fi
    )
  done
  ./gradlew --stop
  exit 0
fi
[[ "$1" == check && "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
launcher() {
  adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
    -n "$1/com.mytube.android.MainActivity" | grep 'Status: ok'
  adb shell cmd package query-activities --brief -a android.intent.action.SEND -t text/plain \
    | grep -F "$1/"
  adb shell pidof "$1"
}
verify() {
  adb shell am instrument -w -e ephemeral true -e expected "$1" -e phase "$2" \
    -e class com.mytube.android.bench.PersonalInstallTest \
    "$1.test/androidx.test.runner.AndroidJUnitRunner" | tee "$lab/results"
  grep -Fq 'OK (1 test)' "$lab/results"
  echo "$1 $2 verified, including setting, Room records, owner, folder and both same-name file contents"
}
for id in "${ids[@]}"; do
  adb install -t "$lab/$id.apk" | grep Success
  adb install -t "$lab/$id-test.apk" | grep Success
  launcher "$id"
  verify "$id" seed
done
id=com.mytube.android.personal
adb shell dumpsys package "$id" | grep 'versionCode=1 '
adb install -r -t "$lab/upgrade.apk" | grep Success
adb shell dumpsys package "$id" | grep 'versionCode=2 '
for id in "${ids[@]}"; do
  launcher "$id"
  verify "$id" verify
done
