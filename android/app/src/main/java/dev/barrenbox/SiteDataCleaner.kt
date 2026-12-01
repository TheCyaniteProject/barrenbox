package dev.barrenbox

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/** Never use global cookie/storage deletion: all apps share the WebView profile. */
class SiteDataCleaner(private val activity: Activity) {
    private val preferences = activity.getSharedPreferences("retired-sites", Activity.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val active = mutableSetOf<WebView>()
    private var closed = false

    private fun pending() = preferences.getStringSet("sites", emptySet())!!.toMutableSet()
    private fun remember(site: String) { check(preferences.edit().putStringSet("sites", pending().apply { add(site) }).commit()) { "Could not schedule browser data cleanup" } }
    private fun forget(site: String) { preferences.edit().putStringSet("sites", pending().apply { remove(site) }).apply() }

    fun purgeRetired() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            for (site in pending()) WebStorageCompat.deleteBrowsingDataForSite(WebStorage.getInstance(), site, Runnable { forget(site) })
        }
    }

    fun clear(site: String, done: () -> Unit) {
        remember(site)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            WebStorageCompat.deleteBrowsingDataForSite(WebStorage.getInstance(), site, Runnable {
                forget(site)
                if (!closed) done()
            })
            return
        }
        // Old WebViews cannot promise complete per-site deletion (e.g. hidden cookie
        // paths). Clean accessible storage now; the caller retires the origin so none
        // of the old data can reappear. Keep this site queued for full deletion later.
        WebStorage.getInstance().deleteOrigin(site) // Legacy Web SQL, not IndexedDB.
        val cookies = CookieManager.getInstance()
        val names = (cookies.getCookie("$site/index.html") ?: "").split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
        for (name in names) for (path in listOf("/", "/index.html")) {
            cookies.setCookie(site, "$name=; Max-Age=0; Path=$path; Secure; SameSite=None")
        }
        val cleanup = WebView(activity)
        active.add(cleanup)
        cleanup.settings.javaScriptEnabled = true
        cleanup.settings.domStorageEnabled = true
        cleanup.settings.allowFileAccess = false
        cleanup.settings.allowContentAccess = false
        cookies.setAcceptThirdPartyCookies(cleanup, true)
        val shellUrl = "https://shell.invalid/__cleanup__"
        val appUrl = "$site/index.html"
        var finished = false
        lateinit var timeout: Runnable
        fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacks(timeout)
            active.remove(cleanup)
            cleanup.stopLoading()
            cleanup.destroy()
            cookies.flush()
            if (!closed) done()
        }
        timeout = Runnable { finish() }
        WebViewCompat.addWebMessageListener(cleanup, "Cleanup", setOf(site)) { _, _, source, _, _ ->
            if (source.toString().trimEnd('/') == site) finish()
        }
        cleanup.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val html = when (request.url.toString()) {
                    shellUrl -> "<!doctype html><iframe src=\"$appUrl\"></iframe>"
                    appUrl -> "<!doctype html><script>${activity.assets.open("legacy-clear.js").bufferedReader().use { it.readText() }}</script>"
                    else -> ""
                }
                return WebResourceResponse("text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(html.toByteArray()))
            }
        }
        handler.postDelayed(timeout, 5000)
        cleanup.loadUrl(shellUrl)
    }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        active.forEach { it.stopLoading(); it.destroy() }
        active.clear()
    }
}
