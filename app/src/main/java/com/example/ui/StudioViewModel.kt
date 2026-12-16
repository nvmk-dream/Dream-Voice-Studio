package com.example.ui

import android.app.Application
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.DreamVoiceApplication
import com.example.audio.AudioFileDecoder
import com.example.audio.DecodedAudioSample
import com.example.audio.RecordingState
import com.example.audio.VoiceSampleRecorder
import com.example.audio.WavAudioUtil
import com.example.data.db.VoiceProfile
import com.example.service.PlaybackStateHolder
import com.example.service.PlaybackUiState
import com.example.service.TtsPlaybackService
import com.example.tts.MemoryGuard
import com.example.tts.MemorySnapshot
import com.example.tts.ModelPackUiItem
import com.example.tts.PackTransferState
import com.example.tts.StudioLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

sealed interface AudioImportUiState {
    data object Idle : AudioImportUiState
    data object Decoding : AudioImportUiState
    data class ReadyForDetails(val sample: DecodedAudioSample) : AudioImportUiState
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DreamVoiceApplication
    private val packManager = app.modelPackManager
    private val prefs = app.preferencesRepository
    private val voiceRepo = app.voiceProfileRepository
    private val sampleRecorder = VoiceSampleRecorder()

    val packs: StateFlow<List<ModelPackUiItem>> = packManager.packs

