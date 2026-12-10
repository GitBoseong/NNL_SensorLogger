package com.example.nll_sensortotext.storage

import android.content.Context
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** All encoding, synchronization and optional final export run on a session-owned worker. */
internal class CsvWriter<T>(
    context: Context,
    val fileName: String,
    private val header: String,
    private val formatRow: (T) -> String,
    private val onProgress: (Long, Long) -> Unit = { _, _ -> },
    private val finishFile: (DownloadCsv) -> String = { it.name },
    private val onFinished: (Result<String>) -> Unit
) {
    private sealed interface Message<out T> {
        data class Row<T>(val value: T) : Message<T>
        data object Stop : Message<Nothing>
    }

    private val queue = ArrayBlockingQueue<Message<T>>(4096)
    private var accepting = true
    @Volatile private var overflow = false

    init {
        val app = context.applicationContext
        Thread({
            val result = runCatching {
                val live = DownloadCsv.create(app, fileName)
                live.write(header, publishAtStart = true, rows = ::writeRows)
                check(!overflow) { "저장 속도 부족으로 수집 중단 · Download/${live.name}" }
                finishFile(live)
            }
            synchronized(this) { accepting = false }
            queue.clear()
            onFinished(result)
        }, "CsvWriter").start()
    }

    @Synchronized
    fun enqueue(value: T) {
        if (!accepting) return
        // Reserve a slot so even a full queue can drain and close without blocking the producer.
        if (queue.remainingCapacity() <= 1) {
            overflow = true
            close()
        } else queue.add(Message.Row(value))
    }

    @Synchronized
    fun close() {
        if (!accepting) return
        accepting = false
        queue.add(Message.Stop)
    }

    private fun writeRows(out: CsvOutput) {
        var count = 0L
        var saved = 0L
        var deadline = System.nanoTime()
        while (true) {
            val message = if (saved == count) queue.take() else {
                queue.poll((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
            }
            if (message is Message.Row) {
                out.line(formatRow(message.value))
                count++
            }
            if (count != saved && (System.nanoTime() >= deadline || message == Message.Stop)) {
                out.sync()
                saved = count
                onProgress(saved, out.bytes)
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            }
            if (message == Message.Stop) return
        }
    }
}
