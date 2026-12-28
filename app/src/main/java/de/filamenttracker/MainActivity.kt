package de.filamenttracker

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.filamenttracker.data.QUICK_FILAMENTS
import de.filamenttracker.data.Sample
import de.filamenttracker.data.Watch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme(
                primary = Color(0xFF6EDBB4), secondary = Color(0xFFA6CDBF)
            ) else lightColorScheme(
                primary = Color(0xFF087F5B), secondary = Color(0xFF46675A),
                background = Color(0xFFF5F8F5), surface = Color(0xFFF5F8F5),
            )
            MaterialTheme(colorScheme = colors) { TrackerScreen() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackerScreen() {
    val application = LocalContext.current.applicationContext as TrackerApplication
    val factory = remember(application) { ViewModelProvider.AndroidViewModelFactory(application) }
    val model: TrackerViewModel = viewModel(factory = factory)
    val watches by model.watches.collectAsStateWithLifecycle()
    val checking by model.checking.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    val wifiOnly by model.wifiOnly.collectAsStateWithLifecycle()
    val savingNetwork by model.savingNetwork.collectAsStateWithLifecycle()
    val intervalMinutes by model.intervalMinutes.collectAsStateWithLifecycle()
    val savingInterval by model.savingInterval.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Watch?>(null) }
    var queued by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var linkError by remember { mutableStateOf<String?>(null) }
    val openLink: (String) -> Unit = { url ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            linkError = "Kein Browser installiert. Bitte einen Browser zum Öffnen des Shops installieren."
        }
    }
    LaunchedEffect(checking) { if (checking) queued = false }
    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text("Filament Tracker", fontWeight = FontWeight.Bold)
                    Text("Bambu Lab  /  EU-Shop", style = MaterialTheme.typography.labelMedium)
                }
            }, actions = {
                TextButton(enabled = !checking && !queued && watches.any { it.enabled }, onClick = {
                    model.refresh()
                    queued = true
                }) { Text("Prüfen") }
            })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }) { Text("+ Filament", Modifier.padding(16.dp)) }
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Deine Filamente", style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold)
                    Text("${watches.count { it.enabled }} aktiv  /  Prüfung ca. ${intervalText(intervalMinutes)}",
                        color = MaterialTheme.colorScheme.primary)
                    Text("Android kann Prüfungen im Standby verzögern. " +
                        "Verlauf und Auswahl bleiben lokal auf diesem Gerät.",
                        style = MaterialTheme.typography.bodySmall)
                    if (checking) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("EU-Shop wird geprüft ...")
                    } else if (queued) {
                        Text(if (wifiOnly) "Prüfung eingeplant. Wartet ggf. auf WLAN oder Android."
                            else "Prüfung eingeplant. Wartet ggf. auf Internet oder Android.")
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Nur WLAN", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Switch(checked = wifiOnly, onCheckedChange = model::setWifiOnly,
                                enabled = !savingNetwork,
                                modifier = Modifier.semantics { contentDescription = "Nur WLAN" })
                        }
                        Text(if (wifiOnly)
                            "Alle App-Abfragen nur über WLAN. Ohne WLAN warten die Prüfungen. VPN wird nicht verwendet."
                        else "WLAN und mobile Daten erlaubt. Gilt für Prüfungen und das Laden von Varianten.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Prüfintervall", fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ScheduleSettings.OPTIONS.forEach { minutes ->
                                FilterChip(selected = intervalMinutes == minutes, enabled = !savingInterval,
                                    onClick = { model.setIntervalMinutes(minutes) },
                                    label = { Text(intervalLabel(minutes)) })
                            }
                        }
                        Text("Längere Intervalle sparen Akku und Daten, melden Restocks aber später. " +
                            "Android kann Prüfungen zusätzlich verzögern.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { NotificationNotice(onGranted = { model.refresh() }) }
            if (watches.isEmpty()) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Keinen Restock verpassen", style = MaterialTheme.typography.titleLarge)
                        Text("Wähle dein Filament, die Farbe und Spule oder Nachfüllung. " +
                            "Wir melden uns, sobald die ausgewählte Variante verfügbar ist.")
                        Button(onClick = { adding = true }) { Text("Erstes Filament auswählen") }
                    }
                }
            }
            items(watches, key = { it.id }) { watch ->
                WatchCard(watch, intervalMinutes, onToggle = { model.toggle(watch, it) },
                    onRemove = { deleting = watch }, onShop = { openLink(watch.shopUrl) })
            }
            item { Spacer(Modifier.height(90.dp)) }
        }
    }
    if (adding) Picker(model, watches, onDismiss = { adding = false })
    deleting?.let { watch ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Filament entfernen?") },
            text = { Text("${watch.product} / ${watch.label}\n\nAuch der lokale Verlauf wird gelöscht. " +
                "Zum Behalten des Verlaufs stattdessen den Tracking-Schalter ausschalten.") },
            confirmButton = { TextButton(onClick = { model.remove(watch); deleting = null }) { Text("Entfernen") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Abbrechen") } }
        )
    }
    (error ?: linkError)?.let { message ->
        AlertDialog(onDismissRequest = { model.clearError(); linkError = null },
            title = { Text("Aktion nicht möglich") }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { model.clearError(); linkError = null }) { Text("OK") } })
    }
}

