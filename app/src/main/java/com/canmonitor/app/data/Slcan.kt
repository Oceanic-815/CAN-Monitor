package com.canmonitor.app.data

import com.canmonitor.app.domain.*

data class Diagnostics(val invalid: Long = 0, val unsupported: Long = 0,
    val controls: Long = 0, val usbErrors: Long = 0)

class Slcan(private val source: Source, private val timestamps: Boolean = false,
            private val receive: (Frame) -> Unit) {
    private val line = StringBuilder(144)
    private var overflow = false
    private var afterCr = false
    @Volatile var stats = Diagnostics()
        private set
    fun feed(data: ByteArray, length: Int = data.size) {
        for (i in 0 until length) {
            val c = data[i].toInt().toChar()
            if (c == '\n' && afterCr) { afterCr = false; continue }
            afterCr = c == '\r'
            when {
                c == '\r' || c == '\u0007' -> {
                    if (overflow) invalid()
                    else if (c == '\u0007') control()
                    else parse(line.toString())
                    line.clear()
                    overflow = false
                }
                line.length >= 144 || c !in ' '..'~' -> overflow = true
                !overflow -> line.append(c)
            }
        }
    }
    private fun invalid() { stats = stats.copy(invalid = stats.invalid + 1) }
    private fun control() { stats = stats.copy(controls = stats.controls + 1) }
    private fun parse(s: String) {
        if (s.isEmpty() || s[0] in "VvNZzF" || s == "OK") return control()
        val c = s[0]
        if (c in "dDbB") {
            stats = stats.copy(unsupported = stats.unsupported + 1)
            return
        }
        if (c !in "tTrR") return invalid()
        val ext = c.isUpperCase()
        val rtr = c == 'r' || c == 'R'
        val pos = if (ext) 9 else 4
        if (s.length <= pos || (1..s.lastIndex).any { s[it].digitToIntOrNull(16) == null }) return invalid()
        val id = s.substring(1,pos).toIntOrNull(16) ?: return invalid()
        val dlc = s[pos].digitToInt(16)
        if (dlc > 8 || id > (if (ext) 0x1fffffff else 0x7ff)) return invalid()
        val end = pos + 1 + (if (rtr) 0 else dlc * 2)
        val ticks = if (timestamps && s.length == end + 4) s.takeLast(4).toInt(16)
            else if (s.length == end) null else return invalid()
        val bytes = ByteArray(if (rtr) 0 else dlc) {
            val n = pos + 1 + 2 * it
            (s[n].digitToInt(16) * 16 + s[n+1].digitToInt(16)).toByte()
        }
        receive(Frame(Key(id, ext), bytes, source, remote = rtr, dlc = dlc, ticks = ticks))
    }
}
