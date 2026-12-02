package com.sentinel.recorder

import android.app.Application
import com.sentinel.recorder.config.AppConfigStore
import com.sentinel.recorder.storage.AnnotationWriter
import com.sentinel.recorder.storage.AppDatabase
import com.sentinel.recorder.storage.TranscriptWriter
import java.io.File

class SentinelApplication : Application() {

    val storageRoot: File by lazy {
        getExternalFilesDir(null) ?: filesDir
    }

    val configStore: AppConfigStore by lazy {
        AppConfigStore(File(storageRoot, "config.json"))
    }

    val database: AppDatabase by lazy {
        AppDatabase.getInstance(this)
    }

    val transcriptWriter: TranscriptWriter by lazy {
        TranscriptWriter(storageRoot)
    }

    val annotationWriter: AnnotationWriter by lazy {
        AnnotationWriter(storageRoot)
    }
}
