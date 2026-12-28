package com.nlhaiuy.davnil.update

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.nlhaiuy.davnil.data.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/** 通过 Shizuku 静默安装本应用的新版本。 */
object ShizukuInstall {
    private const val REQUEST = 1

    fun running(): Boolean = runCatching { Shizuku.pingBinder() && !Shizuku.isPreV11() }.getOrDefault(false)

    fun authorized(): Boolean =
        running() && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    /** 进程刚启动时，Shizuku 的连接要过一会儿才送到。 */
    suspend fun await(): Boolean {
        if (running()) return true
        withTimeoutOrNull(5000) {
            suspendCancellableCoroutine { continuation ->
                val listener = object : Shizuku.OnBinderReceivedListener {
                    override fun onBinderReceived() {
                        Shizuku.removeBinderReceivedListener(this)
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
                Shizuku.addBinderReceivedListenerSticky(listener)
                continuation.invokeOnCancellation { Shizuku.removeBinderReceivedListener(listener) }
            }
        }
        return running()
    }

    suspend fun requestPermission(): Boolean {
        if (authorized()) return true
        return suspendCancellableCoroutine { continuation ->
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    if (requestCode != REQUEST) return
                    Shizuku.removeRequestPermissionResultListener(this)
                    continuation.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
            continuation.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(listener) }
            Shizuku.requestPermission(REQUEST)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    /** 这个版本静默安装失败过：之后弹窗，走系统安装器。 */
    fun failed(context: Context, version: Long) = prefs(context).getLong("failed", 0) == version

    fun markFailed(context: Context, version: Long) = prefs(context).edit().putLong("failed", version).apply()

    /** 成功时应用进程会被系统结束，这个函数不一定返回。 */
    suspend fun install(context: Context, file: File, relaunch: Boolean) {
        // 只装本应用的更新版本；签名由系统校验
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (info == null || info.packageName != context.packageName || info.longVersionCode <= Updater.installedVersion(context)) {
            throw IOException("安装包不对")
        }
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, InstallerService::class.java.name))
            .daemon(true)
            .processNameSuffix("installer")
            .version(Updater.installedVersion(context).toInt())
        lateinit var connection: ServiceConnection
        val installer = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<IInstaller> { continuation ->
                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        if (continuation.isActive) continuation.resume(IInstaller.Stub.asInterface(binder))
                    }

                    override fun onServiceDisconnected(name: ComponentName) {}
                }
                Shizuku.bindUserService(args, connection)
            }
        } ?: throw IOException("连不上 Shizuku")
        try {
            val result = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                    installer.install(it, file.length(), relaunch)
                }
            }
            if ("Success" !in result) throw IOException("安装失败：$result")
        } finally {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }
}
