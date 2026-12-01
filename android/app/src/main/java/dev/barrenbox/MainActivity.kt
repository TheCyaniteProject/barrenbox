package dev.barrenbox

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.io.FileOutputStream
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var cleaner: SiteDataCleaner
    private lateinit var root: File
    private lateinit var documents: DocumentsBridge
    private lateinit var sensors: PhoneSensors
    private lateinit var errors: ErrorLog
    private val operations = Executors.newSingleThreadExecutor()
    @Volatile private var activeAppId: String? = null
    @Volatile private var activeEpoch = -1
    @Volatile private var activeClient: String? = null
    private var exportRequest: Int? = null
    private val featureQueue = java.util.ArrayDeque<() -> Unit>()
    private var featureBusy = false
    private var featureDialog: AlertDialog? = null
    private val nativePermissionQueue = java.util.ArrayDeque<Pair<List<String>, () -> Unit>>()
    private var apps = JSONArray()
    private val iconDownloads = Executors.newFixedThreadPool(2)
    private val attemptedIcons = mutableSetOf<String>()
    @Volatile private var destroyed = false
    private var navigationSession: Int? = null
    private var importRequest: Int? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var permissionCallback: (() -> Unit)? = null
    private val shell = "https://shell.invalid/index.html"
    private val permissionNames = setOf("camera", "microphone", "location", "clipboard", "documents", "sensors")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        root = File(filesDir, "apps").apply { mkdirs() }
        val library = File(root, "library.json")
        if (library.exists()) apps = JSONArray(library.readText())
        documents = DocumentsBridge(this, root)
        errors = ErrorLog(root)
        sensors = PhoneSensors(this) { event ->
            if (!destroyed && event.optString("appId") == activeAppId && event.optInt("epoch") == activeEpoch && event.optString("client") == activeClient)
                web.evaluateJavascript("window.sensorSamples($event)", null)
        }
        cleaner = SiteDataCleaner(this)
        cleaner.purgeRetired()
        web = WebView(this)
        web.setBackgroundColor(android.graphics.Color.BLACK)
        val frame = FrameLayout(this)
        frame.addView(web, FrameLayout.LayoutParams(-1, -1))
        // Keep the thin toolbar below system bars, including Android 15 edge-to-edge.
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(frame)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            // Trusted local apps may embed HTTP pages as well as HTTPS pages.
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            AlertDialog.Builder(this).setMessage("Please update Android System WebView to run Barrenbox.").setPositiveButton("Close") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            return
        }
        WebViewCompat.addWebMessageListener(web, "Android", setOf("https://shell.invalid")) { _, message, _, isMainFrame, _ ->
            if (isMainFrame) {
                val data = JSONObject(message.data ?: "{}")
                Bridge().invoke(data.getInt("id"), data.getString("method"), data.optJSONObject("args")?.toString() ?: "{}")
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val uri = request.url
                if (uri.scheme != "https" || uri.host?.endsWith(".invalid") != true) return null
                return try {
                    val name = uri.path?.removePrefix("/") ?: "index.html"
                    val bytes: ByteArray
                    val type: String
                    if (uri.host == "shell.invalid") {
                        require(name in setOf("index.html", "shell.js", "shell.css", "gestures.js", "reorder.js", "icon2.png"))
                        bytes = assets.open(name).use { it.readBytes() }
                        type = when { name.endsWith(".js") -> "text/javascript"; name.endsWith(".css") -> "text/css"; name.endsWith(".png") -> "image/png"; else -> "text/html" }
                    } else {
                        val item = appForOrigin(uri.toString()) ?: error("App not found")
                        if (name == "runtime.js") {
                            bytes = ("window.__barrenboxEpoch=$activeEpoch;\n" + assets.open("runtime.js").bufferedReader().use { it.readText() }).toByteArray(); type = "text/javascript"
                        } else {
                            require(name == "index.html")
                            val html = File(directory(item), "index.html").readText().replace(Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE), "")
                            bytes = ("<!doctype html><script src=\"/runtime.js\"></script>" + html).toByteArray(); type = "text/html"
                        }
                    }
                    WebResourceResponse(type, "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store", "Content-Security-Policy" to if (uri.host == "shell.invalid") WebContentPolicy.SHELL else WebContentPolicy.IMPORTED_APP), ByteArrayInputStream(bytes))
                } catch (_: Exception) { WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream("App unavailable".toByteArray())) }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { publishNavigation() }
            override fun onPageFinished(view: WebView, url: String?) { publishNavigation() }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val item = appForOrigin(request.origin.toString())
                val epoch = activeEpoch
                if (item == null || item.getString("id") != activeAppId) { request.deny(); return }
                val names = request.resources.mapNotNull { when (it) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "microphone"
                    else -> null
                } }.distinct()
                if (names.isEmpty() || names.size != request.resources.size) { request.deny(); return }
                requestFeatures(item, names, { isCurrent(item.getString("id"), epoch) }) { allowed ->
                    runCatching { if (allowed) request.grant(request.resources) else request.deny() }
                }
            }
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                val item = appForOrigin(origin); val epoch = activeEpoch
                if (item == null || item.getString("id") != activeAppId) { callback.invoke(origin, false, false); return }
                requestFeatures(item, listOf("location"), { isCurrent(item.getString("id"), epoch) }) { allowed -> callback.invoke(origin, allowed, false) }
            }
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(message).setPositiveButton("OK") { _, _ -> result.confirm() }.setOnCancelListener { result.cancel() }.show(); return true
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(message).setPositiveButton("Continue") { _, _ -> result.confirm() }.setNegativeButton("Cancel") { _, _ -> result.cancel() }.setOnCancelListener { result.cancel() }.show(); return true
            }
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback = callback
                startActivityForResult(params.createIntent(), 2); return true
            }
        }
        web.loadUrl(shell)
    }

    private fun find(id: String): JSONObject = (0 until apps.length()).map { apps.getJSONObject(it) }.firstOrNull { it.getString("id") == id } ?: error("App not found")
    private fun directory(item: JSONObject) = File(root, item.getString("id"))
    private fun origin(item: JSONObject) = "https://${item.optString("site", item.getString("id"))}.invalid"
    private fun appForOrigin(url: String): JSONObject? {
        val host = Uri.parse(url).host ?: return null
        return (0 until apps.length()).map { apps.getJSONObject(it) }.firstOrNull { Uri.parse(origin(it)).host == host }
    }
    private fun enabled(item: JSONObject?, permission: String) = item?.getJSONObject("permissions")?.optBoolean(permission, false) ?: false
    private fun persist() { val temp = File(root, "library.tmp"); temp.writeText(apps.toString()); check(temp.renameTo(File(root, "library.json"))) { "Could not save library" } }
    private fun configureIcon(item: JSONObject, html: String) {
        val sources = AppIcons.sources(html)
        item.put("icon", sources.firstOrNull { it.startsWith("data:", true) } ?: item.optString("icon", ""))
        item.put("iconUrls", JSONArray(sources.filter { it.startsWith("https:", true) }.take(4)))
        item.put("iconSchema", 1)
    }
    private fun downloadIcon(item: JSONObject) {
        val urls = item.optJSONArray("iconUrls") ?: return
        val id = item.getString("id")
        if (item.optString("icon").isNotEmpty() || urls.length() == 0 || !attemptedIcons.add(id)) return
        val sources = (0 until urls.length()).map { urls.getString(it) }
        iconDownloads.execute {
            val icon = sources.firstNotNullOfOrNull { AppIcons.download(it) } ?: return@execute
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                val current = (0 until apps.length()).map { apps.getJSONObject(it) }.firstOrNull { it.getString("id") == id } ?: return@runOnUiThread
                current.put("icon", icon)
                try { persist() } catch (_: Exception) { /* Retry caching on next launch if disk storage failed. */ }
                web.evaluateJavascript("window.updateAppIcon(${JSONObject.quote(id)},${JSONObject.quote(icon)})", null)
            }
        }
    }
    private fun savedFile(item: JSONObject, name: String): File {
        require(name.isNotEmpty() && name.length <= 180 && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.code < 32 }) { "Use a plain filename, without folders" }
        return File(File(directory(item), "files"), name)
    }
    private fun navigationState() = JSONObject().put("session", navigationSession ?: -1).put("back", navigationSession != null && web.canGoBack()).put("forward", navigationSession != null && web.canGoForward())
    private fun publishNavigation() {
        if (!destroyed && navigationSession != null) web.evaluateJavascript("window.updateNavigation(${navigationState()})", null)
    }
    private fun reply(id: Int, value: Any? = null, error: String? = null, errorName: String = "Error") {
        if (destroyed) return
        val result = if (value == null) "null" else if (value is String) JSONObject.quote(value) else value.toString()
        web.evaluateJavascript("window.hostReply($id,$result,${error?.let { JSONObject().put("name", errorName).put("message", it).toString() } ?: "null"})", null)
    }
    private fun isCurrent(id: String, epoch: Int, client: String? = null) = !destroyed && activeAppId == id && activeEpoch == epoch && (client == null || activeClient == client)
    private fun hasFeature(item: JSONObject, name: String): Boolean {
        if (!enabled(item, name)) return false
        return when (name) {
            "camera" -> checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            "microphone" -> checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            "location" -> checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            else -> true
        }
    }
    private fun nextFeature() { if (!featureBusy && featureQueue.isNotEmpty() && !destroyed) { featureBusy = true; featureQueue.removeFirst().invoke() } }
    private fun requestFeatures(item: JSONObject, names: List<String>, valid: () -> Boolean, done: (Boolean) -> Unit) {
        featureQueue.add {
            fun finish(allowed: Boolean) {
                featureDialog = null
                if (!allowed || !valid()) { done(false); featureBusy = false; nextFeature(); return }
                val native = names.flatMap { when (it) {
                    "camera" -> listOf(Manifest.permission.CAMERA)
                    "microphone" -> listOf(Manifest.permission.RECORD_AUDIO)
                    "location" -> if (hasFeature(item, "location")) emptyList() else listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    else -> emptyList()
                } }.distinct()
                ensurePermissions(native) {
                    done(valid() && names.all { hasFeature(item, it) }); featureBusy = false; nextFeature()
                }
            }
            if (!valid()) finish(false)
            else {
                val missing = names.filter { !enabled(item, it) }
                if (missing.isEmpty()) finish(true)
                else featureDialog = AlertDialog.Builder(this).setTitle(item.getString("title"))
                    .setMessage("Allow this HTML app to use ${missing.joinToString(", ")}?" + if ("documents" in missing) " You will choose the files or folders it can read or modify." else "")
                    .setPositiveButton("Allow") { _, _ ->
                        if (valid()) {
                            try { missing.forEach { item.getJSONObject("permissions").put(it, true) }; persist(); web.evaluateJavascript("window.permissionsChanged(${JSONObject.quote(item.getString("id"))},${item.getJSONObject("permissions")})", null); finish(true) }
                            catch (_: Exception) { finish(false) }
                        } else finish(false)
                    }.setNegativeButton("Deny") { _, _ -> finish(false) }.setOnCancelListener { finish(false) }.show()
            }
        }
        nextFeature()
    }
    private fun failure(id: Int, error: Throwable) {
        val kind = when (error) { is BridgeError -> error.kind; is SecurityException -> "NotAllowedError"; is java.io.FileNotFoundException -> "NotFoundError"; is IllegalArgumentException -> "TypeError"; else -> "Error" }
        reply(id, error = error.message ?: "Operation failed", errorName = kind)
    }
    private fun exportDocs(requestId: Int) {
        if (exportRequest != null) throw BridgeError("InvalidStateError", "An export is already open")
        AlertDialog.Builder(this).setTitle("Export bridge documentation?").setMessage("Save the available HTML APIs and examples as a Markdown (.md) file.")
            .setPositiveButton("Export") { _, _ ->
                exportRequest = requestId
                try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "text/markdown"; putExtra(Intent.EXTRA_TITLE, "BarrenBox-bridges.md") }, 42) }
                catch (error: Exception) { exportRequest = null; failure(requestId, error) }
            }.setNegativeButton("Cancel") { _, _ -> reply(requestId) }.setOnCancelListener { reply(requestId) }.show()
    }
    inner class Bridge {
        fun invoke(requestId: Int, method: String, json: String, authorized: Boolean = false) {
            runOnUiThread {
                try {
                    val args = JSONObject(json)
                    val appMethods = setOf("write", "read", "files", "delete", "clipboardRead", "clipboardWrite", "permissionsHas", "permissionsRequest", "sensorList", "sensorWatch", "sensorStop", "sensorStopAll", "runtimeReady", "runtimeStop", "errorsReport")
                    if (method in appMethods || (method.startsWith("documents") && method !in setOf("documentsGrants", "documentsRevoke")) || (args.has("epoch") && method != "appActivate")) {
                        val id = args.getString("id"); val epoch = args.getInt("epoch"); val client = args.getString("client")
                        if (!isCurrent(id, epoch, if (method in setOf("runtimeReady", "runtimeStop")) null else client)) throw BridgeError("AbortError", "The requesting app is no longer active")
                    }
                    val feature = when {
                        method in setOf("clipboardRead", "clipboardWrite") -> "clipboard"
                        method == "sensorWatch" -> "sensors"
                        method.startsWith("documents") && method !in setOf("documentsGrants", "documentsRevoke") -> "documents"
                        else -> null
                    }
                    if (feature != null && !authorized) {
                        val item = find(args.getString("id")); val epoch = args.getInt("epoch"); val client = args.getString("client")
                        requestFeatures(item, listOf(feature), { isCurrent(item.getString("id"), epoch, client) }) { allowed ->
                            if (allowed) invoke(requestId, method, json, true) else failure(requestId, BridgeError("NotAllowedError", "Access to $feature was denied"))
                        }
                        return@runOnUiThread
                    }
                    when (method) {
                        "appActivate" -> {
                            val id = args.getString("id"); find(id); sensors.stopAll(); activeAppId = id; activeEpoch = args.getInt("epoch"); activeClient = null; reply(requestId, true)
                        }
                        "runtimeReady" -> {
                            val client = args.getString("client"); if (activeClient != client) sensors.stopAll(); activeClient = client; reply(requestId, true)
                        }
                        "runtimeStop" -> { sensors.stopAll(args.getString("id"), args.getString("client")); reply(requestId, true) }
                        "exportDocs" -> exportDocs(requestId)
                        "list" -> {
                            val result = JSONArray()
                            var migrated = false
                            for (i in 0 until apps.length()) {
                                val item = apps.getJSONObject(i)
                                if (item.optInt("iconSchema", 0) < 1) { configureIcon(item, File(directory(item), "index.html").readText()); migrated = true }
                                downloadIcon(item)
                                val copy = JSONObject(item.toString()); copy.put("url", origin(copy) + "/index.html"); result.put(copy)
                            }
                            if (migrated) persist()
                            reply(requestId, result)
                        }
                        "reorder" -> {
                            val ids = args.getJSONArray("ids")
                            val current = (0 until apps.length()).map { apps.getJSONObject(it).getString("id") }
                            val requested = (0 until ids.length()).map { ids.getString(it) }
                            val ordered = JSONArray()
                            LibraryOrder.indices(current, requested).forEach { ordered.put(apps.getJSONObject(it)) }
                            val previous = apps
                            apps = ordered
                            try { persist() } catch (e: Exception) { apps = previous; throw e }
                            reply(requestId, true)
                        }
                        "navigationStart" -> {
                            find(args.getString("id"))
                            navigationSession = args.getInt("session")
                            // Start history at this app, so Back cannot reopen a previous app or tray.
                            web.clearHistory()
                            reply(requestId, JSONObject().put("session", navigationSession).put("back", false).put("forward", false))
                            web.post { publishNavigation() }
                        }
                        "navigationEnd" -> { navigationSession = null; sensors.stopAll(); activeAppId = null; activeClient = null; activeEpoch = -1; web.clearHistory(); reply(requestId, true) }
                        "navigationState", "navigate" -> {
                            check(navigationSession == args.getInt("session")) { "Navigation session ended" }
                            if (method == "navigate") {
                                when (args.getString("direction")) {
                                    "back" -> if (web.canGoBack()) web.goBack()
                                    "forward" -> if (web.canGoForward()) web.goForward()
                                    else -> error("Unknown navigation direction")
                                }
                                web.post { publishNavigation() }
                            }
                            reply(requestId, navigationState())
                        }
                        "import" -> {
                            check(importRequest == null) { "An import is already open" }; importRequest = requestId
                            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 1)
                        }
                        else -> {
                            val item = find(args.getString("id"))
                            when (method) {
                                "permission" -> {
                                    val name = args.getString("permission"); require(name in permissionNames)
                                    item.getJSONObject("permissions").put(name, args.getBoolean("enabled")); persist()
                                    if (name == "sensors" && !args.getBoolean("enabled")) sensors.stopAll(item.getString("id"), error = "Sensor access was revoked")
                                    reply(requestId, true)
                                }
                                "permissionsHas" -> { val name = args.getString("name"); require(name in permissionNames); reply(requestId, hasFeature(item, name)) }
                                "permissionsRequest" -> {
                                    val name = args.getString("name"); require(name in permissionNames)
                                    requestFeatures(item, listOf(name), { isCurrent(item.getString("id"), args.getInt("epoch"), args.getString("client")) }) { reply(requestId, it) }
                                }
                                "sensorList" -> reply(requestId, sensors.list())
                                "sensorWatch" -> reply(requestId, sensors.watch(item.getString("id"), args.getInt("epoch"), args.getString("client"), args.getString("sensor"), args.optDouble("rateHz", 50.0)))
                                "sensorStop" -> reply(requestId, sensors.stop(item.getString("id"), args.getString("watchId")))
                                "sensorStopAll" -> { sensors.stopAll(item.getString("id"), args.getString("client")); reply(requestId, true) }
                                "documentsOpen", "documentsSave", "documentsFolder", "documentsRead", "documentsWrite", "documentsList", "documentsCreateFile", "documentsCreateDirectory", "documentsRemove", "documentsRevoke", "documentsGrants" -> {
                                    val id = item.getString("id")
                                    val valid = if (args.has("epoch")) { { isCurrent(id, args.getInt("epoch"), args.getString("client")) } } else { { !destroyed } }
                                    documents.call(id, method, args, valid) { value, error -> if (error == null) reply(requestId, value) else failure(requestId, error) }
                                }
                                "errorsReport" -> {
                                    val entry = errors.report(item.getString("id"), args); reply(requestId, entry)
                                    if (args.optBoolean("show", false)) AlertDialog.Builder(this@MainActivity).setTitle(item.getString("title") + ": " + entry.getString("name")).setMessage(entry.getString("message")).setPositiveButton("OK", null).show()
                                }
                                "errorsList" -> reply(requestId, errors.list(item.getString("id")))
                                "errorsClear" -> { errors.clear(item.getString("id")); reply(requestId, true) }
                                "clipboardRead", "clipboardWrite" -> {
                                    check(enabled(item, "clipboard")) { "Enable Clipboard in this app's permissions" }
                                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                                    if (method == "clipboardRead") reply(requestId, clipboard.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: "")
                                    else { clipboard.setPrimaryClip(ClipData.newPlainText(item.getString("title"), args.getString("text"))); reply(requestId, true) }
                                }
                                "write" -> {
                                    val target = savedFile(item, args.getString("name"))
                                    val pending = File(directory(item), ".pending")
                                    try {
                                        FileOutputStream(pending).use { output -> output.write(args.getString("text").toByteArray(Charsets.UTF_8)); output.fd.sync() }
                                        check(pending.renameTo(target)) { "Could not save file" }
                                    } finally { pending.delete() }
                                    reply(requestId, true)
                                }
                                "read" -> reply(requestId, savedFile(item, args.getString("name")).readText())
                                "files" -> reply(requestId, JSONArray(File(directory(item), "files").list()?.sorted() ?: emptyList<String>()))
                                "delete" -> { check(savedFile(item, args.getString("name")).delete()) { "File not found" }; reply(requestId, true) }
                                "clear", "remove" -> {
                                    val previousOrigin = origin(item)
                                    sensors.stopAll(item.getString("id")); documents.revokeAll(item.getString("id")); errors.clear(item.getString("id"))
                                    cleaner.clear(previousOrigin) {
                                        try {
                                            GeolocationPermissions.getInstance().clear(previousOrigin)
                                            if (method == "remove") {
                                                check(directory(item).deleteRecursively())
                                                val remaining = JSONArray(); for (i in 0 until apps.length()) if (apps.getJSONObject(i).getString("id") != item.getString("id")) remaining.put(apps.getJSONObject(i))
                                                apps = remaining; persist()
                                            } else {
                                                val files = File(directory(item), "files"); check(files.deleteRecursively()); check(files.mkdirs()); File(directory(item), ".pending").delete()
                                                // A fresh site also guarantees a reset on legacy WebViews.
                                                item.put("site", "a" + UUID.randomUUID().toString().replace("-", "")); persist()
                                            }
                                            reply(requestId, true)
                                        } catch (e: Exception) { reply(requestId, error = e.message ?: "Clear failed") }
                                    }
                                }
                                else -> error("Unknown operation")
                            }
                        }
                    }
                } catch (e: Exception) { failure(requestId, e) }
            }
        }
    }
    private fun ensurePermissions(names: List<String>, done: () -> Unit) {
        nativePermissionQueue.add(names to done); nextNativePermission()
    }
    private fun nextNativePermission() {
        if (permissionCallback != null || nativePermissionQueue.isEmpty() || destroyed) return
        val (names, done) = nativePermissionQueue.removeFirst()
        val missing = names.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { done(); nextNativePermission(); return }
        permissionCallback = done; requestPermissions(missing.toTypedArray(), 3)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 3) { val done = permissionCallback; permissionCallback = null; done?.invoke(); nextNativePermission() }
    }
    @Deprecated("Uses the platform document picker")
    override fun onActivityResult(code: Int, result: Int, intent: Intent?) {
        super.onActivityResult(code, result, intent)
        if (code == DocumentsBridge.PICKER) { documents.onResult(result, intent); return }
        if (code == 42) {
            val request = exportRequest ?: return; exportRequest = null
            if (result != RESULT_OK || intent?.data == null) { reply(request); return }
            val uri = intent.data!!
            operations.execute {
                try {
                    contentResolver.openOutputStream(uri, "wt")?.use { output -> assets.open("BRIDGES.md").use { it.copyTo(output) } } ?: error("Could not open the selected destination")
                    runOnUiThread { if (!destroyed) reply(request, true) }
                } catch (error: Exception) { runOnUiThread { if (!destroyed) failure(request, error) } }
            }
            return
        }
        if (code == 2) { fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, intent)); fileCallback = null; return }
        if (code != 1) return
        val request = importRequest ?: return; importRequest = null
        if (result != RESULT_OK || intent?.data == null) { reply(request); return }
        try {
            val uri = intent.data!!
            var name = uri.lastPathSegment ?: "App.html"
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) }
            require(name.endsWith(".html", true) || name.endsWith(".htm", true)) { "Choose an .html file" }
            val html = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            require(Regex("<(?:!doctype\\s+html|html|head|body|title|script|div|p|h1)\\b", RegexOption.IGNORE_CASE).containsMatchIn(html)) { "This does not look like an HTML app" }
            val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()?.ifEmpty { name } ?: name
            val item = JSONObject().put("id", "a" + UUID.randomUUID().toString().replace("-", "")).put("title", title).put("created", System.currentTimeMillis()).put("permissions", JSONObject())
            configureIcon(item, html)
            check(File(directory(item), "files").mkdirs())
            File(directory(item), "index.html").writeText(html)
            apps.put(item); persist(); reply(request, true)
        } catch (e: Exception) { reply(request, error = e.message ?: "Import failed") }
    }
    @Deprecated("Platform back navigation")
    override fun onBackPressed() { web.evaluateJavascript("if(document.getElementById('error-log').open){document.getElementById('error-log').close()}else if(document.getElementById('settings').open){if(!managementBusy)document.getElementById('settings').close()}else if(!document.getElementById('app').hidden){stopApp()}else{'exit'}") { result -> if (result == "\"exit\"") finish() } }
    override fun onPause() { super.onPause(); if (::sensors.isInitialized) sensors.pause(); web.onPause(); CookieManager.getInstance().flush() }
    override fun onResume() { super.onResume(); if (::web.isInitialized) web.onResume(); if (::sensors.isInitialized) sensors.resume() }
    override fun onDestroy() { destroyed = true; featureDialog?.dismiss(); featureQueue.clear(); nativePermissionQueue.clear(); sensors.close(); documents.close(); operations.shutdownNow(); iconDownloads.shutdownNow(); cleaner.close(); web.destroy(); super.onDestroy() }
}
