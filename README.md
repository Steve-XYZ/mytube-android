# MyTube Android

Android version of [MyTube](https://github.com/Steve-XYZ/mytube).

## Accounts and privacy

Tap the profile icon on Home for Google, or open **Settings → Accounts** for
YouTube. For other sites, use **Open site in browser** in the page controls.
Check the displayed HTTPS origin before opening the browser. MyTube opens the
site root without forwarding embedded sign-in redirects or callbacks. Choose
**Sign in** there. Switch accounts or sign out using the site's account menu.
Android Back or Recents returns to MyTube.

The browser owns the session. MyTube does not sign you in to its embedded tabs,
receive account tokens or use the browser session for downloads. Common sign-in
links offer this handoff automatically. Sites with custom login forms may need
the manual page action. Use only media you own or have permission to save.
Image downloads do not copy WebView cookies or page URLs, so a site requiring
that context may decline the request.

## Features

The real application lives in `app/` and now provides:

- secure in-app browsing with one `WebView` per tab and up to eight tabs
- address/search normalization with HTTPS-only navigation
- back, forward, reload/stop, tab switching, and bookmarks
- persistent bookmarks and browsing history with Room
- persistent theme and privacy preferences with DataStore
- third-party cookie blocking and hardened WebView file/content access
- a single-activity Jetpack Compose shell with Navigation 3
- an on-device yt-dlp + ffmpeg engine with daily stable-channel updates
- a persistent Room download queue with FIFO scheduling and two concurrent jobs
- WorkManager long-running workers with foreground progress notifications
- pause, resume, cancel, retry, open, and queue-removal controls
- video presets up to 480p, 720p, 1080p, best quality, and MP3 extraction
- scoped-storage publishing to `Download/MyTube` through MediaStore
- media-page classification for YouTube, Instagram, TikTok, X, Facebook,
  Reddit, Vimeo, and other supported platforms
- direct media request detection from WebView (`mp4`, `m3u8`, `mpd`, audio)
- a contextual download action when the active tab exposes downloadable media
- an Android `ACTION_SEND` share target for links shared from other apps
- a persistent media library for completed video, audio, and image downloads
- an on-demand page image gallery that filters tiny, unsafe, and duplicate images
- direct HTTPS image downloads through the same persistent WorkManager queue
- complete appearance, privacy, gallery, and default-format settings
- system, light, and dark themes with matching system-bar appearance

Downloads survive app restarts. Browser download links are handed to the
Downloads screen so the user can confirm the output format and any permission
required by their Android version. Shared links use the same confirmation flow
instead of starting a download silently.

The page gallery is opt-in per scan: MyTube only evaluates the active page when
the gallery button is pressed. Tapping an image adds its original-quality download
to the persistent queue and leaves the gallery open, so several can be saved in a row.
Pausing a video or audio download keeps the part already saved, and resuming
continues from it. Images start again. Completed items remain available in
Library alongside bookmarks and history.

## Feasibility spike

`spike/` preserves the disposable Phase 0 prototype that validates yt-dlp
(via [youtubedl-android](https://github.com/yausername/youtubedl-android))
plus ffmpeg running on Android, downloading from the platforms MyTube targets,
with runtime yt-dlp updates.

What it proves:
- yt-dlp + embedded Python init on device
- runtime update of yt-dlp (stable channel)
- metadata extraction (`Get info`)
- download with format selection + ffmpeg merge (`bv*+ba` → mp4)
- share-target (`ACTION_SEND`) entry point

### MyTube Personal

The permanent private app is **MyTube Personal** (`com.mytube.android.personal`).
It has its own launcher, Share target, database, settings, WebView and
`Download/MyTube Personal` folder. The first installation starts empty.
It does not update or import data from MyTube or MyTube Preview. Keep both
installed to retain access to their existing libraries. Public media folders
remain accessible to other apps according to Android storage permissions.

Build the unsigned ARM64 package from a verified main checkout, with the
original app's signing environment unset. Use code 1 for the first installation.
For updates use a code above every
previous Personal build. Record the code, commit, installer checksum and signing
certificate with the private release. Version names may repeat. The code and
certificate determine update eligibility.

```bash
./gradlew :app:assemblePersonal -PreleaseNumber=1
```

The owner provisions one dedicated long-lived PKCS12 signing identity on a
trusted signing host. Keep a secure backup and a separately verified copy of
the public certificate fingerprint. Never use the old release, Preview, debug
or CI key. Losing the key prevents further in-place updates.

On that host, `MYTUBE_PERSONAL_VAULT` names a private directory outside the
checkout. Mount `personal.p12` with alias `mytube-personal`, a protected secret
file `password.txt` for the store and key, and `certificate.sha256` containing
the independently approved SHA-256 fingerprint of the signing certificate.
Use owner-only access. Keep secret values out of commands, logs and uploads.
Install JDK 17 and Android build tools on PATH. With the verified unsigned
build at the path below, sign locally into a new private file.

```bash
scripts/sign-personal.sh app/build/outputs/apk/personal/app-arm64-v8a-personal-unsigned.apk \
  "$HOME/MyTube-Personal-1.apk" FIRST-INSTALL
```

For every update, substitute the previous signed Personal APK path for
`FIRST-INSTALL` and choose a new output name. The script verifies the previous
certificate, package and version before signing. Test the update with data on
a separate device before private delivery. Public release workflows and
`create-release-key.sh` are for the original app only.

### Original MyTube

Pushes to `main` check the release build when the original signing key is
configured. The runner keeps the installers local to the job. Public GitHub
Releases require a separate dispatch of the Release workflow on `main`.

An in-place update requires the original signing key and a higher version code.
For private builds, configure `MYTUBE_KEYSTORE` and `MYTUBE_KEYSTORE_PASSWORD`
in the trusted build environment and pass `-PreleaseNumber=<next code>` to
`:app:assembleRelease`. Verify the package and signing certificate against the
installed release before distribution. An unsigned build cannot update the app.

The workflow uses `RELEASE_KEYSTORE` and `RELEASE_KEYSTORE_PASSWORD`. Restore an
existing key from its original secure backup. The initial setup script can
create a different key and dispatch a public release. Avoid it for updates.

Debug builds install as a separate app called MyTube dev.

### Build and test the app

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebugAndroidTest

# Gradle selects the APK matching the connected device ABI.
./gradlew :app:installDebug
```

With an emulator or device running:

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:connectedDebugAndroidTest
```

Exercise the share-target flow from ADB:

```bash
adb shell am start \
  -a android.intent.action.SEND \
  -t text/plain \
  --es android.intent.extra.TEXT "https://youtu.be/aqz-KE-bpKQ" \
  -n com.mytube.android.dev/com.mytube.android.MainActivity
```

The debug build is code- and resource-shrunk while remaining debuggable. It
generates one APK per supported ABI instead of duplicating native binaries in
a universal APK:

- `app-arm64-v8a-debug.apk` for physical ARM64 devices
- `app-x86_64-debug.apk` for x86_64 emulators

Both artifacts are written to `app/build/outputs/apk/debug/`. Embedded Python
and ffmpeg remain the dominant size cost because they are required for the
on-device downloader.

### Run the Phase 0 spike

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :spike:assembleDebug
adb install -r spike/build/outputs/apk/debug/spike-debug.apk

# manual: open "MyTube Spike", paste URL, Download
# scripted:
adb shell am start -n com.mytube.spike/.MainActivity --es url "https://www.youtube.com/watch?v=aqz-KE-bpKQ" --ez autodl true
adb logcat -s SPIKE
```

Downloads land in `/sdcard/Android/data/com.mytube.spike/files/downloads/`.
