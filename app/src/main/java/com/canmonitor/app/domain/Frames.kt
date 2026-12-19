package com.canmonitor.app.domain

import java.util.Locale

enum class Source { USB, SIMULATION }
data class Key(val id: Int, val extended: Boolean = false) : Comparable<Key> {
    init { require(id in 0..(if (extended) 0x1fffffff else 0x7ff)) }
    val hex = id.toString(16).uppercase(Locale.ROOT).padStart(if (extended) 8 else 3, '0')
    val format get() = if (extended) "EXT" else "STD"
    override fun compareTo(other: Key) = compareValuesBy(this, other, Key::id, Key::extended)
}
private val hexTable = Array(256) { it.toString(16).uppercase(Locale.ROOT).padStart(2, '0') }
fun Int.hexByte() = hexTable[this and 255]
fun nowUs() = System.nanoTime() / 1000

class Frame(
    val key: Key, data: ByteArray, val source: Source,
    val us: Long = nowUs(), val utc: Long = System.currentTimeMillis(),
    val remote: Boolean = false, val dlc: Int = data.size, val ticks: Int? = null
) {
    private val bytes = data.copyOf()
    init { require(dlc in 0..8 && bytes.size == if (remote) 0 else dlc) }
    val size get() = bytes.size
    fun byte(i: Int) = bytes.getOrNull(i)?.toInt()?.and(255)
    val hex get() = bytes.joinToString(" ") { it.toInt().hexByte() }
}

data class Row(
    val last: Frame, val previous: Frame?, val firstUs: Long, val count: Long,
    val rate: Double, val changed: List<Long?>, val mask: Int, val stale: Boolean
) {
    val key get() = last.key
    val period get() = previous?.let { (last.us - it.us) / 1000.0 }
    val average get() = if (count > 1) (last.us - firstUs) / 1000.0 / (count - 1) else null
}

data class Snapshot(
    val at: Long = 0, val rows: Map<Key, Row> = emptyMap(), val total: Long = 0,
    val ext: Long = 0, val rate: Double = 0.0, val rejected: Long = 0, val duration: Long = 0
)

data class Difference(val key: Key, val a: Row?, val b: Row?) {
    val xor = List(maxOf(a?.last?.size ?: 0, b?.last?.size ?: 0)) { i ->
        val left = a?.last?.byte(i)
        val right = b?.last?.byte(i)
        if (left == null || right == null) null else left xor right
    }
    val different = a == null || b == null || a.last.dlc != b.last.dlc ||
        a.last.remote != b.last.remote || xor.any { it != 0 }
}
fun compare(a: Snapshot, b: Snapshot) = (a.rows.keys + b.rows.keys).sorted().map {
    Difference(it, a.rows[it], b.rows[it])
}

enum class Order { BIG, LITTLE }
data class SignalDefinition(
    val key: Key, val startBit: Int, val length: Int, val order: Order,
    val signed: Boolean, val scale: Double, val offset: Double, val unit: String,
    val timeoutMs: Long, val valid: (Frame) -> Boolean
)
fun interface SignalDecoder { fun decode(frame: Frame, nowUs: Long): Double? }
data class EcuDefinition(val name: String, val diagnosticAddress: Int)
data class VehicleProfile(
    val name: String, val bitrate: Int?, val ecus: List<EcuDefinition>,
    val verifiedSignals: Map<SignalDefinition, SignalDecoder>
)
val meganeII = VehicleProfile("Renault Megane II", null, emptyList(), emptyMap())
