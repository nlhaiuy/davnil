package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.Offline
import androidx.compose.ui.platform.LocalContext
import com.nlhaiuy.davnil.player.toUtf8
import kotlinx.coroutines.CancellationException

private const val CHUNK = 1024 * 1024

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextScreen(client: WebDavClient, key: TextFile, onBack: () -> Unit) {
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var limit by rememberSaveable { mutableStateOf(CHUNK) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val context = LocalContext.current
    LaunchedEffect(key.url, limit, attempt) {
        loading = true
        try {
            val local = Offline.file(context, key.url)
            var (bytes, rest) = if (local == null) client.head(key.url, limit) else withContext(Dispatchers.IO) {
                local.inputStream().use { it.readNBytes(limit) } to (local.length() > limit)
            }
            // 在换行处截断，免得把一个汉字切成两半、连带认错编码
            if (rest) {
                val end = bytes.lastIndexOf('\n'.code.toByte())
                if (end > 0) bytes = bytes.copyOf(end)
            }
            lines = withContext(Dispatchers.Default) {
                String(toUtf8(bytes), Charsets.UTF_8).removePrefix("\uFEFF").lines()
                    // 压缩成一行的大文件整行排版会卡住
                    .flatMap { if (it.length <= 4000) listOf(it) else it.chunked(4000) }
            }
            more = rest
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describe(e)
        }
        loading = false
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(key.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") } },
            )
        },
    ) { padding ->
        val content = lines
        if (content == null) {
            val message = error
            if (message == null) CircularProgressIndicator(Modifier.padding(padding).padding(32.dp))
            else Text(message, Modifier.padding(padding).padding(16.dp))
        } else {
            SelectionContainer {
                LazyColumn(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
                    items(content) { Text(it) }
                    if (more) item {
                        TextButton({ if (error != null) attempt++ else limit += CHUNK }, enabled = !loading) {
                            Text(
                                when {
                                    loading -> "正在加载…"
                                    error != null -> "$error，点这里重试"
                                    else -> "只显示了开头部分，加载更多"
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
