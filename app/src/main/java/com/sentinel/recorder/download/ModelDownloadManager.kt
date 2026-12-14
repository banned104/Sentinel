package com.sentinel.recorder.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.asr.ModelFiles
import com.sentinel.recorder.logging.SentinelLogger
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

object ModelDownloadManager {

    private const val TAG = "ModelDownloadManager"
    private const val DEFAULT_REMOTE_MANIFEST_URL =
        "https://raw.githubusercontent.com/banned104/Sentinel/main/models-manifest.json"

    val httpClient: OkHttpClient by lazy {
        ResumableHttpDownloader.defaultClient()
    }

    val downloader: ResumableHttpDownloader by lazy {
        ResumableHttpDownloader(httpClient)
    }

    @Volatile
    var onModelInstalledCallback: ((String) -> Unit)? = null

    private val _tasks = MutableStateFlow<Map<String, ModelDownloadTaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, ModelDownloadTaskState>> = _tasks.asStateFlow()

    private val _mirrorProbe = MutableStateFlow<MirrorProbeResult?>(null)
    val mirrorProbe: StateFlow<MirrorProbeResult?> = _mirrorProbe.asStateFlow()

    private val _catalog = MutableStateFlow<List<DownloadableModelSpec>>(ModelCatalog.builtInModels)
    val catalog: StateFlow<List<DownloadableModelSpec>> = _catalog.asStateFlow()

    private val runIdGenerator = AtomicLong(0L)
    private val probeSeqGenerator = AtomicLong(0L)
    private val activeRunIds = ConcurrentHashMap<String, Long>()
    private val modelMutexes = ConcurrentHashMap<String, Mutex>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal fun mutexForModel(modelId: String): Mutex =
        modelMutexes.computeIfAbsent(modelId) { Mutex() }

    internal fun isCurrentRun(modelId: String, runId: Long): Boolean {
        if (runId <= 0L) return true
        return activeRunIds[modelId] == runId
    }

    internal fun updateTaskStateIfCurrent(modelId: String, runId: Long, state: ModelDownloadTaskState): Boolean {
        if (!isCurrentRun(modelId, runId)) return false
        updateTaskState(state)
        return true
    }

    fun findModelSpec(modelId: String): DownloadableModelSpec? =
        ModelCatalog.findById(modelId, _catalog.value)
            ?: ModelCatalog.findById(modelId, ModelCatalog.builtInModels)

