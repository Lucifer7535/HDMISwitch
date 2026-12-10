# HDMISwitch

An Android TV / Google TV app that automatically switches the TV to a chosen HDMI
input on boot — including a cold start after a power cut — or on demand.

![banner](app/src/main/res/drawable-nodpi/tv_banner.png)

---

## Screenshots

| Home — pick the input | Settings |
|---|---|
| <img src="assets/home_brand.png" width="640" alt="Home screen with HDMI 1, HDMI 2 and HDMI 3 port cards; HDMI 1 is selected"> | <img src="assets/settings_brand.png" width="640" alt="Settings screen with auto-switch, launch on boot and startup delay options"> |

The home screen lists every HDMI input the device exposes. Left/right selects a
port, centre saves it as the boot target, and **Switch now** runs the strategy
chain immediately. Settings holds the boot behaviour, the 0–30 s startup delay,
the accessibility helper and diagnostics.

---

## What it does

### Features

Automatically switches the HDMI input to your selected port.

- **Auto-start on boot** — Launches itself when the device boots.
- **Countdown display** — Shows a countdown as a notification and as a full-screen "Switching to HDMI 1" screen during the startup delay.
- **Adjustable delay** — Set a startup delay from 0 to 30 seconds.
- **Automatic retries** — Retries up to 5 times if the TV is slow to finish booting.
- **Optional launch on boot** — Can launch on boot, with a notification as a fallback.
- **Remote-friendly** — Works on TV-style launchers and navigates entirely with a remote's direction pad.
- **HDMI port tiles** — Displays HDMI port tiles you can select and configure.

## Project structure

```
app/src/main/
├── AndroidManifest.xml
├── java/dev/dedsec/autohdmi/
│   ├── AutoHdmiApp.kt                 notification channels, prefs migration
│   ├── data/
│   │   ├── HdmiPort.kt                HDMI 1–8, keycodes 243–246
│   │   ├── PortChoice.kt              a detected port + its TvInput id
│   │   └── SettingsRepository.kt      direct-boot SharedPreferences, dedupe, log
│   ├── switch/
│   │   ├── HdmiSwitcher.kt            the abstraction layer
│   │   ├── SwitchModels.kt            SwitchTarget / SwitchOutcome / HdmiInputRef
│   │   ├── CapabilityProbe.kt         what does this device support?
│   │   ├── SwitchEngine.kt            ordered strategy chain
│   │   ├── TargetResolver.kt          persisted input id → live input
│   │   ├── PortMatch.kt               port/label/id matching
│   │   ├── OemProfiles.kt             verified OEM table + custom action
│   │   ├── RootKeyInjector.kt         `su -c input keyevent`
│   │   └── strategy/                  MediaRouter, TvInput, OEM, CEC, key
│   ├── boot/
│   │   ├── BootReceiver.kt
│   │   └── LaunchOnBootHelper.kt
│   ├── service/
│   │   ├── SwitchRetryService.kt      delay + retries, foreground service
│   │   └── HdmiAccessibilityService.kt
│   ├── ui/
│   │   ├── MainActivity.kt            port tiles, status, switch-now
│   │   ├── PortCardAdapter.kt         large D-pad focusable port cards
│   │   ├── SettingsActivity.kt        hamburger menu screen
│   │   ├── InputOverlayActivity.kt    fullscreen TvView
│   │   ├── CountdownActivity.kt       on-screen countdown before the switch
│   │   └── AccessibilityGuideActivity.kt
│   └── util/                          logging, process timeout helper
└── res/
    ├── layout/activity_main.xml, activity_settings.xml, activity_guide.xml, activity_countdown.xml, item_port.xml
    ├── values/strings.xml, colors.xml, themes.xml
    ├── xml/accessibility_service_config.xml
    └── drawable-nodpi/tv_banner.png, mipmap-*/ic_launcher.png

app/src/debug/                          debug-only broadcast trigger
```

---

## Build

Requirements: JDK 17, Android SDK platform 35, build-tools 35.0.0.

```bash
# 1. Point Gradle at your SDK
echo "sdk.dir=/path/to/Android/sdk" > local.properties

# 2. Build
./gradlew assembleDebug

# 3. Install
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is signed with the standard debug key, so it installs anywhere.
For a release build use `./gradlew assembleRelease` and sign the unsigned APK with
your own keystore.

Prebuilt APKs are attached to every [GitHub release](../../releases). Pushing a
`v*` tag triggers `.github/workflows/release.yml`, which builds the APK and
publishes it on the release. Configure the optional repository secrets
`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and
`RELEASE_KEY_PASSWORD` to produce a signed release APK; without them the workflow
attaches a debug-signed build.

### Versions

| Component | Version |
|---|---|
| minSdk / targetSdk / compileSdk | 23 / 35 / 35 |
| AGP / Gradle / Kotlin | 8.7.3 / 8.9 / 2.0.21 |
| UI | Leanback + AppCompat (custom D-pad rows, no Preference widgets) |

---

## Testing

```bash
# Install
adb install -r app/build/outputs/apk/debug/app-debug.apk

# What does this device expose?
adb shell dumpsys tv_input | head -40

# Trigger a switch immediately, bypassing the delay (debug builds only)
adb shell am broadcast -a dev.dedsec.autohdmi.DEBUG_SWITCH \
    -n dev.dedsec.autohdmi/.debug.DebugSwitchReceiver --ei port 2

# Same, but honour the configured delay so the countdown runs
adb shell am broadcast -a dev.dedsec.autohdmi.DEBUG_SWITCH \
    -n dev.dedsec.autohdmi/.debug.DebugSwitchReceiver --ei port 2 --ez honor_delay true

# Watch the engine
adb logcat -s AutoHdmi

# Inspect persisted settings (device-protected storage)
adb shell run-as dev.dedsec.autohdmi \
    cat /data/user_de/0/dev.dedsec.autohdmi/shared_prefs/autohdmi_settings.xml

# Verify power-cut recovery end to end
adb reboot
```
---

## License

MIT — see [LICENSE](LICENSE).

```
MIT License

Copyright (c) 2026 Lucifer7535

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

OEM broadcast actions were observed during development; they may change with
firmware updates.
