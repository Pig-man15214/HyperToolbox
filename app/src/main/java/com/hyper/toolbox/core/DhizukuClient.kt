package com.hyper.toolbox.core

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.IInterface
import com.hyper.toolbox.HyperApplication
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Dhizuku 官方客户端（io.github.iamr0s:Dhizuku-API）。
 *
 * 关键点：Dhizuku 的「应用管理」页只列出两类应用——
 *   ① Manifest 里声明了 com.rosan.dhizuku.permission.API 的；
 *   ② 曾经调用过 requestPermission()、在它数据库里留下记录的。
 * 所以必须真的引入官方 API 并发起一次授权请求才会被登记。
 *
 * 【v3 重要修复】绝不修改 Context.getSystemService() 返回的那个 DPM 单例。
 * 那个对象是全进程共享的，把它的 mService 换成 Dhizuku 代理后，
 * AdminBackend 的 isAdminActive() 也会走代理 → 明明激活了却显示「没了」；
 * 而且旧实现每 5 秒重新探测一次，第二次把「已被包装过的」binder 再包一层就失败，
 * Dhizuku 自己也跟着显示「没了」。
 *
 * 现在：用反射 new 一个**独立的** DevicePolicyManager 实例，只给它注入代理接口，
 * 全局单例保持原样；成功结果永久缓存，不再周期性重建。
 */
object DhizukuClient {

    private val ctx get() = HyperApplication.ctx

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    private var proxiedDpm: DevicePolicyManager? = null

    @Volatile
    private var cachedStatus: String = "尚未探测"

    fun init(): Boolean = try {
        Dhizuku.init(ctx)
    } catch (t: Throwable) {
        lastError = "init: ${t.javaClass.simpleName}: ${t.message}"
        false
    }

    fun isGranted(): Boolean = try {
        init() && Dhizuku.isPermissionGranted()
    } catch (t: Throwable) {
        lastError = "isPermissionGranted: ${t.javaClass.simpleName}: ${t.message}"
        false
    }

    fun ownerComponent(): ComponentName? = try {
        if (!init()) null else Dhizuku.getOwnerComponent(ctx) ?: Dhizuku.getOwnerComponent()
    } catch (t: Throwable) {
        null
    }

    /** IO 线程调用：做真实 IPC，结果存进缓存 */
    fun refreshStatus(): String {
        if (!init()) {
            cachedStatus = "Dhizuku 未就绪（未安装 / 未成为 Device Owner）：$lastError"
            return cachedStatus
        }
        val ver = try {
            "server v${Dhizuku.getVersionName()} (code ${Dhizuku.getVersionCode()})"
        } catch (t: Throwable) {
            "server 版本未知"
        }
        val owner = ownerComponent()?.flattenToShortString() ?: "未知"
        val granted = if (isGranted()) "已授权" else "未授权（点下方按钮申请）"
        cachedStatus = "Dhizuku $ver · owner=$owner · 本应用 $granted"
        return cachedStatus
    }

    /** 给 composition 用：O(1)，不做 IPC */
    fun statusCached(): String = cachedStatus

    /** 授权状态变化后调用，让下一次刷新重新构造代理 DPM */
    fun invalidate() {
        proxiedDpm = null
        lastError = ""
        com.hyper.toolbox.core.backends.DhizukuBackend.invalidate()
    }

