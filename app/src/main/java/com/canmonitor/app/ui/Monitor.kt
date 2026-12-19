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

@Composable fun RecordButton(m: MonitorModel, rec: Recording) {
    Action(if (rec.active) "■ "+str(R.string.stop) else "● "+str(R.string.record),rec.active,red,
        !rec.closing && m.link in listOf(Link.SIMULATION,Link.LISTENING,Link.NO_DATA)) { m.record() }
}
@Composable fun Monitor(m: MonitorModel,v: ViewData) {
    var filters by rememberSaveable { mutableStateOf(false) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var info by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var fmt by rememberSaveable { mutableIntStateOf(0) }
    var active by rememberSaveable { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var only by rememberSaveable { mutableStateOf(listOf<String>()) }
    var hidden by rememberSaveable { mutableStateOf(listOf<String>()) }
    val filtered = active || changing || query.isNotBlank() || fmt != 0 || only.isNotEmpty() || hidden.isNotEmpty()
    val snap = m.frozen ?: v.snap
    val rows = remember(snap,only,hidden,fmt,query,active,changing,sort,m.flash,filters) {
        val visible = snap.rows.values.filter { r ->
            (!active || !r.stale) && (!changing || r.changed.any { it != null && snap.at-it < m.flash*1000L }) &&
                (fmt == 0 || r.key.extended == (fmt==2)) && r.key.hex.contains(query,true) &&
                (filters || only.isEmpty() || r.key.hex in only) && r.key.hex !in hidden
        }
        when(sort) {
            1 -> visible.sortedByDescending { it.rate }
            2 -> visible.sortedByDescending { it.count }
            3 -> visible.sortedByDescending { it.last.us }
            else -> visible.sortedBy { it.key }
        }
    }
    val compact = compactDisplay()
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Strip {
            Stat(str(R.string.rate),snap.rate.fmt(),blue)
            Stat(str(R.string.total),snap.total.toString())
            Stat(str(R.string.ids),snap.rows.size.toString())
            if (!compact) {
                Stat(str(R.string.session),duration(snap.duration))
                Stat(str(R.string.errors),v.diag.invalid.toString(),if (v.diag.invalid>0) amber else green)
                Stat(str(R.string.drops),(v.rec.drops+snap.rejected).toString())
            }
            Action(if (compact) "•••" else str(R.string.stats),info,
                if (snap.rejected+v.diag.invalid>0) amber else blue) { info = !info }
        }
        if (info && compact) Label(str(R.string.session)+"  "+duration(snap.duration))
        if (info) Label(str(R.string.stats_text,snap.total-snap.ext,snap.ext,v.diag.invalid,
            v.diag.unsupported,v.diag.usbErrors,snap.rejected,v.rec.drops))
        Strip {
            Action(if (m.running) str(R.string.disconnect) else str(R.string.connect),!m.running) { if (m.running) m.stop() else m.start() }
            Action(if (m.frozen==null) str(R.string.freeze) else str(R.string.resume),m.frozen!=null,amber) {
                m.frozen = if (m.frozen==null) v.snap else null
            }
            RecordButton(m,v.rec)
            Action(if (filters && only.isNotEmpty()) str(R.string.apply_selection,only.size)
                else str(R.string.filter)+(if (filtered) " • "+rows.size else ""),filters||filtered) { filters=!filters }
            Action(str(R.string.clear),false,muted) { clear=true }
            if (m.frozen!=null) Label(str(R.string.frozen),amber)
        }
        if (clear) Ask(str(R.string.clear_text),{clear=false}) { m.clear(); clear=false }
        if (filters) Strip {
            OutlinedTextField(query,{ q -> query=q.filter { it.isDigit() || it.uppercaseChar() in 'A'..'F' }.take(8) },
                Modifier.width(140.dp),singleLine=true,placeholder={ Text(str(R.string.search)) })
            Action(listOf(str(R.string.all),"STD","EXT")[fmt],fmt!=0) { fmt=(fmt+1)%3 }
            Action(str(R.string.active),active) { active=!active }
            Action(str(R.string.changing),changing) { changing=!changing }
            Action(str(R.string.sort)+" · "+listOf("ID","Hz",str(R.string.count),str(R.string.last))[sort]) { sort=(sort+1)%4 }
            Action(str(R.string.reset)+" ("+only.size+"/"+hidden.size+")",false,amber) {
                query=""; fmt=0; active=false; changing=false; only=emptyList(); hidden=emptyList(); sort=0
            }
        }
        if (rows.isEmpty()) Label(str(R.string.empty),muted,16,mod=Modifier.padding(16.dp))
        val scroll = rememberScrollState()
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val columns = if (compact) listOf(76,38,30,180,72,78,99,95) else listOf(94,54,46,286,72,78,99,95)
        val minWidth = ((columns.sum() + if (filters) 220 else 14)*scale).dp
        val tableWidth = maxOf(maxWidth,minWidth)
        Column(Modifier.horizontalScroll(scroll).width(tableWidth)) {
            val w = columns.map { (it*scale).dp + (tableWidth-minWidth)/8 }
            Row(Modifier.fillMaxWidth().background(raised).padding(7.dp)) {
                listOf("ID",str(R.string.kind),"DLC",str(R.string.data),"Hz",str(R.string.period),str(R.string.count),str(R.string.seen)).forEachIndexed { i,s ->
                    val order = listOf(0,4,6,7).indexOf(i)
                    Label(s+if (order==sort) (if (sort==0) " ↑" else " ↓") else "",if (order==sort) blue else muted,12,true,
                        Modifier.width(w[i]).clickable(enabled=order>=0) { sort=order })
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(rows,key={ _,r -> r.key.hex }) { n,r ->
                    val f = r.last
                    val c = if (r.stale) muted.copy(alpha=.6f) else ink
                    Row(Modifier.fillMaxWidth().background(if (n%2==0) panel else bg)
                        .clickable { m.detail=r.key }.heightIn(min=43.dp).padding(horizontal=7.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Label(r.key.hex,if (r.stale) c else blue,15,true,Modifier.width(w[0]),true)
                        Label(r.key.format,if (r.stale) c else muted,12,false,Modifier.width(w[1]))
                        Label(f.dlc.toString(),c,14,false,Modifier.width(w[2]),true)
                        Row(Modifier.width(w[3])) {
                            if (f.remote) Label("RTR",amber)
                            repeat(f.size) { i ->
                                val lit = r.changed[i]?.let { snap.at-it < m.flash*1000L } == true && !r.stale
                                Label(f.byte(i)!!.hexByte(),if (lit) green else c,if(compact) 14 else 16,true,
                                    Modifier.width(((if(compact) 22 else 34)*scale).dp)
                                        .background(if(lit) green.copy(.12f) else Color.Transparent,shape)
                                        .padding(horizontal=if(compact) 2.dp else 4.dp,vertical=3.dp),true)
                            }
                        }
                        listOf(r.rate.fmt(),r.period.fmt(),r.count.toString(),((snap.at-f.us)/1000).toString())
                            .forEachIndexed { i,s -> Label(s,c,13,false,Modifier.width(w[i+4]),true) }
                        if (filters) {
                            val id = r.key.hex
                            Action(str(R.string.select),id in only) { only=if(id in only) only-id else only+id }
                            Action(str(R.string.hide)) { only=only-id; hidden=hidden+id }
                        }
                    }
                }
            }
        }
        }
    }
}
@Composable fun Details(m: MonitorModel,r: Row,v: ViewData) {
    val f = r.last
    Dialog(onDismissRequest={m.detail=null}) {
        Column(Modifier.background(panel,shape).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Strip {
                Label(r.key.hex+" · "+r.key.format+" · DLC "+f.dlc,blue,18,true,fixed=true)
                Action(str(R.string.close)) { m.detail=null }
            }
            Label(f.hex+if(f.remote) " RTR" else "",ink,15,fixed=true)
            Label("${r.count} ×   ${r.rate.fmt()} Hz   "+str(R.string.avg)+" ${r.average.fmt()} ms")
            Label(str(R.string.last)+" ${(v.snap.at-f.us)/1000} ms   "+str(R.string.changed)+" "+
                (r.changed.filterNotNull().maxOrNull()?.let { "${(v.snap.at-it)/1000} ms" } ?: "—"))
            Label("     HEX   DEC   B7 → B0",fixed=true)
            Label(str(R.string.initial))
            repeat(f.size) { i ->
                val b=f.byte(i)!!
                Strip {
                    Action("#$i") { m.graph(r.key,i) }
                    Label(b.hexByte()+"  "+b.toString().padStart(3),ink,14,true,fixed=true)
                    for (bit in 7 downTo 0) {
                        val changed = r.previous?.byte(i)?.let { (it xor b) and (1 shl bit) != 0 } == true
                        Label(((b shr bit) and 1).toString(),if (changed) green else muted,14,true,fixed=true)
                    }
                }
            }
            Label(str(R.string.recent),blue)
            v.history.asReversed().forEach {
                Label("−${(v.snap.at-it.us)/1000} ms    "+it.hex,ink,12,fixed=true)
            }
        }
    }
}
