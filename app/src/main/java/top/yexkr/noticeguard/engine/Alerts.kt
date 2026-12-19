package top.yexkr.noticeguard.engine

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.provider.Settings
import top.yexkr.noticeguard.MainActivity
import top.yexkr.noticeguard.R
import top.yexkr.noticeguard.data.Delivery
import top.yexkr.noticeguard.data.Mode
import top.yexkr.noticeguard.data.MonitoredApp
import top.yexkr.noticeguard.data.Record

internal const val STATUS = "status"
private const val SAMPLE = 3
// Existing installs used ID 4 for every reminder, with the database row ID as tag.
private const val LEGACY_REMINDER = 4
private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
const val SUMMARY = 1
const val READ = "top.yexkr.noticeguard.READ"
const val ALL = "top.yexkr.noticeguard.ALL"
const val TICK = "top.yexkr.noticeguard.TICK"

class Alerts(private val context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val alarm by lazy { broadcast(TICK) }

    fun exact() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    fun schedule(time: Long?) {
        if (time == null) return alarms.cancel(alarm)
        if (exact()) try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
            return
        } catch (_: SecurityException) { /* access revoked after checking */ }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
    }

    fun channels() {
        manager.createNotificationChannel(NotificationChannel(STATUS, "守卫状态与提示", NotificationManager.IMPORTANCE_LOW))
        channel(null, Mode.SOUND)
        channel(null, Mode.VIBRATE)
    }

    fun channel(app: MonitoredApp?, mode: Mode): String {
        val audible = mode == Mode.SOUND || mode == Mode.SOUND_ONLY
        val vibrate = mode == Mode.SOUND || mode == Mode.VIBRATE
        val custom = app != null && ((audible && app.sound != null) || (vibrate && app.vibration != 0))
        val id = if (custom) "$mode.${app.pkg}.${app.sound.hashCode()}.${app.vibration}" else mode.name
        if (manager.getNotificationChannel(id) != null) return id
        val name = (if (custom) app.label + " · " else "") + when (mode) {
            Mode.SOUND -> "声音和振动"
            Mode.SOUND_ONLY -> "仅声音"
            Mode.VIBRATE -> "仅振动"
            Mode.SILENT -> "静默消息"
        }
        val importance = if (mode == Mode.SILENT) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH
        val c = NotificationChannel(id, name, importance)
        val sound = if (audible) app?.sound?.let(Uri::parse) ?: Settings.System.DEFAULT_NOTIFICATION_URI else null
        c.setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        if (vibrate) c.vibrationPattern = when (app?.vibration) {
            1 -> longArrayOf(0, 120, 100, 120)
            2 -> longArrayOf(0, 650)
            else -> longArrayOf(0, 300)
        }
        c.enableVibration(vibrate)
        manager.createNotificationChannel(c)
        return id
    }

    fun allowed() = manager.areNotificationsEnabled()
    private fun broadcast(action: String, id: Long = 0): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, CommandReceiver::class.java).setAction(action).setData(Uri.parse("guard://record/$id")), FLAGS)

    private fun builder(channel: String, settings: Boolean = false): Notification.Builder {
        val open = Intent(context, MainActivity::class.java).apply {
            if (settings) action = "settings"
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_guard)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, FLAGS))
            .setAutoCancel(false)
    }

    private fun post(tag: String?, id: Int, notification: Notification): Boolean {
        if (!allowed() || manager.getNotificationChannel(notification.channelId)?.importance == 0) return false
        return try { manager.notify(tag, id, notification); true } catch (_: SecurityException) { false }
    }

    fun hint() = post(null, 2, builder(STATUS, true).setContentTitle("有个应用的发送人识别不出来")
        .setContentText("点此设置识别失败时的处理方式").setAutoCancel(true).build())
    fun sample() = post(null, SAMPLE, builder(STATUS).setContentTitle("测试消息")
        .setContentText("未读守卫正在检查监听与提醒").setTimeoutAfter(60_000).build())
    fun isSample(id: Int, tag: String?) = id == SAMPLE && tag == null
    fun cancelSample() = manager.cancel(SAMPLE)
    fun cancel(r: Record) = manager.cancel(r.id.toString(), r.notificationId ?: LEGACY_REMINDER)

    /** Each row has its own tag. Keep the last system ID across app restarts and mode changes. */
    fun remind(r: Record, app: MonitoredApp?, mode: Mode, delivery: Delivery): Int? {
        val previous = r.notificationId ?: LEGACY_REMINDER
        val id = when (delivery) {
            Delivery.NEW -> previous + 1
            Delivery.UPDATE -> previous
            Delivery.SUMMARY -> return null
        }
        val read = broadcast(READ, r.id)
        val message = builder(channel(app, mode)).setContentTitle("${r.appLabel} · ${r.name.take(100)}")
            .setContentIntent(read).setAutoCancel(true)
            .setSubText("点按即已读")
            .setContentText(if (r.test) "点按这条提醒即可完成测试" else r.body.takeLast(300))
            .setNumber(r.msgCount).addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,
                "已读", read).build()).build()
        // Only retire the previous reminder after the new post succeeds. Never touch the source.
        if (!post(r.id.toString(), id, message)) return null
        if (previous != id) cancel(r)
        return id
    }

    fun ongoing(count: Int): Notification = builder(STATUS).setOngoing(true).setOnlyAlertOnce(true)
        .setContentTitle("$count 条待确认").setContentText("未读守卫 · 打开查看消息")
        .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "全部已读", broadcast(ALL)).build())
        .build()

    fun summary(count: Int) {
        if (count == 0) {
            context.stopService(Intent(context, WatchService::class.java))
            manager.cancel(SUMMARY)
            return
        }
        post(null, SUMMARY, ongoing(count))
        if (!WatchService.running) try {
            context.startForegroundService(Intent(context, WatchService::class.java).putExtra("count", count))
        } catch (_: IllegalStateException) {
            // Android 12+ may disallow an FGS start from a listener. The alarm remains scheduled.
        } catch (_: SecurityException) { /* OEM background policy */ }
    }
}
