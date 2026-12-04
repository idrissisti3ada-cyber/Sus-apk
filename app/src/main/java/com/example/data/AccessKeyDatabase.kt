package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface AccessKeyDao {
    @Query("SELECT * FROM access_keys ORDER BY createdAtMillis DESC")
    fun observeAllKeys(): Flow<List<AccessKey>>

    @Query("SELECT * FROM access_keys WHERE keyCode = :keyCode LIMIT 1")
    fun observeKey(keyCode: String): Flow<AccessKey?>

    @Query("SELECT * FROM access_keys WHERE keyCode = :keyCode LIMIT 1")
    suspend fun getKey(keyCode: String): AccessKey?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertKey(key: AccessKey)

    @Query("UPDATE access_keys SET durationMinutes = :durationMinutes, expiresAtMillis = :expiresAtMillis, updatedAtMillis = :updatedAtMillis WHERE keyCode = :keyCode")
    suspend fun updateDuration(
        keyCode: String,
        durationMinutes: Long,
        expiresAtMillis: Long,
        updatedAtMillis: Long
    )

    @Query("UPDATE access_keys SET active = :active, updatedAtMillis = :updatedAtMillis WHERE keyCode = :keyCode")
    suspend fun setActive(keyCode: String, active: Boolean, updatedAtMillis: Long)

    @Query("DELETE FROM access_keys WHERE keyCode = :keyCode")
    suspend fun deleteKey(keyCode: String)
}

@Database(entities = [AccessKey::class], version = 1, exportSchema = false)
abstract class AccessKeyDatabase : RoomDatabase() {
    abstract fun accessKeyDao(): AccessKeyDao

    companion object {
        @Volatile
        private var INSTANCE: AccessKeyDatabase? = null

        fun getInstance(context: Context): AccessKeyDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AccessKeyDatabase::class.java,
                    "redeem_lens_keys.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
