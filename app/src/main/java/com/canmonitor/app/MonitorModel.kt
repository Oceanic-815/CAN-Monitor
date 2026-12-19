package com.canmonitor.app

import android.app.Application
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.canmonitor.app.data.*
import com.canmonitor.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.Instant

data class ViewData(val snap: Snapshot = Snapshot(), val diag: Diagnostics = Diagnostics(),
    val history: List<Frame> = emptyList(), val samples: List<Frame> = emptyList(),
    val rec: Recording = Recording())
data class Saved(val file: File, val bytes: Long)
class MonitorModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("monitor",0)
    private fun pref(key: String, fallback: Int, range: List<Int>) =
        (prefs.all[key] as? Int)?.takeIf { it in range } ?: fallback
    var source by mutableStateOf(if (prefs.all["usb"] == true) Source.USB else Source.SIMULATION)
        private set
    var bitrate by mutableIntStateOf(pref("rate",500,bitrates))
        private set
    var timeout by mutableIntStateOf(pref("timeout",2000,listOf(500,1000,2000,5000)))
    var flash by mutableIntStateOf(pref("flash",400,listOf(200,400,800,1200)))
    var fps by mutableIntStateOf(pref("fps",10,listOf(10,15,20)))
    var auto by mutableStateOf(prefs.all["auto"] == true)
    var reconnect by mutableStateOf(prefs.all["retry"] == true)
    var model by mutableStateOf(prefs.all["model"] as? String ?: "")
    var qualified by mutableStateOf(prefs.all["qualified"] == true && model.isNotEmpty())
    var selected by mutableStateOf<Device?>(null)
        private set
    var devices by mutableStateOf(listOf<Device>())
    var link by mutableStateOf(Link.DISCONNECTED)
        private set
    var message by mutableIntStateOf(0)
    var demo by mutableStateOf(Demo())
    var a by mutableStateOf<Snapshot?>(null)
    var b by mutableStateOf<Snapshot?>(null)
    var frozen by mutableStateOf<Snapshot?>(null)
    var detail by mutableStateOf<Key?>(null)
    var watch by mutableStateOf<Key?>(null)
        private set
    var index by mutableIntStateOf(0)
    var tab by mutableIntStateOf(0)
    private val dir = File(app.filesDir,"captures")
    var files by mutableStateOf(listOf<Saved>())
    var free by mutableLongStateOf(0)
    private val log = CsvLog()
    @Volatile private var store = FrameStore()
    @Volatile private var parser = parserFor(source)
    @Volatile private var last: Long? = null
    private var errors = 0L
    private var job: Job? = null
    private var retry: Job? = null
    private var pending = -1
    private var registered = false
    private var visible = false
    private var switching = false
    private val usb by lazy { Usb(app,::onUsb) }
    private val live = MutableStateFlow(ViewData())
    val data = live.asStateFlow()
    val running get() = link in listOf(Link.CONNECTING,Link.PERMISSION,Link.INITIALIZING,
        Link.SIMULATION,Link.NO_DATA,Link.LISTENING)

    init {
        viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val s = store
                val active = running
                val previous = live.value
                val view = withContext(Dispatchers.Default) {
                    ViewData(if (active) s.snapshot(timeout) else previous.snap,
                        parser.stats.copy(usbErrors = errors), s.history(detail),
                        if (tab == 2) s.samples() else emptyList(),log.state())
                }
                if (s === store) {
                    live.value = view
                    if (link == Link.NO_DATA || link == Link.LISTENING)
                        link = reception(last,nowUs(),timeout)
                }
                if (tick++ % fps == 0 || previous.rec.closing && !view.rec.closing) refreshFiles()
                delay(1000L / fps)
            }
        }
    }

    fun save() {
        prefs.edit().putBoolean("usb",source == Source.USB).putInt("rate",bitrate)
            .putInt("timeout",timeout).putInt("flash",flash).putInt("fps",fps)
            .putBoolean("auto",auto).putBoolean("retry",reconnect).putString("model",model)
            .putBoolean("qualified",qualified).apply()
    }
    private fun parserFor(src: Source) = Slcan(src) { f ->
        store.add(f)
        last = f.us
        log.add(f)
    }
    fun graph(k: Key, byte: Int) {
        watch = k
        index = byte
        store.watch(k)
        detail = null
        tab = 2
    }
    fun clear() {
        a = null; b = null; frozen = null; detail = null; watch = null
        store = FrameStore()
        live.value = ViewData(rec = live.value.rec)
    }
    fun record() {
        if (live.value.rec.active) log.stop()
        else if (link in listOf(Link.SIMULATION,Link.LISTENING,Link.NO_DATA)) {
            val name = source.name + "_" + Instant.now().toString().replace(':','-') + ".csv"
            log.start(File(dir,name))
        }
    }
    private suspend fun refreshFiles() {
        val rec = live.value.rec
        val (list,space) = withContext(Dispatchers.IO) {
            dir.listFiles().orEmpty().filter { it.extension == "csv" &&
                (!(rec.active || rec.closing) || rec.name != it.name) }
                .sortedByDescending { it.lastModified() }.map { Saved(it,it.length()) } to
                getApplication<Application>().filesDir.usableSpace
        }
        files = list; free = space
    }
    fun fileAction(file: File, destination: Uri?) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    if (destination == null) check(file.delete())
                    else requireNotNull(getApplication<Application>().contentResolver.openOutputStream(destination))
                        .use { out -> file.inputStream().use { it.copyTo(out) } }
                }.isSuccess
            }
            message = if (ok) R.string.file_done else R.string.file_error
            refreshFiles()
        }
    }

    fun foreground() {
        visible = true
        if (switching) return
        if (source == Source.SIMULATION) {
            if (!running && live.value.snap.total == 0L) start()
        } else {
            if (!registered) { usb.register(); registered = true }
            scan()
            if (auto && !running && selected?.let { usb.allowed(it.id) } == true) start()
        }
    }
    fun background() {
        visible = false
        stop()
        if (registered) { usb.release(); registered = false }
    }
    override fun onCleared() { background() }
    fun change(src: Source) {
        if (source == src || switching) return
        switching = true
        stop()
        if (registered) { usb.release(); registered = false }
        val old = job
        viewModelScope.launch {
            old?.join()
            clear()
            parser = parserFor(src)
            errors = 0
            message = 0
            source = src
            save()
            switching = false
            if (visible) foreground()
        }
    }
    fun speed(k: Int) {
        if (k == bitrate) return
        val restart = running && source == Source.USB
        if (restart) stop()
        bitrate = k; save()
        if (restart) start()
    }
    fun scan() {
        if (source != Source.USB) return
        devices = runCatching { usb.devices() }.getOrDefault(emptyList())
        val previous = selected
        val same = devices.find { it == previous }
        if (previous != null && same == null && running) {
            stop()
            message = R.string.detached
        }
        selected = same ?: devices.singleOrNull { it.model == model && it.serial && !it.dfu }
        if (!running && link != Link.ERROR)
            link = if (devices.isEmpty()) Link.DISCONNECTED else Link.DETECTED
    }
    fun select(d: Device) {
        stop()
        selected = d; model = d.model; qualified = false
        save(); scan()
    }
    private fun onUsb(action: String, id: Int) {
        if (source != Source.USB) return
        when (action) {
            usb.permission -> {
                val result = permissionResult(pending,id,selected?.id,usb.allowed(id)) ?: return
                pending = -1
                link = Link.DISCONNECTED
                if (result == Link.CONNECTING) start()
                else fail(R.string.denied)
            }
            UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                if (selected?.id == id) { stop(); message = R.string.detached }
                scan()
            }
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                scan()
                if ((auto || reconnect) && !running && selected?.id == id) {
                    retry?.cancel()
                    retry = viewModelScope.launch {
                        delay(900)
                        if (canReconnect(auto,reconnect,usb.allowed(id),selected?.id,id,running)) start()
                    }
                }
            }
        }
    }
    private fun fail(reason: Int) {
        link = Link.ERROR
        message = reason
        errors++
        pending = -1
        log.stop()
    }
    fun stop() {
        retry?.cancel()
        pending = -1
        job?.cancel()
        log.stop()
        link = Link.DISCONNECTED
    }
    fun start() {
        if (running || switching || !visible) return
        val src = source
        val device = selected
        val rate = bitrate
        if (src == Source.USB) {
            if (rate == 750) { message = R.string.bad_rate; return }
            if (device == null || !qualified || !device.serial || device.dfu) {
                message = R.string.choose_device
                tab = 5
                return
            }
            if (!usb.allowed(device.id)) {
                link = Link.PERMISSION
                pending = device.id
                runCatching { usb.request(device.id) }.onFailure { fail(R.string.denied) }
                return
            }
        }
        val old = job
        link = Link.CONNECTING
        message = 0
        job = viewModelScope.launch {
            withContext(NonCancellable) { old?.join() }
            ensureActive()
            clear()
            last = null
            parser = parserFor(src)
            val reader = parser
            // Serialize UI transitions with stop(), detach and source changes.
            val session = coroutineContext.job
            fun publish(state: Link) {
                viewModelScope.launch {
                    if (session.isActive && parser === reader) link = state
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    val input: CanSource = if (src == Source.SIMULATION) Simulation { demo }
                    else Canable2({ usb.open(requireNotNull(device)) },rate,qualified) {
                        ensureActive()
                        publish(Link.INITIALIZING)
                    }
                    input.run(reader) {
                        ensureActive()
                        publish(if (src == Source.SIMULATION) Link.SIMULATION else Link.NO_DATA)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                fail(if (e is UnrecognizedFirmware) R.string.firmware_error else R.string.usb_error)
            }
        }
    }
}
