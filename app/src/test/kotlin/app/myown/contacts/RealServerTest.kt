package app.myown.contacts

import app.myown.contacts.sync.Card
import app.myown.contacts.sync.CardFiles
import app.myown.contacts.sync.Cards
import app.myown.contacts.sync.ContactsSyncer
import app.myown.contacts.sync.Extras
import app.myown.contacts.sync.Relations
import app.myown.core.dav.CardDavClient
import app.myown.core.dav.DavClient
import app.myown.core.dav.NcAccount
import app.myown.core.vcard.Contact
import app.myown.core.vcard.Name
import app.myown.core.vcard.Typed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Essai complet contre un vrai serveur CardDAV, avec un compte jetable : ses contacts « Essai » sont créés puis
 * supprimés. Sauté si `MYOWN_CARDDAV_URL`, `MYOWN_CARDDAV_USER` et `MYOWN_CARDDAV_PASSWORD` manquent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
class RealServerTest {
    @Test fun `connexion, creation, modification et suppression dans les deux sens`() = runBlocking {
        val url = System.getenv("MYOWN_CARDDAV_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val card = CardDavClient(DavClient(NcAccount(url, System.getenv("MYOWN_CARDDAV_USER"), System.getenv("MYOWN_CARDDAV_PASSWORD")), "MyOwn test"))
        val app = RuntimeEnvironment.getApplication() as ContactsApp
        val phone = MemoryPhoneBook()
        suspend fun sync() = ContactsSyncer(phone, card, app.prefs, CardFiles(app)).run().also { assertEquals(emptyList<Any>(), it.failures) }
        sync()

        // Du téléphone vers le serveur.
        phone.userCreates(Contact(formattedName = "Essai Zoé", name = Name(given = "Essai", family = "Zoé"), phones = listOf(Typed("0601", Typed.CELL))))
        phone.userEditsExtras("Essai Zoé") {
            Extras(listOf("Amis", "Club, le grand"), listOf(Typed("2010-06-12", Extras.ANNIVERSARY)), listOf(Typed("Paul", Relations.SPOUSE), Typed("Marie", Relations.MOTHER)))
        }
        sync()
        val href = phone.raw("Essai Zoé").href!!
        val book = phone.raw("Essai Zoé").book!!
        assertEquals(phone.extras("Essai Zoé").relations, Cards.read(card.get(href)!!.first).extras.relations)
        phone.userEdits("Essai Zoé") { it.copy(note = "du téléphone") }
        sync()
        val (text, etag) = card.get(href)!!
        assertEquals("du téléphone", Cards.read(text).contact.note)
        assertEquals("rien à renvoyer ni à recevoir", null, sync().lastChanges)

        // Du serveur vers le téléphone, avec un conflit.
        phone.userEdits("Essai Zoé") { it.copy(nickname = "Zouzou") }
        val web = Cards.read(text).let { it.copy(contact = it.contact.copy(phones = it.contact.phones + Typed("0602", Typed.WORK)), extras = it.extras.copy(groups = listOf("Amis", "Web"))) }
        card.put(href, Cards.write(web, text), etag)
        sync()
        val merged = phone.named("Essai Zoé")!!
        assertEquals("Zouzou" to 2, merged.nickname to merged.phones.size)
        assertEquals(setOf("Amis", "Web"), phone.extras("Essai Zoé").groups.toSet())
        val other = "${href.substringBeforeLast('/')}/essai-web.vcf"
        card.get(other)?.let { card.delete(other, it.second) }
        card.put(other, Cards.write(Card(Contact(uid = "essai-web", formattedName = "Essai Web")), null), null)
        sync()
        assertEquals(book, phone.raw("Essai Web").book)

        // Suppressions.
        phone.userDeletes("Essai Zoé")
        card.delete(other, card.get(other)!!.second)
        sync()
        assertNull(card.get(href))
        assertNull(phone.named("Essai Web"))
        assertTrue(phone.contacts.values.none { it.displayName.startsWith("Essai") })
    }
}
