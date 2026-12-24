package com.hyper.toolbox.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * v52：Root 环境检测（**纯只读启发式**）。
 *
 * 设计前提（承接 v51 台账「检测好啊，也可以」）：
 *  - 本模块只回答「这台设备上有没有 root / 临时 root 留下的痕迹」，
 *    **不获取 root、不触发提权、不写任何系统状态、不做反检测/隐藏**。
 *  - 「获取 root」与「使用 root」解耦：工具箱 Root 身份层只调用设备上已存在的 su；
 *    这里只观测 su / 管理器 / 内核模块 / 属性 / 挂载等痕迹。
 *  - 覆盖两条路径：常驻 root（Magisk / KernelSU / APatch / SuperSU …）
 *    与临时 root（一次性内核提权链留下的 /dev/df、dfroot.ko、SELinux permissive、
 *    ksud late-load、dmesg 里的 adopt / vr / probe 日志）。
 *  - 启发式检测：命中 ≠ 一定 root（工程机 / userdebug 也会命中部分项），
 *    未命中 ≠ 一定没 root（Shamiko / Zygisk 隐藏、KernelSU 隐藏模式能绕开一部分）。
 *
 * v53 口径修正：**默认只走 Shizuku shell(2000)，绝不升级 Root**。
 *   理由：若已给 Root 再检测「有没有 root」是同义反复（su / /data/adb 必然命中）；
 *   而靠 Root 才能跑的检测页，等于「用被检测对象证明被检测对象」。
 *   本页回答的是「以当前身份能看到哪些痕迹」，不是「设备有没有 root」。
 *   另有手动「Root 视角复核」入口，仅用于核对隐藏 / 挂载状态，不作为判定依据。
 *
 * 执行方式：所有 shell 项合成**一条**脚本一次跑完（每条输出用块标记隔离），
 * 避免 200 次 binder；SDK 项在本地 Kotlin 直接算，不依赖任何高权限。
 */
object RootCheck {

    enum class Kind(val label: String) {
        PERM("常驻 root"), TEMP("临时 root"), BOTH("通用"), ENV("环境完整性")
    }

    enum class Rule { EXISTS, NONEMPTY, CONTAINS, EQUALS, ZERO, NOT_ZERO, INFO }
    enum class State(val label: String) { HIT("命中"), MISS("未命中"), UNKNOWN("受限/无法判定"), INFO("信息") }

    data class Def(
        val id: String,
        val cat: String,
        val title: String,
        val kind: Kind,
        val rule: Rule,
        val arg: String = "",
        val probe: String = "",
        val sdk: Boolean = false,
        val hint: String = ""
    )

    data class Row(val def: Def, val raw: String, val state: State)

    // ---------------- 分类名 ----------------
    private const val C_SU = "su 可执行文件"
    private const val C_APPS = "Root 管理器 / 隐藏工具"
    private const val C_FILES = "痕迹文件与目录"
    private const val C_PROPS = "系统属性"
    private const val C_MOUNT = "挂载与分区"
    private const val C_PROC = "进程与守护"
    private const val C_AVB = "SELinux / AVB / 启动状态"
    private const val C_KERN = "内核与内核模块"
    private const val C_HOOK = "Hook 框架 / 注入 / 调试"
    private const val C_TEMP = "临时 root 专属痕迹"
    private const val C_PRIV = "权限越界与可写性"
    private const val C_SELF = "本应用自身环境"

    private fun exists(id: String, cat: String, title: String, kind: Kind, path: String, hint: String = "") =
        Def(id, cat, title, kind, Rule.EXISTS, probe = "test -e '$path' && echo '$path'", hint = hint)

    private fun pkg(id: String, cat: String, title: String, kind: Kind, p: String) =
        Def(id, cat, title, kind, Rule.EXISTS, probe = "pm path '$p' 2>/dev/null | head -1")

    private fun prop(id: String, cat: String, title: String, kind: Kind, key: String, rule: Rule, arg: String = "") =
        Def(id, cat, title, kind, rule, arg, probe = "getprop '$key' 2>/dev/null")

    private fun grep(id: String, cat: String, title: String, kind: Kind, pattern: String, file: String) =
        Def(id, cat, title, kind, Rule.EXISTS, probe = "grep -iE '$pattern' '$file' 2>/dev/null | head -3")

    // ---------------- 检测项清单 ----------------
    val all: List<Def> = buildList {

        // ===== A. su 可执行文件（20 个路径 + 3 个可执行性探测） =====
        val suPaths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su",
            "/product/bin/su", "/system_ext/bin/su", "/odm/bin/su", "/data/local/bin/su",
            "/data/local/xbin/su", "/data/local/tmp/su", "/data/adb/su", "/su/bin/su",
            "/system/sbin/su", "/sbin/.magisk/su", "/debug_ramdisk/su", "/dev/su",
            "/cache/su", "/system/bin/.su", "/system/usr/su",
            "/apex/com.android.runtime/bin/su"
        )
        suPaths.forEachIndexed { i, p ->
            add(exists("su.path.$i", C_SU, "su 路径：$p", Kind.PERM, p,
                "存在即命中；常驻 root 的常见落点，隐藏方案可能改名或挂载覆盖"))
        }
        add(Def("su.which", C_SU, "PATH 中能找到 su（which）", Kind.PERM, Rule.EXISTS,
            probe = "command -v su 2>/dev/null"))
        add(Def("su.version", C_SU, "su -v 能回显版本", Kind.PERM, Rule.NONEMPTY,
            probe = "su -v 2>/dev/null | head -1"))
        add(Def("su.version_long", C_SU, "su --version 能回显版本", Kind.PERM, Rule.NONEMPTY,
            probe = "su --version 2>/dev/null | head -1"))

