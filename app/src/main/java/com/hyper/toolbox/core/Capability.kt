package com.hyper.toolbox.core

/** 参数输入框定义 */
data class ParamSpec(
    val key: String,
    val label: String,
    val default: String = "",
    val hint: String = "",
    val options: List<String> = emptyList(),
    /** 与 options 一一对应的人类可读标签；非空时 UI 只显示标签并变成只读选择 */
    val labels: List<String> = emptyList(),
    /**
     * null=手填；"app"=已安装应用、"perm"=目标应用声明的权限。
     * v51："file"=内置文件管理器选文件、"dir"=选目录、
     * "path"=两者皆可（目录可进入，也能点「选择当前目录」）。
     */
    val picker: String? = null
) {
    fun labelOf(index: Int): String = labels.getOrNull(index) ?: options.getOrNull(index) ?: ""
    fun labelOfValue(value: String): String =
        options.indexOf(value).takeIf { it >= 0 }?.let { labelOf(it) } ?: value
}

/**
 * 一条「可操控的东西」。
 * 全应用的功能不是几百个 Activity，而是一张能力表 + 一个按身份降级的执行器。
 */
data class Capability(
    val id: String,
    val group: String,
    val title: String,
    val desc: String,
    /** 可用后端，按优先顺序排列；引擎取第一个当前可用的（最小权限优先） */
    val backends: List<Backend>,
    val minIdentity: Identity,
    val risk: Risk = Risk.LOW,
    val params: List<ParamSpec> = emptyList(),
    /** shell / root 命令模板 */
    val command: ((Map<String, String>) -> String)? = null,
    /** settings put 的目标 key（SETTINGS 后端用） */
    val secureKey: String? = null,
    /** 公开 SDK 或 DPM 的动作标识 */
    val sdkAction: String? = null,
    /** 版本 / 厂商差异提示 */
    val note: String = "",
    /** 对 shell 原始输出做结构化解析（如拨号暗码扫描）；仅作用于带它的能力 */
    val outputTransform: ((String) -> String)? = null,
    /** v40：自动升级到 Root 后端时改跑这条命令（如「免 root 系统备份」失败后转 CE+DE 打包） */
    val rootCommand: ((Map<String, String>) -> String)? = null,
    /** v40：能力库执行时的默认超时秒数（终端页仍可手动覆盖）；弹系统确认框的能力需要放大 */
    val defaultTimeoutSec: Long = 20
)

data class ExecResult(
    val ok: Boolean,
    val output: String = "",
    val backend: Backend? = null,
    val note: String = ""
)

/** shell 单引号转义，防止参数注入到命令里 */
fun q(v: String?): String = "'" + (v ?: "").replace("'", "'\\''") + "'"

/** 在命令模板里取值 */
fun p(args: Map<String, String>, key: String): String = q(args[key].orEmpty())

fun Capability.renderCommand(args: Map<String, String>): String? =
    try { command?.invoke(args) } catch (t: Throwable) { null }
