package app.myown.contacts.sync

import app.myown.core.android.util.tr
import app.myown.core.android.util.trn
import app.myown.contacts.R
import android.accounts.Account
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.Context
import android.content.SyncResult
import android.os.Bundle
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import app.myown.contacts.ContactsApp
import app.myown.contacts.SyncPrefs
import app.myown.core.dav.AddressBookInfo
import app.myown.core.dav.CalendarObject
import app.myown.core.dav.CardDavClient
import app.myown.core.dav.DavException
import app.myown.core.ical.ICalText
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Résumé de la dernière synchro, affiché par l'appli. */
data class SyncStatus(
    val running: Boolean = false,
    val lastSuccess: Long? = null,
    val error: String? = null,
    val contacts: Int? = null,
    val lastChanges: String? = null,
    /** Contacts restés en échec à la dernière synchro ; vide quand tout est passé. */
    val failures: List<SyncFailure> = emptyList(),
    /** L'accès a été refusé : l'appli propose de se reconnecter. */
    val signInNeeded: Boolean = false,
)

/**
 * Copie locale des vCard telles que le serveur les a renvoyées. C'est elle qu'on modifie à
 * l'envoi : tout ce que le téléphone ne sait pas afficher y est conservé.
 */
class CardFiles(context: Context) {
    private val dir = File(context.filesDir, "cards").apply { mkdirs() }
    private fun file(href: String) = File(dir, MessageDigest.getInstance("SHA-1").digest(href.toByteArray()).joinToString("") { "%02x".format(it) } + ".vcf")
    fun read(href: String): String? = file(href).takeIf { it.exists() }?.readText()
    fun write(href: String, text: String) = file(href).writeText(text)
    fun delete(href: String) { file(href).delete() }
    fun clear() { dir.listFiles()?.forEach { it.delete() } }
}

/**
 * Une synchro complète : d'abord on envoie ce qui a changé sur le téléphone, puis on récupère ce
 * qui a changé sur le serveur.
 *
 * - Envoi conditionnel (`If-Match`) ; si la carte a changé entre-temps (412), on relit la version
 *   du serveur et on y réapplique les champs du téléphone : rien de ce que le serveur avait ajouté
 *   (catégories, champs inconnus, autre téléphone) n'est perdu.
 * - Carnet en lecture seule (partagé sans droit d'écriture, carnet « Comptes ») : une modification
 *   faite sur le téléphone est annulée par la version du serveur.
 * - Carnet décoché dans l'appli : ses modifications en attente sont envoyées, puis ses fiches quittent
 *   le téléphone. Rien n'est supprimé sur le serveur. Une fiche dont l'envoi échoue reste jusqu'au prochain essai.
 * - Carnet disparu du serveur (supprimé, ou partage retiré) : ses fiches quittent le téléphone, sauf
 *   celles modifiées et pas encore envoyées, qui rejoignent le carnet des nouveaux contacts.
 * - Une erreur sur une fiche n'arrête pas les autres : voir [SyncFailure]. La fiche est réessayée à chaque synchro.
 */
