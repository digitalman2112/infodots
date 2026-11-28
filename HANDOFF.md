# Handoff: YT Music Album Art → WLED (HUB75) Android App

## Goal

Build a small, sideloaded Android app that shows the album art of whatever **YouTube Music** is playing on an LED matrix running **WLED**. **The image is the priority.** No text in v1.

- Display today: **one 64x64 HUB75 panel** driven by an ESP32 running WLED.
- Later: four 64x64 panels chained (256x64). The design must make this a settings change, not a rewrite.
- Setting: outdoors at night, behind weather protection. It should look good at low brightness.

## Architecture

```
YT Music ──MediaSession──▶ NotificationListenerService ──64x64 RGB frame──▶ DDP over UDP :4048 ──▶ WLED
           (ALBUM_ART bitmap)   (crop, downscale, color boost)                (keepalive every ~1s)
```

- **Reading YT Music:** `MediaSessionManager.getActiveSessions(ComponentName)`. This requires the app to have a `NotificationListenerService` and for the user to grant Notification Access. Filter on the package name `com.google.android.apps.youtube.music`.
- **Getting the image:** `MediaMetadata.METADATA_KEY_ALBUM_ART`, falling back to `METADATA_KEY_ART`. The app uses the actual bitmap YT Music shows; there's no web lookup.
- **Transport:** DDP (Distributed Display Protocol), sent as UDP to WLED on port 4048. The phone draws the whole frame and WLED shows it as-is in real-time mode.
- **Real-time timeout:** WLED drops out of real-time mode a few seconds after packets stop (configurable in WLED). So the app resends the current frame about once a second while playing. When playback stops, the app stops sending and WLED goes back to its normal preset. That's the intended behavior.

### Decisions already made (don't revisit)

- Native Android app in Kotlin. Not a web app (the browser can't read other apps' media sessions), not Last.fm polling (lag and wrong art), and not custom ESP32 firmware (WLED stays stock).
- DDP full-frame, not WLED's JSON per-pixel API (too slow and chunky for 4096+ pixels).
- Distribution: sideload over ADB (`adb install` / Run from Android Studio). Not for the Play Store.

## Scope

### v1 (build this)

1. `NotificationListenerService` that tracks the YT Music session: attach when it appears, re-attach when sessions change, register a `MediaController.Callback`.
2. On metadata change: build the frame, send it right away, and store it.
3. Keepalive: resend the stored frame every 1000 ms while `PlaybackState.STATE_PLAYING`. Add a setting to also keep showing the art while paused.
4. Image pipeline (see below).
5. DDP sender (see below).
6. Minimal settings screen:
   - WLED IP or hostname
   - Display width and height (default 64x64)
   - Color boost on/off plus a saturation slider (default 1.25)
   - "Keep art while paused" toggle
   - Status line: Notification Access granted? YT Music session found? Last send time?
   - Button that opens the Notification Access settings (`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`)
   - "Send test pattern" button (color bars or gradient) for debugging WLED without music
7. Persist settings with DataStore or SharedPreferences.

### Out of scope for v1 (keep the design open for these)

- Text (title and artist). For the future 256x64 layout: art on the left 64x64, text on the right 192x64.
- Setting WLED brightness from the app (optional nice-to-have: `POST http://<ip>/json/state {"bri": N}`).
- Other media apps, multiple WLED targets.

## Image pipeline (the part that matters most)

At 64x64, how the image is shrunk is what determines quality.

1. **Center-crop to a square.** Some YT tracks have 16:9 video thumbnails.
2. **Shrink in halving steps** with filtering (`createScaledBitmap(..., filter = true)` repeatedly while `width/2 >= target`), then do the final scale to the target size. A single big jump (e.g. 544→64) aliases badly.
3. **Color boost** with a `ColorMatrix`: saturation about 1.25 plus a mild contrast boost (×1.1, offset −12). LEDs make photos look flat. Make it adjustable.
4. Convert ARGB to packed **RGB bytes** in row-major order, top-left first. Matrix orientation and serpentine mapping are WLED's job (2D config), not the app's.
5. For a non-square display (future 256x64), the art is still `height × height`, placed at x=0, with the rest black for now.

Reference implementation (not yet compiled):

