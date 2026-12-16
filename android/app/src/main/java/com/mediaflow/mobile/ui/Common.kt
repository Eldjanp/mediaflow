package com.mediaflow.mobile.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Job
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

@Composable
fun MfCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Bg2).border(1.dp, Line, RoundedCornerShape(16.dp)).padding(14.dp),
        content = content,
    )
}

@Composable
fun GradientButton(text: String, icon: Int? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp))
            .background(if (enabled) BrandGradient else androidx.compose.ui.graphics.SolidColor(Line))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

@Composable
fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScrollSafe(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (k, label) ->
            val on = k == selected
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Acc.copy(alpha = 0.22f) else Panel)
                    .border(1.dp, if (on) Acc else Line, RoundedCornerShape(10.dp)).clickable { onSelect(k) }.padding(horizontal = 12.dp, vertical = 8.dp),
            ) { Text(label, fontSize = 13.sp, color = if (on) Txt else Txt2, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
        }
    }
}

@Composable
fun Modifier.horizontalScrollSafe(): Modifier = this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
fun FieldLabel(t: String) = Text(t, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))

/** small thumbnail loaded from the web */
@Composable
fun RemoteThumb(url: String?, modifier: Modifier) {
    var img by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url != null) img = withContext(Dispatchers.IO) {
            try { URL(url).openStream().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() } } catch (_: Exception) { null }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Panel), contentAlignment = Alignment.Center) {
        img?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            ?: Icon(painterResource(R.drawable.ic_play), null, tint = Muted)
    }
}

@Composable
fun JobCard(job: Job, onCancel: () -> Unit, onRemove: () -> Unit) {
    val ctx = LocalContext.current
    MfCard {
        Row(verticalAlignment = Alignment.Top) {
            if (job.kind == "download") { RemoteThumb(job.thumb, Modifier.size(width = 96.dp, height = 56.dp)); Spacer(Modifier.width(10.dp)) }
            Column(Modifier.weight(1f)) {
                Text(job.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    job.error ?: job.status, fontSize = 12.sp, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    color = when (job.state) { Job.State.DONE -> Good; Job.State.FAILED -> Bad; else -> Muted },
                )
            }
            IconButton(onClick = { if (job.state == Job.State.RUNNING) onCancel() else onRemove() }, modifier = Modifier.size(32.dp)) {
                Icon(painterResource(if (job.state == Job.State.RUNNING) R.drawable.ic_close else R.drawable.ic_delete), null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        if (job.state == Job.State.RUNNING) {
            Spacer(Modifier.height(10.dp))
            if (job.progress >= 0f) LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Acc, trackColor = Panel)
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Acc, trackColor = Panel)
        }
        if (job.state == Job.State.FAILED && job.kind == "download") {
            Spacer(Modifier.height(10.dp))
            val err = job.error ?: ""
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                job.retry?.let { r -> SmallAction("Try again", R.drawable.ic_download) { r() } }
                if (err.contains("Sign in", true) || err.contains("bot", true) || err.contains("403")) SmallAction("Sign in to YouTube", R.drawable.ic_play) {
                    ctx.startActivity(android.content.Intent(ctx, com.mediaflow.mobile.LoginActivity::class.java))
                }
            }
        }
        if (job.state == Job.State.DONE && job.outputs.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val (uri, name) = job.outputs.first()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Open", R.drawable.ic_play) { Storage.open(ctx, uri, name) }
                SmallAction("Share", R.drawable.ic_share) { Storage.share(ctx, uri, name) }
                if (job.outputs.size > 1) SmallAction("Folder", R.drawable.ic_folder) { Storage.openFolder(ctx) }
            }
        }
    }
}

@Composable
fun SmallAction(text: String, icon: Int, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Panel).border(1.dp, Line, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, tint = Txt, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(text, fontSize = 13.sp)
    }
}
