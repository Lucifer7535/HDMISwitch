# HDMISwitch

An Android TV / Google TV app that automatically switches the TV to a chosen HDMI
input on boot — including a cold start after a power cut — or on demand.

The app is built around a **pluggable switching engine**: it probes what the device
actually supports and walks a chain of strategies until one succeeds, then tells you
plainly which one worked.

```
MediaRouter  →  TvInputManager (TvView passthrough)  →  OEM broadcast  →  HDMI-CEC  →  key injection
```

![banner](app/src/main/res/drawable-nodpi/tv_banner.png)

---

## What it does

| Feature | Where |
|---|---|
| Boot receiver for `BOOT_COMPLETED` + `LOCKED_BOOT_COMPLETED` + `USER_UNLOCKED` | `boot/BootReceiver.kt` |
| Countdown notification *and* fullscreen “Switching to HDMI 1” countdown during the boot delay | `service/SwitchRetryService.kt`, `ui/CountdownActivity.kt` |
| Settings stored in **device-protected storage**, so pre-boot reads work | `data/SettingsRepository.kt` |
| Configurable startup delay, 0–30 s | Settings screen / `SwitchRetryService` |
| Retry (up to 5 attempts) while a slow TV finishes booting | `service/SwitchRetryService.kt` |
| Optional launch-on-boot, with notification fallback | `boot/LaunchOnBootHelper.kt` |
| Leanback launcher entry (D-pad only, no touch required) | `ui/MainActivity.kt` |
| Dynamic HDMI port tiles with focus highlight + “✓ Selected” badge | `ui/MainActivity.kt`, `ui/PortCardAdapter.kt` |
| Empty state: “No HDMI ports to configure on device” | `res/layout/activity_main.xml` |
| Hamburger → settings screen (toggles, delay, accessibility, About) | `ui/SettingsActivity.kt` |
| Capability probe + "unsupported" warning | `switch/CapabilityProbe.kt` |
| "Switch now" with per-strategy result and attempt log | Home screen footer |
| Accessibility helper for OEM input pickers | `service/HdmiAccessibilityService.kt` |

---

## How switching actually works

There is **no public Android API that means "select HDMI 3 system-wide"**.
What exists is a set of partial mechanisms, and they differ per OEM. HDMISwitch tries
them in this order and stops at the first success.

### 1. MediaRouter (`strategy/MediaRouterStrategy.kt`)
Enumerates platform `MediaRouter` routes and selects the `ROUTE_TYPE_LIVE_VIDEO`
route whose id/name matches the chosen port. A successful selection is verified by
reading the selected route back. This is the cheapest, least invasive path and works
on many panels whose OEM wired `TvInputManager` into MediaRouter.

### 2. TvInputManager passthrough (`strategy/TvInputPassthroughStrategy.kt`)
Enumerates `TvInputManager.getTvInputList()` and matches the port by
`HdmiDeviceInfo.portId` (via reflection, since it is `@SystemApi`), then by the
`HDMI n` label. It opens `InputOverlayActivity`, a fullscreen `TvView` tuned with
`TvContract.buildChannelUriForPassthroughInput(inputId)`.

* On panels with internal switching this **is** selecting that source.
* On some OEM builds the framework switches the hardware input globally.
* On others the app simply shows the input in its own window — that's why
  **"Keep input overlay open"** exists (default on). Turn it off to finish the
  overlay after 6 s and let the system keep the source.

### 3. OEM broadcast (`strategy/OemIntentStrategy.kt`, `switch/OemProfiles.kt`)
A small, honest table of verified OEM hooks plus a user-defined action.
Verified during development on a **Jio JHSD200 set-top box (Android 11)**:
`com.rjil.jiostbsetting.HDMI_MODE`. Its payload keys are undocumented, so the entry
sends no extras rather than guessing.

Advanced users can add their own action in the settings (not exposed in the UI by
default; see `SettingsRepository.customOemAction` / `customOemExtras`, extras support
a `{port}` placeholder). No other brand action is shipped, because inventing them
would be worse than saying "unsupported".

### 4. HDMI-CEC (`strategy/CecStrategy.kt`, experimental)
Reflects `HdmiControlManager.getPlaybackClient().oneTouchPlay(...)`. This asks the TV
to switch to the port the box is plugged into — the right move for set-top boxes,
but `getPlaybackClient` is `@SystemApi` and usually blocked. It fails silently and
the chain continues.

### 5. Key injection (`strategy/KeyEventStrategy.kt`, root only)
`KEYCODE_TV_INPUT_HDMI_1..4` are 243–246. A normal app **cannot** inject them:
`INJECT_EVENTS` is signature-level. On a rooted/kiosk device HDMISwitch runs:

