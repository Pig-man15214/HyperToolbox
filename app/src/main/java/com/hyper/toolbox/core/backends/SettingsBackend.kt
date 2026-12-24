package com.hyper.toolbox.core.backends

import android.content.pm.PackageManager
import android.provider.Settings
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult

/**
 * secureKey 约定为 "table:key"，table ∈ secure / global / system。
 * WRITE_SECURE_SETTINGS 普通安装拿不到，只能 adb pm grant 或由 Shizuku 代劳；
 * 本后端只走 Settings Provider 的公开 putString，不做 content:// 绕过。
 */
object SettingsBackend : BackendHandler {

    override val kind: Backend = Backend.SETTINGS
    private val ctx get() = HyperApplication.ctx

    private fun hasSecure(): Boolean = try {
        ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") ==
            PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    override fun available(): Boolean = try {
        hasSecure() || Settings.System.canWrite(ctx)
    } catch (t: Throwable) {
        false
    }

    /**
     * 【v12】按命名空间做权限预检。
     * WRITE_SETTINGS 只覆盖 System 表；Global / Secure 必须要 WRITE_SECURE_SETTINGS。
     * 之前不预检，available() 因为 canWrite() 为 true 就判「可用」，
     * 结果 putString 直接抛 SecurityException 又被当成最终结果 —— 明明链里还有 Shizuku 却不试。
     */
    private fun canWriteTable(table: String): Boolean = when (table) {
        "system" -> hasSecure() || runCatching { Settings.System.canWrite(ctx) }.getOrDefault(false)
        "secure", "global" -> hasSecure()
        else -> false
    }

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        val spec = cap.secureKey ?: return ExecResult(false, "缺少 settings key", kind)
        val parts = spec.split(":", limit = 2)
        if (parts.size != 2) return ExecResult(false, "settings key 格式应为 table:key", kind)
        val (table, key) = parts
        val value = args["value"] ?: cap.params.firstOrNull { it.key == "value" }?.default.orEmpty()

        if (!canWriteTable(table)) {
            return ExecResult(
                false,
                "✗ SETTINGS 后端权限不足：$table:$key\n" +
                    (if (table == "system") "需要 WRITE_SETTINGS（「修改系统设置」开关）。"
                    else "需要 WRITE_SECURE_SETTINGS（signature|privileged|development，普通开关给不了）。\n" +
                        "可在「激活引导 → 修改系统设置」里用 Shizuku 一键 pm grant，\n" +
                        "或让执行器自动升级到 Shizuku 执行 `settings put $table $key $value`。"),
                kind
            )
        }

        return try {
            val cr = ctx.contentResolver
            val written = when (table) {
                "secure" -> Settings.Secure.putString(cr, key, value)
                "global" -> Settings.Global.putString(cr, key, value)
                "system" -> Settings.System.putString(cr, key, value)
                else -> return ExecResult(false, "未知表：$table", kind)
            }
            val readBack = when (table) {
                "secure" -> Settings.Secure.getString(cr, key)
                "global" -> Settings.Global.getString(cr, key)
                "system" -> Settings.System.getString(cr, key)
                else -> null
            }
            ExecResult(
                ok = written,
                output = "settings put $table $key $value\n" +
                    "写入返回：$written\n回读值：$readBack\n" +
                    if (!written) "失败原因通常是缺少 WRITE_SECURE_SETTINGS / WRITE_SETTINGS，或该 key 被系统列入保护名单。" else "",
                backend = kind
            )
        } catch (t: Throwable) {
            ExecResult(false, t.stackTraceToString(), kind)
        }
    }
}
