package dev.androidagent.sample

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class DeviceHardwareInfo(
    val gpuRenderer: String,
    val gpuVendor: String,
    val socModel: String,
    val socManufacturer: String,
    val boardPlatform: String,
    val hardware: String,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val totalRamBytes: Long,
    val availableStorageBytes: Long,
    val pageSizeBytes: Long,
    val isArm64: Boolean,
    val sdkInt: Int,
)

internal data class HardwareRecommendation(
    val supported: Boolean,
    val unsupportedReasonEn: String?,
    val unsupportedReasonCn: String?,
    val recommendedBundle: AsrSocBundle?,
    val recommendedVariant: AsrModelVariant?,
    val matchBasis: String?,
    val reasonEn: String,
    val reasonCn: String,
)

internal object DeviceGpuAdvisor {
    private const val GB = 1024L * 1024L * 1024L
    private const val FLAGSHIP_RAM_THRESHOLD_BYTES = 14L * GB
    private val adrenoRegex = Regex("""Adreno\s*(?:\(TM\)\s*)?(\d{3,4})""", RegexOption.IGNORE_CASE)
    private val socCodeRegex = Regex("""\b(SM8975|SM8950|SM8850|SM8750|SM8650)(?:[A-Z0-9_-]*)\b""", RegexOption.IGNORE_CASE)

    @Volatile
    private var cachedStaticInfo: DeviceHardwareInfo? = null

    suspend fun probe(context: Context): DeviceHardwareInfo = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val storageBytes = runCatching { app.noBackupFilesDir.usableSpace }.getOrDefault(0L)
        cachedStaticInfo?.let { return@withContext it.copy(availableStorageBytes = storageBytes) }

