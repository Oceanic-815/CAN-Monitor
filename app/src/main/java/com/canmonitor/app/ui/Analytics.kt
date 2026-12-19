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

@Composable fun DemoPanel(m: MonitorModel) {
    val d = m.demo
    Strip {
        Label(str(R.string.demo),amber,13,true)
        listOf(str(R.string.driver),str(R.string.passenger),str(R.string.left),str(R.string.right)).forEachIndexed { i,title ->
            val bit = 1 shl i
            Action(title,d.flags and bit != 0,amber) { m.demo = d.copy(flags=d.flags xor bit) }
        }
        Action(str(R.string.intermittent),d.present) { m.demo=d.copy(present=!d.present) }
        Action(str(R.string.corrupt),d.corrupt) { m.demo=d.copy(corrupt=!d.corrupt) }
    }
    Strip {
        listOf(str(R.string.speed) to d.speed,str(R.string.rpm) to d.rpm,str(R.string.temp) to d.temp).forEachIndexed { i,(label,n) ->
            Label("$label $n",ink,14,true)
            Slider(n.toFloat(),{
                m.demo = when(i) {
                    0 -> m.demo.copy(speed=it.toInt())
                    1 -> m.demo.copy(rpm=it.toInt())
                    else -> m.demo.copy(temp=it.toInt())
                }
            },Modifier.width(150.dp),valueRange=when(i) { 0 -> 0f..240f; 1 -> 0f..8000f; else -> -40f..130f })
        }
    }
}
@Composable fun CompareScreen(m: MonitorModel,v: ViewData) {
    var changes by rememberSaveable { mutableStateOf(true) }
    var show by rememberSaveable { mutableStateOf(false) }
    var controls by rememberSaveable { mutableStateOf(true) }
    val a=m.a
    val b=m.b
    val diffs=remember(a,b,show,changes) {
        if (!show || a==null || b==null) emptyList()
        else compare(a,b).filter { !changes || it.different }
    }
    LazyColumn(verticalArrangement=Arrangement.spacedBy(7.dp)) {
        item {
            Strip {
                Action(str(R.string.take)+" A",a!=null) { m.a=v.snap; show=false }
                Action(str(R.string.take)+" B",b!=null) { m.b=v.snap; show=false }
                Action(str(R.string.compare),show,green,a!=null && b!=null) { show=true }
                Action(str(R.string.only_changes),changes) { changes=!changes }
                Action(str(R.string.clear)) { m.a=null; m.b=null; show=false }
                if (m.source==Source.SIMULATION) Action(str(R.string.demo_controls),controls,amber) { controls=!controls }
            }
        }
        if (m.source==Source.SIMULATION && controls) item { DemoPanel(m) }
        item {
            Label(str(R.string.snapshots))
            Label("A  ${a?.duration?.div(1000) ?: "—"} ms    B  ${b?.duration?.div(1000) ?: "—"} ms    Δ  ${diffs.size}",blue)
        }
        items(diffs,key={it.key.hex}) { d ->
            Section(d.key.hex+" · "+d.key.format+"   "+when {
                d.a==null -> str(R.string.new_id)
                d.b==null -> str(R.string.missing)
                else -> ""
            }) {
                listOf(d.a,d.b).forEachIndexed { i,r -> if (r!=null) {
                    val t=if(i==0) a else b
                    Label((if(i==0) "A" else "B")+"   ${r.last.dlc}   "+
                        (if(r.last.remote) "RTR" else r.last.hex)+
                        "   −${(t!!.at-r.last.us)/1000} ms "+(if(r.stale) str(R.string.stale) else ""),ink,14,fixed=true)
                } }
                Label("XOR     "+d.xor.joinToString(" ") { it?.hexByte() ?: "--" },green,14,fixed=true)
                d.xor.forEachIndexed { i,x ->
                    if (x!=null && x!=0) {
                        val before=d.a!!.last.byte(i)!!
                        Label(str(R.string.byte_label)+" $i    "+(7 downTo 0).filter { x and (1 shl it)!=0 }.joinToString("   ") {
                            val old=before shr it and 1
                            "B$it  $old → ${old xor 1}"
                        },green,14,fixed=true)
                    }
                }
            }
        }
    }
}
@Composable fun <T> Pick(label: String, options: List<T>, title: (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Action("$label  ▾",enabled=options.isNotEmpty()) { open=true }
        DropdownMenu(open,{open=false},Modifier.heightIn(max=310.dp)) {
            options.forEach { item -> DropdownMenuItem(text={ Text(title(item)) },onClick={
                open=false; choose(item)
            }) }
        }
    }
}
@Composable fun Graph(m: MonitorModel,v: ViewData) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var bit by rememberSaveable { mutableIntStateOf(0) }
    var window by rememberSaveable { mutableIntStateOf(10) }
    val k=m.watch
    val idx=m.index
    val row=v.snap.rows[k]
    val span=window*1000000L
    val start=v.snap.at-span
    val points=remember(v.samples,start,mode,idx,bit) {
        v.samples.mapNotNull { f ->
            if(f.us<start || f.key!=k) return@mapNotNull null
            val u=f.byte(idx) ?: return@mapNotNull null
            val y=when(mode) { 0 -> u; 1 -> u.toByte().toInt(); else -> u shr bit and 1 }
            (f.us-start).toFloat()/span to y
        }
    }
    val fresh=row!=null && !row.stale && row.last.byte(idx)!=null && points.isNotEmpty()
    val low=if(mode==1) -128 else 0
    val high=listOf(255,127,1)[mode]
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Strip {
            Pick(k?.hex ?: str(R.string.choose_id),v.snap.rows.values.filter { it.last.size>0 }.map { it.key }.sorted(),
                { it.hex }) { m.graph(it,0) }
            Pick(str(R.string.byte_label)+" $idx",(0..7).toList(),{ it.toString() }) { m.index=it }
            listOf(str(R.string.unsigned),str(R.string.signed),str(R.string.bit)).forEachIndexed { i,s -> Action(s,mode==i) { mode=i } }
            if(mode==2) Pick("B$bit",(0..7).toList(),{"B$it"}) { bit=it }
            listOf(10,30,60).forEach { s -> Action("$s s",window==s) { window=s } }
        }
        if (k==null) Label(str(R.string.graph_hint),amber) else {
            Strip {
                Stat(str(R.string.current),if(fresh) points.last().second.toString() else "—",green)
                Stat(str(R.string.min),points.minOfOrNull { it.second }?.toString() ?: "—")
                Stat(str(R.string.max),points.maxOfOrNull { it.second }?.toString() ?: "—")
                Stat(str(R.string.avg),if(points.isEmpty()) "—" else points.map { it.second }.average().fmt())
            }
            if (!fresh) Label(str(R.string.none),amber)
            Row(Modifier.fillMaxWidth().background(panel,shape).padding(12.dp)) {
                Column(Modifier.height(208.dp).width(43.dp),verticalArrangement=Arrangement.SpaceBetween) {
                    Label(high.toString()); Label(low.toString())
                }
                Column {
                    Canvas(Modifier.fillMaxWidth().height(208.dp)) {
                        for(i in 0..4) {
                            val y=size.height*i/4
                            drawLine(rule,Offset(0f,y),Offset(size.width,y))
                            val x=size.width*i/4
                            drawLine(rule,Offset(x,0f),Offset(x,size.height))
                        }
                        val path=Path()
                        var last=-1f
                        points.forEach { (x,y) ->
                            val px=x*size.width
                            val py=size.height*(high-y)/(high-low)
                            if(last<0 || (x-last)*window*1000 > m.timeout) path.moveTo(px,py)
                            else path.lineTo(px,py)
                            last=x
                        }
                        drawPath(path,blue,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        Label("−$window s"); Label("−${window/2} s"); Label(str(R.string.now))
                    }
                }
            }
        }
    }
}
