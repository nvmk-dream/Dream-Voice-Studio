package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.data.db.AppDatabase
import com.example.data.prefs.PreferencesRepository
import com.example.data.voice.VoiceProfileRepository
import com.example.tts.ModelPackManager
import com.example.tts.SherpaTtsEngine
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class DreamVoiceApplication : Application() {

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var preferencesRepository: PreferencesRepository
        private set

    lateinit var modelPackManager: ModelPackManager
        private set

    lateinit var ttsEngine: SherpaTtsEngine
        private set

    lateinit var database: AppDatabase
        private set

    lateinit var voiceProfileRepository: VoiceProfileRepository
        private set

    override fun onCreate() {
        super.onCreate()
        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        preferencesRepository = PreferencesRepository(this)
        modelPackManager = ModelPackManager(this, okHttpClient)
        ttsEngine = SherpaTtsEngine(this, modelPackManager)
        database = AppDatabase.getInstance(this)
        voiceProfileRepository = VoiceProfileRepository(this, database.voiceProfileDao())
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            ttsEngine.onTrimMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ttsEngine.onTrimMemory()
    }
}
