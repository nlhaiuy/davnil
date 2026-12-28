package com.nlhaiuy.davnil.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.data.Updater
import com.nlhaiuy.davnil.transfer.Status
import com.nlhaiuy.davnil.transfer.Transfers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

private const val PERIODIC = 2
private const val SOON = 3

/** 后台自动更新：退到后台时和每 12 小时检查一次，不打扰正在做的事。 */
object AutoUpdate {
    /** 由界面和播放服务维护。安装会结束应用：播放中不装，界面开着则装完重新打开。 */
    @Volatile var visible = false
    @Volatile var playing = false
    private fun prefs(context: Context) = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("auto", false)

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
    private fun busy(context: Context, periodic: Boolean) = (periodic && visible) || playing ||
        Transfers.get(context).items.value.any { it.status == Status.RUNNING || it.status == Status.QUEUED }

    internal suspend fun run(context: Context, periodic: Boolean) {
        if (!enabled(context) || busy(context, periodic)) return
        if (!ShizukuInstall.await() || !ShizukuInstall.authorized()) return
        val update = Updater.check(context) ?: return
        if (ShizukuInstall.failed(context, update.version)) return
        val file = Updater.download(context, update)
        // 下载期间可能开始播放了
        if (busy(context, periodic)) return
        try {
            ShizukuInstall.install(context, file, relaunch = visible)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ShizukuInstall.markFailed(context, update.version)
            throw e
        }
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
