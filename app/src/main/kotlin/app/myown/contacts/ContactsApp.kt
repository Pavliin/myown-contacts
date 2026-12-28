package app.myown.contacts

import app.myown.core.android.util.Tr
import android.app.Application
import android.content.Context
import app.myown.contacts.sync.SyncFailure
import app.myown.contacts.sync.SyncFrequency
import app.myown.contacts.sync.SyncStatus
import app.myown.core.android.auth.AccountStore
import app.myown.core.android.ui.UiPrefs
import app.myown.core.dav.AddressBookInfo
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

class ContactsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Tr.init(this)
    }

    val userAgent by lazy { "MyOwn Contacts/${BuildConfig.VERSION_NAME} (Android)" }
    val store by lazy { AccountStore(this, userAgent) }
    val uiPrefs by lazy { UiPrefs(this) }
    val prefs by lazy { SyncPrefs(this) }
    /** État de la dernière synchro, partagé entre l'adaptateur de synchro et l'écran. */
    val status by lazy { MutableStateFlow(prefs.loadStatus()) }
    /** Appli affichée : l'erreur se voit à l'écran, pas besoin de notification. */
    @Volatile var visible = false
}

/**
 * Réglages de synchro : carnets connus et choisis, carnet des nouveaux contacts, jetons de synchro.
 * Les jetons (`sync-token`) sont propres à chaque carnet : on ne retélécharge que ce qui a changé.
 */
class SyncPrefs(context: Context) {
    private val p = context.getSharedPreferences("contacts_sync", Context.MODE_PRIVATE)

    val books = MutableStateFlow(loadBooks())
    val enabled = MutableStateFlow(p.getStringSet("enabled", null)?.toSet())
    val defaultBook = MutableStateFlow(p.getString("default", null))
    /** Fréquence de la synchro périodique. */
    val frequency = MutableStateFlow(SyncFrequency.fromHours(p.getInt("frequency", SyncFrequency.DEFAULT.hours)))

    /** Carnets synchronisés : par défaut tous ceux de l'utilisateur, sauf le carnet « Comptes » de l'instance. */
    fun enabledUrls(): Set<String> = enabled.value ?: books.value.filter { !it.isSystem }.map { it.url }.toSet()

    /** Carnet où vont les contacts créés sur le téléphone : choisi, sinon « Contacts », sinon le premier modifiable. */
    fun defaultBookUrl(): String? {
        val writable = books.value.filter { it.writable && it.url in enabledUrls() }
        return defaultBook.value?.takeIf { d -> writable.any { it.url == d } }
            ?: writable.firstOrNull { it.url.trimEnd('/').endsWith("/contacts") }?.url
            ?: writable.firstOrNull()?.url
    }

    fun setBooks(list: List<AddressBookInfo>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("url", it.url).put("name", it.displayName).put("writable", it.writable)
                .put("owner", it.ownerDisplayName).put("shared", it.isShared).put("system", it.isSystem))
        }
        p.edit().putString("books", arr.toString()).apply()
        books.value = list
    }

    fun setEnabled(url: String, on: Boolean) {
        val s = enabledUrls().toMutableSet().apply { if (on) add(url) else remove(url) }
        p.edit().putStringSet("enabled", s).apply()
        enabled.value = s
    }

    fun setDefault(url: String) { p.edit().putString("default", url).apply(); defaultBook.value = url }

    fun setFrequency(f: SyncFrequency) { p.edit().putInt("frequency", f.hours).apply(); frequency.value = f }

    fun token(url: String): String? = p.getString("token:$url", null)
    fun setToken(url: String, token: String?) { p.edit().putString("token:$url", token).apply() }

    /**
     * Cartes reçues mais pas enregistrées, par carnet. Le jeton de synchro avance quand même : le serveur
     * ne les signalera plus, c'est à nous de les redemander.
     */
    fun retry(url: String): Set<String> = p.getStringSet("retry:$url", null)?.toSet().orEmpty()
    fun setRetry(url: String, hrefs: Set<String>) { p.edit().putStringSet("retry:$url", hrefs).apply() }

    /** Autorisation des notifications demandée une seule fois. */
    var askedNotifications: Boolean
        get() = p.getBoolean("askedNotifications", false)
        set(v) { p.edit().putBoolean("askedNotifications", v).apply() }

    /** Dernier état connu, gardé d'un lancement à l'autre (la synchro tourne souvent appli fermée). */
    fun saveStatus(s: SyncStatus) {
        p.edit().putLong("lastSuccess", s.lastSuccess ?: 0).putInt("contacts", s.contacts ?: -1)
            .putString("lastChanges", s.lastChanges).putString("error", s.error)
            .putBoolean("signIn", s.signInNeeded).putString("failures", SyncFailure.toJson(s.failures)).apply()
    }

    fun loadStatus() = SyncStatus(
        lastSuccess = p.getLong("lastSuccess", 0).takeIf { it > 0 },
        contacts = p.getInt("contacts", -1).takeIf { it >= 0 },
        lastChanges = p.getString("lastChanges", null),
        error = p.getString("error", null),
        signInNeeded = p.getBoolean("signIn", false),
        failures = SyncFailure.fromJson(p.getString("failures", null)),
    )

    fun clear() {
        p.edit().clear().apply()
        books.value = emptyList(); enabled.value = null; defaultBook.value = null; frequency.value = SyncFrequency.DEFAULT
    }

    private fun loadBooks(): List<AddressBookInfo> = runCatching {
        val arr = JSONArray(p.getString("books", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            AddressBookInfo(o.getString("url"), o.getString("name"), null, o.getBoolean("writable"),
                o.optString("owner").ifEmpty { null }, o.optBoolean("shared"), o.optBoolean("system"))
        }
    }.getOrDefault(emptyList())
}
