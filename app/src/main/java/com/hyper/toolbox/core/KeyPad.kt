package com.hyper.toolbox.core

/**
 * 「按键模拟」一键动作表 —— 每张卡片按钮对应一条完整的 shell 命令，
 * 不用再手填 KeyEvent 数字（图 67 那八个是 basic，其余是 extra）。
 *
 * 命令都可由 shell(2000) / Shizuku 执行：input 命令走的正是 adb shell input
 * 那条注入通道。个别 ROM 对某些 keycode 不响应，note 里写明并给了兜底。
 */
data class KeyAction(
    val id: String,
    val label: String,
    val icon: String,
    val command: String,
    val note: String = "",
    /** 会改变设备状态（关屏 / 电源菜单 / 挂断等），按钮上标个小提示 */
    val caution: Boolean = false
)

object KeyPad {

    /** Kotlin 字符串里用 ${D} 拼出裸 $，避免 $(...) 被当成模板 */
    private const val D = "$"

    /** 图 67 里的 8 个，顺序保持一致 */
    val basic: List<KeyAction> = listOf(
        KeyAction("back", "返回", "◁", "input keyevent 4",
            "KEYCODE_BACK=4。和系统的侧滑返回是两回事，这个是真的注入返回键。"),
        KeyAction("home", "主页", "○", "input keyevent 3",
            "KEYCODE_HOME=3。"),
        KeyAction("recents", "多任务", "□", "input keyevent 187",
            "KEYCODE_APP_SWITCH=187。再点一下通常回到前一个应用。"),
        KeyAction("lock", "锁屏", "▣", "input keyevent 26",
            "KEYCODE_POWER=26：关屏即锁屏。再按一次会亮屏；想直接亮屏用「亮屏 / 唤醒」。",
            caution = true),
        KeyAction("vol_up", "音量+", "＋", "input keyevent 24",
            "KEYCODE_VOLUME_UP=24。"),
        KeyAction("vol_down", "音量-", "－", "input keyevent 25",
            "KEYCODE_VOLUME_DOWN=25。"),
        KeyAction("mute", "静音", "⊘", "input keyevent 164",
            "KEYCODE_VOLUME_MUTE=164。部分 ROM 上会切「震动 / 静音 / 正常」三态。"),
        KeyAction("screenshot", "截屏", "▧", "input keyevent 120",
            "KEYCODE_SYSRQ=120。不少 ROM 不响应这个码，没反应用「更多按键 → 截屏并存文件」。")
    )

    /**
     * v39：能力库一进来只显示这 5 个最常用的（图 83 说 24 个按钮占满第一屏太挤）。
     * 其余全部进「更多按键」弹窗，搜索时让位给能力结果。
     */
    val primary: List<KeyAction> get() = listOf(basic[0], basic[1], basic[2], basic[3], basic[7])

