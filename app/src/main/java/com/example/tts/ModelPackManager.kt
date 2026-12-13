package com.example.tts

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

class ModelPackManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val modelsRootDir = File(context.filesDir, "models").apply { mkdirs() }
    private val customDefsFile = File(modelsRootDir, "custom_packs.json")
    private val activeJobs = mutableMapOf<String, Job>()

    private val _packs = MutableStateFlow<List<ModelPackUiItem>>(emptyList())
    val packs: StateFlow<List<ModelPackUiItem>> = _packs.asStateFlow()

    init {
        refreshAllPacks()
    }

    fun refreshAllPacks() {
        val defs = loadAllDefinitions()
        val existingStates = _packs.value.associateBy({ it.definition.id }, { it.state })
        _packs.value = defs.map { def ->
            val currentState = existingStates[def.id]
            val state = if (currentState is PackTransferState.Downloading ||
                currentState is PackTransferState.Verifying ||
                currentState is PackTransferState.Extracting
            ) {
                currentState
            } else {
                inspectDiskState(def)
            }
            ModelPackUiItem(def, state)
        }
    }

    fun getInstalledPacks(): List<ModelPackUiItem> {
        return _packs.value.filter { it.state is PackTransferState.Installed }
    }

    fun hasAnyInstalledPack(): Boolean = getInstalledPacks().isNotEmpty()

    fun getPackDir(packId: String): File = File(modelsRootDir, packId)

    fun startOrResumeDownload(packId: String) {
        if (activeJobs[packId]?.isActive == true) return
        val item = _packs.value.find { it.definition.id == packId } ?: return

        val job = scope.launch {
            try {
                if (!isNetworkAvailable()) {
                    updatePackState(
                        packId,
                        PackTransferState.Error(
                            messageTa = "இணைய இணைப்பு இல்லை. Wi-Fi அல்லது மொபைல் டேட்டாவைச் சரிபார்க்கவும்.",
                            canResume = hasPartialFiles(packId)
                        )
                    )
                    return@launch
                }

                val packDir = getPackDir(packId).apply { mkdirs() }
                when (val source = item.definition.source) {
                    is ModelPackSource.MultiFile -> downloadMultiFilePack(item.definition, source, packDir)
                    is ModelPackSource.ZipArchive -> downloadZipPack(item.definition, source, packDir)
                }
            } catch (ce: CancellationException) {
                val partialBytes = computePartialBytes(packId)
                updatePackState(packId, PackTransferState.Paused(partialBytes, item.definition.estimatedSizeMb * 1024L * 1024L))
                throw ce
            } catch (ste: SocketTimeoutException) {
                updatePackState(
                    packId,
                    PackTransferState.Error(
                        messageTa = "பதிவிறக்க நேரம் முடிந்தது (${ste.message ?: "Timeout"}). 'தொடரவும்' மூலம் மீண்டும் முயற்சிக்கவும்.",
                        canResume = hasPartialFiles(packId)
                    )
                )
            } catch (uhe: UnknownHostException) {
                updatePackState(
                    packId,
                    PackTransferState.Error(
                        messageTa = "சர்வரைத் தொடர்பு கொள்ள முடியவில்லை. இணைய இணைப்பைச் சரிபார்க்கவும்.",
                        canResume = hasPartialFiles(packId)
                    )
                )
            } catch (e: Exception) {
                updatePackState(
                    packId,
                    PackTransferState.Error(
                        messageTa = e.message ?: "தொகுப்பு பதிவிறக்கத்தில் பிழை ஏற்பட்டது.",
                        canResume = hasPartialFiles(packId)
                    )
                )
            } finally {
                activeJobs.remove(packId)
            }
        }
        activeJobs[packId] = job
    }

    fun pauseDownload(packId: String) {
        activeJobs[packId]?.cancel()
    }

    fun deletePack(packId: String) {
        activeJobs[packId]?.cancel()
        activeJobs.remove(packId)
        val dir = getPackDir(packId)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        val def = loadAllDefinitions().find { it.id == packId }
        if (def != null && !def.isBuiltIn) {
            val remaining = loadCustomDefinitions().filterNot { it.id == packId }
            saveCustomDefinitions(remaining)
        }
        refreshAllPacks()
    }

    fun redownloadPack(packId: String) {
        activeJobs[packId]?.cancel()
        activeJobs.remove(packId)
        val dir = getPackDir(packId)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        refreshAllPacks()
        startOrResumeDownload(packId)
    }

    fun addCustomZipPackAndDownload(
        titleTa: String,
        zipUrl: String,
        expectedSha256: String?
    ): Result<String> {
        val cleanUrl = zipUrl.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("சரியான HTTP/HTTPS ZIP இணைப்பை உள்ளிடவும்."))
        }
        val cleanSha = expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (cleanSha != null && !Regex("^[0-9a-f]{64}$").matches(cleanSha)) {
            return Result.failure(IllegalArgumentException("SHA-256 64 ஹெக்ஸ் எழுத்துகளாக இருக்க வேண்டும்."))
        }

        val packId = "custom-${System.currentTimeMillis()}"
        val customDef = ModelPackDefinition(
            id = packId,
            titleTa = titleTa.ifBlank { "தனிப்பயன் தமிழ் குரல்" },
            subtitleTa = cleanUrl,
            licenseName = "தனிப்பயன் தொகுப்பு",
            estimatedSizeMb = 140,
            source = ModelPackSource.ZipArchive(zipUrl = cleanUrl, expectedZipSha256 = cleanSha),
            isBuiltIn = false
        )
        val current = loadCustomDefinitions().toMutableList()
        current.add(customDef)
        saveCustomDefinitions(current)
        refreshAllPacks()
        startOrResumeDownload(packId)
        return Result.success(packId)
    }

    suspend fun importLocalZipPack(uri: Uri, titleTa: String): Result<String> = withContext(Dispatchers.IO) {
        val packId = "local-${System.currentTimeMillis()}"
        val packDir = getPackDir(packId).apply { mkdirs() }
        val zipFile = File(packDir, "imported.zip")
        try {
            val customDef = ModelPackDefinition(
                id = packId,
                titleTa = titleTa.ifBlank { "இறக்குமதி செய்யப்பட்ட குரல்" },
                subtitleTa = "உள்ளூர் ZIP தொகுப்பு",
                licenseName = "உள்ளூர் தொகுப்பு",
                estimatedSizeMb = 140,
                source = ModelPackSource.ZipArchive(zipUrl = "local://imported"),
                isBuiltIn = false
            )
            val customList = loadCustomDefinitions().toMutableList()
            customList.add(customDef)
            saveCustomDefinitions(customList)
            refreshAllPacks()

            updatePackState(packId, PackTransferState.Extracting)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(zipFile).use { output ->
                    input.copyTo(output)
                }
            } ?: throw IOException("தேர்ந்தெடுத்த ZIP கோப்பைத் திறக்க முடியவில்லை.")

            updatePackState(packId, PackTransferState.Verifying)
            val archiveSha = computeSha256(zipFile)
            extractAndValidateZip(zipFile, packDir)
            zipFile.delete()

            val manifest = finalizeManifest(customDef, packDir, archiveSha)
            updatePackState(packId, PackTransferState.Installed(manifest))
            Result.success(packId)
        } catch (e: Exception) {
            packDir.deleteRecursively()
            val remaining = loadCustomDefinitions().filterNot { it.id == packId }
            saveCustomDefinitions(remaining)
            refreshAllPacks()
            Result.failure(e)
        }
    }

    fun verifyPackIntegrity(packId: String): Result<InstalledPackManifest> {
        val dir = getPackDir(packId)
        val manifestFile = File(dir, "pack_manifest.json")
        if (!manifestFile.exists()) {
            return Result.failure(IllegalStateException("தொகுப்பு மேனிஃபெஸ்ட் இல்லை. மீண்டும் பதிவிறக்கவும்."))
        }
        return try {
            val manifest = json.decodeFromString<InstalledPackManifest>(manifestFile.readText())
            val modelFile = File(dir, "model.onnx")
            val tokensFile = File(dir, "tokens.txt")
            val configFile = File(dir, "config.json")
            if (!modelFile.exists() || !tokensFile.exists() || !configFile.exists()) {
                return Result.failure(IllegalStateException("தேவையான மாதிரி கோப்புகள் (model.onnx/tokens.txt/config.json) காணவில்லை."))
            }
            val actualModelSha = computeSha256(modelFile)
            val actualTokensSha = computeSha256(tokensFile)
            val actualConfigSha = computeSha256(configFile)
            if (actualModelSha != manifest.modelSha256 ||
                actualTokensSha != manifest.tokensSha256 ||
                actualConfigSha != manifest.configSha256
            ) {
                return Result.failure(IllegalStateException("SHA-256 சரிபார்ப்பு தோல்வியடைந்தது! கோப்பு சிதைந்துள்ளது."))
            }
            Result.success(manifest)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun downloadZipPack(
        def: ModelPackDefinition,
        source: ModelPackSource.ZipArchive,
        packDir: File
    ) {
        val zipPartFile = File(packDir, "pack.zip.part")
        val zipFinalFile = File(packDir, "pack.zip")

        downloadFileWithResume(
            url = source.zipUrl,
            partFile = zipPartFile,
            finalFile = zipFinalFile,
            labelTa = "ZIP தொகுப்பு",
            expectedSha256 = source.expectedZipSha256
        ) { downloaded, total ->
            updatePackState(def.id, PackTransferState.Downloading(downloaded, total, "pack.zip"))
        }

        updatePackState(def.id, PackTransferState.Verifying)
        val zipSha = computeSha256(zipFinalFile)
        if (source.expectedZipSha256 != null && !zipSha.equals(source.expectedZipSha256, ignoreCase = true)) {
            zipFinalFile.delete()
            throw SecurityException("ZIP SHA-256 பொருந்தவில்லை! எதிர்பார்த்தது: ${source.expectedZipSha256.take(12)}…, கிடைத்தது: ${zipSha.take(12)}…")
        }

        updatePackState(def.id, PackTransferState.Extracting)
        extractAndValidateZip(zipFinalFile, packDir)
        zipFinalFile.delete()

        val manifest = finalizeManifest(def, packDir, zipSha)
        updatePackState(def.id, PackTransferState.Installed(manifest))
    }

    private suspend fun downloadMultiFilePack(
        def: ModelPackDefinition,
        source: ModelPackSource.MultiFile,
        packDir: File
    ) {
        val modelPart = File(packDir, "model.onnx.part")
        val modelFinal = File(packDir, "model.onnx")
        val tokensPart = File(packDir, "tokens.txt.part")
        val tokensFinal = File(packDir, "tokens.txt")
        val configPart = File(packDir, "config.json.part")
        val configFinal = File(packDir, "config.json")

        val serverModelSha = if (!modelFinal.exists()) {
            downloadFileWithResume(
                url = source.modelUrl,
                partFile = modelPart,
                finalFile = modelFinal,
                labelTa = "model.onnx",
                expectedSha256 = source.expectedModelSha256
            ) { downloaded, total ->
                updatePackState(def.id, PackTransferState.Downloading(downloaded, total, "model.onnx"))
            }
        } else {
            source.expectedModelSha256
        }

        if (!tokensFinal.exists()) {
            downloadFileWithResume(
                url = source.tokensUrl,
                partFile = tokensPart,
                finalFile = tokensFinal,
                labelTa = "tokens.txt",
                expectedSha256 = null
            ) { downloaded, total ->
                updatePackState(def.id, PackTransferState.Downloading(downloaded, total, "tokens.txt"))
            }
        }

        if (!configFinal.exists()) {
            try {
                downloadFileWithResume(
                    url = source.configUrl,
                    partFile = configPart,
                    finalFile = configFinal,
                    labelTa = "config.json",
                    expectedSha256 = null
                ) { downloaded, total ->
                    updatePackState(def.id, PackTransferState.Downloading(downloaded, total, "config.json"))
                }
            } catch (e: HttpStatusException) {
                if (e.code == 404) {
                    configFinal.writeText(
                        """{"sample_rate": 16000, "model_type": "vits", "language": "tam"}"""
                    )
                } else {
                    throw e
                }
            }
        }

        updatePackState(def.id, PackTransferState.Verifying)
        val expectedSha = source.expectedModelSha256 ?: serverModelSha
        if (expectedSha != null && Regex("^[0-9a-fA-F]{64}$").matches(expectedSha)) {
            val actualSha = computeSha256(modelFinal)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                modelFinal.delete()
                throw SecurityException("model.onnx SHA-256 சரிபார்ப்பு தோல்வியடைந்தது!")
            }
        }

        if (modelFinal.length() < 1024L || tokensFinal.length() == 0L) {
            throw IOException("பதிவிறக்கிய மாதிரி கோப்புகள் முழுமையடையவில்லை.")
        }

        val manifest = finalizeManifest(def, packDir, expectedSha)
        updatePackState(def.id, PackTransferState.Installed(manifest))
    }

    private suspend fun downloadFileWithResume(
        url: String,
        partFile: File,
        finalFile: File,
        labelTa: String,
        expectedSha256: String?,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): String? {
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        val requestBuilder = Request.Builder().url(url)
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }

        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 416 && existingBytes > 0L) {
                // Range not satisfiable; file may already be complete or mismatched
                partFile.delete()
                existingBytes = 0L
                return downloadFileWithResume(url, partFile, finalFile, labelTa, expectedSha256, onProgress)
            }

            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, "$labelTa பதிவிறக்கப் பிழை (HTTP ${response.code})")
            }

            val isPartial = response.code == 206
            val append = isPartial && existingBytes > 0L
            if (!append && partFile.exists()) {
                partFile.delete()
                existingBytes = 0L
            }

            val body = response.body ?: throw IOException("$labelTa பதில் காலியாக உள்ளது.")
            val contentLen = body.contentLength()
            val totalBytes = if (contentLen > 0L) existingBytes + contentLen else -1L

            val linkedEtag = response.header("X-Linked-Etag")
                ?: response.header("ETag")
            val serverSha = linkedEtag
                ?.trim('"', ' ')
                ?.takeIf { Regex("^[0-9a-fA-F]{64}$").matches(it) }

            val buffer = ByteArray(64 * 1024)
            var downloaded = existingBytes
            onProgress(downloaded, totalBytes)

            body.byteStream().use { input ->
                FileOutputStream(partFile, append).use { output ->
                    while (coroutineContext.isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, totalBytes)
                    }
                }
            }

            if (!coroutineContext.isActive) {
                throw CancellationException("Download paused")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            return expectedSha256 ?: serverSha
        }
    }

    private fun extractAndValidateZip(zipFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath + File.separator
        var foundModel = false
        var foundTokens = false
        var foundConfig = false

        ZipInputStream(FileInputStream(zipFile).buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val fileName = File(entry.name).name
                    val targetName = when (fileName) {
                        "model.onnx", "tokens.txt", "config.json" -> fileName
                        else -> null
                    }
                    if (targetName != null) {
                        val outFile = File(targetDir, targetName)
                        if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                            throw SecurityException("பாதுகாப்பற்ற ZIP பாதை கண்டறியப்பட்டது: ${entry.name}")
                        }
                        FileOutputStream(outFile).use { fos ->
                            zis.copyTo(fos)
                        }
                        when (targetName) {
                            "model.onnx" -> foundModel = true
                            "tokens.txt" -> foundTokens = true
                            "config.json" -> foundConfig = true
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (!foundModel || !foundTokens) {
            throw IOException("ZIP தொகுப்பில் model.onnx மற்றும் tokens.txt கட்டாயம் இருக்க வேண்டும்.")
        }
        if (!foundConfig) {
            File(targetDir, "config.json").writeText(
                """{"sample_rate": 16000, "model_type": "vits", "language": "tam"}"""
            )
        }
    }

    private fun finalizeManifest(
        def: ModelPackDefinition,
        packDir: File,
        archiveSha: String?
    ): InstalledPackManifest {
        val modelFile = File(packDir, "model.onnx")
        val tokensFile = File(packDir, "tokens.txt")
        val configFile = File(packDir, "config.json")

        val sampleRate = parseSampleRateFromConfig(configFile)
        val manifest = InstalledPackManifest(
            packId = def.id,
            titleTa = def.titleTa,
            modelSha256 = computeSha256(modelFile),
            tokensSha256 = computeSha256(tokensFile),
            configSha256 = computeSha256(configFile),
            archiveSha256 = archiveSha,
            totalBytes = modelFile.length() + tokensFile.length() + configFile.length(),
            sampleRate = sampleRate,
            installedAt = System.currentTimeMillis()
        )
        File(packDir, "pack_manifest.json").writeText(json.encodeToString(manifest))
        return manifest
    }

    private fun parseSampleRateFromConfig(configFile: File): Int {
        return try {
            val text = configFile.readText()
            val match = Regex(""""(?:sampling_rate|sample_rate)"\s*:\s*(\d+)""").find(text)
            match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 16000
        } catch (_: Exception) {
            16000
        }
    }

    private fun inspectDiskState(def: ModelPackDefinition): PackTransferState {
        val dir = getPackDir(def.id)
        val manifestFile = File(dir, "pack_manifest.json")
        val modelFile = File(dir, "model.onnx")
        val tokensFile = File(dir, "tokens.txt")
        val configFile = File(dir, "config.json")

        if (manifestFile.exists() && modelFile.exists() && tokensFile.exists() && configFile.exists()) {
            return try {
                val manifest = json.decodeFromString<InstalledPackManifest>(manifestFile.readText())
                PackTransferState.Installed(manifest)
            } catch (_: Exception) {
                PackTransferState.NotInstalled
            }
        }
        val partial = computePartialBytes(def.id)
        return if (partial > 0L) {
            PackTransferState.Paused(partial, def.estimatedSizeMb * 1024L * 1024L)
        } else {
            PackTransferState.NotInstalled
        }
    }

    private fun hasPartialFiles(packId: String): Boolean = computePartialBytes(packId) > 0L

    private fun computePartialBytes(packId: String): Long {
        val dir = getPackDir(packId)
        if (!dir.exists()) return 0L
        return dir.listFiles()
            ?.filter { it.name.endsWith(".part") || it.name == "model.onnx" || it.name == "tokens.txt" }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private fun updatePackState(packId: String, newState: PackTransferState) {
        _packs.update { list ->
            list.map { item ->
                if (item.definition.id == packId) item.copy(state = newState) else item
            }
        }
    }

    private fun loadAllDefinitions(): List<ModelPackDefinition> {
        return BuiltInModelPacks.packs + loadCustomDefinitions()
    }

    private fun loadCustomDefinitions(): List<ModelPackDefinition> {
        if (!customDefsFile.exists()) return emptyList()
        return try {
            json.decodeFromString<List<ModelPackDefinition>>(customDefsFile.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveCustomDefinitions(defs: List<ModelPackDefinition>) {
        customDefsFile.writeText(json.encodeToString(defs))
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    class HttpStatusException(val code: Int, message: String) : IOException(message)
}