```sh
su -c input keyevent 243
```

Root is detected at runtime and cached for a minute.

### Accessibility fallback (`service/HdmiAccessibilityService.kt`)
Since accessibility services can observe windows but not inject global keys, the
service does the one thing that is actually permitted: when **you** open the TV's own
input picker, it finds the node whose text/content-description matches your chosen
`HDMI n` and clicks it. It does nothing until you press **Start guided switch**, and
never reads anything except node labels.

Some TVs have no Accessibility screen at all. The guide's **Open accessibility
settings** button therefore ignores Google's `frameworkpackagestubs` stub (which
only answers “no app can handle this setting”), tries the known Android TV and
AOSP settings activities, and otherwise explains the situation and shows the ADB
command that enables the helper:

```
adb shell settings put secure enabled_accessibility_services dev.dedsec.autohdmi/dev.dedsec.autohdmi.service.HdmiAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

This was confirmed on a Mi TV (MiTV-AXSO0): its Device Preferences list contains
About, Date & time, Timer, Language, Keyboard, Power, Sound, Picture, PatchWall,
Storage and Google Assistant, but no Accessibility entry.

---

## The home screen

`MainActivity` calls `TvInputManager.getTvInputList()` and keeps the inputs whose
label or id names an HDMI port, then renders one large, focusable card per port
(“HDMI 1”, “HDMI 2”, …). The selected card carries a **✓ Selected** badge and an
accent border; the D-pad focus highlight is a brighter fill, so the focused card and
the saved target are distinguishable.

* D-pad left/right moves between cards, centre saves that port as the auto-switch
  target (persisted immediately).
* The header shows **Auto-switch on boot: ON/OFF**.
* “Switch now” runs the strategy chain immediately and prints the winning strategy
  or the honest failure reason.
* If the device reports no HDMI inputs, the cards are replaced by
  **“No HDMI ports to configure on device”** plus a pointer to Diagnostics. Set-top
  boxes and streaming sticks land here by design.

The **☰** button (top-left) opens `SettingsActivity`:

| Setting | Behaviour |
|---|---|
| Auto-switch on boot | master switch, persisted |
| Launch app on boot | optional, needs background-launch permission |
| Startup delay | slider, 0–30 s, left/right on the remote, saved on change. 0 switches immediately, with no countdown screen |
| Accessibility helper | opens the guide, shows enabled/disabled |
| Keep input overlay open | keep the `TvView` session alive after switching |
| Keep retrying | up to five retries while the TV settles |
| Diagnostics | capability probe + recent attempt log |
| About | version, package, device, probe results |

Back closes settings and returns to the input list; every row is reachable with the
D-pad alone.

---

## Verified devices

| Device | Result |
|---|---|
| **Xiaomi Mi TV** (MiTV-AXSO0, Android 9 / API 28) | **Works.** HDMI 1–3 exposed by `com.droidlogic.tvinput`; the engine tuned HDMI 1 through `TvInputManager`, including from the boot/package-replaced trigger. |
| **Jio JHSD200** (Android 11 / API 30) | No HDMI inputs (set-top box). The OEM profile `jio_stb_hdmi_mode` is detected through its package, and the empty state is shown. |

---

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

### Versions

| Component | Version |
|---|---|
| minSdk / targetSdk / compileSdk | 23 / 35 / 35 |
| AGP / Gradle / Kotlin | 8.7.3 / 8.9 / 2.0.21 |
| UI | Leanback + AppCompat (custom D-pad rows, no Preference widgets) |

Compose for TV was deliberately not used: old TV firmware (and the Jio box used for
testing, API 30) makes the Compose BOM/compiler matrix more risk than value for a
settings screen this small.

---

## Permissions

| Permission | Why | Required? |
|---|---|---|
| `RECEIVE_BOOT_COMPLETED` | Receive boot / power-cut recovery broadcasts | **yes** |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` | Hold the delay + retry loop without being killed | **yes** (API 34+ needs the subtype) |
| `POST_NOTIFICATIONS` | Launch-on-boot fallback notification; FGS notification | optional |
| `SYSTEM_ALERT_WINDOW` | Background activity launch workaround for "launch app on boot" | optional |
| `BIND_ACCESSIBILITY_SERVICE` (on the service) | Only the system can bind; declared with `android:permission` | as needed |
| `INJECT_EVENTS` | **not declared** — signature-level, cannot be granted | root only |

`<queries>` entries are declared for `TvInputService` implementations, TV/home
launchers and the Jio OEM action so `PackageManager` can resolve them on API 30+.

Nothing else is requested: no internet, no storage, no overlay content reading.

---

## Boot flow

