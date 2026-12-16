package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.audio.SpeakerEmbedder
import com.example.audio.WavAudioUtil
import com.example.data.db.AppDatabase
import com.example.data.db.VoiceProfile
import com.example.data.voice.VoiceProfileRepository
import com.example.tts.InstalledPackManifest
import com.example.tts.ModelPackManager
import com.example.tts.SherpaTtsEngine
import com.example.tts.TtsBackend
import com.example.ui.AudioImportUiState
import com.example.ui.screens.VoicesScreen
import com.example.ui.theme.DreamVoiceTheme
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h1000dp")
class VoicePipelineAcceptanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var packManager: ModelPackManager
    private lateinit var voiceRepo: VoiceProfileRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        packManager = ModelPackManager(context, OkHttpClient())
        voiceRepo = VoiceProfileRepository(context, db.voiceProfileDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun createSyntheticPack(
        packId: String,
        titleTa: String = "சோதனை தமிழ் குரல்",
        includeLexicon: Boolean = true,
        supportsEmbedding: Boolean = true,
        numSpeakers: Int = 10,
        nativeRate: Int = 22050,
        baseF0Hz: Float = 165f
    ): File {
        val dir = packManager.getPackDir(packId).apply {
            deleteRecursively()
            mkdirs()
        }
        val model = File(dir, "model.onnx").apply { writeText("dummy-onnx-model-$packId") }
        val tokens = File(dir, "tokens.txt").apply { writeText("அ 0\nஆ 1\n") }
        val config = File(dir, "config.json").apply {
            writeText("""{"sample_rate":$nativeRate,"language":"ta","num_speakers":$numSpeakers}""")
        }
        val lexiconFile = if (includeLexicon) {
            File(dir, "lexicon.txt").apply { writeText("வணக்கம் v a n a k k a m\n") }
        } else {
            null
        }
        val manifest = InstalledPackManifest(
            packId = packId,
            titleTa = titleTa,
            modelSha256 = sha256(model),
            tokensSha256 = sha256(tokens),
            configSha256 = sha256(config),
            totalBytes = model.length() + tokens.length() + config.length(),
            sampleRate = nativeRate,
            installedAt = System.currentTimeMillis(),
            lexicon = lexiconFile?.name.orEmpty(),
            dataDir = "",
            noiseScale = 0.55f,
            noiseScaleW = 0.75f,
            lengthScale = 1.0f,
            modelType = if (supportsEmbedding) "zipvoice" else "vits",
            language = "ta",
            numSpeakers = numSpeakers,
            baseF0Hz = baseF0Hz,
            supportsSpeakerEmbedding = supportsEmbedding
        )
        File(dir, "pack_manifest.json").writeText(
            kotlinx.serialization.json.Json.encodeToString(InstalledPackManifest.serializer(), manifest)
        )
        return dir
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(file.readBytes())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private class FakeTtsBackend(
        val config: OfflineTtsConfig,
        private val nativeRate: Int = 22050,
        private val speakers: Int = 10,
        private val baseF0Hz: Float = 165f
    ) : TtsBackend {
        var released = false
        val capturedSids = mutableListOf<Int>()
        val capturedEmbeddings = mutableListOf<String>()

        override fun sampleRate(): Int = nativeRate
        override fun numSpeakers(): Int = speakers

        private fun synthesizeTone(speed: Float): FloatArray {
            val durSec = (config.model.vits.lengthScale / speed).coerceIn(0.4f, 2.5f)
            val len = (nativeRate * durSec).toInt()
            return FloatArray(len) { i ->
                (0.5 * sin(2.0 * Math.PI * baseF0Hz * i / nativeRate) +
                    0.2 * sin(2.0 * Math.PI * (baseF0Hz * 2.0) * i / nativeRate)).toFloat()
            }
        }

        override fun generateWithCallback(
            text: String,
            sid: Int,
            speed: Float,
            callback: (FloatArray) -> Int
        ): GeneratedAudio {
            capturedSids.add(sid)
            val samples = synthesizeTone(speed)
            callback(samples)
            return GeneratedAudio(FloatArray(0), nativeRate)
        }

        override fun generateWithConfig(
            text: String,
            config: GenerationConfig,
            callback: (FloatArray) -> Int
        ): GeneratedAudio {
            capturedSids.add(config.sid)
            capturedEmbeddings.add(config.extra["speaker_embedding"].orEmpty())
            val samples = synthesizeTone(config.speed)
            callback(samples)
            return GeneratedAudio(FloatArray(0), nativeRate)
        }

        override fun release() {
            released = true
        }
    }

    @Test
    fun tenTamilPitchSamples_matchSourceF0Within15PercentAndReuseSessionAcrossSixSentences() = runBlocking {
        val packId = "pack-multispeaker-ta"
        createSyntheticPack(
            packId = packId,
            includeLexicon = true,
            supportsEmbedding = true,
            numSpeakers = 10,
            nativeRate = 22050,
            baseF0Hz = 165f
        )

        val createdBackends = mutableListOf<FakeTtsBackend>()
        val engine = SherpaTtsEngine(context, packManager) { cfg ->
            FakeTtsBackend(cfg, nativeRate = 22050, speakers = 10, baseF0Hz = 165f).also {
                createdBackends.add(it)
            }
        }

        val sourceF0s = listOf(110f, 125f, 140f, 155f, 165f, 180f, 195f, 210f, 225f, 245f)
        val profiles = sourceF0s.mapIndexed { idx, f0 ->
            val sr = WavAudioUtil.SAMPLE_RATE
            val pcm = ShortArray(sr * 2) { i ->
                val sig = 0.6 * sin(2.0 * Math.PI * f0 * i / sr) +
                    0.25 * sin(2.0 * Math.PI * (f0 * 2.0) * i / sr)
                (sig * 22000.0).toInt().toShort()
            }
            val saved = voiceRepo.saveRecordedProfile(
                name = "குரல் ${idx + 1}",
                transcript = "வணக்கம் தமிழ்நாடு",
                pcm24k = pcm,
                lang = "ta"
            ).getOrThrow()
            assertFalse(saved.needsReimport)
            assertEquals(SpeakerEmbedder.EMBEDDING_DIM, saved.embedding.size)
            assertTrue("Stored F0 should be near $f0, got ${saved.f0Median}", abs(saved.f0Median - f0) < 3f)
            saved
        }

        val report = StringBuilder()
        profiles.forEachIndexed { idx, profile ->
            var outputPcm = ShortArray(0)
            val res = engine.synthesizeChunk(
                packId = packId,
                text = "வணக்கம்! இது சோதனை வாக்கியம்.",
                speed = 1.0f,
                voiceProfile = profile,
                onPcmChunk = { chunk -> outputPcm = chunk }
            )
            assertTrue("Synthesis failed for ${profile.name}: ${res.exceptionOrNull()}", res.isSuccess)
            assertTrue("Expected non-empty output PCM", outputPcm.isNotEmpty())

            val measuredOutF0 = SpeakerEmbedder.estimateMedianF0Hz(outputPcm, 22050)
            val errPct = abs(measuredOutF0 - profile.f0Median) / profile.f0Median * 100f
            report.append("Sample#${idx + 1} sourceF0=${profile.f0Median}Hz -> outF0=${measuredOutF0}Hz (diff=${"%.2f".format(errPct)}%); ")
            assertTrue(
                "Measured output F0 ($measuredOutF0 Hz) exceeded ±15% of source (${profile.f0Median} Hz)",
                errPct <= 15.0f
            )
        }
        println("ACCEPTANCE_10_VOICES_F0_REPORT: $report")

        // Verify per-profile embedding & speaker sid flowed into the backend (not hardcoded 0)
        val allCapturedEmbeddings = createdBackends.flatMap { it.capturedEmbeddings }
        assertTrue(allCapturedEmbeddings.all { it.isNotEmpty() })
        assertTrue(createdBackends.flatMap { it.capturedSids }.toSet().size > 1)

        // Part 3: 6-sentence text must NOT reload OfflineTts for sentences 2..6
        engine.releaseEngine()
        val loadsBefore = engine.sessionLoadCount
        val sixSentences = listOf(
            "வணக்கம்!",
            "இன்று காலை வானிலை நன்றாக உள்ளது.",
            "இது ஆஃப்லைன் தமிழ் பேச்சு உருவாக்கி.",
            "இரண்டாவது வாக்கியத்தில் மாதிரி மீண்டும் ஏற்றப்படாது.",
            "நினைவகப் பயன்பாடு கட்டுக்குள் உள்ளது.",
            "நன்றி!"
        )
        val fixedProfile = profiles[4] // 165 Hz
        sixSentences.forEach { sentence ->
            val chunkRes = engine.synthesizeChunk(
                packId = packId,
                text = sentence,
                speed = 1.0f,
                voiceProfile = fixedProfile,
                onPcmChunk = {}
            )
            assertTrue(chunkRes.isSuccess)
        }
        assertEquals(
            "Model must be loaded exactly ONCE across all 6 sentences",
            loadsBefore + 1,
            engine.sessionLoadCount
        )
        org.robolectric.shadows.ShadowLog.getLogsForTag("SherpaTtsEngine").forEach { entry ->
            println("SESSION_LOG: ${entry.msg}")
        }
        val lastBackend = createdBackends.last()
        assertFalse(lastBackend.released)
        engine.releaseEngine()
        assertTrue("Session must be released on completion", lastBackend.released)
    }

    @Test
    fun missingTamilLexiconFailsLoudlyNamingPack_and_onTrimMemoryEmitsUiEvent() = runBlocking {
        // 1) Character-level VITS pack (e.g. MMS-Tam) WITHOUT lexicon.txt must succeed
        val mmsCharPackId = "pack-mms-vits-no-lexicon"
        createSyntheticPack(
            packId = mmsCharPackId,
            titleTa = "தமிழ் குரல் MMS",
            includeLexicon = false,
            supportsEmbedding = false
        )
        val engine = SherpaTtsEngine(context, packManager) { cfg -> FakeTtsBackend(cfg) }
        val charRes = engine.synthesizeChunk(packId = mmsCharPackId, text = "வணக்கம்", speed = 1.0f, onPcmChunk = {})
        assertTrue("Character-level VITS without lexicon should succeed: ${charRes.exceptionOrNull()}", charRes.isSuccess)

        // 2) Voice profile with blank transcript must save cleanly (transcript is optional)
        val sr = WavAudioUtil.SAMPLE_RATE
        val samplePcm = ShortArray(sr * 2) { i ->
            (0.5 * sin(2.0 * Math.PI * 195.0 * i / sr) * 20000.0).toInt().toShort()
        }
        val optionalTranscriptSave = voiceRepo.saveRecordedProfile(
            name = "உரை இல்லா குரல்",
            transcript = "",
            pcm24k = samplePcm,
            lang = "ta"
        )
        assertTrue("Blank transcript profile should save: ${optionalTranscriptSave.exceptionOrNull()}", optionalTranscriptSave.isSuccess)
        assertEquals("", optionalTranscriptSave.getOrThrow().transcript)

        // 3) Pack requiring lexicon (zipvoice) with missing lexicon.txt still fails loudly
        val packId = "pack-missing-lexicon"
        createSyntheticPack(packId = packId, titleTa = "குறைபாடு தொகுப்பு", includeLexicon = false, supportsEmbedding = true)

        val res = engine.synthesizeChunk(packId = packId, text = "வணக்கம்", speed = 1.0f, onPcmChunk = {})
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected pack name in error, got: $msg", msg.contains("குறைபாடு தொகுப்பு"))
        assertTrue("Expected lexicon error in Tamil, got: $msg", msg.contains("lexicon"))

        // Now test onTrimMemory when mutex is busy (simulated long synthesis)
        val goodPackId = "pack-valid-lexicon"
        createSyntheticPack(goodPackId, titleTa = "சரியான தொகுப்பு", includeLexicon = true, supportsEmbedding = false)
        val enteredSynthesis = java.util.concurrent.CountDownLatch(1)
        val blockingEngine = SherpaTtsEngine(context, packManager) { cfg ->
            object : TtsBackend {
                override fun sampleRate(): Int = 22050
                override fun numSpeakers(): Int = 2
                override fun generateWithCallback(text: String, sid: Int, speed: Float, callback: (FloatArray) -> Int): GeneratedAudio {
                    enteredSynthesis.countDown()
                    Thread.sleep(300)
                    return GeneratedAudio(FloatArray(0), 22050)
                }
                override fun generateWithConfig(text: String, config: GenerationConfig, callback: (FloatArray) -> Int): GeneratedAudio =
                    GeneratedAudio(FloatArray(0), 22050)
                override fun release() {}
            }
        }

        val receivedEvent = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            blockingEngine.memoryPressureEvents.first()
        }
        val job = launch(kotlinx.coroutines.Dispatchers.Default) {
            blockingEngine.synthesizeChunk(goodPackId, "சோதனை", 1.0f) {}
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            assertTrue("Synthesis did not enter backend in time", enteredSynthesis.await(5, java.util.concurrent.TimeUnit.SECONDS))
        }
        blockingEngine.onTrimMemory()
        val eventMsg = kotlinx.coroutines.withTimeout(5_000L) { receivedEvent.await() }
        assertTrue("Expected நினைவக அழுத்தம் UI event, got: $eventMsg", eventMsg.contains("நினைவக அழுத்தம்"))
        job.join()
    }

    @Test
    fun roomMigration1To2_marksExistingProfilesAsNeedsReimport() {
        val dbName = "migration_test_${System.currentTimeMillis()}.db"
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS VoiceProfile (" +
                                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "name TEXT NOT NULL, " +
                                "wavPath TEXT NOT NULL, " +
                                "transcript TEXT NOT NULL, " +
                                "lang TEXT NOT NULL, " +
                                "createdAt INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO VoiceProfile (name, wavPath, transcript, lang, createdAt) " +
                                "VALUES ('பழைய குரல்', '/tmp/old.wav', 'வணக்கம்', 'ta', 1000)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val v1Db = helper.writableDatabase
        v1Db.close()

        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            val profiles = runBlocking { migrated.voiceProfileDao().getAllProfiles().first() }
            assertEquals(1, profiles.size)
            assertTrue("Migrated v1 row must set needsReimport=true", profiles[0].needsReimport)
            assertEquals(-1, profiles[0].sid)
            assertEquals(0f, profiles[0].f0Median, 0.01f)
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun voicesScreen_showsPitchHzAndReimportBanner() {
        val p1 = VoiceProfile(
            id = 1L,
            name = "குரல் 210",
            wavPath = "/tmp/a.wav",
            transcript = "வணக்கம்",
            f0Median = 210f,
            needsReimport = false
        )
        val p2 = VoiceProfile(
            id = 2L,
            name = "பழைய குரல்",
            wavPath = "/tmp/b.wav",
            transcript = "நன்றி",
            f0Median = 0f,
            needsReimport = true
        )

        composeRule.setContent {
            DreamVoiceTheme(darkTheme = true, dynamicColor = false) {
                VoicesScreen(
                    profiles = listOf(p1, p2),
                    selectedProfileId = 1L,
                    previewingProfileId = null,
                    audioImportState = AudioImportUiState.Idle,
                    onRecordNewClick = {},
                    onSelectProfile = {},
                    onTogglePreview = {},
                    onRenameProfile = { _, _ -> },
                    onDeleteProfile = {},
                    onExportZip = { _, _ -> },
                    onImportZip = {},
                    onImportAudioFile = {},
                    onReimportProfileAudio = { _, _ -> },
                    onConfirmSaveImportedAudio = { _, _ -> },
                    onDismissAudioImport = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("சராசரி சுருதி: 210 Hz").assertIsDisplayed()
        composeRule.onNodeWithTag("voices_list").performScrollToIndex(2)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reimport_banner_2", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("இந்தக் குரலை மீண்டும் பதிவேற்றுங்கள்", useUnmergedTree = true).assertIsDisplayed()
    }
}
