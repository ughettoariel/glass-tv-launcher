# Project

Checks: ./scripts/verify.sh
Fast checks: ./scripts/verify.sh
UI checks: none
UI paths: res/, src/
Sensitive paths: AndroidManifest.xml, scripts/
Tickets: github
Run: local Android TV over LAN adb
Route: local
Default delivery: full-stop

## Known behaviors

- Pure Java Android TV launcher with zero third-party dependencies.
- `scripts/verify.sh` relies on macOS Android SDK, Apple `swift`, and LAN `adb` to a physical TV, so this repo always routes to `route:local`.
