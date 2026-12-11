package com.sentinel.recorder.asr

import com.sentinel.recorder.config.AppConfigStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelScannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun scan_emptyOrMissingModelsDir_returnsEmptyLists() {
        val baseDir = tempFolder.newFolder("missing-models-base")
        val missingResult = ModelScanner.scan(baseDir)
        assertEquals(File(baseDir, "models"), missingResult.modelsDir)
        assertTrue(missingResult.vadModels.isEmpty())
        assertTrue(missingResult.asrModels.isEmpty())

        val modelsDir = File(baseDir, "models").apply { mkdirs() }
        val emptyResult = ModelScanner.scan(baseDir)
        assertEquals(modelsDir, emptyResult.modelsDir)
        assertTrue(emptyResult.vadModels.isEmpty())
        assertTrue(emptyResult.asrModels.isEmpty())
    }

    @Test
    fun scan_discoversSileroTenSenseVoiceAndParaformer() {
        val baseDir = tempFolder.newFolder("full-models-base")
        val modelsDir = File(baseDir, "models").apply { mkdirs() }

        val sileroFile = File(modelsDir, "silero_vad.onnx").apply { writeBytes(ByteArray(128) { 1 }) }
        val tenFile = File(modelsDir, "ten-vad.onnx").apply { writeBytes(ByteArray(256) { 2 }) }

        val senseVoiceDir = File(modelsDir, "sense-voice").apply { mkdirs() }
        val svModel = File(senseVoiceDir, "model.int8.onnx").apply { writeBytes(ByteArray(1000) { 3 }) }
        val svTokens = File(senseVoiceDir, "tokens.txt").apply { writeText("a 0\nb 1\n") }

        val paraformerDir = File(modelsDir, "paraformer-zh").apply { mkdirs() }
        val pfModel = File(paraformerDir, "model.onnx").apply { writeBytes(ByteArray(2000) { 4 }) }
        val pfTokens = File(paraformerDir, "tokens.txt").apply { writeText("c 0\nd 1\n") }

        // Incomplete / invalid directories should be skipped.
        val missingTokensDir = File(modelsDir, "incomplete-no-tokens").apply { mkdirs() }
        File(missingTokensDir, "model.int8.onnx").writeBytes(ByteArray(64) { 5 })

        val emptyModelDir = File(modelsDir, "empty-model").apply { mkdirs() }
        File(emptyModelDir, "model.int8.onnx").createNewFile()
        File(emptyModelDir, "tokens.txt").writeText("x 0\n")

        val scanned = ModelScanner.scan(baseDir)

        assertEquals(2, scanned.vadModels.size)
        val silero = scanned.vadModels.first { it.type == "silero" }
        assertEquals("Silero VAD v5", silero.displayName)
        assertEquals("silero_vad.onnx", silero.fileName)
        assertEquals(sileroFile.absolutePath, silero.filePath)
        assertEquals(128L, silero.sizeBytes)

        val ten = scanned.vadModels.first { it.type == "ten" }
        assertEquals("TEN VAD", ten.displayName)
        assertEquals("ten-vad.onnx", ten.fileName)
        assertEquals(tenFile.absolutePath, ten.filePath)
        assertEquals(256L, ten.sizeBytes)

        assertEquals(2, scanned.asrModels.size)
        val paraformer = scanned.asrModels.first { it.dirName == "paraformer-zh" }
        assertEquals("paraformer", paraformer.modelType)
        assertEquals(pfModel.absolutePath, paraformer.modelFilePath)
        assertEquals(pfTokens.absolutePath, paraformer.tokensPath)
        assertEquals(pfModel.length() + pfTokens.length(), paraformer.totalSizeBytes)

        val senseVoice = scanned.asrModels.first { it.dirName == "sense-voice" }
        assertEquals("sense_voice", senseVoice.modelType)
        assertEquals(svModel.absolutePath, senseVoice.modelFilePath)
        assertEquals(svTokens.absolutePath, senseVoice.tokensPath)
        assertEquals(svModel.length() + svTokens.length(), senseVoice.totalSizeBytes)
    }

    @Test
    fun scan_prefersInt8ModelOverFp32Model_andModelFilesCheckSupportsCustomDir() {
        val baseDir = tempFolder.newFolder("prefer-int8-base")
        val modelsDir = File(baseDir, "models").apply { mkdirs() }
        File(modelsDir, "ten-vad.onnx").writeBytes(ByteArray(64) { 1 })

        val dualDir = File(modelsDir, "paraformer-bilingual").apply { mkdirs() }
        val int8File = File(dualDir, "model.int8.onnx").apply { writeBytes(ByteArray(500) { 2 }) }
        val fp32File = File(dualDir, "model.onnx").apply { writeBytes(ByteArray(1500) { 3 }) }
        val tokensFile = File(dualDir, "tokens.txt").apply { writeText("tok 0\n") }

        val scanned = ModelScanner.scan(baseDir)
        assertEquals(1, scanned.asrModels.size)
        val asr = scanned.asrModels.single()
        assertEquals("paraformer", asr.modelType)
        assertEquals(int8File.absolutePath, asr.modelFilePath)
        assertEquals(int8File.length() + fp32File.length() + tokensFile.length(), asr.totalSizeBytes)

        val checkReady = ModelFiles.check(baseDir, vadModelType = "ten", asrModelDir = "paraformer-bilingual")
        assertTrue(checkReady.isReady)
        assertEquals(int8File.absolutePath, checkReady.asrModelPath)
        assertEquals(tokensFile.absolutePath, checkReady.tokensPath)

        val checkMissing = ModelFiles.check(baseDir, vadModelType = "ten", asrModelDir = "non-existent")
        assertFalse(checkMissing.isReady)
        assertTrue(checkMissing.missingDescriptions.any { it.contains("models/non-existent/") })
    }

    @Test
    fun appConfigStore_loadsV1ConfigMissingAsrFieldsWithDefaults() {
        val configFile = File(tempFolder.newFolder("config-v1"), "config.json")
        configFile.writeText(
            """
            {
              "vadModelType": "ten",
              "vadThreshold": 0.42,
              "preRollMs": 1200,
              "softMinDurationMs": 14000,
              "softSilenceMs": 900,
              "hardMaxDurationMs": 28000,
              "hardOverlapMs": 400,
              "shortSilenceMs": 3500,
              "asrNumThreads": 3,
              "keepAudio": false,
              "autoStartOnBoot": true,
              "serverUrl": "https://example.com",
              "authToken": "secret",
              "legacyUnusedField": 123
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )

        val loaded = AppConfigStore(configFile).load()
        assertEquals("ten", loaded.vadModelType)
        assertEquals(0.42f, loaded.vadThreshold, 0.0001f)
        assertEquals(3, loaded.asrNumThreads)
        assertFalse(loaded.keepAudio)
        assertTrue(loaded.autoStartOnBoot)
        assertEquals("sense-voice", loaded.asrModelDir)
        assertEquals("sense_voice", loaded.asrModelType)
    }

    @Test
    fun scan_discoversQwen3AsrDir_andModelFilesCheckPasses() {
        val baseDir = tempFolder.newFolder("qwen3-models-base")
        val modelsDir = File(baseDir, "models").apply { mkdirs() }
        File(modelsDir, "silero_vad.onnx").writeBytes(ByteArray(128) { 1 })

        val qwenDir = File(modelsDir, "qwen3-asr").apply { mkdirs() }
        File(qwenDir, "conv_frontend.onnx").writeBytes(ByteArray(200) { 2 })
        File(qwenDir, "encoder.int8.onnx").writeBytes(ByteArray(300) { 3 })
        File(qwenDir, "decoder.int8.onnx").writeBytes(ByteArray(400) { 4 })
        val tokDir = File(qwenDir, "tokenizer").apply { mkdirs() }
        File(tokDir, "vocab.json").writeText("{}")

        val scanned = ModelScanner.scan(baseDir)
        assertEquals(1, scanned.asrModels.size)
        val qwen = scanned.asrModels.single()
        assertEquals("qwen3-asr", qwen.dirName)
        assertEquals(ModelScanner.ASR_TYPE_QWEN3, qwen.modelType)
        assertTrue(qwen.displayName.contains("Qwen3-ASR INT8"))

        val check = ModelFiles.check(baseDir, vadModelType = "silero", asrModelDir = "qwen3-asr")
        assertTrue(check.isReady)
        assertEquals(qwenDir.absolutePath, check.asrModelPath)
        assertEquals(tokDir.absolutePath, check.tokensPath)
    }

    @Test
    fun scan_discoversFunAsrNanoDir_andModelFilesCheckPasses() {
        val baseDir = tempFolder.newFolder("funasr-models-base")
        val modelsDir = File(baseDir, "models").apply { mkdirs() }
        File(modelsDir, "silero_vad.onnx").writeBytes(ByteArray(128) { 1 })

        val funDir = File(modelsDir, "funasr-nano").apply { mkdirs() }
        File(funDir, "encoder_adaptor.int8.onnx").writeBytes(ByteArray(200) { 2 })
        File(funDir, "llm.int8.onnx").writeBytes(ByteArray(500) { 3 })
        File(funDir, "embedding.int8.onnx").writeBytes(ByteArray(300) { 4 })
        val tokDir = File(funDir, "Qwen3-0.6B").apply { mkdirs() }
        File(tokDir, "tokenizer.json").writeText("{}")

        val scanned = ModelScanner.scan(baseDir)
        assertEquals(1, scanned.asrModels.size)
        val funAsr = scanned.asrModels.single()
        assertEquals("funasr-nano", funAsr.dirName)
        assertEquals(ModelScanner.ASR_TYPE_FUNASR_NANO, funAsr.modelType)
        assertTrue(funAsr.displayName.contains("Fun-ASR-Nano INT8"))

        val check = ModelFiles.check(baseDir, vadModelType = "silero", asrModelDir = "funasr-nano")
        assertTrue(check.isReady)
        assertEquals(funDir.absolutePath, check.asrModelPath)
        assertEquals(tokDir.absolutePath, check.tokensPath)
        assertEquals(ModelScanner.ASR_TYPE_FUNASR_NANO, check.resolvedAsrModelType)
    }

    @Test
    fun modelFiles_rejectsEmptyTokenizerDir_andSkipsZeroByteInt8ForValidFp32() {
        val baseDir = tempFolder.newFolder("edge-case-models")
        val modelsDir = File(baseDir, "models").apply { mkdirs() }
        File(modelsDir, "silero_vad.onnx").writeBytes(ByteArray(128) { 1 })

        // Empty tokenizer dir must fail check & scan
        val emptyTokDir = File(modelsDir, "qwen3-empty-tok").apply { mkdirs() }
        File(emptyTokDir, "conv_frontend.onnx").writeBytes(ByteArray(100) { 2 })
        File(emptyTokDir, "encoder.int8.onnx").writeBytes(ByteArray(100) { 3 })
        File(emptyTokDir, "decoder.int8.onnx").writeBytes(ByteArray(100) { 4 })
        File(emptyTokDir, "tokenizer").mkdirs()

        assertFalse(ModelFiles.isQwen3AsrDir(emptyTokDir))
        assertFalse(ModelFiles.check(baseDir, "silero", "qwen3-empty-tok").isReady)

        // 0-byte llm.int8.onnx alongside valid llm.onnx must resolve to valid llm.onnx
        val funFallbackDir = File(modelsDir, "funasr-nano-fallback").apply { mkdirs() }
        File(funFallbackDir, "encoder_adaptor.int8.onnx").writeBytes(ByteArray(100) { 1 })
        File(funFallbackDir, "llm.int8.onnx").createNewFile() // 0 bytes!
        val validLlm = File(funFallbackDir, "llm.onnx").apply { writeBytes(ByteArray(300) { 2 }) }
        File(funFallbackDir, "embedding.int8.onnx").writeBytes(ByteArray(100) { 3 })
        val tok = File(funFallbackDir, "Qwen3-0.6B").apply { mkdirs() }
        File(tok, "tokenizer.json").writeText("{}")

        val resolved = ModelFiles.resolveFunAsrNanoFiles(funFallbackDir)
        assertTrue(resolved != null)
        assertEquals(validLlm.absolutePath, resolved!!.llmFile.absolutePath)

        val check = ModelFiles.check(baseDir, "silero", "funasr-nano-fallback")
        assertTrue(check.isReady)
        assertEquals(ModelScanner.ASR_TYPE_FUNASR_NANO, check.resolvedAsrModelType)
    }
}
