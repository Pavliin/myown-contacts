package app.myown.contacts.sync

/** Fréquence de la synchro périodique. [hours] est la valeur enregistrée ; 0 = manuel seulement. */
enum class SyncFrequency(val hours: Int) {
    HOURS_1(1), HOURS_2(2), HOURS_6(6), HOURS_24(24), MANUAL(0);

    /** Période à donner à Android, ou null si rien ne doit être planifié. */
    val periodSeconds: Long? get() = if (hours > 0) hours * 3600L else null

    companion object {
        val DEFAULT = HOURS_2

        /** Une valeur inconnue (réglage d'une autre version) revient au choix par défaut. */
        fun fromHours(hours: Int): SyncFrequency = entries.firstOrNull { it.hours == hours } ?: DEFAULT
    }
}
