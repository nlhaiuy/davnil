package com.nlhaiuy.davnil.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.nlhaiuy.davnil.data.ServerCheck
import com.nlhaiuy.davnil.data.WebDavClient

/** 打开即开始检测，关闭即中止。 */
@Composable
fun ServerCheckDialog(client: WebDavClient, onClose: () -> Unit) {
    val context = LocalContext.current
    var current by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(client) {
        report = ServerCheck.run(client) { current = it }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("服务器检测") },
        text = {
            SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                Text(report ?: "正在检测：$current…")
            }
        },
        confirmButton = {
            TextButton({
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("davnil", report.orEmpty()))
                onClose()
            }, enabled = report != null) { Text("复制") }
        },
        dismissButton = { TextButton(onClose) { Text("关闭") } },
    )
}
