package app.myown.contacts.sync

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Service
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.provider.ContactsContract
import app.myown.contacts.ui.MainActivity

const val ACCOUNT_TYPE = "app.myown.contacts"
const val AUTHORITY = ContactsContract.AUTHORITY

/**
 * Compte Android qui porte les contacts. Il ne contient aucun secret : le mot de passe
 * d'application reste dans l'[app.myown.core.android.auth.AccountStore] chiffré de l'appli.
 */
object Accounts {
    /** Synchro périodique (le serveur ne pousse rien) ; une modification sur le téléphone part tout de suite. */
    private const val PERIOD_SECONDS = 2L * 60 * 60

    fun current(context: Context): Account? = AccountManager.get(context).getAccountsByType(ACCOUNT_TYPE).firstOrNull()

    /** Crée le compte (un seul) au nom donné et active la synchro automatique. */
    fun ensure(context: Context, name: String): Account {
        val am = AccountManager.get(context)
        val existing = am.getAccountsByType(ACCOUNT_TYPE)
        existing.firstOrNull { it.name == name }?.let { configure(it); return it }
        existing.forEach { am.removeAccountExplicitly(it) }
        val account = Account(name, ACCOUNT_TYPE)
        am.addAccountExplicitly(account, null, null)
        configure(account)
        return account
    }

    private fun configure(account: Account) {
        ContentResolver.setIsSyncable(account, AUTHORITY, 1)
        ContentResolver.setSyncAutomatically(account, AUTHORITY, true)
        ContentResolver.addPeriodicSync(account, AUTHORITY, Bundle.EMPTY, PERIOD_SECONDS)
    }

    /** Retire le compte : Android efface alors tous ses contacts du téléphone (rien n'est supprimé sur Nextcloud). */
    fun remove(context: Context) {
        val am = AccountManager.get(context)
        am.getAccountsByType(ACCOUNT_TYPE).forEach { am.removeAccountExplicitly(it) }
    }

    fun requestSync(context: Context) {
        val account = current(context) ?: return
        ContentResolver.requestSync(account, AUTHORITY, Bundle().apply {
            putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
            putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
        })
    }
}

/** Authentificateur minimal : « Ajouter un compte » dans les réglages ouvre simplement l'appli. */
class AuthenticatorService : Service() {
    private val authenticator by lazy { Authenticator(this) }
    override fun onBind(intent: Intent?): IBinder? = authenticator.iBinder

    private class Authenticator(private val context: Context) : AbstractAccountAuthenticator(context) {
        override fun addAccount(r: AccountAuthenticatorResponse?, accountType: String?, authTokenType: String?, features: Array<out String>?, options: Bundle?) =
            Bundle().apply { putParcelable(AccountManager.KEY_INTENT, Intent(context, MainActivity::class.java)) }

        override fun editProperties(r: AccountAuthenticatorResponse?, accountType: String?) = null
        override fun confirmCredentials(r: AccountAuthenticatorResponse?, account: Account?, options: Bundle?) = null
        override fun getAuthToken(r: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?) = null
        override fun getAuthTokenLabel(authTokenType: String?) = null
        override fun updateCredentials(r: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?) = null
        override fun hasFeatures(r: AccountAuthenticatorResponse?, account: Account?, features: Array<out String>?) =
            Bundle().apply { putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false) }
    }
}
