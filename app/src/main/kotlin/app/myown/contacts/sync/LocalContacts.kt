package app.myown.contacts.sync

import android.accounts.Account
import android.content.ContentProviderClient
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.res.Resources
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.Relation
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import app.myown.contacts.R
import app.myown.core.vcard.Address
import app.myown.core.vcard.Contact
import app.myown.core.vcard.Name
import app.myown.core.vcard.Typed

/**
 * Accès au carnet d'adresses du téléphone pour le compte MyOwn. Toutes les écritures se font
 * « en tant qu'adaptateur de synchro » : elles ne marquent pas la fiche comme modifiée (DIRTY),
 * seules les modifications faites par l'utilisateur le font.
 *
 * Colonnes : SOURCE_ID = chemin de la carte, SYNC1 = carnet, SYNC2 = ETag, SYNC3 = repère photo,
 * SYNC4 = version des champs écrits ([FIELDS]).
 */
class LocalContacts(private val provider: ContentProviderClient, private val account: Account, private val res: Resources) : PhoneBook {

    private fun Uri.asSyncAdapter(): Uri = buildUpon()
        .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(RawContacts.ACCOUNT_NAME, account.name)
        .appendQueryParameter(RawContacts.ACCOUNT_TYPE, account.type)
        .build()

    private val rawUri = RawContacts.CONTENT_URI.asSyncAdapter()
    private val dataUri = Data.CONTENT_URI.asSyncAdapter()

    /** Contacts du compte sans groupe visibles dans les applis Contacts (sinon certaines les cachent). */
    override fun ensureVisible() {
        val uri = ContactsContract.Settings.CONTENT_URI.asSyncAdapter()
        provider.insert(uri, ContentValues().apply {
            put(ContactsContract.Settings.ACCOUNT_NAME, account.name)
            put(ContactsContract.Settings.ACCOUNT_TYPE, account.type)
            put(ContactsContract.Settings.UNGROUPED_VISIBLE, 1)
            put(ContactsContract.Settings.SHOULD_SYNC, 1)
        })
    }

    override fun all(): List<LocalRaw> = query(null, null)

    override fun dirty(): List<LocalRaw> = query("${RawContacts.DIRTY}=1", null)

    override fun byHref(href: String): LocalRaw? = query("${RawContacts.SOURCE_ID}=?", arrayOf(href)).firstOrNull()

