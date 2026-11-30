package com.moontvplus.mobile

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class StartupLoadingTest {
    @Test fun visibleDocumentDoesNotWaitForSlowImageOrReappearAfterTimeout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        ServerSocket(0).use { server ->
            var client: Socket? = null
            val responder = thread(isDaemon = true) {
                try {
                    server.accept().use { socket ->
                        client = socket
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) { }
                        requested.countDown()
                        release.await(45, TimeUnit.SECONDS)
                        socket.getOutputStream().write(
                            "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()
                        )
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
                        webView(it).loadDataWithBaseURL(
                            BuildConfig.BASE_URL + "/",
                            "<html><body><h1>Startup fixture</h1>" +
                                "<img src='http://127.0.0.1:${server.localPort}/slow.png'></body></html>",
                            "text/html", "UTF-8", null
                        )
                    }
                    assertTrue("slow image requested", requested.await(10, TimeUnit.SECONDS))
                    val documentVisible = AtomicBoolean(false)
                    awaitCondition("document parsed before image finishes") {
                        scenario.onActivity {
                            webView(it).evaluateJavascript(
                                "document.querySelector('h1')?.textContent === 'Startup fixture'"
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

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue(message, condition())
    }
}
