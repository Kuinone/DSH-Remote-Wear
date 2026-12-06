package com.kuinone.dsh.wear.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.kuinone.dsh.wear.DshWearApp

/**
 * 前台服务的「看门狗」。
 *
 * 前台服务在 Wear OS 2 上仍可能被低内存或省电策略杀掉；JobScheduler 是系统唯一保证
 * 会重新拉起我们代码的机制，所以用它每 15 分钟检查一次服务是否还活着。
 */
class AlertKeepAliveJob : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        // JobService 跑在主线程，这里只做「查状态 + 发一个 startService」，不能做网络或阻塞操作。
        runCatching {
            val app = application as DshWearApp
            val settings = app.settingsStore.settings.value
            if (settings.alertsEnabled && settings.resilientConnection && !AlertService.running) {
                AlertService.start(this)
            }
        }
        // 同步做完立刻收工：没有异步工作，传 false 让系统知道不必再等我们。
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

/**
 * 任务调度入口。放在同文件是因为只有这个 JobService 会用到它，且注册时更容易对照阅读。
 */
object AlertKeepAlive {

    /** 固定 jobId：重复 schedule 时覆盖同一个任务，而不是堆一堆定时器。 */
    private const val JOB_ID = 9001

    /** 15 分钟是 JobScheduler 周期任务的下限，再小会被系统直接拒绝。 */
    private const val PERIOD_MS = 15 * 60 * 1000L

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(context, AlertKeepAliveJob::class.java)
        val info = JobInfo.Builder(JOB_ID, component)
            .setPeriodic(PERIOD_MS)
            // setPersisted：重启后仍然存在；依赖清单里的 RECEIVE_BOOT_COMPLETED，缺权限会抛 SecurityException。
            .setPersisted(true)
            .build()
        // 部分 ROM 对周期任务有额外限制，失败时保持静默（保活本来就是「尽力而为」）。
        runCatching { scheduler.schedule(info) }
    }

    fun cancel(context: Context) {
        runCatching { context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID) }
    }
}
