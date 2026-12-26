package com.nlhaiuy.davnil.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nlhaiuy.davnil.data.INFINICLOUD_MY_PAGE

private const val DAY = 24 * 3600_000L

fun openMyPage(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(INFINICLOUD_MY_PAGE)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
    }
}

/** 免费账户长期不登录网页版会被删除，每半年提醒一次。 */
@Composable
fun AccountReminder() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("account", Context.MODE_PRIVATE) }
    var due by remember {
        val now = System.currentTimeMillis()
        val next = prefs.getLong("nextReminder", 0)
        if (next == 0L) prefs.edit().putLong("nextReminder", now + 180 * DAY).apply()
        mutableStateOf(next != 0L && now >= next)
    }
    if (!due) return
    fun later(time: Long) {
        prefs.edit().putLong("nextReminder", time).apply()
        due = false
    }
    AlertDialog(
        onDismissRequest = { later(System.currentTimeMillis() + 30 * DAY) },
        title = { Text("登录一次网页版") },
        text = { Text("免费账户两年不登录 InfiniCLOUD 网页版会被删除，用本应用访问不算登录。付费账户不受影响。") },
        confirmButton = {
            TextButton({
                later(System.currentTimeMillis() + 180 * DAY)
                openMyPage(context)
            }) { Text("打开网页版") }
        },
        dismissButton = {
            Column {
                TextButton({ later(System.currentTimeMillis() + 30 * DAY) }) { Text("以后再说") }
                TextButton({ later(Long.MAX_VALUE) }) { Text("我是付费账户") }
            }
        },
    )
}
