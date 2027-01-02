package com.mediaflow.mobile

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class User(val name: String, val admin: Boolean, val mustChange: Boolean = false, val created: Long = System.currentTimeMillis())

/** Accounts of the app. Passwords are kept only as salted hashes (PBKDF2), on this phone. */
object Auth {
    val current = mutableStateOf<User?>(null)
    private const val ITER = 20000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("auth", Context.MODE_PRIVATE)

    private fun hash(pass: String, salt: ByteArray): String {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        val k = f.generateSecret(PBEKeySpec(pass.toCharArray(), salt, ITER, 256)).encoded
        return android.util.Base64.encodeToString(k, android.util.Base64.NO_WRAP)
    }

    private fun load(ctx: Context): JSONArray {
        val raw = prefs(ctx).getString("users", null)
        if (raw != null) return JSONArray(raw)
        // first start: one admin with the default password, to be changed at first login
        val a = JSONArray().put(entry("admin", "admin", true, mustChange = true))
        prefs(ctx).edit().putString("users", a.toString()).apply()
        return a
    }

    private fun entry(name: String, pass: String, admin: Boolean, mustChange: Boolean = false): JSONObject {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return JSONObject().put("u", name).put("salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .put("h", hash(pass, salt)).put("admin", admin).put("must", mustChange).put("created", System.currentTimeMillis())
    }

    private fun save(ctx: Context, a: JSONArray) = prefs(ctx).edit().putString("users", a.toString()).apply()

    private fun toUser(o: JSONObject) = User(o.getString("u"), o.optBoolean("admin"), o.optBoolean("must"), o.optLong("created"))

    fun users(ctx: Context): List<User> = load(ctx).let { a -> (0 until a.length()).map { toUser(a.getJSONObject(it)) } }

    private fun find(a: JSONArray, name: String) = (0 until a.length()).firstOrNull { a.getJSONObject(it).getString("u").equals(name.trim(), true) }

    fun login(ctx: Context, name: String, pass: String): User? {
        val a = load(ctx)
        val i = find(a, name) ?: return null
        val o = a.getJSONObject(i)
        val salt = android.util.Base64.decode(o.getString("salt"), android.util.Base64.NO_WRAP)
        if (hash(pass, salt) != o.getString("h")) return null
        return toUser(o).also { current.value = it; prefs(ctx).edit().putString("last", it.name).apply() }
    }

    fun lastUser(ctx: Context) = prefs(ctx).getString("last", "") ?: ""

    fun logout() { current.value = null }

    /** Adds a user, or gives an existing one a new password / role. Returns an error or null. */
    fun setUser(ctx: Context, name: String, pass: String, admin: Boolean, mustChange: Boolean = false): String? {
        val n = name.trim()
        if (n.length < 3) return "The user name needs at least 3 letters"
        if (pass.length < 4) return "The password needs at least 4 characters"
        val a = load(ctx)
        val i = find(a, n)
        val e = entry(n, pass, admin, mustChange)
        if (i == null) a.put(e) else {
            if (!admin && a.getJSONObject(i).optBoolean("admin") && adminCount(a) <= 1) return "There must be at least one admin"
            a.put(i, e.put("created", a.getJSONObject(i).optLong("created")))
        }
        save(ctx, a)
        if (current.value?.name.equals(n, true)) current.value = toUser(e)
        return null
    }

    fun rename(ctx: Context, old: String, new: String): String? {
        val a = load(ctx); val i = find(a, old) ?: return "User not found"
        if (new.trim().length < 3) return "The user name needs at least 3 letters"
        if (find(a, new) != null && !old.equals(new.trim(), true)) return "This name is already used"
        a.getJSONObject(i).put("u", new.trim()); save(ctx, a)
        if (current.value?.name.equals(old, true)) current.value = toUser(a.getJSONObject(i))
        if (bioUser(ctx).equals(old, true)) prefs(ctx).edit().putString("bio", new.trim()).apply()
        return null
    }

    fun setAdmin(ctx: Context, name: String, admin: Boolean): String? {
        val a = load(ctx); val i = find(a, name) ?: return "User not found"
        if (!admin && a.getJSONObject(i).optBoolean("admin") && adminCount(a) <= 1) return "There must be at least one admin"
        a.getJSONObject(i).put("admin", admin); save(ctx, a); return null
    }

    private fun adminCount(a: JSONArray) = (0 until a.length()).count { a.getJSONObject(it).optBoolean("admin") }

    fun delete(ctx: Context, name: String): String? {
        val a = load(ctx); val i = find(a, name) ?: return "User not found"
        if (a.getJSONObject(i).optBoolean("admin") && adminCount(a) <= 1) return "The last admin cannot be deleted"
        if (current.value?.name.equals(name, true) == true) return "You cannot delete yourself"
        a.remove(i); save(ctx, a)
        if (bioUser(ctx).equals(name, true)) prefs(ctx).edit().remove("bio").apply()
        return null
    }

    // ---------- fingerprint
    fun bioUser(ctx: Context) = prefs(ctx).getString("bio", "") ?: ""
    fun setBio(ctx: Context, user: String?) = prefs(ctx).edit().apply { if (user == null) remove("bio") else putString("bio", user) }.apply()

    fun bioAvailable(ctx: Context) = BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

    /** Fingerprint (or face) check; on success logs in the user who turned it on. */
    fun bioLogin(act: FragmentActivity, onResult: (String?) -> Unit) {
        val name = bioUser(act)
        val user = users(act).firstOrNull { it.name.equals(name, true) }
        if (user == null) { onResult("Fingerprint login is not turned on"); return }
        val prompt = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                current.value = user; prefs(act).edit().putString("last", user.name).apply(); onResult(null)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON && errorCode != BiometricPrompt.ERROR_CANCELED) onResult(errString.toString())
            }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("MediaFlow").setSubtitle("Log in as ${user.name}")
            .setNegativeButtonText("Use password").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK).build())
    }
}
