package com.mediaflow.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Jobs
import com.mediaflow.mobile.LoginActivity
import com.mediaflow.mobile.MainActivity
import com.mediaflow.mobile.PlayerHolder
import com.mediaflow.mobile.R
import com.mediaflow.mobile.Storage
import kotlinx.coroutines.launch

/** The animated logo (rotating gradient ring around the play sign). */
@Composable
fun Logo(size: Int = 38) {
    val t = rememberInfiniteTransition(label = "logo")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().rotate(angle).clip(RoundedCornerShape((size * 0.32).dp)).background(Brush.sweepGradient(listOf(Acc, Pink, Cyan, Acc))))
        Box(Modifier.fillMaxSize(0.86f).clip(RoundedCornerShape((size * 0.28).dp)).background(BrandGradient), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_play), null, tint = Color.White, modifier = Modifier.size((size * 0.5).dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaFlowRoot(act: MainActivity) {
    MediaFlowTheme {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var settings by remember { mutableStateOf(false) }
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val shared by act.sharedUrl
        val sharedFiles by act.sharedFiles
        val toTranscribe by act.transcribeUri
        LaunchedEffect(shared) { if (shared != null) { tab = 1; settings = false } }
        LaunchedEffect(sharedFiles) { if (sharedFiles.isNotEmpty()) { tab = 4; settings = false } }
        LaunchedEffect(toTranscribe) { if (toTranscribe != null) { tab = 3; settings = false } }
        LaunchedEffect(act.openPlayer.value) { if (act.openPlayer.value) { tab = 2; settings = false; act.openPlayer.value = false } }
        if (PlayerHolder.fullscreen && PlayerHolder.current != null) {
            PlayerFull(act.inPip.value) { u -> act.transcribeUri.value = u }
            return@MediaFlowTheme
        }
        fun go(i: Int) { tab = i; settings = false; scope.launch { drawer.close() } }
        BackHandler(enabled = settings || tab != 0 || drawer.isOpen) {
            when { drawer.isOpen -> scope.launch { drawer.close() }; settings -> settings = false; else -> tab = 0 }
        }
        ModalNavigationDrawer(drawerState = drawer, drawerContent = { SideMenu(act, tab, settings, ::go) { settings = true; scope.launch { drawer.close() } } }) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                // soft coloured light behind everything
                val m = MODULES[tab]
                Box(Modifier.fillMaxWidth().height(260.dp).background(Brush.verticalGradient(listOf(m.a.copy(alpha = if (LocalPal.current.dark) .20f else .12f), Color.Transparent))))
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    Header(if (settings) "Settings" else m.title, if (settings) "Keys, look, player" else m.sub, onMenu = { scope.launch { drawer.open() } }, onTheme = { ThemeMode.set(act, if (LocalPalDark.value) "light" else "dark") }, settings = settings) { settings = !settings }
                    Box(Modifier.weight(1f)) {
                        AnimatedContent(targetState = if (settings) -1 else tab, transitionSpec = {
                            val dir = if (targetState > initialState) 1 else -1
                            (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 6 * dir }) togetherWith (fadeOut(tween(160)) + slideOutHorizontally(tween(220)) { -it / 8 * dir })
                        }, label = "screens") { t ->
                            Box(Modifier.fillMaxSize().padding(bottom = 86.dp)) {
                                when (t) {
                                    -1 -> SettingsScreen()
                                    0 -> HomeScreen(act, ::go)
                                    1 -> DownloadsScreen(shared) { act.sharedUrl.value = null }
                                    2 -> PlayerLibrary { u -> act.transcribeUri.value = u }
                                    3 -> TranscribeScreen(toTranscribe, { act.transcribeUri.value = null }) { settings = true }
                                    else -> ConverterScreen(sharedFiles) { act.sharedFiles.value = emptyList() }
                                }
                            }
                        }
                        FloatingNav(if (settings) -1 else tab, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 10.dp)) { go(it) }
                    }
                }
            }
        }
    }
}

/** Remembers the look for the header button (read outside the theme scope). */
private val LocalPalDark = mutableStateOf(true)