    val installedPacks: StateFlow<List<ModelPackUiItem>> = packs
        .map { list -> list.filter { it.state is PackTransferState.Installed } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), packManager.getInstalledPacks())

    val hasInstalledPack: StateFlow<Boolean> = installedPacks
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), packManager.hasAnyInstalledPack())

    val activePackId: StateFlow<String?> = combine(
        prefs.activePackId,
        installedPacks
    ) { savedId, installed ->
        if (installed.any { it.definition.id == savedId }) {
            savedId
        } else {
            installed.firstOrNull()?.definition?.id
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val speed: StateFlow<Float> = prefs.lastSpeed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)

    val spokenStyle: StateFlow<Boolean> = prefs.spokenStyle
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val playbackState: StateFlow<PlaybackUiState> = PlaybackStateHolder.state

    val voiceProfiles: StateFlow<List<VoiceProfile>> = voiceRepo.allProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedProfileId: StateFlow<Long?> = combine(
        prefs.selectedProfileId,
        voiceProfiles
    ) { savedId, profiles ->
        when {
            savedId != null && profiles.any { it.id == savedId } -> savedId
            else -> profiles.firstOrNull { !it.needsReimport }?.id ?: profiles.firstOrNull()?.id
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val recordingState: StateFlow<RecordingState> = sampleRecorder.state

    private val _memorySnapshot = MutableStateFlow(MemoryGuard.snapshot(app))
    val memorySnapshot: StateFlow<MemorySnapshot> = _memorySnapshot.asStateFlow()

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    private val _previewingProfileId = MutableStateFlow<Long?>(null)
    val previewingProfileId: StateFlow<Long?> = _previewingProfileId.asStateFlow()

    private val _audioImportState = MutableStateFlow<AudioImportUiState>(AudioImportUiState.Idle)
    val audioImportState: StateFlow<AudioImportUiState> = _audioImportState.asStateFlow()

    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            app.ttsEngine.memoryPressureEvents.collect { msg ->
                _uiMessage.value = msg
            }
        }
    }

    fun clearMessage() {
        _uiMessage.value = null
    }

    fun showMessage(msg: String) {
        _uiMessage.value = msg
    }

    fun refreshMemorySnapshot() {
        _memorySnapshot.value = MemoryGuard.snapshot(app)
    }

    fun releaseTtsEngine() {
        viewModelScope.launch {
            app.ttsEngine.releaseEngine()
            refreshMemorySnapshot()
            _uiMessage.value = "TTS இயந்திர நினைவகம் விடுவிக்கப்பட்டது."
        }
    }

    // --- Model Pack actions ---
    fun startOrResumeDownload(packId: String) {
        packManager.startOrResumeDownload(packId)
    }

    fun pauseDownload(packId: String) {
        packManager.pauseDownload(packId)
    }

    fun deletePack(packId: String) {
        viewModelScope.launch {
            if (activePackId.value == packId) {
                app.ttsEngine.releaseEngine()
            }
            packManager.deletePack(packId)
            refreshMemorySnapshot()
            _uiMessage.value = "மாதிரி தொகுப்பு நீக்கப்பட்டது."
        }
    }

    fun redownloadPack(packId: String) {
        viewModelScope.launch {
            app.ttsEngine.releaseEngine()
            packManager.redownloadPack(packId)
        }
    }

    fun addCustomZipPack(titleTa: String, url: String, sha256: String?) {
        val res = packManager.addCustomZipPackAndDownload(titleTa, url, sha256)
        res.onFailure {
            _uiMessage.value = it.message ?: "தனிப்பயன் தொகுப்பைச் சேர்க்க முடியவில்லை."
        }
    }

    fun importLocalPackZip(uri: Uri, titleTa: String) {
        viewModelScope.launch {
            val res = packManager.importLocalZipPack(uri, titleTa)
            res.onSuccess {
                _uiMessage.value = "ZIP தொகுப்பு சரிபார்க்கப்பட்டு நிறுவப்பட்டது."
            }.onFailure {
                _uiMessage.value = it.message ?: "ZIP தொகுப்பு இறக்குமதி தோல்வி."
            }
        }
    }

    fun selectActivePack(packId: String) {
        viewModelScope.launch {
            prefs.setActivePackId(packId)
        }
    }

    fun selectVoiceProfile(profileId: Long?) {
        viewModelScope.launch {
            prefs.setSelectedProfileId(profileId)
        }
    }

    fun updateSpeed(newSpeed: Float) {
        viewModelScope.launch {
            prefs.setLastSpeed(newSpeed)
        }
    }

    fun updateSpokenStyle(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setSpokenStyle(enabled)
        }
    }

    // --- TTS Generation & Playback ---
    fun generateAndPlay(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            _uiMessage.value = "முதலில் தமிழ் உரையை உள்ளிடவும்."
            return
        }
        val packId = activePackId.value
        if (packId == null) {
            _uiMessage.value = "நிறுவப்பட்ட குரல் தொகுப்பு எதுவும் இல்லை."
            return
        }
        val selectedId = selectedProfileId.value
        val selectedProfile = voiceProfiles.value.find { it.id == selectedId }
        if (selectedProfile?.needsReimport == true) {
            _uiMessage.value = "இந்தக் குரலை மீண்டும் பதிவேற்றுங்கள் ('${selectedProfile.name}')."
            return
        }
        PlaybackStateHolder.resetError()
        TtsPlaybackService.startSynthesis(app, clean, packId, speed.value, selectedId, spokenStyle.value)
        refreshMemorySnapshot()
    }

    fun playOrResume() {
        TtsPlaybackService.sendAction(app, TtsPlaybackService.ACTION_PLAY)
    }

    fun pausePlayback() {
        TtsPlaybackService.sendAction(app, TtsPlaybackService.ACTION_PAUSE)
    }

    fun stopOrCancelPlayback() {
        TtsPlaybackService.sendAction(app, TtsPlaybackService.ACTION_STOP)
        refreshMemorySnapshot()
    }

    fun saveGeneratedWavToUri(destUri: Uri) {
        val wavFile = playbackState.value.synthesizedWavFile
        if (wavFile == null || !wavFile.exists()) {
            _uiMessage.value = "சேமிக்க உருவாக்கப்பட்ட WAV கோப்பு இல்லை."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                app.contentResolver.openOutputStream(destUri)?.use { out ->
                    FileInputStream(wavFile).use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("கோப்பை எழுத முடியவில்லை")
                _uiMessage.value = "WAV கோப்பு வெற்றிகரமாகச் சேமிக்கப்பட்டது."
            } catch (e: Exception) {
                _uiMessage.value = "சேமிப்பதில் பிழை: ${e.message ?: "தெரியாத பிழை"}"
            }
        }
    }

    fun buildShareIntent(): Intent? {
        val wavFile = playbackState.value.synthesizedWavFile
        if (wavFile == null || !wavFile.exists()) {
            _uiMessage.value = "பகிர உருவாக்கப்பட்ட WAV கோப்பு இல்லை."
            return null
        }
        val uri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            wavFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "தமிழ் குரல் ஒலிப்பதிவு")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    // --- Voice Sample Recording & Profiles ---
    fun startSampleRecording() {
        stopProfilePreview()
        sampleRecorder.startRecording()
    }

    fun stopSampleRecording() {
        sampleRecorder.stopAndProcess()
    }

    fun resetSampleRecording() {
        sampleRecorder.reset()
    }

    fun saveVoiceProfile(name: String, transcript: String, onSaved: () -> Unit) {
        val ready = recordingState.value as? RecordingState.Ready
        if (ready == null) {
            _uiMessage.value = "முதலில் 3–10 வினாடிகள் குரலைப் பதிவு செய்யவும்."
            return
        }
        viewModelScope.launch {
            val res = voiceRepo.saveRecordedProfile(
                name = name,
                transcript = transcript,
                pcm24k = ready.processedPcm,
                lang = "ta"
            )
            res.onSuccess { saved ->
                sampleRecorder.reset()
                prefs.setSelectedProfileId(saved.id)
                _uiMessage.value = "'${saved.name}' குரல் சுயவிவரம் சேமிக்கப்பட்டது."
                onSaved()
            }.onFailure {
                _uiMessage.value = it.message ?: "குரல் சுயவிவரத்தைச் சேமிக்க முடியவில்லை."
            }
        }
    }

    fun renameProfile(id: Long, newName: String) {
        viewModelScope.launch {
            voiceRepo.renameProfile(id, newName).onSuccess {
                _uiMessage.value = "பெயர் மாற்றப்பட்டது."
            }.onFailure {
                _uiMessage.value = it.message ?: "பெயர் மாற்றத் தோல்வி."
            }
        }
    }

    fun deleteProfile(profile: VoiceProfile) {
        viewModelScope.launch {
            if (_previewingProfileId.value == profile.id) {
                stopProfilePreview()
            }
            voiceRepo.deleteProfile(profile)
            if (selectedProfileId.value == profile.id) {
                prefs.setSelectedProfileId(null)
            }
            _uiMessage.value = "குரல் சுயவிவரம் நீக்கப்பட்டது."
        }
    }

    fun exportProfileZip(profile: VoiceProfile, destUri: Uri) {
        viewModelScope.launch {
            voiceRepo.exportProfileZip(profile, destUri).onSuccess {
                _uiMessage.value = "ZIP கோப்பு ஏற்றுமதி செய்யப்பட்டது."
            }.onFailure {
                _uiMessage.value = it.message ?: "ZIP ஏற்றுமதி தோல்வி."
            }
        }
    }

    fun importProfileZip(sourceUri: Uri) {
        viewModelScope.launch {
            voiceRepo.importProfileZip(sourceUri).onSuccess {
                prefs.setSelectedProfileId(it.id)
                _uiMessage.value = "'${it.name}' சுயவிவரம் இறக்குமதி செய்யப்பட்டது."
            }.onFailure {
                _uiMessage.value = it.message ?: "ZIP இறக்குமதி தோல்வி."
            }
        }
    }

    fun reimportAudioForProfile(profileId: Long, sourceUri: Uri) {
        viewModelScope.launch {
            _audioImportState.value = AudioImportUiState.Decoding
            val decoded = AudioFileDecoder.decodeAudioUriTo24kMono(app, sourceUri)
            decoded.onSuccess { sample ->
                voiceRepo.reimportAudioForProfile(profileId, sample.processedPcm).onSuccess { updated ->
                    _audioImportState.value = AudioImportUiState.Idle
                    prefs.setSelectedProfileId(updated.id)
                    _uiMessage.value = "'${updated.name}' மீண்டும் பதிவேற்றப்பட்டு சுருதி கணக்கிடப்பட்டது (${updated.f0Median.toInt()} Hz)."
                }.onFailure { err ->
                    _audioImportState.value = AudioImportUiState.Idle
                    _uiMessage.value = err.message ?: "சுயவிவரத்தைப் புதுப்பிக்க முடியவில்லை."
                }
            }.onFailure { err ->
                _audioImportState.value = AudioImportUiState.Idle
                _uiMessage.value = err.message ?: "ஆடியோ கோப்பைப் படிக்க முடியவில்லை."
            }
        }
    }

    fun importAudioForProfileDialog(sourceUri: Uri) {
        viewModelScope.launch {
            _audioImportState.value = AudioImportUiState.Decoding
            val result = AudioFileDecoder.decodeAudioUriTo24kMono(app, sourceUri)
            result.onSuccess { sample ->
                _audioImportState.value = AudioImportUiState.ReadyForDetails(sample)
            }.onFailure { err ->
                _audioImportState.value = AudioImportUiState.Idle
                _uiMessage.value = err.message ?: "ஆடியோ கோப்பைப் படிக்க முடியவில்லை."
            }
        }
    }

    fun confirmSaveImportedAudio(name: String, transcript: String) {
        val ready = _audioImportState.value as? AudioImportUiState.ReadyForDetails ?: return
        val cleanName = name.trim()
        val cleanTranscript = transcript.trim()
        if (cleanName.isEmpty()) {
            _uiMessage.value = "சுயவிவரப் பெயர் கட்டாயம்."
            return
        }
        viewModelScope.launch {
            val res = voiceRepo.saveRecordedProfile(
                name = cleanName,
                transcript = cleanTranscript,
                pcm24k = ready.sample.processedPcm,
                lang = "ta"
            )
            res.onSuccess { saved ->
                _audioImportState.value = AudioImportUiState.Idle
                prefs.setSelectedProfileId(saved.id)
                _uiMessage.value = "'${saved.name}' குரல் சுயவிவரம் சேமிக்கப்பட்டது (${saved.f0Median.toInt()} Hz)."
            }.onFailure { err ->
                _uiMessage.value = err.message ?: "குரல் சுயவிவரத்தைச் சேமிக்க முடியவில்லை."
            }
        }
    }

    fun dismissAudioImportDialog() {
        _audioImportState.value = AudioImportUiState.Idle
    }

    fun importAudioIntoRecorder(sourceUri: Uri, onSuggestedName: (String) -> Unit) {
        stopProfilePreview()
        viewModelScope.launch {
            sampleRecorder.setProcessing()
            val result = AudioFileDecoder.decodeAudioUriTo24kMono(app, sourceUri)
            result.onSuccess { sample ->
                sampleRecorder.setImportedAudio(sample.processedPcm, sample.durationMs)
                onSuggestedName(sample.suggestedName)
                _uiMessage.value = "ஆடியோ கோப்பு 24 kHz WAV-ஆக தயாராக உள்ளது."
            }.onFailure { err ->
                val msg = err.message ?: "ஆடியோ கோப்பைப் படிக்க முடியவில்லை."
                sampleRecorder.setError(msg)
            }
        }
    }

    fun togglePreviewProfile(profile: VoiceProfile) {
        if (_previewingProfileId.value == profile.id) {
            stopProfilePreview()
            return
        }
        stopProfilePreview()
        previewJob = viewModelScope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            try {
                val file = File(profile.wavPath)
                if (!file.exists()) {
                    _uiMessage.value = "WAV கோப்பு காணவில்லை."
                    return@launch
                }
                _previewingProfileId.value = profile.id
                val (sampleRate, pcm) = WavAudioUtil.readWavAsPcm16(file)
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                track.play()
                val bb = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (s in pcm) bb.putShort(s)
                val bytes = bb.array()
                var offset = 0
                while (offset < bytes.size && isActive) {
                    val len = minOf(4096, bytes.size - offset)
                    val written = track.write(bytes, offset, len)
                    if (written <= 0) break
                    offset += written
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiMessage.value = "ஒலி இயக்கப் பிழை: ${e.message ?: "தெரியாத பிழை"}"
                }
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (e: Exception) {
                    StudioLog.w("StudioViewModel", "Preview AudioTrack release warning", e)
                }
                _previewingProfileId.value = null
            }
        }
    }

    fun stopProfilePreview() {
        previewJob?.cancel()
        previewJob = null
        _previewingProfileId.value = null
    }

    override fun onCleared() {
        super.onCleared()
        sampleRecorder.reset()
        stopProfilePreview()
    }
}
