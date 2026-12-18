package com.noop.data

import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * At-rest encryption for skin selfies (Boop).
 *
 * AES-256-GCM (authenticated: a changed byte fails to decrypt rather than yielding a damaged photo) with
 * a key generated inside the Android Keystore, in StrongBox when the phone has one, so the key never
 * leaves the secure hardware and cannot be copied off the phone, not even by Boop itself. Each photo
 * gets a fresh random 96-bit IV from the Keystore.
 *
 * File format: "BSK1" (4 bytes) | IV (12 bytes) | ciphertext with the 128-bit GCM tag.
 */
object SkinCrypto {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "boop_skin_photos_v1"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private val MAGIC = byteArrayOf('B'.code.toByte(), 'S'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    /** The device key, created on first use. */
    @Synchronized
    fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        fun generate(strongBox: Boolean): SecretKey {
            val spec = android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .apply { if (strongBox && android.os.Build.VERSION.SDK_INT >= 28) setIsStrongBoxBacked(true) }
                .build()
            return KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
                .apply { init(spec) }.generateKey()
        }
        // StrongBox (a dedicated security chip) where present, else the phone's trusted execution environment.
        return runCatching { generate(strongBox = true) }.getOrElse { generate(strongBox = false) }
    }

    fun encrypt(plain: ByteArray): ByteArray = seal(key(), plain)
    fun decrypt(blob: ByteArray): ByteArray = open(key(), blob)

    /** True when [blob] starts with this format's marker. */
    fun isSealed(blob: ByteArray): Boolean = blob.size > MAGIC.size + IV_LEN && blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /** Encrypt with [key]. The cipher picks the IV (Keystore keys refuse caller-chosen IVs). */
    internal fun seal(key: SecretKey, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key) }
        val iv = c.iv
        require(iv.size == IV_LEN) { "Unexpected IV length" }
        val ct = c.doFinal(plain)
        return ByteBuffer.allocate(MAGIC.size + IV_LEN + ct.size).put(MAGIC).put(iv).put(ct).array()
    }

    internal fun open(key: SecretKey, blob: ByteArray): ByteArray {
        require(isSealed(blob)) { "Not an encrypted selfie" }
        val iv = blob.copyOfRange(MAGIC.size, MAGIC.size + IV_LEN)
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return c.doFinal(blob, MAGIC.size + IV_LEN, blob.size - MAGIC.size - IV_LEN)
    }
}
