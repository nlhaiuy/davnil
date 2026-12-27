package com.nlhaiuy.davnil.ui

import androidx.compose.foundation.lazy.itemsIndexed
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.AppModel
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.data.Deleted
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.findDeleted
import com.nlhaiuy.davnil.data.restore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 列出当前文件夹里删掉的项目，从快照恢复。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreScreen(model: AppModel, client: WebDavClient, key: RestoreList, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var items by remember { mutableStateOf<List<Deleted>?>(null) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(key, attempt) {
        error = null
        try {
            items = findDeleted(client, key.directory) { done, total -> progress = "$done/$total" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describe(e)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("找回删除的文件") },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val list = items
            val message = error
            when {
                message != null -> Column(Modifier.align(Alignment.Center).padding(32.dp)) {
                    Text(message)
                    TextButton({ attempt++ }) { Text("重试") }
                }
                list == null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Loading()
                    Text("正在查看快照 $progress", Modifier.padding(top = 16.dp))
                }
                list.isEmpty() -> Text(
                    "「${key.title}」里没有可找回的项目", Modifier.align(Alignment.Center).padding(32.dp),
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    item { Text("「${key.title}」中删除、改名或移走的项目", Modifier.padding(16.dp)) }
                    itemsIndexed(list, key = { _, it -> it.entry.name }) { index, item ->
                        ListItem(
                            modifier = Modifier.groupItem(index, list.size),
                            colors = groupColors(),
                            headlineContent = { Text(item.entry.name) },
                            supportingContent = {
                                val size = item.entry.size?.takeIf { !item.entry.isDirectory }
                                    ?.let { Formatter.formatShortFileSize(context, it) }
                                val seen = item.snapshotTime.substringBefore('_').takeIf { it.isNotEmpty() }
                                    ?.let { "最后见于 $it" }
                                Text(listOfNotNull(if (item.entry.isDirectory) "文件夹" else size, seen).joinToString(" · "))
                            },
                            trailingContent = {
                                TextButton({
                                    busy = item.entry.name
                                    scope.launch {
                                        val result = try {
                                            restore(client, item, key.directory)
                                            model.forget(key.directory)
                                            items = items?.filterNot { it.entry.name == item.entry.name }
                                            "已恢复 ${item.entry.name}"
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            describe(e)
                                        }
                                        busy = null
                                        snackbar.showSnackbar(result)
                                    }
                                }, enabled = busy == null) { Text(if (busy == item.entry.name) "恢复中…" else "恢复") }
                            },
                        )
                    }
                }
            }
        }
    }
}
