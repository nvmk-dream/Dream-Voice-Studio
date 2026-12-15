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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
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

    private data class CachedIntegrity(
        val mtimeKey: String,
        val manifest: InstalledPackManifest
    )

    private val modelsRootDir = File(context.filesDir, "models").apply { mkdirs() }
    private val customDefsFile = File(modelsRootDir, "custom_packs.json")
    private val activeJobs = mutableMapOf<String, Job>()
    private val integrityCache = ConcurrentHashMap<String, CachedIntegrity>()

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
        integrityCache.remove(packId)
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
        integrityCache.remove(packId)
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
        if (cleanSha != null && !SHA256_REGEX.matches(cleanSha)) {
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
            integrityCache.remove(packId)
            updatePackState(packId, PackTransferState.Installed(manifest))
            Result.success(packId)
        } catch (e: Exception) {
            integrityCache.remove(packId)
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
            integrityCache.remove(packId)
            return Result.failure(IllegalStateException("தொகுப்பு மேனிஃபெஸ்ட் இல்லை. மீண்டும் பதிவிறக்கவும்."))
        }
        return try {
            val modelFile = File(dir, "model.onnx")
            val tokensFile = File(dir, "tokens.txt")
            val configFile = File(dir, "config.json")
            if (!modelFile.exists() || !tokensFile.exists() || !configFile.exists()) {
                integrityCache.remove(packId)
                return Result.failure(IllegalStateException("தேவையான மாதிரி கோப்புகள் (model.onnx/tokens.txt/config.json) காணவில்லை."))
            }
            val mtimeKey = buildMtimeKey(packId, manifestFile, modelFile, tokensFile, configFile)
            val cached = integrityCache[packId]
            if (cached != null && cached.mtimeKey == mtimeKey) {
                return Result.success(cached.manifest)
            }

            val manifest = json.decodeFromString<InstalledPackManifest>(manifestFile.readText())
            val actualModelSha = computeSha256(modelFile)
            val actualTokensSha = computeSha256(tokensFile)
            val actualConfigSha = computeSha256(configFile)
            if (actualModelSha != manifest.modelSha256 ||
                actualTokensSha != manifest.tokensSha256 ||
                actualConfigSha != manifest.configSha256
            ) {
                integrityCache.remove(packId)
                return Result.failure(IllegalStateException("SHA-256 சரிபார்ப்பு தோல்வியடைந்தது! கோப்பு சிதைந்துள்ளது."))
            }
            integrityCache[packId] = CachedIntegrity(mtimeKey, manifest)
            StudioLog.d(TAG, "Pack integrity verified & cached: pack=$packId key=$mtimeKey")
            Result.success(manifest)
        } catch (e: Exception) {
            integrityCache.remove(packId)
            Result.failure(e)
        }
    }

    private fun buildMtimeKey(
        packId: String,
        manifestFile: File,
        modelFile: File,
        tokensFile: File,
        configFile: File
    ): String {
        return "$packId:${manifestFile.lastModified()}:${modelFile.lastModified()}:${tokensFile.lastModified()}:${configFile.lastModified()}"
    }

    private suspend fun downloadZipPack(
        def: ModelPackDefinition,
        source: ModelPackSource.ZipArchive,
        packDir: File
    ) {
        val zipPartFile = File(packDir, "pack.zip.part")
        val zipFinalFile = File(packDir, "pack.zip")

        val resolvedSha = source.expectedZipSha256 ?: fetchHuggingFaceLfsSha256(source.zipUrl)

        downloadFileWithResume(
            url = source.zipUrl,
            partFile = zipPartFile,
            finalFile = zipFinalFile,
            labelTa = "ZIP தொகுப்பு",
            expectedSha256 = resolvedSha
        ) { downloaded, total ->
            updatePackState(def.id, PackTransferState.Downloading(downloaded, total, "pack.zip"))
        }

        updatePackState(def.id, PackTransferState.Verifying)
        val zipSha = computeSha256(zipFinalFile)
        if (resolvedSha != null && !zipSha.equals(resolvedSha, ignoreCase = true)) {
            zipFinalFile.delete()
            throw SecurityException("ZIP SHA-256 பொருந்தவில்லை! எதிர்பார்த்தது: ${resolvedSha.take(12)}…, கிடைத்தது: ${zipSha.take(12)}…")
        }

        updatePackState(def.id, PackTransferState.Extracting)
        extractAndValidateZip(zipFinalFile, packDir)
        zipFinalFile.delete()

        val manifest = finalizeManifest(def, packDir, zipSha)
        integrityCache.remove(def.id)
        updatePackState(def.id, PackTransferState.Installed(manifest))
    }

    internal data class ResolvedMultiFileUrls(
        val modelUrl: String,
        val tokensUrl: String,
        val configUrl: String
    )

    private suspend fun downloadMultiFilePack(
        def: ModelPackDefinition,
        source: ModelPackSource.MultiFile,
        packDir: File
    ) {
        val candidates = buildMultiFileCandidates(source)
        var lastError: Exception? = null

        for ((index, candidate) in candidates.withIndex()) {
            try {
                downloadSingleMultiFileCandidate(
                    def = def,
                    candidate = candidate,
                    pinnedModelSha = source.expectedModelSha256,
                    packDir = packDir
                )
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: HttpStatusException) {
                lastError = e
                // If 404 and we have another fallback candidate, clear partial files from failed source and try next
                if (e.code == 404 && index < candidates.lastIndex) {
                    clearModelArtifacts(packDir)
                    continue
                }
                throw e
            }
        }
        if (lastError != null) throw lastError
    }

    private fun buildMultiFileCandidates(source: ModelPackSource.MultiFile): List<ResolvedMultiFileUrls> {
        val list = mutableListOf<ResolvedMultiFileUrls>()
        val discovered = source.hfRepoIdForAutoDiscovery?.let { discoverTamilFolderUrls(it) }
        if (discovered != null) {
            list.add(discovered)
        }
        list.add(
            ResolvedMultiFileUrls(
                modelUrl = source.modelUrl,
                tokensUrl = source.tokensUrl,
                configUrl = source.configUrl
            )
        )
        if (source.fallbackModelUrl != null && source.fallbackTokensUrl != null) {
            list.add(
                ResolvedMultiFileUrls(
                    modelUrl = source.fallbackModelUrl,
                    tokensUrl = source.fallbackTokensUrl,
                    configUrl = source.fallbackConfigUrl ?: source.configUrl
                )
            )
        }
        return list.distinct()
    }

    private suspend fun downloadSingleMultiFileCandidate(
        def: ModelPackDefinition,
        candidate: ResolvedMultiFileUrls,
        pinnedModelSha: String?,
        packDir: File
    ) {
        val modelPart = File(packDir, "model.onnx.part")
        val modelFinal = File(packDir, "model.onnx")
        val tokensPart = File(packDir, "tokens.txt.part")
        val tokensFinal = File(packDir, "tokens.txt")
        val configPart = File(packDir, "config.json.part")
        val configFinal = File(packDir, "config.json")
        val sourceMarkerFile = File(packDir, "source_url.txt")
        val expectedShaCacheFile = File(packDir, "expected_model.sha256")

        // If switching fallback URLs, discard incompatible partial files from old URL
        val prevUrl = sourceMarkerFile.takeIf { it.exists() }?.readText()?.trim()
        if (prevUrl != null && prevUrl != candidate.modelUrl) {
            clearModelArtifacts(packDir)
        }
        sourceMarkerFile.writeText(candidate.modelUrl)

        val lfsExpectedSha = pinnedModelSha
            ?: fetchHuggingFaceLfsSha256(candidate.modelUrl)
            ?: expectedShaCacheFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { SHA256_REGEX.matches(it) }

        if (lfsExpectedSha != null) {
            expectedShaCacheFile.writeText(lfsExpectedSha)
        }

        val headerSha = if (!modelFinal.exists()) {
            downloadFileWithResume(
                url = candidate.modelUrl,
                partFile = modelPart,
                finalFile = modelFinal,
                labelTa = "model.onnx",
                expectedSha256 = lfsExpectedSha
            ) { downloaded, total ->
                updatePackState(def.id, PackTransferState.Downloading(downloaded, total, "model.onnx"))
            }
        } else {
            lfsExpectedSha
        }

        if (!tokensFinal.exists()) {
            downloadFileWithResume(
                url = candidate.tokensUrl,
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
                    url = candidate.configUrl,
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
        val expectedSha = lfsExpectedSha ?: headerSha
        if (expectedSha != null && SHA256_REGEX.matches(expectedSha)) {
            val actualSha = computeSha256(modelFinal)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                modelFinal.delete()
                modelPart.delete()
                expectedShaCacheFile.delete()
                throw SecurityException("model.onnx SHA-256 சரிபார்ப்பு தோல்வியடைந்தது!")
            }
        }

        if (modelFinal.length() < 1024L || tokensFinal.length() == 0L) {
            modelFinal.delete()
            throw IOException("பதிவிறக்கிய மாதிரி கோப்புகள் முழுமையடையவில்லை.")
        }

        expectedShaCacheFile.delete()
        sourceMarkerFile.delete()
        val manifest = finalizeManifest(def, packDir, expectedSha)
        integrityCache.remove(def.id)
        updatePackState(def.id, PackTransferState.Installed(manifest))
    }

    private fun clearModelArtifacts(packDir: File) {
        listOf(
            "model.onnx",
            "model.onnx.part",
            "tokens.txt",
            "tokens.txt.part",
            "config.json",
            "config.json.part",
            "expected_model.sha256",
            "source_url.txt"
        ).forEach { name ->
            File(packDir, name).delete()
        }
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

            // Only trust X-Linked-Etag from huggingface.co in the redirect chain (never CDN ETag)
            val hubSha = extractHfLinkedSha256FromResponseChain(response)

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
            return expectedSha256 ?: hubSha
        }
    }

    /**
     * Queries HuggingFace Tree API for the authentic Git-LFS SHA-256 (`lfs.oid`) of a file.
     * Avoids Xet/CDN ETag hashes which do not equal the raw file SHA-256.
     */
    internal fun fetchHuggingFaceLfsSha256(fileUrl: String): String? {
        val parsed = parseHuggingFaceResolveUrl(fileUrl) ?: return null
        val treeDir = parsed.filePath.substringBeforeLast('/', "")
        val apiUrl = if (treeDir.isEmpty()) {
            "https://huggingface.co/api/models/${parsed.repoId}/tree/${parsed.revision}"
        } else {
            "https://huggingface.co/api/models/${parsed.repoId}/tree/${parsed.revision}/$treeDir"
        }
        return try {
            val req = Request.Builder().url(apiUrl).get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                extractLfsSha256FromTreeJson(body, parsed.filePath)
            }
        } catch (e: Exception) {
            StudioLog.w(TAG, "HF LFS SHA lookup failed for $fileUrl", e)
            null
        }
    }

    internal fun discoverTamilFolderUrls(repoId: String): ResolvedMultiFileUrls? {
        val candidateFolders = listOf("tam", "ta", "tamil", "ta-IN", "vits-mms-tam")
        for (folder in candidateFolders) {
            try {
                val apiUrl = "https://huggingface.co/api/models/$repoId/tree/main/$folder"
                val req = Request.Builder().url(apiUrl).get().build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    val entries = json.decodeFromString<List<HfTreeEntry>>(body)
                    val hasModel = entries.any { it.path.endsWith("/model.onnx") || it.path == "model.onnx" }
                    val hasTokens = entries.any { it.path.endsWith("/tokens.txt") || it.path == "tokens.txt" }
                    if (hasModel && hasTokens) {
                        val base = "https://huggingface.co/$repoId/resolve/main/$folder"
                        return ResolvedMultiFileUrls(
                            modelUrl = "$base/model.onnx",
                            tokensUrl = "$base/tokens.txt",
                            configUrl = "$base/config.json"
                        )
                    }
                }
            } catch (e: Exception) {
                StudioLog.w(TAG, "HF discovery failed for $repoId/$folder", e)
            }
        }
        return null
    }

    internal fun extractLfsSha256FromTreeJson(treeJson: String, targetPath: String): String? {
        return try {
            val entries = json.decodeFromString<List<HfTreeEntry>>(treeJson)
            val entry = entries.find { it.path == targetPath } ?: return null
            entry.lfs?.oid?.trim()?.takeIf { SHA256_REGEX.matches(it) }?.lowercase()
        } catch (e: Exception) {
            StudioLog.w(TAG, "HF tree JSON parse error for $targetPath", e)
            null
        }
    }

    internal fun parseHuggingFaceResolveUrl(url: String): ParsedHfUrl? {
        val match = HF_RESOLVE_REGEX.matchEntire(url.trim()) ?: return null
        return ParsedHfUrl(
            repoId = "${match.groupValues[1]}/${match.groupValues[2]}",
            revision = match.groupValues[3],
            filePath = match.groupValues[4]
        )
    }

    private fun extractHfLinkedSha256FromResponseChain(response: Response): String? {
        // Walk from the final response back through prior 302 responses
        val chain = generateSequence(response) { it.priorResponse }
        for (resp in chain) {
            val host = resp.request.url.host.lowercase()
            if (host == "huggingface.co" || host.endsWith(".huggingface.co")) {
                val linked = resp.header("X-Linked-Etag")
                    ?.trim('"', ' ')
                    ?.takeIf { SHA256_REGEX.matches(it) }
                if (linked != null) return linked.lowercase()
            }
        }
        return null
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
                    val normalizedEntry = entry.name.replace('\\', '/')
                    val fileName = File(normalizedEntry).name
                    val espeakMarker = "espeak-ng-data/"
                    val espeakIdx = normalizedEntry.indexOf(espeakMarker)
                    val targetFile: File? = when {
                        fileName == "model.onnx" || fileName == "tokens.txt" || fileName == "config.json" ||
                            fileName == "lexicon.txt" || fileName == "speaker_embeddings.json" -> {
                            File(targetDir, fileName)
                        }
                        espeakIdx >= 0 -> {
                            val rel = normalizedEntry.substring(espeakIdx)
                            File(targetDir, rel)
                        }
                        else -> null
                    }
                    if (targetFile != null) {
                        if (!targetFile.canonicalPath.startsWith(canonicalTarget)) {
                            throw SecurityException("பாதுகாப்பற்ற ZIP பாதை கண்டறியப்பட்டது: ${entry.name}")
                        }
                        targetFile.parentFile?.mkdirs()
                        FileOutputStream(targetFile).use { fos ->
                            zis.copyTo(fos)
                        }
                        when (fileName) {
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

    private data class ParsedPackConfig(
        val sampleRate: Int,
        val lexicon: String,
        val dataDir: String,
        val noiseScale: Float,
        val noiseScaleW: Float,
        val lengthScale: Float,
        val modelType: String,
        val language: String,
        val numSpeakers: Int,
        val baseF0Hz: Float,
        val supportsSpeakerEmbedding: Boolean
    )

    private fun finalizeManifest(
        def: ModelPackDefinition,
        packDir: File,
        archiveSha: String?
    ): InstalledPackManifest {
        val modelFile = File(packDir, "model.onnx")
        val tokensFile = File(packDir, "tokens.txt")
        val configFile = File(packDir, "config.json")

        val parsed = parseConfigMetadata(packDir, configFile)
        val manifest = InstalledPackManifest(
            packId = def.id,
            titleTa = def.titleTa,
            modelSha256 = computeSha256(modelFile),
            tokensSha256 = computeSha256(tokensFile),
            configSha256 = computeSha256(configFile),
            archiveSha256 = archiveSha,
            totalBytes = modelFile.length() + tokensFile.length() + configFile.length(),
            sampleRate = parsed.sampleRate,
            installedAt = System.currentTimeMillis(),
            lexicon = parsed.lexicon,
            dataDir = parsed.dataDir,
            noiseScale = parsed.noiseScale,
            noiseScaleW = parsed.noiseScaleW,
            lengthScale = parsed.lengthScale,
            modelType = parsed.modelType,
            language = parsed.language,
            numSpeakers = parsed.numSpeakers,
            baseF0Hz = parsed.baseF0Hz,
            supportsSpeakerEmbedding = parsed.supportsSpeakerEmbedding
        )
        File(packDir, "pack_manifest.json").writeText(json.encodeToString(manifest))
        return manifest
    }

    private fun parseConfigMetadata(packDir: File, configFile: File): ParsedPackConfig {
        val root = JSONObject(configFile.readText())
        val audioObj = root.optJSONObject("audio")
        val inferenceObj = root.optJSONObject("inference")
        val espeakObj = root.optJSONObject("espeak")
        val langObj = root.optJSONObject("language")
        val speakerIdMap = root.optJSONObject("speaker_id_map")

        val sampleRate = listOfNotNull(
            audioObj?.optInt("sample_rate", 0)?.takeIf { it > 0 },
            root.optInt("sampling_rate", 0).takeIf { it > 0 },
            root.optInt("sample_rate", 0).takeIf { it > 0 }
        ).firstOrNull() ?: 16000

        val declaredLexicon = root.optString("lexicon", "").trim()
        val lexicon = when {
            declaredLexicon.isNotEmpty() -> declaredLexicon
            File(packDir, "lexicon.txt").exists() -> "lexicon.txt"
            else -> ""
        }

        val declaredDataDir = listOf(
            root.optString("data_dir", ""),
            root.optString("dataDir", ""),
            espeakObj?.optString("data_dir", "").orEmpty()
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val dataDir = when {
            declaredDataDir.isNotEmpty() -> declaredDataDir
            File(packDir, "espeak-ng-data").isDirectory -> "espeak-ng-data"
            else -> ""
        }

        val noiseScale = listOfNotNull(
            inferenceObj?.optDouble("noise_scale")?.takeIf { !it.isNaN() }?.toFloat(),
            root.optDouble("noise_scale").takeIf { !it.isNaN() }?.toFloat(),
            root.optDouble("noiseScale").takeIf { !it.isNaN() }?.toFloat()
        ).firstOrNull() ?: 0.667f

        val noiseScaleW = listOfNotNull(
            inferenceObj?.optDouble("noise_w")?.takeIf { !it.isNaN() }?.toFloat(),
            root.optDouble("noise_scale_w").takeIf { !it.isNaN() }?.toFloat(),
            root.optDouble("noiseScaleW").takeIf { !it.isNaN() }?.toFloat()
        ).firstOrNull() ?: 0.8f

        val lengthScale = listOfNotNull(
            inferenceObj?.optDouble("length_scale")?.takeIf { !it.isNaN() }?.toFloat(),
            root.optDouble("length_scale").takeIf { !it.isNaN() }?.toFloat(),
            root.optDouble("lengthScale").takeIf { !it.isNaN() }?.toFloat()
        ).firstOrNull() ?: 1.0f

        val modelType = root.optString("model_type", root.optString("modelType", "vits"))
            .trim()
            .lowercase()
            .ifEmpty { "vits" }

        val language = listOf(
            langObj?.optString("code", "").orEmpty(),
            root.optString("language", ""),
            espeakObj?.optString("voice", "").orEmpty()
        ).firstOrNull { it.isNotBlank() }?.trim()?.ifEmpty { "ta" } ?: "ta"

        val numSpeakers = listOfNotNull(
            root.optInt("num_speakers", 0).takeIf { it > 0 },
            root.optInt("n_speakers", 0).takeIf { it > 0 },
            speakerIdMap?.length()?.takeIf { it > 0 }
        ).firstOrNull() ?: 1

        val baseF0Hz = listOfNotNull(
            root.optDouble("base_f0_hz").takeIf { !it.isNaN() && it > 40.0 }?.toFloat(),
            root.optDouble("pitch_median_hz").takeIf { !it.isNaN() && it > 40.0 }?.toFloat()
        ).firstOrNull() ?: 165f

        val supportsSpeakerEmbedding = root.optBoolean("supports_speaker_embedding", false) ||
            modelType in setOf("zipvoice", "pocket", "openvoice", "xtts") ||
            File(packDir, "speaker_embeddings.json").exists()

        return ParsedPackConfig(
            sampleRate = sampleRate,
            lexicon = lexicon,
            dataDir = dataDir,
            noiseScale = noiseScale,
            noiseScaleW = noiseScaleW,
            lengthScale = lengthScale,
            modelType = modelType,
            language = language,
            numSpeakers = numSpeakers,
            baseF0Hz = baseF0Hz,
            supportsSpeakerEmbedding = supportsSpeakerEmbedding
        )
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
            } catch (e: Exception) {
                StudioLog.w(TAG, "Corrupt pack_manifest.json for ${def.id}", e)
                PackTransferState.Error(
                    messageTa = "மேனிஃபெஸ்ட் கோப்பு சிதைந்துள்ளது (${e.message ?: "JSON பிழை"}). மீண்டும் பதிவிறக்கவும்.",
                    canResume = false
                )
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
        } catch (e: Exception) {
            StudioLog.w(TAG, "Failed to parse custom_packs.json", e)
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

    @Serializable
    internal data class HfLfsInfo(
        val oid: String = "",
        val size: Long = 0L
    )

    @Serializable
    internal data class HfTreeEntry(
        val type: String = "",
        val path: String = "",
        val size: Long = 0L,
        val lfs: HfLfsInfo? = null
    )

    internal data class ParsedHfUrl(
        val repoId: String,
        val revision: String,
        val filePath: String
    )

    companion object {
        private const val TAG = "ModelPackManager"
        private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val HF_RESOLVE_REGEX = Regex("""^https://huggingface\.co/([^/]+)/([^/]+)/resolve/([^/]+)/(.+)$""")
    }
}
