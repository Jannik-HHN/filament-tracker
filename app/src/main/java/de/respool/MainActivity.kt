package de.respool

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.respool.data.FilamentFamily
import de.respool.data.INTERVAL_MS
import kotlinx.coroutines.delay
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.respool.data.QUICK_FILAMENTS
import de.respool.data.ShopVariant
import de.respool.data.Swatch
import de.respool.data.Watch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ReSpoolApplication
        setContent {
            val mode by app.themeSettings.mode.collectAsStateWithLifecycle()
            val dark = mode.isDark()
            // System bar icons must follow the app theme, not only the system setting.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
                onDispose {}
            }
            ReSpoolTheme(dark) { ReSpoolScreen(intent.action == "de.respool.GROUPS") }
        }
    }

    private companion object {
        // Same scrims as androidx.activity's defaults for three-button navigation.
        val LIGHT_SCRIM = AndroidColor.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = AndroidColor.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}

@Composable
private fun ReSpoolLogo() {
    var started by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (started) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!started) {
            started = true
            progress.animateTo(1f, tween(580))
        }
    }
    Image(
        painter = painterResource(R.drawable.ic_respool),
        contentDescription = null, // The adjacent title already announces the app name.
        modifier = Modifier.padding(start = 12.dp).size(40.dp).graphicsLayer {
            rotationZ = -120f * (1f - progress.value)
            scaleX = 0.72f + 0.28f * progress.value
            scaleY = scaleX
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReSpoolScreen(startGroups: Boolean) {
    val application = LocalContext.current.applicationContext as ReSpoolApplication
    val factory = remember(application) { ViewModelProvider.AndroidViewModelFactory(application) }
    val model: ReSpoolViewModel = viewModel(factory = factory)
    val watches by model.watches.collectAsStateWithLifecycle()
    val groups by model.groups.collectAsStateWithLifecycle()
    val activeMembers = remember(groups) { groups.filter { it.enabled }.flatMap { it.members }.toSet() }
    var showGroups by rememberSaveable { mutableStateOf(startGroups) }
    var editor by remember { mutableStateOf<String?>(null) }
    val signedIn by model.cloud.signedIn.collectAsStateWithLifecycle()
    val localChecking by model.checking.collectAsStateWithLifecycle()
    val syncing by model.cloud.checking.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val checking = localChecking || syncing || busy
    val locked = model.cloud.serverMode && !signedIn
    val currentContext = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, signedIn, currentContext) {
        if (signedIn) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.cloud.inAppAlerts.collect { message ->
                android.widget.Toast.makeText(currentContext, message, android.widget.Toast.LENGTH_LONG).show()
                model.refresh()
            }
        }
    }
    LaunchedEffect(lifecycle, signedIn) {
        if (signedIn) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.refresh()
                delay(INTERVAL_MS)
            }
        }
    }
    val error by model.error.collectAsStateWithLifecycle()
    val wifiOnly by model.wifiOnly.collectAsStateWithLifecycle()
    val savingNetwork by model.savingNetwork.collectAsStateWithLifecycle()
    val localInterval by model.intervalMinutes.collectAsStateWithLifecycle()
    val intervalMinutes = if (signedIn) 10 else localInterval
    val savingInterval by model.savingInterval.collectAsStateWithLifecycle()
    val themeMode by application.themeSettings.mode.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(watches) {
        if (watches.none { it.id == expandedId }) expandedId = null
    }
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
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val listState = rememberLazyListState()
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    // Keep the right edge of the interactive chart clear for taps and swipes.
    val chartOpen = !showGroups && expandedId != null
    val scheme = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = scheme.background,
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = { ReSpoolLogo() },
                    title = {
                        Column {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                            Text(when {
                                signedIn -> if (syncing) "Verlauf wird aktualisiert …" else "EU-Shop · Server alle 10 Min"
                                locked -> "Bitte anmelden"
                                checking -> "EU-Shop wird geprüft …"
                                queued -> if (wifiOnly) "Prüfung eingeplant · wartet ggf. auf WLAN"
                                    else "Prüfung eingeplant · wartet ggf. auf Internet"
                                else -> "Bambu Lab · EU-Shop"
                            }, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    actions = {
                        if (chartOpen && !locked && !busy) {
                            IconButton(onClick = { adding = true }) {
                                Icon(painterResource(R.drawable.ic_add), contentDescription = "Filament hinzufügen")
                            }
                        }
                        if (checking) {
                            CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.5.dp)
                        } else {
                            IconButton(enabled = !queued && !locked && (signedIn || watches.any { it.enabled } || groups.any { it.enabled }), onClick = {
                                model.refresh()
                                queued = !signedIn
                            }) { Icon(painterResource(R.drawable.ic_refresh), contentDescription = if (signedIn) "Aktualisieren" else "Jetzt prüfen") }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = scheme.background, scrolledContainerColor = scheme.surfaceContainer),
                    scrollBehavior = scrollBehavior,
                )
                if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        floatingActionButton = {
            if (!locked && !busy && !chartOpen) ExtendedFloatingActionButton(
                onClick = { adding = true }, expanded = fabExpanded,
                modifier = Modifier.semantics { contentDescription = "Filament hinzufügen" },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text("Filament") },
                containerColor = scheme.primary, contentColor = scheme.onPrimary,
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp,
                bottom = padding.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Always present: LazyColumn anchors on the first visible key, so inserting it later would hide it.
            item(key = "overview") {
                if (!locked) Column {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Einzeltracking", "Gruppen").forEachIndexed { index, title ->
                            SegmentedButton(selected = showGroups == (index == 1), onClick = { showGroups = index == 1 },
                                shape = SegmentedButtonDefaults.itemShape(index, 2), colors = segmentColors()) { Text(title) }
                        }
                    }
                    if (!showGroups && watches.isNotEmpty()) Overview(watches)
                }
            }
            if (model.cloud.client != null) item(key = "account") { AccountCard(model, signedIn, busy) }
            item(key = "settings") {
                SettingsCard(signedIn || locked, intervalMinutes, wifiOnly, savingInterval, savingNetwork, themeMode,
                    onInterval = model::setIntervalMinutes, onWifiOnly = model::setWifiOnly,
                    onThemeMode = application.themeSettings::setMode)
            }
            item(key = "notifications") { NotificationNotice(onGranted = { model.refresh() }) }
            if (showGroups && !locked) {
                item {
                    Column {
                        if (groups.isEmpty()) Text("Füge zuerst deine Varianten über „Filament“ hinzu. Kombiniere dann mindestens zwei davon zu einer Gruppe, auch aus verschiedenen Produktreihen.")
                        TextButton(onClick = { editor = "" }, enabled = watches.size >= 2) { Text("Gruppe erstellen") }
                    }
                }
                items(groups, key = { "group-${it.id}" }) { group ->
                    GroupCard(group, watches, model, { editor = group.id }, openLink)
                }
            } else {
                if (!locked && watches.isEmpty()) item(key = "empty") { EmptyState(onAdd = { adding = true }) }
                watches.groupBy { it.product }.forEach { (product, group) ->
                    item(key = "header-$product") { SectionHeader(product, group) }
                    items(group, key = { it.id }) { watch ->
                        WatchCard(watch, intervalMinutes, inActiveGroup = watch.id in activeMembers, expanded = expandedId == watch.id,
                            onCardClick = { expandedId = if (expandedId == watch.id) null else watch.id },
                            onExpanded = { if (signedIn) model.showHistory(watch.id, it) },
                            onToggle = { model.toggle(watch, it) },
                            onRemove = { deleting = watch }, onShop = { openLink(watch.shopUrl) })
                    }
                }
            }
        }
    }
    if (!locked) editor?.let { id ->
        GroupEditor(groups.find { it.id == id }, watches, model) { editor = null }
    }
    if (adding && !locked) Picker(model, watches, onDismiss = { adding = false })
    deleting?.let { watch ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            icon = { ColorSwatch(watch.swatch, size = 36.dp) },
            title = { Text("Filament entfernen?") },
            text = { Text("${watch.product} · ${parseLabel(watch.label).color}\n\nAuch der lokale Verlauf wird " +
                if (signedIn) "gelöscht. Die gemeinsame Shop-Historie bleibt auf dem Server."
                else "gelöscht. Zum Behalten des Verlaufs stattdessen das Tracking pausieren.") },
            confirmButton = {
                TextButton(onClick = { model.remove(watch); deleting = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.error)) { Text("Entfernen") }
            },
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
private fun Overview(watches: List<Watch>) {
    val states = watches.map { it.state() }
    val colors = LocalReSpoolColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("${watches.count { it.enabled }}", "Aktiv", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        StatTile("${states.count { it == StockState.AVAILABLE }}", "Verfügbar", colors.onAvailable, Modifier.weight(1f),
            accent = colors.available)
        StatTile("${states.count { it == StockState.SOLD_OUT }}", "Ausverkauft", colors.onSoldOut, Modifier.weight(1f),
            accent = colors.soldOut)
    }
}

@Composable
private fun StatTile(value: String, label: String, color: Color, modifier: Modifier, accent: Color? = null) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(LocalReSpoolColors.current.card)
        .padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (accent != null) {
                Box(Modifier.size(10.dp).background(accent, CircleShape))
                Spacer(Modifier.width(8.dp))
            }
            Text(value, style = MaterialTheme.typography.headlineSmall, color = color)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsCard(
    server: Boolean, intervalMinutes: Int, wifiOnly: Boolean, savingInterval: Boolean, savingNetwork: Boolean, themeMode: ThemeMode,
    onInterval: (Int) -> Unit, onWifiOnly: (Boolean) -> Unit, onThemeMode: (ThemeMode) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (open) 180f else 0f, label = "settings-arrow")
    val scheme = MaterialTheme.colorScheme
    Card(colors = CardDefaults.cardColors(containerColor = LocalReSpoolColors.current.card),
        shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_tune), contentDescription = null, tint = scheme.primary)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Einstellungen", style = MaterialTheme.typography.titleSmall)
                Text("${intervalSummary(intervalMinutes)} · ${if (wifiOnly) "nur WLAN" else "WLAN + mobil"}",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_expand_more), modifier = Modifier.rotate(rotation),
                contentDescription = if (open) "Einstellungen schließen" else "Einstellungen öffnen")
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HorizontalDivider(color = scheme.outlineVariant)
                if (!server) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Prüfintervall", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ScheduleSettings.OPTIONS.forEachIndexed { index, minutes ->
                            SegmentedButton(
                                selected = intervalMinutes == minutes, enabled = !savingInterval,
                                onClick = { onInterval(minutes) }, icon = {}, colors = segmentColors(),
                                shape = SegmentedButtonDefaults.itemShape(index, ScheduleSettings.OPTIONS.size),
                            ) { Text(intervalLabel(minutes), maxLines = 1) }
                        }
                    }
                    Text("Längere Intervalle sparen Akku und Daten, melden Restocks aber später.",
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Nur WLAN", style = MaterialTheme.typography.labelLarge)
                        Text(if (server) "Gilt für Datenabgleich und Farbmuster. Push kann auch mobil eintreffen."
                            else if (wifiOnly) "Ohne WLAN warten alle Abfragen. VPN wird nicht verwendet."
                            else "Prüfungen und Variantenliste auch über mobile Daten.",
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = wifiOnly, onCheckedChange = onWifiOnly, enabled = !savingNetwork,
                        modifier = Modifier.semantics { contentDescription = "Nur WLAN" })
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Design", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = themeMode == mode, onClick = { onThemeMode(mode) },
                                icon = {}, colors = segmentColors(),
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                            ) { Text(mode.label, maxLines = 1) }
                        }
                    }
                }
                Text(if (server) "Der Server prüft freigegebene Familien alle zehn Minuten."
                    else "Android kann Prüfungen im Standby verzögern. Auswahl und Verlauf bleiben lokal auf diesem Gerät.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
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
    if (!enabled) Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    )) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 6.dp)) {
            Icon(painterResource(R.drawable.ic_notifications_off), contentDescription = null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Benachrichtigungen aus", style = MaterialTheme.typography.titleSmall)
                Text("Tracking läuft weiter, aber Restocks werden nicht gemeldet.",
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.offset(x = (-12).dp)) {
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
}

@Composable
private fun EmptyState(onAdd: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = LocalReSpoolColors.current.card),
        shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.offset(x = 21.dp)) {
                listOf(0x00AE42, 0xFF8E16, 0x0090DA, 0xE24585).forEachIndexed { index, color ->
                    ColorSwatch(Swatch(listOf(color)), Modifier.offset(x = (-14 * index).dp), size = 48.dp)
                }
            }
            Text("Keinen Restock verpassen", style = MaterialTheme.typography.titleLarge)
            Text("Wähle Filament, Farbe und Spule oder Nachfüllung. Sobald die Variante verfügbar ist, " +
                "bekommst du eine Benachrichtigung.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
            Button(onClick = onAdd) { Text("Erstes Filament auswählen") }
        }
    }
}

