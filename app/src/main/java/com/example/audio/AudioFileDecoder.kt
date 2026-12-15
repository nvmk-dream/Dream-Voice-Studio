package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.example.tts.StudioLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DecodedAudioSample(
    val suggestedName: String,
    val processedPcm: ShortArray,
    val durationMs: Long
)

class UnsupportedAudioCodecException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

class InvalidAudioFormatException(message: String) : IOException(message)

object AudioFileDecoder {
    private const val TAG = "AudioFileDecoder"
    const val MAX_DURATION_SECONDS = 20
    const val MAX_OUTPUT_SAMPLES = WavAudioUtil.SAMPLE_RATE * MAX_DURATION_SECONDS
    const val MIN_PROCESSED_MS = 1000L
    private const val MAX_DECODE_WINDOW_SECONDS = 60

    suspend fun decodeAudioUriTo24kMono(
        context: Context,
        uri: Uri
    ): Result<DecodedAudioSample> = withContext(Dispatchers.IO) {
        try {
            val displayName = queryDisplayName(context, uri)
            val suggestedName = displayName
                ?.substringBeforeLast('.')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "பதிவேற்றிய குரல்"

            val rawMono24k = decodeByContainer(context, uri, displayName)
            val sample = processTrimThenCap(suggestedName, rawMono24k)
            Result.success(sample)
        } catch (uce: UnsupportedAudioCodecException) {
            Result.failure(uce)
        } catch (iaf: InvalidAudioFormatException) {
            Result.failure(iaf)
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("ஆடியோ கோப்பு செயலாக்கப் பிழை: ${e.message ?: e::class.java.simpleName}", e)
            )
        }
    }

    /**
     * Defect #14 & #13 order:
     * 1) Trim leading/trailing silence FIRST
     * 2) Enforce 20s cap (MAX_OUTPUT_SAMPLES)
     * 3) Re-check minimum duration (MIN_PROCESSED_MS = 1000 ms)
     */
    internal fun processTrimThenCap(
        suggestedName: String,
        rawMono24k: ShortArray
    ): DecodedAudioSample {
        if (rawMono24k.isEmpty()) {
            throw InvalidAudioFormatException("தேர்ந்தெடுத்த ஆடியோ கோப்பில் ஒலித் தரவு இல்லை.")
        }

        // 1) Trim silence FIRST before applying the 20s duration cap
        val trimmed = WavAudioUtil.trimSilenceAndNormalize(rawMono24k, WavAudioUtil.SAMPLE_RATE)

        // 2) Enforce 20-second cap AFTER silence trimming
        val capped = if (trimmed.size > MAX_OUTPUT_SAMPLES) {
            trimmed.copyOfRange(0, MAX_OUTPUT_SAMPLES)
        } else {
            trimmed
        }

        // 3) Re-check minimum duration (1000 ms)
        val durationMs = (capped.size * 1000L) / WavAudioUtil.SAMPLE_RATE
        if (capped.isEmpty() || durationMs < MIN_PROCESSED_MS) {
            throw InvalidAudioFormatException(
                "தெளிவான குரல் கண்டறியப்படவில்லை (குறைந்தது $MIN_PROCESSED_MS ms / 1 வினாடி தெளிவான குரல் தேவை; கிடைத்தது: $durationMs ms)."
            )
        }

        return DecodedAudioSample(
            suggestedName = suggestedName,
            processedPcm = capped,
            durationMs = durationMs
        )
    }

    private enum class ContainerKind {
        WAV_RIFF,
        MEDIA_CODEC_CONTAINER
    }

    private fun sniffContainer(context: Context, uri: Uri, displayName: String?): ContainerKind {
        val header = ByteArray(12)
        val readCount = context.contentResolver.openInputStream(uri)?.use { input ->
            input.read(header)
        } ?: throw IOException("ஆடியோ கோப்பைத் திறக்க முடியவில்லை.")

        if (readCount >= 12) {
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            if (riff == "RIFF" && wave == "WAVE") {
                return ContainerKind.WAV_RIFF
            }
        }

        val ext = displayName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        if (ext == "wav" || mime == "audio/wav" || mime == "audio/x-wav" || mime == "audio/wave") {
            return ContainerKind.WAV_RIFF
        }
        return ContainerKind.MEDIA_CODEC_CONTAINER
    }

    private fun decodeByContainer(context: Context, uri: Uri, displayName: String?): ShortArray {
        return when (sniffContainer(context, uri, displayName)) {
            ContainerKind.WAV_RIFF -> {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IOException("WAV கோப்பைப் படிக்க முடியவில்லை.")
                try {
                    decodeWavBytesTo24kMono(bytes)
                } catch (iaf: InvalidAudioFormatException) {
                    // If compressed non-PCM WAV (e.g. ADPCM/AAC in RIFF), try MediaCodec fallback
                    decodeViaMediaCodec(context, uri, allowWavFallback = false) ?: throw iaf
                }
            }
            ContainerKind.MEDIA_CODEC_CONTAINER -> {
                decodeViaMediaCodec(context, uri, allowWavFallback = true)
                    ?: throw UnsupportedAudioCodecException("இந்தக் கோப்பு வடிவம் இந்தச் சாதனத்தில் ஆதரிக்கப்படவில்லை")
            }
        }
    }

    private fun decodeViaMediaCodec(
        context: Context,
        uri: Uri,
        allowWavFallback: Boolean
    ): ShortArray? {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("ஆடியோ கோப்பைத் திறக்க முடியவில்லை.")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            pfd.use { fd ->
                extractor.setDataSource(fd.fileDescriptor)
                var audioTrackIndex = -1
                var trackFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        trackFormat = fmt
                        break
                    }
                }
                if (audioTrackIndex < 0 || trackFormat == null) {
                    throw InvalidAudioFormatException("கோப்பில் ஆடியோ டிராக் (audio track) இல்லை.")
                }

                extractor.selectTrack(audioTrackIndex)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime == "audio/raw" || mime == "audio/wav" || mime == "audio/x-wav") {
                    if (allowWavFallback) {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        if (bytes != null) {
                            return decodeWavBytesTo24kMono(bytes)
                        }
                    }
                    return null
                }

                var sampleRate = trackFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
                var channels = trackFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
                validateRateAndChannels(sampleRate, channels)

                val codecName = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(trackFormat)
                codec = try {
                    if (codecName != null) {
                        MediaCodec.createByCodecName(codecName)
                    } else {
                        MediaCodec.createDecoderByType(mime)
                    }
                } catch (e: Exception) {
                    throw UnsupportedAudioCodecException(
                        "இந்தக் கோப்பு வடிவம் இந்தச் சாதனத்தில் ஆதரிக்கப்படவில்லை ($mime)",
                        e
                    )
                }

                val activeCodec = codec!!
                try {
                    activeCodec.configure(trackFormat, null, null, 0)
                    activeCodec.start()
                } catch (e: Exception) {
                    throw UnsupportedAudioCodecException(
                        "இந்தக் கோப்பு வடிவம் இந்தச் சாதனத்தில் ஆதரிக்கப்படவில்லை ($mime)",
                        e
                    )
                }

                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
                val bufferInfo = MediaCodec.BufferInfo()
                val collectedFloats = ArrayList<Float>(sampleRate * channels * 10)
                val maxInterleavedToCollect = MAX_DECODE_WINDOW_SECONDS.toLong() * sampleRate * channels

                var inputDone = false
                var outputDone = false

                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = activeCodec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = activeCodec.getInputBuffer(inIdx)
                            val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                            if (sampleSize < 0) {
                                activeCodec.queueInputBuffer(
                                    inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                activeCodec.queueInputBuffer(
                                    inIdx, 0, sampleSize, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = activeCodec.outputFormat
                            sampleRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            channels = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            validateRateAndChannels(sampleRate, channels)
                            pcmEncoding = outFmt.getIntegerOrDefault(
                                MediaFormat.KEY_PCM_ENCODING,
                                AudioFormat.ENCODING_PCM_16BIT
                            )
                        }
                        outIdx >= 0 -> {
                            val outBuf = activeCodec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                appendDecodedBytes(outBuf, pcmEncoding, collectedFloats)
                            }
                            activeCodec.releaseOutputBuffer(outIdx, false)

                            val maxNow = MAX_DECODE_WINDOW_SECONDS.toLong() * sampleRate * channels
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                                collectedFloats.size >= maxOf(maxInterleavedToCollect, maxNow)
                            ) {
                                outputDone = true
                            }
                        }
                    }
                }

                val interleaved = collectedFloats.toFloatArray()
                return WavAudioUtil.downmixAndResampleTo24kMono(
                    interleaved = interleaved,
                    srcRate = sampleRate,
                    channels = channels,
                    maxOutSamples = WavAudioUtil.SAMPLE_RATE * MAX_DECODE_WINDOW_SECONDS
                )
            }
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (e: Exception) {
                StudioLog.w(TAG, "MediaCodec release warning", e)
            }
            try {
                extractor.release()
            } catch (e: Exception) {
                StudioLog.w(TAG, "MediaExtractor release warning", e)
            }
        }
    }

    /**
     * Parses RIFF WAVE (16-bit PCM, 24-bit PCM, 32-bit IEEE float, 32-bit PCM int),
     * validates sampleRate (8000..96000) & channels (1..2), and guards every ByteBuffer read.
     */
    internal fun decodeWavBytesTo24kMono(bytes: ByteArray): ShortArray {
        if (bytes.size < 44) {
            throw InvalidAudioFormatException("செல்லுபடியாகாத WAV கோப்பு (தலைப்பு முழுமையடையவில்லை).")
        }
        val header = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        if (header != "RIFF" || wave != "WAVE") {
            throw InvalidAudioFormatException("செல்லுபடியாகாத RIFF/WAVE கோப்பு வடிவம்.")
        }

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var fmtOffset = -1
        var fmtSize = 0
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (chunkSize < 0) {
                throw InvalidAudioFormatException("சிதைந்த WAV chunk அளவு கண்டறியப்பட்டது.")
            }
            val chunkDataStart = pos + 8
            val available = (bytes.size - chunkDataStart).coerceAtLeast(0)
            val clampedSize = minOf(chunkSize, available)
            if (id == "fmt " && fmtOffset == -1) {
                fmtOffset = chunkDataStart
                fmtSize = clampedSize
            } else if (id == "data" && dataOffset == -1) {
                dataOffset = chunkDataStart
                dataSize = clampedSize
            }
            if (fmtOffset != -1 && dataOffset != -1) break
            val padded = chunkSize + (chunkSize and 1)
            val nextPos = chunkDataStart.toLong() + padded.toLong()
            if (nextPos > bytes.size) break
            pos = nextPos.toInt()
        }

        if (fmtOffset == -1 || fmtSize < 16) {
            throw InvalidAudioFormatException("WAV கோப்பில் 'fmt ' பகுதி இல்லை அல்லது முழுமையடையவில்லை.")
        }
        if (dataOffset == -1 || dataSize <= 0) {
            throw InvalidAudioFormatException("WAV கோப்பில் 'data' ஒலித் தரவு இல்லை.")
        }

        bb.position(fmtOffset)
        if (bb.remaining() < 16) {
            throw InvalidAudioFormatException("WAV 'fmt ' பகுதி படிக்க முடியாத நிலையில் உள்ளது.")
        }
        var audioFormat = bb.short.toInt() and 0xFFFF
        val channels = bb.short.toInt() and 0xFFFF
        val sampleRate = bb.int
        bb.int // byteRate
        bb.short // blockAlign
        val bitsPerSample = bb.short.toInt() and 0xFFFF

        // Handle WAVE_FORMAT_EXTENSIBLE (0xFFFE) -> SubFormat GUID first 2 bytes
        if (audioFormat == 0xFFFE && fmtSize >= 40) {
            bb.position(fmtOffset + 24)
            if (bb.remaining() >= 2) {
                audioFormat = bb.short.toInt() and 0xFFFF
            }
        }

        validateRateAndChannels(sampleRate, channels)

        if (audioFormat != 1 && audioFormat != 3) {
            throw UnsupportedAudioCodecException(
                "இந்த WAV குறியாக்க வடிவம் ஆதரிக்கப்படவில்லை (format=$audioFormat, ${bitsPerSample}-bit)."
            )
        }

        val bytesPerSample = when (bitsPerSample) {
            16 -> if (audioFormat == 1) 2 else 0
            24 -> if (audioFormat == 1) 3 else 0
            32 -> if (audioFormat == 3 || audioFormat == 1) 4 else 0
            else -> 0
        }
        if (bytesPerSample == 0) {
            throw UnsupportedAudioCodecException(
                "ஆதரிக்கப்படாத WAV பிட் ஆழம்: ${bitsPerSample}-bit (16-bit PCM, 24-bit PCM, 32-bit float மட்டும்)."
            )
        }

        val availableDataBytes = minOf(dataSize, bytes.size - dataOffset)
        val totalSamples = availableDataBytes / bytesPerSample
        val maxInterleaved = minOf(
            totalSamples,
            MAX_DECODE_WINDOW_SECONDS * sampleRate * channels
        )
        val alignedInterleaved = (maxInterleaved / channels) * channels
        val floats = FloatArray(alignedInterleaved)

        bb.position(dataOffset)
        var outCount = 0
        when {
            bitsPerSample == 16 && audioFormat == 1 -> {
                for (i in 0 until alignedInterleaved) {
                    if (bb.remaining() < 2) break
                    floats[outCount++] = (bb.short / 32768f).coerceIn(-1f, 1f)
                }
            }
            bitsPerSample == 24 && audioFormat == 1 -> {
                for (i in 0 until alignedInterleaved) {
                    if (bb.remaining() < 3) break
                    val b0 = bb.get().toInt() and 0xFF
                    val b1 = bb.get().toInt() and 0xFF
                    val b2 = bb.get().toInt() and 0xFF
                    var signed24 = b0 or (b1 shl 8) or (b2 shl 16)
                    if ((signed24 and 0x800000) != 0) {
                        signed24 = signed24 or -0x1000000
                    }
                    floats[outCount++] = (signed24 / 8388608f).coerceIn(-1f, 1f)
                }
            }
            bitsPerSample == 32 && audioFormat == 3 -> {
                for (i in 0 until alignedInterleaved) {
                    if (bb.remaining() < 4) break
                    val sample = bb.float
                    floats[outCount++] = if (sample.isFinite()) sample.coerceIn(-1f, 1f) else 0f
                }
            }
            bitsPerSample == 32 && audioFormat == 1 -> {
                for (i in 0 until alignedInterleaved) {
                    if (bb.remaining() < 4) break
                    floats[outCount++] = (bb.int / 2147483648f).coerceIn(-1f, 1f)
                }
            }
        }

        val trimmedFloats = if (outCount == floats.size) floats else floats.copyOf(outCount)
        return WavAudioUtil.downmixAndResampleTo24kMono(
            interleaved = trimmedFloats,
            srcRate = sampleRate,
            channels = channels,
            maxOutSamples = WavAudioUtil.SAMPLE_RATE * MAX_DECODE_WINDOW_SECONDS
        )
    }

    private fun validateRateAndChannels(sampleRate: Int, channels: Int) {
        if (sampleRate !in 8000..96000) {
            throw InvalidAudioFormatException(
                "ஆதரிக்கப்படாத மாதிரி விகிதம்: $sampleRate Hz (8000–96000 Hz மட்டும் ஆதரிக்கப்படும்)."
            )
        }
        if (channels !in 1..2) {
            throw InvalidAudioFormatException(
                "ஆதரிக்கப்படாத ஒலி சேனல்கள்: $channels (1 Mono அல்லது 2 Stereo மட்டும் ஆதரிக்கப்படும்)."
            )
        }
    }

    private fun appendDecodedBytes(
        buffer: ByteBuffer,
        pcmEncoding: Int,
        out: MutableList<Float>
    ) {
        val slice = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                while (slice.remaining() >= 4) {
                    val v = slice.float
                    out.add(if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f)
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                while (slice.hasRemaining()) {
                    val unsigned = slice.get().toInt() and 0xFF
                    out.add(((unsigned - 128) / 128f).coerceIn(-1f, 1f))
                }
            }
            else -> {
                while (slice.remaining() >= 2) {
                    out.add((slice.short / 32768f).coerceIn(-1f, 1f))
                }
            }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            StudioLog.w(TAG, "Unable to query display name for $uri", e)
            null
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int {
        return if (containsKey(key)) getInteger(key) else defaultValue
    }
}
