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
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import kotlinx.coroutines.launch
import org.themakereffect.infodots.engine.Status
import org.themakereffect.infodots.settings.Settings
import java.text.DateFormat
import java.util.Date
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
