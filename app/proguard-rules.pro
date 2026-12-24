# 玩机工具类应用大量使用反射绑定系统服务 / Dhizuku / hiddenapi，
# release 若开启混淆，务必保留下列成员。
-keep class com.hyper.toolbox.core.backends.** { *; }
-keep class com.hyper.toolbox.receivers.** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn org.lsposed.hiddenapibypass.**
-dontwarn dalvik.system.VMRuntime
