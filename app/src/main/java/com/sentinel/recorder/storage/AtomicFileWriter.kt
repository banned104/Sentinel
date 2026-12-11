package com.sentinel.recorder.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

object AtomicFileWriter {

    @JvmOverloads
    fun writeTextAtomic(
        target: File,
        content: String,
        charset: Charset = Charsets.UTF_8
    ) {
        writeBytesAtomic(target, content.toByteArray(charset))
    }

    fun writeBytesAtomic(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpDir = parent ?: File(".")
        val tmpFile = File(tmpDir, "${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmpFile, false).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            moveReplacing(tmpFile, target)
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }

    fun moveReplacing(source: File, target: File) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: UnsupportedOperationException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }
}
