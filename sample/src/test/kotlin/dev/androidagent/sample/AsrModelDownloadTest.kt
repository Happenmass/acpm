package dev.androidagent.sample

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrModelDownloadTest {
    private class InMemoryPrefs : ModelPreferences {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private fun hwInfo(
        gpuRenderer: String = "Adreno (TM) 840",
        socModel: String = "SM8850",
        boardPlatform: String = "canoe",
        hardware: String = "qcom",
        manufacturer: String = "Xiaomi",
        brand: String = "Xiaomi",
        model: String = "2510",
        totalRamGb: Long = 16L,
        pageSizeBytes: Long = 4096L,
        isArm64: Boolean = true,
        sdkInt: Int = 36,
    ) = DeviceHardwareInfo(
        gpuRenderer = gpuRenderer,
        gpuVendor = "Qualcomm",
        socModel = socModel,
        socManufacturer = "QTI",
        boardPlatform = boardPlatform,
        hardware = hardware,
        manufacturer = manufacturer,
        brand = brand,
        model = model,
        totalRamBytes = totalRamGb * 1024L * 1024L * 1024L,
        availableStorageBytes = 64L * 1024L * 1024L * 1024L,
        pageSizeBytes = pageSizeBytes,
        isArm64 = isArm64,
        sdkInt = sdkInt,
    )

    @Test
    fun `advisor recommends all 5 SoC tiers and Honor Magic V6`() {
        val sm8975 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 860", socModel = "SM8975", totalRamGb = 16))
        assertTrue(sm8975.supported)
        assertEquals(AsrSocBundle.SM8975_O3, sm8975.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_1_7B, sm8975.recommendedVariant)

        val sm8950 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 850", socModel = "SM8950", totalRamGb = 12))
        assertTrue(sm8950.supported)
        assertEquals(AsrSocBundle.SM8950_O3, sm8950.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_0_6B, sm8950.recommendedVariant)

        val sm8850Generic = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 840", socModel = "SM8850", totalRamGb = 16))
        assertTrue(sm8850Generic.supported)
        assertEquals(AsrSocBundle.SM8850_O3, sm8850Generic.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_1_7B, sm8850Generic.recommendedVariant)

        val magicV6 = DeviceGpuAdvisor.recommend(
            hwInfo(
                gpuRenderer = "Adreno (TM) 840",
                socModel = "SM8850",
                manufacturer = "HONOR",
                brand = "HONOR",
                model = "PNM-AN10",
                totalRamGb = 16,
            ),
        )
        assertTrue(magicV6.supported)
        assertEquals(AsrSocBundle.SM8850_MAGIC_V6, magicV6.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_1_7B, magicV6.recommendedVariant)

        val sm8750 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 830", socModel = "SM8750", totalRamGb = 16))
        assertTrue(sm8750.supported)
        assertEquals(AsrSocBundle.SM8750_O3, sm8750.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_0_6B, sm8750.recommendedVariant)

        val sm8650 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 750", socModel = "SM8650", totalRamGb = 12))
        assertTrue(sm8650.supported)
        assertEquals(AsrSocBundle.SM8650_O3, sm8650.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_0_6B, sm8650.recommendedVariant)
    }

    @Test
    fun `advisor falls back to Adreno GPU when SoC field is blank`() {
        val adreno750 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 750", socModel = "", boardPlatform = "", totalRamGb = 12))
        assertEquals(AsrSocBundle.SM8650_O3, adreno750.recommendedBundle)
        assertEquals("GPU", adreno750.matchBasis)

        val adreno830 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 830", socModel = "", boardPlatform = "", totalRamGb = 12))
        assertEquals(AsrSocBundle.SM8750_O3, adreno830.recommendedBundle)

        val adreno840 = DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Adreno (TM) 840", socModel = "", boardPlatform = "", totalRamGb = 16))
        assertEquals(AsrSocBundle.SM8850_O3, adreno840.recommendedBundle)
        assertEquals(AsrModelVariant.QWEN3_ASR_1_7B, adreno840.recommendedVariant)
    }

    @Test
    fun `advisor rejects unsupported GPUs, emulators, 16KB pages, and old API`() {
        assertFalse(DeviceGpuAdvisor.recommend(hwInfo(gpuRenderer = "Mali-G720", socModel = "MT6989", boardPlatform = "mt6989")).supported)
        assertFalse(DeviceGpuAdvisor.recommend(hwInfo(hardware = "ranchu", gpuRenderer = "Android Emulator OpenGL ES")).supported)
        assertFalse(DeviceGpuAdvisor.recommend(hwInfo(pageSizeBytes = 16384L)).supported)
        assertFalse(DeviceGpuAdvisor.recommend(hwInfo(sdkInt = 30)).supported)
    }

    @Test
    fun `catalog generates exact HuggingFace and ModelScope URLs`() {
        val hfUrls = AsrModelCatalog.fileUrls(
            ModelDownloadSource.HUGGINGFACE,
            AsrModelVariant.QWEN3_ASR_0_6B,
            AsrSocBundle.SM8850_O3,
            "manifest.json",
        )
        assertEquals(
            listOf("https://huggingface.co/Happenmasss/Qwen3-ASR-0.6B-QNN-HTP/resolve/main/sm8850-o3/manifest.json"),
            hfUrls,
        )

        val msUrls = AsrModelCatalog.fileUrls(
            ModelDownloadSource.MODELSCOPE,
            AsrModelVariant.QWEN3_ASR_1_7B,
            AsrSocBundle.SM8850_MAGIC_V6,
            "decoder.bin",
        )
        assertEquals(2, msUrls.size)
        assertEquals(
            "https://modelscope.cn/models/Happenmass/Qwen3-ASR-1.7B-QNN-HTP/resolve/master/sm8850-magic-v6-verified/decoder.bin",
            msUrls[0],
        )
        assertTrue(msUrls[1].startsWith("https://modelscope.cn/api/v1/models/Happenmass/Qwen3-ASR-1.7B-QNN-HTP/repo?Revision=master&FilePath="))
    }

    @Test
    fun `manager downloads with redirect, resumes partial files, verifies sha256, and deletes cleanly`() = runBlocking {
        val payloads = linkedMapOf<String, ByteArray>()
        for (name in AsrModelCatalog.requiredModelFiles) {
            payloads[name] = if (name == "decoder.bin") {
                ByteArray(65536) { (it % 251).toByte() }
            } else {
                "payload-$name".toByteArray(Charsets.UTF_8)
            }
        }
        val manifestJson = buildManifestJson(payloads)

        val rangeRequests = mutableListOf<String>()
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val executor = Executors.newCachedThreadPool()
        val corruptDecoder = AtomicBoolean(false)
        val running = AtomicBoolean(true)
        executor.submit {
            while (running.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                executor.submit {
                    socket.use { client ->
                        val reader = BufferedReader(InputStreamReader(BufferedInputStream(client.getInputStream()), Charsets.US_ASCII))
                        val requestLine = reader.readLine() ?: return@use
                        val path = URI(requestLine.split(' ')[1]).path
                        var rangeHeader: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                rangeHeader = line.substringAfter(':').trim()
                            }
                        }
                        val out = client.getOutputStream()
                        if (path.startsWith("/redirect/")) {
                            val target = path.removePrefix("/redirect")
                            val headers = "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port$target\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            out.write(headers.toByteArray(Charsets.US_ASCII))
                            out.flush()
                            return@use
                        }
                        val fileName = path.substringAfterLast('/')
                        val data = when (fileName) {
                            "manifest.json" -> manifestJson.toByteArray(Charsets.UTF_8)
                            else -> payloads[fileName]
                        }
                        if (data == null) {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            out.flush()
                            return@use
                        }
                        val body = if (corruptDecoder.get() && fileName == "decoder.bin") {
                            data.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
                        } else {
                            data
                        }
                        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                            synchronized(rangeRequests) { rangeRequests += "$fileName:$rangeHeader" }
                            val start = rangeHeader.removePrefix("bytes=").substringBefore('-').toInt()
                            val slice = body.copyOfRange(start, body.size)
                            val headers = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-${body.size - 1}/${body.size}\r\nContent-Length: ${slice.size}\r\nConnection: close\r\n\r\n"
                            out.write(headers.toByteArray(Charsets.US_ASCII))
                            out.write(slice)
                        } else {
                            val headers = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            out.write(headers.toByteArray(Charsets.US_ASCII))
                            out.write(body)
                        }
                        out.flush()
                    }
                }
            }
        }

        val rootDir = Files.createTempDirectory("acpm-model-mgr-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val baseUrl = "http://127.0.0.1:$port/redirect/files"
            val urlProvider: (ModelDownloadSource, AsrModelVariant, AsrSocBundle, String) -> List<String> =
                { _, variant, bundle, fileName ->
                    listOf("$baseUrl/${variant.id}/${bundle.directory}/$fileName")
                }

            var activatedCount = 0
            val prefs = InMemoryPrefs()

            // 1. Verify corrupted payload fails SHA-256 and does not publish broken model.
            corruptDecoder.set(true)
            val failMgr = AsrModelManager(
                rootDir = rootDir,
                prefs = prefs,
                scope = scope,
                onModelActivated = { if (it != null) activatedCount++ },
                freeSpaceHeadroomBytes = 0L,
                urlProvider = urlProvider,
            )
            failMgr.startDownload(AsrModelVariant.QWEN3_ASR_0_6B, AsrSocBundle.SM8850_O3, ModelDownloadSource.HUGGINGFACE)
            val failedSnap = withTimeout(10_000) {
                failMgr.snapshot.first { it.download.phase == AsrDownloadPhase.FAILED }
            }
            assertTrue(failedSnap.download.errorMessage?.contains("SHA-256") == true)
            assertTrue(failedSnap.installed.isEmpty())
            assertNull(failedSnap.active)
            assertEquals(0, activatedCount)

            // 2. Seed a partial decoder.bin.part and verify Range resumption + redirect + SHA-256 + atomic publish.
            corruptDecoder.set(false)
            val staging = File(rootDir, "staging/qwen3-asr-0.6b/sm8850-o3").apply { mkdirs() }
            val decoderPart = payloads.getValue("decoder.bin")
            File(staging, "decoder.bin.part").writeBytes(decoderPart.copyOfRange(0, 16384))

            val mgr = AsrModelManager(
                rootDir = rootDir,
                prefs = prefs,
                scope = scope,
                onModelActivated = { if (it != null) activatedCount++ },
                freeSpaceHeadroomBytes = 0L,
                urlProvider = urlProvider,
            )
            mgr.startDownload(AsrModelVariant.QWEN3_ASR_0_6B, AsrSocBundle.SM8850_O3, ModelDownloadSource.MODELSCOPE)
            val completedSnap = withTimeout(10_000) {
                mgr.snapshot.first { it.download.phase == AsrDownloadPhase.COMPLETED }
            }
            assertEquals(1, completedSnap.installed.size)
            assertNotNull(completedSnap.active)
            assertEquals(AsrModelVariant.QWEN3_ASR_0_6B, completedSnap.active?.variant)
            assertEquals(AsrSocBundle.SM8850_O3, completedSnap.active?.bundle)
            assertEquals(1, activatedCount)
            assertTrue(rangeRequests.contains("decoder.bin:bytes=16384-"))
            assertTrue(File(completedSnap.active!!.directory, "decoder.bin").readBytes().contentEquals(decoderPart))
            assertTrue(File(completedSnap.active!!.directory, "SHA256SUMS").isFile)

            // 3. Download 1.7B, switch active, then delete active and verify fallback + cleanup.
            mgr.startDownload(AsrModelVariant.QWEN3_ASR_1_7B, AsrSocBundle.SM8850_MAGIC_V6, ModelDownloadSource.HUGGINGFACE)
            val secondSnap = withTimeout(10_000) {
                mgr.snapshot.first { it.download.phase == AsrDownloadPhase.COMPLETED && it.installed.size == 2 }
            }
            assertEquals(AsrModelVariant.QWEN3_ASR_1_7B, secondSnap.active?.variant)
            mgr.setActive(AsrModelVariant.QWEN3_ASR_0_6B, AsrSocBundle.SM8850_O3)
            assertEquals(AsrModelVariant.QWEN3_ASR_0_6B, mgr.snapshot.value.active?.variant)

            var workerStopped = false
            mgr.deleteModel(AsrModelVariant.QWEN3_ASR_0_6B, AsrSocBundle.SM8850_O3) {
                workerStopped = true
            }
            assertTrue(workerStopped)
            assertEquals(1, mgr.snapshot.value.installed.size)
            assertEquals(AsrModelVariant.QWEN3_ASR_1_7B, mgr.snapshot.value.active?.variant)
        } finally {
            running.set(false)
            scope.cancel()
            runCatching { server.close() }
            executor.shutdownNow()
            rootDir.deleteRecursively()
        }
    }

    private fun buildManifestJson(payloads: Map<String, ByteArray>): String {
        val entries = payloads.entries.joinToString(",\n") { (name, bytes) ->
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            """    "$name": { "bytes": ${bytes.size}, "sha256": "$sha" }"""
        }
        return "{\n  \"files\": {\n$entries\n  }\n}\n"
    }
}
