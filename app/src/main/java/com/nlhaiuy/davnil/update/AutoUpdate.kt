package com.nlhaiuy.davnil.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import com.nlhaiuy.davnil.R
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
    /** 由界面和播放服务维护，为真时不安装（安装会结束应用）。 */
    @Volatile var visible = false
    @Volatile var playing = false
    @Volatile private var leftAt = 0L

    /** 离开这么久才安装：选文件、切出去复制东西时不能把应用重启掉。 */
    private fun quiet(context: Context) = context.resources.getInteger(R.integer.update_quiet_seconds) * 1000L

    fun onForeground(context: Context) {
        visible = true
        // 回来了就取消，下载到一半的也停掉
        context.getSystemService(JobScheduler::class.java).cancel(SOON)
    }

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
        leftAt = SystemClock.elapsedRealtime()
        if (!enabled(context)) return
        context.getSystemService(JobScheduler::class.java)
            .schedule(builder(context, SOON).setMinimumLatency(quiet(context)).build())
    }

    private fun busy(context: Context) = visible || playing ||
        (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt < quiet(context)) ||
        Transfers.get(context).items.value.any { it.status == Status.RUNNING || it.status == Status.QUEUED }

    internal suspend fun run(context: Context, periodic: Boolean) {
        if (!enabled(context) || busy(context)) return
        if (!ShizukuInstall.await() || !ShizukuInstall.authorized()) return
        // 一小时内查过、确认没有新版本就不再查
        if (!periodic && System.currentTimeMillis() - prefs(context).getLong("latest", 0) < 3600_000L) return
        val update = Updater.check(context)
        if (update == null) {
            prefs(context).edit().putLong("latest", System.currentTimeMillis()).apply()
            return
        }
        val file = Updater.download(context, update)
        // 下载期间用户可能又打开了应用
        if (!busy(context)) ShizukuInstall.install(context, file, relaunch = false)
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
