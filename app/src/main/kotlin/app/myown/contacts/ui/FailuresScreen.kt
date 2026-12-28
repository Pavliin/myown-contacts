package app.myown.contacts.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.myown.contacts.R
import app.myown.contacts.sync.SyncFailure
import app.myown.core.android.util.tr

/** Les contacts restés en échec à la dernière synchro, et pourquoi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FailuresScreen(failures: List<SyncFailure>, onBack: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr(R.string.contacts_not_synced)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(app.myown.core.android.R.string.core_back)) } },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                Text(
                    tr(if (failures.isEmpty()) R.string.everything_is_synced else R.string.each_sync_tries_them_again),
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(failures) { f ->
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.SyncProblem, tr(R.string.not_synced), tint = MaterialTheme.colorScheme.error) },
                    overlineContent = { Text(tr(if (f.sending) R.string.to_the_server else R.string.to_the_phone)) },
                    headlineContent = { Text(f.name) },
                    supportingContent = { Text(f.message()) },
                    // Icône, nom et raison lus d'un coup par un lecteur d'écran.
                    modifier = Modifier.widthIn(max = 640.dp).semantics(mergeDescendants = true) {},
                )
            }
        }
    }
}
