package org.opencircle.authentication.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencircle.authentication.crypto.CipherEngine

class SecureCredentialStoreTest {
    private class FakeCipher : CipherEngine {
        override fun encrypt(plaintext: String): String = "ENC:${plaintext.reversed()}"
        override fun decrypt(ciphertext: String): String? =
            ciphertext.takeIf { it.startsWith("ENC:") }?.removePrefix("ENC:")?.reversed()
    }

    private class MemoryStore : CredentialBackingStore {
        val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }

    @Test
    fun saveLoadMaskAndClear_neverStoresPlaintext() {
        val backing = MemoryStore()
        val store = SecureCredentialStore(backing, FakeCipher())

        store.saveLife360Token("Bearer secret-token-1234")
        assertTrue(store.hasLife360Token())
        assertEquals("secret-token-1234", store.getLife360Token())
        assertFalse(backing.data.values.any { it.contains("secret-token-1234") })
        assertEquals("secr••••1234", store.maskedLife360Preview())

        store.clearAll()
        assertFalse(store.hasLife360Token())
        assertNull(store.getLife360Token())
    }
}
