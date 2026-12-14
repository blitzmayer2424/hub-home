# Hub Home

An ultralight dashboard app for Android car head units. Free, no ads, no tracking, no accounts.

Built for and tested on an **ATOTO A6 (A6Y2710S, MediaTek MT8127, Android 6.0)**. The whole app is about **115 KB**.

## Features

- Clean dark home screen inspired by One UI 7: big clock, rounded app tiles, and a "Now Bar" with media controls
- **Your apps, your order:** show up to 10 apps on the home screen
- **Backgrounds:** your own wallpaper, built-in presets, solid dark, or an animated Matrix rain (adjustable frame rate and fall speed)
- **Accent colors** for highlights and controls
- **Quick controls:** brightness slider and Media / Radio / AUX source switch (on supported ATOTO units)
- **Park-and-chill mode:** tap the moon for a big clock over your background, and tap anywhere to go back
- **Now playing** from any media app that supports Android media sessions

## Updates

Updates are **manual only**. Hub Home never checks in the background. Go to **Settings → Updates → Check for updates**.

- Every update is **signed by the developer's key**, and the app refuses anything that isn't. Tampered files, fake updates, downgrades and corrupted downloads are rejected.
- Interrupted downloads **resume** where they left off.
- **UI-only updates** (about 30 KB) apply instantly with no reinstall. If a new UI fails to start, Hub Home **rolls back by itself** to the built-in one.
- Updates come only from this GitHub repository.

## Install

1. Download `HubHome-*.apk` from the [latest release](https://github.com/blitzmayer2424/hub-home/releases/latest).
2. Open it on the head unit with a file manager and allow installing it.
3. Open **Hub Home** from your app list. It runs as a normal app, not a replacement launcher, so your stock home screen stays untouched.

**Compatibility notes**
- The APK is signed with the public AOSP platform test key that many Chinese-made head units (ATOTO and similar) use. On those units, updates install silently. On other devices, Hub Home still runs and updates still work, but Android will ask you to confirm each update.
- Radio and source controls use ATOTO's built-in system service and won't do anything on other brands.

## Requests and bugs

Got an idea or found a problem? Open an [issue](https://github.com/blitzmayer2424/hub-home/issues). Feature requests are welcome.

## Building (for the curious)

Hub Home is a small native Android shell (Java) around a WebView UI (`src/assets/index.html`). It's built without Gradle, using the Android SDK build tools directly.

- `build.ps1` compiles, packages and signs the APK.
- `publish.ps1` builds a signed update. Only the developer's private update key, which is not in this repo, can sign updates the app will accept.
- `OtaServe.java` is a tiny local test server used for update testing.

## License

Copyright © 2026 blitzmayer2424. Licensed under **[CC BY-NC-ND 4.0](https://creativecommons.org/licenses/by-nc-nd/4.0/)**. See [LICENSE](LICENSE).

In plain words:
- ✅ **Free** to download and use.
- ✅ You may **tinker with your own copy** for personal use.
- ✅ You may send the **original, unmodified** app to friends, as long as it stays credited (the "Made by blitzmayer2424" line in Settings) and you don't charge for it.
- ❌ **No commercial use.** Don't sell it, bundle it into paid products, or make money from it.
- ❌ **No modified or derived versions** may be shared or published, and nothing may be built on it and released.
- ❌ **Don't claim it as yours.** Credit "Hub Home by blitzmayer2424".

The bundled **Inter** font files (`src/assets/inter-*.woff2`) are by Rasmus Andersson and are licensed separately under the [SIL Open Font License 1.1](https://openfontlicense.org/). That license is not affected by the one above.
