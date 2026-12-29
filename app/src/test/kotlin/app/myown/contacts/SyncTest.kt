package app.myown.contacts

import app.myown.contacts.sync.CardFiles
import app.myown.contacts.sync.Cards
import app.myown.contacts.sync.ContactsSyncer
import app.myown.contacts.sync.Extras
import app.myown.contacts.sync.Relations
import app.myown.contacts.sync.SyncFailure.Reason
import app.myown.contacts.sync.SyncStatus
import app.myown.core.dav.DavException
import app.myown.core.vcard.Contact
import app.myown.core.vcard.Name
import app.myown.core.vcard.Typed
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** Synchro complète entre un carnet en mémoire et un faux serveur CardDAV : les cas où des données pourraient se perdre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
class SyncTest {
    private val app = RuntimeEnvironment.getApplication() as ContactsApp
    private val dav = FakeCardDav()
    private val phone = MemoryPhoneBook()
    private val files = CardFiles(app)
    private val book = "/dav/perso/"

    @After fun close() = dav.server.shutdown()

    private fun sync(): SyncStatus = runBlocking { ContactsSyncer(phone, dav.client(), app.prefs, files).run() }.also(app.prefs::saveStatus)

    private fun card(name: String, vararg lines: String) =
        (listOf("BEGIN:VCARD", "VERSION:3.0", "UID:$name", "FN:$name", "N:;$name;;;") + lines + "END:VCARD").joinToString("\r\n", postfix = "\r\n")
    private fun serve(name: String, vararg lines: String, inBook: String = book) = dav.store("$inBook$name.vcf", card(name, *lines))
    private fun onServer(name: String, inBook: String = book) = dav.cards["$inBook$name.vcf"]?.second
    private fun Contact.withPhone(number: String) = copy(phones = phones + Typed(number, Typed.CELL))

    // ------------------------------------------------------------ Envoi

    @Test fun `un contact cree sur le telephone arrive sur le serveur`() {
        phone.userCreates(Contact(formattedName = "Zoé", name = Name(given = "Zoé")).withPhone("0601"))
        val status = sync()
        assertEquals("1 envoyé", status.lastChanges)
        val (path, card) = dav.cards.entries.single()
        assertTrue(path.startsWith(book) && "FN:Zoé" in card.second && "0601" in card.second)
        assertEquals(path, phone.raw("Zoé").href)
        sync()
        assertEquals("rien n'est renvoyé ensuite", 1, dav.writes.size)
    }

    @Test fun `une modification garde les champs que le telephone ne connait pas`() {
        serve("Ana", "CATEGORIES:Amis", "X-TRUC:1")
        sync()
        phone.userEdits("Ana") { it.withPhone("0601") }
        sync()
        assertTrue(listOf("0601", "CATEGORIES:Amis", "X-TRUC:1").all { it in onServer("Ana")!! })
    }

    @Test fun `une suppression part au serveur`() {
        serve("Ana"); serve("Bob")
        sync()
        phone.userDeletes("Ana")
        sync()
        assertEquals(setOf("${book}Bob.vcf"), dav.cards.keys)
        assertNull(phone.named("Ana"))
    }

    @Test fun `en cas de conflit les ajouts des deux cotes restent`() {
        serve("Ana", "TEL;TYPE=CELL:0601")
        sync()
        phone.userEdits("Ana") { it.withPhone("0602") }
        serve("Ana", "TEL;TYPE=CELL:0601", "NOTE:du web")
        sync()
        assertTrue(listOf("0601", "0602", "NOTE:du web").all { it in onServer("Ana")!! })
        assertEquals("du web", phone.named("Ana")!!.note)
        assertEquals(2, phone.named("Ana")!!.phones.size)
    }

    @Test fun `supprimee sur le telephone mais modifiee ailleurs la fiche revient`() {
        serve("Ana")
        sync()
        phone.userDeletes("Ana")
        serve("Ana", "NOTE:important")
        sync()
        assertNotNull(onServer("Ana"))
        assertEquals("important", phone.named("Ana")!!.note)
    }

    @Test fun `modifiee sur le telephone mais supprimee ailleurs la fiche est recreee avec tous ses champs`() {
        serve("Ana", "CATEGORIES:Amis")
        sync()
        phone.userEdits("Ana") { it.withPhone("0601") }
        dav.remove("${book}Ana.vcf")
        sync()
        assertTrue("0601" in onServer("Ana")!! && "CATEGORIES:Amis" in onServer("Ana")!!)
        assertNotNull(phone.named("Ana"))
    }

    @Test fun `dans un carnet en lecture seule la modification est annulee`() {
        dav.books["/dav/famille/"] = false
        serve("Ana", "TEL;TYPE=CELL:0601", inBook = "/dav/famille/")
        sync()
        phone.userEdits("Ana") { it.withPhone("0602") }
        sync()
        assertEquals(1, phone.named("Ana")!!.phones.size)
        assertTrue(dav.writes.isEmpty())
    }

