package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

const val ADMIN_MASTER_KEY = "Idriss.2008"

@Entity(tableName = "access_keys")
data class AccessKey(
    @PrimaryKey val keyCode: String,
    val label: String = "",
    val active: Boolean = true,
    val durationMinutes: Long = 60L,
    val expiresAtMillis: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return expiresAtMillis <= nowMillis
    }

    fun isUsable(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return active && !isExpired(nowMillis)
    }
}

sealed interface KeySessionState {
    data object Locked : KeySessionState
    data object Checking : KeySessionState
    data object UnlockedAdmin : KeySessionState
    data class UnlockedMember(val key: AccessKey) : KeySessionState
    data class RevokedOrExpired(val reason: String) : KeySessionState
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
