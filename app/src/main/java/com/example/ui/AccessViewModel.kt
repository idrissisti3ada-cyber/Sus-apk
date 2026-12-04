package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccessKey
import com.example.data.AccessKeyRepository
import com.example.data.KeySessionState
import com.example.data.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AccessViewModel(
    private val repository: AccessKeyRepository
) : ViewModel() {

    private val _sessionState = MutableStateFlow<KeySessionState>(KeySessionState.Checking)
    val sessionState: StateFlow<KeySessionState> = _sessionState.asStateFlow()

    private val _keyError = MutableStateFlow<String?>(null)
    val keyError: StateFlow<String?> = _keyError.asStateFlow()

    private val _isSubmittingKey = MutableStateFlow(false)
    val isSubmittingKey: StateFlow<Boolean> = _isSubmittingKey.asStateFlow()

    private val _adminActionMessage = MutableStateFlow<String?>(null)
    val adminActionMessage: StateFlow<String?> = _adminActionMessage.asStateFlow()

    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    val nowMillis: StateFlow<Long> = _nowMillis.asStateFlow()

    val adminKeysState: StateFlow<UiState<List<AccessKey>>> =
        repository.observeAllKeys()
            .map<List<AccessKey>, UiState<List<AccessKey>>> { UiState.Success(it) }
            .catch { error ->
                if (error is CancellationException) throw error
                emit(UiState.Error(error.message ?: "Failed to load access keys"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    private var memberWatchJob: Job? = null

    init {
        startClockTicker()
        restoreSavedKeySession()
    }

    private fun startClockTicker() {
        viewModelScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                _nowMillis.value = now
                val current = _sessionState.value
                if (current is KeySessionState.UnlockedMember) {
                    if (!current.key.active || current.key.isExpired(now)) {
                        revokeSession("Your access key has expired.")
                    }
                }
                delay(1000L)
            }
        }
    }

    private fun restoreSavedKeySession() {
        viewModelScope.launch {
            val saved = repository.getSavedKey()
            if (saved.isNullOrBlank()) {
                _sessionState.value = KeySessionState.Locked
                return@launch
            }
            val result = repository.unlockWithKey(saved)
            result.onSuccess { unlocked ->
                applyUnlockedSession(unlocked)
            }.onFailure {
                repository.saveActiveKeyLocally(null)
                _sessionState.value = KeySessionState.Locked
            }
        }
    }

    fun submitAccessKey(rawKey: String) {
        if (_isSubmittingKey.value) return
        _keyError.value = null
        _isSubmittingKey.value = true
        viewModelScope.launch {
            val result = repository.unlockWithKey(rawKey)
            _isSubmittingKey.value = false
            result.onSuccess { unlocked ->
                applyUnlockedSession(unlocked)
            }.onFailure { err ->
                _keyError.value = err.message ?: "Unable to verify access key."
            }
        }
    }

    private fun applyUnlockedSession(unlocked: KeySessionState) {
        memberWatchJob?.cancel()
        _sessionState.value = unlocked
        if (unlocked is KeySessionState.UnlockedMember) {
            watchActiveMemberKey(unlocked.key.keyCode)
        }
    }

    private fun watchActiveMemberKey(keyCode: String) {
        memberWatchJob?.cancel()
        memberWatchJob = viewModelScope.launch {
            repository.observeMemberKey(keyCode).collect { key ->
                val now = System.currentTimeMillis()
                if (key == null) {
                    revokeSession("Access key was deleted by the admin.")
                } else if (!key.active) {
                    revokeSession("Access key was deactivated by the admin.")
                } else if (key.isExpired(now)) {
                    revokeSession("Access key duration has expired.")
                } else {
                    _sessionState.value = KeySessionState.UnlockedMember(key = key)
                }
            }
        }
    }

    private fun revokeSession(reason: String) {
        memberWatchJob?.cancel()
        viewModelScope.launch {
            repository.saveActiveKeyLocally(null)
        }
        _sessionState.value = KeySessionState.RevokedOrExpired(reason)
    }

    fun switchKey() {
        memberWatchJob?.cancel()
        viewModelScope.launch {
            repository.saveActiveKeyLocally(null)
        }
        _keyError.value = null
        _sessionState.value = KeySessionState.Locked
    }

    fun createTimedKey(label: String, durationMinutes: Long, customKeyCode: String?) {
        viewModelScope.launch {
            val res = repository.createTimedKey(label, durationMinutes, customKeyCode)
            _adminActionMessage.value = res.fold(
                onSuccess = { "Created key ${it.keyCode} (${formatDurationLabel(it.durationMinutes)})" },
                onFailure = { it.message ?: "Failed to create key" }
            )
        }
    }

    fun adjustKeyDuration(keyCode: String, durationMinutes: Long) {
        viewModelScope.launch {
            val res = repository.updateKeyDuration(keyCode, durationMinutes)
            _adminActionMessage.value = res.fold(
                onSuccess = { "Updated $keyCode duration to ${formatDurationLabel(durationMinutes)}" },
                onFailure = { it.message ?: "Failed to update duration" }
            )
        }
    }

    fun setKeyActive(keyCode: String, active: Boolean) {
        viewModelScope.launch {
            val res = repository.setKeyActive(keyCode, active)
            _adminActionMessage.value = res.fold(
                onSuccess = {
                    if (active) "Reactivated $keyCode" else "Deactivated $keyCode"
                },
                onFailure = { it.message ?: "Failed to update key state" }
            )
        }
    }

    fun deleteKey(keyCode: String) {
        viewModelScope.launch {
            val res = repository.deleteKey(keyCode)
            _adminActionMessage.value = res.fold(
                onSuccess = { "Deleted key $keyCode" },
                onFailure = { it.message ?: "Failed to delete key" }
            )
        }
    }

    fun clearAdminMessage() {
        _adminActionMessage.value = null
    }
}
