package dev.barrenbox

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

class AppIconsTest {
    private class Response(url: URL, private val status: Int = 200, private val mime: String = "image/png", private val body: ByteArray = byteArrayOf(137.toByte(), 80, 78, 71), private val redirect: String? = null, private val declaredLength: Long = body.size.toLong()) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() {}
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getContentType() = mime
        override fun getContentLengthLong() = declaredLength
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun getHeaderField(name: String?) = if (name == "Location") redirect else null
    }

    @Test fun discoversEmbeddedAndRemoteIconsWithoutLocalFiles() {
        val html = """<!-- <link rel="icon" href="https://fake.example/icon"> -->
          <script>const fake='<link rel="icon" href="https://fake.example/script">';</script>
          <link REL='shortcut icon' HREF='https://example.com/icon.png?a=1&amp;b=2'>
          <link rel=apple-touch-icon href=//example.com/touch.png>
          <link rel="icon" href="data:image/svg+xml,%3Csvg%3E%3C/svg%3E">
          <link rel="stylesheet" href="https://example.com/style.css">
          <link rel="icon" href="local.png">
          <link rel="icon" href="javascript:alert(1)">"""
        assertEquals(listOf("https://example.com/icon.png?a=1&b=2", "https://example.com/touch.png", "data:image/svg+xml,%3Csvg%3E%3C/svg%3E"), AppIcons.sources(html))
    }

    @Test fun resolvesRelativeIconsAgainstExplicitRemoteBase() {
        assertEquals(listOf("https://example.com/assets/icon.png"), AppIcons.sources("""<base href="https://example.com/assets/"><link rel="icon" href="icon.png">"""))
    }

    @Test fun downloadConvertsImageToOfflineDataUrl() {
        val bytes = byteArrayOf(137.toByte(), 80, 78, 71, 10, 20)
        lateinit var response: Response
        val result = AppIcons.download("https://example.com/icon.png") { url -> Response(url, body=bytes).also { response=it } }
        assertEquals("data:image/png;base64," + Base64.getEncoder().encodeToString(bytes), result)
        assertTrue(response.disconnected)
        assertEquals(4000, response.readTimeout)
    }

    @Test fun followsRelativeRedirectsAndIdentifiesIcoWithoutAnImageHeader() {
        val visited = mutableListOf<String>()
        val result = AppIcons.download("https://example.com/start") { url ->
            visited.add(url.toString())
            if (visited.size == 1) Response(url, status=302, redirect="/favicon.ico")
            else Response(url, mime="application/octet-stream", body=byteArrayOf(0,0,1,0,1,0))
        }
        assertEquals(listOf("https://example.com/start", "https://example.com/favicon.ico"), visited)
        assertTrue(result!!.startsWith("data:image/x-icon;base64,"))
    }

    @Test fun networkErrorsNonImagesAndOversizedBodiesFallBackWithoutFailingImport() {
        assertNull(AppIcons.download("https://example.com/icon") { throw java.io.IOException("offline") })
        assertNull(AppIcons.download("https://example.com/icon") { Response(it, status=404) })
        assertNull(AppIcons.download("https://example.com/icon") { Response(it, mime="text/html", body="<html>Error</html>".toByteArray()) })
        assertNull(AppIcons.download("https://example.com/icon") { Response(it, declaredLength=262145) })
        assertNull(AppIcons.download("https://example.com/icon") { Response(it, body=ByteArray(262145), declaredLength=-1) })
    }

    @Test fun rejectsNonHttpsAndInsecureRedirectsAndLimitsRedirectLoops() {
        assertNull(AppIcons.download("file:///icon.png") { error("Must not connect") })
        assertNull(AppIcons.download("https://example.com/icon") { Response(it, status=302, redirect="http://example.com/icon") })
        var requests = 0
        assertNull(AppIcons.download("https://example.com/icon") { requests++; Response(it, status=302, redirect="/icon") })
        assertEquals(6, requests)
    }
}
