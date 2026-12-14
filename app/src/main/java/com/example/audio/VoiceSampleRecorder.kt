package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

sealed interface RecordingState {
    data object Idle : RecordingState
    data class Recording(
        val elapsedMs: Long,
        val amplitude: Float,
        val waveformHistory: List<Float>
    ) : RecordingState
    data object Processing : RecordingState
    data class Ready(
        val processedPcm: ShortArray,
        val durationMs: Long
    ) : RecordingState
    data class Error(val messageTa: String) : RecordingState
}

class VoiceSampleRecorder {
    companion object {
        const val SAMPLE_RATE = 24000
        const val MIN_DURATION_MS = 3000L
        const val MAX_DURATION_MS = 10000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordJob: Job? = null
    private val capturedSamples = mutableListOf<Short>()

    private val _state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    @SuppressLint("MissingPermission")
    fun startRecording() {
        if (recordJob?.isActive == true) return
        capturedSamples.clear()

        recordJob = scope.launch {
            val minBufBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufBytes == AudioRecord.ERROR || minBufBytes == AudioRecord.ERROR_BAD_VALUE) {
                _state.value = RecordingState.Error("24 kHz ஆடியோ பதிவை இந்தச் சாதனம் ஆதரிக்கவில்லை.")
                return@launch
            }

            val bufferShorts = maxOf(minBufBytes / 2, SAMPLE_RATE / 20) // ~50ms chunks
            var audioRecord: AudioRecord? = null
            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferShorts * 2 * 2
                )
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    _state.value = RecordingState.Error("மைக்ரோஃபோனைத் தொடங்க முடியவில்லை.")
                    return@launch
                }

                audioRecord.startRecording()
                val startTime = System.currentTimeMillis()
                val readBuffer = ShortArray(bufferShorts)
                val history = ArrayDeque<Float>(40)

                while (isActive) {
                    val readCount = audioRecord.read(readBuffer, 0, readBuffer.size)
                    if (readCount > 0) {
                        var sumSq = 0.0
                        for (i in 0 until readCount) {
                            val sample = readBuffer[i]
                            capturedSamples.add(sample)
                            val norm = sample / 32768.0
                            sumSq += norm * norm
                        }
                        val rms = sqrt(sumSq / readCount).toFloat().coerceIn(0f, 1f)
                        if (history.size >= 40) history.removeFirst()
                        history.addLast((rms * 3.5f).coerceIn(0.05f, 1f))

                        val elapsed = (capturedSamples.size * 1000L) / SAMPLE_RATE
                        _state.value = RecordingState.Recording(
                            elapsedMs = elapsed,
                            amplitude = rms,
                            waveformHistory = history.toList()
                        )
                        if (elapsed >= MAX_DURATION_MS || System.currentTimeMillis() - startTime >= MAX_DURATION_MS + 300) {
                            break
                        }
                    } else if (readCount < 0) {
                        _state.value = RecordingState.Error("ஆடியோ பதிவு வாசிப்புப் பிழை ($readCount)")
                        return@launch
                    }
                }

                finalizeRecording()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: SecurityException) {
                _state.value = RecordingState.Error("மைக்ரோஃபோன் அனுமதி மறுக்கப்பட்டது.")
            } catch (e: Exception) {
                _state.value = RecordingState.Error("பதிவுப் பிழை: ${e.message ?: "தெரியாத பிழை"}")
            } finally {
                try {
                    audioRecord?.stop()
                } catch (_: Exception) {
                }
                try {
                    audioRecord?.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stopAndProcess() {
        val currentJob = recordJob ?: return
        scope.launch {
            currentJob.cancel()
            currentJob.join()
            finalizeRecording()
        }
    }

    private fun finalizeRecording() {
        val raw = capturedSamples.toShortArray()
        val rawDurationMs = (raw.size * 1000L) / SAMPLE_RATE
        if (rawDurationMs < MIN_DURATION_MS) {
            _state.value = RecordingState.Error("குறைந்தது 3 வினாடிகள் பதிவு செய்ய வேண்டும் (பதிவானது: ${rawDurationMs / 1000.0} வி).")
            return
        }
        _state.value = RecordingState.Processing
        val processed = WavAudioUtil.trimSilenceAndNormalize(raw, SAMPLE_RATE)
        val processedDurationMs = (processed.size * 1000L) / SAMPLE_RATE
        if (processed.isEmpty() || processedDurationMs < 500L) {
            _state.value = RecordingState.Error("தெளிவான குரல் கண்டறியப்படவில்லை. மைக்ரோஃபோனுக்கு அருகில் மீண்டும் பேசவும்.")
            return
        }
        _state.value = RecordingState.Ready(processedPcm = processed, durationMs = processedDurationMs)
    }

    fun setProcessing() {
        recordJob?.cancel()
        recordJob = null
        capturedSamples.clear()
        _state.value = RecordingState.Processing
    }

    fun setImportedAudio(processedPcm: ShortArray, durationMs: Long) {
        recordJob?.cancel()
        recordJob = null
        capturedSamples.clear()
        _state.value = RecordingState.Ready(processedPcm = processedPcm, durationMs = durationMs)
    }

    fun setError(messageTa: String) {
        _state.value = RecordingState.Error(messageTa)
    }

    fun reset() {
        recordJob?.cancel()
        recordJob = null
        capturedSamples.clear()
        _state.value = RecordingState.Idle
    }
}
