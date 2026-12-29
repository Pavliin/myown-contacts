package app.myown.contacts.ui

import app.myown.core.android.util.tr
import app.myown.contacts.R
import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.myown.contacts.BuildConfig
import app.myown.contacts.ContactsApp
import app.myown.contacts.sync.Accounts
import app.myown.contacts.sync.CardFiles
import app.myown.contacts.sync.ReconnectNotice
import app.myown.contacts.sync.SyncStatus
import app.myown.core.android.auth.LoginScreen
import app.myown.core.android.ui.MyOwnTheme
import app.myown.core.android.ui.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val permitted = mutableStateOf(false)
    /** Reconnexion demandée : l'écran de connexion passe devant, sans rien retirer du téléphone. */
    private val signIn = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as ContactsApp
        permitted.value = hasPermission()
        if (savedInstanceState == null) signIn.value = wantsSignIn(intent) else signIn.value = savedInstanceState.getBoolean("signIn")
        val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {} // un refus ne change rien d'autre
        val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permitted.value = hasPermission() }
        setContent {
            MyOwnTheme(app.uiPrefs) {
                val account by app.store.current.collectAsState()
                val ok by permitted
                val again by signIn
                // Nouveau mot de passe enregistré : on referme l'écran de connexion.
                val known = remember { mutableStateOf(account) }
                LaunchedEffect(account) { if (account != known.value) { known.value = account; signIn.value = false } }
                when {
                    account != null && again -> {
                        BackHandler { signIn.value = false }
                        LoginScreen(tr(R.string.contacts), Icons.Outlined.Contacts, app.store, app.userAgent, defaultServer = account!!.account.serverUrl, otherServers = "CardDAV")
                    }
                    account == null -> LoginScreen(tr(R.string.contacts), Icons.Outlined.Contacts, app.store, app.userAgent, otherServers = "CardDAV")
                    !ok -> PermissionScreen { ask.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }
                    else -> {
                        LaunchedEffect(account) {
                            val a = account!!
                            val host = a.account.serverUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
                            val name = "${a.userId}@$host"
                            withContext(Dispatchers.IO) {
                                // Reconnecté avec un autre compte : rien de l'ancien ne doit servir au nouveau.
                                if (Accounts.current(app).let { it != null && it.name != name }) { CardFiles(app).clear(); app.prefs.clear() }
                                Accounts.ensure(app, name, app.prefs.frequency.value)
                            }
                            Accounts.requestSync(app)
                            if (Build.VERSION.SDK_INT >= 33 && !app.prefs.askedNotifications) {
                                app.prefs.askedNotifications = true
                                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        AppNav(app, onSignIn = { signIn.value = true })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permitted.value = hasPermission()
    }

    override fun onStart() { super.onStart(); (application as ContactsApp).visible = true }
    override fun onStop() { (application as ContactsApp).visible = false; super.onStop() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putBoolean("signIn", signIn.value) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (wantsSignIn(intent)) signIn.value = true }

    /** Ouverte par la notification, et la synchro n'a pas réussi depuis. */
    private fun wantsSignIn(intent: Intent?) =
        intent?.getBooleanExtra(ReconnectNotice.EXTRA, false) == true && (application as ContactsApp).status.value.signInNeeded

    private fun hasPermission() = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        .all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
}

@androidx.compose.runtime.Composable
private fun AppNav(app: ContactsApp, onSignIn: () -> Unit) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    NavHost(nav, startDestination = "main") {
        composable("main") { MainScreen(app, onSettings = { nav.navigate("settings") }, onFailures = { nav.navigate("failures") }, onSignIn = onSignIn) }
        composable("failures") {
            val status by app.status.collectAsState()
            FailuresScreen(status.failures, onBack = { nav.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(
                app.store, app.uiPrefs, BuildConfig.VERSION_NAME,
                onBack = { nav.popBackStack() },
                onLogout = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            Accounts.remove(app) // Android efface les contacts du compte
                            CardFiles(app).clear()
                            app.prefs.clear()
                            ReconnectNotice.clear(app)
                            app.status.value = SyncStatus()
                        }
                        app.store.clear()
                    }
                },
                extra = { SyncFrequencySetting(app) },
            )
        }
    }
}
