package dev.barrenbox

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Base64

/** Icon discovery and bounded downloads, independent of the UI thread and WebView. */
object AppIcons {
    private const val MAX_DOWNLOAD = 262144
    private val imageTypes = setOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/svg+xml", "image/x-icon", "image/vnd.microsoft.icon")
    private val attributes = Regex("""([a-z_:][-a-z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""", RegexOption.IGNORE_CASE)

    private fun values(tag: String) = attributes.findAll(tag).associate { match ->
        match.groupValues[1].lowercase() to decode(match.groupValues.drop(2).firstOrNull { it.isNotEmpty() } ?: "")
    }

    private fun decode(value: String): String = value.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace(Regex("""&#(x[0-9a-f]+|[0-9]+);""", RegexOption.IGNORE_CASE)) {
        val number = it.groupValues[1]
        val point = if (number.startsWith("x", true)) number.drop(1).toIntOrNull(16) else number.toIntOrNull()
        if (point != null && Character.isValidCodePoint(point)) String(Character.toChars(point)) else it.value
    }.replace("&amp;", "&")

    fun sources(html: String): List<String> {
        // Ignore fake tags inside comments, scripts, and styles.
        val markup = html.replace(Regex("""<!--[\s\S]*?-->|<(script|style)\b[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE), "")
        val base = Regex("""<base\b[^>]*>""", RegexOption.IGNORE_CASE).find(markup)?.let { values(it.value)["href"] }?.let { https(it) }
        return Regex("""<link\b(?:[^"'<>]|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE).findAll(markup).mapNotNull { tag ->
            val attrs = values(tag.value)
            val rel = attrs["rel"]?.lowercase()?.split(Regex("""\s+""")) ?: return@mapNotNull null
            if (rel.none { it == "icon" || it == "apple-touch-icon" }) return@mapNotNull null
            val href = attrs["href"]?.trim() ?: return@mapNotNull null
            if (href.startsWith("data:", true)) {
                val mime = href.substringAfter(':').substringBefore(';').substringBefore(',').lowercase()
                if (href.length <= 524288 && mime in imageTypes) href else null
            } else {
                val resolved = try { if (href.startsWith("//")) "https:$href" else base?.resolve(href)?.toString() ?: href } catch (_: Exception) { href }
                https(resolved)?.toString()
            }
        }.distinct().toList()
    }

    private fun https(value: String): URI? = try { URI(value).takeIf { it.scheme.equals("https", true) && !it.host.isNullOrEmpty() } } catch (_: Exception) { null }

    fun download(source: String, open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): String? {
        return try {
            var url = https(source)?.toURL() ?: return null
            repeat(6) {
                val connection = open(url)
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 4000
                    connection.readTimeout = 4000
                    connection.setRequestProperty("Accept", "image/*")
                    val status = connection.responseCode
                    if (status in listOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location") ?: return null
                        url = https(URL(url, location).toString())?.toURL() ?: return null
                    } else {
                        if (status !in 200..299 || connection.contentLengthLong > MAX_DOWNLOAD) return null
                        val bytes = connection.inputStream.use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (output.size() <= MAX_DOWNLOAD) {
                                val count = input.read(buffer, 0, minOf(buffer.size, MAX_DOWNLOAD + 1 - output.size()))
                                if (count < 0) break
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                        if (bytes.isEmpty() || bytes.size > MAX_DOWNLOAD) return null
                        val headerType = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
                        val mime = sniff(bytes) ?: headerType?.takeIf { it in imageTypes } ?: return null
                        return "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)
                    }
                } finally { connection.disconnect() }
            }
            null
        } catch (_: Exception) { null }
    }

    private fun sniff(bytes: ByteArray): String? {
        val prefix = bytes.take(16).map { it.toInt() and 255 }
        if (prefix.take(4) == listOf(137, 80, 78, 71)) return "image/png"
        if (prefix.take(3) == listOf(255, 216, 255)) return "image/jpeg"
        if (prefix.take(4) == listOf(0, 0, 1, 0)) return "image/x-icon"
        val text = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8)
        if (text.startsWith("GIF8")) return "image/gif"
        if (text.length >= 12 && text.startsWith("RIFF") && text.substring(8).startsWith("WEBP")) return "image/webp"
        if (Regex("""<svg\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) return "image/svg+xml"
        return null
    }
}
