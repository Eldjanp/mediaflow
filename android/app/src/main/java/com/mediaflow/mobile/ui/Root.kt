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
import androidx.compose.ui.graphics.graphicsLayer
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

/** The logo: a blue ring that turns slowly around the play sign, which "breathes". */
@Composable
fun Logo(size: Int = 38) {
    val t = rememberInfiniteTransition(label = "logo")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(5000, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    val pulse by t.animateFloat(0.92f, 1.06f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "pulse")
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().rotate(angle).clip(RoundedCornerShape((size * 0.32).dp)).background(Brush.sweepGradient(listOf(AccLight, Acc, AccDark, Color(0xFF1B3F94), AccLight))))
        Box(Modifier.fillMaxSize(0.84f).clip(RoundedCornerShape((size * 0.27).dp)).background(BrandGradient), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_play), null, tint = Color.White, modifier = Modifier.size((size * 0.48).dp).graphicsLayer { scaleX = pulse; scaleY = pulse })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaFlowRoot(act: MainActivity) {
    MediaFlowTheme {
        val me = com.mediaflow.mobile.Auth.current.value
        if (me == null) { LoginScreen(act); return@MediaFlowTheme }
        if (me.mustChange) { ForceChangeScreen(); return@MediaFlowTheme }
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var page by rememberSaveable { mutableStateOf("") }   // "" = a tab; settings, accounts, subs, help
        val settings = page.isNotEmpty()
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val shared by act.sharedUrl
        val sharedFiles by act.sharedFiles
        val toTranscribe by act.transcribeUri
        LaunchedEffect(shared) { if (shared != null) { tab = 1; page = "" } }
        LaunchedEffect(sharedFiles) { if (sharedFiles.isNotEmpty()) { tab = 4; page = "" } }
        LaunchedEffect(toTranscribe) { if (toTranscribe != null) { tab = 3; page = "" } }
        LaunchedEffect(act.openPlayer.value) { if (act.openPlayer.value) { tab = 2; page = ""; act.openPlayer.value = false } }
        if (PlayerHolder.fullscreen && PlayerHolder.current != null) {
            PlayerFull(act.inPip.value) { u -> act.transcribeUri.value = u }
            return@MediaFlowTheme
        }
        fun go(i: Int) { tab = i; page = ""; scope.launch { drawer.close() } }
        fun open(p: String) { page = p; scope.launch { drawer.close() } }
        BackHandler(enabled = settings || tab != 0 || drawer.isOpen) {
            when { drawer.isOpen -> scope.launch { drawer.close() }; settings -> page = ""; else -> tab = 0 }
        }
        val pages = mapOf("settings" to ("Settings" to "Keys, translation, player, look"), "accounts" to ("Users & admin" to "Accounts, passwords, fingerprint"),
            "subs" to ("My subtitles" to "Saved subtitles, ready to play"), "help" to ("Help" to "How to use MediaFlow"))
        ModalNavigationDrawer(drawerState = drawer, drawerContent = { SideMenu(me, page, ::open) }) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                // soft coloured light behind everything
                val m = MODULES[tab]
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    Header(pages[page]?.first ?: m.title, pages[page]?.second ?: m.sub, onMenu = { scope.launch { drawer.open() } }, onTheme = { ThemeMode.set(act, if (LocalPalDark.value) "light" else "dark") }, back = if (settings) ({ page = "" }) else null)
                    Box(Modifier.weight(1f)) {
                        AnimatedContent(targetState = when (page) { "settings" -> -1; "accounts" -> -2; "subs" -> -3; "help" -> -4; else -> tab }, transitionSpec = {
                            val dir = if (targetState > initialState) 1 else -1
                            (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 6 * dir }) togetherWith (fadeOut(tween(160)) + slideOutHorizontally(tween(220)) { -it / 8 * dir })
                        }, label = "screens") { t ->
                            Box(Modifier.fillMaxSize().padding(bottom = 86.dp)) {
                                when (t) {
                                    -1 -> SettingsScreen()
                                    -2 -> AccountsScreen()
                                    -3 -> SavedSubtitlesScreen()
                                    -4 -> HelpScreen()
                                    0 -> HomeScreen(act, ::go)
                                    1 -> DownloadsScreen(shared) { act.sharedUrl.value = null }
                                    2 -> PlayerLibrary { u -> act.transcribeUri.value = u }
                                    3 -> TranscribeScreen(toTranscribe, { act.transcribeUri.value = null }) { page = "settings" }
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
private fun Header(title: String, sub: String, onMenu: () -> Unit, onTheme: () -> Unit, back: (() -> Unit)?) {
    val dark = LocalPal.current.dark
    LocalPalDark.value = dark
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) RoundIcon(R.drawable.ic_back, "Back", back) else RoundIcon(R.drawable.ic_list, "Menu", onMenu)
        Spacer(Modifier.width(10.dp))
        Logo(34)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            AnimatedContent(title, label = "title") { Text(it, fontWeight = FontWeight.Bold, fontSize = 20.sp) }
            Text(sub, fontSize = 12.sp, color = Muted, maxLines = 1)
        }
        RoundIcon(if (dark) R.drawable.ic_sun else R.drawable.ic_moon, "Dark / light", onTheme)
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
        modifier.shadow(8.dp, RoundedCornerShape(30.dp)).clip(RoundedCornerShape(30.dp))
            .background(Bg2.copy(alpha = .97f)).border(1.dp, Line, RoundedCornerShape(30.dp)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MODULES.forEachIndexed { i, m ->
            val on = i == tab
            Row(
                Modifier.clip(RoundedCornerShape(24.dp)).then(if (on) Modifier.background(Acc) else Modifier).clickable { onSelect(i) }
                    .padding(horizontal = if (on) 14.dp else 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Icon(painterResource(m.icon), m.title, tint = if (on) Color.White else Muted, modifier = Modifier.size(22.dp))
                    if (i == 0 && running > 0 && !on) Box(Modifier.align(Alignment.TopEnd).size(9.dp).clip(RoundedCornerShape(50)).background(Acc))
                }
                AnimatedVisibility(on, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                    Text(m.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun SideMenu(me: com.mediaflow.mobile.User, page: String, open: (String) -> Unit) {
    val ctx = LocalContext.current
    var confirmClean by remember { mutableStateOf(false) }
    ModalDrawerSheet(drawerContainerColor = Bg2, drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(me.name, 52)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(me.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(if (me.admin) "Administrator" else "User", color = Muted, fontSize = 13.sp)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Line)
            Spacer(Modifier.height(8.dp))
            MenuRow(R.drawable.ic_tune, "Settings", "Groq key, translation, player, look", page == "settings") { open("settings") }
            MenuRow(R.drawable.ic_users, "Users & admin", if (me.admin) "Add users, change passwords" else "My password, fingerprint", page == "accounts") { open("accounts") }
            MenuRow(R.drawable.ic_subtitles, "My subtitles", "Saved subtitles, play or share", page == "subs") { open("subs") }
            MenuRow(R.drawable.ic_folder, "My files", "Download/MediaFlow", false) { Storage.openFolder(ctx) }
            MenuRow(R.drawable.ic_clean, "Free up space", "Delete temporary files", false) { confirmClean = true }
            MenuRow(R.drawable.ic_play, "Sign in to YouTube", "When YouTube asks “not a bot”", false) { ctx.startActivity(Intent(ctx, LoginActivity::class.java)) }
            MenuRow(R.drawable.ic_help, "Help", "How to use MediaFlow", page == "help") { open("help") }
            HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 20.dp), color = Line)
            MenuRow(R.drawable.ic_logout, "Log out", "Back to the login screen", false, danger = true) { com.mediaflow.mobile.Auth.logout() }
            Spacer(Modifier.height(16.dp))
            val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" }
            Text("MediaFlow $v", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        }
    }
    if (confirmClean) {
        val size = remember { (ctx.cacheDir.walkTopDown().sumOf { it.length() } + (ctx.getExternalFilesDir(null)?.walkTopDown()?.sumOf { it.length() } ?: 0L)) / 1048576 }
        AlertDialog(onDismissRequest = { confirmClean = false }, containerColor = Bg2, title = { Text("Free up space") },
            text = { Text("Temporary files: about $size MB. Your downloads, conversions and transcriptions are not touched.") },
            confirmButton = { TextButton(onClick = {
                if (Jobs.running().isEmpty()) { ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }; ctx.getExternalFilesDir(null)?.listFiles()?.forEach { it.deleteRecursively() } }
                android.widget.Toast.makeText(ctx, if (Jobs.running().isEmpty()) "Done – $size MB freed" else "Wait until the running tasks finish", android.widget.Toast.LENGTH_SHORT).show()
                confirmClean = false
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmClean = false }) { Text("Cancel") } })
    }
}

@Composable
private fun MenuRow(icon: Int, title: String, sub: String, on: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on) Acc.copy(alpha = .14f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(if (danger) Brush.linearGradient(listOf(Color(0xFFD64545), Color(0xFFB03535))) else BrandGradient), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (on) AccText else Txt)
            Text(sub, color = Muted, fontSize = 12.sp, maxLines = 1)
        }
    }
}
