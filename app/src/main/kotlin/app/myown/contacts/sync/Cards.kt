package app.myown.contacts.sync

import app.myown.core.ical.ICalComponent
import app.myown.core.ical.ICalProperty
import app.myown.core.ical.ICalText
import app.myown.core.vcard.Contact
import app.myown.core.vcard.Typed
import app.myown.core.vcard.VCard

/** Une fiche complète : les champs de la bibliothèque commune, plus les groupes, les autres dates et les relations. */
data class Card(val contact: Contact, val extras: Extras = Extras())

data class Extras(
    val groups: List<String> = emptyList(),
    /** Dates autres que l'anniversaire de naissance (`AAAA-MM-JJ` ou `--MM-JJ`) : [ANNIVERSARY], `other` ou `custom:…`. */
    val dates: List<Typed> = emptyList(),
    /** Personnes liées : un type de [Relations], ou `custom:…`. */
    val relations: List<Typed> = emptyList(),
) {
    val isEmpty get() = groups.isEmpty() && dates.isEmpty() && relations.isEmpty()

    companion object { const val ANNIVERSARY = "anniversary" }
}

/** Types de relation, et leur écriture : `RELATED` (norme, Nextcloud), sinon `X-ABRELATEDNAMES` avec un libellé (Apple). */
object Relations {
    const val SPOUSE = "spouse"; const val CHILD = "child"; const val PARENT = "parent"; const val FRIEND = "friend"
    const val RELATIVE = "kin"; const val SIBLING = "sibling"; const val COLLEAGUE = "co-worker"; const val EMERGENCY = "emergency"
    const val FATHER = "father"; const val MOTHER = "mother"; const val BROTHER = "brother"; const val SISTER = "sister"
    const val PARTNER = "partner"; const val DOMESTIC_PARTNER = "domestic partner"; const val ASSISTANT = "assistant"
    const val MANAGER = "manager"; const val REFERRED_BY = "referred by"

    val STANDARD = setOf(SPOUSE, CHILD, PARENT, FRIEND, RELATIVE, SIBLING, COLLEAGUE, EMERGENCY)
    val APPLE = setOf(FATHER, MOTHER, BROTHER, SISTER, PARTNER, DOMESTIC_PARTNER, ASSISTANT, MANAGER, REFERRED_BY)
}

/**
 * Lecture et écriture d'une vCard avec ses champs supplémentaires. Comme [VCard], on repart toujours
 * de la carte d'origine : une valeur inchangée garde sa ligne, une valeur illisible n'est jamais touchée.
 */
object Cards {
    fun read(text: String) = Card(VCard.read(text), extras(VCard.parse(text)))

    fun write(card: Card, original: String?): String {
        val text = VCard.write(card.contact, original)
        val vcard = VCard.parse(text)
        if (extras(vcard).same(card.extras)) return text
        val v4 = vcard.value("VERSION")?.trim() == "4.0"

        if (groups(vcard).toSet() != card.extras.groups.toSet()) {
            vcard.properties.removeAll { VCard.baseName(it) == "CATEGORIES" }
            if (card.extras.groups.isNotEmpty()) vcard.properties += ICalProperty("CATEGORIES", value = card.extras.groups.distinct().joinToString(",") { ICalText.escape(it) })
        }
        replace(vcard, card.extras.dates, ::date) { d -> renderDate(d, v4) }
        replace(vcard, card.extras.relations, ::relation) { r -> renderRelation(r, v4) }
        return vcard.serialize()
    }

    /** Fusion à trois (voir [VCard.merge]) : les ajouts et les retraits du téléphone s'appliquent à la version du serveur. */
    fun merge(base: Card, local: Card, server: Card): Card {
        fun <T> list(b: List<T>, l: List<T>, s: List<T>) = s.filter { it in l || it !in b } + l.filter { it !in b && it !in s }
        return Card(
            VCard.merge(base.contact, local.contact, server.contact),
            Extras(
                list(base.extras.groups, local.extras.groups, server.extras.groups),
                list(base.extras.dates, local.extras.dates, server.extras.dates),
                list(base.extras.relations, local.extras.relations, server.extras.relations),
            ),
        )
    }

    private fun Extras.same(o: Extras) = groups.toSet() == o.groups.toSet() && dates.toSet() == o.dates.toSet() && relations.toSet() == o.relations.toSet()

    // --- lecture ---

    private fun extras(card: ICalComponent) = Extras(
        groups(card),
        card.properties.mapNotNull { date(card, it) }.distinct(),
        card.properties.mapNotNull { relation(card, it) }.distinct(),
    )

    private fun groups(card: ICalComponent) = card.properties.filter { VCard.baseName(it) == "CATEGORIES" }
        .flatMap { ICalText.splitList(it.value) }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun item(p: ICalProperty) = p.name.takeIf { '.' in it }?.substringBefore('.')

