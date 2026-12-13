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
    val createdAt: Long = System.currentTimeMillis()
)
