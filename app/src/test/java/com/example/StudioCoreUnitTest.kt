package com.example

import com.example.audio.WavAudioUtil
import com.example.tts.TamilTextSplitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

class StudioCoreUnitTest {

    @Test
    fun splitIntoSentences_splitsTamilPunctuationAndLongClauses() {
        val text = "வணக்கம்! இன்று வானிலை நன்றாக உள்ளது. தமிழ் பேச்சு உருவாக்கி நன்றாக செயல்படுகிறதா?"
        val sentences = TamilTextSplitter.splitIntoSentences(text)
        assertEquals(3, sentences.size)
        assertEquals("வணக்கம்!", sentences[0])
        assertEquals("இன்று வானிலை நன்றாக உள்ளது.", sentences[1])
        assertEquals("தமிழ் பேச்சு உருவாக்கி நன்றாக செயல்படுகிறதா?", sentences[2])
    }

    @Test
    fun wavRoundTripAndVadTrimAndNormalize_worksCorrectly() {
        val sampleRate = WavAudioUtil.SAMPLE_RATE
        val silenceSamples = 12000 // 0.5s silence
        val speechSamples = 24000 // 1.0s tone at ~0.2 peak
        val total = ShortArray(silenceSamples * 2 + speechSamples)
        for (i in 0 until speechSamples) {
            val angle = 2.0 * Math.PI * 220.0 * i / sampleRate
            total[silenceSamples + i] = (sin(angle) * 6500.0).toInt().toShort()
        }

        val processed = WavAudioUtil.trimSilenceAndNormalize(total, sampleRate)
        assertTrue("Expected silence trimmed", processed.size < total.size)
        assertTrue("Expected speech preserved", processed.size >= speechSamples - 1000)

        var peak = 0
        for (s in processed) {
            peak = maxOf(peak, abs(s.toInt()))
        }
        assertTrue("Expected normalized peak near 0.85 * 32768 (~27852), got $peak", peak in 26000..29000)

        val tmp = File.createTempFile("studio_test_", ".wav")
        try {
            WavAudioUtil.writePcm16Wav(tmp, processed, sampleRate)
            val (readRate, readSamples) = WavAudioUtil.readWavAsPcm16(tmp)
            assertEquals(sampleRate, readRate)
            assertEquals(processed.size, readSamples.size)
            assertEquals(processed[100], readSamples[100])
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun hfUrlAndTreeSha256Regex_matchesStandardResolveUrl() {
        val url = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/model.onnx"
        val match = Regex("""^https://huggingface\.co/([^/]+)/([^/]+)/resolve/([^/]+)/(.+)$""").matchEntire(url)
        assertTrue(match != null)
        assertEquals("Symmetris-labs", match!!.groupValues[1])
        assertEquals("tts-mms", match.groupValues[2])
        assertEquals("main", match.groupValues[3])
        assertEquals("tam/model.onnx", match.groupValues[4])
    }

    @Test
    fun downmixAndResampleTo24kMono_downmixesResamplesAndCapsAtMaxSamples() {
        val srcRate = 48000
        val channels = 2
        val seconds = 22 // longer than 20s cap
        val frameCount = srcRate * seconds
        val interleaved = FloatArray(frameCount * channels)
        for (f in 0 until frameCount) {
            interleaved[f * 2] = 0.6f
            interleaved[f * 2 + 1] = 0.2f
        }

        val maxOut = WavAudioUtil.SAMPLE_RATE * 20
        val out = WavAudioUtil.downmixAndResampleTo24kMono(
            interleaved = interleaved,
            srcRate = srcRate,
            channels = channels,
            maxOutSamples = maxOut
        )

        assertEquals(maxOut, out.size)
        // Average of 0.6 and 0.2 = 0.4 -> ~13107
        assertTrue("Expected downmixed mono amplitude near 13107, got ${out[1000]}", out[1000] in 12500..13600)
    }
}
