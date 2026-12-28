package app.myown.contacts.sync

import app.myown.core.vcard.Typed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardsTest {
    private fun card(vararg lines: String, version: String = "3.0") =
        (listOf("BEGIN:VCARD", "VERSION:$version", "UID:1", "FN:Ana", "N:;Ana;;;") + lines + "END:VCARD").joinToString("\r\n", postfix = "\r\n")
    private fun edit(text: String, change: (Extras) -> Extras) = Cards.write(Cards.read(text).let { it.copy(extras = change(it.extras)) }, text)

    @Test fun `lecture des formes de Nextcloud, d'Apple et d'Evolution`() {
        val e = Cards.read(card(
            "CATEGORIES:Amis,Club\\, le grand", "CATEGORIES:Amis",
            "item1.X-ABDATE;type=pref:2010-06-12", "item1.X-ABLABEL:_\$!<Anniversary>!\$_", "X-EVOLUTION-ANNIVERSARY:2010-06-12",
            "item2.X-ABDATE:1604-09-01", "item2.X-ABLABEL:Rentrée",
            "RELATED;TYPE=spouse:Paul", "RELATED;TYPE=friend;VALUE=uri:urn:uuid:42",
            "item3.X-ABRELATEDNAMES:Marie", "item3.X-ABLABEL:_\$!<Mother>!\$_", "item4.X-ABRELATEDNAMES:Luc", "item4.X-ABLABEL:Parrain",
        )).extras
        assertEquals(listOf("Amis", "Club, le grand"), e.groups)
        assertEquals(listOf(Typed("2010-06-12", Extras.ANNIVERSARY), Typed("--09-01", "custom:Rentrée")), e.dates)
        assertEquals(listOf(Typed("Paul", Relations.SPOUSE), Typed("Marie", Relations.MOTHER), Typed("Luc", "custom:Parrain")), e.relations)
    }

    @Test fun `tout ce qui est ecrit se relit a l'identique`() {
        val wanted = Extras(
            listOf("Amis", "Club, le grand"),
            listOf(Typed("2010-06-12", Extras.ANNIVERSARY), Typed("--09-01", "custom:Rentrée"), Typed("2020-01-02", Typed.OTHER)),
            (Relations.STANDARD + Relations.APPLE + "custom:Parrain" + Typed.OTHER).map { Typed("Nom $it; suite", it) },
        )
        for (v in listOf("3.0", "4.0")) assertEquals(v, wanted, Cards.read(edit(card(version = v)) { wanted }).extras)
    }

    @Test fun `ce qui ne change pas garde sa ligne, ce qui est illisible n'est pas touche`() {
        val lines = arrayOf("CATEGORIES;X-A=1:Amis", "ANNIVERSARY;VALUE=text:au printemps", "RELATED;TYPE=friend:urn:uuid:42",
            "item1.X-ABRELATEDNAMES;X-B=2:Marie", "item1.X-ABLABEL:_\$!<Mother>!\$_")
        val text = edit(card(*lines)) { it.copy(relations = it.relations + Typed("Paul", Relations.SPOUSE)) }
        lines.forEach { l -> assertTrue("$l\n$text", text.lines().any { it.equals(l, ignoreCase = true) }) }
        assertTrue("RELATED;TYPE=spouse:Paul" in text)
        val without = edit(text) { it.copy(relations = it.relations.filter { r -> r.type == Relations.SPOUSE }) }
        assertFalse("Marie" in without || "Mother" in without)
        assertTrue("urn:uuid:42" in without && "au printemps" in without)
    }
}