@Composable
private fun NotificationNotice(onGranted: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val notifications = remember { StockNotifications(context) }
    var enabled by remember { mutableStateOf(notifications.enabled()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        enabled = notifications.enabled()
        if (enabled) onGranted()
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val wasEnabled = enabled
                enabled = notifications.enabled()
                if (enabled && !wasEnabled) onGranted()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    if (!enabled) Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.secondaryContainer
    )) {
        Column(Modifier.padding(16.dp)) {
            Text("Benachrichtigungen sind ausgeschaltet", fontWeight = FontWeight.Bold)
            Text("Tracking funktioniert weiter, aber Android zeigt keine Verfügbarkeitsmeldung.",
                style = MaterialTheme.typography.bodySmall)
            Row {
                if (Build.VERSION.SDK_INT >= 33) TextButton(onClick = {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text("Erlauben") }
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }) { Text("Einstellungen") }
            }
        }
    }
}

@Composable
private fun WatchCard(
    watch: Watch, intervalMinutes: Int,
    onToggle: (Boolean) -> Unit, onRemove: () -> Unit, onShop: () -> Unit,
) {
    var days by rememberSaveable(watch.id) { mutableStateOf(7) }
    val latest = watch.latest
    val status = when {
        !watch.enabled -> "Tracking pausiert"
        latest == null -> "Erste Prüfung steht aus"
        latest.error != null -> "Prüfung fehlgeschlagen"
        latest.available == true -> "Verfügbar"
        else -> "Ausverkauft"
    }
    val statusColor = when {
        !watch.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        latest?.error != null -> MaterialTheme.colorScheme.error
        latest?.available == true -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(watch.product, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(watch.label, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = watch.enabled, onCheckedChange = onToggle,
                    modifier = Modifier.semantics { contentDescription = "Tracking für ${watch.product}, ${watch.label}" })
            }
            Text(status, color = statusColor, fontWeight = FontWeight.Bold)
            latest?.let {
                Text("Letzte Prüfung: ${formatTime(it.time)}", style = MaterialTheme.typography.labelSmall)
                if (it.error != null) Text(it.error, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                else if (it.available == true) Text(
                    it.quantity?.let { quantity -> "Shop-Menge / Kauflimit: $quantity Stück" }
                        ?: "Verfügbar, aber keine verlässliche Mengenangabe",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "24 h", 7 to "7 Tage", 30 to "30 Tage").forEach { (value, label) ->
                    FilterChip(selected = days == value, onClick = { days = value }, label = { Text(label) })
                }
            }
            HistoryChart(watch.samples, days, intervalMinutes)
            Text("Gemeldete Shop-Menge, kein garantierter Lagerbestand. Kauflimits können die Werte " +
                "begrenzen. Lücken = keine Messung, Fehler oder unbekannte Menge.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onShop) { Text("Im Shop ansehen") }
                TextButton(onClick = onRemove) { Text("Entfernen") }
            }
        }
    }
}

