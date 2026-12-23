package org.opencircle.authentication

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.opencircle.authentication.store.SecureCredentialStore
import org.opencircle.core.model.ProviderMode
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AuthState {
    data object DemoActive : AuthState
    data class TokenConfigured(val mode: ProviderMode, val maskedToken: String) : AuthState
    data class TokenMissing(val mode: ProviderMode) : AuthState
    data class CustomEndpointConfigured(val baseUrl: String, val maskedToken: String?) : AuthState
}

@Singleton
class AuthRepository @Inject constructor(
    private val credentialStore: SecureCredentialStore,
    private val preferencesRepository: UserPreferencesRepository
) {
    val authState: Flow<AuthState> = preferencesRepository.preferencesFlow.map { prefs ->
        when (prefs.providerMode) {
            ProviderMode.DEMO -> AuthState.DemoActive
            ProviderMode.LIFE360_TOKEN -> {
                val preview = credentialStore.maskedLife360Preview()
                if (preview != null) AuthState.TokenConfigured(ProviderMode.LIFE360_TOKEN, preview)
                else AuthState.TokenMissing(ProviderMode.LIFE360_TOKEN)
            }
            ProviderMode.CUSTOM_ENDPOINT -> {
                AuthState.CustomEndpointConfigured(
                    baseUrl = prefs.customBaseUrl,
                    maskedToken = credentialStore.maskedCustomPreview()
                )
            }
        }
    }

    suspend fun activateDemoMode() {
        preferencesRepository.setProviderMode(ProviderMode.DEMO)
    }

    suspend fun configureLife360Token(rawToken: String) {
        credentialStore.saveLife360Token(rawToken)
        preferencesRepository.clearSignedInUserId()
        preferencesRepository.clearRegisteredDeviceMarker()
        preferencesRepository.setProviderMode(ProviderMode.LIFE360_TOKEN)
    }

    suspend fun configureCustomEndpoint(baseUrl: String, optionalToken: String) {
        val normalized = normalizeHttpsUrl(baseUrl)
        if (optionalToken.isNotBlank()) {
            credentialStore.saveCustomToken(optionalToken)
        }
        preferencesRepository.clearSignedInUserId()
        preferencesRepository.clearRegisteredDeviceMarker()
        preferencesRepository.setProviderMode(ProviderMode.CUSTOM_ENDPOINT, normalized)
    }

    suspend fun clearAllCredentialsAndRevertToDemo() {
        credentialStore.clearAll()
        preferencesRepository.clearSignedInUserId()
        preferencesRepository.clearRegisteredDeviceMarker()
        preferencesRepository.setProviderMode(ProviderMode.DEMO)
    }

    suspend fun signOut() {
        credentialStore.clearAll()
        preferencesRepository.clearSignedInUserId()
        preferencesRepository.clearRegisteredDeviceMarker()
        preferencesRepository.setPermissionsPrompted(false)
        preferencesRepository.setProviderMode(ProviderMode.DEMO)
        preferencesRepository.setPrivacyConsentAccepted(false)
    }

    suspend fun acceptPrivacyConsent() {
        preferencesRepository.setPrivacyConsentAccepted(true)
    }

    fun getActiveTokenForMode(mode: ProviderMode): String? = when (mode) {
        ProviderMode.DEMO -> null
        ProviderMode.LIFE360_TOKEN -> credentialStore.getLife360Token()
        ProviderMode.CUSTOM_ENDPOINT -> credentialStore.getCustomToken()
    }

    private fun normalizeHttpsUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }
}
