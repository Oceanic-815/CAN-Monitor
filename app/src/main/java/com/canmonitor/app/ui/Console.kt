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

val bg = Color(0xFF0B1118)
val panel = Color(0xFF141E29)
val raised = Color(0xFF1B2A39)
val rule = Color(0xFF304050)
val ink = Color(0xFFE6EDF3)
val muted = Color(0xFF9AACBF)
val blue = Color(0xFF51B7FF)
val green = Color(0xFF50E39C)
val amber = Color(0xFFFFB347)
val red = Color(0xFFFF7373)
val shape = RoundedCornerShape(9.dp)
val mono = FontFamily.Monospace
@Composable fun compactDisplay(): Boolean {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    return width < 620 * density.density * density.fontScale
}
fun Double?.fmt() = this?.let { String.format(Locale.US,"%.1f",it) } ?: "—"
@Composable fun duration(us: Long): String {
    val t = us/1000000
    return str(R.string.time,t/3600,t/60%60,t%60)
}
@Composable fun Label(s: String, color: Color = muted, size: Int = 12, bold: Boolean = false,
                      mod: Modifier = Modifier, fixed: Boolean = false) {
    Text(s,mod,color,fontSize = size.sp,fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        fontFamily = if (fixed) mono else FontFamily.SansSerif, lineHeight = (size+4).sp)
}
@Composable fun Action(s: String, on: Boolean = false, color: Color = blue,
                       enabled: Boolean = true, tap: () -> Unit) {
    Box(Modifier.heightIn(min=44.dp).clip(shape).background(if (on) color else raised)
        .clickable(enabled = enabled,onClick = tap).padding(horizontal=13.dp,vertical=8.dp),
        contentAlignment=Alignment.Center) {
        Label(s,if (!enabled) muted.copy(alpha=.5f) else if (on) bg else color,14,true)
    }
}
@Composable fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically,
        content=content)
}
@Composable fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(shape).background(panel).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(9.dp)) {
        Label(title.uppercase(),blue,13,true)
        content()
    }
}
@Composable fun Ask(text: String, cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest=cancel,text={ Text(text) },
        dismissButton={ TextButton(onClick=cancel) { Text(str(R.string.cancel)) } },
        confirmButton={ TextButton(onClick=confirm) { Text(str(R.string.ok)) } })
}
@Composable fun Stat(title: String, value: String, color: Color = ink, mod: Modifier = Modifier) {
    Column(mod.widthIn(min=88.dp).background(panel,shape).padding(horizontal=12.dp,vertical=7.dp)) {
        Label(title.uppercase(),muted,11,true)
        Label(value,color,18,true,fixed=true)
    }
}
@Composable fun Console(m: MonitorModel) {
    val v by m.data.collectAsStateWithLifecycle()
    val holder = rememberSaveableStateHolder()
    val demo = m.source == Source.SIMULATION
    val status = str(when(m.link) {
        Link.DISCONNECTED -> R.string.disconnected
        Link.DETECTED -> R.string.detected
        Link.PERMISSION -> R.string.permission
        Link.CONNECTING -> R.string.connecting
        Link.INITIALIZING -> R.string.initializing
        Link.LISTENING -> R.string.listening
        Link.NO_DATA -> R.string.no_data
        Link.ERROR -> R.string.error
        Link.SIMULATION -> R.string.simulation
    })
    MaterialTheme(colorScheme=darkColorScheme(primary=blue,background=bg,surface=panel,
        surfaceContainerHigh=raised,onSurface=ink,onPrimary=bg,outline=rule)) {
        Column(Modifier.fillMaxSize().background(bg).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal=10.dp,vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            val compact = compactDisplay()
            val tabs = listOf(str(R.string.monitor),str(R.string.compare),str(R.string.graph),str(R.string.logger),str(R.string.dashboard),str(R.string.settings))
            val mode = if (demo) str(R.string.demo_rate,m.demo.rate)
                else if (m.link in listOf(Link.NO_DATA,Link.LISTENING)) str(R.string.silent) else str(R.string.closed)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Image(painterResource(R.drawable.mark),null,Modifier.size(32.dp).clip(shape))
                Label(if (demo) str(R.string.demo) else str(R.string.usb),if (demo) amber else blue,14,true)
                if (v.rec.active && !compact) Label("● "+duration(v.rec.duration),red,13,true)
                Strip {
                    Label(str(R.string.app_name).uppercase(),ink,17,true)
                    Label("• "+status,when (m.link) {
                        Link.ERROR -> red
                        Link.LISTENING,Link.SIMULATION -> green
                        else -> muted
                    },14,true)
                    if (!compact) {
                        Label(str(R.string.bus_rate,m.bitrate))
                        Label(mode,if (demo) muted else amber)
                    }
                }
            }
            if (compact) Row(verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Pick(tabs[m.tab].uppercase(),tabs.indices.toList(),{ tabs[it].uppercase() }) { m.tab=it }
                Column(Modifier.weight(1f)) {
                    Label(str(R.string.bus_rate,m.bitrate),ink)
                    Label(mode,if (demo) muted else amber)
                }
                if (v.rec.active) Label("● "+duration(v.rec.duration),red,12,true)
            } else Strip {
                tabs.forEachIndexed { i,name ->
                    Action(name.uppercase(),m.tab==i,if (m.tab==i) blue else ink) { m.tab=i }
                }
            }
            if (m.message != 0) Label(str(m.message)+"   ×",amber,14,true,
                Modifier.fillMaxWidth().clickable { m.message=0 }.padding(5.dp))
            if (v.rec.failed || v.rec.drops > 0) Label(if (v.rec.failed) str(R.string.record_error) else
                str(R.string.incomplete)+"  −"+v.rec.drops,red,14,true)
            holder.SaveableStateProvider(m.tab) {
                when(m.tab) {
                    0 -> Monitor(m,v)
                    1 -> CompareScreen(m,v)
                    2 -> Graph(m,v)
                    3 -> Logger(m,v)
                    4 -> Dashboard(m,v)
                    5 -> Settings(m,v)
                }
            }
        }
        m.detail?.let { key -> v.snap.rows[key]?.let { Details(m,it,v) } }
    }
}
