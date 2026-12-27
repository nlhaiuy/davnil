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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextScreen(client: WebDavClient, key: TextFile, onBack: () -> Unit) {
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    LaunchedEffect(key.url) {
        try {
            val bytes = Offline.file(context, key.url)?.readBytes() ?: client.bytes(key.url, 1024L * 1024)
            lines = String(toUtf8(bytes), Charsets.UTF_8).removePrefix("\uFEFF").lines()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describe(e)
        }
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
                }
            }
        }
    }
}