class ContactsSyncer(
    private val local: PhoneBook,
    private val card: CardDavClient,
    private val prefs: SyncPrefs,
    private val files: CardFiles,
) {
    private var uploaded = 0
    private var downloaded = 0
    private var removed = 0
    private val failures = LinkedHashMap<String, SyncFailure>()

    suspend fun run(): SyncStatus {
        local.ensureVisible()
        groupChanges()
        complete()

        var books = card.listAddressBooks()
        if (books.none { it.writable && !it.isSystem }) {
            // Compte jamais ouvert sur le web : Nextcloud n'a pas encore créé « Contacts ».
            card.createAddressBook("contacts", tr(R.string.contacts))
            books = card.listAddressBooks()
        }
        prefs.setBooks(books)
        val enabled = books.filter { it.url in prefs.enabledUrls() }
        val defaultUrl = prefs.defaultBookUrl()
        retire(books, enabled.map { it.url }.toSet(), books.firstOrNull { it.url == defaultUrl })

        for (book in enabled) {
            // Contacts créés sur le téléphone alors qu'aucun carnet modifiable n'est choisi : on les laisse en attente.
            for (raw in local.dirty()) if (raw.book == book.url || (raw.book == null && book.url == defaultUrl)) attempt(raw) { send(raw, book) }
            download(book)
        }
        local.tidyGroups()
        return SyncStatus(
            lastSuccess = System.currentTimeMillis(), contacts = local.all().count { !it.deleted },
            lastChanges = listOfNotNull(
                downloaded.takeIf { it > 0 }?.let { trn(R.plurals.x_received, it, it) },
                uploaded.takeIf { it > 0 }?.let { trn(R.plurals.x_sent, it, it) },
                removed.takeIf { it > 0 }?.let { trn(R.plurals.x_removed, it, it) },
            ).joinToString(", ").ifEmpty { null },
            failures = failures.values.toList(),
        )
    }

    /** Groupe supprimé sur le téléphone : ses anciens membres sont à envoyer, sans lui. */
    private fun groupChanges() {
        val gone = local.deletedGroups().toSet()
        if (gone.isNotEmpty()) for (raw in local.all()) {
            if (raw.dirty || !raw.complete || raw.href == null) continue
            val had = files.read(raw.href)?.let { runCatching { Cards.read(it).extras.groups }.getOrNull() }.orEmpty().filter { it in gone }
            if (had.isNotEmpty() && !local.read(raw, "", null).extras.groups.containsAll(had)) local.markDirty(raw.id)
        }
        local.applyGroupChanges()
    }

    /** Après une mise à jour de l'appli : les groupes, dates et relations déjà reçus du serveur sont ajoutés aux fiches. */
    private fun complete() {
        for (raw in local.all()) {
            if (raw.complete || raw.dirty || raw.href == null || raw.book == null) continue
            val card = files.read(raw.href)?.let { runCatching { Cards.read(it) }.getOrNull() } ?: continue
            try {
                if (card.extras.isEmpty) local.markClean(raw.id, raw.href, raw.book, raw.etag) else local.upsert(raw, raw.href, raw.book, raw.etag, card)
            } catch (e: Exception) {
                if (SyncFailure.stopsEverything(e)) throw e
                Log.w(TAG, "mise à niveau : ${raw.href}", e) // réessayée à la synchro suivante
            }
        }
    }

    /** Envoie une fiche ; faux si elle a échoué (elle reste alors marquée modifiée, donc à renvoyer). */
    private suspend fun attempt(raw: LocalRaw, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        if (SyncFailure.stopsEverything(e)) throw e
        Log.w(TAG, "envoi : ${raw.href ?: raw.id}", e)
        val name = runCatching { local.read(raw, "", null).contact.displayName }.getOrNull()?.ifEmpty { null }
            ?: raw.href?.let(files::read)?.let(::nameIn) ?: raw.href?.let(::fileName).orEmpty()
        failures[raw.href ?: "${raw.id}"] = SyncFailure.of(name, e, sending = true)
        false
    }

    /** Fiches des carnets décochés ou disparus : elles quittent le téléphone, leurs modifications partent d'abord. */
    private suspend fun retire(books: List<AddressBookInfo>, enabledUrls: Set<String>, fallback: AddressBookInfo?) {
        for (raw in local.all()) {
            if (raw.book == null || raw.book in enabledUrls) continue
            val book = books.firstOrNull { it.url == raw.book }
            prefs.setToken(raw.book, null)
            prefs.setRetry(raw.book, emptySet())
            if (raw.dirty && book?.writable == true) {
                if (!attempt(raw) { send(raw, book) }) continue
            } else if (raw.dirty && !raw.deleted && book == null) {
                // Nouvelle carte, avec tout ce que contenait l'ancienne. Aucun carnet pour l'accueillir : elle attend.
                if (fallback != null) attempt(raw) {
                    send(raw.copy(href = null, etag = null), fallback, raw.href?.let(files::read))
                    raw.href?.let(files::delete)
                }
                continue
            }
            local.delete(raw.id)
            raw.href?.let(files::delete)
        }
    }

    private suspend fun send(raw: LocalRaw, book: AddressBookInfo, original: String? = raw.href?.let(files::read)) {
        val href = raw.href
        if (!book.writable) {
            // Lecture seule : on remet la version du serveur.
            if (href == null) return local.delete(raw.id)
            val server = card.get(href)
            if (server == null) { local.delete(raw.id); files.delete(href) } else {
                val contact = Cards.read(server.first)
                local.upsert(raw, href, book.url, server.second, contact)
                files.write(href, server.first)
            }
            return
        }
        if (raw.deleted) {
            if (href != null) {
                try {
                    card.delete(href, raw.etag)
                } catch (e: DavException) {
                    if (e.code != 412) throw e
                    // Modifiée ailleurs entre-temps : on la garde, avec la version du serveur.
                    card.get(href)?.let { (text, etag) ->
                        local.upsert(raw, href, book.url, etag, Cards.read(text)); files.write(href, text); downloaded++
                        return
                    }
                }
                files.delete(href)
            }
            local.delete(raw.id); uploaded++
            return
        }
        val before = original?.let { runCatching { Cards.read(it) }.getOrNull() }
        var contact = local.read(raw, before?.contact?.uid ?: java.util.UUID.randomUUID().toString(), before?.contact?.photo)
        // Android recompose le nom affiché à partir des parties (« Dr Claire Martin ») : si les
        // parties n'ont pas changé, le nom affiché (FN) d'origine reste celui de la vCard.
        if (before != null && contact.contact.name == before.contact.name) contact = contact.copy(contact = contact.contact.copy(formattedName = before.contact.formattedName))
        val upgrade = before != null && !raw.complete
        if (upgrade) contact = contact.copy(extras = before!!.extras)
        val target = href ?: "${book.url.toHttpUrl().encodedPath.trimEnd('/')}/${safeName(contact.contact.uid)}.vcf"
        var text = Cards.write(contact, original)
        var merged = false
        var etag = try {
            card.put(target, text, if (href == null) null else raw.etag)
        } catch (e: DavException) {
            // 412 : modifiée ailleurs depuis la dernière synchro. 404 : supprimée ailleurs (selon les serveurs).
            if (e.code != 412 && e.code != 404) throw e
            // Fusion à trois, champ par champ. Supprimée du serveur : la modification du téléphone l'emporte.
            val server = card.get(target)
            if (server == null && e.code == 404 && href == null) throw e
            val serverContact = server?.let { runCatching { Cards.read(it.first) }.getOrNull() }
            val result = if (before != null && serverContact != null) Cards.merge(before, contact, serverContact) else contact
            merged = server != null
            text = Cards.write(result, server?.first ?: original)
            card.put(target, text, server?.second)
        }
        if (etag == null) {
            // Le serveur a réécrit la carte (normalisation) : on garde sa version.
            card.get(target)?.let { (t, e) -> text = t; etag = e }
        }
        // Après une fusion, le téléphone reçoit aussi les changements venus du serveur.
        if (merged || upgrade) local.upsert(raw, target, book.url, etag, Cards.read(text))
        else local.markClean(raw.id, target, book.url, etag)
        files.write(target, text)
        uploaded++
    }

    private suspend fun download(book: AddressBookInfo) {
        val result = card.sync(book.url, prefs.token(book.url))
        val changedHrefs = result.changed.map { it.href }.toSet()
        if (result.fullResync) {
            // Synchro complète : tout ce qui n'est plus sur le serveur part du téléphone.
            for (raw in local.all()) if (raw.book == book.url && raw.href != null && raw.href !in changedHrefs) forget(raw.href)
        }
        result.deletedHrefs.forEach(::forget)

        // Cartes en échec la dernière fois et que le serveur ne signale plus : on les redemande.
        val waiting = prefs.retry(book.url) - changedHrefs - result.deletedHrefs.toSet()
        val again = try {
            card.multiget(book.url, waiting.toList()).also { found -> (waiting - found.map { it.href }.toSet()).forEach(::forget) }
        } catch (e: DavException) {
            if (SyncFailure.stopsEverything(e)) throw e
            waiting.map { CalendarObject(it, null, null) }
        }

        val retry = mutableSetOf<String>()
        for (obj in result.changed + again) {
            try {
                receive(book, obj)
            } catch (e: Exception) {
                if (SyncFailure.stopsEverything(e)) throw e
                Log.w(TAG, "réception : ${obj.href}", e)
                retry += obj.href
                val name = obj.data?.let(::nameIn) ?: files.read(obj.href)?.let(::nameIn) ?: fileName(obj.href)
                failures[obj.href] = if (e is UnreadableCard) SyncFailure(name, SyncFailure.Reason.UNREADABLE, sending = false) else SyncFailure.of(name, e, sending = false)
            }
        }
        prefs.setRetry(book.url, retry)
        prefs.setToken(book.url, result.newToken)
    }

    /** Carte supprimée du serveur. Modifiée sur le téléphone, la fiche reste : elle sera recréée avec tous ses champs. */
    private fun forget(href: String) {
        val raw = local.byHref(href)
        if (raw?.dirty == true && !raw.deleted) return
        if (raw != null) { local.delete(raw.id); removed++ }
        files.delete(href)
    }

    private fun receive(book: AddressBookInfo, obj: CalendarObject) {
        val existing = local.byHref(obj.href)
        if (existing != null && existing.etag != null && existing.etag == obj.etag) return // notre propre envoi
        if (existing?.dirty == true) return // modifié sur le téléphone pendant la synchro : partira au prochain tour
        val data = obj.data ?: throw UnreadableCard(null)
        val contact = try { Cards.read(data) } catch (e: Exception) { throw UnreadableCard(e) }
        local.upsert(existing, obj.href, book.url, obj.etag, contact)
        files.write(obj.href, data)
        downloaded++
    }

    private class UnreadableCard(cause: Exception?) : Exception("vCard illisible", cause)

    /** Nom d'une carte, même quand le reste est illisible. */
    private fun nameIn(text: String): String? = Regex("""(?im)^(?:[\w-]+\.)?FN[^:\r\n]*:(.+)$""").find(text)?.let { ICalText.unescape(it.groupValues[1]).trim().ifEmpty { null } }
    private fun fileName(href: String) = href.trimEnd('/').substringAfterLast('/').removeSuffix(".vcf")

    /** Nom de fichier sûr pour une nouvelle carte (l'UID d'un autre logiciel peut contenir n'importe quoi). */
    private fun safeName(uid: String) = if (uid.matches(Regex("[A-Za-z0-9._-]{1,120}"))) uid else java.util.UUID.randomUUID().toString()

    companion object { const val TAG = "MyOwnContacts" }
}

