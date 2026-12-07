package dev.androidagent.sample

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

internal interface ModelPreferences {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

internal class AndroidModelPreferences(context: Context) : ModelPreferences {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("acpm_asr_models", Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }
}

internal data class InstalledAsrModel(
    val variant: AsrModelVariant,
    val bundle: AsrSocBundle,
    val directory: File,
    val totalBytes: Long,
    val installedAtMs: Long,
)

internal enum class AsrDownloadPhase {
    IDLE,
    FETCHING_MANIFEST,
    DOWNLOADING,
    VERIFYING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

internal data class AsrDownloadState(
    val phase: AsrDownloadPhase = AsrDownloadPhase.IDLE,
    val variant: AsrModelVariant? = null,
    val bundle: AsrSocBundle? = null,
    val source: ModelDownloadSource? = null,
    val currentFile: String? = null,
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null,
) {
    val isActive: Boolean
        get() = phase == AsrDownloadPhase.FETCHING_MANIFEST ||
            phase == AsrDownloadPhase.DOWNLOADING ||
            phase == AsrDownloadPhase.VERIFYING
}

internal data class AsrModelStoreSnapshot(
    val installed: List<InstalledAsrModel>,
    val active: InstalledAsrModel?,
    val selectedSource: ModelDownloadSource,
    val download: AsrDownloadState,
)

internal class AsrModelManager(
    private val rootDir: File,
    private val prefs: ModelPreferences,
    private val scope: CoroutineScope,
    defaultSource: ModelDownloadSource = ModelDownloadSource.MODELSCOPE,
    private val onModelActivated: suspend (InstalledAsrModel?) -> Unit = {},
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val freeSpaceHeadroomBytes: Long = 64L * 1024 * 1024,
    private val urlProvider: (ModelDownloadSource, AsrModelVariant, AsrSocBundle, String) -> List<String> = AsrModelCatalog::fileUrls,
) {
    private data class RemoteFileSpec(val bytes: Long, val sha256: String)

    private val downloadMutex = Mutex()
    private var downloadJob: Job? = null

    private val _snapshot: MutableStateFlow<AsrModelStoreSnapshot>
    val snapshot: StateFlow<AsrModelStoreSnapshot>

    init {
        val initialSource = ModelDownloadSource.fromId(prefs.getString(KEY_SOURCE)) ?: defaultSource
        val installed = scanInstalled()
        val active = resolveActive(installed)
        _snapshot = MutableStateFlow(
            AsrModelStoreSnapshot(
                installed = installed,
                active = active,
                selectedSource = initialSource,
                download = AsrDownloadState(),
            ),
        )
        snapshot = _snapshot.asStateFlow()
    }

    fun activeModelDirectory(): File? {
        val current = _snapshot.value.active ?: return null
        return current.directory.takeIf { isCompleteModelDir(it) != null }
    }

    fun activeModel(): InstalledAsrModel? = _snapshot.value.active

    fun setSource(source: ModelDownloadSource) {
        prefs.putString(KEY_SOURCE, source.id)
        _snapshot.update { it.copy(selectedSource = source) }
    }

    fun refreshInstalled() {
        val installed = scanInstalled()
        val active = resolveActive(installed)
        _snapshot.update { it.copy(installed = installed, active = active) }
    }

    fun startDownload(variant: AsrModelVariant, bundle: AsrSocBundle, source: ModelDownloadSource = _snapshot.value.selectedSource) {
        if (downloadJob?.isActive == true) return
        prefs.putString(KEY_SOURCE, source.id)
        downloadJob = scope.launch(Dispatchers.IO) {
            downloadMutex.withLock {
                executeDownload(variant, bundle, source)
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    suspend fun setActive(variant: AsrModelVariant, bundle: AsrSocBundle) = withContext(Dispatchers.IO) {
        val installed = scanInstalled()
        val target = installed.firstOrNull { it.variant == variant && it.bundle == bundle } ?: return@withContext
        persistActive(target)
        _snapshot.update { it.copy(installed = installed, active = target) }
        onModelActivated(target)
    }

    suspend fun deleteModel(
        variant: AsrModelVariant,
        bundle: AsrSocBundle,
        beforeDeleteActive: suspend () -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        val current = _snapshot.value
        val active = current.active
        val deletingActive = active?.variant == variant && active.bundle == bundle
        if (current.download.isActive &&
            current.download.variant == variant &&
            current.download.bundle == bundle
        ) {
            downloadJob?.cancel()
            downloadJob?.join()
        }
        if (deletingActive) {
            beforeDeleteActive()
        }
        installedDir(variant, bundle).deleteRecursively()
        stagingDir(variant, bundle).deleteRecursively()

        val remaining = scanInstalled()
        val nextActive = if (deletingActive) {
            remaining.firstOrNull().also { persistActive(it) }
        } else {
            resolveActive(remaining)
        }
        _snapshot.update {
            val resetDownload = if (it.download.variant == variant && it.download.bundle == bundle) {
                AsrDownloadState()
            } else {
                it.download
            }
            it.copy(installed = remaining, active = nextActive, download = resetDownload)
        }
        if (deletingActive) {
            onModelActivated(nextActive)
        }
    }

    private suspend fun executeDownload(variant: AsrModelVariant, bundle: AsrSocBundle, source: ModelDownloadSource) {
        _snapshot.update {
            it.copy(
                selectedSource = source,
                download = AsrDownloadState(
                    phase = AsrDownloadPhase.FETCHING_MANIFEST,
                    variant = variant,
                    bundle = bundle,
                    source = source,
                    currentFile = "manifest.json",
                ),
            )
        }

        val staging = stagingDir(variant, bundle)
        try {
            check(staging.isDirectory || staging.mkdirs()) {
                "Cannot create staging directory: ${staging.absolutePath}"
            }

            val manifestText = fetchTextWithFallback(
                urlProvider(source, variant, bundle, "manifest.json"),
                maxBytes = 2 * 1024 * 1024,
            )
            val specs = parseManifestFiles(manifestText)
            val entries = specs.entries.sortedWith(compareBy<Map.Entry<String, RemoteFileSpec>> { it.value.bytes }.thenBy { it.key })

            val verifiedFiles = mutableSetOf<String>()
            var completedBytes = 0L
            for ((name, spec) in entries) {
                currentCoroutineContext().ensureActive()
                val targetFile = File(staging, name)
                val partFile = File(staging, "$name.part")
                if (targetFile.isFile) {
                    if (targetFile.length() == spec.bytes && sha256Hex(targetFile) == spec.sha256) {
                        verifiedFiles += name
                        completedBytes += spec.bytes
                        continue
                    } else {
                        targetFile.delete()
                    }
                }
                if (partFile.isFile) {
                    val partLen = partFile.length()
                    if (partLen > spec.bytes) {
                        partFile.delete()
                    } else if (partLen == spec.bytes) {
                        if (sha256Hex(partFile) == spec.sha256 && partFile.renameTo(targetFile)) {
                            verifiedFiles += name
                            completedBytes += spec.bytes
                            continue
                        } else {
                            partFile.delete()
                        }
                    } else {
                        completedBytes += partLen
                    }
                }
            }

            val totalBytes = entries.sumOf { it.value.bytes }
            val remainingBytes = (totalBytes - completedBytes).coerceAtLeast(0L)
            val usable = rootDir.usableSpace
            if (usable > 0L && usable < remainingBytes + freeSpaceHeadroomBytes) {
                throw IOException(
                    "Insufficient storage: need ${(remainingBytes + freeSpaceHeadroomBytes) / (1024 * 1024)} MB free, " +
                        "have ${usable / (1024 * 1024)} MB",
                )
            }

            val totalFiles = entries.size
            _snapshot.update {
                it.copy(
                    download = it.download.copy(
                        phase = AsrDownloadPhase.DOWNLOADING,
                        completedFiles = verifiedFiles.size,
                        totalFiles = totalFiles,
                        downloadedBytes = completedBytes,
                        totalBytes = totalBytes,
                    ),
                )
            }

            val startWallMs = nowMs()
            val startOffsetBytes = completedBytes
            var currentBytes = completedBytes

            for ((name, spec) in entries) {
                currentCoroutineContext().ensureActive()
                if (name in verifiedFiles) continue
                val urls = urlProvider(source, variant, bundle, name)
                val partFile = File(staging, "$name.part")
                val targetFile = File(staging, name)

                _snapshot.update {
                    it.copy(download = it.download.copy(currentFile = name))
                }

                currentBytes = downloadFileWithResume(
                    urls = urls,
                    partFile = partFile,
                    expectedBytes = spec.bytes,
                    baseDownloadedBytes = currentBytes,
                    totalBytes = totalBytes,
                    startWallMs = startWallMs,
                    startOffsetBytes = startOffsetBytes,
                )

                val actualSha = sha256Hex(partFile)
                if (actualSha != spec.sha256) {
                    partFile.delete()
                    throw IOException("SHA-256 verification failed for $name")
                }
                if (targetFile.exists()) targetFile.delete()
                check(partFile.renameTo(targetFile)) { "Failed to finalize $name" }
                verifiedFiles += name

                _snapshot.update {
                    it.copy(
                        download = it.download.copy(
                            completedFiles = verifiedFiles.size,
                            downloadedBytes = currentBytes,
                        ),
                    )
                }
            }

            _snapshot.update {
                it.copy(
                    download = it.download.copy(
                        phase = AsrDownloadPhase.VERIFYING,
                        currentFile = "SHA-256",
                        completedFiles = totalFiles,
                        downloadedBytes = totalBytes,
                    ),
                )
            }

            for ((name, spec) in entries) {
                currentCoroutineContext().ensureActive()
                val file = File(staging, name)
                check(file.isFile && file.length() == spec.bytes) { "Missing or truncated model file: $name" }
            }
            check(AsrModelCatalog.requiredModelFiles.all { File(staging, it).isFile }) {
                "Incomplete Qwen3-ASR bundle manifest"
            }
            File(staging, "manifest.json").writeText(manifestText)
            val sums = entries.joinToString("") { (name, spec) -> "${spec.sha256}  $name\n" }
            File(staging, "SHA256SUMS").writeText(sums)

            val destination = installedDir(variant, bundle)
            val parent = requireNotNull(destination.parentFile)
            check(parent.isDirectory || parent.mkdirs()) { "Cannot create model directory: ${parent.absolutePath}" }
            if (destination.exists()) {
                check(destination.deleteRecursively()) { "Cannot replace existing model directory" }
            }
            if (!staging.renameTo(destination)) {
                staging.copyRecursively(destination, overwrite = true)
                staging.deleteRecursively()
            }

            val installedModel = InstalledAsrModel(
                variant = variant,
                bundle = bundle,
                directory = destination,
                totalBytes = totalBytes,
                installedAtMs = System.currentTimeMillis(),
            )
            persistActive(installedModel)
            val installedList = scanInstalled()
            val resolvedActive = installedList.firstOrNull { it.variant == variant && it.bundle == bundle } ?: installedModel
            onModelActivated(resolvedActive)
            _snapshot.update {
                it.copy(
                    installed = installedList,
                    active = resolvedActive,
                    download = AsrDownloadState(
                        phase = AsrDownloadPhase.COMPLETED,
                        variant = variant,
                        bundle = bundle,
                        source = source,
                        completedFiles = totalFiles,
                        totalFiles = totalFiles,
                        downloadedBytes = totalBytes,
                        totalBytes = totalBytes,
                    ),
                )
            }
        } catch (cancelled: CancellationException) {
            _snapshot.update {
                it.copy(
                    download = it.download.copy(
                        phase = AsrDownloadPhase.CANCELLED,
                        speedBytesPerSec = 0L,
                        errorMessage = null,
                    ),
                )
            }
            throw cancelled
        } catch (failure: Exception) {
            _snapshot.update {
                it.copy(
                    download = it.download.copy(
                        phase = AsrDownloadPhase.FAILED,
                        speedBytesPerSec = 0L,
                        errorMessage = failure.message ?: failure.javaClass.simpleName,
                    ),
                )
            }
        }
    }

    private suspend fun downloadFileWithResume(
        urls: List<String>,
        partFile: File,
        expectedBytes: Long,
        baseDownloadedBytes: Long,
        totalBytes: Long,
        startWallMs: Long,
        startOffsetBytes: Long,
    ): Long {
        var lastError: Exception? = null
        for (url in urls) {
            try {
                return downloadSingleUrlWithResume(
                    url = url,
                    partFile = partFile,
                    expectedBytes = expectedBytes,
                    baseDownloadedBytes = baseDownloadedBytes,
                    totalBytes = totalBytes,
                    startWallMs = startWallMs,
                    startOffsetBytes = startOffsetBytes,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastError = failure
            }
        }
        throw lastError ?: IOException("No download URLs available")
    }

    private suspend fun downloadSingleUrlWithResume(
        url: String,
        partFile: File,
        expectedBytes: Long,
        baseDownloadedBytes: Long,
        totalBytes: Long,
        startWallMs: Long,
        startOffsetBytes: Long,
    ): Long {
        var retriedFromZero = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val existingOffset = if (!retriedFromZero && partFile.isFile) {
                partFile.length().takeIf { it in 1 until expectedBytes } ?: 0L
            } else {
                0L
            }
            val initialTotalDownloaded = baseDownloadedBytes

            val connection = openFollowingRedirects(url, existingOffset)
            val job = currentCoroutineContext()[Job]
            val disconnectHandle = job?.invokeOnCompletion { runCatching { connection.disconnect() } }
            try {
                val code = connection.responseCode
                if (code == 416 && existingOffset > 0L && !retriedFromZero) {
                    partFile.delete()
                    retriedFromZero = true
                    continue
                }
                if (code !in 200..299) {
                    throw IOException("HTTP $code downloading ${partFile.name}")
                }
                val append = code == HttpURLConnection.HTTP_PARTIAL && existingOffset > 0L
                val writtenStart = if (append) existingOffset else 0L
                var currentFileWritten = writtenStart
                var overallDownloaded = if (append) initialTotalDownloaded else (initialTotalDownloaded - existingOffset).coerceAtLeast(0L)

                if (!append && partFile.exists()) {
                    partFile.delete()
                }

                val buffer = ByteArray(128 * 1024)
                var lastEmitMs = nowMs()
                connection.inputStream.use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            currentFileWritten += read
                            overallDownloaded += read

                            val now = nowMs()
                            if (now - lastEmitMs >= 120L) {
                                lastEmitMs = now
                                val elapsedSec = ((now - startWallMs).coerceAtLeast(1L)) / 1000.0
                                val sessionDelta = (overallDownloaded - startOffsetBytes).coerceAtLeast(0L)
                                val speed = (sessionDelta / elapsedSec).toLong()
                                _snapshot.update {
                                    it.copy(
                                        download = it.download.copy(
                                            downloadedBytes = overallDownloaded.coerceAtMost(totalBytes),
                                            speedBytesPerSec = speed,
                                        ),
                                    )
                                }
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (partFile.length() != expectedBytes) {
                    throw IOException("Size mismatch for ${partFile.name}: got ${partFile.length()}, expected $expectedBytes")
                }
                return overallDownloaded
            } finally {
                disconnectHandle?.dispose()
                runCatching { connection.disconnect() }
            }
        }
    }

    private suspend fun fetchTextWithFallback(urls: List<String>, maxBytes: Int): String {
        var lastError: Exception? = null
        for (url in urls) {
            try {
                currentCoroutineContext().ensureActive()
                val connection = openFollowingRedirects(url, rangeStart = 0L)
                val job = currentCoroutineContext()[Job]
                val disconnectHandle = job?.invokeOnCompletion { runCatching { connection.disconnect() } }
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code fetching manifest")
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    connection.inputStream.use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (bytes.size() + read > maxBytes) throw IOException("Manifest exceeds size limit")
                            bytes.write(buffer, 0, read)
                        }
                    }
                    return bytes.toString(Charsets.UTF_8.name())
                } finally {
                    disconnectHandle?.dispose()
                    runCatching { connection.disconnect() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastError = failure
            }
        }
        throw lastError ?: IOException("Failed to fetch manifest")
    }

    private fun openFollowingRedirects(initialUrl: String, rangeStart: Long): HttpURLConnection {
        var current = URL(initialUrl)
        repeat(10) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", "ACPM-Android-Speech/0.1.3")
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            val code = connection.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirect without Location header")
                current = URL(current, location)
            } else {
                return connection
            }
        }
        throw IOException("Too many HTTP redirects")
    }

    private fun parseManifestFiles(manifestText: String): Map<String, RemoteFileSpec> {
        val root = Json.parseToJsonElement(manifestText).jsonObject
        val filesObj = root["files"]?.jsonObject ?: throw IOException("Manifest missing files object")
        val result = linkedMapOf<String, RemoteFileSpec>()
        for ((name, value) in filesObj) {
            require(isSafeFileName(name)) { "Unsafe filename in manifest: $name" }
            val obj: JsonObject = value.jsonObject
            val bytes = obj["bytes"]?.jsonPrimitive?.long ?: throw IOException("Missing bytes for $name")
            val sha = obj["sha256"]?.jsonPrimitive?.content?.lowercase()
                ?: throw IOException("Missing sha256 for $name")
            require(bytes > 0L && shaPattern.matches(sha)) { "Invalid manifest entry for $name" }
            result[name] = RemoteFileSpec(bytes, sha)
        }
        require(AsrModelCatalog.requiredModelFiles.all { it in result.keys }) {
            "Manifest missing required Qwen3-ASR files"
        }
        return result
    }

    private fun scanInstalled(): List<InstalledAsrModel> {
        val list = mutableListOf<InstalledAsrModel>()
        for (variant in AsrModelVariant.entries) {
            for (bundle in AsrSocBundle.entries) {
                val dir = installedDir(variant, bundle)
                val totalBytes = isCompleteModelDir(dir) ?: continue
                val timestamp = File(dir, "manifest.json").lastModified()
                list += InstalledAsrModel(variant, bundle, dir, totalBytes, timestamp)
            }
        }
        return list
    }

    private fun isCompleteModelDir(dir: File): Long? {
        if (!dir.isDirectory) return null
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.isFile || !manifestFile.canRead()) return null
        val specs = runCatching { parseManifestFiles(manifestFile.readText()) }.getOrNull() ?: return null
        var total = 0L
        for ((name, spec) in specs) {
            val file = File(dir, name)
            if (!file.isFile || !file.canRead() || file.length() != spec.bytes) return null
            total += spec.bytes
        }
        return total
    }

    private fun resolveActive(installed: List<InstalledAsrModel>): InstalledAsrModel? {
        val savedVariant = AsrModelVariant.fromId(prefs.getString(KEY_ACTIVE_VARIANT))
        val savedBundle = AsrSocBundle.fromDirectory(prefs.getString(KEY_ACTIVE_BUNDLE))
        if (savedVariant != null && savedBundle != null) {
            installed.firstOrNull { it.variant == savedVariant && it.bundle == savedBundle }?.let { return it }
        }
        return installed.firstOrNull()
    }

    private fun persistActive(model: InstalledAsrModel?) {
        prefs.putString(KEY_ACTIVE_VARIANT, model?.variant?.id)
        prefs.putString(KEY_ACTIVE_BUNDLE, model?.bundle?.directory)
    }

    private fun installedDir(variant: AsrModelVariant, bundle: AsrSocBundle): File =
        File(rootDir, "downloaded/${variant.id}/${bundle.directory}")

    private fun stagingDir(variant: AsrModelVariant, bundle: AsrSocBundle): File =
        File(rootDir, "staging/${variant.id}/${bundle.directory}")

    private suspend fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun isSafeFileName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\')

    private fun nowMs(): Long = runCatching { SystemClock.elapsedRealtime() }
        .getOrElse { System.currentTimeMillis() }

    companion object {
        private const val KEY_SOURCE = "download_source"
        private const val KEY_ACTIVE_VARIANT = "active_variant"
        private const val KEY_ACTIVE_BUNDLE = "active_bundle"
        private val shaPattern = Regex("[0-9a-f]{64}")

        fun create(context: Context, scope: CoroutineScope): AsrModelManager {
            val app = context.applicationContext
            val isZh = app.resources.configuration.locales[0].language == "zh"
            return AsrModelManager(
                rootDir = File(app.noBackupFilesDir, "speech-models"),
                prefs = AndroidModelPreferences(app),
                scope = scope,
                defaultSource = ModelDownloadSource.defaultForLocale(isZh),
                onModelActivated = { model ->
                    if (model != null) {
                        SpeechModels(app).prepareRuntime(model.bundle.runtimeKey)
                    }
                },
            )
        }
    }
}
