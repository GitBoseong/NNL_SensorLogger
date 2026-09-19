package com.example.nll_sensortotext.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class CsvWriter(
    private val context: Context,
    val fileName: String,
    private val schema: CsvSchema,
    private val onProgress: (recordCount: Long, bytes: Long) -> Unit,
    private val onError: (String) -> Unit
) {
    private sealed interface Message {
        data class Row(val values: Map<String, Any?>) : Message
        data object Close : Message
    }

    private data class Destination(val stream: OutputStream, val uri: Uri?)

    private val queue = LinkedBlockingQueue<Message>()
    private val accepting = AtomicBoolean(true)
    private val count = AtomicLong(0)
    private val bytes = AtomicLong(0)
    private val staticColumns = schema.columns.toHashSet()
    private var destinationUri: Uri? = null
    val displayLocation = "Downloads/$fileName"

    private val worker = Thread({ writeLoop() }, "CsvWriter").apply { start() }

    fun enqueue(values: Map<String, Any?>) {
        if (!accepting.get()) return
        queue.put(Message.Row(values))
    }

    fun close() {
        if (!accepting.getAndSet(false)) return
        queue.put(Message.Close)
        worker.join(30_000)
        if (worker.isAlive) onError("CSV finalization did not stop within 30 seconds")
    }

    private fun writeLoop() {
        var spoolFile: File? = null
        val radioColumns = linkedMapOf<String, Int>()
        try {
            spoolFile = File.createTempFile("nnl-radio-", ".sparse", context.cacheDir)
            writeSparseRows(spoolFile, radioColumns)
            writeFinalCsv(spoolFile, radioColumns)
        } catch (error: Exception) {
            onError(error.message ?: error.javaClass.simpleName)
        } finally {
            spoolFile?.delete()
        }
    }

    private fun writeSparseRows(spoolFile: File, radioColumns: LinkedHashMap<String, Int>) {
        spoolFile.bufferedWriter(StandardCharsets.UTF_8, 64 * 1024).use { writer ->
            var sinceFlush = 0
            var lastFlushNs = System.nanoTime()
            while (true) {
                when (val message = queue.take()) {
                    is Message.Row -> {
                        val staticRow = schema.row(message.values)
                        val sparseRadio = SparseRadioCodec.encode(message.values, staticColumns, radioColumns)
                        val spoolRow = "$staticRow\t$sparseRadio"
                        writer.append(spoolRow).append('\n')
                        val currentCount = count.incrementAndGet()
                        val currentBytes = bytes.addAndGet(
                            (spoolRow + "\n").toByteArray(StandardCharsets.UTF_8).size.toLong()
                        )
                        sinceFlush++
                        val nowNs = System.nanoTime()
                        if (sinceFlush >= 1_000 || nowNs - lastFlushNs >= 1_000_000_000L) {
                            writer.flush()
                            sinceFlush = 0
                            lastFlushNs = nowNs
                            onProgress(currentCount, currentBytes)
                        }
                    }
                    Message.Close -> {
                        writer.flush()
                        break
                    }
                }
            }
        }
    }

    private fun writeFinalCsv(spoolFile: File, radioColumns: LinkedHashMap<String, Int>) {
        var destination: Destination? = null
        try {
            destination = openDestination()
            destinationUri = destination.uri
            bytes.set(0)
            BufferedWriter(OutputStreamWriter(destination.stream, StandardCharsets.UTF_8), 64 * 1024).use { writer ->
                val headerColumns = schema.columns + radioColumns.keys
                val header = headerColumns.joinToString(",") { CsvSchema.escape(it) }
                writer.append(header).append('\n')
                bytes.addAndGet((header + "\n").toByteArray(StandardCharsets.UTF_8).size.toLong())
                BufferedReader(spoolFile.reader(StandardCharsets.UTF_8), 64 * 1024).use { reader ->
                    var rowNumber = 0L
                    while (true) {
                        val sparseRow = reader.readLine() ?: break
                        val divider = sparseRow.indexOf('\t')
                        val staticRow = if (divider >= 0) sparseRow.substring(0, divider) else sparseRow
                        val encodedRadio = if (divider >= 0) sparseRow.substring(divider + 1) else ""
                        val finalRow = SparseRadioCodec.expand(staticRow, encodedRadio, radioColumns.size)
                        writer.append(finalRow).append('\n')
                        rowNumber++
                        val currentBytes = bytes.addAndGet(
                            (finalRow + "\n").toByteArray(StandardCharsets.UTF_8).size.toLong()
                        )
                        if (rowNumber % 1_000L == 0L) {
                            writer.flush()
                            onProgress(count.get(), currentBytes)
                        }
                    }
                }
                writer.flush()
                onProgress(count.get(), bytes.get())
            }
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                destinationUri?.let { uri ->
                    val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    runCatching { context.contentResolver.update(uri, values, null, null) }
                }
            }
            runCatching { destination?.stream?.close() }
        }
    }

    private fun openDestination(): Destination {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = requireNotNull(
                context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ) { "Unable to create Downloads entry" }
            destinationUri = uri
            val stream = requireNotNull(context.contentResolver.openOutputStream(uri, "w")) {
                "Unable to open Downloads entry"
            }
            return Destination(stream, uri)
        }

        @Suppress("DEPRECATION")
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!directory.exists() && !directory.mkdirs()) error("Unable to create Downloads directory")
        return Destination(File(directory, fileName).outputStream(), null)
    }
}
