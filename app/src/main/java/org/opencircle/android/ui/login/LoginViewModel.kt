package org.opencircle.android.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.opencircle.authentication.AuthRepository
import org.opencircle.authentication.ui.TokenSource
import org.opencircle.core.model.SyncStatus
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject

data class LoginUiState(
    val isWorking: Boolean = false,
    val error: String? = null,
    val done: Boolean = false
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val syncCoordinator: CircleSyncCoordinator,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onTokenCaptured(token: String, source: TokenSource) {
        if (_uiState.value.isWorking) return
        viewModelScope.launch {
            _uiState.value = LoginUiState(isWorking = true)
            authRepository.configureLife360Token(token)
            val result = syncCoordinator.syncAll(postSystemNotifications = false)
            if (result is SyncStatus.Failed && result.code == "HTTP_401") {
                authRepository.clearAllCredentialsAndRevertToDemo()
                val msg = if (source == TokenSource.WEB_STORAGE) {
                    "Could not read a valid session — please try again or enter the token manually."
                } else {
                    "The access token was rejected (HTTP 401). Please check it and try again."
                }
                _uiState.value = LoginUiState(
                    isWorking = false,
                    error = msg,
                    done = false
                )
            } else {
                preferencesRepository.setPrivacyConsentAccepted(true)
                _uiState.value = LoginUiState(isWorking = false, done = true)
            }
        }
    }

    fun saveManualToken(token: String) {
        if (token.isBlank()) {
            _uiState.value = LoginUiState(error = "Please enter a non-empty access token.")
            return
        }
        onTokenCaptured(token, TokenSource.OAUTH_RESPONSE)
    }

    fun startDemo() {
        if (_uiState.value.isWorking) return
        viewModelScope.launch {
            _uiState.value = LoginUiState(isWorking = true)
            authRepository.activateDemoMode()
            syncCoordinator.syncAll(postSystemNotifications = false)
            preferencesRepository.setPrivacyConsentAccepted(true)
            _uiState.value = LoginUiState(isWorking = false, done = true)
        }
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    fun resetDone() {
        _uiState.value = _uiState.value.copy(done = false)
    }
}
