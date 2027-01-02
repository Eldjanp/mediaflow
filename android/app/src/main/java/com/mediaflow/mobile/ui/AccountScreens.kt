package com.mediaflow.mobile.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mediaflow.mobile.Auth
import com.mediaflow.mobile.MainActivity
import com.mediaflow.mobile.R
import com.mediaflow.mobile.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun bioUsable(ctx: android.content.Context) = Build.VERSION.SDK_INT >= 28 && Auth.bioAvailable(ctx)

@Composable
fun PassField(value: String, label: String, onChange: (String) -> Unit, onDone: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show", fontSize = 12.sp) } })
}

/** The first screen: user + password, or fingerprint. */
@Composable
fun LoginScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var user by remember { mutableStateOf(Auth.lastUser(ctx)) }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val bio = remember { bioUsable(ctx) && Auth.bioUser(ctx).isNotEmpty() }
    fun doLogin() {
        if (busy) return
        busy = true; err = null
        scope.launch {
            val u = withContext(Dispatchers.Default) { Auth.login(ctx, user, pass) }
            busy = false
            if (u == null) err = "Wrong user name or password"
        }
    }
    LaunchedEffect(Unit) { if (bio) Auth.bioLogin(act) { e -> err = e } }
    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().imePadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(40.dp))
            Logo(72)
            Spacer(Modifier.height(16.dp))
            Text("MediaFlow", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
            Text("Log in to continue", color = Muted, fontSize = 14.sp)
            Spacer(Modifier.height(28.dp))
            MfCard {
                OutlinedTextField(user, { user = it; err = null }, label = { Text("User name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(painterResource(R.drawable.ic_user), null, modifier = Modifier.size(20.dp)) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                Spacer(Modifier.height(10.dp))
                PassField(pass, "Password", { pass = it; err = null }) { doLogin() }
                err?.let { Text(it, color = Bad, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                Spacer(Modifier.height(14.dp))
                GradientButton(if (busy) "Checking…" else "Log in", R.drawable.ic_logout, enabled = user.isNotBlank() && pass.isNotEmpty() && !busy) { doLogin() }
                if (bio) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { Auth.bioLogin(act) { e -> err = e } }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(18.dp)) {
                        Icon(painterResource(R.drawable.ic_fingerprint), null, tint = Acc, modifier = Modifier.size(24.dp)); Spacer(Modifier.width(8.dp)); Text("Log in with fingerprint")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (Auth.users(ctx).size == 1 && Auth.users(ctx)[0].mustChange)
                Text("First time: user “admin”, password “admin”. You will be asked to change it.", color = Muted, fontSize = 12.sp)
        }
    }
}

/** Shown after logging in with the default password. */
@Composable
fun ForceChangeScreen() {
    val ctx = LocalContext.current
    val me = Auth.current.value ?: return
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().imePadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(40.dp))
            Icon(painterResource(R.drawable.ic_shield), null, tint = Acc, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(12.dp))
            Text("Choose a new password", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("For “${me.name}”. The default password must be changed.", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            MfCard {
                PassField(p1, "New password", { p1 = it; err = null })
                Spacer(Modifier.height(10.dp))
                PassField(p2, "Repeat the new password", { p2 = it; err = null })
                err?.let { Text(it, color = Bad, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                Spacer(Modifier.height(14.dp))
                GradientButton("Save", enabled = p1.isNotEmpty()) {
                    err = when {
                        p1 != p2 -> "The two passwords are not the same"
                        p1 == "admin" -> "Choose a password different from “admin”"
                        else -> Auth.setUser(ctx, me.name, p1, me.admin, false)
                    }
                }
            }
            TextButton(onClick = { Auth.logout() }) { Text("Log out") }
        }
    }
}

/** Admin module: my account, fingerprint, users. */
@Composable
fun AccountsScreen() {
    val ctx = LocalContext.current
    val me = Auth.current.value ?: return
    var users by remember { mutableStateOf(Auth.users(ctx)) }
    var msg by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<User?>(null) }
    var adding by remember { mutableStateOf(false) }
    fun refresh() { users = Auth.users(ctx) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            MfCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(me.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(me.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(if (me.admin) "Administrator" else "User", color = Muted, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("Change my password", R.drawable.ic_shield) { editing = me }
                }
                if (bioUsable(ctx)) {
                    var on by remember { mutableStateOf(Auth.bioUser(ctx).equals(me.name, true)) }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_fingerprint), null, tint = Acc, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Log in with my fingerprint", modifier = Modifier.weight(1f))
                        Switch(on, { v -> on = v; Auth.setBio(ctx, if (v) me.name else null) })
                    }
                } else Text("Fingerprint login: this phone has no fingerprint set up (Android 9 or newer needed).", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }
        msg?.let { m -> item { Text(m, color = if (m.startsWith("✓")) Good else Bad, fontSize = 13.sp) } }
        if (me.admin) {
            item { SectionTitle("Users (${users.size})", "+ Add user") { adding = true } }
            items(users, key = { it.name }) { u ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Bg2).border(1.dp, Line, RoundedCornerShape(18.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(u.name, 40)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(u.name + if (u.name == me.name) "  (you)" else "", fontWeight = FontWeight.SemiBold)
                        Text(if (u.admin) "Administrator" else "User", color = Muted, fontSize = 12.sp)
                    }
                    IconButton(onClick = { editing = u }) { Icon(painterResource(R.drawable.ic_edit), "Edit", tint = Muted, modifier = Modifier.size(20.dp)) }
                    if (u.name != me.name) IconButton(onClick = { val e = Auth.delete(ctx, u.name); msg = e ?: "✓ ${u.name} deleted"; refresh() }) {
                        Icon(painterResource(R.drawable.ic_delete), "Delete", tint = Muted, modifier = Modifier.size(20.dp))
                    }
                }
            }
        } else item { Text("Only an administrator can add or change users.", color = Muted, fontSize = 13.sp) }
        item {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { Auth.logout() }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                Icon(painterResource(R.drawable.ic_logout), null, tint = Bad, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Log out", color = Bad)
            }
        }
    }
    if (adding || editing != null) UserDialog(editing, me, onClose = { adding = false; editing = null }) { m -> msg = m; refresh(); adding = false; editing = null }
}

@Composable
fun Avatar(name: String, size: Int = 48) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(50)).background(BrandGradient), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size * 0.42).sp)
    }
}

