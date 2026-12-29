package app.myown.contacts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.myown.contacts.sync.SyncFailure
import app.myown.contacts.sync.SyncStatus
import app.myown.contacts.ui.FailuresScreen
import app.myown.contacts.ui.SyncCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val failures = listOf(
        SyncFailure("Ana", SyncFailure.Reason.TOO_LARGE, 413),
        SyncFailure("Bob", SyncFailure.Reason.UNREADABLE, sending = false),
    )

    @Test fun `l'ecran principal compte les echecs et ouvre la liste`() {
        val log = mutableListOf<String>()
        var status by mutableStateOf(SyncStatus(lastSuccess = 1, failures = failures))
        compose.setContent { SyncCard(status, false, 1, {}, { log += "liste" }, { log += "connexion" }) }
        compose.onNodeWithText("2 contacts non synchronisés").performClick()
        assertEquals(listOf("liste"), log)
        status = SyncStatus(lastSuccess = 1)
        compose.waitForIdle()
        compose.onAllNodesWithText("non synchronisé", substring = true).assertCountEquals(0)
    }

    @Test fun `un acces refuse propose de se reconnecter`() {
        val log = mutableListOf<String>()
        val status = SyncStatus(error = "Accès refusé : reconnectez-vous", signInNeeded = true)
        compose.setContent { SyncCard(status, false, 1, {}, {}, { log += "connexion" }) }
        compose.onNodeWithText("Se reconnecter").performClick()
        assertEquals(listOf("connexion"), log)
    }

    @Test fun `la liste montre l'icone, le nom et la raison`() {
        compose.setContent { FailuresScreen(failures) {} }
        compose.onNodeWithText("Ana").assertExists()
        compose.onNodeWithText("Trop lourd pour le serveur, souvent à cause de la photo").assertExists()
        compose.onNodeWithText("La fiche est abîmée sur le serveur").assertExists()
        compose.onNodeWithContentDescription("Retour").assertExists()
    }
}
