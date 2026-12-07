package dev.androidagent.sample

import java.net.URLEncoder

internal enum class ModelDownloadSource(
    val id: String,
    val displayEn: String,
    val displayCn: String,
) {
    MODELSCOPE("modelscope", "ModelScope", "魔搭 ModelScope"),
    HUGGINGFACE("huggingface", "Hugging Face", "Hugging Face");

    companion object {
        fun fromId(id: String?): ModelDownloadSource? = entries.firstOrNull { it.id == id }

        fun defaultForLocale(isZh: Boolean): ModelDownloadSource =
            if (isZh) MODELSCOPE else HUGGINGFACE
    }
}

internal enum class AsrModelVariant(
    val id: String,
    val displayName: String,
    val approxBytes: Long,
    val approxSizeLabel: String,
    val benchmark24sLabel: String,
    val hfRepo: String,
    val msRepo: String,
) {
    QWEN3_ASR_0_6B(
        id = "qwen3-asr-0.6b",
        displayName = "Qwen3-ASR 0.6B",
        approxBytes = 967_000_000L,
        approxSizeLabel = "~0.97 GB",
        benchmark24sLabel = "2.04 s / 24s",
        hfRepo = "Happenmasss/Qwen3-ASR-0.6B-QNN-HTP",
        msRepo = "Happenmass/Qwen3-ASR-0.6B-QNN-HTP",
    ),
    QWEN3_ASR_1_7B(
        id = "qwen3-asr-1.7b",
        displayName = "Qwen3-ASR 1.7B",
        approxBytes = 2_400_000_000L,
        approxSizeLabel = "~2.40 GB",
        benchmark24sLabel = "4.84 s / 24s",
        hfRepo = "Happenmasss/Qwen3-ASR-1.7B-QNN-HTP",
        msRepo = "Happenmass/Qwen3-ASR-1.7B-QNN-HTP",
    );

    companion object {
        fun fromId(id: String?): AsrModelVariant? = entries.firstOrNull { it.id == id }
    }
}

internal enum class AsrSocBundle(
    val directory: String,
    val socCode: String,
    val socLabel: String,
    val adrenoLabel: String,
    val hexagon: String,
    val htpArch: Int,
    val qairtVersion: String,
    val isDeviceVerified: Boolean,
) {
    SM8975_O3(
        directory = "sm8975-o3",
        socCode = "SM8975",
        socLabel = "Snapdragon 8 Elite Extreme Gen 6",
        adrenoLabel = "Adreno 860",
        hexagon = "v85",
        htpArch = 85,
        qairtVersion = "2.52.0.261104",
        isDeviceVerified = false,
    ),
    SM8950_O3(
        directory = "sm8950-o3",
        socCode = "SM8950",
        socLabel = "Snapdragon 8 Elite Gen 6",
        adrenoLabel = "Adreno 850",
        hexagon = "v85",
        htpArch = 85,
        qairtVersion = "2.52.0.261104",
        isDeviceVerified = false,
    ),
    SM8850_O3(
        directory = "sm8850-o3",
        socCode = "SM8850",
        socLabel = "Snapdragon 8 Elite Gen 5",
        adrenoLabel = "Adreno 840",
        hexagon = "v81",
        htpArch = 81,
        qairtVersion = "2.50.0.260828",
        isDeviceVerified = false,
    ),
    SM8850_MAGIC_V6(
        directory = "sm8850-magic-v6-verified",
        socCode = "SM8850",
        socLabel = "HONOR Magic V6 Verified",
        adrenoLabel = "Adreno 840",
        hexagon = "v81",
        htpArch = 81,
        qairtVersion = "2.50.0.260828",
        isDeviceVerified = true,
    ),
    SM8750_O3(
        directory = "sm8750-o3",
        socCode = "SM8750",
        socLabel = "Snapdragon 8 Elite",
        adrenoLabel = "Adreno 830",
        hexagon = "v79",
        htpArch = 79,
        qairtVersion = "2.50.0.260828",
        isDeviceVerified = false,
    ),
    SM8650_O3(
        directory = "sm8650-o3",
        socCode = "SM8650",
        socLabel = "Snapdragon 8 Gen 3",
        adrenoLabel = "Adreno 750",
        hexagon = "v75",
        htpArch = 75,
        qairtVersion = "2.50.0.260828",
        isDeviceVerified = false,
    );

    val runtimeKey: String get() = "$qairtVersion-$hexagon"

    companion object {
        fun fromDirectory(directory: String?): AsrSocBundle? = entries.firstOrNull { it.directory == directory }
    }
}

internal object AsrModelCatalog {
    val requiredModelFiles: Set<String> = setOf(
        "audio_cnn.bin",
        "audio_window.bin",
        "decoder.bin",
        "embedding-scales.f32",
        "embedding.int8",
        "mel_filters.f32",
        "prompt_auto_prefix.i32",
        "prompt_auto_suffix.i32",
        "prompt_en_prefix.i32",
        "prompt_en_suffix.i32",
        "prompt_ja_prefix.i32",
        "prompt_ja_suffix.i32",
        "prompt_pt_prefix.i32",
        "prompt_pt_suffix.i32",
        "prompt_zh_prefix.i32",
        "prompt_zh_suffix.i32",
        "token_bytes.bin",
        "token_offsets.i32",
    )

    fun fileUrls(
        source: ModelDownloadSource,
        variant: AsrModelVariant,
        bundle: AsrSocBundle,
        fileName: String,
    ): List<String> {
        val path = "${bundle.directory}/$fileName"
        return when (source) {
            ModelDownloadSource.HUGGINGFACE -> listOf(
                "https://huggingface.co/${variant.hfRepo}/resolve/main/$path",
            )
            ModelDownloadSource.MODELSCOPE -> listOf(
                "https://modelscope.cn/models/${variant.msRepo}/resolve/master/$path",
                "https://modelscope.cn/api/v1/models/${variant.msRepo}/repo?Revision=master&FilePath=${
                    URLEncoder.encode(path, Charsets.UTF_8.name())
                }",
            )
        }
    }
}