    /** 发起授权请求：拉起 Dhizuku 的同意/拒绝对话框，并登记进「应用管理」。 */
    fun request(onResult: (Boolean, String) -> Unit) {
        if (!init()) {
            onResult(false, "Dhizuku 未就绪：$lastError\n先在 Dhizuku 里看到「已获得所有者权限」再回来。")
            return
        }
        if (isGranted()) {
            onResult(true, "本应用已获得 Dhizuku 授权，无需重复申请。")
            return
        }
        try {
            Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                override fun onRequestPermission(grantResult: Int) {
                    val ok = grantResult == PackageManager.PERMISSION_GRANTED
                    invalidate()
                    onResult(
                        ok,
                        if (ok) "✓ 已授权。现在可在 Dhizuku → 应用管理 里看到「满血工具箱」。\n" +
                            "再点「授予委托作用域」即可使用部分 DPM 能力，状态会在刷新后更新。"
                        else "✗ 授权被拒绝（或 15 秒内未操作超时）。可在 Dhizuku → 应用管理 里手动打开开关。"
                    )
                }
            })
        } catch (t: Throwable) {
            onResult(false, "requestPermission 失败：${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /** 标准 delegated scopes 字符串值（与 DevicePolicyManager.DELEGATION_* 一致）。 */
    private val SCOPES = arrayOf(
        "delegation-app-restrictions",
        "delegation-block-uninstall",
        "delegation-permission-grant",
        "delegation-package-access",
        "delegation-enable-system-app",
        "delegation-cert-install",
        "delegation-network-logging",
        "delegation-security-logging"
    )

    fun grantDelegatedScopes(): String {
        if (!init()) return "Dhizuku 未就绪：$lastError"
        if (!isGranted()) return "请先点「向 Dhizuku 申请授权」。"
        return try {
            Dhizuku.setDelegatedScopes(SCOPES)
            val got = Dhizuku.getDelegatedScopes().joinToString()
            invalidate()
            "✓ 已委托 ${SCOPES.size} 个作用域：$got\n" +
                "注意：委托只覆盖隐藏/挂起应用、禁止卸载、权限强授、应用限制等少数接口；" +
                "锁屏、擦除、用户限制、全局设置仍需完整 DO，请走 binder 代理路径。"
        } catch (t: Throwable) {
            "setDelegatedScopes 失败：${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** 【v27】只读诊断：当前实际生效的 delegated scopes，不申请、不改状态 */
    fun delegatedScopesText(): String {
        if (!init()) return "Dhizuku 未就绪：$lastError"
        return try {
            val got = Dhizuku.getDelegatedScopes().orEmpty()
            if (got.isEmpty()) "(空 —— setPackagesSuspended 需要 delegation-package-access)"
            else got.joinToString()
        } catch (t: Throwable) {
            "读取失败：${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** 【v28】当前代理 DPM 自报的包名，给诊断输出看 */
    @Volatile
    private var proxyPkg: String = "（尚未创建代理 DPM）"
    fun proxyContextPackage(): String = proxyPkg

    /**
     * 构造一个「独立」的、经 Dhizuku 转发 DO 调用的 DevicePolicyManager。
     *
     * 【v28 关键修复】必须用 **owner 包名的 Context** 来构造，不能用本应用 ctx。
     * AOSP 的 DevicePolicyManager 会把 `mContext.getPackageName()` 当作
     * `callingPackage` 显式塞进 IDevicePolicyManager 的 binder 调用；而经
     * `Dhizuku.binderWrapper` 转发后，系统服务看到的 `Binder.getCallingUid()`
     * 已经是 Dhizuku 进程的 uid（不是本应用）。两者不匹配，DPMS 直接抛
     * `SecurityException: Caller with uid 10410 is not com.hyper.toolbox.debug`。
     *
     * 这正是 Dhizuku-API 官方 README 的写法：
     *   `createPackageContext(Dhizuku.getOwnerComponent().packageName, CONTEXT_IGNORE_SECURITY)`
     * 再取 DPM。v26/v27 跳过了这步，用本应用 ctx 新建实例，所以隐藏/挂起/状态
     * 查询全部被拒；而 `isUninstallBlocked` 这类不校验 callingPackage 的能过。
     *
     * 这里仍保留「新建独立实例 + 注入代理接口」而非改字段，好处是不污染任何
     * 全局单例；把 ownerContext 作为构造参数传进去即可拿到正确的 mContext。
     */
    fun proxyDpm(): DevicePolicyManager? {
        proxiedDpm?.let { return it }
        if (!init() || !isGranted()) return null
        return try {
            HiddenApiBypass.setHiddenApiExemptions(
                "Landroid/app/admin/DevicePolicyManager",
                "Landroid/app/admin/IDevicePolicyManager",
                "Landroid/os/ServiceManager"
            )
            val sysDpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return null
            val field = sysDpm.javaClass.getDeclaredField("mService").apply { isAccessible = true }
            val current = field.get(sysDpm) as? IInterface ?: return null
            val wrapped: IBinder = Dhizuku.binderWrapper(current.asBinder()) ?: return null

            val idpmCls = Class.forName("android.app.admin.IDevicePolicyManager")
            val stub = Class.forName("android.app.admin.IDevicePolicyManager\$Stub")
            val asInterface = stub
                .getDeclaredMethod("asInterface", IBinder::class.java)
                .apply { isAccessible = true }
            val proxiedIface = asInterface.invoke(null, wrapped) ?: return null

            // owner 包名的 Context：让 DPM 自报 com.rosan.dhizuku，与转发后的 binder uid 一致
            val ownerPkg = runCatching {
                (Dhizuku.getOwnerComponent(ctx) ?: Dhizuku.getOwnerComponent())?.packageName
            }.getOrNull().orEmpty()
            val dpmCtx: Context = if (ownerPkg.isNotEmpty()) {
                runCatching {
                    ctx.createPackageContext(ownerPkg, Context.CONTEXT_IGNORE_SECURITY)
                }.getOrElse { e ->
                    lastError = "createPackageContext($ownerPkg) 失败：${e.message}（已退回本应用 ctx，可能出现 uid 不匹配）"
                    ctx
                }
            } else {
                lastError = "拿不到 Dhizuku owner 包名，已退回本应用 ctx（可能出现 uid 不匹配）"
                ctx
            }
            proxyPkg = runCatching { dpmCtx.packageName }.getOrNull() ?: ctx.packageName

            // AOSP 有 (Context, IDevicePolicyManager) 和 (Context, IDevicePolicyManager, boolean) 两种签名
            val ctor = runCatching {
                DevicePolicyManager::class.java
                    .getDeclaredConstructor(Context::class.java, idpmCls)
            }.getOrNull() ?: DevicePolicyManager::class.java
                .getDeclaredConstructor(Context::class.java, idpmCls, Boolean::class.javaPrimitiveType)
            ctor.isAccessible = true
            val isolated = if (ctor.parameterCount == 2) {
                ctor.newInstance(dpmCtx, proxiedIface) as DevicePolicyManager
            } else {
                ctor.newInstance(dpmCtx, proxiedIface, false) as DevicePolicyManager
            }

            proxiedDpm = isolated
            if (lastError.isEmpty()) lastError = ""
            isolated
        } catch (t: Throwable) {
            lastError = "binderWrapper: ${t.javaClass.simpleName}: ${t.message}"
            null
        }
    }
}
