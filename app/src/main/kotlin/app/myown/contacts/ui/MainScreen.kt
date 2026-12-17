package app.myown.contacts.ui

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.provider.ContactsContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.myown.contacts.ContactsApp
import app.myown.contacts.sync.Accounts
import app.myown.contacts.sync.AUTHORITY
import app.myown.core.android.ui.SectionHeader
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(app: ContactsApp, onSettings: () -> Unit) {
    val context = LocalContext.current
    val status by app.status.collectAsState()
    val books by app.prefs.books.collectAsState()
    val enabled by app.prefs.enabled.collectAsState()
    val defaultBook by app.prefs.defaultBook.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var pending by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    // Synchro lancée par Android (périodique ou après une modification) : on suit son état.
    // isSyncPending reste vrai tant qu'une synchro périodique est planifiée : seule l'activité compte.
    DisposableEffect(Unit) {
        fun refresh() { pending = Accounts.current(app)?.let { ContentResolver.isSyncActive(it, AUTHORITY) } == true }
        refresh()
        val handle = ContentResolver.addStatusChangeListener(ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE) { refresh() }
        onDispose { ContentResolver.removeStatusChangeListener(handle) }
    }
    val busy = status.running || pending

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Contacts") },
            actions = { IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Réglages") } },
        )
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                // État de la synchro.
                Card(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (status.error != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when { busy -> Icons.Outlined.Sync; status.error != null -> Icons.Outlined.CloudOff; else -> Icons.Outlined.CloudDone },
                                null,
                            )
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    when {
                                        busy -> "Synchronisation…"
                                        status.error != null -> status.error!!
                                        status.lastSuccess != null -> "Synchronisé " + since(status.lastSuccess!!, now)
                                        else -> "Pas encore synchronisé"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                val detail = listOfNotNull(
                                    status.contacts?.let { "$it contact${if (it > 1) "s" else ""} sur le téléphone" },
                                    status.lastChanges,
                                ).joinToString(" · ")
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { Accounts.requestSync(app) }, enabled = !busy) { Text("Synchroniser") }
                            Button(onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI))
                                } catch (_: ActivityNotFoundException) {}
                            }) { Text("Ouvrir mes contacts") }
                        }
                    }
                }

                SectionHeader("Carnets d'adresses")
                if (books.isEmpty()) {
                    Text(
                        if (busy) "Recherche de vos carnets…" else "Aucun carnet trouvé pour l'instant.",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val on = enabled ?: books.filter { !it.isSystem }.map { it.url }.toSet()
                books.forEach { b ->
                    val checked = b.url in on
                    ListItem(
                        leadingContent = { Icon(if (b.isSystem) Icons.Outlined.People else Icons.Outlined.Contacts, null) },
                        headlineContent = { Text(b.label) },
                        supportingContent = {
                            val parts = listOfNotNull(
                                if (b.url.contains("z-server-generated--system")) "Toutes les personnes de votre Nextcloud" else null,
                                if (b.url.contains("contactsinteraction")) "Ajoutés automatiquement par Nextcloud" else null,
                                if (b.isShared && !b.isSystem) "Partagé par ${b.ownerDisplayName ?: "un autre compte"}" else null,
                                if (!b.writable) "lecture seule" else null,
                            )
                            if (parts.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!b.writable) { Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp)); Spacer(Modifier.size(4.dp)) }
                                Text(parts.joinToString(" · "))
                            }
                        },
                        trailingContent = { Switch(checked, { app.prefs.setEnabled(b.url, it); Accounts.requestSync(app) }) },
                        modifier = Modifier.clickable { app.prefs.setEnabled(b.url, !checked); Accounts.requestSync(app) },
                    )
                }

                // Carnet des contacts créés sur le téléphone.
                val writable = books.filter { it.writable && it.url in on }
                if (writable.size > 1) {
                    var menu by remember { mutableStateOf(false) }
                    val current = app.prefs.defaultBookUrl().also { defaultBook } // relu quand le choix change
                    Box {
                        ListItem(
                            leadingContent = { Icon(Icons.Outlined.PersonAdd, null) },
                            headlineContent = { Text("Nouveaux contacts") },
                            supportingContent = { Text("Enregistrés dans « ${writable.firstOrNull { it.url == current }?.label ?: "—"} »") },
                            modifier = Modifier.clickable { menu = true },
                        )
                        DropdownMenu(menu, { menu = false }) {
                            writable.forEach { w -> DropdownMenuItem(text = { Text(w.label) }, onClick = { app.prefs.setDefault(w.url); menu = false }) }
                        }
                    }
                }

                Text(
                    "Les contacts de votre serveur apparaissent dans l'appli Contacts du téléphone, sous le compte « MyOwn », " +
                        "et donc aussi pour les appels, les SMS et vos messageries. Une modification faite d'un côté arrive de l'autre. " +
                        "Pour créer un contact sur le serveur depuis le téléphone, choisissez le compte MyOwn à l'enregistrement.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Accès aux contacts refusé ou pas encore demandé. */
@Composable
fun PermissionScreen(onAsk: () -> Unit) {
    Scaffold { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Outlined.Contacts, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Accès aux contacts", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                "Pour ranger les contacts de votre serveur dans le carnet d'adresses du téléphone, l'appli a besoin d'y accéder. " +
                    "Elle ne touche qu'à ses propres contacts (compte « MyOwn ») : ceux de Google ou de la carte SIM ne sont ni lus ni envoyés.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onAsk) { Text("Autoriser l'accès") }
        }
    }
}

/** « à l'instant », « il y a 5 min », « il y a 3 h », « hier à 18:02 », « le 12 déc. à 09:30 ». */
private fun since(t: Long, now: Long): String {
    val min = (now - t) / 60_000
    val at = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault())
    val today = java.time.LocalDate.now()
    val hm = at.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    return when {
        min < 1 -> "à l'instant"
        min < 60 -> "il y a $min min"
        at.toLocalDate() == today -> "il y a ${min / 60} h"
        at.toLocalDate() == today.minusDays(1) -> "hier à $hm"
        else -> "le " + at.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.FRENCH)) + " à $hm"
    }
}
