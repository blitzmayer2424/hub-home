# Hub Home

An ultralight dashboard app for Android car head units. Free, no ads, no tracking, no accounts.

Built for and tested on an **ATOTO A6 (A6Y2710S, MediaTek MT8127, Android 6.0)**. The whole app is about **170 KB**.

## Features

### Home screen

- Clean dark home screen inspired by One UI 7: big clock, rounded app tiles, and a "Now Bar" with media controls
- **Your apps, your order:** up to 3 pages of 10 apps. Swipe between pages, long-press a tile for App info
- **Quick controls:** a full-width brightness slider and a Wi-Fi status button (hold it to open Wi-Fi settings)
- **Park-and-chill mode:** tap the moon for a big clock over your background, and tap anywhere to go back

### Looks and layout

- **Backgrounds:** your own picture (up to 25 MB), solid dark, or an animated Matrix rain (adjustable frame rate and fall speed)
- **Accent colors** for highlights and controls
- **Even bottom bar**: song, music controls and brightness each take a third; Theme can swap the song and brightness sides; the cover art always sits on the outer edge
- **Layout tab**: sizes for the corner buttons, music buttons (bigger = spread further apart), now playing, brightness slider and clock, a master size switch that sizes them all together, an optional bar height limit (past it, things spread sideways instead of making the bar taller), a launcher-wide **text size** (80 to 150%, everything but the clock digits), and **settings tabs across the top or as a list on the left**

### Music

- **Now playing** with album cover, play/pause and skip, from any media app that supports Android media sessions (updates the moment the song changes)
- **Long song titles scroll:** titles and artists too long for the bar go round instead of being cut off. In the **Sound tab**, pick **No scrolling** (ends in "..."), **Scroll and pause** (default: both lines go round once, wait for each other, pause, then go again) or **Infinite scroll**, one of four **scroll speeds**, and a 30 or 60 **scroll frame rate**. Text that fits never moves
- **DJ Cat (secret Easter egg):** go to Dev, tap **Build info 10 times** fast, and switch on DJ cat. A little pixel cat moves into a free spot on your first home page and spins records: he dozes with z's when nothing plays, and **bops along to your music** when it does. Pick **Tempo** (a steady nod locked to the song's bpm; fast songs get a chill half-time nod) or **Hits** (he dips on each kick and snare as it lands); loud hits get a bigger dip and the deck lights blink on the beat
  - To hear the beat, the first time he bops Android asks to allow **audio access** (Android's rule for any music visualizer). He only reads how loud the bass is, about 20 times a second, and only while he's on screen and music is playing. **Nothing is recorded, saved or sent anywhere.** Deny it and he just nods at a slow steady pace

### Car

- **Car tab:** startup volume every time the car turns on, night dimming on a schedule (Hub Home keeps the screen at your level even when the radio's own brightness code tries to change it on start-up), a "Cruisin' for" drive timer, and hold the clock 3 seconds to open Android Auto
- **Side-button recovery (new in 2.34, ATOTO):** if the radio's own control service doesn't start, the side buttons can stay dead. When Hub Home is your home screen and in front, it starts that service once, and leaves it alone if it's already running. The screen may briefly jump back to Hub when this happens. Tested on an emulator with a stand-in service, not yet confirmed on a real radio, and not a fix for sound problems
- **AA goodbye at ignition off (new in 2.34, experimental, off by default):** asks [Headunit Revived](https://github.com/andreknieriem/open-headunit) (now called Open Headunit) to end Android Auto cleanly when the car turns off. The switch is in the Car tab and only shows if Headunit Revived is installed

### Keyboard

- **Hub Keyboard:** an optional tiny on-screen keyboard (about 6 MB of memory, no Google services needed) with big car-friendly keys in your accent color. Every symbol is one or two taps away for Wi-Fi passwords, number fields open on the digits, and Enter says Go / Search / Next / Done. Switch it on in Android Settings → Language & input. Once chosen, Hub keeps it selected after updates and restarts, but never overrides you if you pick another keyboard

### Dev tab and extras

- **Dev tab** for the curious: launch and update timings, memory, uptime and chip temperature
- **Native rain (Dev tab, test switch, off by default):** draws the Matrix rain with the radio's graphics chip instead of inside the page. Same look at about a quarter of the CPU on our test radio. If it ever fails while starting, Hub Home turns it back off by itself
- **Background extras (Dev tab):** one-tap switches to turn off apps a car radio doesn't need: ATOTO's firmware updater (ADUPS), Google Partner Setup, Gboard, Gmail, Play Store, and one "Google services" switch for Play services and its framework. Uses Android's own Disable: nothing is deleted, and the same switch turns it back on. Android System WebView can't be switched off (Hub Home runs on it). Turn Google services off while parked and check Android Auto still connects

## Updates

Updates are **manual only**. Hub Home never checks in the background. Go to **Settings → Updates → Check for updates**.

- Every update is **signed by the developer's key**, and the app refuses anything that isn't. Tampered files, fake updates, downgrades and corrupted downloads are rejected.
- Interrupted downloads **resume** where they left off.
- **UI-only updates** (about 90 KB) apply instantly with no reinstall. If a new UI fails to start, Hub Home **rolls back by itself** to the built-in one.
- Updates come only from this GitHub repository.

## Install

1. Download `HubHome-*.apk` from the [latest release](https://github.com/blitzmayer2424/hub-home/releases/latest).
2. Open it on the head unit with a file manager and allow installing it.
3. Open **Hub Home** from your app list. You can use it as a normal app, or press Home and pick **Hub Home → Always** to make it your home screen. The stock launcher stays installed, so you can switch back anytime (Android Settings → Apps → Hub Home → Clear defaults).
4. In Hub Home, go to **Settings → Updates → Check for updates** once. Small UI-only updates aren't inside the APK, so this gets you the newest screen.

**Compatibility notes**
- The APK is signed with the public AOSP platform test key that many Chinese-made head units (ATOTO and similar) use. On those units, updates install silently. On other devices, Hub Home still runs and updates still work, but Android will ask you to confirm each update, and Hub can't re-select Hub Keyboard by itself (you may need to pick it again after an update).
- Side-button recovery relies on ATOTO's own service. On radios without it, Hub Home does nothing.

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
