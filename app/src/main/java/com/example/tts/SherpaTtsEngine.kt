package com.example.tts

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class SherpaTtsEngine(
    private val context: Context,
    private val modelPackManager: ModelPackManager
) {
    companion object {
        const val OUTPUT_SAMPLE_RATE = 24000
        private const val NUM_THREADS = 2
    }

    private val sessionMutex = Mutex()
    private var activeTts: OfflineTts? = null
    private var activePackId: String? = null
    private val cancelled = AtomicBoolean(false)

    private val _engineBusy = MutableStateFlow(false)
    val engineBusy: StateFlow<Boolean> = _engineBusy.asStateFlow()

    fun requestCancel() {
        cancelled.set(true)
    }

    fun resetCancel() {
        cancelled.set(false)
    }

    fun onTrimMemory() {
        if (sessionMutex.tryLock()) {
            try {
                releaseInternal()
            } finally {
                sessionMutex.unlock()
            }
        } else {
            cancelled.set(true)
        }
    }

    suspend fun releaseEngine() {
        sessionMutex.withLock {
            releaseInternal()
        }
    }

    /**
     * Synthesizes a single sentence/chunk in a single guarded inference session,
     * streams resampled 24 kHz 16-bit PCM chunks to [onPcmChunk], and releases
     * the ONNX Runtime session immediately after the chunk finishes.
     */
    suspend fun synthesizeChunk(
        packId: String,
        text: String,
        speed: Float,
        onPcmChunk: suspend (ShortArray) -> Unit
    ): Result<ShortArray> = withContext(Dispatchers.IO) {
        if (cancelled.get()) {
            return@withContext Result.failure(IllegalStateException("ரத்து செய்யப்பட்டது"))
        }

        val integrity = modelPackManager.verifyPackIntegrity(packId)
        if (integrity.isFailure) {
            return@withContext Result.failure(
                integrity.exceptionOrNull() ?: IllegalStateException("மாதிரி தொகுப்பு செல்லுபடியாகவில்லை")
            )
        }

        val packDir = modelPackManager.getPackDir(packId)
        val modelFile = File(packDir, "model.onnx")
        val tokensFile = File(packDir, "tokens.txt")

        sessionMutex.withLock {
            _engineBusy.value = true
            try {
                if (cancelled.get()) {
                    return@withContext Result.failure(IllegalStateException("ரத்து செய்யப்பட்டது"))
                }

                // Enforce one session at a time; release any prior instance before opening
                releaseInternal()

                val vitsConfig = OfflineTtsVitsModelConfig(
                    model = modelFile.absolutePath,
                    lexicon = "",
                    tokens = tokensFile.absolutePath,
                    dataDir = "",
                    noiseScale = 0.667f,
                    noiseScaleW = 0.8f,
                    lengthScale = 1.0f
                )
                val modelConfig = OfflineTtsModelConfig(
                    vits = vitsConfig,
                    numThreads = NUM_THREADS,
                    debug = false,
                    provider = "cpu"
                )
                val ttsConfig = OfflineTtsConfig(
                    model = modelConfig,
                    maxNumSentences = 1
                )

                val tts = OfflineTts(assetManager = null, config = ttsConfig)
                activeTts = tts
                activePackId = packId

                val nativeRate = tts.sampleRate().takeIf { it > 0 } ?: 16000
                val collectedPcm = mutableListOf<Short>()

                val generated = tts.generateWithCallback(
                    text = text,
                    sid = 0,
                    speed = speed.coerceIn(0.5f, 2.0f),
                    callback = { floatSamples ->
                        if (cancelled.get()) {
                            0
                        } else {
                            val pcm24k = resampleTo24kPcm16(floatSamples, nativeRate)
                            for (sample in pcm24k) {
                                collectedPcm.add(sample)
                            }
                            1
                        }
                    }
                )

                val finalPcm = if (collectedPcm.isNotEmpty()) {
                    collectedPcm.toShortArray()
                } else if (generated.samples.isNotEmpty() && !cancelled.get()) {
                    resampleTo24kPcm16(generated.samples, generated.sampleRate.takeIf { it > 0 } ?: nativeRate)
                } else {
                    ShortArray(0)
                }

                if (cancelled.get()) {
                    return@withContext Result.failure(IllegalStateException("ரத்து செய்யப்பட்டது"))
                }

                if (finalPcm.isNotEmpty()) {
                    onPcmChunk(finalPcm)
                }

                Result.success(finalPcm)
            } catch (t: Throwable) {
                Result.failure(
                    IllegalStateException("பேச்சு உருவாக்கப் பிழை: ${t.message ?: t::class.java.simpleName}", t)
                )
            } finally {
                // Release ONNX inference session between chunks to stay strictly under 1.2 GB peak
                releaseInternal()
                _engineBusy.value = false
            }
        }
    }

    private fun releaseInternal() {
        try {
            activeTts?.release()
        } catch (_: Exception) {
        } finally {
            activeTts = null
            activePackId = null
        }
    }

    internal fun resampleTo24kPcm16(samples: FloatArray, srcRate: Int): ShortArray {
        if (samples.isEmpty()) return ShortArray(0)
        if (srcRate == OUTPUT_SAMPLE_RATE) {
            return ShortArray(samples.size) { i ->
                (samples[i].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
        val ratio = srcRate.toDouble() / OUTPUT_SAMPLE_RATE.toDouble()
        val outLen = ((samples.size / ratio)).toInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, samples.lastIndex)
            val idx1 = (idx0 + 1).coerceIn(0, samples.lastIndex)
            val frac = (srcPos - idx0).toFloat()
            val interp = samples[idx0] + (samples[idx1] - samples[idx0]) * frac
            out[i] = (interp.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}
