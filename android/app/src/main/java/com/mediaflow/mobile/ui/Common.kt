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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
    val dark = LocalPal.current.dark
    Column(
        modifier.fillMaxWidth()
            .shadow(if (dark) 0.dp else 2.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(Bg2)
            .border(1.dp, Line, RoundedCornerShape(20.dp))
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(t: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
        if (action != null) Text(action, color = Acc, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(6.dp))
    }
}

@Composable
fun GradientButton(text: String, icon: Int? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.95f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f), label = "press")
    // a soft light that moves across the button
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "sheen")
    val x by t.animateFloat(-0.6f, 1.6f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(2600, delayMillis = 900, easing = androidx.compose.animation.core.LinearEasing)), label = "sheenX")
    Box(
        modifier.fillMaxWidth().height(54.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) BrandGradientH else androidx.compose.ui.graphics.SolidColor(Line))
            .clickable(enabled = enabled, interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick)
            .drawWithContent {
                drawContent()
                if (enabled) drawRect(androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = .22f), Color.Transparent),
                    start = androidx.compose.ui.geometry.Offset(size.width * x - size.height * 2, 0f), end = androidx.compose.ui.geometry.Offset(size.width * x, size.height)))
            },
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
        options.forEach { (k, label) -> Chip(label, k == selected) { onSelect(k) } }
    }
}

/** A filled label: tinted when off, solid accent when on – the change is animated. */
@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(if (on) Acc else Acc.copy(alpha = if (LocalPal.current.dark) .16f else .09f), androidx.compose.animation.core.tween(250), label = "chipBg")
    val fg by androidx.compose.animation.animateColorAsState(if (on) Color.White else AccText, androidx.compose.animation.core.tween(250), label = "chipFg")
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.92f else if (on) 1.03f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f), label = "chipScale")
    Box(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(50)).background(bg)
            .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current) { onClick() }.padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label, fontSize = 13.sp, color = fg, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium) }
}

@Composable
fun Modifier.horizontalScrollSafe(): Modifier = this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
fun FieldLabel(t: String) = Text(t, color = Txt2, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))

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
            if (job.progress >= 0f) GradientProgress(job.progress)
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
fun GradientProgress(p: Float) {
    val v by androidx.compose.animation.core.animateFloatAsState(p.coerceIn(0f, 1f), label = "progress")
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Panel)) {
        Box(Modifier.fillMaxWidth(v).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Acc))
    }
}

@Composable
fun SmallAction(text: String, icon: Int, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.93f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f), label = "smallScale")
    val bg by androidx.compose.animation.animateColorAsState(if (pressed) Acc else Acc.copy(alpha = if (LocalPal.current.dark) .18f else .10f), label = "smallBg")
    val fg = if (pressed) Color.White else AccText
    Row(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(50)).background(bg)
            .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, tint = fg, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(text, fontSize = 13.sp, color = fg, fontWeight = FontWeight.SemiBold)
    }
}

/** Second button of the app: filled with a light accent tint, springs when pressed (replaces the outlined buttons everywhere). */
@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(14.dp), content: @Composable RowScope.() -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.95f else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f), label = "btnScale")
    val bg by androidx.compose.animation.animateColorAsState(if (pressed) Acc.copy(alpha = .30f) else Acc.copy(alpha = if (LocalPal.current.dark) .18f else .10f), label = "btnBg")
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides (if (enabled) AccText else Muted)) {
        Row(
            modifier.defaultMinSize(minHeight = 44.dp).graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else .5f }.clip(shape).background(bg)
                .clickable(enabled = enabled, interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp)) { content() }
        }
    }
}
