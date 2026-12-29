package com.nlhaiuy.davnil.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.nlhaiuy.davnil.data.Diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 安装下载好的新版本：Shizuku 可用就用它，否则走系统安装会话，允许过一次安装后免确认。 */
object Install {
    private fun prefs(context: Context) = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    fun silent(context: Context) = context.packageManager.canRequestPackageInstalls() || ShizukuInstall.authorized()

    /** 这个版本自动装不上，需要在界面上操作。 */
    fun needsUser(context: Context, version: Long) = prefs(context).getLong("manual", 0) == version

    fun markNeedsUser(context: Context, version: Long) = prefs(context).edit().putLong("manual", version).apply()

    /** 这个版本已经弹过系统确认或装失败了，不再自动重试。 */
    fun asked(context: Context, version: Long) = prefs(context).getLong("asked", 0) == version

    fun markAsked(context: Context, version: Long) = prefs(context).edit().putLong("asked", version).apply()

    /** 应用自己的弹窗每个版本最多一次。 */
    fun prompted(context: Context, version: Long) = prefs(context).getLong("prompted", 0) == version

    fun markPrompted(context: Context, version: Long) = prefs(context).edit().putLong("prompted", version).apply()

    suspend fun run(context: Context, file: File, version: Long, relaunch: Boolean) {
        if (ShizukuInstall.authorized()) {
            try {
                ShizukuInstall.install(context, file, relaunch)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diagnostics.record("Shizuku 安装", e.message.orEmpty())
            }
        }
        commit(context, file, version)
    }

    private suspend fun commit(context: Context, file: File, version: Long) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = Intent(context, InstallReceiver::class.java).putExtra("version", version)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** 系统安装会话的结果。成功时应用已被替换，不用处理。 */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val version = intent.getLongExtra("version", 0)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> {}
            // 系统要求确认：界面开着就弹出系统确认，否则留到下次打开
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (AutoUpdate.visible && confirm != null) {
                    Install.markAsked(context, version)
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    Install.markNeedsUser(context, version)
                    val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                    runCatching { context.packageManager.packageInstaller.abandonSession(id) }
                }
            }
            else -> {
                Install.markNeedsUser(context, version)
                if (AutoUpdate.visible) Install.markAsked(context, version)
                Diagnostics.record("系统安装", intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty())
            }
        }
    }
}
