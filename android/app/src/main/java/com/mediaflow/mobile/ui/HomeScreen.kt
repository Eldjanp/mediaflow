package com.mediaflow.mobile.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Job
import com.mediaflow.mobile.Jobs
import com.mediaflow.mobile.MainActivity
import com.mediaflow.mobile.PlayerHolder
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Transcriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

@Composable
fun HomeScreen(act: MainActivity, go: (Int) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Transcriber.loadAll(ctx) } }
    val recent = remember { PlayerHolder.recent(ctx).filter { !it.isAudio }.take(10) }
    val running = Jobs.running()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Hero(act, go) }
        item {
            SectionTitle("Tools")
            Spacer(Modifier.height(8.dp))
            val mods = MODULES.drop(1)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                mods.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { m ->
                            val i = MODULES.indexOf(m)
                            val count = when (m.key) {
                                "download" -> Jobs.downloads.count { it.state == Job.State.RUNNING }
                                "convert" -> Jobs.conversions.count { it.state == Job.State.RUNNING }
                                "transcribe" -> Transcriber.running.value.size
                                else -> if (PlayerHolder.isPlaying) 1 else 0
                            }
                            ModuleTile(m, count, Modifier.weight(1f)) { go(i) }
                        }
                    }
                }
            }
        }
        if (running.isNotEmpty()) {
            item { SectionTitle("Working now") }
            items(running, key = { it.id + it.kind }) { j ->
                MfCard(Modifier.clickable { go(when (j.kind) { "download" -> 1; "transcribe" -> 3; else -> 4 }) }) {
                    Text(j.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(j.status, color = Muted, fontSize = 12.sp, maxLines = 2)
                    Spacer(Modifier.height(8.dp))
                    if (j.progress >= 0) GradientProgress(j.progress) else LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = Acc, trackColor = Panel)
                }
            }
        }
        if (recent.isNotEmpty()) item {
            SectionTitle("Continue watching", "Player") { go(2) }
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(recent, key = { it.uri.toString() }) { r ->
                    val prog = remember(r.uri) { PlayerHolder.progressOf(r.uri) }
                    Column(Modifier.width(170.dp).clip(RoundedCornerShape(18.dp)).background(Bg2).border(1.dp, Line, RoundedCornerShape(18.dp)).clickable { PlayerHolder.open(ctx, listOf(r)) }) {
                        Box(Modifier.fillMaxWidth().height(96.dp).background(Brush.linearGradient(listOf(Acc.copy(alpha = .55f), Pink.copy(alpha = .45f)))), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(42.dp).clip(RoundedCornerShape(50)).background(Color(0x55000000)), contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_play), null, tint = Color.White)
                            }
                            if (r.subs != null) Text("CC", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color(0x66000000), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                            if (prog > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(prog).height(4.dp).background(Color.White))
                        }
                        Text(r.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
                    }
                }
            }
        }
        val projects = Transcriber.projects.take(3)
        if (projects.isNotEmpty()) {
            item { SectionTitle("Transcriptions", "All") { go(3) } }
            items(projects, key = { it.id }) { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Bg2).border(1.dp, Line, RoundedCornerShape(18.dp)).clickable { go(3) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(MODULES[3].brush), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_mic), null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (Transcriber.running.value.containsKey(p.id)) "Working…" else if (p.ready) "${p.cues.size} lines · ready to play" else "Not finished", color = Muted, fontSize = 12.sp)
                    }
                    if (p.ready && p.source != null) Box(Modifier.size(38.dp).clip(RoundedCornerShape(50)).background(BrandGradient).clickable { p.playItem()?.let { PlayerHolder.open(ctx, listOf(it)) } }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_play), "Play", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Hero(act: MainActivity, go: (Int) -> Unit) {
    val ctx = LocalContext.current
    var link by remember { mutableStateOf("") }
    val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val hello = when (h) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    fun start() { if (link.isNotBlank()) { act.sharedUrl.value = link.trim(); link = "" } }
    Column(
        Modifier.fillMaxWidth().shadow(16.dp, RoundedCornerShape(28.dp), ambientColor = Acc, spotColor = Pink).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF5B3BFF), Color(0xFFB04BFF), Pink))).padding(20.dp),
    ) {
        Text("$hello 👋", color = Color.White.copy(alpha = .9f), fontSize = 14.sp)
        Text("What shall we do today?", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = .18f)).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_link), null, tint = Color.White, modifier = Modifier.size(18.dp))
            TextField(link, { link = it }, singleLine = true, placeholder = { Text("Paste a link to download…", color = Color.White.copy(alpha = .75f)) },
                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { start() }), modifier = Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White).clickable {
                if (link.isBlank()) {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()?.let { t -> if (t.startsWith("http")) link = t }
                } else start()
            }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(if (link.isBlank()) "Paste" else "Go", color = Color(0xFF5B3BFF), fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickChip("▶ Play a video") { go(2) }
            QuickChip("🎙 Subtitles") { go(3) }
            QuickChip("⇄ Convert") { go(4) }
        }
    }
}

@Composable
private fun QuickChip(t: String, onClick: () -> Unit) =
    Text(t, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .18f)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))

@Composable
private fun ModuleTile(m: Module, count: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(150.dp).shadow(10.dp, RoundedCornerShape(24.dp), ambientColor = m.a, spotColor = m.b).clip(RoundedCornerShape(24.dp))
            .background(m.brush).clickable(onClick = onClick).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(Color.White.copy(alpha = .22f)), contentAlignment = Alignment.Center) {
                Icon(painterResource(m.icon), null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.weight(1f))
            if (count > 0) Text(if (m.key == "player") "▶" else "$count", color = m.a, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(m.title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Text(m.sub, color = Color.White.copy(alpha = .85f), fontSize = 11.sp, maxLines = 2, lineHeight = 14.sp)
    }
}
