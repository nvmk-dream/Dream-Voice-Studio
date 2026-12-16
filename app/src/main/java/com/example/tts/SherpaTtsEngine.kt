package com.example.tts

import android.content.Context
import com.example.audio.ShortArrayBuilder
import com.example.audio.SpeakerEmbedder
import com.example.audio.WavAudioUtil
import com.example.data.db.VoiceProfile
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

interface TtsBackend {
    fun sampleRate(): Int
    fun numSpeakers(): Int
    fun generateWithCallback(
        text: String,
        sid: Int,
        speed: Float,
        callback: (FloatArray) -> Int
    ): GeneratedAudio

    fun generateWithConfig(
        text: String,
        config: GenerationConfig,
        callback: (FloatArray) -> Int
    ): GeneratedAudio

    fun release()
}

private class RealOfflineTtsBackend(private val delegate: OfflineTts) : TtsBackend {
    override fun sampleRate(): Int = delegate.sampleRate()
    override fun numSpeakers(): Int = delegate.numSpeakers()
    override fun generateWithCallback(
        text: String,
        sid: Int,
        speed: Float,
        callback: (FloatArray) -> Int
    ): GeneratedAudio = delegate.generateWithCallback(text = text, sid = sid, speed = speed, callback = callback)

    override fun generateWithConfig(
        text: String,
        config: GenerationConfig,
        callback: (FloatArray) -> Int
    ): GeneratedAudio = delegate.generateWithConfig(text = text, config = config, callback = callback)

    override fun release() = delegate.release()
}

