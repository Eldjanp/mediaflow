package com.mediaflow.mobile.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Converter
import com.mediaflow.mobile.Job
import com.mediaflow.mobile.Jobs
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun fmt(s: Double): String { val t = s.coerceAtLeast(0.0); val m = (t / 60).toInt(); val sec = t - m * 60; return "%d:%04.1f".format(java.util.Locale.US, m, sec) }

private fun guessTool(ctx: android.content.Context, uris: List<Uri>): Converter.Tool {
    val mime = ctx.contentResolver.getType(uris[0]) ?: ""
    val id = when {
        mime.startsWith("video") -> "vconvert"; mime.startsWith("audio") -> "audio"; mime.startsWith("image") -> "image"; mime == "application/pdf" -> "pdfword"
        mime.contains("spreadsheet") || mime.contains("csv") -> "excelpdf"; mime.contains("word") || mime.contains("opendocument.text") || mime.contains("rtf") -> "wordpdf"
        else -> "vconvert"
    }
    return Converter.TOOLS.first { it.id == id }
}

@Composable
fun ConverterScreen(shared: List<Uri>, consumed: () -> Unit) {
    val ctx = LocalContext.current
    var tool by remember { mutableStateOf<Converter.Tool?>(null) }
    var files by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val opts = remember { mutableStateMapOf<String, String>() }
    var dur by remember { mutableDoubleStateOf(0.0) }
    var range by remember { mutableStateOf(0f..1f) }
    var group by rememberSaveable { mutableStateOf("All") }

    LaunchedEffect(shared) { if (shared.isNotEmpty()) { val t = guessTool(ctx, shared); tool = t; files = shared; opts.clear(); t.opts.forEach { opts[it.key] = it.def }; consumed() } }
    LaunchedEffect(files, tool) {
        dur = if (files.isNotEmpty() && tool?.range == true) withContext(Dispatchers.IO) { Converter.durationOf(ctx, files[0]) } else 0.0
        range = 0f..(if (tool?.id == "gif") (minOf(dur, 6.0) / dur.coerceAtLeast(0.001)).toFloat() else 1f)
    }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) files = (files + it).distinct() }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) files = listOf(it) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val t = tool
        if (t == null) {
            item {
                Text("Convert videos, music, pictures and documents on your phone. Nothing is uploaded.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Chips(listOf("All" to "All (${Converter.TOOLS.size})") + Converter.GROUPS.map { g -> g to g }, group) { group = it }
            }
            Converter.TOOLS.filter { group == "All" || it.group == group }.groupBy { it.group }.forEach { (gname, list) ->
                item { Text(gname, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
                list.chunked(2).forEach { row ->
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { tl ->
                                Column(
                                    Modifier.weight(1f).heightIn(min = 112.dp).clip(RoundedCornerShape(20.dp)).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(groupColor(tl.group).copy(alpha = .16f), Bg2))).border(1.dp, groupColor(tl.group).copy(alpha = .35f), RoundedCornerShape(20.dp))
                                        .clickable { tool = tl; files = emptyList(); opts.clear(); tl.opts.forEach { opts[it.key] = it.def } }.padding(12.dp),
                                ) {
                                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(groupColor(tl.group), groupColor2(tl.group)))), contentAlignment = Alignment.Center) {
                                        Icon(painterResource(tl.icon), null, tint = Color.White, modifier = Modifier.size(20.dp))
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(tl.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(tl.desc, color = Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { tool = null }, colors = ButtonDefaults.buttonColors(containerColor = Acc), shape = RoundedCornerShape(12.dp)) {
                        Icon(painterResource(R.drawable.ic_back), null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("All tools", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column { Text(t.title, fontWeight = FontWeight.Bold, fontSize = 17.sp); Text(t.desc, color = Muted, fontSize = 12.sp) }
                }
            }
            item {
                MfCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (files.isEmpty()) "Files" else "${files.size} file${if (files.size > 1) "s" else ""}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (files.isNotEmpty()) TextButton(onClick = { files = emptyList() }) { Text("Clear", color = Muted) }
                    }
                    files.take(if (t.ordered) 40 else 8).forEachIndexed { i, u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}. " + Storage.displayName(ctx, u), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (t.ordered && files.size > 1) {
                                IconButton(onClick = { if (i > 0) files = files.toMutableList().also { java.util.Collections.swap(it, i, i - 1) } }, enabled = i > 0, modifier = Modifier.size(30.dp)) { Icon(painterResource(R.drawable.ic_up), "Up", modifier = Modifier.size(18.dp)) }
                                IconButton(onClick = { if (i < files.size - 1) files = files.toMutableList().also { java.util.Collections.swap(it, i, i + 1) } }, enabled = i < files.size - 1, modifier = Modifier.size(30.dp)) { Icon(painterResource(R.drawable.ic_down), "Down", modifier = Modifier.size(18.dp)) }
                            }
                            IconButton(onClick = { files = files.filterIndexed { j, _ -> j != i } }, modifier = Modifier.size(30.dp)) { Icon(painterResource(R.drawable.ic_close), "Remove", tint = Muted, modifier = Modifier.size(16.dp)) }
                        }
                    }
                    if (files.size > (if (t.ordered) 40 else 8)) Text("… and ${files.size - (if (t.ordered) 40 else 8)} more", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { val m = t.mimes; if (t.multi) pickMany.launch(m) else pickOne.launch(m) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Icon(painterResource(R.drawable.ic_add), null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (files.isEmpty()) "Choose ${if (t.multi) "files" else "a file"}" else if (t.multi) "Add more files" else "Choose another file")
                    }
                }
            }
            if (t.range && files.isNotEmpty() && dur > 0) item {
                MfCard {
                    Text(if (t.id == "gif") "Part to turn into a GIF" else "Part to keep", fontWeight = FontWeight.Bold)
                    Text("Drag the two handles", color = Muted, fontSize = 12.sp)
                    RangeSlider(value = range, onValueChange = { range = it }, valueRange = 0f..1f, colors = SliderDefaults.colors(thumbColor = Color(0xFFFFCF3A), activeTrackColor = Acc))
                    Row {
                        Text("Start ${fmt(range.start * dur)}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("Length ${fmt((range.endInclusive - range.start) * dur)}", fontSize = 13.sp, color = Cyan, modifier = Modifier.weight(1f))
                        Text("End ${fmt(range.endInclusive * dur)}", fontSize = 13.sp)
                    }
                }
            }
            if (t.opts.isNotEmpty()) item {
                MfCard {
                    t.opts.forEach { o ->
                        FieldLabel(o.label)
                        if (o.text) OutlinedTextField(value = opts[o.key] ?: o.def, onValueChange = { opts[o.key] = it }, singleLine = true, placeholder = { Text(o.hint) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                        else Chips(o.choices, opts[o.key] ?: o.def) { opts[o.key] = it }
                    }
                }
            }
            item {
                GradientButton("Convert", R.drawable.ic_convert, enabled = files.isNotEmpty()) {
                    val r = if (t.range && dur > 0) (range.start * dur).toDouble() to (range.endInclusive * dur).toDouble() else null
                    Converter.start(ctx, t, files, opts.toMap(), r)
                    files = emptyList()
                }
                Spacer(Modifier.height(4.dp))
                Text("Results are saved in Download/MediaFlow.", color = Muted, fontSize = 11.sp)
            }
        }
        if (Jobs.conversions.isNotEmpty()) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Conversions", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { Jobs.conversions.removeAll { it.state != Job.State.RUNNING } }) { Text("Clear finished", color = Muted) }
            }
        }
        items(Jobs.conversions, key = { it.id }) { j -> JobCard(j, onCancel = { Converter.cancel(j) }, onRemove = { Jobs.conversions.remove(j) }) }
    }
}

fun groupColor(g: String) = when (g) { "Images" -> Green; "Documents" -> Orange; else -> Acc }
fun groupColor2(g: String) = when (g) { "Images" -> Cyan; "Documents" -> Pink; else -> Pink }
