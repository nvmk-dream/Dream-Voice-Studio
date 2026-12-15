package com.example.tts

import kotlinx.serialization.Serializable

@Serializable
sealed interface ModelPackSource {
    @Serializable
    data class MultiFile(
        val modelUrl: String,
        val tokensUrl: String,
        val configUrl: String,
        val expectedModelSha256: String? = null,
        val fallbackModelUrl: String? = null,
        val fallbackTokensUrl: String? = null,
        val fallbackConfigUrl: String? = null,
        val hfRepoIdForAutoDiscovery: String? = null
    ) : ModelPackSource

    @Serializable
    data class ZipArchive(
        val zipUrl: String,
        val expectedZipSha256: String? = null
    ) : ModelPackSource
}

@Serializable
data class ModelPackDefinition(
    val id: String,
    val titleTa: String,
    val subtitleTa: String,
    val licenseName: String,
    val estimatedSizeMb: Int,
    val source: ModelPackSource,
    val isBuiltIn: Boolean = true
)

@Serializable
data class InstalledPackManifest(
    val packId: String,
    val titleTa: String,
    val modelSha256: String,
    val tokensSha256: String,
    val configSha256: String,
    val archiveSha256: String? = null,
    val totalBytes: Long,
    val sampleRate: Int,
    val installedAt: Long,
    val lexicon: String = "",
    val dataDir: String = "",
    val noiseScale: Float = 0.667f,
    val noiseScaleW: Float = 0.8f,
    val lengthScale: Float = 1.0f,
    val modelType: String = "vits",
    val language: String = "ta",
    val numSpeakers: Int = 1,
    val baseF0Hz: Float = 165f,
    val supportsSpeakerEmbedding: Boolean = false
)

sealed interface PackTransferState {
    data object NotInstalled : PackTransferState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val currentFileLabel: String
    ) : PackTransferState
    data class Paused(
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : PackTransferState
    data object Verifying : PackTransferState
    data object Extracting : PackTransferState
    data class Installed(val manifest: InstalledPackManifest) : PackTransferState
    data class Error(
        val messageTa: String,
        val canResume: Boolean
    ) : PackTransferState
}

data class ModelPackUiItem(
    val definition: ModelPackDefinition,
    val state: PackTransferState
)

object BuiltInModelPacks {
    val packs: List<ModelPackDefinition> = listOf(
        ModelPackDefinition(
            id = "tamil-voice-1",
            titleTa = "தமிழ் குரல் 1 · MMS-Tam (Sherpa)",
            subtitleTa = "முதன்மை ஆஃப்லைன் தமிழ் VITS குரல் (HuggingFace)",
            licenseName = "CC-BY-NC 4.0 (Meta MMS-TTS)",
            estimatedSizeMb = 115,
            source = ModelPackSource.MultiFile(
                modelUrl = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/model.onnx",
                tokensUrl = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/tokens.txt",
                configUrl = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/config.json",
                fallbackModelUrl = "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main/tam/model.onnx",
                fallbackTokensUrl = "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main/tam/tokens.txt",
                fallbackConfigUrl = "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main/tam/config.json",
                hfRepoIdForAutoDiscovery = "sriram09764/itantra-tts-onnx"
            ),
            isBuiltIn = true
        ),
        ModelPackDefinition(
            id = "tamil-voice-2",
            titleTa = "தமிழ் குரல் 2 · MMS-Tam VITS",
            subtitleTa = "இரண்டாம் நிலை தமிழ் VITS குரல் தொகுப்பு",
            licenseName = "CC-BY-NC 4.0 (Meta MMS-TTS)",
            estimatedSizeMb = 115,
            source = ModelPackSource.MultiFile(
                modelUrl = "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main/tam/model.onnx",
                tokensUrl = "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main/tam/tokens.txt",
                configUrl = "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main/tam/config.json",
                fallbackModelUrl = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/model.onnx",
                fallbackTokensUrl = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/tokens.txt",
                fallbackConfigUrl = "https://huggingface.co/Symmetris-labs/tts-mms/resolve/main/tam/config.json"
            ),
            isBuiltIn = true
        )
    )
}