    // ------------------------------------------------------------ Réception

    @Test fun `les changements du serveur arrivent, creations, modifications et suppressions`() {
        serve("Ana"); serve("Bob")
        assertEquals("2 reçus", sync().lastChanges)
        serve("Ana", "NOTE:x"); serve("Cléo"); dav.remove("${book}Bob.vcf")
        assertEquals("2 reçus, 1 retiré", sync().lastChanges)
        assertEquals("x", phone.named("Ana")!!.note)
        assertNull(phone.named("Bob"))
        assertNotNull(phone.named("Cléo"))
        assertTrue("rien n'est renvoyé au serveur", dav.writes.isEmpty())
    }

    // ------------------------------------------------------------ Groupes, dates et relations (CON-19, CON-20)

    @Test fun `groupes, dates et relations circulent dans les deux sens`() {
        serve("Ana", "CATEGORIES:Amis,Chorale", "ANNIVERSARY:2010-06-12", "RELATED;TYPE=spouse:Paul", "X-TRUC:1")
        sync()
        val got = phone.extras("Ana")
        assertEquals(listOf("Amis", "Chorale"), got.groups)
        assertEquals(listOf(Typed("2010-06-12", Extras.ANNIVERSARY)), got.dates)
        assertEquals(listOf(Typed("Paul", Relations.SPOUSE)), got.relations)
        phone.userEditsExtras("Ana") { it.copy(groups = listOf("Chorale", "Voisins"), relations = it.relations + Typed("Léa", Relations.CHILD)) }
        sync()
        val card = onServer("Ana")!!
        assertTrue(card, listOf("CATEGORIES:Chorale,Voisins", "ANNIVERSARY:2010-06-12", "RELATED;TYPE=spouse:Paul", "RELATED;TYPE=child:Léa", "X-TRUC:1").all { it in card })
    }

    @Test fun `un groupe ajoute de chaque cote donne les deux`() {
        serve("Ana", "CATEGORIES:Amis")
        sync()
        phone.userEditsExtras("Ana") { it.copy(groups = it.groups + "Voisins") }
        serve("Ana", "CATEGORIES:Amis,Chorale")
        sync()
        assertEquals(setOf("Amis", "Chorale", "Voisins"), phone.extras("Ana").groups.toSet())
        assertEquals(setOf("Amis", "Chorale", "Voisins"), Cards.read(onServer("Ana")!!).extras.groups.toSet())
    }

    @Test fun `un groupe supprime sur le telephone disparait de ses membres, et d'eux seuls`() {
        serve("Ana", "CATEGORIES:Amis,Chorale"); serve("Bob", "CATEGORIES:Chorale"); serve("Eve")
        sync()
        phone.userDeletesGroup("Amis")
        sync()
        assertEquals(listOf("PUT ${book}Ana.vcf"), dav.writes)
        assertEquals(listOf("Chorale"), Cards.read(onServer("Ana")!!).extras.groups)
        sync()
        assertEquals(1, dav.writes.size)
    }

    @Test fun `apres la mise a jour de l'appli rien n'est pris pour un retrait`() {
        serve("Ana", "CATEGORIES:Amis", "RELATED;TYPE=spouse:Paul"); serve("Bob", "CATEGORIES:Amis")
        sync()
        phone.fromOldVersion("Ana"); phone.fromOldVersion("Bob")
        phone.userEdits("Ana") { it.withPhone("0601") }
        sync()
        assertTrue(listOf("0601", "CATEGORIES:Amis", "RELATED;TYPE=spouse:Paul").all { it in onServer("Ana")!! })
        assertEquals("Paul", phone.extras("Ana").relations.single().value)
        assertEquals("une fiche non modifiée est complétée aussi", listOf("Amis"), phone.extras("Bob").groups)
        assertEquals(1, dav.writes.size)
    }

    // ------------------------------------------------------------ Carnet décoché ou disparu (CON-02)

    @Test fun `decocher un carnet envoie d'abord ses modifications`() {
        dav.books["/dav/travail/"] = true
        serve("Ana", inBook = "/dav/travail/"); serve("Bob", inBook = "/dav/travail/")
        sync()
        phone.userEdits("Ana") { it.withPhone("0601") }
        app.prefs.setEnabled(dav.url("/dav/travail/"), false)
        sync()
        assertTrue("0601" in onServer("Ana", "/dav/travail/")!!)
        assertTrue(phone.contacts.isEmpty())
        assertEquals("rien n'est supprimé du serveur", 2, dav.cards.size)
    }

