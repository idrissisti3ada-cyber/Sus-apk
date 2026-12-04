package com.example.data

import android.content.Context
import android.graphics.RectF
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom

private val Context.redeemLensDataStore by preferencesDataStore(name = "redeem_lens_prefs")

class AccessKeyRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dao = AccessKeyDatabase.getInstance(appContext).accessKeyDao()

    private val savedKeyPref = stringPreferencesKey("saved_access_key")
    private val savedRoiPref = stringPreferencesKey("saved_roi_norm")

    suspend fun getSavedKey(): String? {
        return appContext.redeemLensDataStore.data.map { it[savedKeyPref] }.first()
    }

    suspend fun saveActiveKeyLocally(keyCode: String?) {
        appContext.redeemLensDataStore.edit { prefs ->
            if (keyCode.isNullOrBlank()) {
                prefs.remove(savedKeyPref)
            } else {
                prefs[savedKeyPref] = keyCode.trim()
            }
        }
    }

    suspend fun getSavedWatchRegion(): RectF? {
        val raw = appContext.redeemLensDataStore.data.map { it[savedRoiPref] }.first() ?: return null
        val parts = raw.split(",")
        if (parts.size != 4) return null
        val left = parts[0].toFloatOrNull() ?: return null
        val top = parts[1].toFloatOrNull() ?: return null
        val right = parts[2].toFloatOrNull() ?: return null
        val bottom = parts[3].toFloatOrNull() ?: return null
        return if (right > left && bottom > top) RectF(left, top, right, bottom) else null
    }

    suspend fun saveWatchRegion(rect: RectF?) {
        appContext.redeemLensDataStore.edit { prefs ->
            if (rect == null) {
                prefs.remove(savedRoiPref)
            } else {
                prefs[savedRoiPref] = "${rect.left},${rect.top},${rect.right},${rect.bottom}"
            }
        }
    }

    suspend fun unlockWithKey(rawInput: String): Result<KeySessionState> {
        val input = rawInput.trim()
        if (input.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please enter an access key."))
        }

        if (input == ADMIN_MASTER_KEY) {
            saveActiveKeyLocally(ADMIN_MASTER_KEY)
            return Result.success(KeySessionState.UnlockedAdmin)
        }

        val normalizedKey = input.uppercase()
        if (!KEY_ID_REGEX.matches(normalizedKey) || normalizedKey.length !in 4..64) {
            return Result.failure(IllegalArgumentException("Invalid access key format."))
        }

        return try {
            val key = dao.getKey(normalizedKey)
                ?: return Result.failure(IllegalArgumentException("Access key not found."))

            if (!key.active) {
                saveActiveKeyLocally(null)
                return Result.failure(IllegalStateException("This key has been deactivated by the admin."))
            }
            if (key.isExpired()) {
                saveActiveKeyLocally(null)
                return Result.failure(IllegalStateException("This key has expired."))
            }

            saveActiveKeyLocally(normalizedKey)
            Result.success(KeySessionState.UnlockedMember(key = key))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to verify access key."))
        }
    }

    fun observeMemberKey(keyCode: String): Flow<AccessKey?> = dao.observeKey(keyCode)

    fun observeAllKeys(): Flow<List<AccessKey>> = dao.observeAllKeys()

    suspend fun createTimedKey(
        label: String,
        durationMinutes: Long,
        customKeyCode: String? = null
    ): Result<AccessKey> {
        val cleanLabel = label.trim().take(60)
        val clampedDuration = durationMinutes.coerceIn(1L, MAX_DURATION_MINUTES)
        val keyCode = if (customKeyCode.isNullOrBlank()) {
            generateRandomKeyCode()
        } else {
            customKeyCode.trim().uppercase()
        }

        if (!KEY_ID_REGEX.matches(keyCode) || keyCode.length !in 4..64) {
            return Result.failure(IllegalArgumentException("Key must be 4-64 chars (A-Z, 0-9, -, _)."))
        }
        if (keyCode.equals(ADMIN_MASTER_KEY, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Cannot reuse the master admin key."))
        }

        return try {
            if (dao.getKey(keyCode) != null) {
                return Result.failure(IllegalStateException("A key with code $keyCode already exists."))
            }
            val now = System.currentTimeMillis()
            val expiresAtMillis = now + clampedDuration * 60_000L
            val newKey = AccessKey(
                keyCode = keyCode,
                label = cleanLabel,
                active = true,
                durationMinutes = clampedDuration,
                expiresAtMillis = expiresAtMillis,
                createdAtMillis = now,
                updatedAtMillis = now
            )
            dao.insertKey(newKey)
            Result.success(newKey)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateKeyDuration(keyCode: String, newDurationMinutes: Long): Result<Unit> {
        val clampedDuration = newDurationMinutes.coerceIn(1L, MAX_DURATION_MINUTES)
        val now = System.currentTimeMillis()
        val newExpiresAt = now + clampedDuration * 60_000L
        return try {
            dao.updateDuration(
                keyCode = keyCode,
                durationMinutes = clampedDuration,
                expiresAtMillis = newExpiresAt,
                updatedAtMillis = now
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setKeyActive(keyCode: String, active: Boolean): Result<Unit> {
        return try {
            dao.setActive(
                keyCode = keyCode,
                active = active,
                updatedAtMillis = System.currentTimeMillis()
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteKey(keyCode: String): Result<Unit> {
        return try {
            dao.deleteKey(keyCode)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun generateRandomKeyCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val random = SecureRandom()
        fun segment(len: Int): String = buildString(len) {
            repeat(len) { append(chars[random.nextInt(chars.length)]) }
        }
        return "RL-${segment(4)}-${segment(4)}"
    }

    companion object {
        private val KEY_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
        const val MAX_DURATION_MINUTES = 5_256_000L // up to 10 years
    }
}