    /** Libellé `X-ABLABEL` du même groupe ; ceux d'Apple (`_$!<Spouse>!$_`) sont rendus sans leur habillage. */
    private fun label(card: ICalComponent, p: ICalProperty): String? = item(p)?.let { g ->
        card.properties.firstOrNull { item(it) == g && VCard.baseName(it) == "X-ABLABEL" }?.let { ICalText.unescape(it.value) }
            ?.removePrefix("_\$!<")?.removeSuffix(">!\$_")?.trim()?.ifEmpty { null }
    }

    private fun date(card: ICalComponent, p: ICalProperty): Typed? {
        val type = when (VCard.baseName(p)) {
            "ANNIVERSARY", "X-ANNIVERSARY", "X-EVOLUTION-ANNIVERSARY" -> Extras.ANNIVERSARY
            "X-ABDATE" -> label(card, p).let { l ->
                when (l?.lowercase()) { null, "other" -> Typed.OTHER; "anniversary" -> Extras.ANNIVERSARY; else -> Typed.custom(l) }
            }
            else -> return null
        }
        val value = LocalContacts.normalizeDate(p.value) ?: return null
        // 1604 : l'année qu'Apple écrit quand elle est inconnue.
        return Typed(if (value.startsWith("1604-")) "--" + value.drop(5) else value, type)
    }

    private fun relation(card: ICalComponent, p: ICalProperty): Typed? {
        val type = when (VCard.baseName(p)) {
            "RELATED" -> {
                val types = p.params.filter { it.first.equals("TYPE", true) }.flatMap { it.second.trim('"').lowercase().split(',') }.map { if (it == "colleague") Relations.COLLEAGUE else it }
                types.firstOrNull { it in Relations.STANDARD } ?: Typed.OTHER
            }
            "X-ABRELATEDNAMES" -> label(card, p).let { l ->
                val known = l?.lowercase()
                when (known) { null, "other" -> Typed.OTHER; in Relations.APPLE, in Relations.STANDARD -> known; else -> Typed.custom(l) }
            }
            else -> return null
        }
        val name = ICalText.unescape(p.value).trim()
        // Lien vers une autre fiche plutôt qu'un nom : rien à montrer sur le téléphone, la ligne reste telle quelle.
        if (name.isEmpty() || Regex("^(urn|https?|mailto|data):", RegexOption.IGNORE_CASE).containsMatchIn(name)) return null
        return Typed(name, type)
    }

    // --- écriture ---

    /** Retire les valeurs absentes de [wanted] (avec leur libellé) et ajoute les nouvelles ; le reste ne bouge pas. */
    private fun replace(card: ICalComponent, wanted: List<Typed>, parse: (ICalComponent, ICalProperty) -> Typed?, render: (Typed) -> Pair<ICalProperty, String?>) {
        val present = card.properties.mapNotNull { p -> parse(card, p)?.let { p to it } }
        for ((p, _) in present.filter { it.second !in wanted }) {
            val g = item(p)
            card.properties.removeAll { it === p || (g != null && item(it) == g) }
        }
        for (t in wanted.distinct() - present.map { it.second }.toSet()) {
            val (p, label) = render(t)
            if (label == null) { card.properties += p; continue }
            val g = "ITEM${(card.properties.mapNotNull { item(it)?.uppercase()?.removePrefix("ITEM")?.toIntOrNull() }.maxOrNull() ?: 0) + 1}"
            card.properties += ICalProperty("$g.${p.name}", p.params, p.value)
            card.properties += ICalProperty("$g.X-ABLABEL", value = ICalText.escape(label))
        }
    }

    private fun renderDate(d: Typed, v4: Boolean): Pair<ICalProperty, String?> {
        val name = if (d.type == Extras.ANNIVERSARY) "ANNIVERSARY" else "X-ABDATE"
        val p = when {
            v4 && name == "ANNIVERSARY" -> ICalProperty(name, value = if (d.value.startsWith("--")) d.value.drop(2).replace("-", "").let { "--$it" } else d.value.replace("-", ""))
            d.value.startsWith("--") -> ICalProperty(name, mutableListOf("X-APPLE-OMIT-YEAR" to "1604"), "1604-${d.value.drop(2)}")
            else -> ICalProperty(name, value = d.value)
        }
        return p to when (d.type) { Extras.ANNIVERSARY -> null; Typed.OTHER -> apple("Other"); else -> d.type.removePrefix("custom:") }
    }

    private fun renderRelation(r: Typed, v4: Boolean): Pair<ICalProperty, String?> {
        val value = ICalText.escape(r.value)
        if (r.type in Relations.STANDARD || r.type == Typed.OTHER) {
            val params = listOfNotNull(("TYPE" to r.type).takeIf { r.type != Typed.OTHER }, ("VALUE" to "text").takeIf { v4 })
            return ICalProperty("RELATED", params.toMutableList(), value) to null
        }
        return ICalProperty("X-ABRELATEDNAMES", value = value) to if (r.type in Relations.APPLE) apple(r.type.replaceFirstChar { it.uppercase() }) else r.type.removePrefix("custom:")
    }

    private fun apple(label: String) = "_\$!<$label>!\$_"
}
