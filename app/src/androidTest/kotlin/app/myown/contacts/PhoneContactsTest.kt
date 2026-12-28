package app.myown.contacts

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentProviderClient
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import app.myown.contacts.sync.ACCOUNT_TYPE
import app.myown.contacts.sync.Card
import app.myown.contacts.sync.Extras
import app.myown.contacts.sync.LocalContacts
import app.myown.contacts.sync.LocalRaw
import app.myown.contacts.sync.Relations
import app.myown.core.vcard.Address
import app.myown.core.vcard.Contact
import app.myown.core.vcard.Name
import app.myown.core.vcard.Typed
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * [LocalContacts] avec le vrai carnet d'adresses d'Android : ce qu'un carnet simulé ne peut pas prouver.
 * Les gestes de l'utilisateur passent par l'adresse ordinaire du carnet, comme dans l'appli Contacts.
 */
@RunWith(AndroidJUnit4::class)
class PhoneContactsTest {
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val account = Account("essai@exemple", ACCOUNT_TYPE)
    private lateinit var provider: ContentProviderClient
    private lateinit var phone: LocalContacts
    private val book = "https://exemple/dav/perso/"

    @Before fun setUp() {
        AccountManager.get(context).addAccountExplicitly(account, null, null)
        ContentResolver.setIsSyncable(account, ContactsContract.AUTHORITY, 0) // pas de vraie synchro pendant l'essai
        provider = resolver.acquireContentProviderClient(ContactsContract.AUTHORITY)!!
        phone = LocalContacts(provider, account, context.resources)
        phone.ensureVisible()
    }

    @After fun tearDown() {
        phone.all().forEach { phone.delete(it.id) }
        phone.tidyGroups()
        provider.close()
        AccountManager.get(context).removeAccountExplicitly(account)
    }

    private fun contact(name: String) = Contact(uid = name, formattedName = name, name = Name(given = name))

    private fun save(card: Card): LocalRaw {
        val href = "/dav/perso/${card.contact.uid}.vcf"
        phone.upsert(phone.byHref(href), href, book, "\"1\"", card)
        return phone.byHref(href)!!
    }

    private fun reload(raw: LocalRaw) = phone.all().first { it.id == raw.id }
    private fun read(raw: LocalRaw) = phone.read(raw, "x", null)

    /** Ajoute une ligne à une fiche, comme l'appli Contacts. */
    private fun userAdds(raw: Long, mime: String, vararg values: Pair<String, Any>) = resolver.insert(Data.CONTENT_URI, ContentValues().apply {
        put(Data.RAW_CONTACT_ID, raw); put(Data.MIMETYPE, mime)
        values.forEach { (k, v) -> if (v is Int) put(k, v) else put(k, v.toString()) }
    })

    private fun groups(): Map<String, Long> = buildMap {
        resolver.query(Groups.CONTENT_URI, arrayOf(Groups.TITLE, Groups._ID), "${Groups.ACCOUNT_TYPE}=? AND ${Groups.DELETED}=0", arrayOf(ACCOUNT_TYPE), null)!!
            .use { while (it.moveToNext()) put(it.getString(0), it.getLong(1)) }
    }

    @Test fun uneFicheCompleteSeRelitALIdentique() {
        val card = Card(
            Contact(
                uid = "x", formattedName = "Dr Claire Anne Martin", name = Name("Dr", "Claire", "Anne", "Martin", null), nickname = "Clairette",
                organization = "Hôpital", department = "Urgences", title = "Médecin",
                phones = listOf(Typed("0601020304", Typed.CELL), Typed("0478000000", Typed.custom("Secrétariat"))),
                emails = listOf(Typed("claire@exemple.fr", Typed.WORK)),
                addresses = listOf(Address(Typed.HOME, null, null, "3 rue des Lilas", "Lyon", null, "69003", "France")),
                websites = listOf("https://exemple.fr"), note = "Allergique aux chats", birthday = "--04-12",
            ),
            Extras(
                listOf("Amis", "Chorale"),
                listOf(Typed("2010-06-12", Extras.ANNIVERSARY), Typed("2020-09-01", Typed.custom("Rentrée"))),
                listOf(Typed("Paul", Relations.SPOUSE), Typed("Luc", Relations.SIBLING), Typed("Zoé", Typed.custom("Marraine"))),
            ),
        )
        val raw = save(card)
        val back = read(raw)
        assertEquals(card.contact, back.contact)
        assertEquals(card.extras.groups.toSet(), back.extras.groups.toSet())
        assertEquals(card.extras.dates.toSet(), back.extras.dates.toSet())
        assertEquals(card.extras.relations.toSet(), back.extras.relations.toSet())
        assertFalse("nos écritures ne comptent pas comme des modifications", raw.dirty)
        assertTrue(raw.complete)
    }