@Composable
private fun UserDialog(u: User?, me: User, onClose: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(u?.name ?: "") }
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(u?.admin ?: false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose, containerColor = Bg2,
        title = { Text(if (u == null) "New user" else "Edit ${u.name}") },
        text = {
            Column {
                OutlinedTextField(name, { name = it; err = null }, label = { Text("User name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                PassField(p1, if (u == null) "Password" else "New password (empty = keep)", { p1 = it; err = null })
                Spacer(Modifier.height(8.dp))
                PassField(p2, "Repeat the password", { p2 = it; err = null })
                if (me.admin && u?.name != me.name) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Switch(admin, { admin = it }); Spacer(Modifier.width(8.dp)); Text("Administrator (can manage users)", fontSize = 13.sp)
                }
                err?.let { Text(it, color = Bad, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (p1 != p2) { err = "The two passwords are not the same"; return@TextButton }
                var e: String? = null
                if (u != null && !name.trim().equals(u.name, true)) e = Auth.rename(ctx, u.name, name)
                if (e == null) e = if (u != null && p1.isEmpty()) Auth.setAdmin(ctx, name.trim(), if (u.name == me.name) me.admin else admin)
                    else Auth.setUser(ctx, name, p1, if (u?.name == me.name) me.admin else admin)
                if (e != null) err = e else onDone("✓ Saved ${name.trim()}")
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } })
}
