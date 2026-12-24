package com.hyper.toolbox.core.backends

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import com.hyper.toolbox.HyperApplication
import com.hyper.toolbox.core.Backend
import com.hyper.toolbox.core.BackendHandler
import com.hyper.toolbox.core.Capability
import com.hyper.toolbox.core.ExecResult
import com.hyper.toolbox.receivers.HyperDeviceAdminReceiver

/** Device Admin：能力最小的一层企业管理身份，只能做已声明的策略。 */
object AdminBackend : BackendHandler {

    override val kind: Backend = Backend.ADMIN
    private val ctx get() = HyperApplication.ctx
    private val admin: ComponentName get() = ComponentName(ctx, HyperDeviceAdminReceiver::class.java)
    private val dpm: DevicePolicyManager
        get() = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    override fun available(): Boolean = try { dpm.isAdminActive(admin) } catch (t: Throwable) { false }

    override suspend fun execute(cap: Capability, args: Map<String, String>): ExecResult {
        val a = cap.sdkAction ?: return ExecResult(false, "无设备管理动作", kind)
        return try {
            when (a) {
                "admin.lock" -> { dpm.lockNow(); ok("已立即锁屏") }
                "admin.wipe" -> {
                    dpm.wipeData(0)
                    ok("已下发擦除数据指令（该操作不可逆，仅用于你自己的测试设备）")
                }
                "admin.camera" -> {
                    val on = args["on"] == "true"
                    dpm.setCameraDisabled(admin, on)
                    ok("已${if (on) "禁用" else "恢复"}相机")
                }
                "admin.password" -> {
                    dpm.resetPassword(args["value"].orEmpty(), DevicePolicyManager.RESET_PASSWORD_REQUIRE_ENTRY)
                    ok("已下发重置密码请求（Android 8+ 通常只有 DO 能成功）")
                }
                "admin.pw_quality" -> {
                    dpm.setPasswordQuality(admin, DevicePolicyManager.PASSWORD_QUALITY_COMPLEX)
                    ok("已设置密码质量策略")
                }
                "admin.pw_length" -> {
                    val n = args["n"]?.toIntOrNull() ?: 6
                    dpm.setPasswordMinimumLength(admin, n)
                    ok("已设置最小密码长度 $n")
                }
                "admin.max_fail" -> {
                    val n = args["n"]?.toIntOrNull() ?: 10
                    dpm.setMaximumFailedPasswordsForWipe(admin, n)
                    ok("已设置失败 $n 次后擦除")
                }
                "admin.encrypt" -> {
                    ok("存储加密状态 = ${dpm.getStorageEncryptionStatus()}")
                }
                "admin.keyguard" -> {
                    dpm.setKeyguardDisabledFeatures(admin, DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_ALL)
                    ok("已设置锁屏功能限制")
                }
                else -> ExecResult(false, "未实现的设备管理动作：$a", kind)
            }
        } catch (t: Throwable) {
            ExecResult(false, t.stackTraceToString(), kind)
        }
    }

    private fun ok(msg: String) = ExecResult(true, "✓ $msg", kind)
}
