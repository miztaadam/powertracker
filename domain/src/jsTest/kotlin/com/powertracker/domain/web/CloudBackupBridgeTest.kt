package com.powertracker.domain.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudBackupBridgeTest {
    @Test fun recoveryCodeRoundTripsThroughDisplay() {
        val x = GritDomain.recoveryCodeFromRandom(ByteArray(25) { (it * 7 + 3).toByte() })
        assertEquals(25, x.length)
        assertEquals(x, GritDomain.recoveryCodeNormalize(GritDomain.recoveryCodeDisplay(x)))
        assertNull(GritDomain.recoveryCodeNormalize("nope"))
    }

    @Test fun policyCrossesAsNumbersAndBooleans() {
        assertTrue(GritDomain.cloudUploadNow(false, null, 0.0))
        assertFalse(GritDomain.cloudUploadNow(false, 1_000.0, 1_000.0 + 3_599_999))
        assertTrue(GritDomain.cloudFailingCardDue(true, 0.0, 604_800_000.0))
        assertFalse(GritDomain.cloudFailingCardDue(true, null, 604_800_000.0))
        assertTrue(GritDomain.cloudSaveCodeCardDue(true, true, false))
        assertFalse(GritDomain.cloudRefreshDue(null, 1e12))
        assertFalse(GritDomain.cloudRefreshDue(1_000.0, 1_000.0 + 15_552_000_000))
        assertTrue(GritDomain.cloudRefreshDue(1_000.0, 1_000.0 + 15_552_000_001))
        assertEquals("Last saved yesterday, 18:04", GritDomain.cloudLastSavedLine(1, "18:04"))
        assertEquals("Not saved yet", GritDomain.cloudLastSavedLine(null, ""))
        assertEquals("2 workouts", GritDomain.cloudWorkoutsText(2))
    }
}
