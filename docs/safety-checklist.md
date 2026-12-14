# TV safety checklist

Glass TV Launcher is designed so it cannot brick or lock out an Android TV:

1. **User-space only.** No root, no system partition writes, and no modification of TV firmware or HDMI drivers.
2. **Minimal permissions.** Requests only `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, and `READ_EPG_DATA`. No microphone, camera, contacts, location, or storage permissions.
3. **Backup launcher preserved.** `scripts/install-tv.sh` never uninstalls Projectivy Launcher or Android TV Settings.
4. **Two-stage activation.** `scripts/install-tv.sh` installs and smoke-tests `MainActivity` via `am start -W` before optionally setting it as default Home.
5. **Defensive runtime guards.** Watch Next queries, banner loading, HDMI intents, QR rendering, and the LAN HTTP server all run inside isolated exception guards so a failing provider cannot crash the Home screen.
6. **LAN token auth.** All mutating HTTP endpoints require the `X-Glass-Token` embedded in the TV's QR code, and deep links are restricted to `https://`, `http://`, and `nflx://`.
