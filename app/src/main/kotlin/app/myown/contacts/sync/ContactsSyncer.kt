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
import app.myown.core.dav.AddressBookInfo
import app.myown.core.dav.CardDavClient
import app.myown.core.dav.DavException
import app.myown.core.vcard.VCard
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
 * - Carnet décoché dans l'appli : ses fiches disparaissent du téléphone, rien n'est supprimé sur le serveur.
 */
class ContactsSyncer(private val context: Context, private val local: LocalContacts) {
    private val app = context.applicationContext as ContactsApp
    private val files = CardFiles(context)
    private var uploaded = 0
    private var downloaded = 0
    private var removed = 0

    suspend fun run() {
        val dav = app.store.client() ?: throw IOException(tr(R.string.no_account_signed_in))
        val card = CardDavClient(dav)
        local.ensureVisible()

        var books = card.listAddressBooks()
        if (books.none { it.writable && !it.isSystem }) {
            // Compte jamais ouvert sur le web : Nextcloud n'a pas encore créé « Contacts ».
            card.createAddressBook("contacts", tr(R.string.contacts))
            books = card.listAddressBooks()
        }
        app.prefs.setBooks(books)
        val enabled = books.filter { it.url in app.prefs.enabledUrls() }
        val enabledUrls = enabled.map { it.url }.toSet()

        // Fiches de carnets décochés (ou disparus) : retirées du téléphone seulement.
        for (raw in local.all()) {
            if (raw.book != null && raw.book !in enabledUrls) {
                local.delete(raw.id); raw.href?.let(files::delete)
                app.prefs.setToken(raw.book, null)
            }
        }

        val defaultBook = app.prefs.defaultBookUrl()
        for (book in enabled) {
            upload(card, book, isDefault = book.url == defaultBook)
            download(card, book)
        }
        // Contacts créés sur le téléphone alors qu'aucun carnet modifiable n'est choisi : on les laisse en attente.
        val total = local.all().count { !it.deleted }
        app.status.value = SyncStatus(
            lastSuccess = System.currentTimeMillis(), contacts = total,
            lastChanges = listOfNotNull(
                downloaded.takeIf { it > 0 }?.let { trn(R.plurals.x_received, it, it) },
                uploaded.takeIf { it > 0 }?.let { trn(R.plurals.x_sent, it, it) },
                removed.takeIf { it > 0 }?.let { trn(R.plurals.x_removed, it, it) },
            ).joinToString(", ").ifEmpty { null },
        ).also(app.prefs::saveStatus)
    }

    private suspend fun upload(card: CardDavClient, book: AddressBookInfo, isDefault: Boolean) {
        val bookPath = book.url.toHttpUrl().encodedPath.trimEnd('/')
        val dirty = local.dirty().filter { it.book == book.url || (it.book == null && isDefault) }
        for (raw in dirty) {
            val href = raw.href
            if (!book.writable) {
                // Lecture seule : on remet la version du serveur.
                if (href == null) { local.delete(raw.id); continue }
                val server = card.get(href)
                if (server == null) { local.delete(raw.id); files.delete(href) } else {
                    files.write(href, server.first)
                    local.upsert(raw, href, book.url, server.second, VCard.read(server.first))
                }
                continue
            }
            if (raw.deleted) {
                if (href != null) {
                    try {
                        card.delete(href, raw.etag)
                    } catch (e: DavException) {
                        if (e.code != 412) throw e
                        // Modifiée ailleurs entre-temps : on la garde, avec la version du serveur.
                        card.get(href)?.let { (text, etag) ->
                            files.write(href, text); local.upsert(raw, href, book.url, etag, VCard.read(text)); downloaded++
                        }
                        continue
                    }
                    files.delete(href)
                }
                local.delete(raw.id); uploaded++
                continue
            }
            val original = href?.let(files::read)
            val before = original?.let { runCatching { VCard.read(it) }.getOrNull() }
            var contact = local.read(raw, before?.uid ?: java.util.UUID.randomUUID().toString(), before?.photo)
            // Android recompose le nom affiché à partir des parties (« Dr Claire Martin ») : si les
            // parties n'ont pas changé, le nom affiché (FN) d'origine reste celui de la vCard.
            if (before != null && contact.name == before.name) contact = contact.copy(formattedName = before.formattedName)
            val uid = contact.uid
            val target = href ?: "$bookPath/${safeName(uid)}.vcf"
            var text = VCard.write(contact, original)
            var merged = false
            var etag = try {
                card.put(target, text, if (href == null) null else raw.etag)
            } catch (e: DavException) {
                if (e.code != 412) throw e
                // Modifiée ailleurs depuis la dernière synchro : fusion à trois, champ par champ.
                val server = card.get(target)
                val serverContact = server?.let { runCatching { VCard.read(it.first) }.getOrNull() }
                val result = if (before != null && serverContact != null) VCard.merge(before, contact, serverContact) else contact
                merged = server != null
                text = VCard.write(result, server?.first)
                card.put(target, text, server?.second)
            }
            if (etag == null) {
                // Le serveur a réécrit la carte (normalisation) : on garde sa version.
                card.get(target)?.let { (t, e) -> text = t; etag = e }
            }
            files.write(target, text)
            // Après une fusion, le téléphone reçoit aussi les changements venus du serveur.
            if (merged) local.upsert(raw, target, book.url, etag, VCard.read(text))
            else local.markClean(raw.id, target, book.url, etag)
            uploaded++
        }
    }

    private suspend fun download(card: CardDavClient, book: AddressBookInfo) {
        val token = app.prefs.token(book.url)
        val result = card.sync(book.url, token)
        val changedHrefs = result.changed.map { it.href }.toSet()
        if (result.fullResync) {
            // Synchro complète : tout ce qui n'est plus sur le serveur part du téléphone.
            for (raw in local.all()) {
                if (raw.book == book.url && raw.href != null && raw.href !in changedHrefs && !raw.dirty) {
                    local.delete(raw.id); files.delete(raw.href); removed++
                }
            }
        }
        for (href in result.deletedHrefs) {
            local.byHref(href)?.let { if (!it.dirty) { local.delete(it.id); removed++ } }
            files.delete(href)
        }
        for (obj in result.changed) {
            val data = obj.data ?: continue
            val existing = local.byHref(obj.href)
            if (existing != null && existing.etag != null && existing.etag == obj.etag) continue // notre propre envoi
            if (existing?.dirty == true) continue // modifié sur le téléphone pendant la synchro : partira au prochain tour
            val contact = try { VCard.read(data) } catch (e: Exception) { Log.w(TAG, "vCard illisible : ${obj.href}", e); continue }
            files.write(obj.href, data)
            local.upsert(existing, obj.href, book.url, obj.etag, contact)
            downloaded++
        }
        app.prefs.setToken(book.url, result.newToken)
    }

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
                runBlocking { ContactsSyncer(context, LocalContacts(provider, account, context.resources)).run() }
            } catch (e: DavException) {
                Log.w(ContactsSyncer.TAG, "synchro", e)
                if (e.code == 401) syncResult.stats.numAuthExceptions++ else syncResult.stats.numIoExceptions++
                fail(app, if (e.code == 401) tr(R.string.access_denied_sign_in_again) else tr(R.string.server_error_x, e.code))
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
        fun fail(app: ContactsApp, message: String) {
            app.status.value = app.status.value.copy(running = false, error = message).also(app.prefs::saveStatus)
        }
    }
}
