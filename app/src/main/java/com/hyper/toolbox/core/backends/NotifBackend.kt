package com.hyper.toolbox.core.backends

import android.app.Notification
import android.os.Build
import android.service.notification.NotificationListenerService
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.receivers.HyperNotificationListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 通知使用权（NotificationListenerService）。
 *
 * 之前只在 Manifest 里声明了 service、在能力表里放了一条「跳授权页」，
 * 服务本身完全没接进 Engine——这正是被吐槽的点。现在它是独立的一层身份，
 * 授权后能读到所有通知的标题/正文/包名/key，也能取消、按包名批量清、
 * snooze、读排行与勿扰状态。所有内容只留在本进程内存里。
 */
object NotifBackend : BackendHandler {

    override val kind: Backend = Backend.NOTIF

    private val svc: HyperNotificationListener? get() = HyperNotificationListener.active

    override fun available(): Boolean = svc != null

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        val s = svc
            ?: return ExecResult(
                false,
                "通知监听服务未绑定。请到「设置 → 通知使用权」启用「满血工具箱」，" +
                    "或在能力库里执行「打开通知使用权设置页」。\n" +
                    "注意：Android 13+ 对侧载应用会限制直接跳该设置页，必要时需从系统设置手动进入。",
                kind
            )
        val pkg = args["pkg"].orEmpty()
        val key = args["key"].orEmpty()
        val id = args["id"]?.toIntOrNull() ?: -1
        val tag = args["tag"].orEmpty().ifBlank { null }
        val ms = args["ms"]?.toLongOrNull() ?: 60_000L
        val a = cap.sdkAction?.removePrefix("notif.") ?: "unknown"

        return try {
            val msg = when (a) {
                "list" -> {
                    val list = s.activeNotifications ?: emptyArray()
                    if (list.isEmpty()) "当前没有活跃通知（服务已连接）"
                    else buildString {
                        appendLine("活跃通知 ${list.size} 条：")
                        list.forEach { n ->
                            val e = n.notification.extras
                            val t = e.getCharSequence(Notification.EXTRA_TITLE) ?: ""
                            val b = e.getCharSequence(Notification.EXTRA_TEXT) ?: ""
                            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                                .format(Date(n.postTime))
                            appendLine("• ${n.packageName}  id=${n.id} tag=${n.tag} $time")
                            appendLine("  $t | $b")
                            appendLine("  key=${n.key} ongoing=${n.isOngoing} clearable=${n.isClearable}")
                        }
                    }
                }
                "recent" -> {
                    val r = HyperNotificationListener.recent
                    if (r.isEmpty()) "暂无通知事件（服务刚连接，或尚未收到通知）"
                    else "最近 ${r.size} 条通知事件（含已消失的）：\n" + r.take(60).joinToString("\n")
                }
                "clear_log" -> { HyperNotificationListener.clear(); "已清空本地通知事件日志" }
                "cancel" -> {
                    if (pkg.isBlank() || id < 0) "需要参数 pkg 和 id（tag 可留空）"
                    else { s.cancelNotification(pkg, tag, id); "✓ 已取消 $pkg id=$id tag=$tag" }
                }
                "cancel_key" -> {
                    if (key.isBlank()) "需要参数 key（可从「读取活跃通知」里复制）"
                    else { s.cancelNotification(key); "✓ 已按 key 取消：$key" }
                }
                "cancel_pkg" -> {
                    if (pkg.isBlank()) "需要参数 pkg"
                    else {
                        val list = s.activeNotifications?.filter { it.packageName == pkg } ?: emptyList()
                        list.forEach { s.cancelNotification(it.packageName, it.tag, it.id) }
                        "✓ 已取消 $pkg 的 ${list.size} 条通知"
                    }
                }
                "cancel_all" -> { s.cancelAllNotifications(); "✓ 已清除所有可清除的通知（ongoing 不受影响）" }
                "snooze" -> {
                    if (Build.VERSION.SDK_INT < 26) "snoozeNotification 需要 Android 8+"
                    else if (key.isBlank()) "需要参数 key"
                    else { s.snoozeNotification(key, ms); "✓ 已隐藏（延后 ${ms}ms）：$key" }
                }
                "ranking" -> {
                    val map = s.currentRanking ?: return ExecResult(false, "RankingMap 不可用", kind)
                    buildString {
                        appendLine("当前通知排行：")
                        (s.activeNotifications ?: emptyArray()).forEach { n ->
                            val r = NotificationListenerService.Ranking()
                            if (map.getRanking(n.key, r)) {
                                appendLine("• ${n.packageName} key=${n.key} importance=${r.importance} " +
                                    "matchesFilter=${r.matchesInterruptionFilter()} isAmbient=${r.isAmbient}")
                            }
                        }
                    }
                }
                "filter" -> "当前勿扰过滤 = ${s.currentInterruptionFilter}\n" +
                    "(0=UNKNOWN 1=ALL 2=PRIORITY 3=NONE 4=ALARMS)；listenerHints = ${s.currentListenerHints}"
                "hints" -> {
                    val on = args["on"] != "false"
                    val h = if (on) NotificationListenerService.HINT_HOST_DISABLE_NOTIFICATION_EFFECTS else 0
                    s.requestListenerHints(h)
                    "已设置 listenerHints=$h（${if (on) "抑制通知声/振动" else "恢复正常"}）"
                }
                "rebind" -> s.rebindSelf()
                else -> return ExecResult(false, "未实现的通知动作：$a", kind)
            }
            ExecResult(true, "✓ [通知使用权] $msg", kind)
        } catch (t: Throwable) {
            ExecResult(
                false,
                "通知接口调用失败：${t.javaClass.simpleName}: ${t.message}\n" +
                    t.stackTraceToString().take(1500),
                kind
            )
        }
    }
}