    /** 补的常用键 + 系统面板动作 */
    val extra: List<KeyAction> = listOf(
        KeyAction("wakeup", "亮屏 / 唤醒", "☀", "input keyevent 224",
            "KEYCODE_WAKEUP=224。只亮屏，不解锁。"),
        KeyAction("sleep", "休眠", "☾", "input keyevent 223",
            "KEYCODE_SLEEP=223。与 26 的区别：不走电源键的按键流程。", caution = true),
        KeyAction("power_dialog", "长按电源（关机菜单）", "⏻",
            "input keyevent --longpress 26 2>/dev/null || input keyevent 26",
            "旧版 input 不支持 --longpress 时会退回普通电源键（只关屏）。", caution = true),
        KeyAction("wake_unlock", "亮屏并解锁（无密码）", "☀▣",
            "input keyevent 224 && wm dismiss-keyguard",
            "只对没有锁屏密码 / 已解锁的设备有效，有密码时 dismiss 会被忽略。", caution = true),
        KeyAction("menu", "菜单", "≡", "input keyevent 82",
            "KEYCODE_MENU=82。"),
        KeyAction("play_pause", "播放 / 暂停", "▶❚❚", "input keyevent 85",
            "KEYCODE_MEDIA_PLAY_PAUSE=85。"),
        KeyAction("prev", "上一曲", "◀◀", "input keyevent 88",
            "KEYCODE_MEDIA_PREVIOUS=88。"),
        KeyAction("next", "下一曲", "▶▶", "input keyevent 87",
            "KEYCODE_MEDIA_NEXT=87。"),
        KeyAction("stop", "停止播放", "■", "input keyevent 86",
            "KEYCODE_MEDIA_STOP=86。"),
        KeyAction("headset", "耳机键", "◉", "input keyevent 79",
            "KEYCODE_HEADSETHOOK=79，通常等价于播放 / 暂停。"),
        KeyAction("camera", "相机", "◎", "input keyevent 27",
            "KEYCODE_CAMERA=27。多数 ROM 只在锁屏 / 相机应用内响应。"),
        KeyAction("search", "搜索", "⌕", "input keyevent 84",
            "KEYCODE_SEARCH=84。"),
        KeyAction("assist", "语音助手", "✦", "input keyevent 219",
            "KEYCODE_ASSIST=219。需要 ROM 绑定了助手。"),
        KeyAction("call", "拨号键", "☎", "input keyevent 5",
            "KEYCODE_CALL=5。不会自动拨号，只打开拨号盘。", caution = true),
        KeyAction("endcall", "挂断", "⌵", "input keyevent 6",
            "KEYCODE_ENDCALL=6。通话中会直接挂断。", caution = true),
        KeyAction("enter", "回车", "⏎", "input keyevent 66",
            "KEYCODE_ENTER=66。"),
        KeyAction("del", "退格 / 删除", "⌫", "input keyevent 67",
            "KEYCODE_DEL=67。"),
        KeyAction("space", "空格", "␣", "input keyevent 62",
            "KEYCODE_SPACE=62。"),
        KeyAction("tab", "Tab", "⇥", "input keyevent 61",
            "KEYCODE_TAB=61。"),
        KeyAction("esc", "ESC", "⎋", "input keyevent 111",
            "KEYCODE_ESCAPE=111。"),
        KeyAction("dpad_up", "方向 上", "↑", "input keyevent 19", "KEYCODE_DPAD_UP=19。"),
        KeyAction("dpad_down", "方向 下", "↓", "input keyevent 20", "KEYCODE_DPAD_DOWN=20。"),
        KeyAction("dpad_left", "方向 左", "←", "input keyevent 21", "KEYCODE_DPAD_LEFT=21。"),
        KeyAction("dpad_right", "方向 右", "→", "input keyevent 22", "KEYCODE_DPAD_RIGHT=22。"),
        KeyAction("dpad_center", "方向 确认", "◎", "input keyevent 23", "KEYCODE_DPAD_CENTER=23。"),
        KeyAction("notify", "展开通知栏", "▽", "cmd statusbar expand-notifications",
            "不是 keyevent，走 statusbar 服务；比下拉手势可靠。"),
        KeyAction("quick_settings", "展开快速设置", "⚙",
            "cmd statusbar expand-settings 2>/dev/null || cmd statusbar expand-notifications",
            "部分 ROM 子命令名不同，失败自动退回展开通知栏。"),
        KeyAction("collapse", "收起通知栏", "△", "cmd statusbar collapse",
            "展开后收起。"),
        KeyAction("screenshot_file", "截屏并存文件", "▤",
            "mkdir -p /sdcard/Pictures && screencap -p /sdcard/Pictures/HT_${D}(date +%s).png && echo 已保存到 /sdcard/Pictures/",
            "keyevent 120 没反应时用这条，直接 screencap 写 PNG，不用任何权限。"),
        KeyAction("keycode_0", "数字 0", "0", "input keyevent 7", "KEYCODE_0=7。"),
        KeyAction("keycode_1", "数字 1", "1", "input keyevent 8", "KEYCODE_1=8 … 9=16。")
    )

    val all: List<KeyAction> = basic + extra

    fun byId(id: String): KeyAction? = all.firstOrNull { it.id == id }
}
