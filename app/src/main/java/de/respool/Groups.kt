package de.respool

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.respool.data.GroupEdit
import de.respool.data.TrackingGroup
import de.respool.data.Watch
import java.util.UUID

@Composable
fun GroupCard(group: TrackingGroup, watches: List<Watch>, model: ReSpoolViewModel,
              edit: () -> Unit, openLink: (String) -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    val members = watches.filter { it.id in group.members }
    val round = members.filter { it.adminEnabled }.mapNotNull { it.latest?.let { sample -> sample.slot ?: sample.time } }.maxOrNull()
    fun status(w: Watch) = w.latest?.takeIf { w.adminEnabled && (it.slot ?: it.time) == round }?.available
    val count = members.count { status(it) == true }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(group.name, style = MaterialTheme.typography.titleLarge)
                    Text(if (group.enabled) "$count von ${group.members.size} verfügbar" else "Gruppe pausiert")
                    if (group.enabled && round != null) {
                        Text("Stand vom ${formatTime(round)} Uhr", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Switch(group.enabled, { model.editGroup(GroupEdit(group.id, group.copy(enabled = it))) },
                    Modifier.semantics { contentDescription = "Gruppenalarm für ${group.name}" })
            }
            if (group.enabled) LinearProgressIndicator({ count.toFloat() / group.members.size }, Modifier.fillMaxWidth())
            members.forEach { watch ->
                Row(Modifier.fillMaxWidth().clickable { openLink(watch.shopUrl) }.padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ColorSwatch(watch.swatch, size = 30.dp)
                    Column(Modifier.weight(1f)) {
                        Text(watch.product, style = MaterialTheme.typography.labelMedium)
                        Text(watch.label, style = MaterialTheme.typography.bodyMedium)
                        if (group.enabled) Text(when (status(watch)) {
                            true -> "Verfügbar"
                            false -> "Ausverkauft"
                            null -> if (watch.adminEnabled) "Keine aktuelle Messung" else "Vom Admin deaktiviert"
                        }, style = MaterialTheme.typography.labelMedium,
                            color = if (status(watch) == true) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("↗")
                }
            }
            Row {
                TextButton(onClick = edit) { Text("Bearbeiten") }
                TextButton(onClick = { deleting = true }) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false },
        title = { Text("„${group.name}“ löschen?") },
        text = { Text("Filamente, Einzelalarme und Verlauf bleiben unverändert.") },
        confirmButton = { TextButton(onClick = {
            deleting = false
            model.editGroup(GroupEdit(group.id))
        }) { Text("Löschen") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Abbrechen") } })
}

@Composable
fun GroupEditor(original: TrackingGroup?, watches: List<Watch>, model: ReSpoolViewModel, close: () -> Unit) {
    val id = remember { original?.id ?: UUID.randomUUID().toString() }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var selected by remember { mutableStateOf(original?.members.orEmpty()) }
    // Keep a group-only selection group-only when adding a new variant.
    var mute by remember { mutableStateOf(original == null || watches.none { it.id in original.members && it.enabled }) }
    var saving by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
                Text(if (original == null) "Neue Gruppe" else "Gruppe bearbeiten",
                    style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { if (it.length <= 80) name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Gruppenname") })
                    Text("Die erste Prüfung nach dem Speichern ist still. Sobald nach einem Ausverkauf alle Varianten zusammen verfügbar sind, erhältst du eine Meldung.")
                    Row(Modifier.fillMaxWidth().toggleable(mute, role = Role.Checkbox) { mute = it },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(mute, null)
                        Text("Einzelalarme für diese Auswahl ausschalten", Modifier.padding(10.dp))
                    }
                    Text(if (mute) "Nur die Gruppen melden sich. Die Einzelalarme bleiben auch nach dem Löschen der Gruppe aus."
                        else "Bestehende Einzelalarme bleiben unverändert. Aktive Varianten melden sich auch einzeln.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("${selected.size} ausgewählt · mindestens 2", style = MaterialTheme.typography.labelLarge)
                    watches.forEach { watch ->
                        val checked = watch.id in selected
                        Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                            selected = if (it) selected + watch.id else selected - watch.id
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Checkbox(checked, null)
                            ColorSwatch(watch.swatch, size = 26.dp)
                            Text("${watch.product} · ${watch.label}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = close) { Text("Abbrechen") }
                    Button(enabled = !saving && selected.size >= 2 && name.isNotBlank(), onClick = {
                        saving = true
                        val group = TrackingGroup(id, name.trim(), selected, original?.enabled ?: true)
                        model.editGroup(GroupEdit(id, group), mute, done = close, failed = { saving = false })
                    }) { Text("Speichern") }
                }
            }
        }
    }
}
