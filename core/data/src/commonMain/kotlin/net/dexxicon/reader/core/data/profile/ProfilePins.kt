package net.dexxicon.reader.core.data.profile

import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8

/** issue #937 — how trying a PIN went. */
sealed interface PinCheck {
    data object Right : PinCheck

    data object Wrong : PinCheck

    /** Too many wrong tries: none is looked at for [seconds] more. */
    data class Wait(val seconds: Int) : PinCheck
}

/**
 * issue #937 — a profile's PIN: four digits, kept salted and hashed. It keeps a child out of a
 * grown-up's profile; it isn't encryption, and the app never says it is. After [TRIES] wrong
 * tries there's a wait of [WAIT_MS], which outlasts closing the app.
 */
object ProfilePins {
    const val LENGTH = 4
    const val TRIES = 5
    const val WAIT_MS = 30_000L

    // Slows down trying all 10,000 from a copy of the file; well under a blink on a phone.
    private const val ROUNDS = 4_000

    fun isValid(pin: String): Boolean = pin.length == LENGTH && pin.all { it in '0'..'9' }

    fun make(pin: String, salt: ByteString): ProfilePin {
        require(isValid(pin)) { "A PIN is $LENGTH digits" }
        return ProfilePin(salt.hex(), hash(pin, salt))
    }

    /** Tries [entered] at [now]: what to tell the reader, and the PIN with the try noted. */
    fun check(pin: ProfilePin, entered: String, now: Long): Pair<PinCheck, ProfilePin> {
        waitLeft(pin, now)?.let { return PinCheck.Wait(it) to pin }
        if (hash(entered, pin.salt.decodeHex()) == pin.hash) return PinCheck.Right to pin.copy(wrong = 0, waitUntil = 0L)
        val wrong = pin.wrong + 1
        if (wrong < TRIES) return PinCheck.Wrong to pin.copy(wrong = wrong, waitUntil = 0L)
        return PinCheck.Wait((WAIT_MS / 1000).toInt()) to pin.copy(wrong = 0, waitUntil = now + WAIT_MS)
    }

    /**
     * Whole seconds before the next try, or null when there's no wait. A clock set back can't make
     * the wait longer than [WAIT_MS].
     */
    fun waitLeft(pin: ProfilePin, now: Long): Int? {
        val left = pin.waitUntil - now
        return if (left in 1..WAIT_MS) ((left + 999) / 1000).toInt() else null
    }

    private fun hash(pin: String, salt: ByteString): String {
        var digest = (salt.hex() + pin).encodeUtf8().sha256()
        repeat(ROUNDS) { digest = digest.sha256() }
        return digest.hex()
    }
}
