package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VoiceProfileDao {
    @Query("SELECT * FROM VoiceProfile ORDER BY createdAt DESC")
    fun getAllProfiles(): Flow<List<VoiceProfile>>

    @Query("SELECT * FROM VoiceProfile WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): VoiceProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: VoiceProfile): Long

    @Query("UPDATE VoiceProfile SET name = :newName WHERE id = :id")
    suspend fun rename(id: Long, newName: String)

    @Query(
        "UPDATE VoiceProfile SET wavPath = :wavPath, sid = :sid, embedding = :embedding, " +
            "f0Median = :f0Median, needsReimport = :needsReimport WHERE id = :id"
    )
    suspend fun updateAudioAndSpeakerInfo(
        id: Long,
        wavPath: String,
        sid: Int,
        embedding: FloatArray,
        f0Median: Float,
        needsReimport: Boolean
    )

    @Query("DELETE FROM VoiceProfile WHERE id = :id")
    suspend fun deleteById(id: Long)
}
