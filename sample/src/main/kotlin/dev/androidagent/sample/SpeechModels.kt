package dev.androidagent.sample

import android.content.Context
import android.os.Build
import dev.androidagent.speech.HtpAsr
import dev.androidagent.speech.HtpAvailability
import dev.androidagent.speech.SpeakerDiarization
import java.io.File
import java.util.zip.ZipInputStream
import org.json.JSONObject

/** The service app owns all native model files and prepares its pinned QAIRT runtime. */
internal class SpeechModels(context: Context) {
    private val app = context.applicationContext
    val directory = File(app.filesDir, "speech")
    private val qwen = BundledSpeechWeights(app, "qwen", File(directory, "qwen"))
    private val speakerWeights = BundledSpeechWeights(app, "speakers", directory)
    private val modelManager: AsrModelManager?
        get() = (app as? SampleAgentHost)?.asrModelManager

    val speakerDirectory get() = speakerWeights.directory

    fun activeQwenDirectory(): File {
        modelManager?.activeModelDirectory()?.let { return it }
        return qwen.directory
    }

    fun activeRuntimeKey(): String? {
        val manifest = readManifest() ?: return null
        if (manifest.optInt("schemaVersion", 1) < 2) return null
        val runtimes = manifest.optJSONObject("runtimes") ?: return null
        modelManager?.activeModel()?.bundle?.runtimeKey?.takeIf { runtimes.has(it) }?.let { return it }
        return resolveRuntimeKey(runtimes, null)
    }

    private fun runtimeDirectory(): File {
        val key = activeRuntimeKey()
        return if (key != null) File(directory, "qnn/$key") else File(directory, "qnn")
    }

    fun asr(idleTimeoutMs: Int = 60 * 60 * 1000) =
        HtpAsr(app, runtimeDirectory(), activeQwenDirectory(), idleTimeoutMs)

    val speakers get() = SpeakerDiarization(
        File(speakerDirectory, "segmentation.onnx"),
        File(speakerDirectory, "embedding.onnx"),
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL.startsWith("SM8850")) 4 else 2,
    )
    val speakerModelsAvailable get() = speakerWeights.bundled || speakers.available

    fun asrAvailability(): HtpAvailability {
        val status = asr().availability()
        return if (status == HtpAvailability.MODELS_NOT_INSTALLED && qwen.bundled) HtpAvailability.READY else status
    }

    suspend fun prepareAsr() {
        val active = modelManager?.activeModel()
        prepareRuntime(active?.bundle?.runtimeKey)
        val state = asrAvailability()
        if (state != HtpAvailability.READY) throw dev.androidagent.speech.HtpUnavailableException(state)
        if (modelManager?.activeModelDirectory() == null) {
            qwen.prepare()
        }
    }

    suspend fun prepareSpeakers() = speakerWeights.prepare()

    fun prepareRuntime(preferredRuntimeKey: String? = null) = synchronized(extractionLock) {
        val manifest = readManifest() ?: return@synchronized
        if (manifest.optInt("schemaVersion", 1) >= 2) {
            prepareRuntimeV2(manifest, preferredRuntimeKey)
            return@synchronized
        }
        val libraries = manifest.getJSONObject("libraries")
        val dir = File(directory, "qnn")
        if (libraries.keys().asSequence().all { File(dir, it).length() == libraries.getLong(it) }) return@synchronized
        check(dir.isDirectory || dir.mkdirs())
        ZipInputStream(app.assets.open("qwen-htp-runtime.zip")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                check(libraries.has(name) && File(name).name == name)
                val dest = File(dir, name)
                val temp = File.createTempFile("library-", ".tmp", dir)
                try {
                    temp.outputStream().use { zip.copyTo(it) }
                    check(temp.length() == libraries.getLong(name) && temp.setReadOnly())
                    check(temp.renameTo(dest))
                } finally {
                    temp.delete()
                }
            }
        }
    }

    private fun prepareRuntimeV2(manifest: JSONObject, preferredRuntimeKey: String?) {
        val runtimes = manifest.optJSONObject("runtimes") ?: return
        val key = resolveRuntimeKey(runtimes, preferredRuntimeKey)
        val spec = runtimes.optJSONObject(key) ?: return
        val libraries = spec.optJSONObject("libraries") ?: return
        val dir = File(directory, "qnn/$key")
        val expectedByZipPath = mutableMapOf<String, Pair<String, Long>>()
        var allPresent = true
        for (libName in libraries.keys()) {
            val lib = libraries.getJSONObject(libName)
            val expectedBytes = lib.getLong("bytes")
            val zipPath = lib.getString("zipPath")
            expectedByZipPath[zipPath] = libName to expectedBytes
            val target = File(dir, libName)
            if (!target.isFile || target.length() != expectedBytes) {
                allPresent = false
            }
        }
        if (allPresent) return
        check(dir.isDirectory || dir.mkdirs())
        var extracted = 0
        ZipInputStream(app.assets.open("qwen-htp-runtime.zip")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val targetInfo = expectedByZipPath[entry.name] ?: continue
                val (libName, expectedBytes) = targetInfo
                check(File(libName).name == libName)
                val dest = File(dir, libName)
                val temp = File.createTempFile("library-", ".tmp", dir)
                try {
                    temp.outputStream().use { zip.copyTo(it) }
                    check(temp.length() == expectedBytes && temp.setReadOnly())
                    check(temp.renameTo(dest))
                    extracted++
                } finally {
                    temp.delete()
                }
            }
        }
        check(extracted == expectedByZipPath.size) { "Incomplete QAIRT runtime archive for $key" }
    }

    private fun resolveRuntimeKey(runtimes: JSONObject, preferredRuntimeKey: String?): String {
        if (preferredRuntimeKey != null && runtimes.has(preferredRuntimeKey)) return preferredRuntimeKey
        modelManager?.activeModel()?.bundle?.runtimeKey?.takeIf { runtimes.has(it) }?.let { return it }
        if (Build.VERSION.SDK_INT >= 31) {
            val soc = Build.SOC_MODEL.trim()
            if (soc.isNotEmpty()) {
                for (key in runtimes.keys()) {
                    val socs = runtimes.optJSONObject(key)?.optJSONArray("socModels") ?: continue
                    val matched = (0 until socs.length()).any { idx ->
                        val item = socs.getString(idx)
                        soc.equals(item, ignoreCase = true) || soc.startsWith("$item-", ignoreCase = true)
                    }
                    if (matched) return key
                }
            }
        }
        return if (runtimes.has("2.50.0.260828-v81")) "2.50.0.260828-v81" else runtimes.keys().next()
    }

    private fun readManifest(): JSONObject? = runCatching {
        app.assets.open("qwen-htp-manifest.json").bufferedReader().use { JSONObject(it.readText()) }
    }.getOrNull()

    private companion object {
        val extractionLock = Any()
    }
}