class SherpaTtsEngine(
    private val context: Context,
    private val modelPackManager: ModelPackManager,
    private val backendFactory: (OfflineTtsConfig) -> TtsBackend = { cfg ->
        RealOfflineTtsBackend(OfflineTts(assetManager = null, config = cfg))
    }
) {
    companion object {
        private const val TAG = "SherpaTtsEngine"
        private const val NUM_THREADS = 2
        const val MIN_PITCH_RATIO = 0.75f
        const val MAX_PITCH_RATIO = 1.35f
        const val MAX_NUM_SENTENCES = 6

        fun computePitchRatio(sampleF0Hz: Float, modelBaseF0Hz: Float): Float {
            if (sampleF0Hz <= 0f || modelBaseF0Hz <= 0f) return 1.0f
            return (sampleF0Hz / modelBaseF0Hz).coerceIn(MIN_PITCH_RATIO, MAX_PITCH_RATIO)
        }

        /**
         * Compensates VITS duration for pitch-shift resampling:
         * resampling by `pitchRatio` scales waveform duration by `speedCompensation = 1 / pitchRatio`.
         * Setting VITS `lengthScale = baseLengthScale / speedCompensation` (= baseLengthScale * pitchRatio)
         * keeps total speech length and speaking speed unchanged after resampling.
         */
        fun computeCompensatedLengthScale(baseLengthScale: Float, pitchRatio: Float): Float {
            val speedCompensation = 1.0f / pitchRatio.coerceIn(MIN_PITCH_RATIO, MAX_PITCH_RATIO)
            return (baseLengthScale / speedCompensation).coerceIn(0.5f, 2.0f)
        }
    }

    private val sessionMutex = Mutex()
    private var activeBackend: TtsBackend? = null
    private var activePackId: String? = null
    private var activeLengthScale: Float = 1.0f
    private var activeManifest: InstalledPackManifest? = null

    private val cancelled = AtomicBoolean(false)
    private val loadCounter = AtomicInteger(0)

    val sessionLoadCount: Int
        get() = loadCounter.get()

    private val _engineBusy = MutableStateFlow(false)
    val engineBusy: StateFlow<Boolean> = _engineBusy.asStateFlow()

    private val _memoryPressureEvents = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 4
    )
    val memoryPressureEvents: SharedFlow<String> = _memoryPressureEvents.asSharedFlow()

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
            _memoryPressureEvents.tryEmit(
                "நினைவக அழுத்தம்: அதிக நினைவகப் பயன்பாடு காரணமாக பேச்சு இயந்திரம் நிறுத்தப்பட்டது."
            )
        }
    }

    suspend fun releaseEngine() {
        sessionMutex.withLock {
            releaseInternal()
        }
    }

    fun getPackSampleRate(packId: String): Int {
        val manifest = modelPackManager.verifyPackIntegrity(packId).getOrNull()
        return manifest?.sampleRate?.takeIf { it in 8000..96000 } ?: 16000
    }

    /**
     * Synthesizes a single sentence/chunk using a persistent OfflineTts session across chunks
     * of the same pack/lengthScale, applying speaker sid/embedding and pitch matching, and
     * streams PCM solely via [onPcmChunk] (no duplicate array returned).
     */
    suspend fun synthesizeChunk(
        packId: String,
        text: String,
        speed: Float,
        voiceProfile: VoiceProfile? = null,
        onPcmChunk: suspend (ShortArray) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (cancelled.get()) {
            return@withContext Result.failure(IllegalStateException("ரத்து செய்யப்பட்டது"))
        }

        val integrity = modelPackManager.verifyPackIntegrity(packId)
        val manifest = integrity.getOrElse { err ->
            return@withContext Result.failure(
                IllegalStateException(err.message ?: "மாதிரி தொகுப்பு செல்லுபடியாகவில்லை", err)
            )
        }

        val packDir = modelPackManager.getPackDir(packId)
        val modelFile = File(packDir, "model.onnx")
        val tokensFile = File(packDir, "tokens.txt")

        // Resolve lexicon & dataDir from manifest; character-level VITS models (e.g. MMS-Tam) do not use a lexicon file.
        val manifestLexicon = manifest.lexicon.trim()
        val lexiconFile = resolveManifestPath(packDir, manifestLexicon)
            ?: File(packDir, "lexicon.txt").takeIf { it.exists() }
        val dataDirFile = resolveManifestPath(packDir, manifest.dataDir)
        val requiresLexicon = manifestLexicon.isNotEmpty() ||
            manifest.modelType in setOf("kokoro", "matcha", "zipvoice")
        if (requiresLexicon && (lexiconFile == null || !lexiconFile.exists())) {
            return@withContext Result.failure(
                IllegalStateException(
                    "'${manifest.titleTa}' (${manifest.packId}) தமிழ் மாதிரித் தொகுப்பில் lexicon கோப்பு இல்லை."
                )
            )
        }

        // Part 1.3 & Defect #3: Pitch matching & VITS duration compensation
        val sampleF0 = voiceProfile?.f0Median ?: 0f
        val baseF0 = manifest.baseF0Hz.takeIf { it > 0f } ?: 165f
        val pitchRatio = computePitchRatio(sampleF0, baseF0)
        val speedComp = 1.0f / pitchRatio
        val lengthScale = computeCompensatedLengthScale(manifest.lengthScale, pitchRatio)

        StudioLog.d(
            TAG,
            "PitchMatch: profile=${voiceProfile?.name ?: "default"} sampleF0=${sampleF0}Hz " +
                "baseF0=${baseF0}Hz targetF0=${baseF0 * pitchRatio}Hz ratio=$pitchRatio " +
                "lengthScale=$lengthScale speedComp=$speedComp"
        )

        sessionMutex.withLock {
            _engineBusy.value = true
            try {
                if (cancelled.get()) {
                    releaseInternal()
                    return@withContext Result.failure(IllegalStateException("ரத்து செய்யப்பட்டது"))
                }

                // Defect #5: Skip reloading when activePackId and lengthScale are unchanged
                val canReuse = activeBackend != null &&
                    activePackId == packId &&
                    abs(activeLengthScale - lengthScale) < 0.005f

                val backend = if (canReuse) {
                    StudioLog.d(
                        TAG,
                        "Reusing active OfflineTts session for pack=$packId at t=${System.currentTimeMillis()}ms"
                    )
                    activeBackend!!
                } else {
                    releaseInternal()
                    val vitsConfig = OfflineTtsVitsModelConfig(
                        model = modelFile.absolutePath,
                        lexicon = lexiconFile?.absolutePath.orEmpty(),
                        tokens = tokensFile.absolutePath,
                        dataDir = dataDirFile?.absolutePath.orEmpty(),
                        noiseScale = manifest.noiseScale,
                        noiseScaleW = manifest.noiseScaleW,
                        lengthScale = lengthScale
                    )
                    val modelConfig = OfflineTtsModelConfig(
                        vits = vitsConfig,
                        numThreads = NUM_THREADS,
                        debug = false,
                        provider = "cpu"
                    )
                    val ttsConfig = OfflineTtsConfig(
                        model = modelConfig,
                        maxNumSentences = MAX_NUM_SENTENCES
                    )
                    StudioLog.d(
                        TAG,
                        "Loading OfflineTts session for pack=$packId lexicon=${vitsConfig.lexicon} " +
                            "dataDir=${vitsConfig.dataDir} lengthScale=$lengthScale at t=${System.currentTimeMillis()}ms"
                    )
                    val created = backendFactory(ttsConfig)
                    loadCounter.incrementAndGet()
                    activeBackend = created
                    activePackId = packId
                    activeLengthScale = lengthScale
                    activeManifest = manifest
                    created
                }

                val nativeRate = backend.sampleRate().takeIf { it > 0 } ?: manifest.sampleRate
                val targetRate = manifest.sampleRate.takeIf { it in 8000..96000 } ?: nativeRate
                val numSpeakers = maxOf(1, backend.numSpeakers(), manifest.numSpeakers)
                val resolvedSid = resolveSpeakerId(voiceProfile, numSpeakers, packDir)

                StudioLog.d(
                    TAG,
                    "SynthesizeChunk: pack=$packId profile=${voiceProfile?.id ?: -1} " +
                        "sid=$resolvedSid/$numSpeakers embDim=${voiceProfile?.embedding?.size ?: 0} " +
                        "nativeRate=$nativeRate targetRate=$targetRate pitchRatio=$pitchRatio"
                )

                // Defect #6: Pre-sized ShortArrayBuilder (estimate from text length, grows by doubling)
                val estimatedSamples = maxOf(targetRate, text.length * (targetRate / 8))
                val pcmBuilder = ShortArrayBuilder(initialCapacity = estimatedSamples)
                val clampedSpeed = speed.coerceIn(0.5f, 2.0f)

                val callback: (FloatArray) -> Int = { floatSamples ->
                    if (cancelled.get()) {
                        0
                    } else {
                        val pcm = convertOrResampleToTarget(
                            samples = floatSamples,
                            nativeRate = nativeRate,
                            targetRate = targetRate,
                            pitchRatio = pitchRatio,
                            voiceEmbedding = voiceProfile?.embedding
                        )
                        pcmBuilder.append(pcm)
                        1
                    }
                }

                val generated = if (manifest.supportsSpeakerEmbedding && voiceProfile != null) {
                    val genConfig = buildEmbeddingGenerationConfig(
                        voiceProfile = voiceProfile,
                        sid = resolvedSid,
                        speed = clampedSpeed
                    )
                    backend.generateWithConfig(text = text, config = genConfig, callback = callback)
                } else {
                    backend.generateWithCallback(
                        text = text,
                        sid = resolvedSid,
                        speed = clampedSpeed,
                        callback = callback
                    )
                }

                val finalPcm = if (pcmBuilder.size > 0) {
                    pcmBuilder.toShortArray()
                } else if (generated.samples.isNotEmpty() && !cancelled.get()) {
                    val genRate = generated.sampleRate.takeIf { it > 0 } ?: nativeRate
                    convertOrResampleToTarget(
                        samples = generated.samples,
                        nativeRate = genRate,
                        targetRate = targetRate,
                        pitchRatio = pitchRatio,
                        voiceEmbedding = voiceProfile?.embedding
                    )
                } else {
                    ShortArray(0)
                }

                if (cancelled.get()) {
                    releaseInternal()
                    return@withContext Result.failure(IllegalStateException("ரத்து செய்யப்பட்டது"))
                }

                // Defect #9: Deliver solely via onPcmChunk (no duplicate ShortArray returned)
                if (finalPcm.isNotEmpty()) {
                    onPcmChunk(finalPcm)
                }
                Result.success(Unit)
            } catch (t: Throwable) {
                releaseInternal()
                Result.failure(
                    IllegalStateException("பேச்சு உருவாக்கப் பிழை: ${t.message ?: t::class.java.simpleName}", t)
                )
            } finally {
                _engineBusy.value = false
            }
        }
    }

    internal fun resolveSpeakerId(
        profile: VoiceProfile?,
        numSpeakers: Int,
        packDir: File
    ): Int {
        if (numSpeakers <= 1 || profile == null) return 0
        if (profile.sid in 0 until numSpeakers) {
            return profile.sid
        }
        val emb = profile.embedding
        if (emb.isEmpty()) return 0

        // Check if pack provides speaker_embeddings.json for cosine-similarity matching
        val embFile = File(packDir, "speaker_embeddings.json")
        if (embFile.exists()) {
            try {
                val root = JSONObject(embFile.readText())
                var bestSid = 0
                var bestSim = Float.NEGATIVE_INFINITY
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val sidIdx = key.toIntOrNull() ?: continue
                    if (sidIdx !in 0 until numSpeakers) continue
                    val arr: JSONArray = root.optJSONArray(key) ?: continue
                    val centroid = FloatArray(arr.length()) { i -> arr.optDouble(i, 0.0).toFloat() }
                    val sim = SpeakerEmbedder.cosineSimilarity(emb, centroid)
                    if (sim > bestSim) {
                        bestSim = sim
                        bestSid = sidIdx
                    }
                }
                if (bestSim > Float.NEGATIVE_INFINITY) {
                    return bestSid
                }
            } catch (e: Exception) {
                StudioLog.w(TAG, "Failed parsing speaker_embeddings.json", e)
            }
        }

        // Deterministic projection of normalized speaker embedding into [0, numSpeakers)
        var acc = 0.0
        for (i in emb.indices) {
            acc += emb[i] * ((i % 7) + 1)
        }
        val bucket = (abs((acc * 1000.0).toInt()) % numSpeakers)
        return bucket.coerceIn(0, numSpeakers - 1)
    }

    private fun buildEmbeddingGenerationConfig(
        voiceProfile: VoiceProfile,
        sid: Int,
        speed: Float
    ): GenerationConfig {
        var refFloats: FloatArray? = null
        var refRate = 0
        val wavFile = File(voiceProfile.wavPath)
        if (wavFile.exists()) {
            try {
                val (sr, pcm) = WavAudioUtil.readWavAsPcm16(wavFile)
                refRate = sr
                refFloats = FloatArray(pcm.size) { i -> pcm[i] / 32768f }
            } catch (e: Exception) {
                StudioLog.w(TAG, "Unable to read reference WAV for embedding generation", e)
            }
        }
        val embCsv = if (voiceProfile.embedding.isNotEmpty()) {
            voiceProfile.embedding.joinToString(",")
        } else {
            ""
        }
        val extra = if (embCsv.isNotEmpty()) {
            mapOf("speaker_embedding" to embCsv)
        } else {
            emptyMap()
        }
        return GenerationConfig(
            speed = speed,
            sid = sid,
            referenceAudio = refFloats,
            referenceSampleRate = refRate,
            referenceText = voiceProfile.transcript,
            extra = extra
        )
    }

    private fun resolveManifestPath(packDir: File, relativeOrPath: String): File? {
        val clean = relativeOrPath.trim()
        if (clean.isEmpty()) return null
        val direct = File(clean)
        return if (direct.isAbsolute) direct else File(packDir, clean)
    }

    private fun releaseInternal() {
        try {
            activeBackend?.release()
        } catch (e: Exception) {
            StudioLog.w(TAG, "Error releasing OfflineTts session", e)
        } finally {
            activeBackend = null
            activePackId = null
            activeLengthScale = 1.0f
            activeManifest = null
        }
    }

    /**
     * Defect #4 & #16: Only resample when nativeRate != targetRate or pitchRatio != 1.0;
     * uses Blackman-windowed sinc resampling to avoid aliasing and apply pitch shift.
     */
    internal fun convertOrResampleToTarget(
        samples: FloatArray,
        nativeRate: Int,
        targetRate: Int,
        pitchRatio: Float = 1.0f,
        voiceEmbedding: FloatArray? = null
    ): ShortArray {
        if (samples.isEmpty()) return ShortArray(0)
        val resampled = if (nativeRate == targetRate && abs(pitchRatio - 1.0f) <= 0.005f) {
            ShortArray(samples.size) { i ->
                (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }
        } else {
            WavAudioUtil.resampleWindowedSinc(
                samples = samples,
                srcRate = nativeRate,
                dstRate = targetRate,
                pitchRatio = pitchRatio
            )
        }
        return WavAudioUtil.applySpectralToneMatch(
            pcm = resampled,
            sampleRate = targetRate,
            pitchRatio = pitchRatio,
            voiceEmbedding = voiceEmbedding
        )
    }
}
