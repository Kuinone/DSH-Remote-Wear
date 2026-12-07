package com.kuinone.dsh.wear.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.data.DshClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 常驻前台服务：替用户盯着会话状态，任务跑完就发通知。
 *
 * 为什么必须是前台服务：Wear OS 2 在表盘关闭后很快就会冻结后台进程，
 * 只有带常驻通知的前台服务能让 DshClient 的 Relay 连接和事件流活下来。
 */
class AlertService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watcher: Job? = null
    private var reconnectJob: Job? = null

    /** 用 applicationContext 强转，避免服务在任何时刻比 Application 更早初始化时 lateinit 崩掉。 */
    private val app: DshWearApp get() = applicationContext as DshWearApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Alerts.ensureChannels(this)
        running = true
        // startForegroundService 之后必须尽快 startForeground（超时会 ANR 崩溃），所以放在最前面，
        // 且用 runCatching 兜住「缺 FOREGROUND_SERVICE 权限/服务类型」这类清单问题，服务至少不崩。
        // startForeground must not depend on anything slow: reading the Keystore-encrypted identity
        // here once blew past the 5 s watchdog on a cold start (ANR: "did not then call
        // Service.startForeground"). The plain host label is cached by the application instead.
        val posted = runCatching { startForeground(Alerts.KEEPER_ID, keeperNotification(hostLabel)) }
        if (posted.isFailure) {
            android.util.Log.w("DshAlerts", "startForeground failed", posted.exceptionOrNull())
        }
        startWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 重复 start 时前台通知已存在，这里只是补一次，防止上一次 startForeground 被系统拒绝后没有前台状态。
        runCatching { startForeground(Alerts.KEEPER_ID, keeperNotification(hostLabel)) }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        // 只停协程；前台通知交给系统随进程一起收走，主动 cancel 会导致 START_STICKY 重启时通知闪一下。
        scope.cancel()
        watcher = null
        reconnectJob = null
        super.onDestroy()
    }

    private fun keeperNotification(host: String?): Notification = Alerts.keeper(this, host)

    private fun startWatcher() {
        if (watcher?.isActive == true) return
        // 三条观察者互相独立（会话状态 / 连接状态 / 兜底轮询），一条挂了不该影响另外两条。
        watcher = scope.launch {
            launch { watchSessions() }
            launch { watchStatus() }
            launch { pollLoop() }
        }
    }

    /**
     * 会话 running 由 true 变 false 即视为「任务完成」。
     *
     * 首次收到列表只记快照：服务往往在用户回到手表时启动，这时列表里全是历史状态，
     * 直接比较会把所有已结束的会话当成刚完成、一次性刷出一屏通知。
     */
    private suspend fun watchSessions() {
        val client = app.client
        var previous: Map<String, Boolean>? = null
        client.sessions.collect { rows ->
            val current = rows.associate { it.sessionId to it.running }
            val before = previous
            previous = current
            if (before == null) return@collect

            val settings = app.settingsStore.settings.value
            if (!settings.alertsEnabled) return@collect
            // 用户正在手表上看，就没必要再弹通知打断。
            if (settings.alertOnlyWhenBackground && DshWearApp.foreground) return@collect

            rows.forEach { row ->
                if (before[row.sessionId] == true && !row.running) {
                    runCatching { Alerts.turnFinished(this@AlertService, row.title, row.sessionId, row.running) }
                }
            }
        }
    }

    /**
     * 连接状态驱动两件事：连上就刷新常驻通知；掉线就按退避重连。
     *
     * 重连不能写在 collect 里 delay：collect 被挂起后 stateflow 的新值就收不到了，
     * 永远等不到 ONLINE，退避也就无从重置。
     */
    private suspend fun watchStatus() {
        val client = app.client
        client.status.collect { status ->
            when (status.phase) {
                DshClient.Phase.ONLINE -> {
                    reconnectJob?.cancel()
                    reconnectJob = null
                    runCatching { Alerts.updateKeeper(this@AlertService, status.hostName) }
                }
                // 只有 FAILED/OFFLINE 是「该重试」；UNPAIRED 说明没配对，CONNECTING 说明已在连。
                DshClient.Phase.FAILED, DshClient.Phase.OFFLINE -> startReconnect()
                else -> Unit
            }
        }
    }

    private fun startReconnect() {
        if (reconnectJob?.isActive == true) return
        val client = app.client
        val settings = app.settingsStore.settings.value
        if (!settings.resilientConnection) return
        // 没配对时 connect() 只会把状态改成 UNPAIRED，白转一圈。
        if (app.identityStore.current().host == null) return

        reconnectJob = scope.launch {
            var wait = RECONNECT_MIN_MS
            while (currentCoroutineContext().isActive) {
                // 每轮重读设置：用户可能在服务运行期间关掉开关或改了退避。
                if (!app.settingsStore.settings.value.resilientConnection) return@launch
                if (client.status.value.phase == DshClient.Phase.ONLINE) return@launch
                delay(wait)
                if (!currentCoroutineContext().isActive) return@launch
                // connect() 是「发起连接」而非「连接完成」，所以按固定节奏递增退避即可，
                // 不必等它返回结果（结果会通过 status 流回来）。
                runCatching { client.connect() }
                wait = (wait * 2).coerceAtMost(RECONNECT_MAX_MS)
            }
        }
    }

    /**
     * 兜底轮询：事件帧偶尔会丢（Relay 重连、系统 Doze 掐断流），
     * 定期拉一次列表能保证 running 状态最终一致。未连接时顺手把连接拉起来。
     */
    private suspend fun pollLoop() {
        val client = app.client
        while (currentCoroutineContext().isActive) {
            // 每轮重读：用户在设置页把轮询间隔从 3 分钟改成 10 分钟，下一个周期就该生效。
            val minutes = app.settingsStore.settings.value.alertPollMinutes.coerceIn(1, 30)
            delay(minutes * 60_000L)
            runCatching {
                if (client.status.value.phase == DshClient.Phase.ONLINE) {
                    client.refreshSessions()
                } else {
                    client.connect()
                }
            }
        }
    }

    companion object {
        /** 让 JobService 判断是否需要补启服务；不做原子性要求，只是「尽量别重复 start」。 */
        @Volatile
        var running: Boolean = false

        /** Cached display name of the paired computer; filled off the main thread by the application. */
        @Volatile
        var hostLabel: String? = null

        fun start(context: Context) {
            // API 26+ 后台直接 startService 会抛 IllegalStateException，必须走 startForegroundService。
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 31 &&
                    !com.kuinone.dsh.wear.DshWearApp.foreground &&
                    context !is android.app.Service
                ) {
                    // Android 12+ forbids starting a foreground service from the background; the
                    // exact alarm and the periodic job are the sanctioned paths there.
                    return
                }
                ContextCompat.startForegroundService(context, Intent(context, AlertService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AlertService::class.java)) }
        }

        /** 退避起点：刚断线时大多数情况是瞬时抖动，15 秒足够试探一次。 */
        private const val RECONNECT_MIN_MS = 15_000L

        /** 退避上限：再长用户就会觉得「连不上了」，再短会持续耗电。 */
        private const val RECONNECT_MAX_MS = 60_000L
    }
}
