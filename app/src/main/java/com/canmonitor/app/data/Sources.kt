package com.canmonitor.app.data

import com.canmonitor.app.domain.*
import kotlinx.coroutines.*

interface CanSource {
    suspend fun run(parser: Slcan, ready: () -> Unit)
}

data class Demo(val flags: Int = 0, val speed: Int = 62, val rpm: Int = 2340,
    val temp: Int = 85, val rate: Int = 500, val present: Boolean = true,
    val corrupt: Boolean = false)

class Simulation(private val controls: () -> Demo) : CanSource {
    fun line(i: Long, d: Demo): String {
        val slot = (i % 100).toInt()
        val t = (i / 100).toInt()
        return when {
            slot == 0 && d.corrupt -> "tGGG1FF"
            slot % 10 == 1 -> "t1014" + d.speed.hexByte() + (d.rpm shr 8).hexByte() +
                d.rpm.hexByte() + (d.temp+40).hexByte()
            slot % 20 == 2 -> "t1022" + d.flags.hexByte() + (t/3 and 1).hexByte()
            slot == 3 && d.present && (i / d.rate) % 20 < 15 -> "t1032ABCD"
            slot == 4 -> "T0000010181122334455667788"
            slot == 5 -> "r3050"
            slot % 7 == 0 -> "t2003012345"
            else -> {
                val n = slot % 8 + 1
                val id = (0x410 + slot).toString(16)
                val header = if (slot % 6 == 0) "T18FF0" else "t"
                header + id + n + buildString {
                    repeat(n) { add -> append((slot * 13 + add + if (add == 0) t else t / 20).hexByte()) }
                }
            }
        }
    }
    override suspend fun run(parser: Slcan, ready: () -> Unit) {
        ready()
        var i = 0L
        var previous = nowUs() - 20000
        var credit = 0L
        while (currentCoroutineContext().isActive) {
            val d = controls()
            val now = nowUs()
            // Charge actual elapsed time, including scheduler jitter. Bound catch-up to 250 ms.
            credit += (now - previous).coerceIn(0L,250000L) * d.rate
            previous = now
            val count = (credit / 1000000).toInt()
            credit %= 1000000
            if (count > 0) {
                val batch = buildString(count * 20) {
                    repeat(count) { append(line(i++, d)).append('\r') }
                }
                parser.feed(batch.toByteArray())
            }
            delay(if (d.rate >= 3000) 16 else 8)
        }
    }
}

val bitrates = listOf(10,20,50,100,125,250,500,750,1000)
enum class Link { DISCONNECTED, DETECTED, PERMISSION, CONNECTING, INITIALIZING, LISTENING, NO_DATA, ERROR, SIMULATION }
fun permissionResult(pending: Int, returned: Int, selected: Int?, granted: Boolean): Link? =
    when {
        pending < 0 || pending != returned -> null
        selected != returned || !granted -> Link.ERROR
        else -> Link.CONNECTING
    }

fun canReconnect(auto: Boolean, retry: Boolean, granted: Boolean, selected: Int?, attached: Int,
                 busy: Boolean) = (auto || retry) && granted && !busy && selected == attached
fun reception(lastUs: Long?, now: Long, timeout: Int) =
    if (lastUs == null || now - lastUs >= timeout * 1000L) Link.NO_DATA else Link.LISTENING

// Only adapter control tokens can cross the USB boundary.
enum class Control { C, V, S0, S1, S2, S3, S4, S5, S6, S7, S8, M1, O }
interface AdapterPort : AutoCloseable {
    fun command(token: Control)
    fun read(buffer: ByteArray): Int
}
class UnrecognizedFirmware : Exception()
class Canable2(private val open: () -> AdapterPort, private val bitrate: Int,
               private val qualified: Boolean, private val initializing: () -> Unit) : CanSource {
    private val version = Regex("""v1\.2-listenonly github\.com[/:]JosephGarrone/canable2-fw(?:\.git)?""")
    private suspend fun identify(port: AdapterPort, buf: ByteArray) {
        port.command(Control.V)
        val reply = StringBuilder()
        repeat(8) {
            currentCoroutineContext().ensureActive()
            val n = port.read(buf)
            for (i in 0 until n) {
                val c = buf[i].toInt().toChar()
                if (c == '\r' && i == n-1 && version.matches(reply)) return
                if (c !in ' '..'~' || reply.length >= 128) throw UnrecognizedFirmware()
                reply.append(c)
            }
        }
        throw UnrecognizedFirmware()
    }
    override suspend fun run(parser: Slcan, ready: () -> Unit) {
        require(qualified && bitrate in bitrates && bitrate != 750)
        currentCoroutineContext().ensureActive()
        open().use { port ->
            val buf = ByteArray(16384)
            try {
                initializing()
                port.command(Control.C)
                delay(80)
                identify(port, buf)
                currentCoroutineContext().ensureActive()
                port.command(Control.valueOf("S" + bitrates.indexOf(bitrate)))
                delay(60)
                port.command(Control.M1)
                delay(60)
                // V establishes liveness and firmware family only. No mode readback exists.
                identify(port, buf)
                currentCoroutineContext().ensureActive()
                port.command(Control.O)
                ready()
                while (currentCoroutineContext().isActive) {
                    val n = port.read(buf)
                    currentCoroutineContext().ensureActive()
                    if (n < 0) throw java.io.EOFException()
                    if (n > 0) parser.feed(buf,n)
                }
            } finally { runCatching { port.command(Control.C) } }
        }
    }
}
