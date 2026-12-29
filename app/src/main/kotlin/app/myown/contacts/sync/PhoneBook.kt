package app.myown.contacts.sync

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
    /**
     * Fiche écrite par une version de l'appli qui connaît les groupes, les dates et les relations. Sinon, leur
     * absence sur le téléphone ne veut pas dire que l'utilisateur les a retirés.
     */
    val complete: Boolean = true,
)

/** Ce que la synchro attend du carnet du téléphone : [LocalContacts], ou un carnet en mémoire dans les tests. */
interface PhoneBook {
    fun ensureVisible()

    /**
     * Noms des groupes supprimés sur le téléphone depuis la dernière synchro. Android vide alors le groupe sans
     * marquer ses membres comme modifiés : c'est à la synchro de les retrouver, d'après leurs vCard.
     */
    fun deletedGroups(): List<String> = emptyList()

    /** Marque la fiche comme modifiée : elle sera envoyée. */
    fun markDirty(id: Long)

    /** Marque les membres des groupes renommés comme modifiés (Android ne le fait pas) et oublie les groupes supprimés. */
    fun applyGroupChanges() {}

    /** Retire les groupes venus du serveur qui n'ont plus de membre. */
    fun tidyGroups() {}
    fun all(): List<LocalRaw>
    fun dirty(): List<LocalRaw> = all().filter { it.dirty }
    fun byHref(href: String): LocalRaw? = all().firstOrNull { it.href == href }

    /** Supprime vraiment une fiche du téléphone (sans la marquer à envoyer au serveur). */
    fun delete(id: Long)

    /** Marque une fiche comme synchronisée : chemin, carnet, ETag, repère photo. */
    fun markClean(id: Long, href: String, book: String, etag: String?)

    /** Crée ou remplace la fiche d'une carte du serveur. */
    fun upsert(existing: LocalRaw?, href: String, book: String, etag: String?, card: Card)

    /** Relit une fiche du téléphone. [unchangedPhoto] : image d'origine, rendue si celle du téléphone n'a pas changé. */
    fun read(raw: LocalRaw, uid: String, unchangedPhoto: ByteArray?): Card
}
