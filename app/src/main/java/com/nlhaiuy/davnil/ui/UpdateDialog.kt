package com.nlhaiuy.davnil.ui

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.Update
import com.nlhaiuy.davnil.data.Updater
import com.nlhaiuy.davnil.update.ShizukuInstall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun UpdateDialog(update: Update, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val silent = remember { ShizukuInstall.authorized() && !ShizukuInstall.failed(context, update.version) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("发现新版本 ${update.version}") },
        text = { Text(error ?: when {
            busy -> if (silent) "下载并安装中…" else "下载中…"
            silent -> "由 Shizuku 安装，完成后应用自动重开，账户和设置保留。"
            else -> "下载后由系统安装，账户和设置保留。"
        }) },
        confirmButton = {
            TextButton({
                busy = true
                error = null
                scope.launch {
                    try {
                        val file = Updater.download(context, update)
                        val installed = silent && try {
                            ShizukuInstall.install(context, file, relaunch = true)
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            ShizukuInstall.markFailed(context, update.version)
                            Diagnostics.record("Shizuku 安装", e.message.orEmpty())
                            Toast.makeText(context, "Shizuku 安装失败，改用系统安装", Toast.LENGTH_LONG).show()
                            false
                        }
                        if (!installed) Updater.install(context, file)
                        onClose()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = describe(e)
                    } finally {
                        busy = false
                    }
                }
            }, enabled = !busy) { Text("更新") }
        },
        dismissButton = { TextButton(onClose) { Text(if (busy) "取消" else "以后再说") } },
    )
}
