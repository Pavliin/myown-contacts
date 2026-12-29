package app.myown.contacts

import android.content.OperationApplicationException
import app.myown.contacts.sync.Card
import app.myown.contacts.sync.Extras
import app.myown.contacts.sync.LocalRaw
import app.myown.contacts.sync.PhoneBook
import app.myown.core.vcard.Contact

/** Carnet du téléphone en mémoire, avec les gestes de l'utilisateur (créer, modifier, supprimer). */
class MemoryPhoneBook : PhoneBook {
    val contacts = linkedMapOf<Long, Contact>()
    val extras = linkedMapOf<Long, Extras>()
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
    fun extras(name: String) = extras[idOf(name)] ?: Extras()
    fun userEditsExtras(name: String, change: (Extras) -> Extras) { extras[idOf(name)] = change(extras(name)); userEdits(name) { it } }
    /** Fiche écrite par une version précédente de l'appli : ni groupes, ni dates, ni relations. */
    fun fromOldVersion(name: String) { val id = idOf(name); extras.remove(id); raws[id] = raws.getValue(id).copy(complete = false) }
    /** Comme Android : le groupe se vide, sans que ses membres soient marqués modifiés. */
    fun userDeletesGroup(title: String) { extras.replaceAll { _, e -> e.copy(groups = e.groups - title) }; goneGroups += title }
    private val goneGroups = mutableListOf<String>()
    fun userDeletes(name: String) { val id = idOf(name); raws[id] = raws.getValue(id).copy(dirty = true, deleted = true) }

    override fun ensureVisible() {}
    override fun deletedGroups() = goneGroups.toList()
    override fun markDirty(id: Long) { raws[id] = raws.getValue(id).copy(dirty = true) }
    override fun applyGroupChanges() = goneGroups.clear()
    override fun all() = raws.values.toList()
    override fun delete(id: Long) { raws.remove(id); contacts.remove(id); extras.remove(id) }
    override fun markClean(id: Long, href: String, book: String, etag: String?) {
        raws[id] = raws.getValue(id).copy(href = href, book = book, etag = etag, dirty = false, complete = true)
    }
    override fun upsert(existing: LocalRaw?, href: String, book: String, etag: String?, card: Card) {
        val c = card.contact
        if (c.displayName in refuses) throw OperationApplicationException("refusé")
        val id = existing?.id ?: next++
        contacts[id] = c
        extras[id] = card.extras
        raws[id] = LocalRaw(id, href, book, etag, null, dirty = false, deleted = false)
    }
    override fun read(raw: LocalRaw, uid: String, unchangedPhoto: ByteArray?) =
        Card(contacts.getValue(raw.id).copy(uid = uid, photo = unchangedPhoto), extras[raw.id] ?: Extras())
}
