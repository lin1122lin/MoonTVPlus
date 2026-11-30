package com.moontvplus.mobile

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import android.widget.FrameLayout

enum class ConnectionStatus { CONNECTING, SLOW, FAILED }

class ConnectionPanel(context: Context, downloads: Runnable, legacy: Runnable, retry: Runnable) : FrameLayout(context) {
    private var statusText by mutableStateOf("正在连接站点…")
    private var status by mutableStateOf(ConnectionStatus.CONNECTING)

    init {
        addView(ComposeView(context).apply {
            setContent {
                DownloadsTheme {
                    ConnectionScreen(statusText, status, { downloads.run() }, { legacy.run() }, { retry.run() })
                }
            }
        }, LayoutParams(-1, -1))
    }

    fun setMessage(value: String, connectionStatus: ConnectionStatus) {
        statusText = value
        status = connectionStatus
    }
}

@Composable
internal fun ConnectionScreen(
    message: String, status: ConnectionStatus,
    onDownloads: () -> Unit, onLegacy: () -> Unit, onRetry: () -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(80.dp))
                Spacer(Modifier.height(16.dp))
                Text("LinTVPlus", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(32.dp))
                Text(when (status) {
                    ConnectionStatus.CONNECTING -> "正在连接"
                    ConnectionStatus.SLOW -> "连接较慢"
                    ConnectionStatus.FAILED -> "连接未完成"
                }, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(message, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if (status != ConnectionStatus.FAILED) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(20.dp))
                FilledTonalButton(onClick = onRetry, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("重试连接")
                }
                Spacer(Modifier.height(24.dp))
                HorizontalDivider()
                Spacer(Modifier.height(20.dp))
                Text("离线内容", Modifier.align(Alignment.Start), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onDownloads, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("我的下载")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onLegacy, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Default.List, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("网页缓存")
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 720)
@Preview(showBackground = true, widthDp = 360, heightDp = 640, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ConnectionPreview() {
    DownloadsTheme { ConnectionScreen("连接耗时较长，可以重试或查看离线内容。", ConnectionStatus.SLOW, {}, {}, {}) }
}
