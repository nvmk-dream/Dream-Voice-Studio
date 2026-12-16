package com.example

import com.example.audio.AudioFileDecoder
import com.example.audio.InvalidAudioFormatException
import com.example.audio.ShortArrayBuilder
import com.example.audio.SpeakerEmbedder
import com.example.audio.UnsupportedAudioCodecException
import com.example.audio.WavAudioUtil
import com.example.tts.TamilTextNormalizer
import com.example.tts.TamilTextSplitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
    fun tamilTextNormalizer_expandsNumbersSymbolsEnglishAndSpokenTamil() {
        val input = "வணக்கம்! இப்போது 8 மணிக்கு ₹500 உடன் AI App நன்றாக உள்ளது, 50% தள்ளுபடி."
        val spoken = TamilTextNormalizer.normalizeForTts(input, spokenStyle = true)
        assertTrue("Digit 8 must expand to Tamil word, got: $spoken", spoken.contains("எட்டு"))
        assertTrue("Currency must expand, got: $spoken", spoken.contains("ஐநூறு ரூபாய்"))
        assertTrue("Percent must expand, got: $spoken", spoken.contains("ஐம்பது சதவீதம்"))
        assertTrue("English AI/App must transliterate, got: $spoken", spoken.contains("ஏ ஐ") && spoken.contains("ஆப்"))
        assertTrue("Colloquial replacement expected (நன்றாக->நல்லா, உள்ளது->இருக்கு), got: $spoken", spoken.contains("நல்லா") && spoken.contains("இருக்கு"))
        assertTrue("Punctuation unsupported by MMS-Tam must be cleaned, got: $spoken", !spoken.contains('8') && !spoken.contains('₹') && !spoken.contains('%'))

        val formal = TamilTextNormalizer.normalizeForTts("இன்று மிகவும் நன்றாக உள்ளது", spokenStyle = false)
        assertTrue("Formal mode preserves written words, got: $formal", formal.contains("மிகவும்") && formal.contains("நன்றாக") && formal.contains("உள்ளது"))
        assertEquals("சிறீ", TamilTextNormalizer.normalizeForTts("ஸ்ரீ", spokenStyle = true))
    }

    @Test
    fun splitIntoSegments_assignsNaturalPausesAndNormalizesText() {
        val segments = TamilTextSplitter.splitIntoSegments("வணக்கம்! இன்று நேரம் 8:30, நன்றாக உள்ளது.", spokenStyle = true)
        assertEquals(3, segments.size)
        assertEquals(310L, segments[0].pauseAfterMs)
        assertEquals(130L, segments[1].pauseAfterMs)
        assertEquals(250L, segments[2].pauseAfterMs)
        assertTrue(segments[1].text.contains("எட்டு"))
        assertTrue(segments[2].text.contains("நல்லா"))
    }

    @Test
    fun applySpectralToneMatch_preservesLengthAndF0WithinTolerance() {
        val sr = 22050
        val f0 = 175.0
        val pcm = ShortArray(sr) { i ->
            val sig = 0.55 * sin(2.0 * Math.PI * f0 * i / sr) +
                0.25 * sin(2.0 * Math.PI * (f0 * 2.0) * i / sr) +
                0.1 * sin(2.0 * Math.PI * (f0 * 3.0) * i / sr)
            (sig * 18000.0).toInt().toShort()
        }
        val emb = FloatArray(SpeakerEmbedder.EMBEDDING_DIM)
        emb[60] = 0.35f // low band
        emb[62] = 0.08f // high band

        val matched = WavAudioUtil.applySpectralToneMatch(pcm, sr, pitchRatio = 1.2f, voiceEmbedding = emb)
        assertEquals(pcm.size, matched.size)
        val outF0 = SpeakerEmbedder.estimateMedianF0Hz(matched, sr)
        assertTrue("Expected F0 preserved near $f0 Hz, got $outF0 Hz", abs(outF0 - f0.toFloat()) < 5f)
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
    fun downmixAndResampleTo24kMono_windowedSincDownmixesResamplesAndSuppressesAliasing() {
        val srcRate = 48000
        val channels = 2
        val seconds = 22
        val frameCount = srcRate * seconds
        val interleaved = FloatArray(frameCount * channels)
        for (f in 0 until frameCount) {
            // 400 Hz signal + 18 kHz ultrasonic alias tone (above 24k Nyquist = 12 kHz)
            val base = sin(2.0 * Math.PI * 400.0 * f / srcRate).toFloat() * 0.5f
            val alias = sin(2.0 * Math.PI * 18000.0 * f / srcRate).toFloat() * 0.4f
            interleaved[f * 2] = base + alias
            interleaved[f * 2 + 1] = base + alias
        }

        val maxOut = WavAudioUtil.SAMPLE_RATE * 20
        val out = WavAudioUtil.downmixAndResampleTo24kMono(
            interleaved = interleaved,
            srcRate = srcRate,
            channels = channels,
            maxOutSamples = maxOut
        )

        assertEquals(maxOut, out.size)
        // Verify 18 kHz aliasing tone was attenuated by windowed-sinc lowpass (peak should stay near 0.5 * 32767)
        var peak = 0
        for (i in 2000 until 4000) {
            peak = maxOf(peak, abs(out[i].toInt()))
        }
        assertTrue("Expected lowpassed peak near ~16384 (not ~29490), got $peak", peak in 14000..18500)
    }

    @Test
    fun audioFileDecoder_supports24BitAnd32BitFloatAnd96kHzWavAndRejectsInvalidFormats() {
        // 1) 24-bit PCM stereo 48 kHz WAV
        val wav24 = buildWavBytes(sampleRate = 48000, channels = 2, bitsPerSample = 24, audioFormat = 1, durationSec = 1.5, freqHz = 200.0)
        val decoded24 = AudioFileDecoder.decodeWavBytesTo24kMono(wav24)
        assertTrue("Expected 24-bit 48kHz stereo WAV decoded", decoded24.size in 34000..37000)
        val f0_24 = SpeakerEmbedder.estimateMedianF0Hz(decoded24, 24000)
        assertTrue("Expected ~200 Hz F0 from 24-bit WAV, got $f0_24", abs(f0_24 - 200f) < 5f)

        // 2) 32-bit float mono 96 kHz WAV
        val wav32f = buildWavBytes(sampleRate = 96000, channels = 1, bitsPerSample = 32, audioFormat = 3, durationSec = 1.5, freqHz = 180.0)
        val decoded32f = AudioFileDecoder.decodeWavBytesTo24kMono(wav32f)
        assertTrue("Expected 32-bit float 96kHz WAV decoded", decoded32f.size in 34000..37000)
        val f0_32 = SpeakerEmbedder.estimateMedianF0Hz(decoded32f, 24000)
        assertTrue("Expected ~180 Hz F0 from 96kHz 32-bit float WAV, got $f0_32", abs(f0_32 - 180f) < 5f)

        // 3) Unsupported 8-bit WAV -> explicit UnsupportedAudioCodecException
        val wav8 = buildWavBytes(sampleRate = 16000, channels = 1, bitsPerSample = 8, audioFormat = 1, durationSec = 1.2, freqHz = 150.0)
        try {
            AudioFileDecoder.decodeWavBytesTo24kMono(wav8)
            fail("Expected UnsupportedAudioCodecException for 8-bit WAV")
        } catch (e: UnsupportedAudioCodecException) {
            assertTrue(e.message!!.contains("8-bit"))
        }

        // 4) Out-of-range sampleRate (192000 Hz) and channels (4)
        val wav192k = buildWavBytes(sampleRate = 192000, channels = 1, bitsPerSample = 16, audioFormat = 1, durationSec = 0.2, freqHz = 150.0)
        try {
            AudioFileDecoder.decodeWavBytesTo24kMono(wav192k)
            fail("Expected InvalidAudioFormatException for 192kHz")
        } catch (e: InvalidAudioFormatException) {
            assertTrue(e.message!!.contains("192000"))
        }

        val wav4ch = buildWavBytes(sampleRate = 24000, channels = 4, bitsPerSample = 16, audioFormat = 1, durationSec = 0.2, freqHz = 150.0)
        try {
            AudioFileDecoder.decodeWavBytesTo24kMono(wav4ch)
            fail("Expected InvalidAudioFormatException for 4 channels")
        } catch (e: InvalidAudioFormatException) {
            assertTrue(e.message!!.contains("4"))
        }
    }

    @Test
    fun audioFileDecoder_trimsLeadingSilenceBefore20sCapAndRejects400ms() {
        val sr = WavAudioUtil.SAMPLE_RATE
        // 22 seconds total: 3s leading silence + 19s speech -> after trimming silence first, all 19s speech is kept
        val total22s = ShortArray(sr * 22)
        for (i in (sr * 3) until (sr * 22)) {
            total22s[i] = (sin(2.0 * Math.PI * 190.0 * i / sr) * 12000.0).toInt().toShort()
        }
        val res22 = AudioFileDecoder.processTrimThenCap("test_22s", total22s)
        assertTrue("Expected > 18s speech preserved after leading silence trim, got ${res22.durationMs}ms", res22.durationMs in 18500L..20000L)

        // 24s continuous speech -> capped at exactly 20s
        val speech24s = ShortArray(sr * 24) { i ->
            (sin(2.0 * Math.PI * 190.0 * i / sr) * 12000.0).toInt().toShort()
        }
        val res24 = AudioFileDecoder.processTrimThenCap("test_24s", speech24s)
        assertEquals(AudioFileDecoder.MAX_OUTPUT_SAMPLES, res24.processedPcm.size)
        assertEquals(20_000L, res24.durationMs)

        // 400 ms speech -> rejected with 1000 ms / 1 second Tamil error
        val short400ms = ShortArray((sr * 0.4).toInt()) { i ->
            (sin(2.0 * Math.PI * 190.0 * i / sr) * 12000.0).toInt().toShort()
        }
        try {
            AudioFileDecoder.processTrimThenCap("short_400ms", short400ms)
            fail("Expected InvalidAudioFormatException for 400ms sample")
        } catch (e: InvalidAudioFormatException) {
            assertTrue("Expected 1000 ms in error message, got: ${e.message}", e.message!!.contains("1000 ms"))
        }
    }

    @Test
    fun shortArrayBuilder_doublesCapacityAndMatchesAppendedData() {
        val builder = ShortArrayBuilder(initialCapacity = 256)
        val chunk = ShortArray(300) { it.toShort() }
        builder.append(chunk)
        builder.append(chunk)
        val result = builder.toShortArray()
        assertEquals(600, result.size)
        assertEquals(299.toShort(), result[299])
        assertEquals(0.toShort(), result[300])
    }

    private fun buildWavBytes(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        audioFormat: Int,
        durationSec: Double,
        freqHz: Double
    ): ByteArray {
        val frames = (sampleRate * durationSec).toInt()
        val bytesPerSample = bitsPerSample / 8
        val dataSize = frames * channels * bytesPerSample
        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(audioFormat.toShort())
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * bytesPerSample)
        header.putShort((channels * bytesPerSample).toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())

        val sampleBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val valFloat = (sin(2.0 * Math.PI * freqHz * f / sampleRate) * 0.7).toFloat()
            for (c in 0 until channels) {
                when {
                    bitsPerSample == 8 -> sampleBuf.put(((valFloat * 127f) + 128f).toInt().toByte())
                    bitsPerSample == 16 -> sampleBuf.putShort((valFloat * 32767f).toInt().toShort())
                    bitsPerSample == 24 -> {
                        val int24 = (valFloat * 8388607f).toInt()
                        sampleBuf.put((int24 and 0xFF).toByte())
                        sampleBuf.put(((int24 shr 8) and 0xFF).toByte())
                        sampleBuf.put(((int24 shr 16) and 0xFF).toByte())
                    }
                    bitsPerSample == 32 && audioFormat == 3 -> sampleBuf.putFloat(valFloat)
                    bitsPerSample == 32 && audioFormat == 1 -> sampleBuf.putInt((valFloat * 2147483647.0).toInt())
                }
            }
        }
        out.write(sampleBuf.array())
        return out.toByteArray()
    }
}