@Composable
private fun Header(title: String, sub: String, onMenu: () -> Unit, onTheme: () -> Unit, settings: Boolean, onSettings: () -> Unit) {
    val dark = LocalPal.current.dark
    LocalPalDark.value = dark
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(R.drawable.ic_list, "Menu", onMenu)
        Spacer(Modifier.width(8.dp))
        Logo(36)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            AnimatedContent(title, label = "title") { Text(it, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp) }
            Text(sub, fontSize = 12.sp, color = Muted, maxLines = 1)
        }
        RoundIcon(if (dark) R.drawable.ic_sun else R.drawable.ic_moon, "Dark / light", onTheme)
        Spacer(Modifier.width(6.dp))
        RoundIcon(if (settings) R.drawable.ic_close else R.drawable.ic_tune, "Settings", onSettings)
    }
}

@Composable
fun RoundIcon(icon: Int, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Panel).border(1.dp, Line, RoundedCornerShape(14.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), desc, tint = Txt, modifier = Modifier.size(20.dp))
    }
}

/** Floating bottom bar: the chosen part grows and shows its name on its own colours. */
@Composable
private fun FloatingNav(tab: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    val running = Jobs.running().size
    Row(
        modifier.shadow(18.dp, RoundedCornerShape(30.dp), ambientColor = Acc, spotColor = Acc).clip(RoundedCornerShape(30.dp))
            .background(Bg2.copy(alpha = .97f)).border(1.dp, Line, RoundedCornerShape(30.dp)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MODULES.forEachIndexed { i, m ->
            val on = i == tab
            Row(
                Modifier.clip(RoundedCornerShape(24.dp)).then(if (on) Modifier.background(m.brush) else Modifier).clickable { onSelect(i) }
                    .padding(horizontal = if (on) 14.dp else 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Icon(painterResource(m.icon), m.title, tint = if (on) Color.White else Muted, modifier = Modifier.size(22.dp))
                    if (i == 0 && running > 0 && !on) Box(Modifier.align(Alignment.TopEnd).size(9.dp).clip(RoundedCornerShape(50)).background(Pink))
                }
                AnimatedVisibility(on, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                    Text(m.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun SideMenu(act: MainActivity, tab: Int, settings: Boolean, go: (Int) -> Unit, openSettings: () -> Unit) {
    val ctx = LocalContext.current
    ModalDrawerSheet(drawerContainerColor = Bg2, drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().background(BrandGradient).statusBarsPadding().padding(20.dp)) {
                Column {
                    Logo(54)
                    Spacer(Modifier.height(12.dp))
                    Text("MediaFlow", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                    Text("Download · Play · Transcribe · Convert", color = Color.White.copy(alpha = .85f), fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            MODULES.forEachIndexed { i, m -> MenuRow(m.icon, m.title, m.sub, m.brush, !settings && tab == i) { go(i) } }
            HorizontalDivider(Modifier.padding(vertical = 10.dp, horizontal = 20.dp), color = Line)
            MenuRow(R.drawable.ic_tune, "Settings", "Groq key, translation, player, look", Brush.linearGradient(listOf(Color(0xFF5B6275), Color(0xFF8A92A8))), settings) { openSettings() }
            MenuRow(R.drawable.ic_folder, "My files", "Download/MediaFlow", Brush.linearGradient(listOf(Orange, Color(0xFFFFC23D))), false) { Storage.openFolder(ctx) }
            MenuRow(R.drawable.ic_play, "Sign in to YouTube", "When YouTube asks “not a bot”", Brush.linearGradient(listOf(Color(0xFFFF3D3D), Pink)), false) { ctx.startActivity(Intent(ctx, LoginActivity::class.java)) }
            MenuRow(R.drawable.ic_link, "Get a free Groq key", "console.groq.com/keys", Brush.linearGradient(listOf(Orange, Pink)), false) { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) }
            Spacer(Modifier.height(16.dp))
            val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" }
            Text("Version $v", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun MenuRow(icon: Int, title: String, sub: String, brush: Brush, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).clip(RoundedCornerShape(18.dp))
            .background(if (on) Panel else Color.Transparent).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(brush), contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(sub, color = Muted, fontSize = 12.sp, maxLines = 1)
        }
    }
}
