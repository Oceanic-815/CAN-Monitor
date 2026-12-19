package com.canmonitor.app.data

import com.canmonitor.app.domain.*
import java.io.*
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

const val HEADER = "timestamp_utc,elapsed_us,source,can_id,frame_type,frame_kind,dlc,data_hex"
fun csv(f: Frame, start: Long) = listOf(Instant.ofEpochMilli(f.utc), f.us-start, f.source,
    "0x"+f.key.hex, f.key.format, if (f.remote) "REMOTE" else "DATA", f.dlc, f.hex).joinToString(",")

data class Recording(val active: Boolean = false, val closing: Boolean = false,
    val rows: Long = 0, val drops: Long = 0, val duration: Long = 0, val bytes: Long = 0,
    val failed: Boolean = false, val name: String = "")

class CsvLog(private val capacity: Int = 8192, private val output: (File) -> Writer = { it.bufferedWriter() }) {
    private val queue = ArrayBlockingQueue<Frame>(capacity)
    @Volatile private var accepting = false
    @Volatile private var writing = false
    @Volatile private var failed = false
    @Volatile private var rows = 0L
    @Volatile private var drops = 0L
    private var start = 0L
    private var end = 0L
    private var file: File? = null

    @Synchronized fun start(target: File, at: Long = nowUs()) {
        if (writing) return
        start = at
        rows = 0
        drops = 0
        failed = false
        file = target
        accepting = true
        writing = true
        thread(name = "CAN CSV") {
            try {
                target.parentFile?.mkdirs()
                output(target).buffered(65536).use { w ->
                    w.write(HEADER + "\n")
                    var flush = nowUs()
                    while (accepting || queue.isNotEmpty()) {
                        val f = queue.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS)
                        if (f != null) {
                            w.write(csv(f,start))
                            w.write("\n")
                            rows++
                        }
                        if (nowUs()-flush > 500000) { w.flush(); flush = nowUs() }
                    }
                }
            } catch (_: Exception) {
                failed = true
            } finally {
                synchronized(this@CsvLog) {
                    if (accepting) stop()
                    queue.clear()
                    writing = false
                }
            }
        }
    }
    @Synchronized fun add(f: Frame) {
        if (accepting && f.us >= start && !queue.offer(f)) drops++
    }
    @Synchronized fun stop() {
        if (accepting) { end = nowUs(); accepting = false }
    }
    @Synchronized fun state() = Recording(accepting, writing && !accepting, rows, drops,
        (if (accepting) nowUs() else end) - start, file?.length() ?: 0, failed, file?.name.orEmpty())
}
