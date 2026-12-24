package com.hyper.toolbox.core

/**
 * 能力取决于「调用身份」而不是「声明了多少权限」。
 * 编号越大，能力越强，同时用户侧风险也越高。
 * NOTIF（通知使用权）与无障碍同级：都是用户在设置里手动授予的特殊访问权限。
 */
enum class Identity(val level: Int, val label: String, val hint: String) {
    SDK(0, "普通 SDK", "无需额外授权，能读能弹能扫，静默开关受系统限制"),
    SETTINGS(1, "修改系统设置", "WRITE_SETTINGS / WRITE_SECURE_SETTINGS"),
    ACCESSIBILITY(2, "无障碍", "需用户在设置里主动启用"),
    NOTIF(3, "通知使用权", "NotificationListenerService，可读/取消/隐藏通知"),
    ADMIN(4, "设备管理员", "DeviceAdminReceiver 激活"),
    DHIZUKU(5, "Dhizuku / DO", "代理 Device Owner / Profile Owner 策略"),
    SHIZUKU(6, "Shizuku / shell", "ADB 或无线调试激活的 UID 2000"),
    ROOT(7, "Root", "su，仍受 SELinux 约束")
}

enum class Risk(val label: String) {
    LOW("低"),
    MEDIUM("中"),
    HIGH("高"),
    DANGER("危险")
}

/**
 * 真正干活的后端。
 * v26 把「设备所有者」从 DHIZUKU 里拆出来：DO = 本应用自己就是 DO/PO、
 * 直接用系统 DevicePolicyManager；DHIZUKU = 借 Dhizuku 共享的 owner 身份。
 * 两者在能力表里都是 dpm.* 动作，但用户在执行弹窗里可以分别指定。
 */
enum class Backend { SDK, SETTINGS, ACCESSIBILITY, NOTIF, ADMIN, DHIZUKU, SHIZUKU, ROOT, DO }
