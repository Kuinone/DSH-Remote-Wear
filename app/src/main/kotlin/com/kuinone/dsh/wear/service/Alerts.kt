package com.kuinone.dsh.wear.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kuinone.dsh.wear.MainActivity
import com.kuinone.dsh.wear.R

/**
 * 通知渠道与通知内容都在这里集中定义。
 *
 * 单独成对象的理由：前台服务、JobService 以及以后可能的 Activity 都需要「建渠道」和「发完成通知」，
 * 三处各写一遍渠道 id 和 notificationId 规则迟早会不一致（渠道 id 一旦创建就无法修改重要性）。
 */
object Alerts {

    /** 任务完成提醒：用户需要被叫醒，所以有声音、有短震动。 */
    const val CHANNEL_ALERTS = "dsh_alerts"

    /** 常驻保活通知：只是让系统知道服务还活着，不该打断用户，所以最低重要性且不显示详情。 */
    const val CHANNEL_KEEPER = "dsh_keeper"

    /** 保活通知的固定 id：换文案时覆盖同一条通知，而不是堆一列。 */
    const val KEEPER_ID = 1001

    /** MainActivity 只认这个 extra 作为启动路由（见 MainActivity.onCreate）。 */
    private const val EXTRA_ROUTE = "dsh_route"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // minSdk 28 > 26，无需再判版本；重复创建同 id 渠道是幂等的（已存在则保留原设置）。
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            "任务完成提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "AI 任务跑完时提醒"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 60, 80, 60)
            setShowBadge(true)
        }
        // 保活通知必须绝对安静：IMPORTANCE_MIN 不进状态栏顶部、不发声，VISIBILITY_SECRET 让锁屏也不显示内容。
        val keeper = NotificationChannel(
            CHANNEL_KEEPER,
            "后台连接保持",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "保持与电脑的远程连接"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
            setShowBadge(false)
        }
        runCatching {
            manager.createNotificationChannel(alerts)
            manager.createNotificationChannel(keeper)
        }
    }

    /**
     * 某个会话从 running 变为结束时的提醒。
     *
     * [running] 再判一次是因为调用方拿到的 SessionRow 可能已经被后续事件更新过，
     * 这时再弹「已完成」就是误报。
     */
    fun turnFinished(context: Context, title: String, sessionId: String, running: Boolean) {
        if (running) return
        val label = title.ifBlank { "AI 任务" }
        // MainActivity 是 singleTask 且只在 onCreate 读 dsh_route；不清空任务栈就会走 onNewIntent，
        // 路由被忽略、点通知停在主页。CLEAR_TASK 让 Activity 重建，路由才生效。
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_ROUTE, "chat/$sessionId")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        // requestCode 用 sessionId 的哈希，保证不同会话的通知各自带自己的 PendingIntent。
        // FLAG_IMMUTABLE：API 23+ 必须显式声明可变性，否则 API 31+ 直接抛异常。
        val pending = PendingIntent.getActivity(
            context,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_m3_check)
            .setContentTitle(label)
            .setContentText("已完成")
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(pending)
            .build()
        // 通知 id 也用会话哈希，多个会话陆续完成时各占一条，不会互相覆盖。
        // API 33+ 没给 POST_NOTIFICATIONS 时这里是静默无效，不抛异常，所以再包一层 runCatching 防 OEM 抛 SecurityException。
        runCatching { NotificationManagerCompat.from(context).notify(sessionId.hashCode(), notification) }
    }

    /** 保活通知本体；前台服务启动时要用它，[updateKeeper] 改文案时也要用它。 */
    fun keeper(context: Context, hostName: String?): Notification =
        NotificationCompat.Builder(context, CHANNEL_KEEPER)
            .setSmallIcon(R.drawable.ic_m3_sync)
            .setContentTitle("远程连接保持中")
            .setContentText(hostName ?: "未连接")
            .setOngoing(true)
            // setSilent 是 NotificationCompat 的兼容封装；渠道本身已是 IMPORTANCE_MIN，双保险避免响铃。
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

    /** 连上以后把「未连接」换成电脑名；前台通知不能只发一次就再也不更新。 */
    fun updateKeeper(context: Context, hostName: String?) {
        runCatching { NotificationManagerCompat.from(context).notify(KEEPER_ID, keeper(context, hostName)) }
    }
}
