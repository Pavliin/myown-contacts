package app.myown.contacts

import android.content.OperationApplicationException
import app.myown.contacts.sync.LocalRaw
import app.myown.contacts.sync.PhoneBook
import app.myown.core.vcard.Contact

/** Carnet du téléphone en mémoire, avec les gestes de l'utilisateur (créer, modifier, supprimer). */
class MemoryPhoneBook : PhoneBook {
    val contacts = linkedMapOf<Long, Contact>()
    private val raws = linkedMapOf<Long, LocalRaw>()
    private var next = 1L
    /** Noms que le carnet refuse d'enregistrer, comme Android devant une fiche trop lourde. */
    val refuses = mutableSetOf<String>()

    fun named(name: String): Contact? = contacts.values.firstOrNull { it.displayName == name }
    private fun idOf(name: String) = contacts.entries.first { it.value.displayName == name }.key
    fun raw(name: String) = raws.getValue(idOf(name))

    fun userCreates(c: Contact) { val id = next++; contacts[id] = c; raws[id] = LocalRaw(id, null, null, null, null, dirty = true, deleted = false) }
    fun userEdits(name: String, change: (Contact) -> Contact) {
        val id = idOf(name); contacts[id] = change(contacts.getValue(id)); raws[id] = raws.getValue(id).copy(dirty = true)
    }
    fun userDeletes(name: String) { val id = idOf(name); raws[id] = raws.getValue(id).copy(dirty = true, deleted = true) }

    override fun ensureVisible() {}
    override fun all() = raws.values.toList()
    override fun delete(id: Long) { raws.remove(id); contacts.remove(id) }
    override fun markClean(id: Long, href: String, book: String, etag: String?) {
        raws[id] = raws.getValue(id).copy(href = href, book = book, etag = etag, dirty = false)
    }
    override fun upsert(existing: LocalRaw?, href: String, book: String, etag: String?, c: Contact) {
        if (c.displayName in refuses) throw OperationApplicationException("refusé")
        val id = existing?.id ?: next++
        contacts[id] = c
        raws[id] = LocalRaw(id, href, book, etag, null, dirty = false, deleted = false)
    }
    override fun read(raw: LocalRaw, uid: String, unchangedPhoto: ByteArray?) = contacts.getValue(raw.id).copy(uid = uid, photo = unchangedPhoto)
}
