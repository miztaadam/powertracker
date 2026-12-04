package com.powertracker.domain.cloud

/** When the cloud backup uploads, when its cards show, and the two lines of text they use. */
object CloudBackupPolicy {
    const val MIN_GAP_MS = 3_600_000L
    const val FAILING_AFTER_MS = 604_800_000L

    fun uploadNow(force: Boolean, lastAttemptAtMs: Long?, nowMs: Long): Boolean =
        force || lastAttemptAtMs == null || nowMs - lastAttemptAtMs >= MIN_GAP_MS

    fun failingCardDue(on: Boolean, pendingSinceMs: Long?, nowMs: Long): Boolean =
        on && pendingSinceMs != null && nowMs - pendingSinceMs >= FAILING_AFTER_MS

    fun saveCodeCardDue(on: Boolean, screenSeen: Boolean, codeSaved: Boolean): Boolean =
        on && screenSeen && !codeSaved

    fun lastSavedLine(daysAgo: Int?, time: String): String = when {
        daysAgo == null -> "Not saved yet"
        daysAgo <= 0 -> "Last saved today, $time"
        daysAgo == 1 -> "Last saved yesterday, $time"
        else -> "Last saved $daysAgo days ago"
    }

    fun workoutsText(n: Int): String = if (n == 1) "1 workout" else "$n workouts"
}
