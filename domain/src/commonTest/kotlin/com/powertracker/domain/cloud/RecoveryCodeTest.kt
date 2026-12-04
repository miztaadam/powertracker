package com.powertracker.domain.cloud

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecoveryCodeTest {
    @Test fun normalize_acceptsFormsOfTheSameCode() {
        val c = "7KQ0M2XD9PA3HVEW8TN5RB61C"
        listOf(c, c.lowercase(), RecoveryCode.display(c), RecoveryCode.display(c).lowercase().replace('-', ' '),
            c.replace('0', 'O').replace('1', 'I'), c.replace('1', 'l')).forEach { assertEquals(c, RecoveryCode.normalize(it)) }
        assertEquals("01111", RecoveryCode.normalize("OIiLl" + "0".repeat(20))!!.take(5))
    }

    @Test fun normalize_rejects() {
        listOf("", "7KQ4M2XD9PA3HVEW8TN5RB6J", "7KQ4M2XD9PA3HVEW8TN5RB6JCX", "UKQ4M2XD9PA3HVEW8TN5RB6JC", "7KQ4M2XD9PA3HVEW8TN5RB6J!")
            .forEach { assertNull(RecoveryCode.normalize(it)) }
    }

    @Test fun display_groupsOfFive() =
        assertEquals("GRIT-7KQ4M-2XD9P-A3HVE-W8TN5-RB6JC", RecoveryCode.display("7KQ4M2XD9PA3HVEW8TN5RB6JC"))

    @Test fun fromRandom_usesLowFiveBits() =
        assertEquals("0" + "Z" + "0".repeat(23), RecoveryCode.fromRandom(byteArrayOf(32, -1) + ByteArray(23)))
}
