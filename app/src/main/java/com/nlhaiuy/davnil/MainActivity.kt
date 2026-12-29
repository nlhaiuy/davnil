package com.nlhaiuy.davnil

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.nlhaiuy.davnil.transfer.Transfers
import com.nlhaiuy.davnil.ui.DavnilApp
import com.nlhaiuy.davnil.update.AutoUpdate

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receiveShare(intent)
        announceUpdate()
        setContent { DavnilApp() }
    }

    /** 版本变了就说一声，让人知道自动更新确实装上了。 */
    private fun announceUpdate() {
        val info = packageManager.getPackageInfo(packageName, 0)
        val prefs = getSharedPreferences("update", MODE_PRIVATE)
        val seen = prefs.getLong("seen", 0)
        if (seen == info.longVersionCode) return
        prefs.edit().putLong("seen", info.longVersionCode).apply()
        if (seen > 0 || info.firstInstallTime != info.lastUpdateTime) {
            Toast.makeText(this, "已更新到版本 ${info.longVersionCode}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onStart() {
        super.onStart()
        AutoUpdate.visible = true
        model.onReturn()
        // 启用应用锁时，最近任务列表不显示内容
        setRecentsScreenshotEnabled(!model.appLock)
    }

    override fun onStop() {
        // 已锁定时不刷新离开时间
        if (!model.locked.value) model.onLeave()
        super.onStop()
        if (!isChangingConfigurations) AutoUpdate.onBackground(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveShare(intent)
    }

    override fun onResume() {
        super.onResume()
        // 继续上次未完成的传输
        Transfers.get(this).schedule()
    }

    private fun receiveShare(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        // 只接受 content://，防止别的应用借此让本应用上传自己的私有文件
        model.acceptShare(uris.filter { it.scheme == "content" })
    }
}
