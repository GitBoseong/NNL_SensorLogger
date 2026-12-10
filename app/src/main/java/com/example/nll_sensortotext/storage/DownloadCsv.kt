package com.example.nll_sensortotext.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/** One new Downloads entry. A published recording is never truncated or opened for writing again. */
internal class DownloadCsv private constructor(
    private val context: Context,
    var name: String,
    private val uri: Uri?,
    private var file: File?
) {
    fun read(): InputStream = uri?.let { requireNotNull(context.contentResolver.openInputStream(it)) }
        ?: requireNotNull(file).inputStream()

    fun delete() {
        if (uri != null) context.contentResolver.delete(uri, null, null) else file?.delete()
    }

    fun write(header: String, publishAtStart: Boolean, rows: (CsvOutput) -> Unit) {
        var published = false
        try {
            val stream = if (uri != null) {
                val descriptor = requireNotNull(context.contentResolver.openFileDescriptor(uri, "w"))
                ParcelFileDescriptor.AutoCloseOutputStream(descriptor)
            } else requireNotNull(file).outputStream()
            stream.use {
                val output = CsvOutput(it)
                output.line("\uFEFF$header")
                output.sync()
                if (publishAtStart) {
                    publish()
                    published = true
                }
                rows(output)
                output.sync()
            }
            if (!published) publish()
        } catch (e: Exception) {
            if (!published) runCatching { delete() }
            throw e
        }
    }

    private fun publish() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
            val resolver = context.contentResolver
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            check(resolver.update(uri, values, null, null) == 1) { "다운로드 파일 공개 실패" }
            return
        }
        val pending = requireNotNull(file)
        var candidate = File(pending.parentFile, name)
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(pending.parentFile, "${name.removeSuffix(".csv")} (${suffix++}).csv")
        }
        check(pending.renameTo(candidate)) { "다운로드 파일 공개 실패" }
        file = candidate
        name = candidate.name
    }

    companion object {
        fun create(context: Context, name: String): DownloadCsv {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = requireNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
                return DownloadCsv(context, name, uri, null)
            }
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            check(dir.isDirectory || dir.mkdirs()) { "다운로드 폴더 생성 실패" }
            return DownloadCsv(context, name, null, File.createTempFile(".nnl-", ".part", dir))
        }
    }
}

internal class CsvOutput(private val stream: FileOutputStream) {
    private val buffer = BufferedOutputStream(stream, 64 * 1024)
    var bytes = 0L
        private set

    fun line(value: String) {
        val data = value.toByteArray(Charsets.UTF_8)
        buffer.write(data)
        buffer.write(10)
        bytes += data.size + 1L
    }

    fun sync() {
        buffer.flush()
        stream.fd.sync()
    }
}
