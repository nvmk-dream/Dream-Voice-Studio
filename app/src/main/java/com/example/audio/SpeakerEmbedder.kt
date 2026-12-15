package com.example.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class SpeakerEmbeddingResult(
    val embedding: FloatArray,
    val f0MedianHz: Float
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpeakerEmbeddingResult) return false
        return embedding.contentEquals(other.embedding) && f0MedianHz == other.f0MedianHz
    }

    override fun hashCode(): Int {
        return 31 * embedding.contentHashCode() + f0MedianHz.hashCode()
    }
}

/**
 * Offline acoustic speaker embedder & YIN pitch (F0) estimator operating on 24 kHz mono PCM.
 * Produces a 64-dimensional L2-normalised speaker embedding + median F0 in Hz with zero network calls.
 */
object SpeakerEmbedder {
    const val EMBEDDING_DIM = 64
    private const val MIN_F0_HZ = 65f
    private const val MAX_F0_HZ = 450f
    private const val YIN_THRESHOLD = 0.22f
    private const val FFT_SIZE = 1024
    private const val NUM_MEL_BANDS = 20
    private const val NUM_MFCC = 16

    fun extract(pcm: ShortArray, sampleRate: Int = WavAudioUtil.SAMPLE_RATE): SpeakerEmbeddingResult {
        if (pcm.isEmpty() || sampleRate <= 0) {
            return SpeakerEmbeddingResult(FloatArray(EMBEDDING_DIM), 0f)
        }
        val floats = FloatArray(pcm.size) { i -> pcm[i] / 32768f }
        return extract(floats, sampleRate)
    }

    fun extract(samples: FloatArray, sampleRate: Int = WavAudioUtil.SAMPLE_RATE): SpeakerEmbeddingResult {
        if (samples.isEmpty() || sampleRate <= 0) {
            return SpeakerEmbeddingResult(FloatArray(EMBEDDING_DIM), 0f)
        }

        val f0Values = estimateFrameF0sYin(samples, sampleRate)
        val f0Median = if (f0Values.isNotEmpty()) medianOf(f0Values) else 0f

        val embedding = computeAcousticEmbedding(samples, sampleRate, f0Values, f0Median)
        return SpeakerEmbeddingResult(embedding = embedding, f0MedianHz = f0Median)
    }

    fun estimateMedianF0Hz(pcm: ShortArray, sampleRate: Int = WavAudioUtil.SAMPLE_RATE): Float {
        if (pcm.isEmpty() || sampleRate <= 0) return 0f
        val floats = FloatArray(pcm.size) { i -> pcm[i] / 32768f }
        val f0s = estimateFrameF0sYin(floats, sampleRate)
        return if (f0s.isNotEmpty()) medianOf(f0s) else 0f
    }

