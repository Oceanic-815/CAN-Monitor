package com.canmonitor.app.data

import com.canmonitor.app.domain.*

// Ten 100 ms buckets keep rate memory independent of traffic intensity.
private class Rate {
    private val stamps = LongArray(10) { Long.MIN_VALUE }
    private val counts = IntArray(10)
    fun add(us: Long) {
        val tick = us / 100_000
        val i = Math.floorMod(tick, 10L).toInt()
        if (stamps[i] != tick) { stamps[i] = tick; counts[i] = 0 }
        counts[i]++
    }
    fun hz(now: Long, first: Long): Double {
        val tick = now / 100_000
        var n = 0
        for (i in stamps.indices) if (stamps[i] in tick-9..tick) n += counts[i]
        val span = (now - maxOf(first, (tick-9)*100_000)).coerceAtLeast(100_000)
        return n * 1e6 / span
    }
}

class FrameStore(private val limit: Int = 2048, private val start: Long = nowUs()) {
    private class Stream(val first: Long) {
        val rate = Rate()
        val recent = ArrayDeque<Frame>()
        val changes = arrayOfNulls<Long>(8)
        var count = 0L
        var mask = 0
        fun add(f: Frame) {
            mask = 0
            recent.lastOrNull()?.let { p ->
                for (i in 0 until maxOf(p.size, f.size)) if (f.byte(i) != p.byte(i)) {
                    changes[i] = f.us
                    mask = mask or (1 shl i)
                }
            }
            if (recent.size == 16) recent.removeFirst()
            recent.addLast(f)
            count++
            rate.add(f.us)
        }
        fun row(now: Long, timeout: Int): Row {
            val f = recent.last()
            val stale = now - f.us >= timeout * 1000L
            return Row(f, recent.getOrNull(recent.size-2), first, count,
                if (stale) 0.0 else rate.hz(now, first), changes.toList(), mask, stale)
        }
    }
    private val streams = mutableMapOf<Key, Stream>()
    private val rate = Rate()
    private var total = 0L
    private var ext = 0L
    private var rejected = 0L
    private var graphKey: Key? = null
    private val graph = ArrayDeque<Frame>()
    @Synchronized fun add(f: Frame) {
        total++
        if (f.key.extended) ext++
        rate.add(f.us)
        if (streams.size >= limit && f.key !in streams) { rejected++; return }
        streams.getOrPut(f.key) { Stream(f.us) }.add(f)
        if (f.key == graphKey) {
            while (graph.isNotEmpty() && f.us - graph.first().us > 60_000_000) graph.removeFirst()
            // Keep the last observation per 10 ms bin.
            if (graph.lastOrNull()?.us?.div(10000) == f.us / 10000) graph.removeLast()
            graph.addLast(f)
        }
    }
    @Synchronized fun snapshot(timeout: Int, now: Long = nowUs()) = Snapshot(now,
        streams.mapValues { it.value.row(now, timeout) }, total, ext, rate.hz(now, start), rejected,
        (now - start).coerceAtLeast(0))
    @Synchronized fun watch(key: Key?) {
        if (key == graphKey) return
        graphKey = key
        graph.clear()
        streams[key]?.let { graph.addAll(it.recent) }
    }
    @Synchronized fun history(key: Key?) = streams[key]?.recent?.toList().orEmpty()
    @Synchronized fun samples() = graph.toList()
}
