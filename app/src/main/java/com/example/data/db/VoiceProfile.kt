package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "VoiceProfile")
data class VoiceProfile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val wavPath: String,
    val transcript: String,
    val lang: String = "ta",
    val createdAt: Long = System.currentTimeMillis(),
    val sid: Int = -1,
    val embedding: FloatArray = FloatArray(0),
    val f0Median: Float = 0f,
    val needsReimport: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VoiceProfile) return false
        return id == other.id &&
            name == other.name &&
            wavPath == other.wavPath &&
            transcript == other.transcript &&
            lang == other.lang &&
            createdAt == other.createdAt &&
            sid == other.sid &&
            embedding.contentEquals(other.embedding) &&
            f0Median == other.f0Median &&
            needsReimport == other.needsReimport
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + wavPath.hashCode()
        result = 31 * result + transcript.hashCode()
        result = 31 * result + lang.hashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + sid
        result = 31 * result + embedding.contentHashCode()
        result = 31 * result + f0Median.hashCode()
        result = 31 * result + needsReimport.hashCode()
        return result
    }
}