```kotlin
object ArtFrame {
    private fun downscale(src: Bitmap, size: Int): Bitmap {
        val s = minOf(src.width, src.height)
        var b = Bitmap.createBitmap(src, (src.width - s) / 2, (src.height - s) / 2, s, s)
        while (b.width / 2 >= size) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        return Bitmap.createScaledBitmap(b, size, size, true)
    }

    fun boostMatrix(sat: Float) = ColorMatrix().apply {
        setSaturation(sat)
        postConcat(ColorMatrix(floatArrayOf(
            1.1f, 0f, 0f, 0f, -12f,
            0f, 1.1f, 0f, 0f, -12f,
            0f, 0f, 1.1f, 0f, -12f,
            0f, 0f, 0f, 1f, 0f)))
    }

    fun build(cover: Bitmap, w: Int, h: Int, sat: Float?): ByteArray {
        val art = downscale(cover, h)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.BLACK)
            drawBitmap(art, 0f, 0f, Paint().apply { sat?.let { colorFilter = ColorMatrixColorFilter(boostMatrix(it)) } })
        }
        val px = IntArray(w * h).also { out.getPixels(it, 0, w, 0, 0, w, h) }
        return ByteArray(px.size * 3).also { rgb ->
            for (i in px.indices) { val c = px[i]
                rgb[i*3] = (c shr 16).toByte(); rgb[i*3+1] = (c shr 8).toByte(); rgb[i*3+2] = c.toByte() }
        }
    }
}
```

## DDP sender

- UDP to `<wled-ip>:4048`. **Each packet has a 10-byte header and at most 1440 bytes of data** (480 RGB pixels).
- One 64x64 frame is 12,288 bytes, so 9 packets. One 256x64 frame is 49,152 bytes, so 35 packets (34 full plus 192 bytes).
- Header layout:
  - byte 0: `0x40` (version 1), OR'd with `0x01` (PUSH) **on the last packet of the frame only**
  - byte 1: sequence number 1–15, incremented per frame and wrapping (0 means unused)
  - byte 2: data type `0x0B` (RGB, 8 bits per channel). WLED is lenient about this byte.
  - byte 3: destination ID `0x01` (default output)
  - bytes 4–7: data offset in **bytes**, big-endian
  - bytes 8–9: data length in bytes, big-endian
