package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceProfileConverters {
    @TypeConverter
    fun fromFloatArray(values: FloatArray?): ByteArray {
        if (values == null || values.isEmpty()) return ByteArray(0)
        val bb = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) bb.putFloat(v)
        return bb.array()
    }

    @TypeConverter
    fun toFloatArray(bytes: ByteArray?): FloatArray {
        if (bytes == null || bytes.size < 4) return FloatArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = bytes.size / 4
        return FloatArray(count) {
            if (bb.remaining() >= 4) bb.float else 0f
        }
    }
}

@Database(entities = [VoiceProfile::class], version = 2, exportSchema = false)
@TypeConverters(VoiceProfileConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun voiceProfileDao(): VoiceProfileDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE VoiceProfile ADD COLUMN sid INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE VoiceProfile ADD COLUMN embedding BLOB NOT NULL DEFAULT X''")
                db.execSQL("ALTER TABLE VoiceProfile ADD COLUMN f0Median REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE VoiceProfile ADD COLUMN needsReimport INTEGER NOT NULL DEFAULT 1")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "dream_voice_studio.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
