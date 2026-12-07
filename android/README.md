# Android scanner

The Android app opens the desktop receiver's existing HTTPS scanner QR through a verified Android App Link. If the app is not installed (or the link is not verified), the same URL continues to open the web scanner. The installed app uses JourneyApps ZXing's native camera preview and decoder with continuous autofocus, torch control, and a native Iroh endpoint (mDNS for LAN discovery, with N0 relays as fallback). The Android scanning screen does not use a WebView; if Iroh startup fails, the native scanner reports the error rather than falling back to WASM. Scanner history and local-mode format, prefix, transformation, exclusion-regex, and deduplication settings are stored natively on the device. The Android interface uses Material 3 dark styling; long-press a history row to remove an individual scan without a delete button on every row.

## Languages

The Android interface has English (default) and French Android string resources. Android 13 and later can select the app language from the system's per-app language settings; on earlier versions the app follows the device language. Add translations as resource files (for example, `values-es/strings.xml`) rather than selecting a language in Java code.

## Local build (NixOS)

All build commands, including Rust cross-compilation and Gradle, must run in the provided Nix shell:

```sh
nix-shell android/shell.nix --run "./android/build.sh assembleDebug"
```

The first build installs Rust 1.95.0 and its `aarch64-linux-android` target with Rustup. Nix supplies Java 17, Gradle, Android API/build tools, NDK 29, adb, and cargo-ndk. Accept the Android SDK license when prompted if your Nix configuration requires it.

The debug APK is written to:

```text
android/app/build/outputs/apk/debug/app-debug.apk
```

Install on a connected device with:

```sh
nix-shell android/shell.nix --run "adb install -r android/app/build/outputs/apk/debug/app-debug.apk"
```

Debug builds use application ID `com.filirom1.barcodekeyboard.debug`; release builds use `com.filirom1.barcodekeyboard`. Android `versionName` and `versionCode` are derived from the package version in `Cargo.toml`; increment that version for every app update.

For testing an App Link with the unverified debug package, grant the domain explicitly on the device:

```sh
adb shell pm set-app-links --package com.filirom1.barcodekeyboard.debug 0 all
```

## Android diagnostics

Debug builds log QR-scan transitions, camera permission decisions, native autofocus configuration, and Iroh tracing under the `BarcodeKeyboard` tag. Native and Java diagnostic logs are disabled in release builds and avoid printing QR contents or endpoint IDs. To capture a full log for a reproduction, start this before opening the app, reproduce the problem, then stop with Ctrl-C:

```sh
nix-shell android/shell.nix --run "adb logcat -c && adb logcat -v threadtime" > barcode-keyboard-logcat.txt
```

Please review/redact the captured log before sharing it; Android system logs can contain unrelated personal data.

## Persistent release signing

Obtainium updates require every APK to use the same signing certificate. Create one long-lived keystore in a private location, keep a separate offline backup, and never commit or regenerate it. For example, inside the Nix shell:

```sh
umask 077
mkdir -p "$HOME/.local/share/barcode-keyboard"
keytool -genkeypair -keystore "$HOME/.local/share/barcode-keyboard/release.jks" \
  -alias barcode-keyboard -keyalg RSA -keysize 4096 -validity 10000
```

Set these variables in the build shell (do not put their values in Git):

```sh
export ANDROID_KEYSTORE_FILE="$HOME/.local/share/barcode-keyboard/release.jks"
export ANDROID_KEYSTORE_PASSWORD='…'
export ANDROID_KEY_ALIAS='barcode-keyboard'
export ANDROID_KEY_PASSWORD='…'
./android/build.sh assembleRelease
```

Any Gradle task graph that packages a release APK or bundle fails closed unless all four values are present (including aggregate tasks such as `assemble` and `build`). The release APK is at `android/app/build/outputs/apk/release/app-release.apk`.

### Configure GitHub Actions signing

Authenticate `gh` for this repository, then run the interactive setup script inside the Nix shell:

```sh
gh auth login
nix-shell android/shell.nix --run "./android/setup-github-secrets.sh"
```

The script asks for the existing local keystore path, alias, and passwords; it validates the keystore and private-key password locally, then stores these repository Actions secrets using `gh secret set`: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`. It does not create a keystore, print passwords, or add them to Git. The base64 keystore must fit GitHub's 48 KiB secret limit.

On a `v*` tag, `.github/workflows/release.yml` restores the keystore to the runner's temporary directory, builds the signed APK inside `nix-shell android/shell.nix`, and attaches `barcode-keyboard-android.apk` to the GitHub release. You can also manually dispatch **Build & Release** on a branch to build and inspect the artifacts without publishing a release. The signing key must remain the same for all app updates.

Before distributing a release, publish the release package ID and SHA-256 signing-certificate fingerprint in the account site's `.well-known/assetlinks.json`. The current file is deliberately a placeholder until the persistent release key exists. Obtainium should be configured to track the APK asset from a new authorized GitHub release; do not overwrite the existing `v0.6.0` release.

To display the certificate fingerprint:

```sh
keytool -list -v -keystore "$ANDROID_KEYSTORE_FILE" -alias "$ANDROID_KEY_ALIAS"
```

The GitHub Actions secrets are not set automatically; run the setup script above once after creating or selecting the persistent release keystore.
