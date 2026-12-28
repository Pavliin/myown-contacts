package app.myown.contacts.ui

import app.myown.contacts.ContactsApp
import app.myown.contacts.R
import app.myown.contacts.sync.Accounts
import app.myown.contacts.sync.SyncFrequency
import app.myown.core.android.ui.SectionHeader
import app.myown.core.android.util.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Réglage de la fréquence de synchro, dans l'écran des réglages. */
@Composable
fun SyncFrequencySetting(app: ContactsApp) {
    val current by app.prefs.frequency.collectAsState()
    Column {
        SectionHeader(tr(R.string.sync_frequency))
        SyncFrequency.entries.forEach { f ->
            Row(
                Modifier.fillMaxWidth().selectable(current == f, role = Role.RadioButton) {
                    app.prefs.setFrequency(f)
                    Accounts.setFrequency(app, f)
                }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = current == f, onClick = null)
                Spacer(Modifier.size(16.dp))
                Text(
                    when (f) {
                        SyncFrequency.MANUAL -> tr(R.string.manual_only)
                        SyncFrequency.HOURS_1 -> tr(R.string.every_hour)
                        else -> tr(R.string.every_x_hours, f.hours)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        Text(
            tr(R.string.changes_on_the_phone_are_sent_right_away),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