    fun estimateMedianF0Hz(samples: FloatArray, sampleRate: Int = WavAudioUtil.SAMPLE_RATE): Float {
        if (samples.isEmpty() || sampleRate <= 0) return 0f
        val f0s = estimateFrameF0sYin(samples, sampleRate)
        return if (f0s.isNotEmpty()) medianOf(f0s) else 0f
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val va = a[i].toDouble()
            val vb = b[i].toDouble()
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        val denom = sqrt(normA * normB)
        return if (denom <= 1e-12) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    private fun estimateFrameF0sYin(samples: FloatArray, sampleRate: Int): List<Float> {
        val frameSize = (sampleRate * 0.040).toInt().coerceAtLeast(512) // 40ms window
        val hopSize = (sampleRate * 0.010).toInt().coerceAtLeast(120) // 10ms hop
        val halfWin = frameSize / 2
        val minTau = (sampleRate / MAX_F0_HZ).toInt().coerceAtLeast(2)
        val maxTau = (sampleRate / MIN_F0_HZ).toInt().coerceAtMost(halfWin - 2)
        if (samples.size < frameSize || maxTau <= minTau) return emptyList()

        // Measure peak RMS so quiet noise doesn't produce spurious F0
        var peakSq = 0.0
        for (s in samples) {
            val sq = (s * s).toDouble()
            if (sq > peakSq) peakSq = sq
        }
        val minRms = maxOf(0.010, sqrt(peakSq) * 0.08)

        val diff = FloatArray(maxTau + 1)
        val cmndf = FloatArray(maxTau + 1)
        val f0List = ArrayList<Float>((samples.size - frameSize) / hopSize + 1)

        var start = 0
        while (start + frameSize <= samples.size) {
            var sumSq = 0.0
            for (i in 0 until frameSize) {
                val v = samples[start + i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / frameSize)
            if (rms >= minRms) {
                diff.fill(0f)
                for (tau in 1..maxTau) {
                    var acc = 0.0
                    for (j in 0 until halfWin) {
                        val d = samples[start + j] - samples[start + j + tau]
                        acc += d * d
                    }
                    diff[tau] = acc.toFloat()
                }

                cmndf[0] = 1f
                var runningSum = 0.0
                for (tau in 1..maxTau) {
                    runningSum += diff[tau]
                    cmndf[tau] = if (runningSum > 1e-12) (diff[tau] * tau / runningSum).toFloat() else 1f
                }

                // Find first local minimum below threshold, or global minimum if close
                var bestTau = -1
                var tau = minTau
                while (tau <= maxTau) {
                    if (cmndf[tau] < YIN_THRESHOLD) {
                        while (tau + 1 <= maxTau && cmndf[tau + 1] < cmndf[tau]) {
                            tau++
                        }
                        bestTau = tau
                        break
                    }
                    tau++
                }
                if (bestTau == -1) {
                    var minVal = Float.MAX_VALUE
                    for (t in minTau..maxTau) {
                        if (cmndf[t] < minVal) {
                            minVal = cmndf[t]
                            bestTau = t
                        }
                    }
                    if (minVal > 0.35f) bestTau = -1
                }

                if (bestTau in (minTau + 1) until maxTau) {
                    // Parabolic interpolation around bestTau
                    val s0 = cmndf[bestTau - 1]
                    val s1 = cmndf[bestTau]
                    val s2 = cmndf[bestTau + 1]
                    val denom = 2f * (2f * s1 - s2 - s0)
                    val delta = if (abs(denom) > 1e-7f) ((s2 - s0) / denom).coerceIn(-0.5f, 0.5f) else 0f
                    val refinedTau = bestTau + delta
                    if (refinedTau > 0f) {
                        val f0 = sampleRate / refinedTau
                        if (f0 in MIN_F0_HZ..MAX_F0_HZ) {
                            f0List.add(f0)
                        }
                    }
                } else if (bestTau in minTau..maxTau) {
                    val f0 = sampleRate / bestTau.toFloat()
                    if (f0 in MIN_F0_HZ..MAX_F0_HZ) {
                        f0List.add(f0)
                    }
                }
            }
            start += hopSize
        }

        return f0List
    }

    private fun computeAcousticEmbedding(
        samples: FloatArray,
        sampleRate: Int,
        f0Values: List<Float>,
        f0Median: Float
    ): FloatArray {
        val frameSize = (sampleRate * 0.025).toInt().coerceIn(256, FFT_SIZE)
        val hopSize = (sampleRate * 0.010).toInt().coerceAtLeast(120)
        if (samples.size < frameSize) {
            return FloatArray(EMBEDDING_DIM)
        }

        // Pre-emphasis
        val preEmph = FloatArray(samples.size)
        preEmph[0] = samples[0]
        for (i in 1 until samples.size) {
            preEmph[i] = samples[i] - 0.97f * samples[i - 1]
        }

        val hamming = FloatArray(frameSize) { i ->
            (0.54 - 0.46 * cos(2.0 * PI * i / (frameSize - 1))).toFloat()
        }
        val melFilters = buildMelFilterbank(sampleRate, FFT_SIZE, NUM_MEL_BANDS, 80f, minOf(7600f, sampleRate * 0.48f))

        val mfccFrames = ArrayList<FloatArray>()
        val centroids = ArrayList<Float>()
        val rolloffs = ArrayList<Float>()
        val flatnesses = ArrayList<Float>()
        val zcrs = ArrayList<Float>()
        val lowBandRatios = ArrayList<Float>()
        val midBandRatios = ArrayList<Float>()
        val highBandRatios = ArrayList<Float>()

        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)
        val halfSpec = FFT_SIZE / 2 + 1
        val powerSpec = DoubleArray(halfSpec)
        val melEnergies = DoubleArray(NUM_MEL_BANDS)

        var start = 0
        var totalFrames = 0
        while (start + frameSize <= preEmph.size) {
            totalFrames++
            var energy = 0.0
            var zeroCross = 0
            for (i in 0 until frameSize) {
                val rawSample = samples[start + i]
                energy += rawSample * rawSample
                if (i > 0 && ((samples[start + i - 1] >= 0f) != (rawSample >= 0f))) {
                    zeroCross++
                }
            }
            val rms = sqrt(energy / frameSize)
            if (rms >= 0.008) {
                real.fill(0.0)
                imag.fill(0.0)
                for (i in 0 until frameSize) {
                    real[i] = (preEmph[start + i] * hamming[i]).toDouble()
                }
                fft(real, imag)

                var totalPow = 0.0
                var weightedFreq = 0.0
                var logGeomSum = 0.0
                var lowPow = 0.0
                var midPow = 0.0
                var highPow = 0.0

                for (k in 0 until halfSpec) {
                    val p = real[k] * real[k] + imag[k] * imag[k]
                    powerSpec[k] = p
                    val freq = k.toDouble() * sampleRate / FFT_SIZE
                    totalPow += p
                    weightedFreq += freq * p
                    logGeomSum += ln(p + 1e-12)
                    when {
                        freq < 600.0 -> lowPow += p
                        freq < 2500.0 -> midPow += p
                        else -> highPow += p
                    }
                }

                if (totalPow > 1e-12) {
                    val centroidHz = (weightedFreq / totalPow).toFloat()
                    var cum = 0.0
                    var rolloffHz = sampleRate * 0.5f
                    val target = totalPow * 0.85
                    for (k in 0 until halfSpec) {
                        cum += powerSpec[k]
                        if (cum >= target) {
                            rolloffHz = (k.toDouble() * sampleRate / FFT_SIZE).toFloat()
                            break
                        }
                    }
                    val arithMean = totalPow / halfSpec
                    val geomMean = kotlin.math.exp(logGeomSum / halfSpec)
                    val flatness = (geomMean / (arithMean + 1e-12)).toFloat().coerceIn(0f, 1f)

                    centroids.add(centroidHz / 4000f)
                    rolloffs.add(rolloffHz / 8000f)
                    flatnesses.add(flatness)
                    zcrs.add(zeroCross.toFloat() / frameSize)
                    lowBandRatios.add((lowPow / totalPow).toFloat())
                    midBandRatios.add((midPow / totalPow).toFloat())
                    highBandRatios.add((highPow / totalPow).toFloat())

                    // Mel energies -> log -> DCT-II MFCC
                    for (m in 0 until NUM_MEL_BANDS) {
                        var sum = 0.0
                        val weights = melFilters[m]
                        for (k in 0 until halfSpec) {
                            sum += powerSpec[k] * weights[k]
                        }
                        melEnergies[m] = ln(sum + 1e-9)
                    }
                    val mfcc = FloatArray(NUM_MFCC)
                    for (c in 0 until NUM_MFCC) {
                        var sum = 0.0
                        for (m in 0 until NUM_MEL_BANDS) {
                            sum += melEnergies[m] * cos(PI * c * (m + 0.5) / NUM_MEL_BANDS)
                        }
                        mfcc[c] = sum.toFloat()
                    }
                    mfccFrames.add(mfcc)
                }
            }
            start += hopSize
        }

        val vec = FloatArray(EMBEDDING_DIM)
        if (mfccFrames.isEmpty()) {
            vec[48] = (f0Median / 400f).coerceIn(0f, 1.5f)
            return l2Normalize(vec)
        }

        // [0..15]: MFCC mean
        for (c in 0 until NUM_MFCC) {
            var sum = 0.0
            for (frame in mfccFrames) sum += frame[c]
            vec[c] = (sum / mfccFrames.size).toFloat()
        }

        // [16..31]: MFCC std
        for (c in 0 until NUM_MFCC) {
            val mean = vec[c]
            var sq = 0.0
            for (frame in mfccFrames) {
                val d = frame[c] - mean
                sq += d * d
            }
            vec[16 + c] = sqrt(sq / mfccFrames.size).toFloat()
        }

        // [32..47]: Delta-MFCC std
        if (mfccFrames.size >= 2) {
            for (c in 0 until NUM_MFCC) {
                var sq = 0.0
                for (t in 1 until mfccFrames.size) {
                    val delta = mfccFrames[t][c] - mfccFrames[t - 1][c]
                    sq += delta * delta
                }
                vec[32 + c] = sqrt(sq / (mfccFrames.size - 1)).toFloat()
            }
        }

        // [48..63]: Spectral & prosodic speaker characteristics
        vec[48] = (f0Median / 300f).coerceIn(0f, 2f)
        val f0Std = stdOf(f0Values)
        vec[49] = (f0Std / 80f).coerceIn(0f, 2f)
        vec[50] = if (f0Values.isNotEmpty()) (f0Values.min() / 300f).coerceIn(0f, 2f) else 0f
        vec[51] = if (f0Values.isNotEmpty()) (f0Values.max() / 400f).coerceIn(0f, 2f) else 0f
        vec[52] = if (totalFrames > 0) mfccFrames.size.toFloat() / totalFrames else 0f
        vec[53] = meanOf(centroids)
        vec[54] = stdOf(centroids)
        vec[55] = meanOf(rolloffs)
        vec[56] = stdOf(rolloffs)
        vec[57] = meanOf(flatnesses)
        vec[58] = meanOf(zcrs)
        vec[59] = stdOf(zcrs)
        vec[60] = meanOf(lowBandRatios)
        vec[61] = meanOf(midBandRatios)
        vec[62] = meanOf(highBandRatios)
        vec[63] = if (f0Median > 0f) (log10(f0Median) - 2.0f) else 0f

        return l2Normalize(vec)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq)
        if (norm <= 1e-9) return vec
        return FloatArray(vec.size) { i -> (vec[i] / norm).toFloat() }
    }

