package com.nlhaiuy.davnil.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.widget.Toast
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.Update
import com.nlhaiuy.davnil.data.Updater
import com.nlhaiuy.davnil.transfer.Status
import com.nlhaiuy.davnil.transfer.Transfers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val PERIODIC = 2
private const val SOON = 3

/** 后台自动更新：退到后台时和每 12 小时检查一次，不打扰正在做的事。 */
object AutoUpdate {
    /** 由界面和播放服务维护。安装会结束应用：播放中不装，界面开着则装完重新打开。 */
    @Volatile var visible = false
    @Volatile var playing = false
    @Volatile var watching = false
    private val scope = MainScope()
    private val mutex = Mutex()
    private fun prefs(context: Context) = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("auto", true)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("auto", value).apply()
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (value) schedulePeriodic(context) else {
            scheduler.cancel(PERIODIC)
            scheduler.cancel(SOON)
        }
    }

    private fun builder(context: Context, id: Int) =
        JobInfo.Builder(id, ComponentName(context, AutoUpdateJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)

    fun schedulePeriodic(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        // 重复安排会让计时从头开始
        if (!enabled(context) || scheduler.getPendingJob(PERIODIC) != null) return
        scheduler.schedule(builder(context, PERIODIC).setPeriodic(12 * 3600_000L).setPersisted(true).build())
    }

    fun onBackground(context: Context) {
        visible = false
        if (!enabled(context)) return
        context.getSystemService(JobScheduler::class.java)
            .schedule(builder(context, SOON).build())
    }

    /** 定时任务随时会跑，不能打断正在用应用的人；离开应用触发的那次，中途回来也照装。 */
    private fun busy(context: Context, periodic: Boolean) = (periodic && visible) || playing || watching ||
        Transfers.get(context).items.value.any { it.status == Status.RUNNING || it.status == Status.QUEUED }

    /** 界面上发现新版本：马上下载安装。正在看、听或传输时留到下次。 */
    fun installNow(context: Context, update: Update) {
        val app = context.applicationContext
        scope.launch {
            mutex.withLock {
                if (busy(app, false) || Install.asked(app, update.version)) return@withLock
                try {
                    ShizukuInstall.await()
                    val after = if (ShizukuInstall.authorized()) "装完自动重开" else "装完应用会关闭"
                    Toast.makeText(app, "正在更新到版本 ${update.version}，$after", Toast.LENGTH_LONG).show()
                    val file = Updater.download(app, update)
                    if (busy(app, false)) return@withLock
                    Install.run(app, file, update.version, relaunch = visible)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diagnostics.record("自动更新", e.message.orEmpty())
                }
            }
        }
    }

    internal suspend fun run(context: Context, periodic: Boolean) = mutex.withLock {
        if (!enabled(context) || busy(context, periodic)) return@withLock
        // Shizuku 的连接要等一下才送到
        ShizukuInstall.await()
        if (!Install.silent(context)) return@withLock
        val update = Updater.check(context) ?: return@withLock
        if (Install.needsUser(context, update.version)) return@withLock
        val file = Updater.download(context, update)
        // 下载期间可能开始播放了；没有 Shizuku 时装完不能自动重开，界面开着就等下次
        if (busy(context, periodic) || (visible && !ShizukuInstall.authorized())) return@withLock
        Install.run(context, file, update.version, relaunch = visible)
    }
}

class AutoUpdateJob : JobService() {
    private val scope = MainScope()
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            try {
                AutoUpdate.run(applicationContext, params.jobId == PERIODIC)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diagnostics.record("自动更新", e.message.orEmpty())
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return false
    }
}
