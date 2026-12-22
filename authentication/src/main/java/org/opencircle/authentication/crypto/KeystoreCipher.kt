package org.opencircle.authentication.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction enabling pure JVM unit testing of SecureCredentialStore
 * without needing AndroidKeyStore hardware.
 */
interface CipherEngine {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String?
}

@Singleton
class AndroidKeystoreCipher @Inject constructor() : CipherEngine {
    private val keyAlias = "opencircle_token_master_key"
    private val keystoreProvider = "AndroidKeyStore"
    private val transformation = "AES/GCM/NoPadding"
    private val ivLengthBytes = 12
    private val tagLengthBits = 128

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(keystoreProvider).apply { load(null) }
        val existing = ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keystoreProvider)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    override fun decrypt(ciphertext: String): String? {
        return runCatching {
            val combined = Base64.decode(ciphertext, Base64.NO_WRAP)
            if (combined.size <= ivLengthBytes) return null
            val iv = combined.copyOfRange(0, ivLengthBytes)
            val encrypted = combined.copyOfRange(ivLengthBytes, combined.size)
            val cipher = Cipher.getInstance(transformation)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(tagLengthBits, iv)
            )
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }.getOrNull()
    }
}
