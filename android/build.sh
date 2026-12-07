#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_DIR="$ROOT_DIR/android"
TOOLCHAIN="$(sed -n 's/^channel = "\(.*\)"$/\1/p' "$ROOT_DIR/rust-toolchain.toml")"
if [[ -z "$TOOLCHAIN" ]]; then
  echo "Could not read the Rust toolchain channel from rust-toolchain.toml" >&2
  exit 1
fi
cd "$ROOT_DIR"

if [[ $# -eq 0 ]]; then
  set -- assembleDebug
fi

if ! command -v rustup >/dev/null 2>&1; then
  echo "rustup is required inside android/shell.nix to install the Android Rust target." >&2
  exit 1
fi
if ! command -v gradle >/dev/null 2>&1; then
  echo "Run this script inside nix-shell android/shell.nix (Gradle is provided by Nix)." >&2
  exit 1
fi

# Android's standard library is installed in the configured Rustup home;
# Java, Gradle, Android SDK/NDK and cargo-ndk are provided by Nix.
rustup toolchain install "$TOOLCHAIN" --profile minimal --component rustfmt --target aarch64-linux-android
rustup target add aarch64-linux-android --toolchain "$TOOLCHAIN"
RUST_HOST="$(rustup run "$TOOLCHAIN" rustc -vV | sed -n 's/^host: //p')"
TOOLCHAIN_BIN="$RUSTUP_HOME/toolchains/${TOOLCHAIN}-${RUST_HOST}/bin"
if [[ ! -x "$TOOLCHAIN_BIN/cargo" ]]; then
  echo "Rustup toolchain cargo not found at $TOOLCHAIN_BIN" >&2
  exit 1
fi
export RUSTUP_TOOLCHAIN="$TOOLCHAIN"
export PATH="$TOOLCHAIN_BIN:$PATH"

# Some managed networks expose their additional CA as a single PEM file. Add
# that CA to a temporary copy of the JDK truststore for Gradle in this shell.
if [[ -n "${SSL_CERT_FILE:-}" && -f "$SSL_CERT_FILE" ]]; then
  cert_count="$(grep -c -- '-----BEGIN CERTIFICATE-----' "$SSL_CERT_FILE" || true)"
  if [[ "$cert_count" == "1" ]]; then
    JDK_CACERTS="$JAVA_HOME/lib/security/cacerts"
    [[ -f "$JDK_CACERTS" ]] || JDK_CACERTS="$JAVA_HOME/lib/openjdk/lib/security/cacerts"
    TRUSTSTORE="$GRADLE_USER_HOME/android-cacerts"
    cp "$JDK_CACERTS" "$TRUSTSTORE"
    chmod u+w "$TRUSTSTORE"
    "$JAVA_HOME/bin/keytool" -importcert -noprompt -alias build-environment-ca \
      -file "$SSL_CERT_FILE" -keystore "$TRUSTSTORE" -storepass changeit >/dev/null
    export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djavax.net.ssl.trustStore=$TRUSTSTORE -Djavax.net.ssl.trustStorePassword=changeit"
  fi
fi

AAPT2="$ANDROID_HOME/build-tools/35.0.0/aapt2"
if [[ ! -x "$AAPT2" ]]; then
  echo "Nix Android build-tools AAPT2 not found at $AAPT2" >&2
  exit 1
fi

exec gradle --project-dir "$ANDROID_DIR" \
  "-Pandroid.aapt2FromMavenOverride=$AAPT2" "$@"
