package app.myown.contacts.sync

import app.myown.core.vcard.Contact

/** Une fiche du compte sur le téléphone (« raw contact »), avec nos colonnes de synchro. */
data class LocalRaw(
    val id: Long,
    /** Chemin de la carte sur le serveur (`…/contacts/<uid>.vcf`), null si créée sur le téléphone. */
    val href: String?,
    val book: String?,
    val etag: String?,
    /** Photo telle qu'on l'a écrite (identifiant du fichier photo d'Android) : sert à voir si elle a changé. */
    val photoMark: String?,
    val dirty: Boolean,
    val deleted: Boolean,
)

/** Ce que la synchro attend du carnet du téléphone : [LocalContacts], ou un carnet en mémoire dans les tests. */
interface PhoneBook {
    fun ensureVisible()
    fun all(): List<LocalRaw>
    fun dirty(): List<LocalRaw> = all().filter { it.dirty }
    fun byHref(href: String): LocalRaw? = all().firstOrNull { it.href == href }

    /** Supprime vraiment une fiche du téléphone (sans la marquer à envoyer au serveur). */
    fun delete(id: Long)

    /** Marque une fiche comme synchronisée : chemin, carnet, ETag, repère photo. */
    fun markClean(id: Long, href: String, book: String, etag: String?)

    /** Crée ou remplace la fiche d'une carte du serveur. */
    fun upsert(existing: LocalRaw?, href: String, book: String, etag: String?, c: Contact)

    /** Relit une fiche du téléphone. [unchangedPhoto] : image d'origine, rendue si celle du téléphone n'a pas changé. */
    fun read(raw: LocalRaw, uid: String, unchangedPhoto: ByteArray?): Contact
}
