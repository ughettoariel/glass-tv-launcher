# Glass TV Launcher

Minimal native Android TV launcher inspired by tvOS 26 Liquid Glass, built in pure Java with zero third-party dependencies, zero network permissions, and zero background services for low-RAM 32-bit ARMv7 TVs.

## What it does

- **Vertical Apple TV layout.** Top glass capsule bar with clock, HDMI inputs, Google TV Control QR modal (iOS and Android), and Android TV Settings. Native Android TV Watch Next row at the top that hides itself when empty. Vertical 4-column grid of large 16:9 app cards with each app's official banner, icon, and label underneath.
- **Focus-reactive ambient glow.** Zero-bitmap GPU radial glow that cross-fades smoothly in 360 ms to match the focused app's brand color and stays at 0% CPU when idle.
- **No configuration maze.** Long-press OK on any app card to pin it at the top or hide it. System and TCL clutter packages are hidden by default.
- **Built-in Google TV QR codes.** Pressing `Control QR` displays verified QR codes for the official Google TV app on iPhone (App Store) and Android (Google Play) for full remote control and password autofill across every streaming app.

## Build and verify locally

```bash
./scripts/verify.sh
```

## Safe installation on the TV

```bash
./scripts/install-tv.sh 192.168.68.102:5555 --set-default
```

## Instant rollback

```bash
./scripts/rollback-tv.sh 192.168.68.102:5555 --uninstall
```
