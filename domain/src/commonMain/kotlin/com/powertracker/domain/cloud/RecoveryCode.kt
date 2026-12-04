package com.powertracker.domain.cloud

/** The 25-character recovery code that unlocks a cloud backup. Crockford base32: no I, L, O or U. */
object RecoveryCode {
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val LENGTH = 25

    /** Character i is `ALPHABET[bytes[i] and 31]`. Needs exactly [LENGTH] random bytes. */
    fun fromRandom(bytes: ByteArray): String {
        require(bytes.size == LENGTH) { "A recovery code needs exactly $LENGTH random bytes" }
        return bytes.map { ALPHABET[it.toInt() and 31] }.joinToString("")
    }

    /** The canonical 25 characters for anything a person might type or paste, or null when it is not a code. */
    fun normalize(input: String): String? {
        var s = input.uppercase().filter { it != ' ' && it != '-' }
        if (s.length == LENGTH + 4 && s.startsWith("GRIT")) s = s.drop(4)
        s = s.map { if (it == 'O') '0' else if (it == 'I' || it == 'L') '1' else it }.joinToString("")
        return if (s.length == LENGTH && s.all { it in ALPHABET }) s else null
    }

    /** `GRIT-XXXXX-XXXXX-XXXXX-XXXXX-XXXXX` for a canonical code. */
    fun display(code: String): String = "GRIT-" + code.chunked(5).joinToString("-")
}
