@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.nlhaiuy.davnil.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.nlhaiuy.davnil.R
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.graphics.Color
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nlhaiuy.davnil.transfer.Status
import com.nlhaiuy.davnil.transfer.Transfer
import com.nlhaiuy.davnil.transfer.Transfers
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferScreen(onOpenOffline: () -> Unit) {
    val context = LocalContext.current
    val transfers = remember { Transfers.get(context.applicationContext) }
    val items by transfers.items.collectAsStateWithLifecycle()
    // 打开本页时继续未完成的任务
    LaunchedEffect(Unit) { transfers.schedule() }
    var waiting by remember { mutableStateOf<String?>(null) }
    val queued = items.any { it.status == Status.QUEUED }
    LaunchedEffect(queued) {
        waiting = null
        while (queued) {
            // 给系统一点启动时间
            delay(3_000)
            waiting = transfers.waitingReason()
        }
    }

    val running = items.count { it.status != Status.DONE }
    PageScaffold(
        "传输",
        subtitle = if (running > 0) "$running 项未完成" else null,
        actions = {
            TextButton(onOpenOffline) { Text("离线文件") }
            if (items.any { it.status == Status.FAILED }) TextButton(transfers::retryFailed) { Text("全部重试") }
            if (items.any { it.status == Status.DONE }) TextButton(transfers::clearFinished) { Text("清除已完成") }
        },
    ) { page ->
        Box(page) {
            waiting?.let { Text(it, Modifier.align(Alignment.BottomCenter).padding(16.dp)) }
            if (items.isEmpty()) EmptyState(R.drawable.ic_transfer, "没有传输任务", hint = "上传和下载的进度会显示在这里")
            LazyColumn(Modifier.fillMaxSize()) {
                val (done, active) = items.asReversed().partition { it.status == Status.DONE }
                if (active.isNotEmpty()) item(key = "active") { Header("进行中（${active.size}）") }
                itemsIndexed(active, key = { _, it -> it.id }) { index, it ->
                    TransferRow(it, transfers, Modifier.groupItem(index, active.size))
                }
                if (done.isNotEmpty()) item(key = "done") { Header("已完成（${done.size}）") }
                itemsIndexed(done, key = { _, it -> it.id }) { index, it ->
                    TransferRow(it, transfers, Modifier.groupItem(index, done.size))
                }
            }
        }
    }
}

@Composable
private fun TransferRow(item: Transfer, transfers: Transfers, shape: Modifier) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val direction = if (item.upload) "上传" else "下载"
    var speed by remember(item.id) { mutableLongStateOf(0L) }
    LaunchedEffect(item.id, item.status) {
        speed = 0
        if (item.status != Status.RUNNING) return@LaunchedEffect
        var last = transfers.find(item.id)?.done ?: 0
        while (true) {
            delay(2_000)
            val now = transfers.find(item.id)?.done ?: return@LaunchedEffect
            speed = ((now - last) / 2).coerceAtLeast(0)
            last = now
        }
    }
    val openable = !item.upload && item.status == Status.DONE && item.local != null
    val status = when (item.status) {
        Status.QUEUED -> "等待$direction"
        Status.RUNNING -> item.error ?: "${direction}中 ${size(item.done)}" + (if (item.total > 0) " / ${size(item.total)}" else "") +
            (if (speed > 0) " · ${size(speed)}/s" else "")
        Status.DONE -> when {
            item.offline -> "已离线保存"
            item.upload -> "上传完成"
            else -> "下载完成，点击打开"
        }
        Status.FAILED -> "${direction}失败：${item.error.orEmpty()}"
    }
    ListItem(
        modifier = shape.clickable(enabled = openable) { openFile(context, item) },
        colors = groupColors(),
        headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = {
            TypeBadge(
                when {
                    item.status == Status.DONE -> R.drawable.ic_check
                    item.upload -> R.drawable.ic_transfer
                    else -> R.drawable.ic_download
                },
            )
        },
        supportingContent = {
            androidx.compose.foundation.layout.Column {
                Text(
                    status,
                    color = if (item.status == Status.FAILED) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
                if (item.status == Status.RUNNING && item.total > 0) {
                    LinearWavyProgressIndicator(
                        progress = { item.done.toFloat() / item.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        trailingContent = {
            Row {
                if (item.status == Status.FAILED) IconButton({ transfers.retry(item.id) }) {
                    Icon(painterResource(R.drawable.ic_refresh), "重试")
                }
                IconButton({ transfers.remove(item.id) }) {
                    Icon(painterResource(R.drawable.ic_close), if (item.status == Status.DONE) "移除" else "取消")
                }
            }
        },
    )
}

@Composable
private fun Header(title: String) {
    Text(
        title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = 28.dp, top = 16.dp, bottom = 8.dp),
    )
}

private fun openFile(context: Context, item: Transfer) {
    val type = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(item.name.substringAfterLast('.', "").lowercase()) ?: "*/*"
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(item.local), type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(view)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有能打开此文件的应用", Toast.LENGTH_SHORT).show()
    }
}
