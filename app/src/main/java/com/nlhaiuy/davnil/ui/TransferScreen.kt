package com.nlhaiuy.davnil.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nlhaiuy.davnil.R
import com.nlhaiuy.davnil.transfer.Status
import com.nlhaiuy.davnil.transfer.Transfer
import com.nlhaiuy.davnil.transfer.Transfers

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val transfers = remember { Transfers.get(context.applicationContext) }
    val items by transfers.items.collectAsStateWithLifecycle()
    // 打开本页时继续未完成的任务
    LaunchedEffect(Unit) { transfers.schedule() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("传输") },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "返回") } },
                actions = { TextButton(transfers::clearFinished) { Text("清除已完成") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (items.isEmpty()) Text("没有传输任务", Modifier.align(Alignment.Center))
            LazyColumn(Modifier.fillMaxSize()) {
                items(items.asReversed(), key = { it.id }) { TransferRow(it, transfers) }
            }
        }
    }
}

@Composable
private fun TransferRow(item: Transfer, transfers: Transfers) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val direction = if (item.upload) "上传" else "下载"
    val status = when (item.status) {
        Status.QUEUED -> "等待$direction"
        Status.RUNNING -> "${direction}中 ${size(item.done)}" + if (item.total > 0) " / ${size(item.total)}" else ""
        Status.DONE -> "${direction}完成" + if (item.upload) "" else "，位于 Download/davnil"
        Status.FAILED -> "${direction}失败：${item.error.orEmpty()}"
    }
    ListItem(
        headlineContent = { Text(item.name) },
        supportingContent = {
            androidx.compose.foundation.layout.Column {
                Text(status)
                if (item.status == Status.RUNNING && item.total > 0) {
                    LinearProgressIndicator(
                        progress = { item.done.toFloat() / item.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        trailingContent = {
            Row {
                if (item.status == Status.FAILED) TextButton({ transfers.retry(item.id) }) { Text("重试") }
                TextButton({ transfers.remove(item.id) }) {
                    Text(if (item.status == Status.DONE) "移除" else "取消")
                }
            }
        },
    )
}