    private fun medianOf(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5f
    }

    private fun meanOf(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        var s = 0.0
        for (v in values) s += v
        return (s / values.size).toFloat()
    }

    private fun stdOf(values: List<Float>): Float {
        if (values.size < 2) return 0f
        val m = meanOf(values)
        var sq = 0.0
        for (v in values) {
            val d = v - m
            sq += d * d
        }
        return sqrt(sq / values.size).toFloat()
    }

    private fun hzToMel(hz: Float): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun buildMelFilterbank(
        sampleRate: Int,
        fftSize: Int,
        numBands: Int,
        lowFreq: Float,
        highFreq: Float
    ): Array<DoubleArray> {
        val halfSpec = fftSize / 2 + 1
        val lowMel = hzToMel(lowFreq)
        val highMel = hzToMel(highFreq)
        val melPoints = DoubleArray(numBands + 2) { i ->
            lowMel + (highMel - lowMel) * i / (numBands + 1)
        }
        val bins = IntArray(numBands + 2) { i ->
            ((fftSize + 1) * melToHz(melPoints[i]) / sampleRate).toInt().coerceIn(0, halfSpec - 1)
        }
        return Array(numBands) { m ->
            val filter = DoubleArray(halfSpec)
            val left = bins[m]
            val center = bins[m + 1]
            val right = bins[m + 2]
            if (center > left) {
                for (k in left until center) {
                    filter[k] = (k - left).toDouble() / (center - left)
                }
            }
            if (right > center) {
                for (k in center..right) {
                    filter[k] = (right - k).toDouble() / (right - center)
                }
            }
            filter
        }
    }

    private fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenR = cos(ang)
            val wLenI = sin(ang)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until (len / 2)) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val tR = real[i + k + len / 2] * wR - imag[i + k + len / 2] * wI
                    val tI = real[i + k + len / 2] * wI + imag[i + k + len / 2] * wR
                    real[i + k] = uR + tR
                    imag[i + k] = uI + tI
                    real[i + k + len / 2] = uR - tR
                    imag[i + k + len / 2] = uI - tI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }
}
