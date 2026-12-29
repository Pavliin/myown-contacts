package app.myown.contacts.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncFrequencyTest {
    @Test
    fun `les choix proposés sont 1, 2, 6, 24 h et manuel`() {
        assertEquals(listOf(1, 2, 6, 24, 0), SyncFrequency.entries.map { it.hours })
    }

    @Test
    fun `par défaut, toutes les 2 heures`() {
        assertEquals(7200L, SyncFrequency.DEFAULT.periodSeconds)
    }

    @Test
    fun `manuel ne planifie rien`() {
        assertNull(SyncFrequency.MANUAL.periodSeconds)
    }

    @Test
    fun `la valeur enregistrée redonne le même choix`() {
        SyncFrequency.entries.forEach { assertEquals(it, SyncFrequency.fromHours(it.hours)) }
    }

    @Test
    fun `une valeur inconnue revient au choix par défaut`() {
        assertEquals(SyncFrequency.DEFAULT, SyncFrequency.fromHours(5))
    }
}
