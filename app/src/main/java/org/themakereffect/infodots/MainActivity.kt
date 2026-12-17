package org.themakereffect.infodots

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.themakereffect.infodots.engine.Status
import org.themakereffect.infodots.history.ArtHistory
import org.themakereffect.infodots.settings.Settings
import org.themakereffect.infodots.settings.ShowMode
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import android.provider.Settings as AndroidSettings

/**
 * The app's only screen: settings, status, and a test button.
 *
 * The UI is written with Jetpack Compose. If you know React: a @Composable
 * function is a component, `remember { mutableStateOf(x) }` is useState(x), and
 * the function re-runs whenever state it reads changes.
 */
class MainActivity : ComponentActivity() {
    // Bumped every time the screen comes back to the front, so the status lines
    // re-check things the user may have just changed in Android's settings.
    private val resumeCount = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as InfoDotsApp
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Scaffold { padding ->
                    SettingsScreen(app, resumeCount.intValue, Modifier.padding(padding))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeCount.intValue++

        // Android sometimes disconnects a listener service and doesn't reconnect it.
        // If access is granted but the service isn't connected, ask for a reconnect.
        if (hasNotificationAccess(this) && !Status.listenerConnected.value) {
            NotificationListenerService.requestRebind(ComponentName(this, InfoDotsService::class.java))
        }
    }
}

