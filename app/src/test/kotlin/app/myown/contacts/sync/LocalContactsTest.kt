package app.myown.contacts.sync

import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.myown.contacts.ui.MainActivity
import app.myown.core.vcard.Address
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalContactsTest {
    // ------------------------------------------------------------ Dates et adresses (CON-05)

    @Test fun `dates du carnet Android`() {
        mapOf(
            "1985-04-12" to "1985-04-12", "19850412" to "1985-04-12", " 1985-04-12 " to "1985-04-12",
            "--04-12" to "--04-12", "--0412" to "--04-12",
            "1985-04-12T00:00:00Z" to "1985-04-12", "19850412T101500" to "1985-04-12",
        ).forEach { (given, expected) -> assertEquals(given, expected, LocalContacts.normalizeDate(given)) }
    }

    @Test fun `dates invalides`() {
        listOf("", "12/04/1985", "avril 1985", "1985", "1985-04", "85-04-12", "-04-12").forEach { assertNull(it, LocalContacts.normalizeDate(it)) }
    }

    @Test fun `adresses sur plusieurs lignes`() {
        assertEquals("BP 12\nBât. C\n3 rue des Lilas\n69003 Lyon\nRhône\nFrance",
            LocalContacts.formatAddress(Address("home", "BP 12", "Bât. C", "3 rue des Lilas", "Lyon", "Rhône", "69003", "France")))
        assertEquals("3 rue des Lilas\nLyon", LocalContacts.formatAddress(Address(street = "3 rue des Lilas", city = "Lyon")))
        assertEquals("69003\nFrance", LocalContacts.formatAddress(Address(postcode = "69003", country = "France", region = " ")))
        assertEquals("", LocalContacts.formatAddress(Address()))
    }

    // ------------------------------------------------------------ Photos (CON-04)

    @Test fun `une grande photo est reduite pour le telephone`() {
        val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val noise = Random(1).let { r -> IntArray(1600 * 1200) { r.nextInt() or (0xFF shl 24) } }
        bitmap.setPixels(noise, 0, 1600, 0, 0, 1600, 1200)
        val big = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()
        assertTrue("photo d'essai de ${big.size} octets", big.size > 2_500_000)
        val small = PhonePhoto.forPhone(big)!!
        assertTrue("${small.size} octets", small.size <= PhonePhoto.MAX_BYTES)
        val size = BitmapFactory.decodeByteArray(small, 0, small.size)
        assertEquals(1080 to 810, size.width to size.height)
    }

    @Test fun `une petite photo n'est pas touchee, une image illisible est laissee de cote`() {
        val small = ByteArray(2000) { it.toByte() }
        assertArrayEquals(small, PhonePhoto.forPhone(small))
        assertNull(PhonePhoto.forPhone(ByteArray(PhonePhoto.MAX_BYTES + 1)))
        assertEquals(listOf(1, 1, 4, 8), listOf(800, 2000, 4500, 9000).map { PhonePhoto.sampleSize(it, 100) })
    }

    // ------------------------------------------------------------ Reconnexion (CON-14)

    @Test fun `une seule notification, qui ouvre l'appli et disparait`() {
        val context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.getSystemService(NotificationManager::class.java))
        repeat(3) { ReconnectNotice.show(context) }
        val n = shadow.allNotifications.single()
        assertEquals("Les contacts ne sont plus synchronisés", shadowOf(n).contentTitle)
        val intent = shadowOf(n.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        assertTrue(intent.getBooleanExtra(ReconnectNotice.EXTRA, false))
        ReconnectNotice.clear(context)
        assertEquals(0, shadow.size())
    }

    @Test fun `sans autorisation, pas de notification et pas d'erreur`() {
        val context = RuntimeEnvironment.getApplication()
        ReconnectNotice.show(context, allowed = false)
        assertEquals(0, shadowOf(context.getSystemService(NotificationManager::class.java)).size())
    }
}