@Composable
private fun HistoryChart(samples: List<Sample>, days: Int, intervalMinutes: Int) {
    val maxGap = 2L * intervalMinutes * 60 * 1000
    val end = System.currentTimeMillis()
    val start = end - days * 24L * 60 * 60 * 1000
    val visible = samples.filter { it.time in start..end }
    val quantities = visible.mapNotNull { it.quantity }
    val max = (quantities.maxOrNull() ?: 1).coerceAtLeast(1)
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    if (visible.isEmpty()) {
        Text("Noch keine Messungen in diesem Zeitraum.", Modifier.padding(vertical = 20.dp))
        return
    }
    Text("Shop-Menge (Stück)  /  0 bis $max", style = MaterialTheme.typography.labelSmall)
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics {
        contentDescription = "Mengenverlauf: ${visible.size} Messungen, " +
            "${visible.count { it.available == true }} verfügbar, " +
            "${visible.count { it.available == false }} ausverkauft, " +
            "${visible.count { it.available == null }} fehlgeschlagen. Höchste Shop-Menge $max."
    }) {
        val inset = 5.dp.toPx()
        val chartHeight = size.height - 2 * inset
        fun point(sample: Sample, quantity: Int): Offset = Offset(
            inset + ((sample.time - start).toDouble() / (end - start) * (size.width - 2 * inset)).toFloat(),
            size.height - inset - (quantity.toFloat() / max * chartHeight)
        )
        for (fraction in listOf(0f, 0.5f, 1f)) {
            val y = inset + fraction * chartHeight
            drawLine(grid, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx())
        }
        visible.forEachIndexed { index, sample ->
            val quantity = sample.quantity ?: return@forEachIndexed
            val position = point(sample, quantity)
            val previous = visible.getOrNull(index - 1)
            // Do not interpolate across failures, pauses or long Android scheduling delays.
            if (previous?.quantity != null && sample.time - previous.time <= maxGap) {
                val old = point(previous, previous.quantity)
                drawLine(color, old, Offset(position.x, old.y), 2.dp.toPx())
                drawLine(color, Offset(position.x, old.y), position, 2.dp.toPx())
            }
            drawCircle(color, 2.5.dp.toPx(), position)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(start), style = MaterialTheme.typography.labelSmall)
        Text(formatTime(end), style = MaterialTheme.typography.labelSmall)
    }
    Text("${visible.count { it.available == true }} von ${visible.count { it.available != null }} " +
        "erfolgreichen Prüfungen verfügbar", style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Picker(model: TrackerViewModel, watches: List<Watch>, onDismiss: () -> Unit) {
    val variants by model.variants.collectAsStateWithLifecycle()
    val loading by model.loading.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("pla-palette") }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(variants) {
        selected = watches.filter { it.enabled }.map { it.id }.toSet()
        query = ""
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Filament auswählen", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Text("EU-Produktlink einfügen oder eine Materialart laden. Anschließend Varianten markieren.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    items(QUICK_FILAMENTS, key = { it.first }) { (material, families) ->
                        Column {
                            Text(material, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(families, key = { it.slug }) { family ->
                                    FilterChip(selected = input == family.slug, enabled = !loading, onClick = {
                                        input = family.slug
                                        model.load(family.slug)
                                    }, label = { Text(family.name) })
                                }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("EU-Produktlink oder Produktkennung") }, singleLine = true, enabled = !loading)
                    }
                    item {
                        Button(onClick = { model.load(input) }, enabled = !loading && input.isNotBlank()) {
                            Text("Varianten laden")
                        }
                    }
                    if (loading) item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                            Text("  Aktuelle Shop-Daten werden geladen ...")
                        }
                    }
                    if (variants.isNotEmpty()) {
                        item { Text(variants.first().product, fontWeight = FontWeight.Bold) }
                        item {
                            OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                                label = { Text("Farbe, Farbcode, Spule oder Nachfüllung suchen") }, singleLine = true)
                        }
                    }
                    items(variants.filter { it.label.contains(query, ignoreCase = true) }, key = { it.id }) { variant ->
                        Row(Modifier.fillMaxWidth().toggleable(
                            value = variant.id in selected, role = Role.Checkbox,
                            onValueChange = { checked ->
                                selected = if (checked) selected + variant.id else selected - variant.id
                            }
                        ).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = variant.id in selected, onCheckedChange = null)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(variant.label, style = MaterialTheme.typography.bodyMedium)
                                Text(if (variant.available) "Verfügbar" else "Ausverkauft",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (variant.available) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    item {
                        Text("Bei der ersten erfolgreichen Prüfung melden wir auch bereits verfügbare Varianten. " +
                            "Danach nur bei erneuter Verfügbarkeit.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss) { Text("Schließen") }
                    Button(enabled = variants.isNotEmpty() && !loading && !saving, onClick = {
                        saving = true
                        model.select(selected.intersect(variants.map { it.id }.toSet()),
                            done = onDismiss, failed = { saving = false })
                    }) { Text("Auswahl speichern") }
                }
            }
        }
    }
}

private fun intervalLabel(minutes: Int): String =
    if (minutes % 60 == 0) "${minutes / 60} Std" else "$minutes Min"

private fun intervalText(minutes: Int): String = when {
    minutes == 60 -> "jede Stunde"
    minutes % 60 == 0 -> "alle ${minutes / 60} Stunden"
    else -> "alle $minutes Minuten"
}

private fun formatTime(time: Long): String = DateTimeFormatter.ofPattern("dd.MM. HH:mm", Locale.GERMAN)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))