private fun hasNotificationAccess(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

private fun isBatteryUnrestricted(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@Composable
private fun SettingsScreen(app: InfoDotsApp, resumeCount: Int, modifier: Modifier = Modifier) {
    // Load the saved settings once. Until they arrive (a few milliseconds), show nothing.
    val loaded by produceState<Settings?>(initialValue = null) {
        value = app.settingsStore.flow.first()
    }
    val initial = loaded ?: return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // `s` is what the form shows. Each change is saved straight away; the engine
    // is subscribed to the saved settings and picks the change up from there.
    var s by remember { mutableStateOf(initial) }
    fun save(new: Settings) {
        s = new
        scope.launch { app.settingsStore.save(new) }
    }

    // Number boxes keep their raw text, so a half-typed or empty value doesn't get "corrected" mid-edit.
    var widthText by remember { mutableStateOf(initial.width.toString()) }
    var heightText by remember { mutableStateOf(initial.height.toString()) }
    var sliderValue by remember { mutableStateOf(initial.saturation) }
    var resendValue by remember { mutableIntStateOf(initial.resendMs) }
    var slideValue by remember { mutableIntStateOf(initial.slideSeconds) }

    val savedCovers by app.history.entries.collectAsState()
    var toDelete by remember { mutableStateOf<ArtHistory.Entry?>(null) } // cover waiting for "Delete?" confirmation
    var confirmClear by remember { mutableStateOf(false) }

    toDelete?.let { entry ->
        ConfirmDialog(
            title = "Delete this cover?",
            text = listOf(entry.title, entry.artist).filter { it.isNotBlank() }.joinToString(" – ").ifEmpty { "Unknown track" },
            onConfirm = {
                app.history.delete(setOf(entry.id))
                // If it was the chosen cover, un-choose it so the panel stops showing it.
                if (s.pinnedId == entry.id) save(s.copy(pinnedId = ""))
            },
            onDismiss = { toDelete = null },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "Delete all saved covers?",
            text = "This can't be undone. New covers will be saved again as music plays.",
            onConfirm = {
                app.history.clear()
                save(s.copy(pinnedId = ""))
            },
            onDismiss = { confirmClear = false },
        )
    }

    val engine by Status.engine.collectAsState()
    val listenerConnected by Status.listenerConnected.collectAsState()
    val sessionFound by Status.sessionFound.collectAsState()
    val artInfo by Status.artInfo.collectAsState()
    val panelFrame by Status.panelFrame.collectAsState()
    val accessGranted = remember(resumeCount) { hasNotificationAccess(context) }
    val batteryUnrestricted = remember(resumeCount) { isBatteryUnrestricted(context) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("InfoDots", style = MaterialTheme.typography.headlineMedium)
                // Image, not Icon: Icon would tint all the dots one color.
                Image(
                    painter = painterResource(R.drawable.ic_dots),
                    contentDescription = null, // decoration only
                    modifier = Modifier.size(28.dp),
                )
            }
            // Main switch. Off = nothing is sent, and WLED returns to its own preset.
            Switch(checked = s.enabled, onCheckedChange = { save(s.copy(enabled = it)) })
        }

        // ---- Preview ----
        PanelPreview(panelFrame, s.width, s.height, s.enabled)

        // ---- Panel ----
        SectionTitle("Panel")
        OutlinedTextField(
            value = s.host,
            onValueChange = { save(s.copy(host = it.trim())) },
            label = { Text("WLED IP address or hostname") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = widthText,
                onValueChange = { text ->
                    widthText = text
                    parseDimension(text)?.let { save(s.copy(width = it)) }
                },
                label = { Text("Width") },
                singleLine = true,
                isError = parseDimension(widthText) == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = heightText,
                onValueChange = { text ->
                    heightText = text
                    parseDimension(text)?.let { save(s.copy(height = it)) }
                },
                label = { Text("Height") },
                singleLine = true,
                isError = parseDimension(heightText) == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Text("Resend every: $resendValue ms")
        Slider(
            value = resendValue.toFloat(),
            onValueChange = { resendValue = (it / 250).roundToInt() * 250 },
            onValueChangeFinished = { save(s.copy(resendMs = resendValue)) },
            valueRange = Settings.RESEND_RANGE.first.toFloat()..Settings.RESEND_RANGE.last.toFloat(),
            steps = (Settings.RESEND_RANGE.last - Settings.RESEND_RANGE.first) / 250 - 1,
        )
        Text(
            "Lower if the panel drops back to WLED's preset while art should be showing. " +
                "Keep it well under WLED's real-time timeout.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { app.testPattern.fire() }, enabled = s.enabled && s.host.isNotBlank()) {
            Text("Send test pattern")
        }

        // ---- Album art ----
        HorizontalDivider()
        SectionTitle("Album art")
        SwitchRow("Color boost", s.boost) { save(s.copy(boost = it)) }
        Text("Saturation: ${"%.2f".format(sliderValue)}")
        Slider(
            value = sliderValue,
            onValueChange = { sliderValue = it },                         // while dragging: just move the thumb
            onValueChangeFinished = { save(s.copy(saturation = sliderValue)) }, // on release: save and redraw
            valueRange = 0.5f..2.0f,
            enabled = s.boost,
        )
        SwitchRow("Keep art while paused", s.keepWhilePaused) { save(s.copy(keepWhilePaused = it)) }

        // ---- Saved covers ----
        HorizontalDivider()
        SectionTitle("Saved covers (${savedCovers.size})")
        RadioRow("Now playing only", s.showMode == ShowMode.NOW_PLAYING) {
            save(s.copy(showMode = ShowMode.NOW_PLAYING))
        }
        RadioRow("One cover (tap one below)", s.showMode == ShowMode.ONE) {
            save(s.copy(showMode = ShowMode.ONE))
        }
        RadioRow("Slideshow", s.showMode == ShowMode.SLIDESHOW) {
            save(s.copy(showMode = ShowMode.SLIDESHOW))
        }
        if (s.showMode == ShowMode.SLIDESHOW) {
            Text("Seconds per cover: $slideValue")
            Slider(
                value = slideValue.toFloat(),
                onValueChange = { slideValue = it.roundToInt() },
                onValueChangeFinished = { save(s.copy(slideSeconds = slideValue)) },
                valueRange = Settings.SLIDE_RANGE.first.toFloat()..Settings.SLIDE_RANGE.last.toFloat(),
            )
            SwitchRow("Shuffle", s.shuffle) { save(s.copy(shuffle = it)) }
            ArtistPicker(
                artists = ArtHistory.groupByArtist(savedCovers)
                    .filter { it.first != ArtHistory.UNKNOWN_ARTIST }
                    .map { it.first to it.second.size },
                selected = s.slideArtist,
                onSelect = { save(s.copy(slideArtist = it)) },
            )
        }
        if (s.showMode != ShowMode.NOW_PLAYING) {
            SwitchRow("Live music takes over", s.musicTakesOver) { save(s.copy(musicTakesOver = it)) }
        }

        if (savedCovers.isEmpty()) {
            Text("Covers appear here as YouTube Music plays them.", style = MaterialTheme.typography.bodySmall)
        } else {
            SwitchRow("Group by artist", s.groupByArtist) { save(s.copy(groupByArtist = it)) }
            Text("Tap to show a cover. Press and hold to delete it.", style = MaterialTheme.typography.bodySmall)

            val pinned = if (s.showMode == ShowMode.ONE) s.pinnedId else null
            val onTap = { e: ArtHistory.Entry -> save(s.copy(showMode = ShowMode.ONE, pinnedId = e.id)) }
            val onLongPress = { e: ArtHistory.Entry -> toDelete = e }
            if (s.groupByArtist) {
                // One heading and one grid per artist, A to Z.
                for ((artist, covers) in ArtHistory.groupByArtist(savedCovers)) {
                    Text("$artist (${covers.size})", style = MaterialTheme.typography.titleSmall)
                    CoverGrid(app.history, covers, pinned, onTap, onLongPress)
                }
            } else {
                CoverGrid(app.history, savedCovers, pinned, onTap, onLongPress)
            }
            OutlinedButton(onClick = { confirmClear = true }) { Text("Delete all saved covers") }
        }

        // ---- Status ----
        HorizontalDivider()
        SectionTitle("Status")
        StatusLine("Notification Access", if (accessGranted) "granted" else "NOT granted")
        StatusLine("Listener service", if (listenerConnected) "connected" else "not connected")
        StatusLine("YouTube Music session", if (sessionFound) "found" else "not found")
        StatusLine("Last cover size", artInfo ?: "none yet")
        StatusLine("Showing", engine.activeSource ?: "nothing (WLED shows its own preset)")
        StatusLine(
            "Last send",
            engine.lastSendAt?.let {
                "${DateFormat.getTimeInstance().format(Date(it))} (${engine.frameBytes} bytes, ${engine.packets} packets)"
            } ?: "never",
        )
        engine.lastError?.let { StatusLine("Error", it) }
        StatusLine("Battery optimization", if (batteryUnrestricted) "off for this app (good)" else "on (may stop updates when the screen is off)")

        OutlinedButton(onClick = {
            context.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }) { Text("Open Notification Access settings") }

        OutlinedButton(onClick = {
            context.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }) { Text("Open battery optimization settings") }
    }
}

/**
 * Shows the frame currently on the panel, pixel for pixel, enlarged to the screen
 * width. FilterQuality.None keeps each LED a sharp square instead of a blur.
 * Colors are what the app sends; WLED's gamma and brightness then dim them on the panel.
 */
@Composable
private fun PanelPreview(frame: Bitmap?, width: Int, height: Int, enabled: Boolean) {
    // Use the frame's own size when there is one, so the shape is always right.
    val ratio = if (frame != null) frame.width.toFloat() / frame.height else width.toFloat() / height
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        if (frame != null) {
            Image(
                bitmap = frame.asImageBitmap(),
                contentDescription = "Panel preview",
                filterQuality = FilterQuality.None,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(if (enabled) "Nothing on the panel" else "Off", color = Color.Gray)
        }
    }
}

/** Saved covers as a grid of square thumbnails, 5 per row, in the order given. */
@Composable
private fun CoverGrid(
    history: ArtHistory,
    entries: List<ArtHistory.Entry>,
    selectedId: String?,
    onTap: (ArtHistory.Entry) -> Unit,
    onLongPress: (ArtHistory.Entry) -> Unit,
) {
    // A plain Column of Rows rather than a lazy grid, because the whole screen
    // already scrolls and lazy grids can't sit inside another scrolling list.
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in entries.chunked(COVERS_PER_ROW)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (entry in row) {
                    CoverThumb(
                        history, entry, selected = entry.id == selectedId,
                        onTap = { onTap(entry) }, onLongPress = { onLongPress(entry) },
                        modifier = Modifier.weight(1f),
                    )
                }
                // Pad a short last row so its thumbnails keep the same size.
                repeat(COVERS_PER_ROW - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

private const val COVERS_PER_ROW = 5

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverThumb(
    history: ArtHistory,
    entry: ArtHistory.Entry,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Load the small PNG off the main thread. Re-loads if the picture was replaced (hash changes).
    val bitmap by produceState<Bitmap?>(initialValue = null, entry.id, entry.hash) {
        value = withContext(Dispatchers.IO) { history.load(entry.id) }
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(Color.Black)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress),
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = entry.title.ifBlank { "Saved cover" },
                filterQuality = FilterQuality.None, // sharp LED-style pixels, like the panel
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * "Artist: All artists ▾" button that opens a menu of the saved artists.
 * [selected] is "" for all artists.
 */
@Composable
private fun ArtistPicker(artists: List<Pair<String, Int>>, selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Artist:")
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text((selected.ifBlank { "All artists" }) + "  ▾")
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("All artists") }, onClick = { onSelect(""); open = false })
                for ((artist, count) in artists) {
                    DropdownMenuItem(text = { Text("$artist ($count)") }, onClick = { onSelect(artist); open = false })
                }
            }
        }
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null) // the whole row handles the tap
        Text(label)
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A whole number from 1 to the maximum panel dimension, or null if the text isn't one. */
private fun parseDimension(text: String): Int? =
    text.toIntOrNull()?.takeIf { it in 1..Settings.MAX_DIMENSION }

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Text("$label: $value", style = MaterialTheme.typography.bodyMedium)
}
