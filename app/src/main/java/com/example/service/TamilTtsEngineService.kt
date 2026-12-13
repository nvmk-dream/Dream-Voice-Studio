package com.example.service

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import com.example.DreamVoiceApplication
import com.example.tts.MemoryGuard
import com.example.tts.SherpaTtsEngine
import com.example.tts.TamilTextSplitter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TamilTtsEngineService : TextToSpeechService() {

    @Volatile
    private var stopRequested = false

    private val app: DreamVoiceApplication
        get() = application as DreamVoiceApplication

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val l = lang?.lowercase().orEmpty()
        if (l != "tam" && l != "ta") {
            return TextToSpeech.LANG_NOT_SUPPORTED
        }
        app.modelPackManager.refreshAllPacks()
        if (!app.modelPackManager.hasAnyInstalledPack()) {
            return TextToSpeech.LANG_MISSING_DATA
        }
        val c = country?.uppercase().orEmpty()
        return if (c == "IND" || c == "IN") {
            TextToSpeech.LANG_COUNTRY_AVAILABLE
        } else {
            TextToSpeech.LANG_AVAILABLE
        }
    }

    override fun onGetLanguage(): Array<String> = arrayOf("tam", "IND", "")

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        return onIsLanguageAvailable(lang, country, variant)
    }

    override fun onStop() {
        stopRequested = true
        app.ttsEngine.requestCancel()
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        stopRequested = false
        app.ttsEngine.resetCancel()

        val text = request.charSequenceText?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            callback.start(SherpaTtsEngine.OUTPUT_SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1)
            callback.done()
            return
        }

        app.modelPackManager.refreshAllPacks()
        val installedPacks = app.modelPackManager.getInstalledPacks()
        if (installedPacks.isEmpty()) {
            callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET)
            return
        }

        val preferredPackId = runBlocking { app.preferencesRepository.activePackId.first() }
        val packId = installedPacks.find { it.definition.id == preferredPackId }?.definition?.id
            ?: installedPacks.first().definition.id

        val sentences = TamilTextSplitter.splitIntoSentences(text)
        if (MemoryGuard.checkBeforeBatch(this, sentences.size).isFailure) {
            callback.error(TextToSpeech.ERROR_SYNTHESIS)
            return
        }

        val speechRate = ((request.speechRate / 100f).coerceIn(0.5f, 2.0f))

        callback.start(SherpaTtsEngine.OUTPUT_SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1)
        val maxChunkBytes = callback.maxBufferSize.coerceAtLeast(1024)

        runBlocking {
            for (sentence in sentences) {
                if (stopRequested) break
                val res = app.ttsEngine.synthesizeChunk(
                    packId = packId,
                    text = sentence,
                    speed = speechRate,
                    onPcmChunk = { pcm24k ->
                        if (stopRequested) return@synthesizeChunk
                        val bb = ByteBuffer.allocate(pcm24k.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                        for (s in pcm24k) bb.putShort(s)
                        val bytes = bb.array()
                        var offset = 0
                        while (offset < bytes.size && !stopRequested) {
                            val len = minOf(maxChunkBytes, bytes.size - offset)
                            callback.audioAvailable(bytes, offset, len)
                            offset += len
                        }
                    }
                )
                if (res.isFailure && !stopRequested) {
                    callback.error(TextToSpeech.ERROR_SYNTHESIS)
                    return@runBlocking
                }
            }
            callback.done()
        }
    }
}
