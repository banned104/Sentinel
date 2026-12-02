package com.sentinel.recorder.asr

import android.util.Log
import com.sentinel.recorder.storage.ChunkDao
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.TranscriptRecord
import com.sentinel.recorder.storage.TranscriptWriter
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TranscriptionWorker(
    private val chunkDao: ChunkDao,
    private val senseVoiceEngine: SenseVoiceEngine,
    private val transcriptWriter: TranscriptWriter,
    private val onTranscribingChanged: (Boolean) -> Unit = {},
    private val onChunkTranscribed: (chunkId: String, text: String, endTs: Long) -> Unit = { _, _, _ -> },
    private val onMetricsUpdated: (avgRtf: Float?, lastInferenceMs: Long) -> Unit = { _, _ -> },
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
) {

    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private var workerJob: Job? = null

    @Synchronized
    fun start(scope: CoroutineScope) {
        if (workerJob?.isActive == true) return
        workerJob = scope.launch(Dispatchers.IO) {
            runLoop()
        }
        notifyNewChunk()
    }

    fun notifyNewChunk() {
        wakeChannel.trySend(Unit)
    }

    @Synchronized
    fun stop() {
        workerJob?.cancel()
        workerJob = null
    }

    private suspend fun runLoop() {
        while (true) {
            var chunk = chunkDao.getNextRecorded()
            while (chunk != null) {
                processChunk(chunk)
                chunk = chunkDao.getNextRecorded()
            }
            wakeChannel.receive()
        }
    }

    private suspend fun processChunk(chunk: ChunkEntity) {
        onTranscribingChanged(true)
        try {
            val audioFile = File(chunk.audioPath)
            val metrics = senseVoiceEngine.transcribeWavWithMetrics(audioFile)
            val text = metrics.text
            onMetricsUpdated(senseVoiceEngine.averageRtf(), metrics.inferenceDurationMs)
            val record = TranscriptRecord(
                chunk_id = chunk.id,
                start_ts = chunk.startTs,
                end_ts = chunk.endTs,
                text = text,
                audio_file = audioFile.name,
                sync_status = SYNC_STATUS_LOCAL_ONLY,
            )
            transcriptWriter.append(record)
            chunkDao.markTranscribed(chunk.id, text)
            onChunkTranscribed(chunk.id, text, chunk.endTs)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Failed to transcribe chunk ${chunk.id} (retry ${chunk.retryCount + 1}/$maxRetries)", e)
            chunkDao.incrementRetry(chunk.id)
            if (chunk.retryCount + 1 >= maxRetries) {
                Log.w(TAG, "Marking chunk ${chunk.id} as FAILED after $maxRetries attempts")
                chunkDao.markFailed(chunk.id)
            } else {
                delay(RETRY_BACKOFF_MS)
            }
        } finally {
            onTranscribingChanged(false)
        }
    }

    companion object {
        private const val TAG = "TranscriptionWorker"
        private const val DEFAULT_MAX_RETRIES = 3
        private const val RETRY_BACKOFF_MS = 200L
        private const val SYNC_STATUS_LOCAL_ONLY = "LOCAL_ONLY"
    }
}