    @Test fun lesFichesDesAutresComptesNeSontPasTouchees() {
        // Un contact du téléphone, hors de tout compte.
        val other = ContentUris.parseId(resolver.insert(RawContacts.CONTENT_URI, ContentValues().apply {
            putNull(RawContacts.ACCOUNT_TYPE); putNull(RawContacts.ACCOUNT_NAME)
        })!!)
        try {
            userAdds(other, StructuredName.CONTENT_ITEM_TYPE, StructuredName.GIVEN_NAME to "Voisin")
            userAdds(other, Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to "0600000000", Phone.TYPE to Phone.TYPE_MOBILE)
            fun rows() = resolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.DATA1, Data.DATA_VERSION), "${Data.RAW_CONTACT_ID}=?", arrayOf("$other"), Data._ID)!!
                .use { c -> buildList { while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1), c.getInt(2))) } }
            val before = rows()
            assertEquals(2, before.size)

            val raw = save(Card(contact("Voisin").copy(phones = listOf(Typed("0600000000", Typed.CELL)))))
            assertEquals("seules nos fiches sont vues", listOf(raw.id), phone.all().map { it.id })
            assertTrue(phone.dirty().isEmpty())
            save(Card(contact("Voisin").copy(note = "modifié")))
            phone.applyGroupChanges(); phone.tidyGroups()
            phone.all().forEach { phone.delete(it.id) }
            assertEquals(before, rows())
        } finally {
            resolver.delete(ContentUris.withAppendedId(RawContacts.CONTENT_URI, other), null, null)
        }
    }

    @Test fun unePhotoDeTroisMoArriveReduiteEtLOriginalNeBougePas() {
        val side = 1500
        val pixels = Random(1).let { r -> IntArray(side * side) { r.nextInt() or (0xFF shl 24) } }
        val original = ByteArrayOutputStream().also { Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()
        assertTrue("photo d'essai de ${original.size} octets", original.size > 3_000_000)

        val raw = save(Card(contact("Ana").copy(photo = original)))
        val uri = android.net.Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw.id), RawContacts.DisplayPhoto.CONTENT_DIRECTORY)
        val shown = resolver.openAssetFileDescriptor(uri, "r")!!.use { it.createInputStream().readBytes() }
        assertTrue(BitmapFactory.decodeByteArray(shown, 0, shown.size).width >= 256)

        userAdds(raw.id, Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to "0601020304", Phone.TYPE to Phone.TYPE_MOBILE)
        val edited = reload(raw)
        assertTrue("la modification est à envoyer", edited.dirty)
        val sent = phone.read(edited, "Ana", original).contact
        assertEquals("0601020304", sent.phones.single().value.filter { it.isDigit() })
        assertArrayEquals("la photo envoyée est l'originale", original, sent.photo)
    }

    @Test fun ajouterEtRetirerUnGroupeSurLeTelephone() {
        val ana = save(Card(contact("Ana"), Extras(groups = listOf("Amis"))))
        val bob = save(Card(contact("Bob"), Extras(groups = listOf("Amis"))))
        assertEquals("un seul groupe pour les deux", setOf("Amis"), groups().keys)

        val neighbours = ContentUris.parseId(resolver.insert(Groups.CONTENT_URI, ContentValues().apply {
            put(Groups.ACCOUNT_NAME, account.name); put(Groups.ACCOUNT_TYPE, account.type); put(Groups.TITLE, "Voisins")
        })!!)
        userAdds(ana.id, GroupMembership.CONTENT_ITEM_TYPE, GroupMembership.GROUP_ROW_ID to neighbours)
        resolver.delete(Data.CONTENT_URI, "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=? AND ${GroupMembership.GROUP_ROW_ID}=?",
            arrayOf("${ana.id}", GroupMembership.CONTENT_ITEM_TYPE, "${groups()["Amis"]}"))

        phone.applyGroupChanges()
        assertEquals("seule Ana est à envoyer", listOf(ana.id), phone.dirty().map { it.id })
        assertEquals(listOf("Voisins"), read(reload(ana)).extras.groups)
        assertEquals(listOf("Amis"), read(reload(bob)).extras.groups)
    }

    @Test fun renommerOuSupprimerUnGroupeMarqueSesMembres() {
        val ana = save(Card(contact("Ana"), Extras(groups = listOf("Amis"))))
        val bob = save(Card(contact("Bob"), Extras(groups = listOf("Chorale"))))
        save(Card(contact("Eve")))
        resolver.update(ContentUris.withAppendedId(Groups.CONTENT_URI, groups().getValue("Amis")), ContentValues().apply { put(Groups.TITLE, "Copains") }, null, null)
        resolver.delete(ContentUris.withAppendedId(Groups.CONTENT_URI, groups().getValue("Chorale")), null, null)

        // Android vide le groupe supprimé sans rien dire de ses membres : la synchro les retrouve par leur vCard.
        assertEquals(listOf("Chorale"), phone.deletedGroups())
        assertTrue(phone.dirty().isEmpty())
        phone.markDirty(bob.id)
        phone.applyGroupChanges()
        assertTrue(phone.deletedGroups().isEmpty())
        assertEquals(setOf(ana.id, bob.id), phone.dirty().map { it.id }.toSet())
        assertEquals(listOf("Copains"), read(reload(ana)).extras.groups)
        assertTrue(read(reload(bob)).extras.groups.isEmpty())

        // Une fois envoyées, rien ne reste à faire ; un groupe vidé par le serveur disparaît.
        for (r in listOf(ana, bob)) phone.markClean(r.id, r.href!!, book, "\"2\"")
        phone.applyGroupChanges()
        assertTrue(phone.dirty().isEmpty())
        save(Card(contact("Ana")))
        phone.tidyGroups()
        assertNull(groups()["Copains"])
    }

    @Test fun uneSuppressionResteAEnvoyer() {
        val raw = save(Card(contact("Ana")))
        resolver.delete(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw.id), null, null)
        assertTrue(reload(raw).deleted && reload(raw).dirty)
        assertNotNull(phone.byHref(raw.href!!))
        phone.delete(raw.id)
        assertTrue(phone.all().isEmpty())
    }
}