@Composable
private fun SectionHeader(product: String, group: List<Watch>) {
    val available = group.count { it.state() == StockState.AVAILABLE }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(product, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground)
        Text(if (available > 0) "$available von ${group.size} verfügbar" else "${group.size} Farben",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchCard(
    watch: Watch, intervalMinutes: Int, inActiveGroup: Boolean, expanded: Boolean, onCardClick: () -> Unit,
    onExpanded: (Boolean) -> Unit,
    onToggle: (Boolean) -> Unit, onRemove: () -> Unit, onShop: () -> Unit,
) {
    if (watch.through != null) DisposableEffect(watch.id, expanded) {
        if (expanded) onExpanded(true)
        onDispose { if (expanded) onExpanded(false) }
    }
    var hours by rememberSaveable(watch.id + "-hours") { mutableIntStateOf(7 * 24) }
    val label = remember(watch.label) { parseLabel(watch.label) }
    val state = watch.state()
    val latest = watch.latest
    val scheme = MaterialTheme.colorScheme
    Card(onClick = onCardClick, shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = LocalReSpoolColors.current.card)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ColorSwatch(watch.swatch, size = 42.dp, dimmed = !watch.enabled)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label.color, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (watch.enabled) scheme.onSurface else scheme.onSurfaceVariant)
                Text(listOfNotNull(label.code, label.details.ifEmpty { null }).joinToString(" · ")
                    .ifEmpty { watch.product }, style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(state, text = if (inActiveGroup && !watch.enabled && watch.adminEnabled) "Nur Gruppe" else state.label)
                val stale = watch.through != null && (watch.lastSuccess == null ||
                    System.currentTimeMillis() - watch.lastSuccess > 2 * INTERVAL_MS)
                when {
                    !watch.adminEnabled -> Text("Vom Admin deaktiviert",
                        style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    stale -> Text("Daten veraltet", style = MaterialTheme.typography.labelSmall, color = scheme.error)
                    state == StockState.SOLD_OUT -> {
                        val since = remember(watch, intervalMinutes) { watch.soldOutSince(intervalMinutes) }
                        if (since != null) Text("seit ${formatTime(since)}",
                            style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    }
                }
                val quantity = latest?.quantity
                if (state == StockState.AVAILABLE && quantity != null) {
                    Text("$quantity Stk.", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = scheme.outlineVariant)
                val updated = if (watch.through != null) watch.lastSuccess
                    else watch.samples.lastOrNull { it.available != null }?.time
                updated?.let {
                    Text("Zuletzt aktualisiert am ${formatTime(it)} Uhr",
                        style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
                val ranges = listOf(8 to "8 Std", 24 to "24 Std", 7 * 24 to "7 Tage", 30 * 24 to "30 Tage")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(36.dp)) {
                    ranges.forEachIndexed { index, (value, text) ->
                        SegmentedButton(selected = hours == value, onClick = { hours = value }, icon = {},
                            colors = segmentColors(), contentPadding = PaddingValues(horizontal = 4.dp),
                            shape = SegmentedButtonDefaults.itemShape(index, ranges.size)) {
                            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
                HistoryChart(watch.samples, hours, intervalMinutes)
                latest?.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerHigh)
                    .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Einzeltracking", style = MaterialTheme.typography.labelLarge)
                        Text(if (watch.enabled) "Aktiv · ${intervalSummary(intervalMinutes).replaceFirstChar { it.lowercase() }}"
                            else if (inActiveGroup) "Einzelalarm aus · Gruppenprüfung aktiv"
                            else "Pausiert · Verlauf bleibt erhalten",
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    Switch(checked = watch.enabled, enabled = watch.adminEnabled || watch.enabled, onCheckedChange = onToggle,
                        modifier = Modifier.semantics {
                            contentDescription = "Tracking für ${watch.product}, ${watch.label}"
                        })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = onShop, Modifier.weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 16.dp)) {
                        Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null,
                            Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Im Shop ansehen", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onRemove) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = "Entfernen", tint = scheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun Picker(model: ReSpoolViewModel, watches: List<Watch>, onDismiss: () -> Unit) {
    val variants by model.variants.collectAsStateWithLifecycle()
    val availableFamilies by model.cloud.families.collectAsStateWithLifecycle()
    val proposal by model.proposal.collectAsStateWithLifecycle()
    val groups = if (!model.cloud.serverMode) QUICK_FILAMENTS else availableFamilies.groupBy {
        if (!it.enabled) "Weitere Familien" else it.name.substringBefore(' ')
    }.map { (name, group) -> name to group.map { FilamentFamily(it.name, it.slug) } }
        .sortedBy { it.first == "Weitere Familien" }
    val loading by model.loading.collectAsStateWithLifecycle()
    val swatches by model.swatches.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("pla-palette") }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var saving by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(variants) {
        selected = watches.filter { it.enabled }.map { it.id }.toSet()
        query = ""
    }
    val load = { if (!loading && input.isNotBlank()) model.load(input) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = scheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Schließen")
                    }
                    Text("Filament auswählen", style = MaterialTheme.typography.titleLarge)
                }
                // Horizontal padding per item so the chip rows can scroll edge to edge.
                val inset = Modifier.padding(horizontal = 16.dp)
                LazyColumn(Modifier.weight(1f).testTag("picker-list"),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups, key = { it.first }) { (material, families) ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(material, inset, style = MaterialTheme.typography.labelLarge,
                                color = scheme.onSurfaceVariant)
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(families, key = { it.slug }) { family ->
                                    FilterChip(selected = input == family.slug, enabled = !loading, onClick = {
                                        input = family.slug
                                        model.load(family.slug)
                                    }, label = { Text(family.name) }, shape = RoundedCornerShape(50))
                                }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(value = input, onValueChange = { input = it },
                            modifier = inset.fillMaxWidth().padding(top = 4.dp),
                            label = { Text("EU-Produktlink oder Produktkennung") }, singleLine = true, enabled = !loading,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { load() }),
                            trailingIcon = {
                                IconButton(onClick = load, enabled = !loading && input.isNotBlank()) {
                                    Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = "Varianten laden")
                                }
                            })
                    }
                    if (proposal != null) item {
                        TextButton(onClick = { proposal?.let(model::suggest) }) {
                            Text("Freigabe für $proposal anfragen")
                        }
                    }
                    if (!loading && variants.isEmpty() && proposal == null) item {
                        Text("Wähle eine Filamentfamilie oder füge einen Link aus dem EU-Shop ein. " +
                            "Anschließend die gewünschten Farben markieren.",
                            inset.fillMaxWidth().padding(vertical = 24.dp), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    }
                    if (loading) item {
                        Row(inset.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Aktuelle Shop-Daten werden geladen …", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (variants.isNotEmpty()) {
                        item {
                            Row(inset.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(variants.first().product, Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium)
                                Text("${variants.size} Varianten", style = MaterialTheme.typography.labelMedium,
                                    color = scheme.onSurfaceVariant)
                            }
                        }
                        if (variants.size > 6) item {
                            OutlinedTextField(value = query, onValueChange = { query = it },
                                modifier = inset.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                                placeholder = { Text("Farbe, Farbcode, Spule oder Nachfüllung") })
                        }
                    }
                    items(variants.filter { it.label.contains(query, ignoreCase = true) }, key = { it.id }) { variant ->
                        VariantRow(variant, variant.colorUrl?.let(swatches::get), variant.id in selected, inset) { checked ->
                            selected = if (checked) selected + variant.id else selected - variant.id
                        }
                    }
                    if (variants.isNotEmpty()) item {
                        Text("Du erhältst nur eine Meldung, wenn eine ausverkaufte Variante wieder verfügbar ist.",
                            inset.padding(top = 4.dp),
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
                Surface(color = scheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val ids = variants.map { it.id }.toSet()
                        Text(if (variants.isEmpty()) "Filament laden" else "${selected.count { it in ids }} ausgewählt",
                            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant)
                        Button(enabled = variants.isNotEmpty() && !loading && !saving, onClick = {
                            saving = true
                            model.select(selected.intersect(ids), done = onDismiss, failed = { saving = false })
                        }) { Text("Auswahl speichern") }
                    }
                }
            }
        }
    }
}

@Composable
private fun VariantRow(
    variant: ShopVariant, swatch: Swatch?, checked: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit,
) {
    val label = remember(variant.label) { parseLabel(variant.label) }
    val scheme = MaterialTheme.colorScheme
    val colors = LocalReSpoolColors.current
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(if (checked) scheme.primaryContainer else colors.card)
        .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
        .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ColorSwatch(swatch, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(label.color, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (checked) scheme.onPrimaryContainer else scheme.onSurface)
                label.code?.let {
                    Text("  $it", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                        maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val dot = if (variant.available) colors.onAvailable else colors.onSoldOut
                Box(Modifier.size(7.dp).background(dot, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text(listOf(if (variant.available) "Verfügbar" else "Ausverkauft", label.details)
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
private fun segmentColors() = SegmentedButtonDefaults.colors(
    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    activeBorderColor = MaterialTheme.colorScheme.outline,
    inactiveContainerColor = Color.Transparent,
)

private fun intervalLabel(minutes: Int): String =
    if (minutes % 60 == 0) "${minutes / 60} Std" else "$minutes Min"

private fun intervalSummary(minutes: Int): String = when {
    minutes == 60 -> "Stündlich"
    minutes % 60 == 0 -> "Alle ${minutes / 60} Std"
    else -> "Alle $minutes Min"
}

@Composable
private fun AccountCard(model: ReSpoolViewModel, signedIn: Boolean, busy: Boolean) {
    val sync by model.cloud.lastSync.collectAsStateWithLifecycle()
    val push by model.cloud.pushReady.collectAsStateWithLifecycle()
    val pending by model.cloud.pendingPauses.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) result.data?.let(model::login)
    }
    Card(colors = CardDefaults.cardColors(containerColor = LocalReSpoolColors.current.card)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (signedIn) "Server-Tracking" else "Tracking ohne aktives Handy",
                style = MaterialTheme.typography.titleMedium)
            Text(when {
                !signedIn -> "Beim Anmelden werden Auswahl und Pausen ins Konto übernommen. Die bisherige Historie bleibt lokal."
                pending.isNotEmpty() -> "Lokal stummgeschaltet · Pause wird beim nächsten Abgleich übertragen."
                sync == 0L -> "Erster Datenabgleich läuft …"
                else -> "Synchronisiert ${relativeTime(sync)} · " + if (push) "Push aktiv" else "Push noch nicht aktiv"
            }, style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(enabled = !busy, onClick = {
                    try { login.launch(model.cloud.client!!.login()) }
                    catch (_: ActivityNotFoundException) {
                        android.widget.Toast.makeText(context, "Browser für Anmeldung fehlt.", android.widget.Toast.LENGTH_LONG).show()
                    }
                }) { Text(if (signedIn) "Neu anmelden" else "Anmelden") }
                if (signedIn) TextButton(enabled = !busy, onClick = { model.logout() }) { Text("Abmelden") }
            }
        }
    }
}
