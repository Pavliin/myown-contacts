package app.myown.contacts.sync

import android.os.DeadObjectException
import app.myown.contacts.R
import app.myown.core.android.util.tr
import app.myown.core.dav.DavException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Un contact qui n'a pas pu être synchronisé : la raison est gardée en code, pour être affichée dans la langue du moment. */
data class SyncFailure(val name: String, val reason: Reason, val code: Int = 0, val sending: Boolean = true) {
    enum class Reason { FORBIDDEN, TOO_LARGE, STORAGE_FULL, REFUSED, SERVER, PHONE, UNREADABLE }

    fun message(): String = when (reason) {
        Reason.FORBIDDEN -> tr(R.string.failure_forbidden)
        Reason.TOO_LARGE -> tr(R.string.failure_too_large)
        Reason.STORAGE_FULL -> tr(R.string.failure_storage_full)
        Reason.REFUSED -> tr(R.string.failure_refused, code)
        Reason.SERVER -> tr(R.string.failure_server, code)
        Reason.PHONE -> tr(R.string.failure_phone)
        Reason.UNREADABLE -> tr(R.string.failure_unreadable)
    }

    companion object {
        fun of(name: String, e: Exception, sending: Boolean): SyncFailure {
            val code = (e as? DavException)?.code ?: return SyncFailure(name, Reason.PHONE, sending = sending)
            val reason = when {
                code == 403 -> Reason.FORBIDDEN
                code == 413 -> Reason.TOO_LARGE
                code == 507 -> Reason.STORAGE_FULL
                code >= 500 -> Reason.SERVER
                else -> Reason.REFUSED
            }
            return SyncFailure(name, reason, code, sending)
        }

        /**
         * Erreurs qui concernent toute la synchro, pas une fiche : accès refusé, serveur en maintenance
         * ou qui demande de ralentir, réseau coupé, carnet du téléphone fermé ou interdit.
         */
        fun stopsEverything(e: Exception): Boolean = when (e) {
            is CancellationException, is SecurityException, is DeadObjectException -> true
            is DavException -> e.code in setOf(401, 429, 503)
            else -> e is IOException
        }

        fun toJson(list: List<SyncFailure>): String = JSONArray().apply {
            list.forEach { put(JSONObject().put("name", it.name).put("reason", it.reason.name).put("code", it.code).put("sending", it.sending)) }
        }.toString()

        fun fromJson(text: String?): List<SyncFailure> = runCatching {
            val arr = JSONArray(text ?: "[]")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                SyncFailure(o.getString("name"), Reason.valueOf(o.getString("reason")), o.optInt("code"), o.optBoolean("sending", true))
            }
        }.getOrDefault(emptyList())
    }
}
