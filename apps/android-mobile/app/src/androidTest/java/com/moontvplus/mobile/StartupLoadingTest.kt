package com.moontvplus.mobile

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.net.Uri
import androidx.test.filters.SdkSuppress
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class StartupLoadingTest {
    @Test @SdkSuppress(minSdkVersion = 26)
    fun onlineResourcesAreNotBlockedBeforeThePageStartedCallback() {
        withOfflinePage { scenario ->
            scenario.onActivity {
                val view = webView(it)
                val client = view.webViewClient
                assertNull(client.shouldInterceptRequest(view, request("http://127.0.0.1/fixture")))
                assertNull(client.shouldInterceptRequest(view, request("http://127.0.0.1/slow.png", false)))
                val localPage = client.shouldInterceptRequest(view, request(OfflineWebContent.url()))!!
                localPage.data.close()
                val blocked = client.shouldInterceptRequest(view, request("https://example.invalid/api/private", false))!!
                assertEquals(403, blocked.statusCode)
                blocked.data.close()
            }
        }
    }

    @Test fun loginCookieSurvivesThePostLoginNavigation() {
        val cookieReceived = AtomicBoolean(false)
        ServerSocket(0).use { server ->
            val responder = thread(isDaemon = true) {
                try {
                    while (!server.isClosed) server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader()
                        val request = reader.readLine() ?: return@use
                        val headers = mutableListOf<String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            headers.add(line)
                        }
                        val path = request.split(" ")[1]
                        val body = when (path) {
                            "/login" -> "<html><body>Login fixture<script>" +
                                "fetch('/api/login',{method:'POST',body:'test'}).then(r=>{if(r.ok)location.replace('/home')})" +
                                "</script></body></html>"
                            "/home" -> {
                                cookieReceived.set(headers.any { it.startsWith("Cookie:", true) && it.contains("fixture_auth=ok") })
                                "<html><body>Signed in</body></html>"
                            }
                            else -> "{}"
                        }.toByteArray()
                        val cookie = if (path == "/api/login") "Set-Cookie: fixture_auth=ok; Path=/; HttpOnly; SameSite=Lax\r\n" else ""
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\n" +
                            cookie + "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                        socket.getOutputStream().write(body)
                    }
                } catch (_: java.io.IOException) {
                    // The fixture server is closed after the Activity exits.
                }
            }
            try {
                withOfflinePage { scenario ->
                    scenario.onActivity { webView(it).loadUrl("http://127.0.0.1:${server.localPort}/login") }
                    awaitCondition("login redirected to visible home with cookie") {
                        var ready = false
                        scenario.onActivity { ready = webView(it).url?.endsWith("/home") == true && panel(it).visibility == View.GONE }
                        ready && cookieReceived.get()
                    }
                }
            } finally {
                server.close()
                responder.join(6000)
            }
        }
    }

    @Test fun launcherReentryPreservesTheCurrentPageAndWebViewState() {
        withOfflinePage { scenario ->
            scenario.onActivity { webView(it).evaluateJavascript("document.title = 'Retained page'", null) }
            awaitCondition("fixture title set") {
                var ready = false
                scenario.onActivity { ready = webView(it).title == "Retained page" }
                ready
            }
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            context.startActivity(Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertEquals(OfflineWebContent.url(), webView(it).url)
                assertEquals("Retained page", webView(it).title)
                assertEquals(View.GONE, panel(it).visibility)
            }
        }
    }

    @Test fun restoringAnActivityDoesNotLeaveTheConnectionPanelVisible() {
        withOfflinePage { scenario ->
            scenario.recreate()
            awaitCondition("restored document visible") {
                var visible = false
                scenario.onActivity { visible = panel(it).visibility == View.GONE }
                visible
            }
        }
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    fun staleCallbacksCannotHideLoadingOrReplaceTheCurrentPageWithAnError() {
        withOfflinePage { scenario ->
            scenario.onActivity {
                val view = webView(it)
                val client = view.webViewClient
                val current = view.url!!
                val stale = "https://example.invalid/old"
                client.onPageStarted(view, current, null)
                client.onPageCommitVisible(view, stale)
                client.onPageFinished(view, stale)
                assertEquals(View.VISIBLE, panel(it).visibility)
                client.onPageCommitVisible(view, current)
                assertEquals(View.GONE, panel(it).visibility)
                val response = WebResourceResponse("text/plain", "UTF-8", 503, "Unavailable", emptyMap(), null)
                client.onReceivedHttpError(view, request(stale), response)
                assertEquals(View.GONE, panel(it).visibility)
                client.onReceivedHttpError(view, request(current), response)
                client.onPageFinished(view, current)
                assertEquals(View.VISIBLE, panel(it).visibility)
                client.onPageStarted(view, current, null)
                client.onPageCommitVisible(view, current)
                assertEquals(View.GONE, panel(it).visibility)
            }
        }
    }

    @Test fun visibleDocumentDoesNotWaitForSlowImageOrReappearAfterTimeout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        ServerSocket(0).use { server ->
            var client: Socket? = null
            val responder = thread(isDaemon = true) {
                try {
                    while (!server.isClosed) server.accept().use { socket ->
                        client = socket
                        val reader = socket.getInputStream().bufferedReader()
                        val path = reader.readLine()?.split(" ")?.get(1) ?: return@use
                        while (!reader.readLine().isNullOrEmpty()) { }
                        if (path == "/slow.png") {
                            requested.countDown()
                            release.await(45, TimeUnit.SECONDS)
                            socket.getOutputStream().write(
                                "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()
                            )
                        } else {
                            val body = "<html><body><h1>Startup fixture</h1><img src='/slow.png'></body></html>".toByteArray()
                            socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\n" +
                                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            socket.getOutputStream().write(body)
                        }
                    }
                } catch (_: java.io.IOException) {
                    // Closing the fixture socket also releases a failed test.
                }
            }
            try {
                val intent = Intent(context, MainActivity::class.java)
                    .putExtra("showLegacyDownloads", true)
                ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                    awaitCondition("bundled offline page loaded") {
                        var loaded = false
                        scenario.onActivity { loaded = panel(it).visibility == View.GONE }
                        loaded
                    }
                    scenario.onActivity {
                        webView(it).loadUrl("http://127.0.0.1:${server.localPort}/fixture")
                    }
                    assertTrue("slow image requested", requested.await(10, TimeUnit.SECONDS))
                    val documentVisible = AtomicBoolean(false)
                    awaitCondition("document parsed before image finishes") {
                        scenario.onActivity {
                            webView(it).evaluateJavascript(
                                "(function(){var h=document.querySelector('h1');return !!h && h.textContent === 'Startup fixture';})()"
                            ) { result -> documentVisible.set(result == "true") }
                        }
                        documentVisible.get()
                    }
                    awaitCondition("connection overlay dismissed before load finishes") {
                        var hidden = false
                        scenario.onActivity { hidden = panel(it).visibility == View.GONE }
                        hidden
                    }
                    // Keep window.onload pending beyond the native 20-second deadline.
                    SystemClock.sleep(21_000)
                    scenario.onActivity { assertEquals(View.GONE, panel(it).visibility) }
                }
            } finally {
                release.countDown()
                server.close()
                client?.close()
                responder.join(2000)
            }
        }
    }

    private fun root(activity: MainActivity) =
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup

    private fun panel(activity: MainActivity) = root(activity).getChildAt(1) as ConnectionPanel
    private fun webView(activity: MainActivity) = root(activity).getChildAt(0) as WebView

    private fun withOfflinePage(block: (ActivityScenario<MainActivity>) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .putExtra("showLegacyDownloads", true)).use { scenario ->
            awaitCondition("bundled offline page loaded") {
                var loaded = false
                scenario.onActivity { loaded = panel(it).visibility == View.GONE }
                loaded
            }
            val readerReady = AtomicBoolean(false)
            val state = AtomicReference("")
            awaitCondition("offline reader initializes without script errors") {
                scenario.onActivity {
                    webView(it).evaluateJavascript(
                        "JSON.stringify({ready:document.getElementById('summary').textContent.indexOf('集完整缓存') !== -1 && document.getElementById('error').hidden," +
                            "summary:document.getElementById('summary').textContent,error:document.getElementById('error').textContent})"
                    ) { result ->
                        if (result != state.getAndSet(result)) android.util.Log.i("StartupSmoke", result)
                        val decoded = org.json.JSONTokener(result).nextValue()
                        if (decoded is String) readerReady.set(org.json.JSONObject(decoded).optBoolean("ready"))
                    }
                }
                readerReady.get()
            }
            block(scenario)
        }
    }

    private fun request(url: String, mainFrame: Boolean = true) = object : WebResourceRequest {
        override fun getUrl() = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue(message, condition())
    }
}
