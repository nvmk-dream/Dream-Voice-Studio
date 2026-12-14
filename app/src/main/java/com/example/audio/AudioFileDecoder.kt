package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DecodedAudioSample(
    val suggestedName: String,
    val processedPcm: ShortArray,
    val durationMs: Long
)

object AudioFileDecoder {
    const val MAX_DURATION_SECONDS = 20
    const val MAX_OUTPUT_SAMPLES = WavAudioUtil.SAMPLE_RATE * MAX_DURATION_SECONDS
    private const val MIN_PROCESSED_MS = 500L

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

            val rawMono24k = decodeViaMediaCodec(context, uri)
                ?: decodeWavFallback(context, uri)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("ஆடியோ கோப்பைப் படிக்க முடியவில்லை. MP3, WAV, M4A, OGG அல்லது FLAC கோப்பைத் தேர்ந்தெடுக்கவும்.")
                )

            if (rawMono24k.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException("தேர்ந்தெடுத்த ஆடியோ கோப்பில் ஒலித் தரவு இல்லை.")
                )
            }

            val capped = if (rawMono24k.size > MAX_OUTPUT_SAMPLES) {
                rawMono24k.copyOfRange(0, MAX_OUTPUT_SAMPLES)
            } else {
                rawMono24k
            }

            val processed = WavAudioUtil.trimSilenceAndNormalize(capped, WavAudioUtil.SAMPLE_RATE)
            val finalPcm = if (processed.size > MAX_OUTPUT_SAMPLES) {
                processed.copyOfRange(0, MAX_OUTPUT_SAMPLES)
            } else {
                processed
            }
            val durationMs = (finalPcm.size * 1000L) / WavAudioUtil.SAMPLE_RATE
            if (finalPcm.isEmpty() || durationMs < MIN_PROCESSED_MS) {
                return@withContext Result.failure(
                    IllegalArgumentException("தெளிவான குரல் கண்டறியப்படவில்லை (குறைந்தது 1 வினாடி தெளிவான குரல் தேவை).")
                )
            }

            Result.success(
                DecodedAudioSample(
                    suggestedName = suggestedName,
                    processedPcm = finalPcm,
                    durationMs = durationMs
                )
            )
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("ஆடியோ கோப்பு செயலாக்கப் பிழை: ${e.message ?: "தெரியாத பிழை"}", e)
            )
        }
    }

    private fun decodeViaMediaCodec(context: Context, uri: Uri): ShortArray? {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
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
                if (audioTrackIndex < 0 || trackFormat == null) return null

                extractor.selectTrack(audioTrackIndex)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime == "audio/raw") {
                    // Raw PCM WAV: use direct WAV parser if applicable
                    return null
                }

                var sampleRate = trackFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
                var channels = trackFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(trackFormat, null, null, 0)
                    start()
                }

                val activeCodec = codec ?: return null
                val bufferInfo = MediaCodec.BufferInfo()
                val collectedFloats = ArrayList<Float>(sampleRate * channels * 10)
                val maxInterleavedToCollect = (MAX_DURATION_SECONDS + 2L) * sampleRate * channels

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

                            val maxNow = (MAX_DURATION_SECONDS + 1L) * sampleRate * channels
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 ||
                                collectedFloats.size >= maxOf(maxInterleavedToCollect, maxNow)
                            ) {
                                outputDone = true
                            }
                        }
                    }
                }

                val interleaved = collectedFloats.toFloatArray()
                WavAudioUtil.downmixAndResampleTo24kMono(
                    interleaved = interleaved,
                    srcRate = sampleRate,
                    channels = channels,
                    maxOutSamples = MAX_OUTPUT_SAMPLES
                )
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun decodeWavFallback(context: Context, uri: Uri): ShortArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size < 44) return null
                val header = String(bytes, 0, 4, Charsets.US_ASCII)
                val wave = String(bytes, 8, 4, Charsets.US_ASCII)
                if (header != "RIFF" || wave != "WAVE") return null

                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val channels = bb.getShort(22).toInt().coerceAtLeast(1)
                val sampleRate = bb.getInt(24).coerceAtLeast(8000)
                val bitsPerSample = bb.getShort(34).toInt()
                if (bitsPerSample != 16) return null

                var pos = 12
                var dataOffset = 44
                var dataSize = bytes.size - 44
                while (pos + 8 <= bytes.size) {
                    val id = String(bytes, pos, 4, Charsets.US_ASCII)
                    val sz = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (id == "data") {
                        dataOffset = pos + 8
                        dataSize = minOf(sz.coerceAtLeast(0), bytes.size - dataOffset)
                        break
                    }
                    if (sz < 0) break
                    pos += 8 + sz
                }

                val sampleCount = dataSize / 2
                val maxInterleaved = minOf(sampleCount, MAX_DURATION_SECONDS * sampleRate * channels)
                val floats = FloatArray(maxInterleaved)
                bb.position(dataOffset)
                for (i in 0 until maxInterleaved) {
                    floats[i] = bb.short / 32768f
                }
                WavAudioUtil.downmixAndResampleTo24kMono(
                    interleaved = floats,
                    srcRate = sampleRate,
                    channels = channels,
                    maxOutSamples = MAX_OUTPUT_SAMPLES
                )
            }
        } catch (_: Exception) {
            null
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
                    out.add(slice.float.coerceIn(-1f, 1f))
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
        } catch (_: Exception) {
            null
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int {
        return if (containsKey(key)) getInteger(key) else defaultValue
    }
}
