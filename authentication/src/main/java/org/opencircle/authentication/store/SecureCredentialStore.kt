package org.opencircle.authentication.store

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import org.opencircle.authentication.crypto.CipherEngine
import javax.inject.Inject
import javax.inject.Singleton

interface CredentialBackingStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

@Singleton
class SharedPrefsBackingStore @Inject constructor(
    @ApplicationContext context: Context
) : CredentialBackingStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(
        "opencircle_secure_creds",
        Context.MODE_PRIVATE
    )

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/**
 * Encrypts user-supplied Bearer tokens via Android Keystore AES-256-GCM before persisting.
 * Never logs or exposes raw token strings.
 */
@Singleton
class SecureCredentialStore @Inject constructor(
    private val backingStore: CredentialBackingStore,
    private val cipherEngine: CipherEngine
) {
    private object Keys {
        const val LIFE360_BEARER = "enc_life360_bearer_token"
        const val CUSTOM_BEARER = "enc_custom_bearer_token"
    }

    fun saveLife360Token(token: String) {
        val clean = token.trim().removePrefix("Bearer ").trim()
        if (clean.isEmpty()) {
            clearLife360Token()
        } else {
            backingStore.putString(Keys.LIFE360_BEARER, cipherEngine.encrypt(clean))
        }
    }

    fun getLife360Token(): String? {
        val enc = backingStore.getString(Keys.LIFE360_BEARER) ?: return null
        return cipherEngine.decrypt(enc)?.takeIf { it.isNotBlank() }
    }

    fun hasLife360Token(): Boolean = !getLife360Token().isNullOrBlank()

    fun clearLife360Token() {
        backingStore.remove(Keys.LIFE360_BEARER)
    }

    fun saveCustomToken(token: String) {
        val clean = token.trim().removePrefix("Bearer ").trim()
        if (clean.isEmpty()) {
            clearCustomToken()
        } else {
            backingStore.putString(Keys.CUSTOM_BEARER, cipherEngine.encrypt(clean))
        }
    }

    fun getCustomToken(): String? {
        val enc = backingStore.getString(Keys.CUSTOM_BEARER) ?: return null
        return cipherEngine.decrypt(enc)?.takeIf { it.isNotBlank() }
    }

    fun clearCustomToken() {
        backingStore.remove(Keys.CUSTOM_BEARER)
    }

    fun clearAll() {
        clearLife360Token()
        clearCustomToken()
    }

    fun maskedLife360Preview(): String? = maskToken(getLife360Token())
    fun maskedCustomPreview(): String? = maskToken(getCustomToken())

    companion object {
        fun maskToken(token: String?): String? {
            if (token.isNullOrBlank()) return null
            return if (token.length <= 8) {
                "••••"
            } else {
                "${token.take(4)}••••${token.takeLast(4)}"
            }
        }
    }
}