    private fun query(where: String?, args: Array<String>?): List<LocalRaw> {
        val cols = arrayOf(RawContacts._ID, RawContacts.SOURCE_ID, RawContacts.SYNC1, RawContacts.SYNC2, RawContacts.SYNC3, RawContacts.DIRTY, RawContacts.DELETED, RawContacts.SYNC4)
        val out = mutableListOf<LocalRaw>()
        // Uniquement les fiches du compte MyOwn, jamais celles de Google ou de la carte SIM.
        val sel = "${RawContacts.ACCOUNT_TYPE}=? AND ${RawContacts.ACCOUNT_NAME}=?" + (where?.let { " AND ($it)" } ?: "")
        val selArgs = arrayOf(account.type, account.name) + (args ?: emptyArray())
        provider.query(rawUri, cols, sel, selArgs, null)?.use { c ->
            while (c.moveToNext()) out += LocalRaw(
                c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5) != 0, c.getInt(6) != 0, c.getString(7) == FIELDS,
            )
        }
        return out
    }

    /** Supprime vraiment une fiche du téléphone (sans la marquer à envoyer au serveur). */
    override fun delete(id: Long) {
        provider.delete(ContentUris.withAppendedId(rawUri, id), null, null)
    }

    /** Marque une fiche comme synchronisée : chemin, carnet, ETag, repère photo. */
    override fun markClean(id: Long, href: String, book: String, etag: String?) {
        provider.update(ContentUris.withAppendedId(rawUri, id), ContentValues().apply {
            put(RawContacts.SOURCE_ID, href)
            put(RawContacts.SYNC1, book)
            put(RawContacts.SYNC2, etag)
            put(RawContacts.SYNC3, photoMark(id))
            put(RawContacts.SYNC4, FIELDS)
            put(RawContacts.DIRTY, 0)
        }, null, null)
    }

    /** Crée ou remplace la fiche d'une carte du serveur. */
    override fun upsert(existing: LocalRaw?, href: String, book: String, etag: String?, card: Card) {
        val c = card.contact
        val groupIds = card.extras.groups.map(::groupId)
        val ops = ArrayList<ContentProviderOperation>()
        val rawRef: Long?
        if (existing == null) {
            ops += ContentProviderOperation.newInsert(rawUri)
                .withValue(RawContacts.ACCOUNT_NAME, account.name)
                .withValue(RawContacts.ACCOUNT_TYPE, account.type)
                .withValue(RawContacts.SOURCE_ID, href)
                .withValue(RawContacts.SYNC1, book)
                .withValue(RawContacts.SYNC2, etag)
                .withValue(RawContacts.SYNC4, FIELDS)
                .build()
            rawRef = null
        } else {
            ops += ContentProviderOperation.newDelete(dataUri).withSelection("${Data.RAW_CONTACT_ID}=?", arrayOf(existing.id.toString())).build()
            ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(rawUri, existing.id))
                .withValue(RawContacts.SOURCE_ID, href).withValue(RawContacts.SYNC1, book).withValue(RawContacts.SYNC2, etag).withValue(RawContacts.SYNC4, FIELDS)
                .withValue(RawContacts.DIRTY, 0).withValue(RawContacts.DELETED, 0).build()
            rawRef = existing.id
        }
        fun row(mime: String, vararg values: Pair<String, Any?>) {
            val b = ContentProviderOperation.newInsert(dataUri).withValue(Data.MIMETYPE, mime)
            if (rawRef == null) b.withValueBackReference(Data.RAW_CONTACT_ID, 0) else b.withValue(Data.RAW_CONTACT_ID, rawRef)
            values.forEach { (k, v) -> b.withValue(k, v) }
            ops += b.build()
        }

        val n = c.name
        row(StructuredName.CONTENT_ITEM_TYPE,
            StructuredName.DISPLAY_NAME to c.displayName, StructuredName.GIVEN_NAME to n.given, StructuredName.FAMILY_NAME to n.family,
            StructuredName.MIDDLE_NAME to n.middle, StructuredName.PREFIX to n.prefix, StructuredName.SUFFIX to n.suffix)
        c.nickname?.let { row(Nickname.CONTENT_ITEM_TYPE, Nickname.NAME to it) }
        if (c.organization != null || c.title != null || c.department != null) {
            row(Organization.CONTENT_ITEM_TYPE, Organization.COMPANY to c.organization, Organization.TITLE to c.title,
                Organization.DEPARTMENT to c.department, Organization.TYPE to Organization.TYPE_WORK)
        }
        c.phones.forEach { p -> val (t, l) = phoneType(p.type); row(Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to p.value, Phone.TYPE to t, Phone.LABEL to l) }
        c.emails.forEach { e -> val (t, l) = emailType(e.type); row(Email.CONTENT_ITEM_TYPE, Email.ADDRESS to e.value, Email.TYPE to t, Email.LABEL to l) }
        c.addresses.forEach { a ->
            val (t, l) = postalType(a.type)
            row(StructuredPostal.CONTENT_ITEM_TYPE, StructuredPostal.TYPE to t, StructuredPostal.LABEL to l,
                StructuredPostal.STREET to a.street, StructuredPostal.POBOX to a.poBox, StructuredPostal.NEIGHBORHOOD to a.extended,
                StructuredPostal.CITY to a.city, StructuredPostal.REGION to a.region, StructuredPostal.POSTCODE to a.postcode,
                StructuredPostal.COUNTRY to a.country, StructuredPostal.FORMATTED_ADDRESS to formatAddress(a))
        }
        c.websites.forEach { row(Website.CONTENT_ITEM_TYPE, Website.URL to it, Website.TYPE to Website.TYPE_HOMEPAGE) }
        c.note?.let { row(Note.CONTENT_ITEM_TYPE, Note.NOTE to it) }
        c.birthday?.let { row(Event.CONTENT_ITEM_TYPE, Event.START_DATE to it, Event.TYPE to Event.TYPE_BIRTHDAY) }
        card.extras.dates.forEach { d -> val (t, l) = eventType(d.type); row(Event.CONTENT_ITEM_TYPE, Event.START_DATE to d.value, Event.TYPE to t, Event.LABEL to l) }
        card.extras.relations.forEach { r -> val (t, l) = relationType(r.type); row(Relation.CONTENT_ITEM_TYPE, Relation.NAME to r.value, Relation.TYPE to t, Relation.LABEL to l) }
        groupIds.forEach { row(GroupMembership.CONTENT_ITEM_TYPE, GroupMembership.GROUP_ROW_ID to it) }
        c.photo?.let(PhonePhoto::forPhone)?.let { row(Photo.CONTENT_ITEM_TYPE, Photo.PHOTO to it) }

        val results = provider.applyBatch(ops)
        val id = rawRef ?: ContentUris.parseId(results[0].uri!!)
        // Repère photo relevé après écriture : une photo changée plus tard sur le téléphone aura un autre repère.
        provider.update(ContentUris.withAppendedId(rawUri, id), ContentValues().apply { put(RawContacts.SYNC3, photoMark(id)) }, null, null)
    }

    /** Relit une fiche du téléphone. [photo] = image complète si elle a changé depuis notre dernière écriture. */
    override fun read(raw: LocalRaw, uid: String, unchangedPhoto: ByteArray?): Card {
        var name = Name(); var display: String? = null; var nickname: String? = null
        var org: String? = null; var dept: String? = null; var title: String? = null
        var note: String? = null; var birthday: String? = null
        val phones = mutableListOf<Typed>(); val emails = mutableListOf<Typed>()
        val addresses = mutableListOf<Address>(); val websites = mutableListOf<String>()
        val dates = mutableListOf<Typed>(); val relations = mutableListOf<Typed>(); val groups = mutableListOf<String>()
        provider.query(dataUri, null, "${Data.RAW_CONTACT_ID}=?", arrayOf(raw.id.toString()), null)?.use { c ->
            fun s(col: String) = c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getString(it) }?.trim()?.ifEmpty { null }
            fun i(col: String) = c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getInt(it) } ?: 0
            while (c.moveToNext()) when (s(Data.MIMETYPE)) {
                StructuredName.CONTENT_ITEM_TYPE -> {
                    display = s(StructuredName.DISPLAY_NAME)
                    name = Name(s(StructuredName.PREFIX), s(StructuredName.GIVEN_NAME), s(StructuredName.MIDDLE_NAME), s(StructuredName.FAMILY_NAME), s(StructuredName.SUFFIX))
                }
                Nickname.CONTENT_ITEM_TYPE -> nickname = s(Nickname.NAME)
                Organization.CONTENT_ITEM_TYPE -> { org = s(Organization.COMPANY); dept = s(Organization.DEPARTMENT); title = s(Organization.TITLE) }
                Phone.CONTENT_ITEM_TYPE -> s(Phone.NUMBER)?.let { phones += Typed(it, phoneTyped(i(Phone.TYPE), s(Phone.LABEL))) }
                Email.CONTENT_ITEM_TYPE -> s(Email.ADDRESS)?.let { emails += Typed(it, emailTyped(i(Email.TYPE), s(Email.LABEL))) }
                StructuredPostal.CONTENT_ITEM_TYPE -> {
                    var a = Address(postalTyped(i(StructuredPostal.TYPE), s(StructuredPostal.LABEL)), s(StructuredPostal.POBOX), s(StructuredPostal.NEIGHBORHOOD),
                        s(StructuredPostal.STREET), s(StructuredPostal.CITY), s(StructuredPostal.REGION), s(StructuredPostal.POSTCODE), s(StructuredPostal.COUNTRY))
                    // Adresse saisie d'un bloc : seul le texte formaté est rempli.
                    if (a.isEmpty) s(StructuredPostal.FORMATTED_ADDRESS)?.let { a = a.copy(street = it) }
                    if (!a.isEmpty) addresses += a
                }
                Website.CONTENT_ITEM_TYPE -> s(Website.URL)?.let { websites += it }
                Note.CONTENT_ITEM_TYPE -> note = s(Note.NOTE)
                Event.CONTENT_ITEM_TYPE -> s(Event.START_DATE)?.let(::normalizeDate)?.let { d ->
                    if (i(Event.TYPE) == Event.TYPE_BIRTHDAY) birthday = d else dates += Typed(d, eventTyped(i(Event.TYPE), s(Event.LABEL)))
                }
                Relation.CONTENT_ITEM_TYPE -> s(Relation.NAME)?.let { relations += Typed(it, relationTyped(i(Relation.TYPE), s(Relation.LABEL))) }
                GroupMembership.CONTENT_ITEM_TYPE -> groups().firstOrNull { it.id == c.getLong(c.getColumnIndexOrThrow(GroupMembership.GROUP_ROW_ID)) && !it.deleted }?.let { groups += it.title }
            }
        }
        val photo = if (photoMark(raw.id) == raw.photoMark) unchangedPhoto else readPhoto(raw.id)
        return Card(Contact(
            uid = uid, formattedName = display, name = name, nickname = nickname, organization = org, department = dept, title = title,
            phones = phones, emails = emails, addresses = addresses, websites = websites, note = note, birthday = birthday, photo = photo,
        ), Extras(groups.distinct(), dates.distinct(), relations.distinct()))
    }

    // --- groupes : une catégorie de vCard = un groupe du compte, retrouvé par son nom ---

    /** [synced] : nom du groupe à la dernière synchro (SYNC1), null pour un groupe créé sur le téléphone. */
    private class Group(val id: Long, val title: String, val synced: String?, val deleted: Boolean)

    private var groupCache: List<Group>? = null
    private val groupsUri = Groups.CONTENT_URI.asSyncAdapter()

    private fun groups(): List<Group> = groupCache ?: buildList {
        provider.query(groupsUri, arrayOf(Groups._ID, Groups.TITLE, Groups.SYNC1, Groups.DELETED),
            "${Groups.ACCOUNT_TYPE}=? AND ${Groups.ACCOUNT_NAME}=?", arrayOf(account.type, account.name), null)?.use { c ->
            while (c.moveToNext()) add(Group(c.getLong(0), c.getString(1).orEmpty().trim(), c.getString(2), c.getInt(3) != 0))
        }
    }.filter { it.title.isNotEmpty() }.also { groupCache = it }

    private fun groupId(title: String): Long = groups().firstOrNull { it.title == title && !it.deleted }?.id ?: run {
        groupCache = null
        ContentUris.parseId(provider.insert(groupsUri, ContentValues().apply {
            put(Groups.ACCOUNT_NAME, account.name); put(Groups.ACCOUNT_TYPE, account.type)
            put(Groups.TITLE, title); put(Groups.SYNC1, title); put(Groups.GROUP_VISIBLE, 1); put(Groups.SHOULD_SYNC, 1)
        })!!)
    }

    private fun members(group: Long): List<Long> = buildList {
        provider.query(dataUri, arrayOf(Data.RAW_CONTACT_ID), "${Data.MIMETYPE}=? AND ${GroupMembership.GROUP_ROW_ID}=?",
            arrayOf(GroupMembership.CONTENT_ITEM_TYPE, group.toString()), null)?.use { c -> while (c.moveToNext()) add(c.getLong(0)) }
    }

    override fun deletedGroups(): List<String> {
        groupCache = null
        return groups().filter { it.deleted }.map { it.synced ?: it.title }
    }

    override fun markDirty(id: Long) {
        provider.update(ContentUris.withAppendedId(rawUri, id), ContentValues().apply { put(RawContacts.DIRTY, 1) }, null, null)
    }

    override fun applyGroupChanges() {
        groupCache = null
        for (g in groups()) {
            if (!g.deleted && (g.synced == null || g.synced == g.title)) continue
            members(g.id).forEach(::markDirty)
            val uri = ContentUris.withAppendedId(groupsUri, g.id)
            if (g.deleted) provider.delete(uri, null, null) else provider.update(uri, ContentValues().apply { put(Groups.SYNC1, g.title); put(Groups.DIRTY, 0) }, null, null)
        }
        groupCache = null
    }

    override fun tidyGroups() {
        groupCache = null
        for (g in groups()) {
            val uri = ContentUris.withAppendedId(groupsUri, g.id)
            val used = members(g.id).isNotEmpty()
            // Un groupe vide créé sur le téléphone attend son premier contact : une vCard ne sait pas le noter.
            if (g.synced != null && !g.deleted && !used) provider.delete(uri, null, null)
            else if (g.synced == null && used) provider.update(uri, ContentValues().apply { put(Groups.SYNC1, g.title); put(Groups.DIRTY, 0) }, null, null)
        }
        groupCache = null
    }

    /** Repère de la photo actuelle : identifiant du fichier haute définition, sinon taille de la vignette. */
    private fun photoMark(rawId: Long): String {
        provider.query(dataUri, arrayOf(Photo.PHOTO_FILE_ID, Photo.PHOTO), "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?",
            arrayOf(rawId.toString(), Photo.CONTENT_ITEM_TYPE), null)?.use { c ->
            if (c.moveToFirst()) {
                val file = if (c.isNull(0)) null else c.getLong(0)
                val thumb = c.getBlob(1)
                if (file != null) return "file:$file"
                if (thumb != null) return "thumb:${thumb.contentHashCode()}"
            }
        }
        return "none"
    }

    private fun readPhoto(rawId: Long): ByteArray? {
        val display = Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId), RawContacts.DisplayPhoto.CONTENT_DIRECTORY)
        runCatching {
            provider.openAssetFile(display, "r")?.use { fd -> fd.createInputStream().use { return it.readBytes() } }
        }
        provider.query(dataUri, arrayOf(Photo.PHOTO), "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?",
            arrayOf(rawId.toString(), Photo.CONTENT_ITEM_TYPE), null)?.use { c -> if (c.moveToFirst()) return c.getBlob(0) }
        return null
    }

    // --- types ---

    private fun phoneType(t: String): Pair<Int, String?> = when (t) {
        Typed.CELL -> Phone.TYPE_MOBILE to null
        Typed.HOME -> Phone.TYPE_HOME to null
        Typed.WORK -> Phone.TYPE_WORK to null
        Typed.FAX_WORK -> Phone.TYPE_FAX_WORK to null
        Typed.FAX_HOME -> Phone.TYPE_FAX_HOME to null
        Typed.PAGER -> Phone.TYPE_PAGER to null
        Typed.MAIN -> Phone.TYPE_MAIN to null
        Typed.OTHER -> Phone.TYPE_OTHER to null
        else -> Phone.TYPE_CUSTOM to t.removePrefix("custom:")
    }

    private fun phoneTyped(type: Int, label: String?): String = when (type) {
        Phone.TYPE_MOBILE -> Typed.CELL
        Phone.TYPE_HOME -> Typed.HOME
        Phone.TYPE_WORK -> Typed.WORK
        Phone.TYPE_FAX_WORK -> Typed.FAX_WORK
        Phone.TYPE_FAX_HOME, Phone.TYPE_OTHER_FAX -> Typed.FAX_HOME
        Phone.TYPE_PAGER -> Typed.PAGER
        Phone.TYPE_MAIN -> Typed.MAIN
        Phone.TYPE_OTHER -> Typed.OTHER
        Phone.TYPE_CUSTOM -> label?.let(Typed::custom) ?: Typed.OTHER
        else -> Typed.custom(Phone.getTypeLabel(res, type, label).toString())
    }

    private fun emailType(t: String): Pair<Int, String?> = when (t) {
        Typed.HOME -> Email.TYPE_HOME to null
        Typed.WORK -> Email.TYPE_WORK to null
        Typed.OTHER -> Email.TYPE_OTHER to null
        else -> Email.TYPE_CUSTOM to t.removePrefix("custom:")
    }

    private fun emailTyped(type: Int, label: String?): String = when (type) {
        Email.TYPE_HOME -> Typed.HOME
        Email.TYPE_WORK -> Typed.WORK
        Email.TYPE_OTHER -> Typed.OTHER
        Email.TYPE_CUSTOM -> label?.let(Typed::custom) ?: Typed.OTHER
        else -> Typed.custom(Email.getTypeLabel(res, type, label).toString())
    }

    private fun postalType(t: String): Pair<Int, String?> = when (t) {
        Typed.HOME -> StructuredPostal.TYPE_HOME to null
        Typed.WORK -> StructuredPostal.TYPE_WORK to null
        Typed.OTHER -> StructuredPostal.TYPE_OTHER to null
        else -> StructuredPostal.TYPE_CUSTOM to t.removePrefix("custom:")
    }

    private fun postalTyped(type: Int, label: String?): String = when (type) {
        StructuredPostal.TYPE_HOME -> Typed.HOME
        StructuredPostal.TYPE_WORK -> Typed.WORK
        StructuredPostal.TYPE_CUSTOM -> label?.let(Typed::custom) ?: Typed.OTHER
        else -> Typed.OTHER
    }

    private fun eventType(t: String): Pair<Int, String?> = when (t) {
        Extras.ANNIVERSARY -> Event.TYPE_ANNIVERSARY to null
        Typed.OTHER -> Event.TYPE_OTHER to null
        else -> Event.TYPE_CUSTOM to t.removePrefix("custom:")
    }

    private fun eventTyped(type: Int, label: String?): String = when (type) {
        Event.TYPE_ANNIVERSARY -> Extras.ANNIVERSARY
        Event.TYPE_CUSTOM -> label?.let(Typed::custom) ?: Typed.OTHER
        else -> Typed.OTHER
    }

    /** Relations de la norme qu'Android ne connaît pas : montrées avec un libellé traduit. */
    private val relationLabels = mapOf(Relations.SIBLING to R.string.relation_sibling, Relations.COLLEAGUE to R.string.relation_colleague,
        Relations.EMERGENCY to R.string.relation_emergency, Typed.OTHER to R.string.relation_other)

    private fun relationType(t: String): Pair<Int, String?> = RELATIONS[t]?.let { it to null }
        ?: (Relation.TYPE_CUSTOM to (relationLabels[t]?.let(res::getString) ?: t.removePrefix("custom:")))

    private fun relationTyped(type: Int, label: String?): String = RELATIONS.entries.firstOrNull { it.value == type }?.key
        ?: relationLabels.entries.firstOrNull { label != null && res.getString(it.value) == label }?.key
        ?: label?.let(Typed::custom) ?: Typed.OTHER

    companion object {
        /** À augmenter quand l'appli apprend de nouveaux champs : les fiches déjà sur le téléphone sont alors complétées. */
        const val FIELDS = "2"

        private val RELATIONS = mapOf(
            Relations.SPOUSE to Relation.TYPE_SPOUSE, Relations.CHILD to Relation.TYPE_CHILD, Relations.PARENT to Relation.TYPE_PARENT,
            Relations.FRIEND to Relation.TYPE_FRIEND, Relations.RELATIVE to Relation.TYPE_RELATIVE, Relations.FATHER to Relation.TYPE_FATHER,
            Relations.MOTHER to Relation.TYPE_MOTHER, Relations.BROTHER to Relation.TYPE_BROTHER, Relations.SISTER to Relation.TYPE_SISTER,
            Relations.PARTNER to Relation.TYPE_PARTNER, Relations.DOMESTIC_PARTNER to Relation.TYPE_DOMESTIC_PARTNER,
            Relations.ASSISTANT to Relation.TYPE_ASSISTANT, Relations.MANAGER to Relation.TYPE_MANAGER, Relations.REFERRED_BY to Relation.TYPE_REFERRED_BY,
        )

        /** Adresse sur plusieurs lignes, à la française (code postal avant la ville). */
        fun formatAddress(a: Address): String = listOfNotNull(
            a.poBox, a.extended, a.street,
            listOfNotNull(a.postcode, a.city).joinToString(" ").ifEmpty { null },
            a.region, a.country,
        ).filter { it.isNotBlank() }.joinToString("\n")

        /** Dates de l'appli Contacts : `1985-04-12`, `--04-12`, parfois `1985-04-12T…` ou `19850412`. */
        fun normalizeDate(s: String): String? {
            val v = s.trim().substringBefore('T')
            Regex("""^--(\d{2})-?(\d{2})$""").find(v)?.let { val (m, d) = it.destructured; return "--$m-$d" }
            Regex("""^(\d{4})-?(\d{2})-?(\d{2})$""").find(v)?.let { val (y, m, d) = it.destructured; return "$y-$m-$d" }
            return null
        }
    }
}
