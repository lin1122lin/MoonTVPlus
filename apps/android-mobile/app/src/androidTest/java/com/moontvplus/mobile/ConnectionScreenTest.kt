package com.moontvplus.mobile

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ConnectionScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun failureKeepsRetryAndBothOfflineEntrancesAvailable() {
        val actions = mutableListOf<String>()
        val status = mutableStateOf(ConnectionStatus.FAILED)
        compose.setContent {
            DownloadsTheme {
                ConnectionScreen(if (status.value == ConnectionStatus.SLOW) "连接耗时较长，可以重试或查看离线内容。"
                    else "网络连接失败，请检查网络后重试。", status.value,
                    { actions.add("downloads") }, { actions.add("legacy") }, { actions.add("retry") })
            }
        }
        compose.onNodeWithText("连接未完成").assertIsDisplayed()
        capture("startup-failed.png")
        compose.onNodeWithText("重试连接").performClick()
        compose.onNodeWithText("我的下载").performClick()
        compose.onNodeWithText("网页缓存").performClick()
        compose.runOnIdle { assertEquals(listOf("retry", "downloads", "legacy"), actions) }
        compose.runOnIdle { status.value = ConnectionStatus.SLOW }
        compose.onNodeWithText("连接较慢").assertIsDisplayed()
        capture("startup-slow.png")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(500)
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        val colors = mutableSetOf<Int>()
        for (y in screenshot.height / 6 until screenshot.height * 5 / 6 step 8) {
            for (x in screenshot.width / 4 until screenshot.width * 3 / 4 step 8) colors.add(screenshot.getPixel(x, y))
        }
        assertTrue("Connection screen rendered nonblank pixels", colors.size > 8)
        File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
    }
}
