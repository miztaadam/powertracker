package com.powertracker.domain.cloud

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudBackupPolicyTest {
    @Test fun uploadNow_gap() {
        assertTrue(CloudBackupPolicy.uploadNow(false, null, 0))
        assertFalse(CloudBackupPolicy.uploadNow(false, 1_000, 1_000 + 3_599_999))
        assertTrue(CloudBackupPolicy.uploadNow(false, 1_000, 1_000 + 3_600_000))
        assertTrue(CloudBackupPolicy.uploadNow(true, 1_000, 1_001))
    }

    @Test fun refreshDue_moreThan180DaysSinceTheLastSave() {
        val days180 = 180L * 86_400_000
        assertFalse(CloudBackupPolicy.refreshDue(null, days180 * 3)) // never saved: the content decides
        assertFalse(CloudBackupPolicy.refreshDue(1_000, 1_000 + days180))
        assertTrue(CloudBackupPolicy.refreshDue(1_000, 1_000 + days180 + 1))
        assertFalse(CloudBackupPolicy.refreshDue(1_000, 1_000))
    }

    @Test fun failingCard_after7Days_onlyWhenOn() {
        assertFalse(CloudBackupPolicy.failingCardDue(true, null, 10L * 86_400_000))
        assertFalse(CloudBackupPolicy.failingCardDue(true, 0, 604_799_999))
        assertTrue(CloudBackupPolicy.failingCardDue(true, 0, 604_800_000))
        assertFalse(CloudBackupPolicy.failingCardDue(false, 0, 604_800_000))
    }

    @Test fun saveCodeCard() {
        assertTrue(CloudBackupPolicy.saveCodeCardDue(true, true, false))
        assertFalse(CloudBackupPolicy.saveCodeCardDue(true, false, false)) // the screen itself is still to come
        assertFalse(CloudBackupPolicy.saveCodeCardDue(true, true, true))
        assertFalse(CloudBackupPolicy.saveCodeCardDue(false, true, false))
    }

    @Test fun lastSavedLine() {
        assertEquals("Not saved yet", CloudBackupPolicy.lastSavedLine(null, ""))
        assertEquals("Last saved today, 18:04", CloudBackupPolicy.lastSavedLine(0, "18:04"))
        assertEquals("Last saved yesterday, 18:04", CloudBackupPolicy.lastSavedLine(1, "18:04"))
        assertEquals("Last saved 9 days ago", CloudBackupPolicy.lastSavedLine(9, "18:04"))
    }

    @Test fun workouts() {
        assertEquals("1 workout", CloudBackupPolicy.workoutsText(1))
        assertEquals("142 workouts", CloudBackupPolicy.workoutsText(142))
    }
}
