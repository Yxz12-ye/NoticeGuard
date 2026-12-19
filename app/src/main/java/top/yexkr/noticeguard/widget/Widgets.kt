package top.yexkr.noticeguard.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import top.yexkr.noticeguard.MainActivity
import top.yexkr.noticeguard.R
import top.yexkr.noticeguard.engine.*

class CounterReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = Counter() }
class ListReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = Messages() }
class Counter : GuardWidget(false)
class Messages : GuardWidget(true)

suspend fun refreshWidgets(context: Context) {
    Counter().updateAll(context)
    Messages().updateAll(context)
}

abstract class GuardWidget(private val wide: Boolean) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val pending = context.guard.dao.pending()
        val initial = context.guard.dao.active()
        provideContent {
            val records by pending.collectAsState(initial)
            val primary = ColorProvider(androidx.compose.ui.graphics.Color(context.getColor(R.color.brand)))
            val label = TextStyle(color = ColorProvider(androidx.compose.ui.graphics.Color(context.getColor(R.color.ink))), fontSize = 12.sp)
            val link = TextStyle(color = primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            val open = actionStartActivity<MainActivity>()
            fun read(key: Long) = actionSendBroadcast(Intent(context, CommandReceiver::class.java)
                .setAction(if (key == 0L) ALL else READ).setData(Uri.parse("guard://widget/$key")))
            Row(GlanceModifier.fillMaxSize().cornerRadius(20.dp).background(R.color.panel).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                Column(GlanceModifier.clickable(open).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(records.size.toString(), style = TextStyle(color = primary, fontSize = 22.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    if (LocalSize.current.height >= 62.dp) Text("待确认", style = label)
                }
                if (wide) {
                    Column(GlanceModifier.defaultWeight()) {
                        val rows = ((LocalSize.current.height.value - 8) / 21).toInt().coerceIn(1, 3)
                        if (records.isEmpty()) Text("暂无待确认消息", GlanceModifier.clickable(open), label)
                        records.take(rows).forEach { r ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${r.appLabel} · ${r.name}", GlanceModifier.defaultWeight().clickable(open), label, maxLines = 1)
                                Text("已读", GlanceModifier.clickable(read(r.id)).padding(horizontal = 6.dp, vertical = 2.dp), link)
                            }
                        }
                    }
                    if (records.isNotEmpty()) Text("全部已读", GlanceModifier.clickable(read(0)).padding(6.dp), link)
                }
            }
        }
    }
}