        val (renderer, vendor) = queryGpuInfo()
        val socFromBuild = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.orEmpty().trim() else ""
        val socManufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.orEmpty().trim() else ""
        val socFromProp = systemProperty("ro.soc.model")
        val socModel = socFromBuild.ifEmpty { socFromProp }
        val boardPlatform = systemProperty("ro.board.platform").ifEmpty { Build.BOARD.orEmpty().trim() }
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memInfo) }
        val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(4096L)

        DeviceHardwareInfo(
            gpuRenderer = renderer,
            gpuVendor = vendor,
            socModel = socModel,
            socManufacturer = socManufacturer,
            boardPlatform = boardPlatform,
            hardware = Build.HARDWARE.orEmpty().trim(),
            manufacturer = Build.MANUFACTURER.orEmpty().trim(),
            brand = Build.BRAND.orEmpty().trim(),
            model = Build.MODEL.orEmpty().trim(),
            totalRamBytes = memInfo.totalMem,
            availableStorageBytes = storageBytes,
            pageSizeBytes = pageSize,
            isArm64 = Build.SUPPORTED_ABIS.contains("arm64-v8a"),
            sdkInt = Build.VERSION.SDK_INT,
        ).also { cachedStaticInfo = it }
    }

    fun recommend(info: DeviceHardwareInfo): HardwareRecommendation {
        val isEmulator = info.hardware in setOf("ranchu", "goldfish") ||
            info.gpuRenderer.contains("Emulator", ignoreCase = true) ||
            info.gpuRenderer.contains("SwiftShader", ignoreCase = true) ||
            info.gpuRenderer.contains("llvmpipe", ignoreCase = true)

        if (!info.isArm64 || info.sdkInt < 31 || info.pageSizeBytes != 4096L || isEmulator) {
            val (en, cn) = when {
                isEmulator -> "Android emulator does not provide Qualcomm Hexagon HTP." to
                    "当前为模拟器环境，不提供高通 Hexagon HTP。"
                !info.isArm64 -> "Requires an ARM64 (arm64-v8a) Android device." to
                    "需要 ARM64 (arm64-v8a) 安卓设备。"
                info.sdkInt < 31 -> "Requires Android 12 (API 31) or newer." to
                    "需要 Android 12（API 31）及以上系统。"
                else -> "Requires a 4 KiB memory page size kernel." to
                    "需要 4 KiB 内存页大小的内核。"
            }
            return HardwareRecommendation(
                supported = false,
                unsupportedReasonEn = en,
                unsupportedReasonCn = cn,
                recommendedBundle = null,
                recommendedVariant = null,
                matchBasis = null,
                reasonEn = en,
                reasonCn = cn,
            )
        }

        val socFromField = parseSocCode(info.socModel)
        val socFromGpu = parseAdrenoToSoc(info.gpuRenderer, socFromField)
        val socFromBoard = parseBoardToSoc(info.boardPlatform)

        val matchedSoc = socFromField ?: socFromGpu ?: socFromBoard
        if (matchedSoc == null) {
            val gpuDesc = info.gpuRenderer.ifBlank { "Unknown GPU" }
            val socDesc = info.socModel.ifBlank { info.boardPlatform.ifBlank { "Unknown SoC" } }
            return HardwareRecommendation(
                supported = false,
                unsupportedReasonEn = "No prebuilt QNN/HTP package matches $gpuDesc ($socDesc).",
                unsupportedReasonCn = "暂未发现匹配 $gpuDesc（$socDesc）的预编译 QNN/HTP 模型包。",
                recommendedBundle = null,
                recommendedVariant = null,
                matchBasis = null,
                reasonEn = "Supported SoCs: SM8650, SM8750, SM8850, SM8950, SM8975. You can still manually choose a bundle if compatible.",
                reasonCn = "当前支持 SM8650 / SM8750 / SM8850 / SM8950 / SM8975；如确认硬件兼容也可手动选择。",
            )
        }

        val matchBasis = when {
            socFromGpu != null && socFromField == socFromGpu -> "GPU + SoC"
            socFromGpu != null && socFromField == null -> "GPU"
            socFromField != null -> "SoC"
            else -> "Board"
        }

        val bundle = resolveBundle(matchedSoc, info)
        val highRam = info.totalRamBytes >= FLAGSHIP_RAM_THRESHOLD_BYTES
        val variant = if (bundle.htpArch >= 81 && highRam) {
            AsrModelVariant.QWEN3_ASR_1_7B
        } else {
            AsrModelVariant.QWEN3_ASR_0_6B
        }

        val gpuLabel = info.gpuRenderer.ifBlank { bundle.adrenoLabel }
        val ramGb = if (info.totalRamBytes > 0) String.format(java.util.Locale.ROOT, "%.1f GB", info.totalRamBytes.toDouble() / GB) else "—"
        val (reasonEn, reasonCn) = if (variant == AsrModelVariant.QWEN3_ASR_1_7B) {
            "Matched $gpuLabel → ${bundle.socCode} (${bundle.hexagon.uppercase()}, QAIRT ${bundle.qairtVersion}). " +
                "With $ramGb RAM, 1.7B (~2.40 GB, 4.84 s / 24s) is recommended for higher accuracy; 0.6B is also available for fastest speed." to
                "检测到 $gpuLabel → 匹配 ${bundle.socCode}（Hexagon ${bundle.hexagon.uppercase()}，QAIRT ${bundle.qairtVersion}）。" +
                "设备内存 $ramGb 充足，推荐高精度 1.7B 版本（~2.40 GB，24 秒音频约 4.84 秒）；也可选择 0.6B 追求极致速度。"
        } else {
            "Matched $gpuLabel → ${bundle.socCode} (${bundle.hexagon.uppercase()}, QAIRT ${bundle.qairtVersion}). " +
                "0.6B (~0.97 GB, 2.04 s / 24s) is recommended for fast latency and compact footprint; 1.7B is also available." to
                "检测到 $gpuLabel → 匹配 ${bundle.socCode}（Hexagon ${bundle.hexagon.uppercase()}，QAIRT ${bundle.qairtVersion}）。" +
                "推荐轻量高速 0.6B 版本（~0.97 GB，24 秒音频约 2.04 秒）；如需更高准确率可选 1.7B。"
        }

        return HardwareRecommendation(
            supported = true,
            unsupportedReasonEn = null,
            unsupportedReasonCn = null,
            recommendedBundle = bundle,
            recommendedVariant = variant,
            matchBasis = matchBasis,
            reasonEn = reasonEn,
            reasonCn = reasonCn,
        )
    }

    private fun resolveBundle(socCode: String, info: DeviceHardwareInfo): AsrSocBundle = when (socCode) {
        "SM8975" -> AsrSocBundle.SM8975_O3
        "SM8950" -> AsrSocBundle.SM8950_O3
        "SM8850" -> if (isHonorMagicV6(info)) AsrSocBundle.SM8850_MAGIC_V6 else AsrSocBundle.SM8850_O3
        "SM8750" -> AsrSocBundle.SM8750_O3
        "SM8650" -> AsrSocBundle.SM8650_O3
        else -> AsrSocBundle.SM8850_O3
    }

    private fun isHonorMagicV6(info: DeviceHardwareInfo): Boolean {
        val isHonor = info.manufacturer.contains("HONOR", ignoreCase = true) ||
            info.brand.contains("HONOR", ignoreCase = true)
        if (!isHonor) return false
        return info.model.startsWith("PNM-", ignoreCase = true) ||
            info.model.contains("Magic V6", ignoreCase = true) ||
            info.model.contains("MagicV6", ignoreCase = true)
    }

    private fun parseSocCode(raw: String): String? {
        val match = socCodeRegex.find(raw.trim()) ?: return null
        return match.groupValues[1].uppercase()
    }

    private fun parseAdrenoToSoc(renderer: String, socHint: String?): String? {
        val number = adrenoRegex.find(renderer)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        return when (number) {
            750 -> "SM8650"
            830 -> "SM8750"
            840 -> "SM8850"
            860 -> "SM8975"
            850, 855 -> if (socHint == "SM8975") "SM8975" else "SM8950"
            else -> null
        }
    }

    private fun parseBoardToSoc(board: String): String? = when (board.trim().lowercase()) {
        "pineapple" -> "SM8650"
        "sun" -> "SM8750"
        "canoe" -> "SM8850"
        else -> null
    }

    private fun queryGpuInfo(): Pair<String, String> {
        val egl = queryEglRenderer()
        if (egl.first.isNotBlank()) return egl
        val sysfs = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpu_model").takeIf(File::canRead)?.readText()?.trim() }
            .getOrNull().orEmpty()
        return sysfs to if (sysfs.contains("Adreno", ignoreCase = true)) "Qualcomm" else ""
    }

    private fun queryEglRenderer(): Pair<String, String> {
        var display = EGL14.EGL_NO_DISPLAY
        var surface = EGL14.EGL_NO_SURFACE
        var context = EGL14.EGL_NO_CONTEXT
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return "" to ""
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "" to ""
            val configAttrs = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                return "" to ""
            }
            val pbufferAttrs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], pbufferAttrs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return "" to ""
            val contextAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttrs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return "" to ""
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return "" to ""
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty().trim()
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty().trim()
            renderer to vendor
        } catch (_: Throwable) {
            "" to ""
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun systemProperty(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        clazz.getMethod("get", String::class.java, String::class.java).invoke(null, key, "") as? String
    }.getOrNull().orEmpty().trim()
}
