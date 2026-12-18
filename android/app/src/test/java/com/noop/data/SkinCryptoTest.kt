package com.noop.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import javax.crypto.KeyGenerator

class SkinCryptoTest {
    private fun aes256() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun roundTripsAndUsesAFreshIvEachTime() {
        val key = aes256()
        val photo = ByteArray(5000) { (it * 31).toByte() }
        val a = SkinCrypto.seal(key, photo)
        val b = SkinCrypto.seal(key, photo)
        assertTrue(SkinCrypto.isSealed(a))
        assertFalse(a.contentEquals(b))                  // random IV: same photo, different file
        assertArrayEquals(photo, SkinCrypto.open(key, a))
        assertFalse(a.copyOfRange(16, a.size).contentEquals(photo.copyOf(a.size - 16)))
    }

    @Test fun aChangedByteOrWrongKeyIsRejected() {
        val key = aes256()
        val sealed = SkinCrypto.seal(key, "selfie".toByteArray())
        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { SkinCrypto.open(key, tampered) }
        assertThrows(Exception::class.java) { SkinCrypto.open(aes256(), sealed) }
        assertFalse(SkinCrypto.isSealed(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2)))  // a plain JPEG
    }

    @Test fun stampShowsDateAndTime() {
        val ms = LocalDateTime.of(2026, 12, 15, 8, 4).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val s = SkinStore.stampText(ms, Locale.UK, ZoneId.of("UTC"))
        assertTrue(s, s.startsWith("Tue 15 Dec 2026"))
        assertTrue(s, s.contains("08:04") || s.contains("8:04"))
        assertEquals(1, s.count { it == '\u00B7' })
    }
}
