package com.canmonitor.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.canmonitor.app.*
import com.canmonitor.app.R
import com.canmonitor.app.data.*
import com.canmonitor.app.domain.*
import com.canmonitor.app.domain.Key
import java.io.File
import java.util.Locale

@Composable fun Logger(m: MonitorModel,v: ViewData) {
    val r=v.rec
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    val context=androidx.compose.ui.platform.LocalContext.current
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if(uri!=null) exporting?.let { m.fileAction(File(it),uri) }
    }
    LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item {
            Section(str(R.string.logger)+"   ·   "+if(m.source==Source.USB) str(R.string.usb) else str(R.string.simulation)) {
                Strip {
                    RecordButton(m,r)
                    Label(if(r.active) str(R.string.recording) else if(r.closing) str(R.string.closing) else str(R.string.idle),if(r.active) red else muted)
                    Stat(str(R.string.session),duration(r.duration))
                    Stat(str(R.string.frames),r.rows.toString())
                    Stat(str(R.string.bytes),r.bytes.toString())
                    Stat(str(R.string.drops),r.drops.toString())
                }
                Label(str(R.string.logs))
                Label(str(R.string.free)+"   ${m.free/1048576} MiB")
            }
        }
        item { Label(str(R.string.saved)+"  ·  "+m.files.size,ink,16,true) }
        items(m.files,key={it.file.name}) { saved ->
            val f=saved.file
            Section(f.name) {
                Label("${saved.bytes} "+str(R.string.bytes))
                Strip {
                    Action(str(R.string.export)) { exporting=f.path; pick.launch(f.name) }
                    Action(str(R.string.share)) {
                        runCatching {
                            val uri=FileProvider.getUriForFile(context,context.packageName+".logs",f)
                            val send=Intent(Intent.ACTION_SEND).setType("text/csv")
                                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send,null))
                        }.onFailure { m.message=R.string.file_error }
                    }
                    Action(str(R.string.delete),false,red) { deleting=f.path }
                }
            }
        }
    }
    deleting?.let {
        Ask(str(R.string.confirm_delete,File(it).name),{deleting=null}) {
            m.fileAction(File(it),null); deleting=null
        }
    }
}
@Composable fun Dashboard(m: MonitorModel,v: ViewData) {
    val demo=m.source==Source.SIMULATION
    val drive=v.snap.rows[Key(0x101)]?.takeIf { demo && !it.stale }?.last
    val flags=v.snap.rows[Key(0x102)]?.takeIf { demo && !it.stale }?.last?.byte(0)
    val na=str(R.string.not_set)
    val values=listOf(
        str(R.string.speed) to (drive?.let { "${it.byte(0)} km/h" } ?: na),
        str(R.string.rpm) to (drive?.let { "${it.byte(1)!!*256+it.byte(2)!!}" } ?: na),
        str(R.string.temp) to (drive?.let { "${it.byte(3)!!-40} °C" } ?: na),
        str(R.string.doors) to (flags?.let { if(it and 3 != 0) str(R.string.on) else str(R.string.off) } ?: na),
        str(R.string.lights) to (flags?.let { if(it and 12 != 0) str(R.string.on) else str(R.string.off) } ?: na),
        str(R.string.battery) to na, str(R.string.fuel) to na, str(R.string.angle) to na
    )
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Label(if (demo) str(R.string.demo_values) else meganeII.name+" · "+str(R.string.not_configured),amber,16,true)
        BoxWithConstraints {
            val cols=if(maxWidth>660.dp) 4 else 2
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                values.chunked(cols).forEach { line ->
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        line.forEach { (label,value) -> Stat(label,value,if(value==na) muted else blue,Modifier.weight(1f)) }
                    }
                }
            }
        }
        if(demo) DemoPanel(m)
    }
}
@Composable fun Settings(m: MonitorModel,v: ViewData) {
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Section(str(R.string.source)) {
            Strip {
                Action(str(R.string.simulation),m.source==Source.SIMULATION,amber) { m.change(Source.SIMULATION) }
                Action(str(R.string.usb),m.source==Source.USB) { m.change(Source.USB) }
                Action(if(m.running) str(R.string.disconnect) else str(R.string.connect)) { if(m.running) m.stop() else m.start() }
            }
            Label(str(R.string.switch_src))
            Strip {
                Pick(str(R.string.bus_rate,m.bitrate),bitrates,{ "$it kbit/s" },m::speed)
                if(m.source==Source.SIMULATION) {
                    Label(str(R.string.intensity))
                    Pick(str(R.string.demo_rate,m.demo.rate),listOf(100,500,1000,3000,5000),{ it.toString() }) {
                        m.demo=m.demo.copy(rate=it)
                    }
                }
            }
        }
        if(m.source==Source.USB) {
            Section(str(R.string.hardware)) {
                Action(str(R.string.refresh)) { m.scan() }
                if (m.devices.isEmpty()) Label(str(R.string.no_devices))
                m.devices.forEach { d ->
                    Label(d.label,ink)
                    if(d.dfu) Label(str(R.string.dfu),amber)
                    else if(!d.serial) Label(str(R.string.unsupported),amber)
                    else Action(str(R.string.choose),m.selected==d,enabled=!m.running) { m.select(d) }
                }
                Label(str(R.string.profile),blue)
                Label(str(R.string.blocked),amber)
                Action(str(R.string.qualify),m.qualified,enabled=m.selected!=null && !m.running) {
                    m.qualified=!m.qualified; m.save()
                }
                Strip {
                    Action(str(R.string.auto),m.auto) { m.auto=!m.auto; m.save() }
                    Action(str(R.string.retry),m.reconnect) { m.reconnect=!m.reconnect; m.save() }
                }
            }
        }
        Section(str(R.string.display)) {
            Strip {
                Pick(str(R.string.refresh)+" ${m.fps} Hz",listOf(10,15,20),{ "$it Hz" }) { m.fps=it; m.save() }
                Pick(str(R.string.highlight)+" ${m.flash} ms",listOf(200,400,800,1200),{ "$it ms" }) { m.flash=it; m.save() }
                Pick(str(R.string.stale_time)+" ${m.timeout} ms",listOf(500,1000,2000,5000),{ "$it ms" }) {
                    m.timeout=it; m.save()
                }
            }
        }
        Section(str(R.string.logging)) {
            Label(str(R.string.logs))
            Label(str(R.string.free)+"   ${m.free/1048576} MiB")
            Action(str(R.string.logger),v.rec.active) { m.tab=3 }
        }
        Section(str(R.string.about)) {
            Label(str(R.string.app_name)+"   "+str(R.string.version,BuildConfig.VERSION_NAME,BuildConfig.VERSION_CODE),ink,15,true)
            Label(str(R.string.libraries))
        }
    }
}