    fun enqueueModel(
        context: Context,
        modelId: String,
        wifiOnly: Boolean = false,
        mirrorMode: String = NetworkMirrorResolver.MODE_AUTO,
        customMirrorUrl: String = "",
    ) {
        val spec = findModelSpec(modelId)
        if (spec == null) {
            SentinelLogger.w(TAG, "Cannot enqueue unknown modelId=$modelId")
            return
        }

        val appContext = context.applicationContext ?: context
        val existing = _tasks.value[modelId]
        if (existing?.isActive == true) {
            SentinelLogger.i(TAG, "Download already active for $modelId, skipping duplicate enqueue")
            return
        }

        val runId = runIdGenerator.incrementAndGet()
        activeRunIds[modelId] = runId

        updateTaskState(
            ModelDownloadTaskState(
                modelId = modelId,
                stage = DownloadStage.QUEUED,
                bytesDownloaded = existing?.bytesDownloaded ?: 0L,
                totalBytes = spec.totalSizeBytes,
                totalFiles = spec.files.size,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(constraints)
            .addTag(uniqueWorkName(modelId))
            .setInputData(
                workDataOf(
                    ModelDownloadWorker.KEY_MODEL_ID to modelId,
                    ModelDownloadWorker.KEY_MIRROR_MODE to mirrorMode,
                    ModelDownloadWorker.KEY_CUSTOM_MIRROR_URL to customMirrorUrl,
                    ModelDownloadWorker.KEY_WIFI_ONLY to wifiOnly,
                    ModelDownloadWorker.KEY_RUN_ID to runId,
                ),
            )
            .build()

        WorkManager.getInstance(appContext).enqueueUniqueWork(
            uniqueWorkName(modelId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
        SentinelLogger.i(TAG, "Enqueued download for $modelId (runId=$runId, wifiOnly=$wifiOnly, mirrorMode=$mirrorMode)")
    }

    fun enqueueRecommendedPack(
        context: Context,
        wifiOnly: Boolean = false,
        mirrorMode: String = NetworkMirrorResolver.MODE_AUTO,
        customMirrorUrl: String = "",
    ) {
        val appContext = context.applicationContext ?: context
        val modelsRoot = resolveModelsRoot(appContext)
        for (modelId in ModelCatalog.recommendedStarterPackIds) {
            val spec = findModelSpec(modelId) ?: continue
            if (ModelCatalog.isInstalled(modelsRoot, spec)) {
                updateTaskState(
                    ModelDownloadTaskState(
                        modelId = modelId,
                        stage = DownloadStage.INSTALLED,
                        bytesDownloaded = spec.totalSizeBytes,
                        totalBytes = spec.totalSizeBytes,
                        totalFiles = spec.files.size,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
                continue
            }
            enqueueModel(
                context = appContext,
                modelId = modelId,
                wifiOnly = wifiOnly,
                mirrorMode = mirrorMode,
                customMirrorUrl = customMirrorUrl,
            )
        }
    }

    fun pauseDownload(context: Context, modelId: String) {
        val appContext = context.applicationContext ?: context
        activeRunIds[modelId] = runIdGenerator.incrementAndGet()
        val current = _tasks.value[modelId]
        val spec = findModelSpec(modelId)
        updateTaskState(
            (current ?: ModelDownloadTaskState(
                modelId = modelId,
                totalBytes = spec?.totalSizeBytes ?: 0L,
                totalFiles = spec?.files?.size ?: 0,
            )).copy(
                stage = DownloadStage.PAUSED,
                speedBytesPerSec = 0L,
                etaSeconds = null,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
        WorkManager.getInstance(appContext).cancelUniqueWork(uniqueWorkName(modelId))
        SentinelLogger.i(TAG, "Paused download for $modelId")
    }

    fun cancelDownload(context: Context, modelId: String) {
        val appContext = context.applicationContext ?: context
        val cancelToken = runIdGenerator.incrementAndGet()
        activeRunIds[modelId] = cancelToken
        val spec = findModelSpec(modelId)
        updateTaskState(
            ModelDownloadTaskState(
                modelId = modelId,
                stage = DownloadStage.IDLE,
                bytesDownloaded = 0L,
                totalBytes = spec?.totalSizeBytes ?: 0L,
                totalFiles = spec?.files?.size ?: 0,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
        WorkManager.getInstance(appContext).cancelUniqueWork(uniqueWorkName(modelId))

        val stagingDir = File(
            File(resolveModelsRoot(appContext), ModelDownloadWorker.STAGING_DIR_NAME),
            modelId,
        )
        cleanupScope.launch {
            mutexForModel(modelId).withLock {
                if (activeRunIds[modelId] != cancelToken) {
                    return@withLock
                }
                runCatching {
                    if (stagingDir.exists()) {
                        stagingDir.deleteRecursively()
                    }
                }.onFailure { err ->
                    SentinelLogger.w(TAG, "Failed to clean staging dir for $modelId", err)
                }
            }
        }
        SentinelLogger.i(TAG, "Cancelled download and scheduled staging cleanup for $modelId")
    }

    fun deleteInstalledModel(modelsRoot: File, modelId: String): Boolean {
        val spec = findModelSpec(modelId) ?: return false
        var deletedAny = false

        for (fileSpec in spec.files) {
            val targetFile = ModelCatalog.resolveSafeModelFile(modelsRoot, fileSpec.localRelPath) ?: continue
            if (targetFile.exists() && targetFile.delete()) {
                deletedAny = true
            }
            cleanupEmptyAncestors(targetFile.parentFile, modelsRoot)
        }

        // Also remove any leftover staging artifacts for this model
        val stagingDir = File(File(modelsRoot, ModelDownloadWorker.STAGING_DIR_NAME), modelId)
        if (stagingDir.exists()) {
            stagingDir.deleteRecursively()
        }

        updateTaskState(
            ModelDownloadTaskState(
                modelId = modelId,
                stage = DownloadStage.IDLE,
                bytesDownloaded = 0L,
                totalBytes = spec.totalSizeBytes,
                totalFiles = spec.files.size,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
        SentinelLogger.i(TAG, "Deleted installed model $modelId (deletedAny=$deletedAny)")
        return deletedAny
    }

    fun syncInstalledStates(modelsRoot: File) {
        val currentMap = _tasks.value
        val updated = currentMap.toMutableMap()
        val now = System.currentTimeMillis()
        for (spec in _catalog.value) {
            val existing = currentMap[spec.id]
            if (existing?.isActive == true || existing?.stage == DownloadStage.PAUSED) {
                continue
            }
            if (ModelCatalog.isInstalled(modelsRoot, spec)) {
                updated[spec.id] = ModelDownloadTaskState(
                    modelId = spec.id,
                    stage = DownloadStage.INSTALLED,
                    bytesDownloaded = spec.totalSizeBytes,
                    totalBytes = spec.totalSizeBytes,
                    totalFiles = spec.files.size,
                    updatedAtMs = existing?.updatedAtMs ?: now,
                )
            } else if (existing?.stage == DownloadStage.INSTALLED) {
                updated[spec.id] = ModelDownloadTaskState(
                    modelId = spec.id,
                    stage = DownloadStage.IDLE,
                    bytesDownloaded = 0L,
                    totalBytes = spec.totalSizeBytes,
                    totalFiles = spec.files.size,
                    updatedAtMs = now,
                )
            }
        }
        _tasks.value = updated
    }

    suspend fun probeMirrors(
        mode: String = NetworkMirrorResolver.MODE_AUTO,
        customUrl: String = "",
        forceRefresh: Boolean = false,
    ): MirrorProbeResult {
        val seq = probeSeqGenerator.incrementAndGet()
        val result = NetworkMirrorResolver.detectBestMirror(
            client = httpClient,
            mode = mode,
            customUrl = customUrl,
            forceRefresh = forceRefresh,
        )
        if (probeSeqGenerator.get() == seq) {
            _mirrorProbe.value = result
        }
        return result
    }

    suspend fun refreshRemoteCatalog(
        mirrorMode: String = NetworkMirrorResolver.MODE_AUTO,
        customUrl: String = "",
        manifestUrl: String = DEFAULT_REMOTE_MANIFEST_URL,
    ): List<DownloadableModelSpec> = withContext(Dispatchers.IO) {
        val candidateUrls = buildManifestCandidateUrls(
            mirrorMode = mirrorMode,
            customUrl = customUrl,
            defaultManifestUrl = manifestUrl,
        )
        val manifestClient = httpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()

        for (url in candidateUrls) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Sentinel-Android")
                    .build()
                manifestClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bodyStr = resp.body?.string().orEmpty()
                        val merged = ModelCatalog.mergeWithRemoteManifest(
                            remoteJson = bodyStr,
                            baseModels = ModelCatalog.builtInModels,
                        )
                        _catalog.value = merged
                        SentinelLogger.i(TAG, "Refreshed remote catalog from $url (${merged.size} models)")
                        return@withContext merged
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                SentinelLogger.w(TAG, "Remote catalog fetch failed from $url: ${t.message}")
            }
        }
        _catalog.value
    }

    internal fun updateTaskState(state: ModelDownloadTaskState) {
        _tasks.update { current ->
            current + (state.modelId to state)
        }
    }

    internal fun updateMirrorProbe(result: MirrorProbeResult) {
        _mirrorProbe.value = result
    }

    private fun uniqueWorkName(modelId: String): String = "model_download_$modelId"

    private fun resolveModelsRoot(context: Context): File {
        val app = context.applicationContext as? SentinelApplication
        val storageRoot = app?.storageRoot ?: (context.getExternalFilesDir(null) ?: context.filesDir)
        return ModelFiles.modelsDir(storageRoot)
    }

    private fun cleanupEmptyAncestors(dir: File?, modelsRoot: File) {
        var current = dir
        val rootPath = modelsRoot.canonicalPath
        while (current != null && current.canonicalPath != rootPath) {
            val children = current.listFiles()
            if (children != null && children.isEmpty()) {
                val parent = current.parentFile
                current.delete()
                current = parent
            } else {
                break
            }
        }
    }

    private fun buildManifestCandidateUrls(
        mirrorMode: String,
        customUrl: String,
        defaultManifestUrl: String,
    ): List<String> {
        val urls = mutableListOf<String>()
        if (mirrorMode.equals(NetworkMirrorResolver.MODE_CUSTOM, ignoreCase = true) &&
            NetworkMirrorResolver.isValidCustomMirrorUrl(customUrl)
        ) {
            urls.add("${customUrl.trim().trimEnd('/')}/models-manifest.json")
        }
        urls.add(defaultManifestUrl)
        return urls.distinct()
    }
}
