package com.nlhaiuy.davnil.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nlhaiuy.davnil.data.Capacity
import com.nlhaiuy.davnil.data.CredentialStore
import com.nlhaiuy.davnil.data.HttpStatusException
import com.nlhaiuy.davnil.data.WebDavClient
import com.nlhaiuy.davnil.data.capacity
import kotlinx.coroutines.CancellationException

/** 空间用量；没有 API key 时点击填写。 */
@Composable
fun CapacityItem(client: WebDavClient) {
    val context = LocalContext.current
    val store = remember { CredentialStore(context) }
    var key by remember { mutableStateOf(store.apiKey) }
    var usage by remember { mutableStateOf<Capacity?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(client, key) {
        usage = null
        error = null
        val current = key ?: return@LaunchedEffect
        try {
            usage = capacity(client, current)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e is HttpStatusException && e.code in listOf(401, 403)) {
                "读取失败：请检查 API key（${e.code}）"
            } else describe(e)
        }
    }

    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    ListItem(
        headlineContent = { Text("空间用量") },
        supportingContent = {
            Column {
                val current = usage
                Text(
                    when {
                        key == null -> "点击填写 API key 后显示"
                        current != null -> "已用 ${size(current.used)} / ${size(current.total)}"
                        else -> error ?: "读取中…"
                    }
                )
                if (current != null && current.total > 0) LinearProgressIndicator(
                    progress = { (current.used.toFloat() / current.total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
        },
        modifier = Modifier.clickable { editing = true },
    )

    if (editing) {
        // 不回显已保存的 key
        var input by remember { mutableStateOf("") }
        fun save(value: String?) {
            store.apiKey = value
            key = store.apiKey
            editing = false
        }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("API key") },
            text = {
                Column {
                    Text("在 InfiniCLOUD 官网申请。只加密保存在本机，退出登录时清除。")
                    TextField(
                        input, { input = it }, Modifier.fillMaxWidth().padding(top = 12.dp),
                        singleLine = true,
                        placeholder = { Text(if (key == null) "粘贴 API key" else "粘贴新的 API key") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
            },
            confirmButton = { TextButton({ save(input) }, enabled = input.isNotBlank()) { Text("保存") } },
            dismissButton = {
                if (key != null) TextButton({ save(null) }) { Text("删除 key") }
                else TextButton({ editing = false }) { Text("取消") }
            },
        )
    }
}
