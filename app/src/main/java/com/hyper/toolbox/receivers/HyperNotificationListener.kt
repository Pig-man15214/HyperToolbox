package com.hyper.toolbox.receivers

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 通知使用权需用户在「设置 → 通知使用权」里手动授权。
 * 授权后系统会绑定这个服务，此时才允许调用 getActiveNotifications /
 * cancelNotification / snoozeNotification 等接口。
 *
 * 全部内容只留在本进程内存环形缓冲区里，不写文件、不上传。
 * 这个权限能读到验证码和聊天预览，只在你自己的设备上给自己用。
 */
class HyperNotificationListener : NotificationListenerService() {

    /** v39：结构化历史记录，给「按应用筛选的通知历史」页用 */
    data class Record(
        val time: Long,
        val pkg: String,
        val kind: String,
        val title: String,
        val body: String,
        val key: String,
        val id: Int
    )

    companion object {
        @Volatile
        var active: HyperNotificationListener? = null
            private set

        private val ring = ArrayDeque<String>()
        private val records = ArrayDeque<Record>()
        private val MAX = 200

        val recent: List<String> get() = synchronized(ring) { ring.toList() }
        val history: List<Record> get() = synchronized(records) { records.toList() }

        val appNames: Set<String>
            get() = synchronized(records) { records.map { it.pkg }.toSet() }

        @Synchronized
        fun push(s: String) {
            val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            ring.addFirst("$t  $s")
            while (ring.size > MAX) ring.removeLast()
        }

        private fun pushRecord(r: Record) {
            synchronized(records) {
                records.addFirst(r)
                while (records.size > MAX) records.removeLast()
            }
        }

        fun byApp(pkg: String): List<Record> = synchronized(records) {
            if (pkg.isBlank()) records.toList() else records.filter { it.pkg == pkg }
        }

        fun recordText(): String = synchronized(records) {
            if (records.isEmpty()) "（暂无通知记录；需先在系统设置里授予「通知使用权」）"
            else buildString {
                appendLine("共 ${records.size} 条（内存环形缓冲，最多 $MAX 条，重启清空）")
                val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                records.forEach { r ->
                    appendLine("${fmt.format(Date(r.time))}  ${r.kind.padEnd(7)}  ${r.pkg}")
                    appendLine("    ${r.title} | ${r.body}")
                }
            }.trimEnd()
        }

        fun clear() {
            synchronized(ring) { ring.clear() }
            synchronized(records) { records.clear() }
        }

        fun text(n: Notification): String {
            val e = n.extras
            val title = e.getCharSequence(Notification.EXTRA_TITLE) ?: ""
            val body = e.getCharSequence(Notification.EXTRA_TEXT) ?: ""
            val big = e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ""
            return "$title | ${if (big.isNotBlank()) big else body}"
        }

        fun splitText(n: Notification): Pair<String, String> {
            val e = n.extras
            val title = (e.getCharSequence(Notification.EXTRA_TITLE) ?: "").toString()
            val body = (e.getCharSequence(Notification.EXTRA_TEXT) ?: "").toString()
            val big = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: "").toString()
            return title to if (big.isNotBlank()) big else body
        }
    }

    override fun onListenerConnected() {
        active = this
        push("监听已连接（系统已绑定通知使用权）")
        // v43 保活第三级：系统自动重绑本服务时，若耗电记录还在就就地恢复采样
        com.hyper.toolbox.core.SceneKeepAlive.resumeIfNeeded(this)
    }

    override fun onListenerDisconnected() {
        push("监听已断开")
        active = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val (title, body) = splitText(sbn.notification)
        push("POST  ${sbn.packageName}  id=${sbn.id} tag=${sbn.tag} key=${sbn.key}\n       ${text(sbn.notification)}")
        pushRecord(
            Record(
                time = sbn.postTime, pkg = sbn.packageName ?: "?", kind = "POST",
                title = title, body = body, key = sbn.key ?: "", id = sbn.id
            )
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        onNotificationPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        push("REMOVE  ${sbn.packageName}  id=${sbn.id} key=${sbn.key}")
        pushRecord(
            Record(
                time = System.currentTimeMillis(), pkg = sbn.packageName ?: "?",
                kind = "REMOVE", title = "通知被移除", body = "id=${sbn.id} key=${sbn.key}",
                key = sbn.key ?: "", id = sbn.id
            )
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        sbn ?: return
        push("REMOVE(${reason})  ${sbn.packageName}  id=${sbn.id} key=${sbn.key}")
    }

    override fun onNotificationChannelModified(pkg: String?, user: android.os.UserHandle?, channel: android.app.NotificationChannel?, modificationType: Int) {
        push("CHANNEL  pkg=$pkg channel=${channel?.id} type=$modificationType")
    }

    override fun onNotificationChannelGroupModified(pkg: String?, user: android.os.UserHandle?, group: android.app.NotificationChannelGroup?, modificationType: Int) {
        push("CHANNEL_GROUP  pkg=$pkg group=${group?.id} type=$modificationType")
    }

    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        push("INTERRUPTION_FILTER  $interruptionFilter")
    }

    override fun onListenerHintsChanged(hints: Int) {
        push("LISTENER_HINTS  $hints")
    }

    /** 系统解绑后重新请求绑定（例如权限被关又打开） */
    fun rebindSelf(): String = try {
        if (Build.VERSION.SDK_INT >= 24) {
            requestRebind(ComponentName(this, HyperNotificationListener::class.java))
            "✓ 已请求系统重新绑定通知监听服务"
        } else {
            "requestRebind 需要 Android 7+"
        }
    } catch (t: Throwable) {
        "requestRebind 失败：${t.message}"
    }
}
