package com.hyper.toolbox

import android.app.Application
import android.content.Context
import com.hyper.toolbox.core.SceneKeepAlive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class HyperApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        // v45 崩溃自救：v43/v44 用 DO 把本应用禁控给耗电曲线保活，撤销只写在
        // finishAll()→stop()。曲线页一崩 / 服务被回收，策略就永远留着。
        // 延迟一点等 Shizuku / Dhizuku holder 初始化，在 IO 线程跑；
        // 自检本身再包一层 runCatching，绝不能拖垮启动。
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                delay(1200)
                SceneKeepAlive.recoverIfStale(applicationContext)
            }
        }
    }

    companion object {
        private lateinit var instance: HyperApplication
        val ctx: Context get() = instance.applicationContext
    }
}
