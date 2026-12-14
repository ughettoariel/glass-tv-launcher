# Glass TV Launcher

Minimal native Android TV launcher inspired by tvOS 26 Liquid Glass, built in pure Java with zero third-party dependencies for low-RAM 32-bit ARMv7 TVs.

## What it does

- **Vertical Apple TV layout.** Top glass capsule bar with clock, HDMI inputs, phone QR, and Android TV Settings. Native Android TV Watch Next row at the top that hides itself when empty. Vertical 4-column grid of large 16:9 app cards below.
- **No configuration maze.** Long-press OK on any app card to pin it at the top or hide it. System and TCL clutter packages are hidden by default.
- **Zero-app phone companion over LAN.** Built-in local HTTP server on port `8765` protected by a per-TV token embedded in a dynamically generated QR code. Open it in Safari on iPhone or Chrome on Android to launch apps, dictate voice commands, search movies and series by installed Argentina providers via TMDB or Streaming Availability API, and send login text to the TV.
- **Low memory footprint.** Compiles to a small native APK with no WebView, no Flutter, and no background telemetry.

## Build and verify locally

```bash
./scripts/verify.sh
```

This builds and signs `dist/glass-tv-launcher.apk`, runs unit and live HTTP server integration tests, validates the pure-Java QR code with macOS CoreImage `CIDetector`, and audits the APK manifest and permissions.

## Safe installation on the TV

Install and launch Glass TV first without changing the default Home activity:

```bash
./scripts/install-tv.sh 192.168.68.102:5555
```

Once verified on screen, set it as default Home while keeping Projectivy installed as a fallback:

```bash
./scripts/install-tv.sh 192.168.68.102:5555 --set-default
```

To enable sending login text directly from Safari without installing Google TV on iPhone, switch the TV keyboard to Glass TV IME when needed:

```bash
adb -s 192.168.68.102:5555 shell ime set com.glasstv.launcher/.RemoteKeyboardService
```

## Instant rollback

Switch back to Projectivy or stock Android TV Home at any time:

```bash
./scripts/rollback-tv.sh 192.168.68.102:5555 --uninstall
```
