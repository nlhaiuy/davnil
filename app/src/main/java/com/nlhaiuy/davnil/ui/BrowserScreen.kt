package com.nlhaiuy.davnil.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.DavEntry
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.isVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    model: AppModel,
    client: WebDavClient,
    key: Browse,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onOpen: (androidx.navigation3.runtime.NavKey) -> Unit,
) {
    var entries by remember { mutableStateOf(model.cached(key.directory)) }
    var refreshing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // 先显示缓存，再在后台刷新
    suspend fun refresh() {
        refreshing = true
        try {
            entries = model.refresh(client, key.directory)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            snackbar.showSnackbar(describe(e))
        } finally {
            refreshing = false
        }
    }
    LaunchedEffect(key) { refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(key.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (canGoBack) IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = "返回")
                    }
                },
                actions = { if (!canGoBack) TextButton(model::logout) { Text("退出登录") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refresh() } },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val list = entries
            LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState()) {
                items(list.orEmpty(), key = { it.url }) { entry ->
                    EntryRow(entry) {
                        when {
                            entry.isDirectory -> onOpen(Browse(entry.url, entry.name))
                            entry.isVideo -> onOpen(Play(key.directory, entry.url, entry.name))
                            else -> scope.launch { snackbar.showSnackbar("暂不支持打开此类文件") }
                        }
                    }
                }
            }
            if (list != null && list.isEmpty()) Box(Modifier.align(Alignment.Center)) { Text("空文件夹") }
        }
    }
}

@Composable
private fun EntryRow(entry: DavEntry, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = when {
        entry.isDirectory -> R.drawable.ic_folder
        entry.isVideo -> R.drawable.ic_video
        else -> R.drawable.ic_file
    }
    ListItem(
        headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = entry.size?.takeIf { !entry.isDirectory }?.let { size ->
            { Text(Formatter.formatShortFileSize(context, size)) }
        },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
