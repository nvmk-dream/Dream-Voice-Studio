package com.example.audio

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object WavAudioUtil {
    const val SAMPLE_RATE = 24000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    private const val SINC_HALF_WIDTH = 16

    fun writePcm16Wav(file: File, pcm: ShortArray, sampleRate: Int = SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        val dataByteCount = pcm.size * 2
        val totalDataLen = 36 + dataByteCount
        val byteRate = sampleRate * CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = (CHANNELS * (BITS_PER_SAMPLE / 8)).toShort()

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1) // PCM format
        header.putShort(CHANNELS.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign)
        header.putShort(BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataByteCount)

        val pcmBytes = ByteBuffer.allocate(dataByteCount).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in pcm) {
            pcmBytes.putShort(sample)
        }

        FileOutputStream(file).use { fos ->
            fos.write(header.array())
            fos.write(pcmBytes.array())
        }
    }

    fun readWavAsPcm16(file: File): Pair<Int, ShortArray> {
        FileInputStream(file).use { fis ->
            val bytes = fis.readBytes()
            require(bytes.size >= 44) { "செல்லுபடியாகாத WAV கோப்பு" }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val sampleRate = bb.getInt(24)
            require(sampleRate in 8000..96000) { "ஆதரிக்கப்படாத WAV மாதிரி விகிதம்: $sampleRate Hz" }
            val dataOffset = findDataChunkOffset(bytes) ?: 44
            require(dataOffset in 44..bytes.size) { "செல்லுபடியாகாத WAV தரவுப் பகுதி" }
            val sampleCount = (bytes.size - dataOffset) / 2
            val out = ShortArray(sampleCount)
            bb.position(dataOffset)
            for (i in 0 until sampleCount) {
                if (bb.remaining() < 2) break
                out[i] = bb.short
            }
            return sampleRate to out
        }
    }

    private fun findDataChunkOffset(bytes: ByteArray): Int? {
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") return pos + 8
            if (size < 0) return null
            val padded = size + (size and 1)
            pos += 8 + padded
        }
        return null
    }

    /**
     * Energy-based VAD silence trimming (20ms frames) followed by peak loudness normalization.
     */
    fun trimSilenceAndNormalize(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ShortArray {
        if (samples.isEmpty()) return samples

        val frameSize = (sampleRate * 0.02).toInt().coerceAtLeast(160) // 20ms
        val frameCount = samples.size / frameSize
        if (frameCount <= 2) return normalizeLoudness(samples)

        val rmsPerFrame = FloatArray(frameCount)
        var maxRms = 0f
        for (f in 0 until frameCount) {
            val start = f * frameSize
            var sumSq = 0.0
            for (i in start until (start + frameSize)) {
                val norm = samples[i] / 32768.0
                sumSq += norm * norm
            }
            val rms = sqrt(sumSq / frameSize).toFloat()
            rmsPerFrame[f] = rms
            if (rms > maxRms) maxRms = rms
        }

        val threshold = maxOf(0.012f, maxRms * 0.07f)
        var firstSpeechFrame = 0
        while (firstSpeechFrame < frameCount && rmsPerFrame[firstSpeechFrame] < threshold) {
            firstSpeechFrame++
        }
        var lastSpeechFrame = frameCount - 1
        while (lastSpeechFrame > firstSpeechFrame && rmsPerFrame[lastSpeechFrame] < threshold) {
            lastSpeechFrame--
        }

        val trimmed = if (firstSpeechFrame >= lastSpeechFrame) {
            samples
        } else {
            // Keep 2 frames (40ms) leading/trailing breath margin
            val startSample = ((firstSpeechFrame - 2).coerceAtLeast(0)) * frameSize
            val endSample = (((lastSpeechFrame + 3).coerceAtMost(frameCount)) * frameSize).coerceAtMost(samples.size)
            samples.copyOfRange(startSample, endSample)
        }

        return normalizeLoudness(trimmed)
    }

    fun normalizeLoudness(samples: ShortArray, targetPeak: Float = 0.85f): ShortArray {
        if (samples.isEmpty()) return samples
        var peak = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        if (peak == 0) return samples
        val currentPeakNorm = peak / 32768f
        if (currentPeakNorm < 0.005f) return samples
        val gain = targetPeak / currentPeakNorm
        return ShortArray(samples.size) { i ->
            (samples[i] * gain).roundToInt().coerceIn(-32767, 32767).toShort()
        }
    }

    /**
     * Downmixes interleaved multi-channel PCM float samples (range -1f..1f) to mono
     * and applies Blackman-windowed sinc resampling to 24 kHz 16-bit PCM to eliminate aliasing.
     */
    fun downmixAndResampleTo24kMono(
        interleaved: FloatArray,
        srcRate: Int,
        channels: Int,
        maxOutSamples: Int = SAMPLE_RATE * 20
    ): ShortArray {
        if (interleaved.isEmpty() || srcRate <= 0 || channels <= 0) return ShortArray(0)
        val frameCount = interleaved.size / channels
        if (frameCount <= 0) return ShortArray(0)

        val mono = if (channels == 1) {
            if (interleaved.size == frameCount) interleaved else interleaved.copyOf(frameCount)
        } else {
            FloatArray(frameCount) { f ->
                var sum = 0f
                val base = f * channels
                for (c in 0 until channels) {
                    sum += interleaved[base + c]
                }
                sum / channels
            }
        }

        return resampleWindowedSinc(
            samples = mono,
            srcRate = srcRate,
            dstRate = SAMPLE_RATE,
            pitchRatio = 1.0f,
            maxOutSamples = maxOutSamples
        )
    }

    /**
     * Blackman-windowed sinc resampler supporting arbitrary sample-rate conversion and pitch shifting.
     * Effective step = (srcRate / dstRate) * pitchRatio.
     */
    fun resampleWindowedSinc(
        samples: FloatArray,
        srcRate: Int,
        dstRate: Int,
        pitchRatio: Float = 1.0f,
        maxOutSamples: Int = Int.MAX_VALUE
    ): ShortArray {
        if (samples.isEmpty() || srcRate <= 0 || dstRate <= 0 || pitchRatio <= 0f) return ShortArray(0)
        val step = (srcRate.toDouble() / dstRate.toDouble()) * pitchRatio.toDouble()
        if (abs(step - 1.0) < 1e-6) {
            val outLen = minOf(samples.size, maxOutSamples)
            return ShortArray(outLen) { i ->
                (samples[i].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }

        val outLen = minOf((samples.size / step).toInt().coerceAtLeast(1), maxOutSamples)
        // Low-pass cutoff below destination Nyquist when downsampling to prevent aliasing
        val cutoff = if (step > 1.0) 0.45 / step else 0.45
        val halfWidth = if (step > 2.5) (SINC_HALF_WIDTH * (step / 2.0)).toInt().coerceAtMost(48) else SINC_HALF_WIDTH
        val winSize = 2.0 * halfWidth

        return ShortArray(outLen) { i ->
            val center = i * step
            val kStart = (kotlin.math.ceil(center - halfWidth).toInt()).coerceAtLeast(0)
            val kEnd = (kotlin.math.floor(center + halfWidth).toInt()).coerceAtMost(samples.lastIndex)

            var acc = 0.0
            var weightSum = 0.0
            for (k in kStart..kEnd) {
                val x = k - center
                val sinc = if (abs(x) < 1e-9) {
                    2.0 * cutoff
                } else {
                    sin(2.0 * PI * cutoff * x) / (PI * x)
                }
                val normPos = (x + halfWidth) / winSize
                val blackman = if (normPos in 0.0..1.0) {
                    0.42 - 0.5 * cos(2.0 * PI * normPos) + 0.08 * cos(4.0 * PI * normPos)
                } else {
                    0.0
                }
                val w = sinc * blackman
                acc += samples[k] * w
                weightSum += w
            }
            val value = if (abs(weightSum) > 1e-9) (acc / weightSum).toFloat() else 0f
            (value.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /**
     * Applies a gentle first-order vocal tone/warmth tilt using the selected voice profile's
     * low/high spectral energy ratios (embedding[60], embedding[62]) and compensates harshness
     * when pitch is shifted upward, while preserving fundamental frequency (F0).
     */
    fun applySpectralToneMatch(
        pcm: ShortArray,
        sampleRate: Int,
        pitchRatio: Float,
        voiceEmbedding: FloatArray?
    ): ShortArray {
        if (pcm.size < 32 || sampleRate <= 0) return pcm

        // Extract subtle spectral tilt target from embedding bands (indices 60 = low, 62 = high)
        val hasBands = voiceEmbedding != null && voiceEmbedding.size >= 63
        val lowRatio = if (hasBands) voiceEmbedding!![60] else 0f
        val highRatio = if (hasBands) voiceEmbedding!![62] else 0f

        // Positive tilt = warmer (smooth highs); negative tilt = crisper/brighter
        var warmthTilt = 0f
        if (hasBands && (lowRatio > 0f || highRatio > 0f)) {
            warmthTilt += ((lowRatio - highRatio) * 1.4f).coerceIn(-0.22f, 0.28f)
        }
        if (pitchRatio > 1.08f) {
            // Soften upper-formant brightness caused by upward resampling
            warmthTilt += ((pitchRatio - 1.08f) * 0.65f).coerceIn(0f, 0.18f)
        } else if (pitchRatio < 0.92f) {
            // Add slight clarity when pitch is lowered
            warmthTilt -= ((0.92f - pitchRatio) * 0.55f).coerceIn(0f, 0.15f)
        }

        if (abs(warmthTilt) < 0.02f) return pcm

        val out = ShortArray(pcm.size)
        var lpPrev = pcm[0].toFloat()
        var hpPrevIn = pcm[0].toFloat()
        var hpPrevOut = 0f
        val lpAlpha = (2.0 * PI * 900.0 / sampleRate).toFloat().coerceIn(0.05f, 0.65f)
        val hpAlpha = 0.86f

        var inEnergy = 0.0
        var outEnergy = 0.0
        val temp = FloatArray(pcm.size)

        for (i in pcm.indices) {
            val x = pcm[i].toFloat()
            inEnergy += x * x
            val shaped = if (warmthTilt > 0f) {
                lpPrev += lpAlpha * (x - lpPrev)
                x * (1f - warmthTilt) + lpPrev * warmthTilt
            } else {
                val hp = hpAlpha * (hpPrevOut + x - hpPrevIn)
                hpPrevIn = x
                hpPrevOut = hp
                x + hp * (-warmthTilt * 0.75f)
            }
            temp[i] = shaped
            outEnergy += shaped * shaped
        }

        val gain = if (outEnergy > 1e-6 && inEnergy > 1e-6) {
            sqrt(inEnergy / outEnergy).toFloat().coerceIn(0.75f, 1.35f)
        } else {
            1f
        }
        for (i in temp.indices) {
            out[i] = (temp[i] * gain).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }
}