1. `LOCKED_BOOT_COMPLETED` arrives (direct boot). The receiver is
   `directBootAware` and records the trigger in device-protected storage, but it
   deliberately does **not** start the foreground service yet: several TV builds
   silently drop a foreground-service start before the user is unlocked, which
   leaves the boot switch doing nothing.
2. `BOOT_COMPLETED` (a few seconds later, once the system is actually up) starts
   `SwitchRetryService`. `USER_UNLOCKED` acts as a rescue trigger only if no
   attempt has already started or succeeded for this boot, so the same boot never
   runs the delay twice.
3. During the configured delay the app shows a fullscreen countdown
   (“Switching to HDMI 1”, 5, 4, 3, …; Back hides it without cancelling the
   switch) and mirrors it in the foreground notification. The countdown activity
   owns the timer and reports its deadline back to the service, so a slow cold
   start does not skip the first numbers. The service then runs the strategy
   chain. If nothing succeeds and "Keep retrying" is on, it retries up to 5 times
   at 10 s intervals.
4. When `USER_UNLOCKED` arrives, the receiver stays quiet if the earlier attempt
   already started or succeeded.
5. With **Launch app on boot** enabled the app also tries to open itself;
   Android 10+ may block that, so a notification is posted instead.

WorkManager is intentionally *not* used: its startup `ContentProvider` is not
direct-boot aware, so scheduling from `LOCKED_BOOT_COMPLETED` is unreliable.
`AlarmManager` exact alarms would need `SCHEDULE_EXACT_ALARM` and can be deferred
on TVs, so a short foreground service is the most predictable mechanism.

---

## Compatibility notes

There is no universal answer. This table describes what to expect; the in-app
status card is the authoritative check for the device you are on.

| Device | HDMI inputs exposed? | Realistic path | Notes |
|---|---|---|---|
| **Sony BRAVIA** (Android TV / Google TV) | Yes, usually | MediaRouter or TvView passthrough | Most consistent. Some models need the OEM live-TV app to be the default. |
| **TCL / Google TV** | Usually yes | TvInputManager / MediaRouter | OEM live-TV app may intercept input changes; test the overlay behaviour. |
| **Hisense** | Mixed | TvInputManager, sometimes only OEM intent | **VIDAA models are not Android TV** — the APK will not run there. |
| **Philips** (Android TV) | Yes | TvInputManager / MediaRouter | Input switch may open the OEM picker instead of switching directly. |
| **Xiaomi Mi TV** | Yes — verified HDMI 1–3 via `com.droidlogic.tvinput` | TvInputManager passthrough | Verified on MiTV-AXSO0 (API 28): switching reports `tuned HDMI1`. PatchWall may hide inputs on other firmware. |
| **NVIDIA Shield** | No — it is a streaming box | HDMI-CEC (experimental) | Cannot select a TV port; it can only ask the TV to come to it. |
| **Chromecast with Google TV** | No | None reliable | No CEC input control API, no OEM hook, no root. Expect the warning state. |
| **Jio / operator STBs** | No | OEM broadcast (`com.rjil.jiostbsetting.HDMI_MODE`) | Verified on JHSD200; payload keys undocumented. |

Why: `TvInputManager` lets any app *consume* an input, but selecting an input for
the whole system is implemented by each OEM's live-TV app. Keycodes and OEM
broadcasts are the escape hatches, and both are platform-specific.

If the app cannot find a working path it says so instead of silently doing nothing.
That warning is a feature: it is the honest answer for streaming boxes and locked
down firmware.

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

D-pad, no touch: every control is focusable and works with the normal TV remote.
On the home screen, left/right moves between port tiles and centre selects one.
In settings, up/down walks the rows, left/right adjusts the delay slider, and Back
returns to the list. On the accessibility guide, Back returns to settings.

---

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| Boot switch happens but the TV stays on the launcher | Strategy "succeeded" at the MediaRouter level but the OEM ignored it. Check the attempt log and try the overlay strategy or an OEM action. |
| `TvInputManager HDMI inputs: 0` | You are on a set-top box, not a panel — or the OEM hides inputs. Use CEC/OEM/root paths. |
| Accessibility helper never clicks | The picker window must be the active window and the entry must contain `HDMI n`. Some OEM pickers use images with no text; automation cannot help there. |
| Launch on boot does nothing | Android background-activity-launch restriction — grant "Display over other apps" or accept the notification fallback. |
| Switch fires but nothing happens after reboot | The TV needs a longer delay. Raise it or enable "Keep retrying". A 0–2 s delay is fine only when retries are on, because `TvInputManager` can still be initialising right after boot. |

---

## License

Provided as-is for personal use. OEM broadcast actions were observed during
development; they may change with firmware updates.