    @Test fun `si l'envoi echoue la fiche du carnet decoche reste et repart`() {
        dav.books["/dav/travail/"] = true
        serve("Ana", inBook = "/dav/travail/"); serve("Bob", inBook = "/dav/travail/")
        sync()
        phone.userEdits("Ana") { it.withPhone("0601") }
        app.prefs.setEnabled(dav.url("/dav/travail/"), false)
        dav.errors["/dav/travail/Ana.vcf"] = 500
        assertEquals(listOf("Ana"), sync().failures.map { it.name })
        assertEquals("seule la fiche à renvoyer reste", listOf("Ana"), phone.contacts.values.map { it.displayName })
        dav.errors.clear()
        assertTrue(sync().failures.isEmpty())
        assertTrue("0601" in onServer("Ana", "/dav/travail/")!!)
        assertTrue(phone.contacts.isEmpty())
    }

    @Test fun `un carnet disparu laisse ses modifications dans le carnet des nouveaux contacts`() {
        dav.books["/dav/travail/"] = true
        serve("Ana", "CATEGORIES:Amis", inBook = "/dav/travail/"); serve("Bob", inBook = "/dav/travail/")
        sync()
        phone.userEdits("Ana") { it.withPhone("0601") }
        dav.books.remove("/dav/travail/"); dav.cards.clear()
        sync()
        assertTrue("0601" in onServer("Ana")!! && "CATEGORIES:Amis" in onServer("Ana")!!)
        assertEquals(listOf("Ana"), phone.contacts.values.map { it.displayName })
        assertEquals(dav.url(book), phone.raw("Ana").book)
    }

    // ------------------------------------------------------------ Erreurs fiche par fiche (CON-03, CON-13)

    @Test fun `une fiche refusee n'arrete pas les autres`() {
        listOf("Ana", "Bob", "Eve").forEach { n -> serve(n) }
        sync()
        listOf("Ana", "Bob", "Eve").forEach { n -> phone.userEdits(n) { it.withPhone("0601") } }
        dav.errors["${book}Ana.vcf"] = 403
        val status = sync()
        assertTrue("0601" in onServer("Bob")!! && "0601" in onServer("Eve")!!)
        assertTrue("elle reste à envoyer", phone.raw("Ana").dirty)
        assertEquals("Ana" to Reason.FORBIDDEN, status.failures.single().let { it.name to it.reason })
        assertEquals("gardé d'un lancement à l'autre", status.failures, SyncPrefs(app).loadStatus().failures)
        dav.errors.clear()
        assertTrue(sync().failures.isEmpty())
        assertTrue("0601" in onServer("Ana")!!)
    }

    @Test fun `une fiche que le telephone refuse est redemandee jusqu'a ce qu'elle passe`() {
        serve("Ana"); serve("Bob"); phone.refuses += "Ana"
        val first = sync()
        assertEquals(Reason.PHONE to false, first.failures.single().let { it.reason to it.sending })
        assertNotNull(phone.named("Bob"))
        assertEquals("toujours en échec, toujours signalée", 1, sync().failures.size)
        phone.refuses.clear()
        assertTrue(sync().failures.isEmpty())
        assertNotNull(phone.named("Ana"))
    }

    @Test fun `une carte abimee est signalee par son nom et oubliee si elle disparait`() {
        serve("Bob"); dav.store("${book}Ana.vcf", "FN:Ana\r\nn'importe quoi")
        assertEquals("Ana" to Reason.UNREADABLE, sync().failures.single().let { it.name to it.reason })
        assertNotNull(phone.named("Bob"))
        dav.remove("${book}Ana.vcf")
        assertTrue(sync().failures.isEmpty())
    }

    @Test fun `un acces refuse ou un serveur en maintenance arrete la synchro sans rien perdre`() {
        serve("Ana"); serve("Bob")
        sync()
        for (n in listOf("Ana", "Bob")) phone.userEdits(n) { it.withPhone("0601") }
        for (code in listOf(401, 503)) {
            dav.errors["${book}Ana.vcf"] = code
            assertEquals(code, assertThrows(DavException::class.java) { sync() }.code)
        }
        assertTrue(phone.raw("Ana").dirty && phone.raw("Bob").dirty)
        assertTrue(dav.writes.isEmpty())
    }

    @Test fun `une coupure du reseau arrete la synchro`() {
        serve("Ana")
        sync()
        phone.userEdits("Ana") { it.withPhone("0601") }
        dav.server.shutdown()
        assertThrows(IOException::class.java) { sync() }
        assertTrue(phone.raw("Ana").dirty)
    }

    @Test fun `le carnet manquant est cree`() {
        dav.books.clear()
        phone.userCreates(Contact(formattedName = "Zoé"))
        sync()
        assertTrue(dav.cards.keys.single().startsWith("/dav/contacts/"))
    }
}
