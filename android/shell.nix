{ pkgs ? import <nixpkgs> {
    config = {
      allowUnfree = true;
      android_sdk.accept_license = true;
    };
  }
}:
let
  androidPackages = pkgs.androidenv.composeAndroidPackages {
    platformVersions = [ "35" ];
    buildToolsVersions = [ "35.0.0" ];
    includeEmulator = false;
    includeSources = false;
    includeNDK = true;
    includeSystemImages = false;
  };
  androidSdk = androidPackages.androidsdk;
  projectRoot = toString ../.;
in
pkgs.mkShell {
  packages = with pkgs; [
    androidSdk
    android-tools
    cargo-ndk
    gradle
    jdk17
    rustup
  ];

  JAVA_HOME = "${pkgs.jdk17}";
  ANDROID_HOME = "${androidSdk}/libexec/android-sdk";
  ANDROID_SDK_ROOT = "${androidSdk}/libexec/android-sdk";
  ANDROID_USER_HOME = "${projectRoot}/.android-user-home";
  ANDROID_NDK_HOME = "${builtins.head androidPackages.ndk-bundles}/libexec/android-sdk/ndk-bundle";
  CARGO_HOME = "${projectRoot}/.android-cargo";
  RUSTUP_HOME = "${projectRoot}/.android-rustup";
  GRADLE_USER_HOME = "${projectRoot}/.gradle-home";

  shellHook = ''
    mkdir -p "$CARGO_HOME" "$RUSTUP_HOME" "$GRADLE_USER_HOME" "$ANDROID_USER_HOME"
    export PATH="$CARGO_HOME/bin:$HOME/.cargo/bin:$PATH"
    echo "Android SDK: $ANDROID_SDK_ROOT"
    echo "Android NDK: $ANDROID_NDK_HOME"
    echo "Java: $JAVA_HOME"
  '';
}