- All networking goes off the main thread (use the service's `HandlerThread`). Resolve the host lazily on that thread.

```kotlin
class DdpSender(host: String, private val port: Int = 4048) {
    private val addr by lazy { InetAddress.getByName(host) }
    private val sock = DatagramSocket(); private var seq = 1
    fun send(rgb: ByteArray) {
        var off = 0
        while (off < rgb.size) {
            val len = minOf(1440, rgb.size - off); val last = off + len >= rgb.size
            val p = ByteArray(10 + len)
            p[0] = (0x40 or if (last) 0x01 else 0).toByte()
            p[1] = seq.toByte(); p[2] = 0x0B; p[3] = 0x01
            p[4] = (off ushr 24).toByte(); p[5] = (off ushr 16).toByte(); p[6] = (off ushr 8).toByte(); p[7] = off.toByte()
            p[8] = (len ushr 8).toByte(); p[9] = len.toByte()
            System.arraycopy(rgb, off, p, 10, len)
            sock.send(DatagramPacket(p, p.size, addr, port)); off += len
        }
        seq = seq % 15 + 1
    }
}
```

## Media session service

Reference sketch:

```kotlin
class NowPlayingService : NotificationListenerService() {
    private val YTM = "com.google.android.apps.youtube.music"
    private val handler = Handler(HandlerThread("led").apply { start() }.looper)
    private var controller: MediaController? = null
    private var playing = false
    private var frame: ByteArray? = null

    override fun onListenerConnected() {
        val msm = getSystemService(MediaSessionManager::class.java)
        val me = ComponentName(this, NowPlayingService::class.java)
        msm.addOnActiveSessionsChangedListener({ attach(it) }, me, handler)
        attach(msm.getActiveSessions(me))
        handler.post(keepAlive)
    }

    private fun attach(sessions: List<MediaController>?) {
        val c = sessions?.firstOrNull { it.packageName == YTM } ?: return
        if (c.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(cb)
        controller = c.also {
            it.registerCallback(cb, handler)
            cb.onMetadataChanged(it.metadata); cb.onPlaybackStateChanged(it.playbackState)
        }
    }

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) {
            val art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            frame = art?.let { ArtFrame.build(it, width, height, saturationOrNull) }
            frame?.let { ddp.send(it) }
        }
        override fun onPlaybackStateChanged(s: PlaybackState?) { playing = s?.state == PlaybackState.STATE_PLAYING }
        override fun onSessionDestroyed() { controller = null; playing = false }
    }

    private val keepAlive = object : Runnable {
        override fun run() {
            if (playing || keepWhilePaused) frame?.let { ddp.send(it) }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onListenerDisconnected() { handler.removeCallbacks(keepAlive) }
}
```

Implementation notes:

- `width`, `height`, `saturationOrNull`, `keepWhilePaused` and `ddp` come from settings. Rebuild the `DdpSender` when the IP changes and rebuild the frame when the image settings change.
- The same metadata update can arrive several times, sometimes first without the bitmap and then with it. Skip rebuilding if the bitmap is unchanged (compare `generationId` or a quick hash).
- If the system unbinds the listener, call `NotificationListenerService.requestRebind(component)` from the settings activity when it opens.
- Have `onPlaybackStateChanged` send the frame right away when playback resumes, so the panel doesn't wait up to a second.

### Manifest

```xml
<uses-permission android:name="android.permission.INTERNET"/>
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/>

<service android:name=".NowPlayingService" android:exported="true"
    android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE">
    <intent-filter>
        <action android:name="android.service.notification.NotificationListenerService"/>
    </intent-filter>
</service>
```

## Project setup

- Kotlin, single module `app`, package name something like `org.example.ledart` (owner to choose).
- minSdk 26, target the current stable SDK. A Jetpack Compose UI is fine; keep it to one screen.
- No third-party dependencies are needed beyond AndroidX.
- Optionally ask the user to exempt the app from battery optimization, and show the current state on the settings screen.

## WLED setup (owner does this; document it in the README)

1. Flash a **WLED v16+ `_HUB75` build**. Mainline HUB75 support ships as dedicated `_HUB75` release builds. If HUB75 isn't in the LED type list, it's the wrong build.
2. In LED Preferences: LED type HUB75, panel 64x64, 1 panel (later 4 chained, for 256x64).
3. In Sync Interfaces → Realtime: turn on UDP real-time receive. Set the timeout to about 2500 ms and leave "Force max brightness" **off**.
4. Turn on gamma correction for real-time data. This is the biggest quality improvement for photos.
5. Night brightness: about 20–40%.
6. Give WLED a DHCP reservation.

## Testing without the panel

Write `tools/ddp_viewer.py`: a small Python UDP listener on port 4048 that reassembles DDP frames (offset and length from the header, frame complete on PUSH) and saves `frame.png` (Pillow, scaled up 8× with nearest-neighbor) or shows it live. Use it to check the pipeline from a laptop, and to compare image tweaks.

## Acceptance criteria

- [ ] With Notification Access granted, playing a track in YT Music shows its cover on the panel within about 1 second.
- [ ] Skipping tracks updates the cover each time, with no stale or wrong art.
- [ ] The cover stays up for the whole track (keepalive works; WLED doesn't time out mid-song).
- [ ] Pause or stop returns WLED to its preset after the timeout (or the art stays, if "keep while paused" is on).
- [ ] Changing the size setting to 256x64 produces a valid 256x64 frame (art on the left, black on the right) with no other code changes.
- [ ] The test pattern button works with no music playing.
- [ ] It survives the phone sleeping and waking with YT Music playing in the background.
- [ ] Installs over `adb install`. The README covers enabling Notification Access, including the Android 13+ **Allow restricted settings** step needed when the APK is installed from a file instead of ADB.

## Known risks / open questions

- **Panel scan rate:** the owner's panels are listed as **64x64 at 1/16 scan**. Most 64x64 panels are 1/32 scan, which is what WLED's HUB75 driver expects. Before any app work, check that WLED shows a plain effect correctly on the panel. Scrambled, repeated or half-lit output means a scan or mapping problem on the WLED side, not something the app can fix.
- **Art resolution from YT Music:** the size of the bitmap in `MediaMetadata` isn't guaranteed. Log its size on first runs. Anything at or above 128 px is fine.
- **Wi-Fi packet loss:** DDP is UDP with no retransmission. The 1-second keepalive repairs any frame that lost packets.
- **Google developer verification:** sideloading rules are tightening globally in 2027, but ADB installs stay exempt. No action needed.

## Owner context

- The owner is comfortable with Python and JS/TS and less with Android/Kotlin. Keep the code plain, add comments, and include a README with build, install and setup steps.
- The owner will build in Android Studio and install over USB/ADB.