        // ===== B. Root 管理器 / 隐藏工具包名（26 个） =====
        val rootApps = listOf(
            "com.topjohnwu.magisk", "eu.chainfire.supersu", "com.koushikdutta.superuser",
            "com.noshufou.android.su", "com.thirdparty.superuser", "com.yellowes.su",
            "me.weishu.kernelsu", "com.kernelsu", "com.kernelsu.next", "me.bmax.apatch",
            "com.baka.su", "com.kow.su", "com.rifsmedia.kernelsu", "df.root",
            "com.devadvance.rootcloak", "com.devadvance.rootcloakplus",
            "com.amphoras.hidemyroot", "com.forme.tools.root",
            "de.robv.android.xposed.installer", "org.lsposed.manager",
            "io.github.lsposed.manager", "com.solohsu.android.edxp.manager",
            "com.elderdrivers.riru.xposed", "com.saurik.substrate",
            "com.rosan.dhizuku", "me.weishu.kernelsu.debug"
        )
        rootApps.forEachIndexed { i, p ->
            add(pkg("app.$i", C_APPS, "已安装：$p", if (p == "df.root") Kind.TEMP else Kind.PERM, p))
        }

        // ===== C. 痕迹文件与目录（35 个） =====
        val traces = listOf(
            "/data/adb/magisk", "/data/adb/magisk.db", "/data/adb/modules",
            "/data/adb/post-fs-data.d", "/data/adb/service.d", "/data/adb/ksu",
            "/data/adb/ksud", "/data/adb/ksu/modules", "/data/adb/ap",
            "/data/adb/apatch", "/data/adb/su", "/data/adb/magisk.img",
            "/data/magisk.img", "/cache/magisk.log", "/cache/.magisk",
            "/dev/.magisk", "/sbin/.magisk", "/debug_ramdisk/.magisk",
            "/system/etc/init/magisk.rc", "/system/addon.d/99-magisk.sh",
            "/data/adb/boot_count", "/data/adb/ksu/bin/ksud", "/data/adb/modules_update",
            "/data/adb/magisk/busybox", "/data/local/tmp/magisk",
            "/data/local/tmp/ksud", "/data/local/tmp/dfroot",
            "/data/adb/shamiko", "/data/adb/modules/shamiko", "/data/adb/zygisk",
            "/system/lib/libmagisk.so", "/data/user_de/0/df.root",
            "/sdcard/Download/DirtyFrag", "/data/adb/ksu/profile"
        )
        traces.forEachIndexed { i, p ->
            add(exists("trace.$i", C_FILES, "痕迹路径：$p",
                if (p.contains("dfroot") || p.contains("df.root") || p.contains("DirtyFrag")) Kind.TEMP else Kind.PERM, p))
        }

        // ===== D. 系统属性（22 个） =====
        add(prop("prop.secure", C_PROPS, "ro.secure = 0", Kind.BOTH, "ro.secure", Rule.EQUALS, "0"))
        add(prop("prop.debuggable", C_PROPS, "ro.debuggable = 1", Kind.BOTH, "ro.debuggable", Rule.EQUALS, "1"))
        add(prop("prop.adb_root", C_PROPS, "service.adb.root = 1", Kind.BOTH, "service.adb.root", Rule.EQUALS, "1"))
        add(prop("prop.build_type", C_PROPS, "ro.build.type = eng/userdebug", Kind.BOTH, "ro.build.type", Rule.CONTAINS, "eng,userdebug"))
        add(prop("prop.build_tags", C_PROPS, "ro.build.tags = test-keys", Kind.BOTH, "ro.build.tags", Rule.CONTAINS, "test-keys"))
        add(prop("prop.build_selinux", C_PROPS, "ro.build.selinux 有值（应为空）", Kind.ENV, "ro.build.selinux", Rule.NONEMPTY))
        add(prop("prop.veritymode", C_PROPS, "ro.boot.veritymode = disabled", Kind.BOTH, "ro.boot.veritymode", Rule.CONTAINS, "disabled,enforcing=0"))
        add(prop("prop.vbmeta_state", C_PROPS, "ro.boot.vbmeta.device_state = unlocked", Kind.BOTH,
            "ro.boot.vbmeta.device_state", Rule.CONTAINS, "unlocked"))
        add(prop("prop.flash_locked", C_PROPS, "ro.boot.flash.locked = 0", Kind.BOTH, "ro.boot.flash.locked", Rule.EQUALS, "0"))
        add(prop("prop.verifiedboot", C_PROPS, "ro.boot.verifiedbootstate = orange/red", Kind.BOTH,
            "ro.boot.verifiedbootstate", Rule.CONTAINS, "orange,red,yellow"))
        add(prop("prop.oem_unlock", C_PROPS, "sys.oem_unlock_allowed = 1", Kind.BOTH, "sys.oem_unlock_allowed", Rule.EQUALS, "1"))
        add(prop("prop.magisk_ver", C_PROPS, "magisk.version 有值", Kind.PERM, "magisk.version", Rule.NONEMPTY))
        add(prop("prop.ksu_ver", C_PROPS, "ksu.version 有值", Kind.PERM, "ksu.version", Rule.NONEMPTY))
        add(prop("prop.qemu", C_PROPS, "ro.kernel.qemu = 1（模拟器）", Kind.ENV, "ro.kernel.qemu", Rule.EQUALS, "1"))
        add(prop("prop.mock_loc", C_PROPS, "ro.allow.mock.location = 1", Kind.ENV, "ro.allow.mock.location", Rule.EQUALS, "1"))
        add(prop("prop.svc_magisk", C_PROPS, "init.svc.magisk_service 有值", Kind.PERM, "init.svc.magisk_service", Rule.NONEMPTY))
        add(prop("prop.svc_ksud", C_PROPS, "init.svc.ksud 有值", Kind.PERM, "init.svc.ksud", Rule.NONEMPTY))
        add(prop("prop.vbmeta_avb", C_PROPS, "ro.boot.vbmeta.avb_version（只读展示）", Kind.ENV, "ro.boot.vbmeta.avb_version", Rule.NONEMPTY))
        add(prop("prop.flavor", C_PROPS, "ro.build.flavor（只读展示）", Kind.ENV, "ro.build.flavor", Rule.NONEMPTY))
        add(prop("prop.hardware", C_PROPS, "ro.hardware（只读展示）", Kind.ENV, "ro.hardware", Rule.NONEMPTY))
        add(prop("prop.persist_root", C_PROPS, "persist.sys.root 有值", Kind.BOTH, "persist.sys.root", Rule.NONEMPTY))
        add(prop("prop.boot_slot", C_PROPS, "ro.boot.slot_suffix（只读展示）", Kind.ENV, "ro.boot.slot_suffix", Rule.NONEMPTY))