class ContactsSyncService : Service() {
    private val adapter by lazy { Adapter(applicationContext) }
    override fun onBind(intent: Intent?): IBinder = adapter.syncAdapterBinder

    private class Adapter(context: Context) : AbstractThreadedSyncAdapter(context, true, false) {
        override fun onPerformSync(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, syncResult: SyncResult) {
            val app = context.applicationContext as ContactsApp
            app.status.value = app.status.value.copy(running = true)
            try {
                val dav = app.store.client() ?: throw IOException(tr(R.string.no_account_signed_in))
                val local = LocalContacts(provider, account, context.resources)
                val status = runBlocking { ContactsSyncer(local, CardDavClient(dav), app.prefs, CardFiles(context)).run() }
                app.status.value = status.also(app.prefs::saveStatus)
                ReconnectNotice.clear(context)
            } catch (e: DavException) {
                Log.w(ContactsSyncer.TAG, "synchro", e)
                if (e.code == 401) {
                    syncResult.stats.numAuthExceptions++
                    if (!app.visible) ReconnectNotice.show(context)
                } else syncResult.stats.numIoExceptions++
                fail(app, if (e.code == 401) tr(R.string.access_denied_sign_in_again) else tr(R.string.server_error_x, e.code), signIn = e.code == 401)
            } catch (e: IOException) {
                Log.w(ContactsSyncer.TAG, "synchro", e)
                syncResult.stats.numIoExceptions++
                fail(app, tr(R.string.server_unreachable))
            } catch (e: Exception) {
                Log.e(ContactsSyncer.TAG, "synchro", e)
                syncResult.databaseError = true
                fail(app, tr(R.string.error_x, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private companion object {
        fun fail(app: ContactsApp, message: String, signIn: Boolean = false) {
            app.status.value = app.status.value.copy(running = false, error = message, signInNeeded = signIn).also(app.prefs::saveStatus)
        }
    }
}
