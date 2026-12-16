package com.example.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class PlaybackPhase {
    IDLE,
    SYNTHESIZING_AND_PLAYING,
    PLAYING_CACHED,
    PAUSED,
    COMPLETED,
    ERROR
}

data class PlaybackUiState(
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val currentSentenceIndex: Int = 0,
    val totalSentences: Int = 0,
    val currentSentenceText: String = "",
    val activePackId: String? = null,
    val speed: Float = 1.0f,
    val sampleRate: Int = 16000,
    val voiceProfileId: Long? = null,
    val voiceProfileName: String? = null,
    val voiceProfileF0Hz: Float = 0f,
    val synthesizedWavFile: File? = null,
    val errorMessageTa: String? = null,
    val durationMs: Long = 0L
) {
    val progressFraction: Float
        get() = if (totalSentences <= 0) 0f else (currentSentenceIndex.toFloat() / totalSentences.toFloat()).coerceIn(0f, 1f)
}

object PlaybackStateHolder {
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    fun update(transform: (PlaybackUiState) -> PlaybackUiState) {
        _state.value = transform(_state.value)
    }

    fun resetError() {
        _state.value = _state.value.copy(errorMessageTa = null)
    }
}
