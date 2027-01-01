package com.example

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.media.ClipYtDlpEngine
import com.example.ui.theme.ClipPulseTheme

/**
 * Private on-device WebView that saves YouTube/Google cookies directly to
 * Netscape cookies.txt inside ClipPulse's private app storage — fixes YouTube
 * bot checks, age-restricted videos, and failed link downloads with zero PC needed.
 */
class YouTubeCookieLoginActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)

        setContent {
            ClipPulseTheme(darkTheme = true) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("YouTube Login (Local Cookies)") },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Close")
                                }
                            },
                            actions = {
                                TextButton(
                                    onClick = {
                                        val ok = exportCookiesToFile()
                                        if (ok) {
                                            Toast.makeText(
                                                this@YouTubeCookieLoginActivity,
                                                "YouTube login saved privately on device!",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            setResult(RESULT_OK)
                                            finish()
                                        } else {
                                            Toast.makeText(
                                                this@YouTubeCookieLoginActivity,
                                                "Sign in to YouTube first, then tap Save.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                ) {
                                    Icon(Icons.Filled.VerifiedUser, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Save")
                                }
                            }
                        )
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        Text(
                            "Sign in to YouTube below, then tap Save. Cookies stay strictly private inside ClipPulse on this phone and are never uploaded.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    cm.setAcceptThirdPartyCookies(this, true)
                                    webViewClient = WebViewClient()
                                    loadUrl("https://m.youtube.com")
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }

    private fun exportCookiesToFile(): Boolean {
        return runCatching {
            val cm = CookieManager.getInstance()
            cm.flush()
            val urls = listOf(
                ".youtube.com" to "https://www.youtube.com",
                ".youtube.com" to "https://m.youtube.com",
                ".google.com" to "https://www.google.com",
                ".google.com" to "https://accounts.google.com",
            )
            val lines = LinkedHashSet<String>()
            val expiry = (System.currentTimeMillis() / 1000L) + 365L * 24L * 3600L
            for ((domain, url) in urls) {
                val cookieStr = cm.getCookie(url) ?: continue
                cookieStr.split(";").forEach { pair ->
                    val idx = pair.indexOf('=')
                    if (idx > 0) {
                        val name = pair.substring(0, idx).trim()
                        val value = pair.substring(idx + 1).trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) {
                            lines.add("$domain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value")
                        }
                    }
                }
            }
            if (lines.isEmpty()) return false
            val content = buildString {
                appendLine("# Netscape HTTP Cookie File")
                appendLine("# Exported locally by ClipPulse")
                lines.forEach { appendLine(it) }
            }
            val dest = ClipYtDlpEngine.cookiesFile(applicationContext)
            dest.parentFile?.mkdirs()
            dest.writeText(content)
            true
        }.getOrDefault(false)
    }
}
