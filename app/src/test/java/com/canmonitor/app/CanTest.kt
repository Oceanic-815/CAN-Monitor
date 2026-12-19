package com.canmonitor.app

import com.canmonitor.app.data.*
import com.canmonitor.app.domain.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CanTest {
    private val seen=mutableListOf<Frame>()
    private val p=Slcan(Source.USB) { seen+=it }
    private fun send(raw: String) = p.feed(raw.toByteArray())
    @Test fun splitAndCoalesced() {
        "t0Af8FF010203ABcdef00\r\n".forEach { send(it.toString()) }
        send("T1fffffff0\rr1238\rR000000004\rt0000\r")
        assertEquals(5,seen.size)
        assertEquals("FF 01 02 03 AB CD EF 00",seen.first().hex)
        assertEquals(Key(0x1fffffff,true),seen[1].key)
        assertEquals(0,seen[1].dlc)
        assertEquals(8,seen[2].dlc)
        assertEquals(0,seen[2].size)
        assertTrue(seen[3].remote && seen[3].key.extended)
        assertEquals(0,p.stats.invalid)
    }
    @Test fun rejectsMalformedThenRecovers() {
        val bad=listOf("t8000","T200000000","TFFFFFFFF0","tZ000","t1239","t1231A",
            "t1231GG","t12301234","t1","t1231+1","t1231FF00","r1231FA","a".repeat(5000))
        bad.forEach { send(it+"\rt7FF0\r") }
        assertEquals(bad.size.toLong(),p.stats.invalid)
        assertEquals(bad.size,seen.size)
        send("b001A\rD00000001F\rB1\rd1\rV1234\r\r\u0007")
        assertEquals(4,p.stats.unsupported)
        assertEquals(3,p.stats.controls)
    }
    @Test fun timestampsAreOptIn() {
        val stream=Slcan(Source.USB,true) { seen+=it }
        stream.feed("t1231Ab000F\r".toByteArray())
        assertEquals(15,seen.single().ticks)
    }
    private val key=Key(1)
    private fun f(t: Long, vararg values: Int, k: Key=key) =
        Frame(k,ByteArray(values.size) { values[it].toByte() },Source.USB,t,125)
    @Test fun storeKeepsImmutableHistoryAndSeparatesFormats() {
        val raw=byteArrayOf(0,1)
        val s=FrameStore(start=0)
        s.add(Frame(key,raw,Source.USB,0))
        raw[0]=99
        val a=s.snapshot(500,0)
        s.add(f(100000,3,1))
        s.add(f(100000,9,k=Key(1,true)))
        val b=s.snapshot(500,100000)
        assertEquals(2,b.rows.size)
        val row=b.rows.getValue(key)
        assertEquals(2,row.count)
        assertEquals(1,row.mask)
        assertEquals(100.0,row.period!!,0.01)
        assertEquals(100.0,row.average!!,0.01)
        assertEquals("00 01",a.rows[key]!!.last.hex)
        assertEquals("00 01",row.previous!!.hex)
        assertEquals(listOf(3,0),compare(a,b).first().xor)
        assertNull(compare(a,b).last().a)
        assertNull(compare(b,a).last().b)
        assertFalse(compare(a,a).single().different)
        assertTrue(s.snapshot(500,600000).rows[key]!!.stale)
    }
    @Test fun rateDecaysAndStoreHasBounds() {
        val s=FrameStore(1,0)
        s.watch(key)
        repeat(100) { s.add(f(it*10000L,1)) }
        s.add(f(995000,1,k=Key(2)))
        val snap=s.snapshot(2000,999999)
        assertEquals(100.0,snap.rows.getValue(key).rate,0.1)
        assertEquals(1,snap.rejected)
        assertEquals(16,s.history(key).size)
        assertEquals(0.0,s.snapshot(2000,2100000).rate,0.0)
    }
    @Test fun xorAndDlc() {
        val s=FrameStore()
        s.add(f(0,0,3,4))
        val a=s.snapshot(2000,0)
        s.add(f(1,1,0))
        val diff=compare(a,s.snapshot(2000,1)).single()
        assertTrue(diff.different)
        assertEquals(listOf(1,3,null),diff.xor)
    }
    @Test fun csvIsStreamingAndCloses() {
        val file=File.createTempFile("can",".csv")
        val log=CsvLog()
        log.start(file,0)
        log.add(f(125000,1,2))
        log.add(f(125001,3))
        log.stop()
        finish(log)
        assertEquals(listOf(HEADER,"1970-01-01T00:00:00.125Z,125000,USB,0x001,STD,DATA,2,01 02",
            "1970-01-01T00:00:00.125Z,125001,USB,0x001,STD,DATA,1,03"),file.readLines())
        assertTrue(file.delete())
    }
    private fun finish(log: CsvLog) {
        repeat(300) {
            if (!log.state().closing && !log.state().active) return
            Thread.sleep(10)
        }
        fail("writer did not close")
    }
    @Test fun overflowAndWriteFailure() {
        val gate=CountDownLatch(1)
        val log=CsvLog(1) { gate.await(2,TimeUnit.SECONDS); throw IOException() }
        log.start(File("unused"),0)
        log.add(f(1,1)); log.add(f(2,2))
        assertEquals(1,log.state().drops)
        gate.countDown()
        finish(log)
        assertTrue(log.state().failed)
    }
    @Test fun controlsAndSimulationIsolation() = runBlocking {
        val sim=Simulation { Demo() }
        assertEquals(sim.line(1,Demo()),sim.line(1,Demo()))
        assertNotEquals(sim.line(2,Demo()),sim.line(2,Demo(flags=1)))
        assertNotEquals(sim.line(1,Demo()),sim.line(1,Demo(speed=0,rpm=0)))
        val job=launch { sim.run(Slcan(Source.SIMULATION) { seen+=it }) {} }
        delay(80)
        job.cancelAndJoin()
        val n=seen.size
        delay(25)
        assertTrue(n>0 && seen.all { it.source==Source.SIMULATION })
        assertEquals(n,seen.size)
    }
    @Test fun sustainedLoad() = runBlocking {
        val s=FrameStore()
        val sim=Simulation { Demo(rate=5000) }
        val parser=Slcan(Source.SIMULATION) { s.add(it) }
        val start=nowUs()
        withTimeoutOrNull(15000) { sim.run(parser) {} }
        val snapshot=s.snapshot(1000)
        val hz=snapshot.total*1e6/(nowUs()-start)
        println("load $hz fps, ${snapshot.total} frames, ${snapshot.rows.size} keys")
        assertTrue(hz>=3000)
        assertEquals(0,parser.stats.invalid)
        assertEquals(0,snapshot.rejected)
    }
    private class Fake(val answer: String, val second: String = answer,
                       val failOn: Control? = null): AdapterPort {
        val tokens=mutableListOf<Control>()
        var closed=false
        override fun command(token: Control) {
            tokens+=token
            if (token == failOn) throw IOException("adapter write failed")
        }
        override fun read(buffer: ByteArray): Int {
            if(tokens.last()==Control.O) throw IOException("unplug")
            val response = if (Control.M1 in tokens) second else answer
            response.toByteArray().copyInto(buffer)
            return response.length
        }
        override fun close() { closed=true }
    }
    @Test fun permissionAndReattachRespectSelection() {
        assertNull(permissionResult(-1,2,2,true))
        assertNull(permissionResult(2,3,2,true))
        assertEquals(Link.ERROR,permissionResult(2,2,2,false))
        assertEquals(Link.CONNECTING,permissionResult(2,2,2,true))
        assertFalse(canReconnect(false,true,false,2,2,false))
        assertFalse(canReconnect(false,true,true,2,3,false))
        assertFalse(canReconnect(true,true,true,2,2,true))
        assertTrue(canReconnect(false,true,true,2,2,false))
    }
    @Test fun onlyPassiveSequenceAndDisconnect() = runBlocking {
        val states=mutableListOf<Link>()
        repeat(2) {
            val fake=Fake("v1.2-listenonly github.com/JosephGarrone/canable2-fw.git\r")
            val input=Canable2({ fake },500,true) { states+=Link.INITIALIZING }
            try { input.run(p) { states+=reception(null,0,2000) }; fail() }
            catch (_: IOException) { states+=Link.DISCONNECTED }
            assertTrue(fake.closed)
            assertEquals("C V S6 M1 V O C",fake.tokens.joinToString(" "))
        }
        assertEquals(List(2) { listOf(Link.INITIALIZING,Link.NO_DATA,Link.DISCONNECTED) }.flatten(),states)
        assertEquals(Link.LISTENING,reception(100,110,500))
        assertEquals(Link.NO_DATA,reception(100,500100,500))
    }
    @Test fun noFallbackOnUnqualifiedUnknownOrSilentPort() = runBlocking {
        for (answer in listOf("","b158aa7 github.com/normaldotcom/canable2-fw.git\r","\u0007","OK\r")) {
            val fake=Fake(answer)
            try { Canable2({fake},500,true) {}.run(p) { fail() }; fail() }
            catch (_: UnrecognizedFirmware) {}
            assertEquals(listOf(Control.C,Control.V,Control.C),fake.tokens)
            assertTrue(fake.closed)
        }
        for(rate in listOf(500,750)) {
            try { Canable2({error("opened")},rate,rate==750) {}.run(p) {}; fail() }
            catch (_: IllegalArgumentException) {}
        }
    }
    @Test fun cancellationClosesBeforeOpen() = runBlocking {
        val fake=Fake("")
        val job=launch(start=CoroutineStart.UNDISPATCHED) { Canable2({fake},500,true) {}.run(p) {} }
        job.cancelAndJoin()
        assertTrue(fake.closed)
        assertFalse(Control.O in fake.tokens)
    }
    @Test fun rejectAmbiguousOrChangedIdentityAfterSilentRequest() = runBlocking {
        val valid = "v1.2-listenonly github.com/JosephGarrone/canable2-fw.git\r"
        for (response in listOf("", "other\r", valid + "\u0007", valid + valid)) {
            val port = Fake(valid, response)
            try { Canable2({port},500,true) {}.run(p) { fail() }; fail() }
            catch (_: UnrecognizedFirmware) {}
            assertEquals("C V S6 M1 V C",port.tokens.joinToString(" "))
            assertTrue(port.closed)
        }
    }
    @Test fun silentModeWriteFailureClosesWithoutOpening() = runBlocking {
        val port = Fake("v1.2-listenonly github.com/JosephGarrone/canable2-fw.git\r",
            failOn = Control.M1)
        try { Canable2({port},500,true) {}.run(p) { fail() }; fail() }
        catch (_: IOException) {}
        assertEquals("C V S6 M1 C",port.tokens.joinToString(" "))
        assertTrue(port.closed)
    }
}
