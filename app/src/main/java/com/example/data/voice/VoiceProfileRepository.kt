package com.example.data.voice

import android.content.Context
import android.net.Uri
import com.example.audio.SpeakerEmbedder
import com.example.audio.WavAudioUtil
import com.example.data.db.VoiceProfile
import com.example.data.db.VoiceProfileDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
private data class ExportedVoiceMetadata(
    val name: String,
    val transcript: String,
    val lang: String,
    val createdAt: Long,
    val sid: Int = -1,
    val embedding: List<Float> = emptyList(),
    val f0Median: Float = 0f
)

class VoiceProfileRepository(
    private val context: Context,
    private val dao: VoiceProfileDao
) {
    private val voicesDir = File(context.filesDir, "voices").apply { mkdirs() }
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    val allProfiles: Flow<List<VoiceProfile>> = dao.getAllProfiles()

    suspend fun getById(id: Long): VoiceProfile? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    suspend fun saveRecordedProfile(
        name: String,
        transcript: String,
        pcm24k: ShortArray,
        lang: String = "ta",
        sid: Int = -1
    ): Result<VoiceProfile> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        val cleanTranscript = transcript.trim()
        if (cleanName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("குரல் சுயவிவரப் பெயர் கட்டாயம்."))
        }
        if (cleanTranscript.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("பேசப்படும் உரை (Transcript) கட்டாயம்."))
        }
        if (pcm24k.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("சேமிக்க ஆடியோ தரவு இல்லை."))
        }

        val speakerInfo = SpeakerEmbedder.extract(pcm24k, WavAudioUtil.SAMPLE_RATE)
        val wavFile = File(voicesDir, "voice_${UUID.randomUUID()}.wav")
        WavAudioUtil.writePcm16Wav(wavFile, pcm24k, WavAudioUtil.SAMPLE_RATE)

        val profile = VoiceProfile(
            name = cleanName,
            wavPath = wavFile.absolutePath,
            transcript = cleanTranscript,
            lang = lang,
            createdAt = System.currentTimeMillis(),
            sid = sid,
            embedding = speakerInfo.embedding,
            f0Median = speakerInfo.f0MedianHz,
            needsReimport = speakerInfo.embedding.isEmpty() || speakerInfo.f0MedianHz <= 0f
        )
        val id = dao.insert(profile)
        Result.success(profile.copy(id = id))
    }

    suspend fun reimportAudioForProfile(
        profileId: Long,
        pcm24k: ShortArray
    ): Result<VoiceProfile> = withContext(Dispatchers.IO) {
        val existing = dao.getById(profileId)
            ?: return@withContext Result.failure(IllegalArgumentException("குரல் சுயவிவரம் காணவில்லை."))
        if (pcm24k.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("சேமிக்க ஆடியோ தரவு இல்லை."))
        }

        val speakerInfo = SpeakerEmbedder.extract(pcm24k, WavAudioUtil.SAMPLE_RATE)
        val newWavFile = File(voicesDir, "voice_${UUID.randomUUID()}.wav")
        WavAudioUtil.writePcm16Wav(newWavFile, pcm24k, WavAudioUtil.SAMPLE_RATE)

        val oldFile = File(existing.wavPath)
        if (oldFile.exists() && oldFile.absolutePath != newWavFile.absolutePath) {
            oldFile.delete()
        }

        val needsReimport = speakerInfo.embedding.isEmpty() || speakerInfo.f0MedianHz <= 0f
        dao.updateAudioAndSpeakerInfo(
            id = existing.id,
            wavPath = newWavFile.absolutePath,
            sid = existing.sid,
            embedding = speakerInfo.embedding,
            f0Median = speakerInfo.f0MedianHz,
            needsReimport = needsReimport
        )
        Result.success(
            existing.copy(
                wavPath = newWavFile.absolutePath,
                embedding = speakerInfo.embedding,
                f0Median = speakerInfo.f0MedianHz,
                needsReimport = needsReimport
            )
        )
    }

    suspend fun renameProfile(id: Long, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("பெயர் காலியாக இருக்கக் கூடாது."))
        }
        dao.rename(id, clean)
        Result.success(Unit)
    }

    suspend fun deleteProfile(profile: VoiceProfile) = withContext(Dispatchers.IO) {
        dao.deleteById(profile.id)
        val file = File(profile.wavPath)
        if (file.exists()) {
            file.delete()
        }
    }

    suspend fun exportProfileZip(profile: VoiceProfile, destUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val wavFile = File(profile.wavPath)
            if (!wavFile.exists()) {
                return@withContext Result.failure(IOException("சேமித்த WAV கோப்பு காணவில்லை."))
            }
            val meta = ExportedVoiceMetadata(
                name = profile.name,
                transcript = profile.transcript,
                lang = profile.lang,
                createdAt = profile.createdAt,
                sid = profile.sid,
                embedding = profile.embedding.toList(),
                f0Median = profile.f0Median
            )
            val metaBytes = json.encodeToString(meta).toByteArray(Charsets.UTF_8)

            context.contentResolver.openOutputStream(destUri)?.use { os ->
                ZipOutputStream(os.buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("profile.json"))
                    zos.write(metaBytes)
                    zos.closeEntry()

                    zos.putNextEntry(ZipEntry("sample.wav"))
                    FileInputStream(wavFile).use { fis ->
                        fis.copyTo(zos)
                    }
                    zos.closeEntry()
                }
            } ?: return@withContext Result.failure(IOException("ஏற்றுமதி கோப்பை எழுத முடியவில்லை."))

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importProfileZip(sourceUri: Uri): Result<VoiceProfile> = withContext(Dispatchers.IO) {
        val tempWav = File(voicesDir, "import_tmp_${UUID.randomUUID()}.wav")
        try {
            var meta: ExportedVoiceMetadata? = null
            var hasWav = false

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                ZipInputStream(input.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            if (entry.size > 50L * 1024L * 1024L) {
                                throw IOException("ZIP கோப்பு அளவு மிகவும் பெரியது.")
                            }
                            when (File(entry.name).name) {
                                "profile.json" -> {
                                    val text = zis.readBytes().toString(Charsets.UTF_8)
                                    meta = json.decodeFromString<ExportedVoiceMetadata>(text)
                                }
                                "sample.wav" -> {
                                    FileOutputStream(tempWav).use { fos ->
                                        val buf = ByteArray(16 * 1024)
                                        var total = 0L
                                        while (true) {
                                            val n = zis.read(buf)
                                            if (n == -1) break
                                            total += n
                                            if (total > 50L * 1024L * 1024L) {
                                                throw IOException("WAV கோப்பு அளவு 50 MB-ஐ விட அதிகம்.")
                                            }
                                            fos.write(buf, 0, n)
                                        }
                                    }
                                    hasWav = true
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: return@withContext Result.failure(IOException("ZIP கோப்பைத் திறக்க முடியவில்லை."))

            val loadedMeta = meta
            if (loadedMeta == null || !hasWav || tempWav.length() < 44L) {
                tempWav.delete()
                return@withContext Result.failure(IOException("செல்லுபடியாகாத குரல் சுயவிவர ZIP கோப்பு."))
            }
            if (loadedMeta.transcript.isBlank()) {
                tempWav.delete()
                return@withContext Result.failure(IOException("ZIP சுயவிவரத்தில் உரை (transcript) இல்லை."))
            }

            val finalWav = File(voicesDir, "voice_${UUID.randomUUID()}.wav")
            if (!tempWav.renameTo(finalWav)) {
                tempWav.copyTo(finalWav, overwrite = true)
                tempWav.delete()
            }

            // Compute speaker embedding & F0 from sample.wav if missing in metadata
            val (embedding, f0Median) = if (loadedMeta.embedding.isNotEmpty() && loadedMeta.f0Median > 0f) {
                loadedMeta.embedding.toFloatArray() to loadedMeta.f0Median
            } else {
                val (sr, pcm) = WavAudioUtil.readWavAsPcm16(finalWav)
                val extracted = SpeakerEmbedder.extract(pcm, sr)
                extracted.embedding to extracted.f0MedianHz
            }

            val profile = VoiceProfile(
                name = loadedMeta.name.ifBlank { "இறக்குமதி குரல்" },
                wavPath = finalWav.absolutePath,
                transcript = loadedMeta.transcript,
                lang = loadedMeta.lang.ifBlank { "ta" },
                createdAt = loadedMeta.createdAt,
                sid = loadedMeta.sid,
                embedding = embedding,
                f0Median = f0Median,
                needsReimport = embedding.isEmpty() || f0Median <= 0f
            )
            val id = dao.insert(profile)
            Result.success(profile.copy(id = id))
        } catch (e: Exception) {
            tempWav.delete()
            Result.failure(e)
        }
    }
}
