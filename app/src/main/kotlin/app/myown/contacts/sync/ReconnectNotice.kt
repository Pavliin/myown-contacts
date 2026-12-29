package app.myown.contacts.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import app.myown.contacts.R
import app.myown.contacts.ui.MainActivity
import app.myown.core.android.util.tr

/** Notification « reconnectez-vous » : la synchro tourne appli fermée, un accès révoqué passerait inaperçu. */
object ReconnectNotice {
    private const val CHANNEL = "reconnect"
    private const val ID = 1
    const val EXTRA = "reconnect"

    private fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, allowed: Boolean = allowed(context)) {
        if (!allowed) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.sign_in_problems), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).putExtra(EXTRA, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Toujours le même numéro, et une seule alerte : les échecs suivants ne font que la garder à jour.
        manager.notify(ID, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_reconnect)
            .setContentTitle(tr(R.string.contacts_are_no_longer_synced))
            .setContentText(tr(R.string.access_was_revoked_tap_to_sign_in_again))
            .setStyle(NotificationCompat.BigTextStyle().bigText(tr(R.string.access_was_revoked_tap_to_sign_in_again)))
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
}
