package app.myown.contacts.ui

import app.myown.core.android.util.tr
import app.myown.contacts.R
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.myown.contacts.BuildConfig
import app.myown.contacts.ContactsApp
import app.myown.contacts.sync.Accounts
import app.myown.contacts.sync.CardFiles
import app.myown.core.android.auth.LoginScreen
import app.myown.core.android.ui.MyOwnTheme
import app.myown.core.android.ui.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val permitted = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as ContactsApp
        permitted.value = hasPermission()
        val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permitted.value = hasPermission() }
        setContent {
            MyOwnTheme(app.uiPrefs) {
                val account by app.store.current.collectAsState()
                val ok by permitted
                when {
                    account == null -> LoginScreen(tr(R.string.contacts), Icons.Outlined.Contacts, app.store, app.userAgent, otherServers = "CardDAV")
                    !ok -> PermissionScreen { ask.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }
                    else -> {
                        LaunchedEffect(account) {
                            val a = account!!
                            val host = a.account.serverUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
                            withContext(Dispatchers.IO) { Accounts.ensure(app, "${a.userId}@$host", app.prefs.frequency.value) }
                            Accounts.requestSync(app)
                        }
                        AppNav(app)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permitted.value = hasPermission()
    }

    private fun hasPermission() = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        .all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
}

@androidx.compose.runtime.Composable
private fun AppNav(app: ContactsApp) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    NavHost(nav, startDestination = "main") {
        composable("main") { MainScreen(app, onSettings = { nav.navigate("settings") }) }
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
                        }
                        app.store.clear()
                    }
                },
                extra = { SyncFrequencySetting(app) },
            )
        }
    }
}
