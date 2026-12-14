package com.sentinel.recorder.download

import com.sentinel.recorder.logging.SentinelLogger
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ModelFileSpec(
    val remotePath: String,
    val localRelPath: String,
    val sizeBytes: Long,
    val sha256: String = "",
    val fallbackUrls: List<String> = emptyList(),
)

@Serializable
data class DownloadableModelSpec(
    val id: String,
    val category: String,
    val nameEn: String = "",
    val nameZh: String = "",
    val descriptionEn: String = "",
    val descriptionZh: String = "",
    val hfRepo: String,
    val targetDir: String = "",
    val recommended: Boolean = false,
    val ramHintMb: Int = 0,
    val files: List<ModelFileSpec>,
) {
    val totalSizeBytes: Long
        get() = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

@Serializable
data class RemoteModelManifest(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val models: List<DownloadableModelSpec> = emptyList(),
)

object ModelCatalog {

    private const val TAG = "ModelCatalog"
    private val SAFE_MODEL_ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")

    const val VAD = "VAD"
    const val ASR = "ASR"
    const val SPEAKER_EMBEDDING = "SPEAKER_EMBEDDING"
    const val SPEAKER_SEGMENTATION = "SPEAKER_SEGMENTATION"

    val recommendedStarterPackIds: List<String> = listOf("silero-vad", "sense-voice")

    private val manifestJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    val builtInModels: List<DownloadableModelSpec> = listOf(
        DownloadableModelSpec(
            id = "silero-vad",
            category = VAD,
            nameEn = "Silero VAD v5",
            nameZh = "Silero VAD v5 语音活动检测",
            descriptionEn = "Lightweight and accurate voice activity detection model (recommended default).",
            descriptionZh = "轻量级高精度语音活动检测模型，CPU 占用极低（推荐默认）。",
            hfRepo = "csukuangfj/vad",
            targetDir = "",
            recommended = true,
            ramHintMb = 16,
            files = listOf(
                ModelFileSpec(
                    remotePath = "silero_vad.onnx",
                    localRelPath = "silero_vad.onnx",
                    sizeBytes = 1_807_522L,
                    sha256 = "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28",
                    fallbackUrls = emptyList(),
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "ten-vad",
            category = VAD,
            nameEn = "TEN VAD",
            nameZh = "TEN VAD 实时语音检测",
            descriptionEn = "Ultra-low-latency frame-level voice activity detector.",
            descriptionZh = "超低延迟轻量帧级语音活动检测模型，适合高灵敏度切分。",
            hfRepo = "TEN-framework/ten-vad",
            targetDir = "",
            recommended = false,
            ramHintMb = 12,
            files = listOf(
                ModelFileSpec(
                    remotePath = "src/onnx_model/ten-vad.onnx",
                    localRelPath = "ten-vad.onnx",
                    sizeBytes = 315_449L,
                    sha256 = "e10b98a0cab1c98e847fbdda14cb3d45a38336d47535a3f63a0fb6c4e0f4cdf4",
                    fallbackUrls = emptyList(),
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "sense-voice",
            category = ASR,
            nameEn = "SenseVoice Small (INT8)",
            nameZh = "SenseVoice 多语种识别 (INT8)",
            descriptionEn = "Fast multilingual ASR supporting Chinese, English, Japanese, Korean, and Cantonese.",
            descriptionZh = "高速多语种离线识别（中/英/日/韩/粤），手机端性价比最高（推荐）。",
            hfRepo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
            targetDir = "sense-voice",
            recommended = true,
            ramHintMb = 420,
            files = listOf(
                ModelFileSpec(
                    remotePath = "model.int8.onnx",
                    localRelPath = "sense-voice/model.int8.onnx",
                    sizeBytes = 239_233_841L,
                    sha256 = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
                ),
                ModelFileSpec(
                    remotePath = "tokens.txt",
                    localRelPath = "sense-voice/tokens.txt",
                    sizeBytes = 315_894L,
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "funasr-nano",
            category = ASR,
            nameEn = "Fun-ASR-Nano-2512 (INT8)",
            nameZh = "Fun-ASR-Nano 高精度大模型 (INT8)",
            descriptionEn = "High-accuracy LLM-based speech recognition for complex Chinese/English contexts.",
            descriptionZh = "基于 Qwen3-0.6B 的端侧语音大模型，复杂中英文与专业术语准确率更高。",
            hfRepo = "csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30",
            targetDir = "funasr-nano",
            recommended = false,
            ramHintMb = 1_600,
            files = listOf(
                ModelFileSpec(
                    remotePath = "encoder_adaptor.int8.onnx",
                    localRelPath = "funasr-nano/encoder_adaptor.int8.onnx",
                    sizeBytes = 237_792_748L,
                    sha256 = "f36dea2e30fbc33b5db1d7a7265cc976c5e5586c77b042d5adb1ad27c72db422",
                ),
                ModelFileSpec(
                    remotePath = "llm.int8.onnx",
                    localRelPath = "funasr-nano/llm.int8.onnx",
                    sizeBytes = 600_356_593L,
                    sha256 = "dfbf9aa3be41bccc257587f151e15c63fbe1b549f2b517f5ccd5bdce3bf4322a",
                ),
                ModelFileSpec(
                    remotePath = "embedding.int8.onnx",
                    localRelPath = "funasr-nano/embedding.int8.onnx",
                    sizeBytes = 155_584_380L,
                    sha256 = "95e61cd0c9c3b9543339a4cf973c95c116815e745ccc1e0285cbd81f76d18644",
                ),
                ModelFileSpec(
                    remotePath = "Qwen3-0.6B/merges.txt",
                    localRelPath = "funasr-nano/Qwen3-0.6B/merges.txt",
                    sizeBytes = 1_671_853L,
                ),
                ModelFileSpec(
                    remotePath = "Qwen3-0.6B/tokenizer.json",
                    localRelPath = "funasr-nano/Qwen3-0.6B/tokenizer.json",
                    sizeBytes = 11_422_654L,
                    sha256 = "aeb13307a71acd8fe81861d94ad54ab689df773318809eed3cbe794b4492dae4",
                ),
                ModelFileSpec(
                    remotePath = "Qwen3-0.6B/vocab.json",
                    localRelPath = "funasr-nano/Qwen3-0.6B/vocab.json",
                    sizeBytes = 2_776_833L,
                    sha256 = "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910",
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "qwen3-asr",
            category = ASR,
            nameEn = "Qwen3-ASR 0.6B (INT8)",
            nameZh = "Qwen3-ASR 0.6B 语音识别 (INT8)",
            descriptionEn = "Qwen3-0.6B encoder-decoder ASR model with strong multilingual and noise robustness.",
            descriptionZh = "通义千问 Qwen3-0.6B 语音识别模型，抗噪与长句语义理解能力出色。",
            hfRepo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            targetDir = "qwen3-asr",
            recommended = false,
            ramHintMb = 1_800,
            files = listOf(
                ModelFileSpec(
                    remotePath = "conv_frontend.onnx",
                    localRelPath = "qwen3-asr/conv_frontend.onnx",
                    sizeBytes = 44_148_281L,
                    sha256 = "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e",
                ),
                ModelFileSpec(
                    remotePath = "encoder.int8.onnx",
                    localRelPath = "qwen3-asr/encoder.int8.onnx",
                    sizeBytes = 182_491_662L,
                    sha256 = "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9",
                ),
                ModelFileSpec(
                    remotePath = "decoder.int8.onnx",
                    localRelPath = "qwen3-asr/decoder.int8.onnx",
                    sizeBytes = 755_914_231L,
                    sha256 = "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771",
                ),
                ModelFileSpec(
                    remotePath = "tokenizer/merges.txt",
                    localRelPath = "qwen3-asr/tokenizer/merges.txt",
                    sizeBytes = 1_671_853L,
                ),
                ModelFileSpec(
                    remotePath = "tokenizer/tokenizer_config.json",
                    localRelPath = "qwen3-asr/tokenizer/tokenizer_config.json",
                    sizeBytes = 12_487L,
                ),
                ModelFileSpec(
                    remotePath = "tokenizer/vocab.json",
                    localRelPath = "qwen3-asr/tokenizer/vocab.json",
                    sizeBytes = 2_776_833L,
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "speaker-eres2netv2",
            category = SPEAKER_EMBEDDING,
            nameEn = "3D-Speaker ERes2NetV2",
            nameZh = "3D-Speaker ERes2NetV2 声纹提取",
            descriptionEn = "High-precision Mandarin speaker embedding model for voiceprint matching.",
            descriptionZh = "200k 中文高精度声纹特征提取模型，用于说话人聚类与声纹库匹配。",
            hfRepo = "csukuangfj/speaker-embedding-models",
            targetDir = "speaker",
            recommended = false,
            ramHintMb = 140,
            files = listOf(
                ModelFileSpec(
                    remotePath = "3dspeaker_speech_eres2netv2_sv_zh-cn_16k-common.onnx",
                    localRelPath = "speaker/eres2netv2.onnx",
                    sizeBytes = 71_441_527L,
                    sha256 = "eda0bf86422a9725a3523d5a1d3d75dedf340664e0ba65cfc1c7b2a78b6cf0b5",
                    fallbackUrls = listOf(
                        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2netv2_sv_zh-cn_16k-common.onnx",
                    ),
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "speaker-campplus",
            category = SPEAKER_EMBEDDING,
            nameEn = "3D-Speaker CAM++",
            nameZh = "3D-Speaker CAM++ 轻量声纹",
            descriptionEn = "Compact bilingual (CN/EN) speaker embedding model with fast inference.",
            descriptionZh = "轻量级中英双语声纹提取模型，体积更小、推理更快。",
            hfRepo = "csukuangfj/speaker-embedding-models",
            targetDir = "speaker",
            recommended = false,
            ramHintMb = 80,
            files = listOf(
                ModelFileSpec(
                    remotePath = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
                    localRelPath = "speaker/campplus.onnx",
                    sizeBytes = 28_281_165L,
                    sha256 = "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
                    fallbackUrls = listOf(
                        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
                    ),
                ),
            ),
        ),
        DownloadableModelSpec(
            id = "speaker-pyannote-seg",
            category = SPEAKER_SEGMENTATION,
            nameEn = "Pyannote Segmentation 3.0 (INT8)",
            nameZh = "Pyannote 说话人分割模型 (INT8)",
            descriptionEn = "Speaker diarization segmentation model for multi-speaker turn splitting.",
            descriptionZh = "用于多说话人交替对话精细分段（Diarization 模式必需）。",
            hfRepo = "csukuangfj/sherpa-onnx-pyannote-segmentation-3-0",
            targetDir = "speaker",
            recommended = false,
            ramHintMb = 48,
            files = listOf(
                ModelFileSpec(
                    remotePath = "model.int8.onnx",
                    localRelPath = "speaker/segmentation.onnx",
                    sizeBytes = 1_540_506L,
                    sha256 = "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d",
                ),
            ),
        ),
    )

    fun findById(
        id: String,
        models: List<DownloadableModelSpec> = builtInModels,
    ): DownloadableModelSpec? = models.firstOrNull { it.id == id }

    fun isInstalled(modelsRoot: File, spec: DownloadableModelSpec): Boolean {
        if (spec.files.isEmpty()) return false
        return spec.files.all { fileSpec ->
            val target = resolveSafeModelFile(modelsRoot, fileSpec.localRelPath) ?: return@all false
            if (!target.exists() || !target.isFile) return@all false
            val len = target.length()
            if (len <= 0L) return@all false
            if (fileSpec.sizeBytes > 0L && len != fileSpec.sizeBytes) return@all false
            true
        }
    }

    fun resolveSafeModelFile(modelsRoot: File, localRelPath: String): File? {
        val trimmed = localRelPath.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed.startsWith("/")) return null
        val segments = trimmed.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return File(modelsRoot, trimmed)
    }

    fun mergeWithRemoteManifest(
        remoteJson: String,
        baseModels: List<DownloadableModelSpec> = builtInModels,
    ): List<DownloadableModelSpec> {
        if (remoteJson.isBlank()) return baseModels
        return try {
            val manifest = manifestJson.decodeFromString<RemoteModelManifest>(remoteJson)
            if (manifest.schemaVersion <= 0 || manifest.models.isEmpty()) {
                return baseModels
            }
            val validRemote = manifest.models.filter { isValidModelSpec(it) }
            if (validRemote.isEmpty()) return baseModels

            val remoteById = validRemote.associateBy { it.id }
            val merged = mutableListOf<DownloadableModelSpec>()
            val seenIds = mutableSetOf<String>()
            for (base in baseModels) {
                val override = remoteById[base.id]
                merged.add(if (override != null) mergeSpec(base, override) else base)
                seenIds.add(base.id)
            }
            for (extra in validRemote) {
                if (seenIds.add(extra.id)) {
                    merged.add(
                        extra.copy(
                            category = extra.category.uppercase(),
                            nameEn = extra.nameEn.ifBlank { extra.id },
                            nameZh = extra.nameZh.ifBlank { extra.nameEn.ifBlank { extra.id } },
                        ),
                    )
                }
            }
            merged
        } catch (t: Throwable) {
            SentinelLogger.w(TAG, "Failed to parse remote models-manifest.json, using built-in catalog", t)
            baseModels
        }
    }

    private fun mergeSpec(
        base: DownloadableModelSpec,
        remote: DownloadableModelSpec,
    ): DownloadableModelSpec {
        val baseFilesByRelPath = base.files.associateBy { it.localRelPath }
        val baseFilesByRemotePath = base.files.associateBy { it.remotePath }
        val mergedFiles = remote.files.map { rf ->
            val bf = baseFilesByRelPath[rf.localRelPath] ?: baseFilesByRemotePath[rf.remotePath]
            val trimmedRemoteSha = rf.sha256.trim()
            val validRemoteSha = trimmedRemoteSha.takeIf { SHA256_HEX_REGEX.matches(it) }?.lowercase()
            if (bf == null) {
                rf.copy(sha256 = validRemoteSha.orEmpty())
            } else {
                rf.copy(
                    sizeBytes = if (rf.sizeBytes > 0L) rf.sizeBytes else bf.sizeBytes,
                    sha256 = validRemoteSha ?: bf.sha256,
                    fallbackUrls = rf.fallbackUrls.ifEmpty { bf.fallbackUrls },
                )
            }
        }
        return remote.copy(
            category = remote.category.ifBlank { base.category }.uppercase(),
            nameEn = remote.nameEn.ifBlank { base.nameEn },
            nameZh = remote.nameZh.ifBlank { base.nameZh },
            descriptionEn = remote.descriptionEn.ifBlank { base.descriptionEn },
            descriptionZh = remote.descriptionZh.ifBlank { base.descriptionZh },
            targetDir = remote.targetDir.ifBlank { base.targetDir },
            ramHintMb = if (remote.ramHintMb > 0) remote.ramHintMb else base.ramHintMb,
            files = mergedFiles,
        )
    }

    private fun isValidModelSpec(spec: DownloadableModelSpec): Boolean {
        if (!SAFE_MODEL_ID_REGEX.matches(spec.id) || spec.id.contains("..")) return false
        if (spec.hfRepo.isBlank() || spec.files.isEmpty()) return false
        return spec.files.all { file ->
            file.remotePath.isNotBlank() &&
                resolveSafeModelFile(File("."), file.localRelPath) != null
        }
    }
}
