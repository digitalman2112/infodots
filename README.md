# InfoDots

An Android app that shows things from your phone on an LED matrix panel running [WLED](https://kno.wled.ge/).

Version 1 shows the album art of whatever **YouTube Music** is playing. The app is built so that other content (notifications, phone status, an idle display) can be added later as extra "sources".

- Panel: one 64x64 HUB75 panel on an ESP32 running stock WLED. Wider layouts such as 256x64 are a settings change.
- The phone draws the whole picture and sends it to WLED over Wi-Fi using DDP (UDP port 4048).
- Not on the Play Store. You build it and install it over USB.

## How it works

```
YouTube Music ──media session──▶ InfoDots ──64x64 RGB frame──▶ DDP over UDP :4048 ──▶ WLED
                (album art)      (crop, shrink, color boost)   (resent every second)
```

WLED leaves "real-time mode" a few seconds after packets stop, so the app resends the current picture every 500 ms (adjustable) while something is showing. While it is sending, it keeps the phone's CPU and Wi-Fi awake so the resends continue with the screen off. When playback stops, the app stops sending and WLED goes back to its normal preset.

## WLED setup

1. Flash a **WLED v16 or later `_HUB75` build**. If HUB75 isn't in the LED type list, it's the wrong build.
2. **LED Preferences:** LED type HUB75, panel 64x64, 1 panel.
3. **Sync Interfaces → Realtime:** turn on UDP real-time receive. Set the timeout to about 2500 ms. Leave "Force max brightness" **off**.
4. Turn on **gamma correction** for real-time data. This is the biggest quality improvement for photos.
5. For night use, set brightness to about 20–40%.
6. Give the WLED device a **DHCP reservation** in your router so its IP address doesn't change.

## Build and install

1. Install [Android Studio](https://developer.android.com/studio).
2. Open this folder in Android Studio and wait for the Gradle sync to finish.
3. On the phone, turn on **Developer options → USB debugging**, then plug it in over USB and accept the prompt.
4. Press **Run** (the green triangle). This builds the app and installs it.

From a terminal instead (the `gradlew` scripts aren't in the repo yet; create them once from Android Studio's
Gradle panel with **Tasks → build setup → wrapper**, or run `gradle wrapper` if you have Gradle installed):

```
.\gradlew.bat assembleDebug
.\gradlew.bat test          # runs the DDP packet tests on the PC
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Phone setup

1. Open InfoDots and enter the WLED IP address.
2. Press **Send test pattern**. Color bars should appear on the panel for 5 seconds, with a small red square in the top-left corner. If they don't, see Troubleshooting.
3. Press **Open Notification Access settings** and turn InfoDots on. Android requires this before an app may read what other apps are playing.
4. Play something in YouTube Music. The cover should appear within about a second.

**If the Notification Access switch is greyed out** (Android 13 and later, only when the APK was installed from a file instead of over ADB or Android Studio): open Android **Settings → Apps → InfoDots**, tap the three-dot menu in the top right, choose **Allow restricted settings**, then go back and turn the switch on.

**If the art stops updating with the screen off:** press **Open battery optimization settings** in the app and set InfoDots to "Not optimized" / "Unrestricted".

## Settings

| Setting | What it does |
|---|---|
| On/off switch (next to the title) | Off: nothing is sent, and WLED goes back to its own preset after its real-time timeout. |
| WLED IP address or hostname | Where frames are sent. |
| Width / Height | Panel size in pixels. The art is always a square as tall as the panel, on the left; the rest is black. |
| Resend every | How often the current picture is resent (default 500 ms). WLED drops back to its preset if packets stop for longer than its real-time timeout, so keep this well under that. |
| Color boost / Saturation | LEDs make photos look flat. The boost adds saturation and a little contrast. 1.25 is a good start. |
| Keep art while paused | Off: pausing hands the panel back to WLED. On: the art stays up. |
| Saved covers | Every new cover that has an artist is saved at panel size (up to 200, no duplicates). Covers with no artist are not kept. **Now playing only** ignores them; **One cover** shows the one you tap; **Slideshow** cycles through them every N seconds, optionally shuffled, and either all artists or just one. Press and hold a cover to delete it. **Group by artist** lists them A to Z by artist (the slideshow then plays in that order too). |
| Live music takes over | On: music playing in YouTube Music replaces the saved cover or slideshow, which comes back when the music stops. Off: the saved cover or slideshow stays up. |

## Troubleshooting

| Symptom | Check |
|---|---|
| Test pattern doesn't appear | The IP address; that phone and WLED are on the same Wi-Fi network; that UDP real-time receive is on in WLED. The **Error** line on the status section shows send failures. |
| Test pattern works, art doesn't | Status section: Notification Access must be *granted*, Listener service *connected*, YouTube Music session *found*. |
| Picture is scrambled, mirrored or rotated | Panel layout in WLED's 2D settings. The app always sends rows top to bottom, left to right. |
| Wrong colors on the test bars | Color order in WLED's LED preferences. Bars should be white, yellow, cyan, green, magenta, red, blue, black. |
| Art flickers back to the WLED preset | Lower **Resend every** in the app, and/or raise WLED's real-time timeout (2500 ms or more). Set battery optimization for InfoDots to "Unrestricted". |

To watch what the app is doing: `adb logcat -s InfoDots`

## Testing without the panel

`tools/ddp_viewer.py` pretends to be WLED on your computer and saves each frame it receives as `frame.png`, enlarged 8x.

```
pip install pillow
python tools/ddp_viewer.py
```

Then set the WLED address in the app to your computer's IP address.

## Code layout

All under `app/src/main/java/org/themakereffect/infodots/`:

| Path | Role |
|---|---|
| `engine/PanelEngine.kt` | Decides which source is on the panel, sends it, and resends it every second. |
| `engine/PanelSource.kt` | The interface every content source implements. |
| `sources/NowPlayingSource.kt` | Follows the YouTube Music media session and offers its album art. |
| `sources/TestPatternSource.kt` | The test pattern button. |
| `sources/HistorySource.kt` | Shows one saved cover, or the slideshow. |
| `history/ArtHistory.kt` | Saves covers at panel size in the app's private storage. |
| `render/ArtFrame.kt` | Crop, shrink and color-boost a cover to panel size. |
| `output/DdpSender.kt` | Splits a frame into DDP packets and sends them. |
| `InfoDotsService.kt` | The notification listener service Android connects to. |
| `MainActivity.kt` | The settings screen. |

To add a new kind of content, write a class that implements `PanelSource` and register it with the engine.

## Not built yet

- Title and artist text (planned layout for 256x64: art on the left 64x64, text on the right).
- Other sources: app notifications, phone status, an idle display.
- Setting WLED brightness from the app.
- Media apps other than YouTube Music; more than one WLED device.
