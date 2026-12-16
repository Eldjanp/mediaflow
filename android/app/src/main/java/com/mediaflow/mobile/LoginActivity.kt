package com.mediaflow.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Sign in to YouTube inside the app. The login cookies are saved in the yt-dlp "cookies.txt"
 * format so YouTube stops asking to "confirm you're not a bot". They stay only on this phone.
 */
class LoginActivity : Activity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#151823")); setPadding((12 * dp).toInt(), (34 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
        }
        val info = TextView(this).apply {
            text = "Sign in to YouTube, then press Done"; setTextColor(Color.WHITE); textSize = 14f
        }
        val done = Button(this).apply {
            text = "Done"; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#7C5CFF"))
            setOnClickListener { save() }
        }
        bar.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(done)
        web = WebView(this)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // Google refuses sign-in from "WebView" user agents: look like the normal Chrome browser
        web.settings.userAgentString = web.settings.userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        web.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F")
    }

    private fun save() {
        val cm = CookieManager.getInstance()
        cm.flush()
        val expiry = System.currentTimeMillis() / 1000 + 400L * 24 * 3600
        val sb = StringBuilder("# Netscape HTTP Cookie File\n# Saved by MediaFlow\n")
        var count = 0
        var signedIn = false
        for ((url, domain) in listOf("https://www.youtube.com" to ".youtube.com", "https://m.youtube.com" to ".youtube.com", "https://accounts.google.com" to ".google.com", "https://www.google.com" to ".google.com")) {
            val raw = cm.getCookie(url) ?: continue
            for (part in raw.split(";")) {
                val kv = part.trim(); val i = kv.indexOf('=')
                if (i <= 0) continue
                val name = kv.substring(0, i); val value = kv.substring(i + 1)
                val line = "$domain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value\n"
                if (sb.contains("\t$name\t") && sb.contains(domain + "\t")) continue
                sb.append(line); count++
                if (name == "SAPISID" || name == "__Secure-3PAPISID" || name == "LOGIN_INFO") signedIn = true
            }
        }
        if (count == 0) { Toast.makeText(this, "Nothing to save yet – sign in first", Toast.LENGTH_LONG).show(); return }
        Downloader.cookieFile(this).writeText(sb.toString())
        Toast.makeText(this, if (signedIn) "Signed in ✓ YouTube downloads will use your login" else "Saved. If YouTube still blocks, finish the sign-in and press Done again", Toast.LENGTH_LONG).show()
        setResult(RESULT_OK)
        finish()
    }

    override fun onDestroy() { web.destroy(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed() }

    companion object {
        fun signOut(ctx: android.content.Context) {
            Downloader.cookieFile(ctx).delete()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }
}
