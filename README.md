# Barcode Keyboard

Turn your smartphone into a wireless barcode scanner that types into any PC application — no drivers, no pairing, no server.

Built with [iroh](https://iroh.computer) for direct peer-to-peer connectivity over WebRTC/QUIC. The phone and PC connect directly; scanned barcodes are sent over an encrypted P2P channel and injected as keystrokes on the PC.

## How it works

```
Phone camera  →  scanner.html  ──iroh P2P──►  receiver.html  →  clipboard
                                          └──►  keyboard app   →  keystroke injection
```

1. **PC**: open `receiver.html` in a browser, or launch the native desktop app — you get a QR code
2. **Phone**: scan the QR code to open `scanner.html` — point at any barcode
3. Each scan is sent over iroh and typed into whatever window is focused on the PC

No account, no cloud, no pairing ritual. The QR code encodes the iroh endpoint ID; that's all the phone needs to connect directly.

## Components

| Component | Description |
|-----------|-------------|
| `public/receiver.html` | Browser-based receiver (PC side): shows QR code, lists received barcodes, auto-copies to clipboard |
| `public/scanner.html` | Browser-based scanner (phone side): camera viewfinder with zbar-wasm decoding; picks the largest detected barcode when multiple are in frame; recovers the camera stream automatically after the screen wakes up |
| `src/bin/keyboard.rs` | Native desktop app: types each scan as keystrokes (keyboard wedge) via `xdotool` / PowerShell SendKeys; includes a full Preferences panel |

## Quick start — web version

The web app is automatically deployed to GitHub Pages on every release:
**https://filirom1.github.io/barcode-keyboard/**

1. Open the URL above on your PC — you get a QR code
2. Scan the QR code with your phone
3. Scan product barcodes — they appear on the PC and are copied to clipboard

> Requires a browser with WebRTC support (Chrome, Firefox, Safari 16+). The phone scanner uses `getUserMedia` and `@undecaf/zbar-wasm`; no app install needed.

## Quick start — desktop keyboard app

Download the pre-built binary for your platform from the [Releases](../../releases) page.

**Linux / WSL2:**
```sh
./keyboard --terminal https://filirom1.github.io/barcode-keyboard
```

**Windows:**
```
keyboard.exe --terminal https://filirom1.github.io/barcode-keyboard
```

The app prints a QR code in the terminal. Scan it with your phone, then scan any barcode — it gets typed into whatever window is focused on your PC, followed by Enter.

On WSL2, keystrokes are injected via `powershell.exe SendKeys` (types into focused Windows windows). On native Linux, `xdotool` is used.

> A GUI mode is also available (run without `--terminal`), but requires a working display server.

## Android app

The Android app scans the same desktop QR code and sends barcodes through a native Iroh endpoint. Its scanning screen uses JourneyApps ZXing directly, with native continuous autofocus and torch controls—no WebView camera. It uses mDNS for direct LAN discovery and Iroh relays as fallback. Verified Android App Links open the installed app; without it, the HTTPS URL continues to the browser scanner.

See [`android/README.md`](android/README.md) for local Nix builds, sideloading, persistent release signing, and configuring the GitHub Actions signing secrets. Tagged releases build and attach a signed Android APK after the repository secrets are configured; the persistent signing key is never committed. A release key and its fingerprint must be configured before verifying the App Link association.

## Preferences

The desktop app has a **Preferences** panel (collapsible, below the QR code) for customising scanner behaviour. Settings are persisted to `~/.config/barcode-keyboard/config.json`.

### Barcode formats

Choose which barcode types the phone scanner recognises:

| Format | Default |
|---|---|
| EAN-13 | enabled |
| EAN-8 | enabled |
| UPC-A | enabled |
| Code 39 | enabled |
| Code 128 | enabled |
| UPC-E | disabled |
| QR Code | disabled |
| PDF417 | disabled |
| ITF | disabled |
| Codabar | disabled |
| Code 93 | disabled |
| DataBar | disabled |

When you change the format selection, the QR code regenerates automatically — the phone picks up the new configuration just by rescanning it. A `?formats=` parameter is appended to the scanner URL only when the selection differs from the defaults, keeping the QR code as small as possible.

### Key after scan (suffix)

| Option | Behaviour |
|---|---|
| Enter (default) | Press Return after typing |
| Tab | Press Tab — useful for multi-field forms |
| None | Type the barcode only |

### Deduplication

Controls whether repeated scans of the same barcode are ignored on the PC side (the phone side always applies a 5-second window).

**Timeout** — window during which a duplicate is suppressed:

| Option | Value |
|---|---|
| Disabled | 0 s |
| 2 s | 2 |
| 5 s | 5 |
| 10 s (default) | 10 |
| 30 s | 30 |
| 60 s | 60 |

**Mode** — what counts as a duplicate:

| Option | Behaviour |
|---|---|
| Consecutive (default) | Ignore if same as the immediately previous scan |
| Any | Ignore if the same code was seen at any point in the session |
| Disabled | Accept all scans unconditionally |

### Prefix

Prepend a fixed string before every typed barcode (e.g. `ITEM:`).

### Transform

| Option | Behaviour |
|---|---|
| None (default) | Type as-is |
| Uppercase | Convert to uppercase |
| Lowercase | Convert to lowercase |
| Trim | Strip leading/trailing whitespace |

### Ignore pattern (regex)

Drop barcodes matching a regular expression before they are typed. Leave blank to disable.

### Copy only (no keystroke)

When enabled, the barcode is copied to the clipboard instead of injected as keystrokes — useful when the target application is not focused.

## Building

### Prerequisites

- Rust 1.95.0 (pinned in `rust-toolchain.toml` and used by CI)
- wasm-bindgen-cli 0.2.130 (must match the pinned version):
  ```sh
  cargo install wasm-bindgen-cli --version 0.2.130 --locked
  ```

### WASM (web frontend)

```sh
rustup target add wasm32-unknown-unknown
cargo build --target wasm32-unknown-unknown --release
wasm-bindgen ./target/wasm32-unknown-unknown/release/barcode_keyboard.wasm \
  --out-dir=public/wasm --weak-refs --target=web
# Optional: optimise size
wasm-opt --enable-nontrapping-float-to-int --enable-bulk-memory \
  -Os -o public/wasm/barcode_keyboard_bg.wasm public/wasm/barcode_keyboard_bg.wasm
```

> **NixOS only**: the nix-wrapped clang adds `-fzero-call-used-regs=used-gpr`, which `ring` does not support for WASM. Put unwrapped clang first in the shell's `PATH`:
> ```sh
> nix-shell -p cargo rustc llvmPackages.clang-unwrapped llvmPackages.llvm llvmPackages.lld binaryen --run '
>   export CC_wasm32_unknown_unknown=clang
>   export AR_wasm32_unknown_unknown=llvm-ar
>   cargo build --target=wasm32-unknown-unknown --release
>   ...
> '
> ```
> See `CLAUDE.md` for the exact command.

Sanity check — must print `0`:
```sh
grep -c 'from "env"' public/wasm/barcode_keyboard.js
```

### Desktop app — Linux / NixOS (static musl binary)

The release Linux binary is built for `x86_64-unknown-linux-musl` and statically links its C runtime, so it does not depend on glibc or the host ELF loader. On NixOS, build it with the musl cross-compiler:

```sh
nix-shell -p rustup pkgsStatic.stdenv.cc binutils file --run '
  rustup target add x86_64-unknown-linux-musl
  export CC_x86_64_unknown_linux_musl=x86_64-unknown-linux-musl-cc
  export AR_x86_64_unknown_linux_musl=x86_64-unknown-linux-musl-ar
  export CARGO_TARGET_X86_64_UNKNOWN_LINUX_MUSL_LINKER=x86_64-unknown-linux-musl-cc
  cargo build --locked --features keyboard --bin keyboard --release --target x86_64-unknown-linux-musl
  file target/x86_64-unknown-linux-musl/release/keyboard
  readelf -l target/x86_64-unknown-linux-musl/release/keyboard
  readelf -d target/x86_64-unknown-linux-musl/release/keyboard
'
```

The GUI still needs a running display server and graphics/input drivers; those are loaded at runtime by the GUI backend and are not part of the static ELF. The release build verifies that the binary has no ELF interpreter or direct shared-library dependencies.

### Desktop app — Windows

```sh
cargo build --features keyboard --bin keyboard --release
```

No extra dependencies needed on Windows; enigo uses the Win32 API directly.

### Dev server

```sh
npx http-server --cors -a localhost public/
# or with nix:
nix-shell -p nodePackages.http-server --run "http-server --cors -a localhost public/"
```

## Architecture

```
src/node.rs     platform-agnostic protocol (EchoNode, Echo handler, event types)
src/wasm.rs     WASM wrapper (type conversions, JS ReadableStream bridge)
src/bin/
  keyboard.rs   desktop app (egui GUI + terminal mode)
  cli.rs        debug CLI (accept/connect)
public/
  receiver.html PC-side browser app
  scanner.html  phone-side browser app
  wasm/         generated — do not edit
```

The iroh protocol uses ALPN `b"iroh/example-browser-echo/0"`. Both sides speak the same protocol: connect → send barcode bytes → receive echo → done.

## Built with

- [iroh](https://iroh.computer) — direct peer-to-peer connectivity over QUIC/WebRTC; no server needed
- [zbar-wasm](https://github.com/undecaf/zbar-wasm) — barcode decoding in the browser via WebAssembly (vendored 0.11.0 under LGPL-2.1-or-later; see `public/vendor/zbar-wasm/NOTICE.md`)
- [egui / eframe](https://github.com/emilk/egui) — immediate-mode GUI for the native desktop app

## License

Project code is MIT. The vendored ZBar decoder is separately licensed under LGPL-2.1-or-later; its license and source references are included in `public/vendor/zbar-wasm/`.
