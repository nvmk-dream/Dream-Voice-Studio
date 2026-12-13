package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.DreamVoiceApplication
import com.example.MainActivity
import com.example.R
import com.example.audio.WavAudioUtil
import com.example.tts.MemoryGuard
import com.example.tts.SherpaTtsEngine
import com.example.tts.TamilTextSplitter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

class TtsPlaybackService : Service() {

    companion object {
        const val ACTION_SYNTHESIZE_AND_PLAY = "com.example.action.SYNTHESIZE_AND_PLAY"
        const val ACTION_PLAY = "com.example.action.PLAY"
        const val ACTION_PAUSE = "com.example.action.PAUSE"
        const val ACTION_STOP = "com.example.action.STOP"

        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_PACK_ID = "extra_pack_id"
        const val EXTRA_SPEED = "extra_speed"

        private const val CHANNEL_ID = "tamil_tts_playback"
        private const val NOTIFICATION_ID = 4102

        fun startSynthesis(context: Context, text: String, packId: String, speed: Float) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_SYNTHESIZE_AND_PLAY
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_PACK_ID, packId)
                putExtra(EXTRA_SPEED, speed)
            }
            context.startForegroundService(intent)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private lateinit var app: DreamVoiceApplication
    private lateinit var notificationManager: NotificationManager
    private lateinit var mediaSession: MediaSession
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var isPaused: Boolean = false

    @Volatile
    private var lastPcmSamples: ShortArray = ShortArray(0)

    override fun onCreate() {
        super.onCreate()
        app = application as DreamVoiceApplication
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
        initMediaSession()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SYNTHESIZE_AND_PLAY -> {
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                val packId = intent.getStringExtra(EXTRA_PACK_ID).orEmpty()
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.5f, 2.0f)
                startForeground(NOTIFICATION_ID, buildNotification(isPlaying = true, subtitle = getString(R.string.notif_synthesizing)))
                runSynthesisAndPlay(text, packId, speed)
            }
            ACTION_PLAY -> resumeOrReplay()
            ACTION_PAUSE -> pausePlayback()
            ACTION_STOP -> stopAll()
        }
        return START_NOT_STICKY
    }

    private fun runSynthesisAndPlay(text: String, packId: String, speed: Float) {
        activeJob?.cancel()
        app.ttsEngine.resetCancel()
        isPaused = false

        val sentences = TamilTextSplitter.splitIntoSentences(text)
        if (sentences.isEmpty()) {
            PlaybackStateHolder.update {
                it.copy(phase = PlaybackPhase.ERROR, errorMessageTa = "தமிழ் உரையை உள்ளிடவும்.")
            }
            stopForegroundAndSelf()
            return
        }

        val memCheck = MemoryGuard.checkBeforeBatch(this, sentences.size)
        if (memCheck.isFailure) {
            PlaybackStateHolder.update {
                it.copy(
                    phase = PlaybackPhase.ERROR,
                    errorMessageTa = memCheck.exceptionOrNull()?.message ?: "நினைவகம் போதவில்லை"
                )
            }
            stopForegroundAndSelf()
            return
        }

        activeJob = serviceScope.launch {
            acquireWakeLock()
            val accumulatedPcm = mutableListOf<Short>()
            var track: AudioTrack? = null
            try {
                PlaybackStateHolder.update {
                    PlaybackUiState(
                        phase = PlaybackPhase.SYNTHESIZING_AND_PLAYING,
                        currentSentenceIndex = 0,
                        totalSentences = sentences.size,
                        currentSentenceText = sentences.first(),
                        activePackId = packId,
                        speed = speed,
                        synthesizedWavFile = null,
                        errorMessageTa = null
                    )
                }
                updateMediaSessionState(PlaybackState.STATE_BUFFERING, sentences.first())
                updateNotification(isPlaying = true, subtitle = getString(R.string.notif_synthesizing))

                track = createAudioTrack24k()
                audioTrack = track
                track.play()

                for ((index, sentence) in sentences.withIndex()) {
                    if (!isActive) break

                    while (isPaused && isActive) {
                        delay(80)
                    }
                    if (!isActive) break

                    PlaybackStateHolder.update {
                        it.copy(
                            phase = if (isPaused) PlaybackPhase.PAUSED else PlaybackPhase.SYNTHESIZING_AND_PLAYING,
                            currentSentenceIndex = index,
                            currentSentenceText = sentence
                        )
                    }
                    updateMediaSessionState(PlaybackState.STATE_PLAYING, sentence)
                    updateNotification(isPlaying = true, subtitle = "${index + 1}/${sentences.size} · $sentence")

                    val res = app.ttsEngine.synthesizeChunk(
                        packId = packId,
                        text = sentence,
                        speed = speed,
                        onPcmChunk = { pcm24k ->
                            while (isPaused && isActive) {
                                delay(80)
                            }
                            if (isActive && pcm24k.isNotEmpty()) {
                                for (s in pcm24k) accumulatedPcm.add(s)
                                writePcmToTrack(track, pcm24k)
                            }
                        }
                    )

                    if (res.isFailure) {
                        val err = res.exceptionOrNull()
                        if (!isActive || err?.message == "ரத்து செய்யப்பட்டது") {
                            throw CancellationException("Cancelled")
                        }
                        throw err ?: IllegalStateException("பேச்சு உருவாக்கப் பிழை")
                    }

                    PlaybackStateHolder.update {
                        it.copy(currentSentenceIndex = index + 1)
                    }
                }

                if (!isActive) throw CancellationException("Cancelled")

                val fullPcm = accumulatedPcm.toShortArray()
                lastPcmSamples = fullPcm
                val outFile = saveTempGeneratedWav(fullPcm)
                val durationMs = (fullPcm.size * 1000L) / SherpaTtsEngine.OUTPUT_SAMPLE_RATE

                PlaybackStateHolder.update {
                    it.copy(
                        phase = PlaybackPhase.COMPLETED,
                        currentSentenceIndex = sentences.size,
                        synthesizedWavFile = outFile,
                        durationMs = durationMs,
                        errorMessageTa = null
                    )
                }
                updateMediaSessionState(PlaybackState.STATE_STOPPED, getString(R.string.app_name))
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (ce: CancellationException) {
                PlaybackStateHolder.update {
                    it.copy(
                        phase = PlaybackPhase.IDLE,
                        currentSentenceIndex = 0,
                        currentSentenceText = ""
                    )
                }
                updateMediaSessionState(PlaybackState.STATE_STOPPED, getString(R.string.app_name))
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (t: Throwable) {
                PlaybackStateHolder.update {
                    it.copy(
                        phase = PlaybackPhase.ERROR,
                        errorMessageTa = t.message ?: "பேச்சு உருவாக்கத்தில் பிழை ஏற்பட்டது."
                    )
                }
                updateMediaSessionState(PlaybackState.STATE_ERROR, t.message ?: "Error")
                stopForeground(STOP_FOREGROUND_REMOVE)
            } finally {
                releaseTrack(track)
                audioTrack = null
                releaseWakeLock()
            }
        }
    }

    private fun resumeOrReplay() {
        val track = audioTrack
        if (isPaused && track != null) {
            isPaused = false
            try {
                track.play()
            } catch (_: Exception) {
            }
            PlaybackStateHolder.update {
                val nextPhase = if (it.synthesizedWavFile != null && it.currentSentenceIndex >= it.totalSentences) {
                    PlaybackPhase.PLAYING_CACHED
                } else {
                    PlaybackPhase.SYNTHESIZING_AND_PLAYING
                }
                it.copy(phase = nextPhase)
            }
            updateMediaSessionState(PlaybackState.STATE_PLAYING, PlaybackStateHolder.state.value.currentSentenceText)
            startForeground(NOTIFICATION_ID, buildNotification(isPlaying = true, subtitle = getString(R.string.notif_playing)))
            return
        }

        val cached = lastPcmSamples
        if (cached.isNotEmpty() && activeJob?.isActive != true) {
            startForeground(NOTIFICATION_ID, buildNotification(isPlaying = true, subtitle = getString(R.string.notif_playing)))
            activeJob = serviceScope.launch {
                acquireWakeLock()
                var replayTrack: AudioTrack? = null
                try {
                    isPaused = false
                    PlaybackStateHolder.update {
                        it.copy(phase = PlaybackPhase.PLAYING_CACHED, errorMessageTa = null)
                    }
                    updateMediaSessionState(PlaybackState.STATE_PLAYING, getString(R.string.notif_playing))
                    replayTrack = createAudioTrack24k()
                    audioTrack = replayTrack
                    replayTrack.play()

                    val chunkSize = 2400 // 100ms at 24 kHz
                    var offset = 0
                    while (offset < cached.size && isActive) {
                        while (isPaused && isActive) {
                            delay(80)
                        }
                        if (!isActive) break
                        val len = minOf(chunkSize, cached.size - offset)
                        val slice = cached.copyOfRange(offset, offset + len)
                        writePcmToTrack(replayTrack, slice)
                        offset += len
                    }

                    if (isActive) {
                        PlaybackStateHolder.update { it.copy(phase = PlaybackPhase.COMPLETED) }
                    }
                    updateMediaSessionState(PlaybackState.STATE_STOPPED, getString(R.string.app_name))
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } catch (_: CancellationException) {
                    PlaybackStateHolder.update { it.copy(phase = PlaybackPhase.COMPLETED) }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } finally {
                    releaseTrack(replayTrack)
                    audioTrack = null
                    releaseWakeLock()
                }
            }
        }
    }

    private fun pausePlayback() {
        val currentPhase = PlaybackStateHolder.state.value.phase
        if (currentPhase == PlaybackPhase.SYNTHESIZING_AND_PLAYING || currentPhase == PlaybackPhase.PLAYING_CACHED) {
            isPaused = true
            try {
                audioTrack?.pause()
            } catch (_: Exception) {
            }
            PlaybackStateHolder.update { it.copy(phase = PlaybackPhase.PAUSED) }
            updateMediaSessionState(PlaybackState.STATE_PAUSED, getString(R.string.notif_paused))
            updateNotification(isPlaying = false, subtitle = getString(R.string.notif_paused))
        }
    }

    private fun stopAll() {
        isPaused = false
        app.ttsEngine.requestCancel()
        activeJob?.cancel()
        activeJob = null
        releaseTrack(audioTrack)
        audioTrack = null
        releaseWakeLock()
        PlaybackStateHolder.update {
            if (it.synthesizedWavFile != null) {
                it.copy(phase = PlaybackPhase.COMPLETED)
            } else {
                it.copy(phase = PlaybackPhase.IDLE, currentSentenceIndex = 0, currentSentenceText = "")
            }
        }
        updateMediaSessionState(PlaybackState.STATE_STOPPED, getString(R.string.app_name))
        stopForegroundAndSelf()
    }

    private fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createAudioTrack24k(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            SherpaTtsEngine.OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(9600)

        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SherpaTtsEngine.OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private suspend fun writePcmToTrack(track: AudioTrack, pcm: ShortArray) {
        val byteBuf = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) byteBuf.putShort(s)
        val bytes = byteBuf.array()
        val sliceSize = 4800 // ~100ms at 24 kHz mono 16-bit
        var written = 0
        while (written < bytes.size && coroutineContext.isActive) {
            while (isPaused && coroutineContext.isActive) {
                delay(80)
            }
            if (!coroutineContext.isActive) break
            val toWrite = minOf(sliceSize, bytes.size - written)
            val res = track.write(bytes, written, toWrite, AudioTrack.WRITE_BLOCKING)
            if (res < 0) break
            if (res == 0) {
                delay(20)
            } else {
                written += res
            }
        }
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) return
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
            }
            track.flush()
            track.stop()
        } catch (_: Exception) {
        } finally {
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun saveTempGeneratedWav(pcm: ShortArray): File {
        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "tamil_tts_output.wav")
        WavAudioUtil.writePcm16Wav(file, pcm, SherpaTtsEngine.OUTPUT_SAMPLE_RATE)
        return file
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DreamVoiceStudio::TtsPlayback").apply {
            setReferenceCounted(false)
            acquire(15 * 60 * 1000L) // 15-min safety timeout
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSession(this, "DreamVoiceTtsSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    resumeOrReplay()
                }

                override fun onPause() {
                    pausePlayback()
                }

                override fun onStop() {
                    stopAll()
                }
            })
            setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, getString(R.string.app_name))
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_subtitle))
                    .build()
            )
            isActive = true
        }
    }

    private fun updateMediaSessionState(state: Int, title: String) {
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_PLAY_PAUSE

        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build()
        )
        mediaSession.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
                .build()
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(isPlaying: Boolean, subtitle: String) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(isPlaying, subtitle))
    }

    private fun buildNotification(isPlaying: Boolean, subtitle: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleAction = if (isPlaying) {
            val pauseIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, TtsPlaybackService::class.java).apply { action = ACTION_PAUSE },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            Notification.Action.Builder(
                android.R.drawable.ic_media_pause,
                getString(R.string.generate_pause),
                pauseIntent
            ).build()
        } else {
            val playIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, TtsPlaybackService::class.java).apply { action = ACTION_PLAY },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            Notification.Action.Builder(
                android.R.drawable.ic_media_play,
                getString(R.string.generate_play),
                playIntent
            ).build()
        }

        val stopIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, TtsPlaybackService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            getString(R.string.generate_stop),
            stopIntent
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(subtitle)
            .setSmallIcon(R.drawable.ic_notif_voice)
            .setContentIntent(openIntent)
            .setOngoing(isPlaying)
            .addAction(toggleAction)
            .addAction(stopAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
    }

    override fun onDestroy() {
        activeJob?.cancel()
        releaseTrack(audioTrack)
        releaseWakeLock()
        mediaSession.isActive = false
        mediaSession.release()
        serviceScope.cancel()
        super.onDestroy()
    }
}
