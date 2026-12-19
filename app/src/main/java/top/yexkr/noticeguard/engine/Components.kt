package top.yexkr.noticeguard.engine

import android.app.Notification
import android.app.Service
import android.content.*
import androidx.core.app.NotificationCompat
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import top.yexkr.noticeguard.data.Source

class WatchService : Service() {
    companion object { @Volatile var running = false; private set }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = true
        startForeground(SUMMARY, guard.alerts.ongoing(intent?.getIntExtra("count", 0) ?: 0))
        guard.submit()
        return START_STICKY
    }
    override fun onDestroy() {
        running = false
        super.onDestroy()
    }
}

class CommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        context.guard.submit {
            try {
                val source = if (intent.data?.host == "widget") Source.WIDGET else Source.NOTIF_ACTION
                when (intent.action) {
                    ALL -> ack(null, source)
                    READ -> intent.data?.lastPathSegment?.toLongOrNull()?.let { ack(setOf(it), source) }
                    else -> reconcile()
                }
            } finally { result.finish() }
        }
    }
}

class Listener : NotificationListenerService() {
    override fun onListenerConnected() {
        guard.submit()
        runCatching { activeNotifications }.getOrNull()?.forEach { capture(it, true) }
    }

    override fun onListenerDisconnected() {
        if (getSystemService(android.app.NotificationManager::class.java)
                .isNotificationListenerAccessGranted(ComponentName(this, Listener::class.java))) {
            runCatching { requestRebind(ComponentName(this, Listener::class.java)) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = capture(sbn, false)

    private fun capture(sbn: StatusBarNotification, reconnect: Boolean) {
        val own = sbn.packageName == packageName
        if (own && !guard.alerts.isSample(sbn.id, sbn.tag)) return
        guard.submit {
            val pkg = sbn.packageName
            val app = dao.app(pkg)
            val label = app?.label?.takeUnless { it == pkg } ?: runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            if (app != null && app.label != label) dao.save(app.copy(label = label))
            if (!own && app?.enabled != true) {
                if (app == null) dao.save(top.yexkr.noticeguard.data.MonitoredApp(pkg, label))
                return@submit // Don't even read the extras for unmonitored apps.
            }
            val n = sbn.notification
            val extras = n.extras
            fun field(key: String) = extras.getCharSequence(key)?.toString().orEmpty().take(8192)
            val messaging = runCatching { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) }.getOrNull()
            val message = messaging?.messages?.lastOrNull()
            val group = messaging?.isGroupConversation == true || extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            posted(Incoming(pkg, label, sbn.key, sbn.postTime,
                field(Notification.EXTRA_TITLE), field(Notification.EXTRA_TEXT).ifBlank { message?.text?.toString().orEmpty().take(8192) },
                field(Notification.EXTRA_BIG_TEXT), if (own) "测试消息" else message?.person?.name?.toString(),
                n.shortcutId ?: messaging?.conversationTitle?.toString(), group,
                n.flags and Notification.FLAG_GROUP_SUMMARY != 0, own), reconnect)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        if (sbn.packageName != packageName) guard.submit { removed(sbn.packageName, sbn.key, sbn.postTime, reason) }
    }
}