        // ===== E. 挂载与分区（12 个） =====
        add(grep("mount.magisk", C_MOUNT, "/proc/mounts 含 magisk", Kind.PERM, "magisk", "/proc/mounts"))
        add(grep("mount.ksu", C_MOUNT, "/proc/mounts 含 ksu / apatch", Kind.PERM, "ksu|apatch", "/proc/mounts"))
        add(grep("mount.overlay", C_MOUNT, "/proc/mounts 含 overlay（system 覆盖）", Kind.BOTH, "overlay", "/proc/mounts"))
        add(grep("mount.adb", C_MOUNT, "/proc/mounts 含 /data/adb", Kind.PERM, "/data/adb", "/proc/mounts"))
        add(grep("mount.debug_ramdisk", C_MOUNT, "/proc/mounts 含 debug_ramdisk", Kind.PERM, "debug_ramdisk", "/proc/mounts"))
        add(grep("mount.system_rw", C_MOUNT, "/proc/mounts 里 /system 为 rw", Kind.BOTH, "/system .*rw", "/proc/mounts"))
        add(grep("mountinfo.overlay", C_MOUNT, "mountinfo 含 overlay", Kind.BOTH, "overlay", "/proc/self/mountinfo"))
        add(grep("mount.tmpfs_sbin", C_MOUNT, "/sbin 被挂载为 tmpfs", Kind.PERM, "/sbin.*tmpfs", "/proc/mounts"))
        add(Def("mount.list", C_MOUNT, "完整挂载表（只读展示，前 8 行）", Kind.ENV, Rule.INFO,
            probe = "grep -c '' /proc/mounts 2>/dev/null; head -8 /proc/mounts 2>/dev/null"))
        add(Def("mount.system_writable", C_MOUNT, "/system 目录可写（只读 test，不写入）", Kind.BOTH, Rule.EXISTS,
            probe = "test -w /system && echo '/system writable'"))
        add(Def("mount.vendor_writable", C_MOUNT, "/vendor 目录可写（只读 test）", Kind.BOTH, Rule.EXISTS,
            probe = "test -w /vendor && echo '/vendor writable'"))
        add(Def("mount.dmverity", C_MOUNT, "dm-verity 状态（dmesg 片段）", Kind.ENV, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'dm-verity|verity' | head -3"))

        // ===== F. 进程与守护（12 个） =====
        val procs = listOf(
            "magiskd" to Kind.PERM, "ksud" to Kind.PERM, "ksuinit" to Kind.PERM,
            "apatchd" to Kind.PERM, "zygiskd" to Kind.PERM, "magiskpolicy" to Kind.PERM,
            "frida-server" to Kind.ENV, "gum-js-loop" to Kind.ENV, "gdbserver" to Kind.ENV,
            "su" to Kind.BOTH, "lsposed" to Kind.ENV, "shamiko" to Kind.PERM
        )
        procs.forEachIndexed { i, (n, k) ->
            add(Def("proc.$i", C_PROC, "进程名命中：$n", k, Rule.EXISTS,
                probe = "ps -A 2>/dev/null | grep -iE '$n' | grep -v grep | head -2"))
        }

        // ===== G. SELinux / AVB / 启动状态（10 个） =====
        add(Def("avb.getenforce", C_AVB, "getenforce = Permissive", Kind.BOTH, Rule.CONTAINS, "permissive",
            probe = "getenforce 2>/dev/null"))
        add(Def("avb.enforce_node", C_AVB, "/sys/fs/selinux/enforce = 0", Kind.BOTH, Rule.EQUALS, "0",
            probe = "cat /sys/fs/selinux/enforce 2>/dev/null"))
        add(grep("avb.cmdline_state", C_AVB, "cmdline 含 verifiedbootstate=orange/unlocked", Kind.BOTH,
            "verifiedbootstate=(orange|yellow|red)|androidboot.flash.locked=0", "/proc/cmdline"))
        add(grep("avb.cmdline_vbmeta", C_AVB, "cmdline 含 vbmeta.device_state=unlocked", Kind.BOTH,
            "vbmeta.device_state=unlocked", "/proc/cmdline"))
        add(grep("avb.cmdline_verity", C_AVB, "cmdline 含 dm_verity=disable", Kind.BOTH,
            "dm_verity=disable|androidboot.veritymode=disabled", "/proc/cmdline"))
        add(Def("avb.policy_readable", C_AVB, "/sys/fs/selinux/policy 可读（策略可导出）", Kind.ENV, Rule.EXISTS,
            probe = "test -r /sys/fs/selinux/policy && echo 'policy readable'"))
        add(Def("avb.dmesg_avb", C_AVB, "dmesg 含 AVB / vbmeta 校验失败", Kind.BOTH, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'avb|vbmeta' | head -3"))
        add(Def("avb.module_dmverity", C_AVB, "/sys/module/dm_verity 存在", Kind.ENV, Rule.EXISTS,
            probe = "test -d /sys/module/dm_verity && echo 'dm_verity module'"))
        add(Def("avb.cmdline_full", C_AVB, "/proc/cmdline 全文（只读展示）", Kind.ENV, Rule.INFO,
            probe = "cat /proc/cmdline 2>/dev/null | head -c 240"))
        add(Def("avb.dmesg_restrict", C_AVB, "/proc/sys/kernel/dmesg_restrict = 0（内核日志可读）", Kind.ENV, Rule.EQUALS, "0",
            probe = "cat /proc/sys/kernel/dmesg_restrict 2>/dev/null"))

        // ===== H. 内核与内核模块（14 个） =====
        add(Def("kern.kptr", C_KERN, "kptr_restrict = 0（内核符号地址可读）", Kind.BOTH, Rule.EQUALS, "0",
            probe = "cat /proc/sys/kernel/kptr_restrict 2>/dev/null"))
        add(grep("kern.kallsyms_root", C_KERN, "/proc/kallsyms 含 ksu / magisk / dfroot 符号", Kind.BOTH,
            "ksu|magisk|dfroot|ksud", "/proc/kallsyms"))
        add(Def("kern.version", C_KERN, "/proc/version（只读展示）", Kind.ENV, Rule.INFO,
            probe = "cat /proc/version 2>/dev/null | head -1"))
        add(Def("kern.config_gz", C_KERN, "/proc/config.gz 存在（内核配置可导出）", Kind.ENV, Rule.EXISTS,
            probe = "test -e /proc/config.gz && echo 'config.gz'"))
        add(Def("kern.module_list", C_KERN, "/sys/module 下模块名（只读展示，前 12）", Kind.ENV, Rule.INFO,
            probe = "ls /sys/module 2>/dev/null | head -12"))
        add(Def("kern.module_dfroot", C_KERN, "/sys/module/dfroot 存在（内核模块已加载）", Kind.TEMP, Rule.EXISTS,
            probe = "test -d /sys/module/dfroot && echo 'dfroot loaded'"))
        add(Def("kern.lsmod", C_KERN, "lsmod 输出（只读展示，前 8 行）", Kind.ENV, Rule.INFO,
            probe = "lsmod 2>/dev/null | head -8"))
        add(Def("kern.dmesg_insmod", C_KERN, "dmesg 含 insmod / module 加载记录", Kind.BOTH, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'insmod|module .*load|version magic' | head -3"))
        add(Def("kern.tracing", C_KERN, "/sys/kernel/tracing 可读（tracepoint 可观测）", Kind.ENV, Rule.EXISTS,
            probe = "test -r /sys/kernel/tracing/available_events && echo 'tracing readable'"))
        add(Def("kern.sysexit_sym", C_KERN, "kallsyms 可见 __tracepoint_sys_exit", Kind.TEMP, Rule.EXISTS,
            probe = "grep -iE '__tracepoint_sys_exit' /proc/kallsyms 2>/dev/null | head -1"))
        add(Def("kern.boot_image", C_KERN, "/proc/version 含 vivo / 定制内核标记", Kind.ENV, Rule.CONTAINS, "vivo,preempt",
            probe = "cat /proc/version 2>/dev/null"))
        add(Def("kern.ko_vendor", C_KERN, "/vendor/lib/modules 里存在可疑 .ko", Kind.TEMP, Rule.EXISTS,
            probe = "ls /vendor/lib/modules 2>/dev/null | grep -iE 'dfroot|ksu|magisk' | head -3"))
        add(Def("kern.sysfs_modules", C_KERN, "/sys/module 下含 dfroot / ksu 名", Kind.BOTH, Rule.EXISTS,
            probe = "ls /sys/module 2>/dev/null | grep -iE 'dfroot|ksu|magisk' | head -3"))
        add(Def("kern.dmesg_full_tail", C_KERN, "dmesg 末尾（只读展示，前 6 行）", Kind.ENV, Rule.INFO,
            probe = "dmesg 2>/dev/null | tail -6"))

        // ===== I. Hook 框架 / 注入 / 调试（12 个） =====
        add(Def("hook.ld_preload", C_HOOK, "LD_PRELOAD 非空", Kind.ENV, Rule.EXISTS,
            probe = "printenv LD_PRELOAD 2>/dev/null"))
        add(Def("hook.ld_library", C_HOOK, "LD_LIBRARY_PATH 非空", Kind.ENV, Rule.EXISTS,
            probe = "printenv LD_LIBRARY_PATH 2>/dev/null"))
        add(grep("hook.xposed_jar", C_HOOK, "/system/framework/XposedBridge.jar 存在", Kind.ENV,
            "xposed", "/system/framework"))
        add(Def("hook.riru", C_HOOK, "/system/lib64/libriruloader.so 存在", Kind.PERM, Rule.EXISTS,
            probe = "test -e /system/lib64/libriruloader.so && echo 'riru'"))
        add(Def("hook.xposed_lib", C_HOOK, "/system/lib64/libxposed.so 存在", Kind.ENV, Rule.EXISTS,
            probe = "test -e /system/lib64/libxposed.so && echo 'xposed lib'"))
        add(Def("hook.frida_port", C_HOOK, "27042 端口被监听（Frida 默认）", Kind.ENV, Rule.EXISTS,
            probe = "ss -ltn 2>/dev/null | grep ':27042' | head -2; netstat -ltn 2>/dev/null | grep ':27042' | head -2"))
        add(Def("hook.frida_bin", C_HOOK, "/data/local/tmp 下 frida-server / re.frida.server", Kind.ENV, Rule.EXISTS,
            probe = "ls /data/local/tmp 2>/dev/null | grep -iE 'frida|gadget|gum' | head -3"))
        add(Def("hook.ptrace_scope", C_HOOK, "ptrace_scope = 0（允许任意附加）", Kind.ENV, Rule.EQUALS, "0",
            probe = "cat /proc/sys/kernel/yama/ptrace_scope 2>/dev/null"))
        add(grep("hook.maps", C_HOOK, "/proc/self/maps 含 frida / lsposed / riru / magisk", Kind.ENV,
            "frida|gum-js|lsposed|riru|magisk|xposed", "/proc/self/maps"))
        add(Def("hook.tracerpid", C_HOOK, "/proc/self/status TracerPid 非 0", Kind.ENV, Rule.EXISTS,
            probe = "grep -iE 'TracerPid:[[:space:]]*[1-9]' /proc/self/status 2>/dev/null | head -1"))
        add(Def("hook.native_bridge", C_HOOK, "ro.dalvik.vm.native.bridge 非空（NativeBridge 注入）", Kind.ENV, Rule.NONEMPTY,
            probe = "getprop ro.dalvik.vm.native.bridge 2>/dev/null"))
        add(Def("hook.substrate", C_HOOK, "/data/app 下含 substrate / xposed 包目录", Kind.ENV, Rule.EXISTS,
            probe = "ls /data/app 2>/dev/null | grep -iE 'substrate|xposed|lsposed' | head -3"))

        // ===== J. 临时 root 专属痕迹（18 个，呼应 Kc / DirtyFrag 反编译报告） =====
        add(exists("tmp.dev_df", C_TEMP, "一次性锁 /dev/df 存在", Kind.TEMP, "/dev/df"))
        add(exists("tmp.dev_dfm6", C_TEMP, "/dev/dfm6 存在（Kc 判定「已 root」的节点）", Kind.TEMP, "/dev/dfm6"))
        add(exists("tmp.ko_local", C_TEMP, "/data/local/tmp/dfroot.ko / vivo_dfroot.ko", Kind.TEMP,
            "/data/local/tmp/dfroot.ko"))
        add(exists("tmp.so_dfroot", C_TEMP, "/data/local/tmp/libdfroot.so", Kind.TEMP, "/data/local/tmp/libdfroot.so"))
        add(exists("tmp.so_vrext", C_TEMP, "/data/local/tmp/libvrext.so（偏移解析库残留）", Kind.TEMP,
            "/data/local/tmp/libvrext.so"))
        add(exists("tmp.ko_vendor", C_TEMP, "/vendor/lib/modules/dfroot.ko", Kind.TEMP, "/vendor/lib/modules/dfroot.ko"))
        add(exists("tmp.dmesg_file", C_TEMP, "/sdcard/Download/DirtyFrag/dmesg1.txt", Kind.TEMP,
            "/sdcard/Download/DirtyFrag/dmesg1.txt"))
        add(Def("tmp.dmesg_dfroot", C_TEMP, "dmesg 含 dfroot 模块 init 日志", Kind.TEMP, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'dfroot' | head -3"))
        add(Def("tmp.dmesg_vr", C_TEMP, "dmesg 含 vr: cfg patched / sys_exit 拆探针", Kind.TEMP, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'vr: cfg patched|probe disarmed|W1c vr' | head -3"))
        add(Def("tmp.dmesg_adopt", C_TEMP, "dmesg 含 adopt: / vermagic 收养日志", Kind.TEMP, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'adopt:|version magic' | head -3"))
        add(Def("tmp.dmesg_selinux", C_TEMP, "dmesg 含 SELinux permissive / DEFEX 绕过", Kind.TEMP, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'selinux.*permissive|defex|task_defex' | head -3"))
        add(Def("tmp.ksud_late", C_TEMP, "dmesg / 进程含 ksud late-load", Kind.TEMP, Rule.EXISTS,
            probe = "dmesg 2>/dev/null | grep -iE 'ksud|late-load' | head -3; ps -A 2>/dev/null | grep ksud | grep -v grep | head -2"))
        add(Def("tmp.selinux_permissive", C_TEMP, "getenforce = Permissive（该链会置 permissive）", Kind.TEMP,
            Rule.CONTAINS, "permissive", probe = "getenforce 2>/dev/null"))
        add(Def("tmp.crash_dump", C_TEMP, "crash_dump64 文件时间戳异常（只读 stat）", Kind.TEMP, Rule.INFO,
            probe = "stat -c '%y %s %n' /system/bin/crash_dump64 2>/dev/null"))
        add(Def("tmp.libcxx", C_TEMP, "libc++.so 大小与同分区其它库对比（只读展示）", Kind.TEMP, Rule.INFO,
            probe = "ls -l /system/lib64/libc++.so /system/lib64/libc.so 2>/dev/null"))
        add(Def("tmp.df_pkg_data", C_TEMP, "df.root 设备加密数据目录存在", Kind.TEMP, Rule.EXISTS,
            probe = "test -d /data/user_de/0/df.root && echo 'df.root data'"))
        add(Def("tmp.kallsyms_sysexit", C_TEMP, "kallsyms 可见 __tracepoint_sys_exit（探针点）", Kind.TEMP, Rule.EXISTS,
            probe = "grep '__tracepoint_sys_exit' /proc/kallsyms 2>/dev/null | head -1"))
        add(Def("tmp.ksu_dir_no_boot", C_TEMP, "/data/adb/ksu 存在（late-load 落地目录）", Kind.TEMP, Rule.EXISTS,
            probe = "test -d /data/adb/ksu && echo 'ksu dir'"))

        // ===== K. 权限越界与可写性（10 个） =====
        add(Def("priv.id", C_PRIV, "id 输出 uid=0（当前执行身份）", Kind.ENV, Rule.CONTAINS, "uid=0",
            probe = "id 2>/dev/null | head -1", hint = "只反映本次命令的身份；Shizuku 是 uid=2000，不代表设备有没有 root"))
        add(Def("priv.id_u", C_PRIV, "id -u = 0（当前执行身份）", Kind.ENV, Rule.ZERO, probe = "id -u 2>/dev/null"))
        add(Def("priv.read_other_data", C_PRIV, "可读 /data/data/com.android.settings", Kind.BOTH, Rule.EXISTS,
            probe = "test -r /data/data/com.android.settings && echo 'cross-app read ok'"))
        add(Def("priv.read_wifi_cfg", C_PRIV, "可读 WifiConfigStore.xml（需高权限）", Kind.BOTH, Rule.EXISTS,
            probe = "test -r /data/misc/apexdata/com.android.wifi/WifiConfigStore.xml && echo 'wifi cfg readable'"))
        add(Def("priv.read_kmem", C_PRIV, "可读 /dev/kmem（内核内存）", Kind.BOTH, Rule.EXISTS,
            probe = "test -r /dev/kmem && echo 'kmem readable'"))
        add(Def("priv.capeff", C_PRIV, "CapEff（只读展示，仅反映本次命令身份）", Kind.ENV, Rule.INFO,
            probe = "cat /proc/self/status 2>/dev/null | grep 'CapEff' | head -1"))
        add(Def("priv.system_stat", C_PRIV, "/system/bin/sh 权限位（只读展示）", Kind.ENV, Rule.INFO,
            probe = "stat -c '%A %U:%G %n' /system/bin/sh 2>/dev/null"))
        add(Def("priv.data_stat", C_PRIV, "/data/data 权限位（只读展示）", Kind.ENV, Rule.INFO,
            probe = "stat -c '%A %U:%G %n' /data/data 2>/dev/null"))
        add(Def("priv.users", C_PRIV, "多用户 / 工作资料（只读展示）", Kind.ENV, Rule.INFO,
            probe = "pm list users 2>/dev/null | head -6"))
        add(Def("priv.selinux_ctx", C_PRIV, "本进程 SELinux 上下文（只读展示）", Kind.ENV, Rule.INFO,
            probe = "cat /proc/self/attr/current 2>/dev/null"))

        // ===== L. 本应用自身环境（12 个，SDK 层本地计算） =====
        add(Def("self.signature", C_SELF, "本应用签名证书 SHA-256", Kind.ENV, Rule.INFO, sdk = true))
        add(Def("self.debuggable", C_SELF, "本应用 debuggable（debug 构建预期命中，不算 root）", Kind.ENV, Rule.INFO, sdk = true))
        add(Def("self.installer", C_SELF, "安装来源（installer package）", Kind.ENV, Rule.INFO, sdk = true))
        add(Def("self.emulator", C_SELF, "模拟器特征（fingerprint / hardware）", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.build_type", C_SELF, "Build.TYPE = eng / userdebug", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.test_keys", C_SELF, "Build.TAGS = test-keys", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.xposed_class", C_SELF, "可加载 XposedBridge 类", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.substrate_class", C_SELF, "可加载 Substrate 类", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.maps_inject", C_SELF, "/proc/self/maps 含注入特征", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.tracer", C_SELF, "TracerPid != 0（被附加调试）", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.frida_thread", C_SELF, "线程名含 gum-js-loop / gmain", Kind.ENV, Rule.EQUALS, "true", sdk = true))
        add(Def("self.sdk_int", C_SELF, "本设备 API 级别（只读展示）", Kind.ENV, Rule.INFO, sdk = true))
    }

    val shellDefs: List<Def> = all.filter { !it.sdk }
    val sdkDefs: List<Def> = all.filter { it.sdk }
    val categories: List<String> = all.map { it.cat }.distinct()

    /**
     * v53：轻量「临时 root 会话」状态灯。
     * 只看 5 个点，不跑 205 项、不升 Root；回答「一次性提权会话重启后还在不在」。
     * `${'$'}` 用来输出 shell 的命令替换符，避免被 Kotlin 当成插值。
     */
    fun sessionScript(): String = """
echo '__SS_BEGIN__'
printf '__SS_SU__%s\n' "${'$'}(su -v 2>/dev/null | head -1)"
printf '__SS_DFM6__%s\n' "${'$'}(test -e /dev/dfm6 && echo yes || echo no)"
printf '__SS_DEVDF__%s\n' "${'$'}(test -e /dev/df && echo yes || echo no)"
printf '__SS_ENFORCE__%s\n' "${'$'}(getenforce 2>/dev/null)"
printf '__SS_KO__%s\n' "${'$'}(test -d /sys/module/dfroot && echo loaded || echo no)"
echo '__SS_END__'
    """.trimIndent()

    private fun ss(out: String, key: String): String =
        out.lineSequence().firstOrNull { it.startsWith("__SS_${key}__") }
            ?.removePrefix("__SS_${key}__")?.trim().orEmpty()

    /** 中文结论：只读线索，不做绝对判定；没跑通绝不写成「会话已失效」 */
    fun sessionFromRaw(out: String): String {
        if (!out.contains("__SS_END__")) {
            return "✗ 会话探测未跑通（Shizuku 不可用或命令被 ROM 拦下）。\n" +
                "不把「没跑」写成「会话已失效」。\n\n原始输出：\n" + out.take(600)
        }
        val su = ss(out, "SU")
        val dfm6 = ss(out, "DFM6")
        val devdf = ss(out, "DEVDF")
        val enforce = ss(out, "ENFORCE")
        val ko = ss(out, "KO")
        val alive = su.isNotBlank() || dfm6 == "yes" || devdf == "yes" ||
            ko == "loaded" || enforce.equals("Permissive", true)
        return buildString {
            appendLine(if (alive) "⚡ 临时 root 会话：有存活线索" else "⚡ 临时 root 会话：未见存活线索（多半已失效）")
            appendLine("· su -v：${su.ifBlank { "(无回显)" }}")
            appendLine("· /dev/dfm6=$dfm6  /dev/df=$devdf  dfroot.ko=$ko")
            appendLine("· getenforce：${enforce.ifBlank { "(读不到)" }}")
            appendLine()
            appendLine("一次性提权会话重启必然失效，需重新获取；本探测不获取 root、不触发提权。")
            appendLine("启发式：su -v 有值也可能只是 Shizuku 被允许调用；Permissive 也可能是工程机。")
        }
    }

    /** 合成一条脚本：每条检查用块标记隔离，输出截断防止刷屏 */
    fun buildScript(): String = buildString {
        appendLine("echo '__RC_START__'")
        shellDefs.forEach { d ->
            appendLine("echo '__RC_ITEM__${d.id}'")
            if (d.probe.isBlank()) appendLine("echo ''")
            else appendLine("${d.probe} 2>/dev/null | head -c 240")
            appendLine("echo ''")
            appendLine("echo '__RC_END__'")
        }
        appendLine("echo '__RC_DONE__'")
    }

    /** 解析块标记 → id -> 原始输出 */
    fun parse(out: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        var cur: String? = null
        val buf = StringBuilder()
        for (line in out.lineSequence()) {
            when {
                line.startsWith("__RC_ITEM__") -> {
                    cur = line.removePrefix("__RC_ITEM__").trim()
                    buf.clear()
                }
                line.trim() == "__RC_END__" -> {
                    if (cur != null) map[cur] = buf.toString().trim()
                    cur = null
                    buf.clear()
                }
                cur != null && buf.length < 500 -> buf.appendLine(line)
            }
        }
        return map
    }

    private val denied = Regex(
        "permission denied|not permitted|operation not permitted|access denied|selinux.*denied",
        RegexOption.IGNORE_CASE
    )

    fun verdict(d: Def, raw: String): State {
        if (d.rule == Rule.INFO) return State.INFO
        val s = raw.trim()
        if (s.isEmpty()) return if (d.rule == Rule.EXISTS) State.MISS else State.UNKNOWN
        if (denied.containsMatchIn(s)) return State.UNKNOWN
        return when (d.rule) {
            Rule.EXISTS -> if (s.isBlank() || s == "0" ||
                s.startsWith("not found", true) || s.contains("No such file", true)
            ) State.MISS else State.HIT
            Rule.NONEMPTY -> if (s.isBlank() || s.lowercase() in setOf("null", "none", "0", "false", "(null)"))
                State.MISS else State.HIT
            Rule.CONTAINS -> if (d.arg.split(",").any { it.isNotBlank() && s.contains(it.trim(), true) })
                State.HIT else State.MISS
            Rule.EQUALS -> if (d.arg.split(",").any { s.equals(it.trim(), true) }) State.HIT else State.MISS
            Rule.ZERO -> if (s == "0") State.HIT else State.MISS
            Rule.NOT_ZERO -> if (s.isNotBlank() && s != "0") State.HIT else State.MISS
            Rule.INFO -> State.INFO
        }
    }

    /** SDK 层检查：不依赖 Shizuku / Root，本地直接算 */
    fun sdkRaws(ctx: Context): Map<String, String> {
        fun bool(v: Boolean) = if (v) "true" else "false"
        fun safe(block: () -> String) = runCatching(block).getOrDefault("")
        val pm = ctx.packageManager
        val maps = safe { File("/proc/self/maps").readText() }
        val status = safe { File("/proc/self/status").readText() }
        return mapOf(
            "self.signature" to safe {
                val pi = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signers = pi.signingInfo?.apkContentsSigners
                    ?: emptyArray<android.content.pm.Signature>()
                if (signers.isEmpty()) "(读取失败)"
                else {
                    val md = MessageDigest.getInstance("SHA-256")
                    signers.joinToString("; ") { md.digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }
                }
            },
            "self.debuggable" to (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0).toString(),
            "self.installer" to safe { pm.getInstallerPackageName(ctx.packageName) ?: "(无 / adb 安装)" },
            "self.emulator" to bool(
                (Build.FINGERPRINT ?: "").contains("generic", true) ||
                    (Build.HARDWARE ?: "").contains("goldfish", true) ||
                    (Build.HARDWARE ?: "").contains("ranchu", true) ||
                    (Build.MODEL ?: "").contains("emulator", true)
            ),
            "self.build_type" to bool(Build.TYPE == "eng" || Build.TYPE == "userdebug"),
            "self.test_keys" to bool((Build.TAGS ?: "").contains("test-keys", true)),
            "self.xposed_class" to bool(runCatching {
                Class.forName("de.robv.android.xposed.XposedBridge"); true
            }.getOrDefault(false)),
            "self.substrate_class" to bool(runCatching {
                Class.forName("com.saurik.substrate.MS"); true
            }.getOrDefault(false)),
            "self.maps_inject" to bool(
                listOf("frida", "gum-js", "lsposed", "riru", "magisk", "xposed").any { maps.contains(it, true) }
            ),
            "self.tracer" to bool(
                Regex("TracerPid:\\s*([1-9])").containsMatchIn(status)
            ),
            "self.frida_thread" to bool(runCatching {
                File("/proc/self/task").listFiles()?.any { f ->
                    val n = runCatching { File(f, "comm").readText().trim() }.getOrDefault("")
                    n.contains("gum-js", true) || n == "gmain" || n.contains("frida", true)
                } ?: false
            }.getOrDefault(false)),
            "self.sdk_int" to Build.VERSION.SDK_INT.toString()
        )
    }

    /**
     * v53 口径：不再下「发现常驻 / 临时 root」这种需要 root 才敢下的结论。
     * 默认通道是 Shizuku shell(2000)，结论只描述「当前身份能看到什么」。
     */
    fun summary(rows: List<Row>, elevated: Boolean = false): String {
        val hits = rows.count { it.state == State.HIT }
        val miss = rows.count { it.state == State.MISS }
        val unknown = rows.count { it.state == State.UNKNOWN }
        val info = rows.count { it.state == State.INFO }
        val perm = rows.count { it.state == State.HIT && it.def.kind == Kind.PERM }
        val temp = rows.count { it.state == State.HIT && it.def.kind == Kind.TEMP }
        return buildString {
            if (elevated) {
                appendLine("⚠ 这是手动「Root 视角复核」：su / /data/adb 等项必然命中，")
                appendLine("仅用于核对隐藏与挂载状态，不作为「发现 root」的依据。")
            } else {
                appendLine("通道：Shizuku shell(2000) · 不升级 Root · 不依赖 root 才能运行")
            }
            appendLine("当前身份可见范围：命中 $hits ｜ 未命中 $miss ｜ 受限 $unknown ｜ 信息 $info")
            appendLine("其中可见痕迹：常驻类 $perm ｜ 临时类 $temp")
            appendLine("已给 root 时不必用本页判断「有没有 root」——那是同义反复；本页只看当前身份能读到的节点。")
            appendLine("启发式：命中≠一定 root（工程机 / userdebug 也会中）；未命中≠没 root（Shamiko / Zygisk / KSU 隐藏可绕）。")
            if (unknown > 0) appendLine("$unknown 项因权限或节点不可读标为「受限」，不是「未命中」。")
            appendLine("本模块只读观测，不获取 root、不触发提权、不修改任何系统状态。")
        }
    }

    private fun subsetCommand(defs: List<Def>, header: String): String = buildString {
        appendLine("echo '=== $header（${defs.size} 项）==='")
        defs.forEach { d ->
            appendLine("echo ''")
            appendLine("echo '· ${d.title.replace("'", "")}'")
            if (d.probe.isBlank()) appendLine("echo '(无命令)'")
            else appendLine("${d.probe} 2>/dev/null | head -c 200")
        }
        appendLine("echo ''")
        appendLine("echo '=== 以上为原始回显；是否命中请以「Root 环境检测」页的判定为准 ==='")
    }

    /** 能力库里按分类逐条跑：中文标题 + 原始回显，方便在终端/执行弹窗核对 */
    fun categoryCommand(cat: String): String =
        subsetCommand(shellDefs.filter { it.cat == cat }, cat)

    /** 按「常驻 / 临时 / 通用 / 环境」聚合，跨分类专项扫描 */
    fun kindCommand(kind: Kind): String =
        subsetCommand(shellDefs.filter { it.kind == kind }, "按类型：${kind.label}")

    /** 能力库 `env.full_report`：把一次全量脚本的原始输出翻成中文报告 */
    fun shellReportFromRaw(out: String): String {
        if (!out.contains("__RC_DONE__")) {
            return "✗ 全量脚本未执行成功（Shizuku 不可用、命令超时或被 ROM 拦下；本项不升级 Root）。" +
                "\n不生成判定报告，避免把「没跑」误显示成「未命中」。\n\n原始输出：\n" + out.take(1200)
        }
        val map = parse(out)
        val rows = all.map { d ->
            if (d.sdk) Row(d, "（本机 SDK 项，请在检测页查看）", State.INFO)
            else {
                val raw = map[d.id].orEmpty()
                Row(d, raw, verdict(d, raw))
            }
        }
        return report(rows)
    }

    /** 能力库 `env.sdk_checks`：纯 SDK 层 12 项的中文清单（不需要任何高权限） */
    fun sdkText(ctx: Context): String {
        val raws = sdkRaws(ctx)
        return buildString {
            appendLine("=== 本应用自身环境（纯 SDK，只读） ===")
            sdkDefs.forEach { d ->
                appendLine("[${d.title}] ${raws[d.id].orEmpty().ifBlank { "(空)" }}")
            }
            appendLine()
            appendLine("说明：debuggable / test-keys / userdebug 命中不代表有 root；" +
                "完整的当前身份可见痕迹清单请用「Root 环境检测」页（默认不升 Root）。")
        }
    }

    /** 纯文本报告（复制 / 导出用） */
    fun report(rows: List<Row>): String = buildString {
        appendLine("=== 满血工具箱 · Root 环境检测报告 ===")
        appendLine(summary(rows))
        appendLine()
        categories.forEach { cat ->
            val part = rows.filter { it.def.cat == cat }
            if (part.isEmpty()) return@forEach
            appendLine("── $cat （${part.count { it.state == State.HIT }}/${part.size} 命中）──")
            part.forEach { r ->
                val v = r.raw.replace('\n', ' ').take(120)
                appendLine("[${r.state.label}] ${r.def.title}" + if (v.isBlank()) "" else "  ⇢ $v")
            }
            appendLine()
        }
    }
}
