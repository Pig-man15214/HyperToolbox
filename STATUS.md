# HyperToolbox 构建台账

> 约定（每轮固定动作）：**开头读本文件，结尾更新本文件**。
> 构建结论只认「落盘文件 + sha256」，**不接受 `BUILD SUCCESSFUL` 这类文字**。
> 本文件与 `HyperToolbox/STATUS.md` 为同一份，两份同步更新。
> **模型/会话交接**：新会话开头直接读本文件即可接上，不必重述历史；命名、构建参数、加速方案见「交接约定」章节。
> **出包必查版本号**：`app/build.gradle.kts` 已改成自动推导，构建脚本仍应显式传 `-PappVersion=N`（N 与 vN 一致）；落盘后用 `aapt2 dump badging` 核对 versionCode/versionName 变了才算数。


> ⚠ 源码包内含 `HyperToolbox/STATUS.md`，而台账又记录源码包自身的 sha256 —— 自指无法自洽：
> 包内那份是**打包前快照**，包外这份是**最终版**，差异仅在源码包 hash 一行。以外部为准。

## 审计基线（2026-11-09）

- 工作区：`/data/workspace`
- 真实工程根目录：`/data/workspace/HyperToolbox`（含 `settings.gradle.kts`、`build.gradle.kts`、`gradlew`、`app/`）
- 其余目录：`.build/`、`.gradle/`、`_diag/`、`dr:android_app_control_survey/`、`out/`、`tools/`（非工程）
- `out/`：**本轮审计时为空的**（目录存在、无 apk；此前所有 APK 都散落在工作区根目录）
- 历史 APK：根目录 `满血工具箱-debug-vN.apk` v2~v38 共 37 个 + 无版本号 1 个 = 38 个
- 本地工具链：`/data/workspace/tools/jdk17`、`/data/workspace/tools/gradle-8.9`、`/data/workspace/tools/android-sdk`（platforms/android-35、build-tools/35.0.0）

## 当前版本

- **最后可安装、已落盘验证的版本：v65**（2026-11-27 19:03 落盘；`v65.exit=0`，日志 `.build/v65.log` 到 `BUILD DONE 19:03:15`）
  - 路径：`out/满血工具箱-debug-v65.apk` · 29,262,282 字节 · sha256 `ad5862dddbbec28a0366c8384b4b808ea15951eda1e12dfa157a6ec693f48e45`
  - **versionCode `65` / `2.27.0-full.v65`**（aapt2 实测）；签名证书 `c7226f71…c8` 与 v38~v64 一致 → 可直接覆盖；zipalign -c 4 / 170 entries / testzip None
  - **本轮需求（用户发现的致命问题）**：debug 版能用 adb 关 DO，正式版去掉 debug 后命令行可能被拒、系统设置又没有 DO 取消入口 → 加应用内**主动放弃设备所有者**自救出口
  - 能力数 **738 条 / 47 组**（JVM 探针实测，v64 的 736/47 +2 条，组数不变）；改动 4 个文件（新建 `core/OwnerRelease.kt`，改 `SdkBackend.kt` / `CapabilityRegistry.kt` / `ui/SetupScreen.kt`）
  - **构建**：复用 v64 那套 Windows 工具链，`bash .build/v65.sh` 增量 **2m29s / 12 executed, 25 up-to-date**；⚠ 真机未验

- **前一版：v64**（2026-11-23 19:10 落盘；`v64.exit=0`，日志 `.build/v64.log` 到 `BUILD DONE 19:10:13`）
  - 路径：`out/满血工具箱-debug-v64.apk` · 29,229,514 字节 · sha256 `706c7f0cc294bd2c6124a2823ddbfcae02e0e1d294662846958b0e2d15878ddf`
  - **versionCode `64` / `2.27.0-full.v64`**（aapt2 实测）；签名证书 `c7226f71…c8` 与 v38~v63 一致 → 可直接覆盖；zipalign -c 4 / 170 entries / testzip None
  - **本轮需求**：UART 串口读取、改 build.prop、CPU/GPU 最值频率、选调度器、选温控预设 → G47 19 条；能力数 **736 条 / 47 组**（JVM 探针实测，v63 的 717/46 +19/+1）
  - **构建**：Windows 本地工具链（JDK21 + Gradle 8.9 + SDK 35，`tools/` 下），`bash .build/v64.sh` 全量 5m21s / 37 executed；⚠ 真机未验

- **前一版：v63**（2026-11-15 09:03 落盘；`v63.done=0`，日志到 `ALL_DONE 09:05:02`）
  - 路径：`/data/workspace/out/满血工具箱-debug-v63.apk`
  - 大小：29049290 字节 · sha256 `b3892d87b2568b221cc8dbd518ec759fdeb5596bec0728e2b2d433f1cedd791b`
  - 源码包：`/data/workspace/out/满血工具箱-源码.zip` · 625885 字节 · sha256 `0a4fc76722d5e8d008387515b86302a0f3610b72181b66a16227965a21d3a3a0`（包内 STATUS.md 为打包前快照，以包外本文件为准）
  - **versionCode `63` / `2.27.0-full.v63`**（aapt2 实测）；签名证书 `c7226f7139480541429b68c795cd797cab5d46d2dc64f5c87e9a8078195397c8` 与 v38~v62 一致 → 可直接覆盖；zipalign / 170 entries / testzip None
  - **本轮需求（用户三条吐槽，纯 UI/交互，无新能力）**：① 扫描配置后只给导出、不给结果 ② 导出到 Download 不告诉文件名、应放 `Download/hypertoolbox/report`（对齐备份目录 `Download/hypertoolbox/backup`）③ 离线取证要自己去能力库搜、应给按钮跳转
  - **改动 5 个文件**（`core/ShanZhaiTools.kt`、`core/CapabilityRegistry.kt`、`core/NavBus.kt`、`ui/CapabilitiesScreen.kt`、`ui/ShanZhaiScreen.kt`），能力数不变 **717 条 / 46 组**（G43 仍 21 条）
    - `reportScript()`：`/sdcard/Download/hypertoolbox/report/ht_shanzhai_YYYYMMDD_HHMMSS.txt`，`mkdir -p` 固定目录；报告内嵌入 `overviewScript()` 三列交叉总览；落盘后输出 `REPORT_DIR / REPORT_NAME / REPORT_FILE / REPORT_BYTES` 并 `cat` **全文回显**，执行弹窗直接看到结果，不再只报「已落盘」；旧路径 `ht_shanzhai_report.txt` 已删
    - 验机页：新增「报告结果」卡（目录 / 完整路径可选中复制 / 文件名 / 全文 / 清除）；扫描完成后 note 写明「下方直接列出 N 条结果」并加绿色「本次扫描结果」摘要卡（疑似差异条数 + 逐条列出）；导出按钮文字改「导出报告（显示全文）」
    - `sz.report` 标题与 note 同步改成固定目录 + 回显全文
    - 跳转：`NavBus.goCaps(query)` 用 `MutableStateFlow(token,query)`，`CapabilitiesScreen` 用 `LaunchedEffect(capJump)` 预填搜索框；验机页离线取证卡加两个按钮「📂 打开离线取证（自动筛好）」→ 预填组名「分区镜像离线取证」（命中 G44 全 7 条）、「★ 直达镜像清单」→ 预填 `sz.dump_list`。SubRoot 无需改动（事件仍是 `CAPS`）
  - **验证（六道门槛 + 本会话独立复核）**：dex 12 个关键串 `ALL_HIT`（REPORT_FILE/REPORT_NAME/REPORT_BYTES/goCaps/capsQuery/hypertoolbox/report 等）、badging 63、JVM 探针 `ALL=717 GROUPS=46 G43=21` + `REPORT_HAS_DIR/FILE_LINE/NAME/CAT/OVERVIEW/NO_OLD_PATH/NOTE_FIXED` 全 true、报告脚本 `bash -n` 过、mock 实跑成功分支 `MOCK_RC=0` 且生成 `ht_shanzhai_20261115_090346.txt`（全文 70 行含 `__SZ_BEGIN__`）、mock `mkdir` 必失败分支 `exit 2` 报「报告目录」、zip 空洞仅 3 个 so padding 共 22311B；独立重算 sha256 / 验签 / badging / zipalign / 170 entries / testzip None
  - **构建**：`/var/tmp` 根跨轮又被清空 → ROOT_GONE 恢复持久缓存 + 工具链上磁盘型 tmp，全量 3m3s / 37 executed；脚本 `.build/v63.sh`，日志 `.build/v63.log`
  - ⚠ **真机未验**：验机页扫描结果卡、导出弹窗全文显示、跳转后能力库预填是否生效、G44 七条是否全筛出，都只做到编译 + 落盘 + JVM/mock
- **前一版：v62**（2026-11-15 00:45 落盘；用户看到「重跑被杀」是**回复被中断，编译与六道门槛其实已全部跑完**，`v62.done=0`、`v62.log` 到 `ALL_DONE 00:47:05`）
  - 路径：`/data/workspace/out/满血工具箱-debug-v62.apk`
  - 大小：29016522 字节，mtime 2026-11-15 00:45:57
  - sha256：`d5bb072326a273739741ae091328852bf713bf4237b996caf075c4f8fd43d538`
  - 源码包：`/data/workspace/out/满血工具箱-源码.zip` · sha256 `68152a4b97de37c75429924c3e79e66436a15cbc3f60b890039083ec78e990b3`（包内 STATUS.md 为打包前快照，以包外本文件为准）
  - **versionCode `62` / versionName `2.27.0-full.v62`**（aapt2 badging 实测）；签名证书 SHA-256 `c7226f71...c8` 与 v38~v61 一致 → 可覆盖；`zipalign -c 4` / 170 entries / testzip None
  - **本轮需求（用户）**：验机组「获取真实储存」不能只有读取 → 加「先读当前可用空间 → 写入 256MB 数据 → 再读可用空间并对比分析真实容量」。上一轮 v61 的 DSU 侧载 + 验机组照旧保留
  - **新增 G43 两条（19 → 21 条，全表 715 → 717 条 / 46 组）**，只改 3 个文件（`core/ShanZhaiTools.kt`、`core/CapabilityRegistry.kt`、`ui/ShanZhaiScreen.kt`）：
    - `sz.headroom` 只读：`df` 宣称可用 / 已用 / 寄存器真容量（`SEC_COUNT×512B` 或 `/sys/block/mmcblk0/size`）三列并排 → 算「按真容量还能安全写多少」与虚标差额 `gap`；读不到真容量就写「无法判定」，不猜数；`HEADROOM=READ_ONLY_NO_WRITE`，不产生任何文件
    - `sz.write_probe` 写入实测：`SHIZUKU_ONLY`、超时 600s、Risk.MEDIUM、参数 `mb`(16~1024)/`rounds`(1~64)/`dir`(带内置文件管理器选目录)。流程 = 写前读 `df -k` 可用 → `dd` 写一个普通测试文件（默认 256MB × 1 轮，**绝不 `of=/dev/mmcblk*` 裸块**）→ 每轮读可用 → `sync` → 头尾各写 64B magic 并回读 → `stat` 校验大小 → 再读可用 → 删除 → 再读可用看归还；输出 `AVAIL_BEFORE_KB / AVAIL_AFTER_KB / DELTA_AVAIL_KB / DELTA_RATIO_PCT / AVAIL_RESTORED_KB / RESTORED_KB` 并与 `real_kb / used / safe / gap` 并列分析
    - **不装成功**：`dd` 返回 0 但没写 → `WRITE=SIZE_MISMATCH` exit 2；头尾 magic 不一致 → `VERDICT=WRITE_NOT_PERSISTED` exit 3；可用减少量与写入量偏差 >±20% → `VERDICT=SPACE_ACCOUNTING_SUSPECT` exit 3；删除未归还 → `VERDICT=SPACE_NOT_RESTORED` exit 3；`trap EXIT INT TERM HUP` 保证异常退出也删测试文件
    - **两道安全门**：读得到真容量且 `used + need + 256MB 余量 > real_kb` → `SAFETY=REFUSE_NEAR_PHYSICAL_END` exit 2；读不到真容量却加大 `mb/rounds` → `SAFETY=REFUSE_NO_REAL_CAP` exit 2。理由：越界 LBA 会回绕覆盖分区表 / boot / metadata，可能变砖
    - **诚实边界**：`PROBE=WRITE_ACCOUNTED` 只说明「这 256MB 确实被记账」，**不等于整盘没扩容**——伪装盘在物理边界之前一切正常；整盘真值仍看 `sz.capacity` 的 `SEC_COUNT×512B`；严禁按 `df` 宣称可用一路写满
    - 验机页新增卡片两个按钮「写 256MB 实测」「只读安全余量」，`sz.capacity` 的 note 同步指向新两条
  - **验证（构建脚本六道门槛 + 本会话独立复核）**：dex 13 个关键串 `ALL_HIT`（全 dex 拼接查，含 CESU-8 不用 emoji）、badging 62/2.27.0-full.v62、JVM 探针 `ALL=717 GROUPS=46 G43=21 WRITE_PROBE_TIMEOUT=600`、6 个生成脚本 `bash -n` 全过、mock 六场景 `MOCK_CHAIN=0`、zip 空洞仅 3 个 so padding 共 22311B；本会话又独立重算 sha256 / 验签 / zipalign / 170 entries / `Probe62` 重跑 `PROBE_RC=0`
  - **mock 六场景**：正常写 64MB → `DELTA_AVAIL_KB=65536 / DELTA_RATIO_PCT=100 / RESTORED_KB=65536 / PROBE=WRITE_ACCOUNTED`；headroom 只读不产文件；读不到真容量加大 → exit 2；伪造 sysfs 小容量 → 安全门 exit 2；`dd` 返回 0 不写 → `WRITE=SIZE_MISMATCH` exit 2；默认脚本确含 `mb=256` 与带引号路径
  - **构建**：`ROOT_ALIVE` 只 cp 3 个改动文件，`/var/tmp/hypertoolbox-build` 根存活、工具链在磁盘型 tmp；`gradle :app:assembleDebug -PappVersion=62 --console=plain --no-daemon`，**23s / 1 executed, 36 up-to-date**；脚本 `.build/v62.sh`，日志 `.build/v62.log`
  - ⚠ **真机未验**：这台 MT6768 / Lineage GSI 上 `df` 记账是否随文件变化、SEC_COUNT 能否读到、`dd` 写 `/sdcard/Download` 权限、删除归还表现，全部只做到编译 + 落盘 + JVM/mock
- **前一版：v61**（DSU 侧载 + 验机组一起编译，2026-11-15 00:21 落盘）
  - 路径 `out/满血工具箱-debug-v61.apk` · 28983754 字节 · sha256 `874c72ca4276daee5e38f8b35923c906f7a83a35b472a30fd4eb30b4d40cc628` · versionCode 61 / `2.27.0-full.v61`
  - 用户要求做 DSU Sideloader 式侧载：有 adb/Shizuku 走系统 `com.android.dynsystem/.VerificationActivity`（带 `KEY_SYSTEM_SIZE` / `KEY_USERDATA_SIZE`），有 root 走 `gsi_tool install`，`dsu.one_click` 自动判；用户空间大小 2~64GB 按 `df -k /data` 实算平台常见 40% 上限，`dsu.resize` 默认 dry-run。新增 G46 16 条，全表 699 → 715 条 / 46 组
  - 同时把上一轮「只出源码」的验机组（G43 19 + G44 7 + G45 4）编进来，**删掉录屏整块**（旧 G43~G46 共 29 条 / 4 组：SecureCaptureTools / SecureCaptureSession / PromoRecordTools / SystemAppTools 的 sec* / 首页宣传片按钮）
  - 校验：dex 关键串、24 个脚本 `bash -n`、mock 七场景（含 `gsi_tool --help` 认不出 / xz 镜像该拒绝的都 exit 2）、探针 `ALL=715 GROUPS=46 G43=19 G44=7 G45=4 G46=16`；构建首轮 ROOT_GONE 全量 3m16s，修脚本拼接后 1m52s / 4 executed, 33 up-to-date
  - ⚠ 真机未验（dynsystem / gsid 是否存在、VerificationActivity 收不收第三方 GSI、gsi_tool 参数格式、验机组 od/strings/debugfs）
- **历史留档：v60（宣传片一键录制组已在 v61 整组删除）**
- **历史留档：v60（宣传片一键录制组已在 v61 整组删除）**
  - 路径：`/data/workspace/out/满血工具箱-debug-v60.apk`
  - 大小：28918218 字节，mtime 2026-11-13 18:37
  - sha256：`52918528bf3866b50ee800d646a230bfcb99562456fb596a05c3713f47924fb1`
  - 源码包：`/data/workspace/out/满血工具箱-源码.zip` · 597874 字节 · sha256 `78bb043e1183a8307c42e5f96f6b4ab0e32a97cf866ecfe03470281710d2b7ed`
  - **versionCode `60` / versionName `2.27.0-full.v60`**（aapt2 badging 实测）
  - 校验：`GRADLE_EXIT=0` + dex 18 个关键串 `ALL_HIT` + `VERSION_CODE=60` + 空洞仅 4 个 so padding（37871 字节） + JVM 探针 `ALL=698 / GROUPS=46 / G46=3 / G45=11 / G44=8` + 4 个生成脚本 `bash -n` 全过 + 提取 JS 过 `node --check` + mock 全链路 `MOCK_CHAIN=0` + `zipalign -c 4` / 170 entries / testzip None / 签名证书 SHA-256 `c7226f71...` 与 v38~v59 一致 → 可覆盖；`BUILD SUCCESSFUL` 不作依据
  - **新增 G46「宣传片一键录制（临时）」3 条**（全表 **695 → 698 条 / 45 → 46 组**）：新建 `core/PromoRecordTools.kt`，另改 `CapabilityRegistry.kt`（注册）、`CapabilitiesScreen.kt`（stoppable + 停止按钮改调 promo.stop）、`HomeScreen.kt`（独立 state + 快捷入口按钮 + 顶层 ExecutorDialog）；**无新页面、底栏仍 5 项**
  - **用户场景**：自己开发的加解密应用误加 FLAG_SECURE，另有签名校验 / 网络服务端验证 / 根目录文件验证；宣传片里必须出现【实际交付的那个包】，不能重编、不能加演示模式分支，也不能注入自己的应用进程（会撞三套自检）。离交付两天，要一个「方便」的临时口子，下个版本去掉 FLAG_SECURE 后整组删
  - **做法**：把 G45 的 B 通道（system_server 定向判定 hook）与录屏、收尾、恢复串成【一条命令】。首页「🎬 宣传片一键录制」→ 选包名 → 点执行：校验 → 检查 frida 运行时 → 生成定向 JS → attach system_server 读 `[ht] READY` → 起 screenrecord 前台 wait；执行中弹窗直接有红色「■ 停止并恢复」，点一下 SIGINT 录屏 + 卸 hook + 三项回读（录屏不在 / hook 不在 / mp4 非空）。不点停止到点也会由 EXIT/INT/TERM trap 自动清理
  - **不改包**：一个字节都不动目标 APK，也不写演示模式标记；不 ptrace / 不改写目标应用进程内存 → 三套自检一条都不碰。只按包名 hook `WindowState.isSecureLocked()/isSecure()` 的返回值，`mAttrs.flags` 原值不动、断开即恢复
  - **诚实边界**：缺 frida 客户端 / frida-server 直接 `exit 2` 报「未执行」；WMS 方法签名不匹配报 `PROMO=UNSUPPORTED_VERIFIED` exit 2；只报 `RECORD=FILE_WRITTEN_CONTENT_UNVERIFIED`，有文件≠有画面、不做黑帧识别；停止时 SIGINT 不响应才补 SIGTERM 并明说「视频可能未完整收尾」；不做全局清除、不改 framework、不常驻；SELinux 可能拦 system_server attach、搞崩会软重启
  - **验证（沙盒 mock 实跑全链路）**：`PROMO=RECORDING` → `RECORD=FILE_WRITTEN_CONTENT_UNVERIFIED` → `CLEAN=HOOK_REMOVED` → `PROMO=STOPPED_VERIFIED`，`MOCK_CHAIN=0`；JS 提取 1200B 过 `node --check`；`safePkg/safeNum` 削注入串
  - **本轮踩的坑**：① dex 门槛里 emoji 是 supplementary 字符、dex 用 CESU-8 编码，Python 标准 UTF-8 `.encode()` 找不到 → 换成不含 emoji 的子串；② 编译期 `PATH` 覆盖掉 `/usr/local/bin`，`node` 报 127 → 改绝对路径；③ mock 里非交互 sh 的 screenrecord 不响应 SIGINT，`kill -0` 仍活 → 停止链路加 SIGTERM 兜底并如实标注；④ `nohup setsid` 照旧让工具报 TimeoutError，进程实际已起，按 `ps` 判定
  - **构建**：首轮 ROOT_GONE 恢复缓存 + 工具链复制，全量 3m51s；修门槛后 ROOT_ALIVE 只 cp 4 个改动文件，最终 **2m37s / 4 executed, 33 up-to-date**，`v60.done=0`
  - ⚠ **真机未验**：你这台 OriginOS 5 / y300i 上 frida 运行时、WMS 方法名是否匹配、SELinux 是否拦 attach、视频里目标窗口有没有画面、TERM 兜底后 mp4 能否播放，全部只做到编译 + 落盘 + JVM/mock 实跑，需装上逐条点
- **前一版：v59**
  - 路径：`/data/workspace/out/满血工具箱-debug-v59.apk`
  - 大小：28885450 字节，mtime 2026-11-12 23:30
  - sha256：`76e0627d2521e5a93d9af0fe97e11a35c19fe5fda57dab40ad13f1f7fb41856c`
  - 源码包：`/data/workspace/out/满血工具箱-源码.zip` · 589130 字节 · sha256 `34a103edcecdf738ca7d5b39ae76bfa4163fa4ad8ec6fa197de374d35d7c3f5b`
  - **versionCode `59` / versionName `2.27.0-full.v59`**（aapt2 badging 实测）
  - 校验：`GRADLE_EXIT=0` + dex 22 个新字符串 `ALL_HIT` + `VERSION_CODE=59` + 空洞仅 4 个 `libandroidx.graphics.path.so` padding（共 26891 字节） + JVM 探针 `ALL=695 / GROUPS=45 / G45=11 / G44=8` + 13 个脚本 `bash -n` 全过 + `zipalign -c 4` / apksigner 证书 SHA-256 `c7226f71...` 与 v38~v58 一致 → 可覆盖；`BUILD SUCCESSFUL` 不作依据
  - **新增 G45「录屏时临时关闭 FLAG_SECURE」11 条**（全表 **684 → 695 条 / 44 → 45 组**）：新建 `core/SecureCaptureSession.kt`，另改 `CapabilityRegistry.kt`（注册 + 3 处 note 口径）、`SecureCaptureTools.kt` FAQ、`SystemAppTools.kt` 文件头/FAQ；**无新页面、底栏仍 5 项**
  - **用户场景**：自己开发的加解密应用为了炫技把签名校验、网络服务端验证、根目录文件验证都做齐，还加了 FLAG_SECURE，现在要录宣传视频。v58 的 `secx.attach` 是 frida attach【目标应用进程】，很容易撞上自己的反注入检测 / 让校验结果异常 → 那条通道对他等于没用
  - **A 首选（零注入，字面意义的「录屏时暂时禁用」）**：`secz.owner_toggle` 把 `addFlags(FLAG_SECURE)` 改成「标记文件存在就跳过」的条件式（用同一签名证书重编 → 运行时签名校验不变；服务端若验 APK 全量摘要需同步白名单）；`secz.marker_on/off` 写/删标记都回读；`secz.session` 一键后台（写标记 → 录 → 自动删，runner 带 EXIT/INT/TERM **trap**，异常退出也清标记）；`secz.status` 只读回读；`secz.stop` 三项回读（进程不在 + 标记已删 + mp4 非空）全过才报 `STOP=CLEANED_VERIFIED`
  - **B 兜底（连包都不改）**：`secz.wms_script / wms_attach / wms_restore` 把动作放到 **system_server**，按包名 hook `WindowState.isSecureLocked()` 的返回值，`mAttrs.flags` 原值从头到尾不动、断开 hook 即恢复；**目标应用全程无 ptrace、无内存改写**。WMS 方法签名不匹配报 `WMS=HOOK_FAILED` 并 exit 2；缺 frida 运行时报 `WMS_ATTACH=NO_RUNTIME` exit 2；SELinux 可能拦 system_server attach、搞崩会软重启
  - **口径同步**：G43/G44 三处 note + SecureCaptureTools FAQ + SystemAppTools 文件头/FAQ 全部改口 —— G44 自身不碰 system_server，v59 G45 另有 system_server 定向通道（仅手动选择、仍需 frida、不做全局清除）；带反注入自检的应用改用 G45。仍不做全局清除、不写 framework 文件、不常驻、不做黑帧识别、不改捕获端 signature 特权
  - **验证（沙盒实跑 17 场景全过，`MOCK_REAL_EXIT=0`）**：标记写入/删除回读、会话立即返回 + trap 自动清标记 + mp4 落盘、自然结束后 stop 清理、人为留标记 → `STOP=INCOMPLETE` exit 2、缺 frida → exit 2、WMS 脚本 TARGET 注入 + `node --check` JS 语法通过、owner_toggle 只读。**取退出码用重定向到文件再读 `$?`，不用 `| tail`**（管道会吞退出码，台账里已记过又踩一次）
  - **本轮踩的坑**：① Kotlin raw string 里 runner heredoc 的裸 `$MARK / $rp / $OUT / $SEC / $rc` 被当成字符串模板 → 编译报 `Unresolved reference`，统一改成 `${D}VAR` 输出字面 `$`；② 口径替换时漏了右括号，`cap()` 参数错位报 `Unresolved reference 'it'`；③ 生成的 JS 首句 `var TARGET = $p;` 展开后**没有引号**（shell 变量值不含引号）→ JS 语法错、B 通道整条废掉，改成 `'$p'` 并加 `node --check` 兜住；④ `nohup setsid` 照旧让工具报 TimeoutError，进程实际已起，按 `ps` 判定不重复启动
  - **构建**：首轮 ROOT_GONE（`/var/tmp` 被清）恢复缓存 + 全量同步，1m54s 编译失败（上述 Kotlin 错）；修后 ROOT_ALIVE 只 cp 4 个改动文件，**3m52s / 9 executed, 28 up-to-date** 出 v59a；发现 JS 引号问题再修，第三次增量 `v59.done=0` 落定
  - ⚠ **真机未验**：你这台 OriginOS 5 / y300i 上标记文件能否被自己 app 读到、窗口重建是否重新读条件、`screenrecord` 后台与 SIGINT 收尾、system_server attach 是否被 SELinux 拦、视频里目标窗口有没有画面，全部只做到编译 + 落盘 + JVM/mock 实跑，需装上逐条点
- **前一版：v58**
  - 路径：`/data/workspace/out/满血工具箱-debug-v58.apk`
  - 大小：28852686 字节，mtime 2026-11-12 22:44
  - sha256：`3cbef257c71d073bc5105364574703be74c8854a7eec34bd75970c94d3dfbae7`
  - 源码包：`/data/workspace/out/满血工具箱-源码.zip` · 585858 字节 · sha256 `707ddfa42ef9ac4081aa0d57d2db887eaa5c75ed7e0b1dc5ae570c59c6e235fe`
  - **versionCode `58` / versionName `2.27.0-full.v58`**（aapt2 badging 实测）
  - 校验：`GRADLE_EXIT=0` + dex 18 个新字符串 `ALL_HIT` + `VERSION_CODE=58` + 无大空洞（仅 4 个 libandroidx.graphics.path.so padding，共 31615 字节） + JVM 探针 `PROBE_EXIT=0`（`ALL=684 / GROUPS=44 / G44=8`） + 9 个脚本 `bash -n` 全过，六道门槛同时满足才落盘；`BUILD SUCCESSFUL` 不作依据。zip 170 entries / zipalign `-c 4` 通过 / 签名证书 SHA-256 `c7226f7139480541429b68c795cd797cab5d46d2dc64f5c87e9a8078195397c8` 与 v38~v57 一致 → 可覆盖
  - **新增 G44「FLAG_SECURE 定向调试」8 条**（全表 **676 → 684 条 / 43 → 44 组**）：新建 `core/SecureCaptureTools.kt`，只改 3 个源码文件（+ `SystemAppTools.kt` 的 FAQ 口径 + `CapabilityRegistry.kt`），**无新页面、底栏仍 5 项**
  - **口径修正（用户指出 v57 逻辑搞笑）**：v57 把「绕过 FLAG_SECURE 录屏」整体类比成「拆掉所有应用自己声明的保密保护」并拒绝，还类比拒绝内置 Kc exploit。用户指出：自己开发的应用误加了保护内容、只想录自己那个界面调试，跟「给别人手机 root 后拆别人保护」根本不是一回事 —— **这个区分成立，v57 定性上纲上线了**。v58 撤回该结论并补定向通道；`sec.faq` 标题 / 正文 / `SystemAppTools` 文件头注释三处同步改口径
  - **G44 四条硬边界**：① 只对参数里填的那一个包名生效（`frida -U -n <包名>`）② 单次会话、断开 / 杀进程即恢复、不常驻、不写系统状态 ③ 不注入 system_server、不 hook WMS、不改 framework、不写开机自启模块 ④ **不提供「全局清除」开关**，也不做成能跑在别人手机上的通用工具
  - **8 条能力**：`secx.owner_fix`（首选：删掉 `addFlags(FLAG_SECURE)` 重编，零风险 100% 生效，只读查 debuggable）、`secx.probe`（窗口 secure 线索 + frida/id/getenforce，读不到写「无法判定」）、`secx.script`（生成 1248B 定向 Frida JS 到 `/data/local/tmp/ht_secx/` 与 Download，只 hook 本次 attach 进程的 `Window.setFlags/addFlags` 清 0x2000 位 + `Java.choose` 清现有窗口）、`secx.attach`（ROOT_ONLY，缺 frida 客户端 / frida-server / 脚本 / 报错一律 `exit 2` 报「未执行」）、`secx.record`（只报 `RECORD=FILE_WRITTEN_CONTENT_UNVERIFIED`，不做黑帧识别、不把有文件说成已绕过）、`secx.detach`（kill 后**回读进程不在**才删标记并报 `DETACH=STOPPED_VERIFIED`）、`secx.verify`（只读会话与窗口状态）、`secx.faq`
  - **外部依赖如实写**：本工具**不自带注入器**，需要设备侧 root 起的 frida-server + 一个 frida 客户端；Shizuku shell(2000) 通常不足以 ptrace 别的包，故 attach 只走 Root。缺任一项直接失败，绝不拿命令返回 0 装成功
  - **技术边界没变**：`CAPTURE_SECURE_OUTPUT` / `CAPTURE_VIDEO_OUTPUT` 是 signature 级、要求平台证书同签名；priv-app 白名单 / root / Dhizuku 都补不上。FLAG_SECURE 是窗口 LayoutParams 位，WMS/SurfaceFlinger 据此排除 layer，不注入目标进程就没有「只清这一个窗口」的系统 API
  - **验证（mock 实跑 7 场景）**：无 frida → `ATTACH=NO_RUNTIME` exit 2；有 frida 没脚本 → exit 2；全齐备 → 读到 `[ht] READY`、写出 pid；detach → 回读确认 pid 文件已删；detach 无会话 → `DETACH=NO_SESSION` exit 0；script 真生成 1248B JS + Download 副本；**screenrecord 返回 0 但没产出 mp4 → exit 3 报 ✗**（不把 rc=0 当成功）。`q()` 单引号转义实测输出 `p='com.example.app'` / `out='/sdcard/Download/a.mp4'`
  - **构建**：按交接思路 `ROOT_ALIVE` 只 cp 3 个改动文件，**2m29s / 12 executed, 25 up-to-date**（v57 全量 37 executed）。`nohup setsid` 照旧让工具报 `TimeoutError`，进程实际已起（历史已记）；中途一次传输 EOF，检查日志确认产物已全部落盘、未重跑。生成器 `gen_v58.py` 加了幂等保护（重复运行不会重复插 G44）；首版 `q()` 少转义一层反斜杠，修掉后编译一次过
  - ⚠ **真机未验**：你这台 OriginOS 5 / y300i 上有没有 frida 运行时、attach 能否成功、`secx.record` 出来的视频是否真有画面（而非黑帧）、detach 是否干净，全部只做到编译 + 落盘 + JVM/mock 实跑，需装上逐条点
- **前一版：v57**
  - 路径：`/data/workspace/out/满血工具箱-debug-v57.apk` · 28836302 字节 · sha256 `4abd2174a0c22b6543ce57896baae76f1dfe87c83e0944b24bda8f6c9f7ea365` · versionCode 57
  - G42「系统应用 / priv-app」10 条 + G43「FLAG_SECURE 诊断」7 条，676 条 / 43 组；**G43 的一刀切定性已在 v58 修正**，详见上面「口径修正」

## 已完成（有落盘 APK 可验证）

- **v62（验机组补写入实测，本会话完成收尾）**：717 条 / 46 组；G43 +2；只改 3 个源码文件；⚠ 真机未验
- **v61（DSU 侧载 + 验机组编译出包）**：715 条 / 46 组；G46 16 条；删录屏整块；⚠ 真机未验
- **v60（本轮出包，宣传片一键录制 · 临时）**：详见「当前版本」章节；只改 4 个源码文件（含 1 个新建），698 条 / 46 组；⚠ 真机未验
- **v58（本轮出包，FLAG_SECURE 定向调试）**：详见「当前版本」章节；撤回 v57 上纲上线的一刀切定性；只改 3 个源码文件（含 1 个新建），684 条 / 44 组；⚠ 真机未验
- **v57（本轮出包，系统应用 + FLAG_SECURE 诊断）**：详见「当前版本」章节；只改 2 个源码文件（+ 新建 1 个），能力数 659 → 676 / 43 组；G43 绕过 FLAG_SECURE 明确不做、不留假按钮；⚠ 真机未验
- **v56（本轮出包，图 115 四条规范 + zygote 放开 + am restart 软重启）**：详见「当前版本」章节；
  只改 5 个源码文件（SeccompPolicyTools / SeccompTools / ToolboxV26 / CapabilityRegistry / SeccompPolicyScreen）+ 构建脚本门槛；
  能力数 651 → 659 / 41 组；⚠ 真机未验
- **v55（本轮出包，Seccomp 模式组）**：用户「加个功能：修改 seccomp 模式」
  - 先查证并立账：seccomp 单向不可逆，没有来回切的模式开关；能真改的只有日志 sysctl 与 zygote 联动两条，其余四条不做假按钮
  - 新增 G40 14 条 + `SeccompTools.kt` + SDK 两分支；所有可写项都带回读校验，`sc.off` 不宣称已关、强制用户跑 `sc.verify`
  - 详见「当前版本」章节；⚠ 真机未验
- **v54（本轮出包，检测页整页可滚）**：用户图 114「为什么结果出来之后界面不能翻动了」
  - 根因：不可滚的根 `Column` + `weight(1f)` 的内嵌 `LazyColumn`；结果出来后汇总卡 / 会话卡变长吃光剩余高度
  - 修：单一 `LazyColumn` 统一滚动容器，头部拆 5 个 `item`，列表 `item`/`items` 直接接上；只改 `RootCheckScreen.kt`
  - 详见「当前版本」章节；⚠ 真机滚动未验
- **v53（本轮出包，环境检测口径修正 + 临时会话状态灯）**：详见「当前版本」章节；只改 3 个文件（`core/RootCheck.kt`、`ui/RootCheckScreen.kt`、`core/CapabilityRegistry.kt`），能力数 636 → 637 / 39 组，底栏仍 5 项、v20 预测返回架构未动

- v2~v38 逐版 APK 均在 `/data/workspace/` 落盘，功能迭代见 README
- **v39（本轮出包）**：能力库收藏置顶 / 最近用过 / 按身份与风险筛选 / 「显示危险功能」真隐藏开关；
  按键面板收成 5 常用 + 更多；应用备份（安装包 + root 下 CE/DE 数据）；硬件自检；
  按应用筛选的通知历史；显示类一组；桌面快捷方式开关
  - ⚠ 这些模块**只保证编译通过、打进 APK**，未逐条在真机上验过，不等于「能用」
- **v51（本轮出包，根目录可达 + 路径选择器）**：用户问「管理所有文件模式下为什么不能进
  根目录？MT 管理器都可以」「备份应用、刷写分区之类为什么不能打开内置管理器选目录」
  - 问题 ① 根因（代码层，不装成真机百分百确定）：`FileOps.listLocal` 把
    `File.canRead()` 当硬门槛，而 Android 14+ / OriginOS 等 ROM 对 rootfs 的
    `access(R_OK)` 或 `File.listFiles()` 会返回 false / null，`opendir` 其实仍能列；
    一旦命中就直接返回「应用自身无读权限」空列表，`FileManagerScreen.load` 在 LOCAL 档
    **没有任何自动升级**，于是点「根目录 /」书签看到空白，被当成「不能进」。
    另：原书签「根目录 /」排第 8 位，横向书签条一屏看不到，也容易被当成没入口。
    MT 不做这个前置判断、列不动就换通道，所以它能列根目录
  - 修 ①：`listLocal` 去掉 canRead 硬拦 → `listFiles()` → `java.nio.file.Files.newDirectoryStream`
    兜底 → 真都不行才置 `FileListing.denied=true`；`load()` 见 denied 自动
    `Engine.raw(listCmd, SHIZUKU)` → 失败升 ROOT，`usedMode` 标注 + hint 写明；
    书签把「根目录 /」提到第 1 位；`localReadableHint("/")` 改成准确文案
  - 问题 ②：`ParamSpec.picker` 只有 `app` / `perm`，所有路径参数（img/out/backup/path/dst）
    全靠手填，执行弹窗里没有任何「选目录」入口
  - 修 ②：picker 扩为 `file`（点文件即选）/ `dir`（只选目录，底栏「✓ 选择当前目录」）/
    `path`（两者皆可）；新建 `ui/PathPicker.kt` 的 `PathPickerDialog`，
    与执行器**平级**弹出避免嵌套 Dialog 抢 dismiss；列目录共用 FileOps
    （应用自身 → Shizuku → Root 自动升级），含书签、路径输入、上一级、刷新、身份标注。
    `CapabilitiesScreen` 参数区按 picker 显示「📂 用内置文件管理器选…」
  - 覆盖范围（JVM 探针逐条核对）：`part.write[img]=file`、`part.read[out]=path`、
    `part.verify[backup]=dir`、`part.restore_ziku[backup]=dir`、
    `backup.root_restore[path]=dir`、`backup.ab_extract[path]=path dst=dir`、
    文件管理组全部 `path`/`dst` 等，共 **38 个路径参数**
  - 只改 6 个文件（含 1 个新建）：`core/FileOps.kt`、`ui/FileManagerScreen.kt`、
    `core/Capability.kt`、`core/CapabilityRegistry.kt`、`ui/PathPicker.kt`、
    `ui/CapabilitiesScreen.kt`；**能力数不变 616 / 38 组**
- **v50（本轮出包，修 615/616 差额 + 首页自查）**：用户图 113 显示
  「已登记 616 条，当前身份组合下可执行 615 条」，身份梯子 8/8 全绿、root 也给了，问差哪条
  - **精确诊断**（`.build/CountProbe.java` 复刻 `Engine.computeAvailableCount`，加载 v49 编译产物）：
    全部 9 个后端可用 → 616；只要 `DO` 不可用 → **615，唯一差额 `act.do_status`**
  - 根因：该能力 v26 起只声明 `listOf(Backend.DO)`，sdk=`dpm.hide_status`；
    `SelfOwnerBackend.available()` 要求 `isDeviceOwnerApp(本包)` / `isProfileOwnerApp(本包)`。
    用户是 Dhizuku 共享 DO，本应用不是 owner → DO=false。
    **Root 补不上**：计数只遍历 `cap.backends` 声明的后端，不会拿 ROOT 兜底。
    另外首页「8/8」是 `Identity.entries`（8 级），**DO 是第 9 个 handler、不计入梯子**，
    所以「8/8 全绿」和「615 条」并不矛盾
  - 修 ①：`act.do_status` 的 backends 改 `listOf(Backend.DO, Backend.DHIZUKU)`；
    `DhizukuBackend` 的 when 把 `"hide_status"` 与 `"freeze_state"` 并列（读同一组
    isApplicationHidden/isPackageSuspended/isUninstallBlocked，v28 已修好 owner Context，
    真实可跑，不是假放行）。note 改成说明两种 owner 通道
  - 修 ②：`Engine.computeUnavailable(s, forced)` 返回「跑不了的能力 + 原因」，
    只读布尔表零 IPC；诊断文案用本地 `bTag()` 中文短名，不触发 BackendPolicy 的 StateFlow 初始化
  - 修 ③：首页能力盘点卡在差额 > 0 时显示「其中 N 条当前身份跑不了 · 点这看是哪条」，
    点开 M3 AlertDialog 列出能力标题 / id / 分组 / 原因，并说明 8/8 与 DO 不是同一套计数
  - 只改 4 个文件：`CapabilityRegistry.kt`、`DhizukuBackend.kt`、`Engine.kt`、`HomeScreen.kt`；
    **能力数不变 616 / 38 组**
- **v49（本轮出包，录屏执行中就地「停止」按钮）**：用户图 112 在
  「★ 录屏（等待结束）」执行弹窗里填 189 秒、点执行后转圈，问「停止录屏的按钮放哪了」
  - **v48 的真实死锁**：停止入口是能力库里**另一条独立能力** `ui.screenrecord_stop`，
    而执行弹窗是模态 `Dialog`，转圈时把能力库整页遮住 → 用户根本没法在同一屏点到它；
    只能先点「关闭」关掉弹窗（底层 screenrecord 进程独立、不会跟着停），再回能力库搜「停止录屏」。
    前台那条 v48 还没写 pid，停止只能靠 `pkill -2 screenrecord` 盲杀
  - 修 ①：执行弹窗在 `running && stoppable`（`ui.screenrecord` / `_bg`）时，
    按钮 Row 下方单独一行显示红色「**■ 停止录屏**」+ 提示；点击复用
    `ui.screenrecord_stop`，走 `Engine.run` 完整后端链，发 SIGINT 不 kill -9
  - 修 ②：「关闭」在执行中改文案「**关闭弹窗（录屏继续）**」，不再误导用户以为关掉就停
  - 修 ③：前台等待式录屏改用 `screenrecord ... & srp=$!; echo $srp > pid; wait $srp`
    写**真实 pid**（之前只有 `_bg` 写），并写 path 文件 → 停止能精准 `kill -2`，不再退回 pkill
  - 修 ④：SIGINT 通常让 screenrecord 退出码 130，v48 会 `exit $rc` 误报失败；
    现在只要 mp4 非空就判成功并输出「○ 已主动停止（退出码 130），视频已正常收尾」
  - 顺带说明：用户填的 **189 秒会被 AOSP `screenrecord` 自己 clamp 到 180**，不是本 app 限制
  - 只改 2 个文件：`core/CapabilityRegistry.kt`、`ui/CapabilitiesScreen.kt`；能力数不变
- **v48（本轮出包，修录屏 20 秒超时）**：用户吐槽「adb 录屏那条超时 20 秒，
  是不是不能录超过 20 秒」—— 属实，且 note 里还写着「长录屏请到终端页执行」把 bug 当 Usage
  - 根因：`ui.screenrecord` 没给 `timeoutSec`，吃了 `cap()` 的默认值 **20**；
    `screenrecord` 是阻塞命令，20 秒到点被 `destroy()` 砍掉，mp4 连 moov atom 都写不完
  - 修：`timeoutSec = 3600`（`ShellLikeBackend` coerce 到 1..3600）；**超时只是「最大等待」**，
    `screenrecord --time-limit` 到点自己退出，所以不是录制上限
  - 该条升级：时长默认 10 → **180 秒**、中文标签 + 1~3600 校验、路径用 `q()` 加引号、
    结束回读 `[ -s file ]`，没生成有效 mp4 一律 `exit 3` 判失败，不装成功
  - 新增 `ui.screenrecord_bg`（nohup + 全 fd 重定向，立即返回不占页面；pid/路径记在
    `/data/local/tmp/ht_screenrecord.*`）与 `ui.screenrecord_stop`（`kill -2` SIGINT 优雅收尾，
    等 3 秒回读文件大小，pid 丢了用 `pkill -2` 兜底）。这两条是瞬时命令，沿用 20 秒上限足够
  - 顺手把终端页默认超时 20 秒 → **1 分钟**（`mutableStateOf(1)→(2)`，自检重置同步），
    档位仍可选 5s / 20s / 1min / 3min / 10min
  - 诚实边界：**AOSP 原生 `screenrecord --time-limit` 硬上限通常就是 180 秒**，
    部分厂商 ROM 放宽；这是工具自身限制，不是本 app 的超时。要超过它需 MediaProjection
    或分段录制，本轮没做、也没装万能
  - 只改 2 个文件：`core/CapabilityRegistry.kt`、`ui/TerminalScreen.kt`
- **v47（本轮出包，标题自动缩放）**：用户图 111 指出
  「满血工具箱 · Android 15」的「15」被折到第二行很难看，要求**只给这个标题**做自动缩放
  - 只改 1 个文件 `ui/HyperRoot.kt`，`TopAppBar` 的 `title` 由
    `Text("满血工具箱 · Android 15")` 换成 `AutoSizeTitleText(...)`
  - 新增私有 composable：`BoxWithConstraints` 拿 title slot 的实际可用宽度 px，
    `rememberTextMeasurer()` 量「`softWrap=false / maxLines=1` 时的自然宽度」，
    从 `titleLarge`(22sp) 起按 0.94 逐档缩小，直到放得下；下限 12sp、最多 24 次迭代，
    极端窄屏兜底 `TextOverflow.Ellipsis`，**物理上不会折行**
  - 不用 `onTextLayout` 回调：不会在组合里反复触发重组，也不会被 ellipsis 误判
  - 不动标题文字、不动 `navigationIcon` / `actions` / 底部导航 / 任何其它页面；
    首页与所有子页共用同一个 `ToolboxTopBar`，一起生效，行为一致
  - 纯 UI 改动，能力数 614 条 / 38 组不变，预测返回架构不受影响
- **v46（本轮出包，能力库 / 首页布局重构）**：用户点名三处反人类
  - **能力库回归标准**：v39 塞进来的「⭐ 收藏固定顶部 + 🕒 最近用过 + ⚙ 选项弹窗」
    全部移除。现在只有：搜索框、身份 / 风险筛选 chips、按键面板、分组能力列表。
    `CapabilityRow` 改 `internal` 供新页面复用；空态文案改指「首页右上角 ⚙ 设置」
  - **收藏 / 最近使用：首页 + 独立 Activity**
    - 首页新增一张预览卡（**平铺**前 3 条收藏 + 前 3 条最近，每条可直接点开执行，
      点「打开 →」进完整页），不占能力库
    - 新增 `FavoritesActivity`（`exported=false`，Manifest 已注册）：M3 `TabRow`
      两个 tab（收藏 / 最近），各自平铺 `LazyColumn`，**没有任何折叠列表**；
      支持 ☆ 取消收藏、按 tab 清空、复用 `ExecutorDialog`
    - 和 SubActivity 一样是独立 Activity，**不注册任何返回回调** → 系统画
      cross-activity 预测动画，v20 架构不受影响（源码级核查：回调关键字只在注释里）
    - 「显示危险功能」关掉时这里也真隐藏，但会提示「有 N 条被隐藏」，不说成丢了
  - **首页右上角 ⚙ 设置**：`HomeSettingsDialog` 收纳「显示危险功能 / 桌面动态快捷
    方式 / 主页自定义显示的元素（9 个 Switch）/ 身份梯子默认展开 / 恢复默认」。
    能力库不再有选项弹窗
  - **首页精简**：新建 `HomePrefs`（SharedPreferences + StateFlow）。默认显示 6 块
    （能力盘点 / 收藏预览 / 后端策略 / 用户控制自救 / 快捷入口 / 身份梯子一行），
    **外观、预测式返回诊断、底部安全提示默认收进设置**；身份梯子默认折叠成
    「已激活 N/8 · 点开展开梯子」一行，展开后可再收起。关掉的卡片是真的移除，
    不是折叠占位
  - 实现上踩过一个坑并修掉：按 marker 逐段 `wrap()` 会让相邻段复用同一锚点，
    后一段的 `}` 落进前一段 `if {` 里 → 块变空、内容溢出。改成**一次性把 Column
    body 切成 8 段、每段独立并列包裹**，括号核对 160/160 平衡
  - 能力数不变 614 条 / 38 组（all.size；静态 542 个 `cap()` 调用点，纯 UI 无新增命令）
- **v45（本轮出包，图 110 崩溃后禁控解不开）**：用户点出两个连锁问题
  - **触发源**：用户早就在 v43 点过曲线页并遇到崩溃，只是当时我在编译没说。
    那是 `Chart` 里 `"%.1f ~ %.1f $unit"`（unit=`%`）的同类裸 `%` 崩溃 ——
    **v44 已修**（本轮 dex 回归验证仍在）。曲线页一崩 → `finishAll()` 不执行。
  - **真正的坑**：v43 耗电曲线用 `res.set_user_control` 把**本应用自己**禁控来保活，
    撤销只写在 `CurveService.finishAll() → SceneKeepAlive.stop()` 里。
    `onDestroy()` 里原本也没兜底 → 崩溃 / 服务被系统回收后，DO 策略**永远留着**：
    设置里强停不了、清数据不了、卸载不了本应用。能力库还只有「禁用 / 查询」，
    搜「用户控制」找不到任何恢复入口（用户截图只有 2 条）。
  - **修法（不靠 onDestroy，崩溃根本不走它）**：
    1. `SceneStore` 新增落盘 `user_control_disabled` 标志 + `curve_heartbeat` 心跳
       （`CurveService.sample()` 每秒写）+ `uc_note` 结果文本
    2. `HyperApplication.onCreate()` 延迟 1.2s 在 IO 协程跑 `recoverIfStale()`：
       标志为真（兼容旧版 `keepMode=="DO"`）且「active=false 或心跳超过 45s」
       → 自动跑 `res.clear_user_control` 清空；成功则清标志 / keep=NONE / end()；
       失败保留标志并在首页显示 ⚠ 与手动按钮。**心跳新鲜时绝不乱解**，不拆正常保活
    3. **时序保护**：守护 `am start` 拉起 App 时 `HomeRoot` 的 `resumeIfNeeded()`
       会抢在自检前把半死记录拉起来、写出新鲜心跳，导致自检误判「还在记录」而跳过。
       现在 `resumeIfNeeded` 也查心跳，超时就直接交给自检
    4. `SceneKeepAlive.stop()` 改为幂等：成功清标志 + keep=NONE，失败保留标志 →
       下次启动自动重试；`CurveService.onDestroy()` 补「非正常结束」兜底
    5. **能力库 G19 +3 条**：`res.clear_user_control` ★恢复用户控制（清空全部）、
       `res.unlock_self` ★解除本应用用户控制（崩溃自救，保留其它包）、
       `res.enable_user_control` 恢复指定包。三条在 `DhizukuBackend` 与
       `SelfOwnerBackend` **都**实现，且全部**回读列表校验**，仍残留就报 ✗ 不装成功
    6. 首页新增「🛡 用户控制自救」常显卡：显示自检结果 + 一键解除按钮 + 结果弹窗，
       自动解除失败（如 Dhizuku 没激活）时仍有手动路
  - 静态 542 个 `cap()` / 38 组（G19 res.* 11 条）；6 个场景状态机模拟：
    v43/44 崩溃残留→解、正常记录中→不解、正常停止后→跳过、撤销失败→重试、
    守护拉起心跳新鲜→不解、心跳超时→解，全部符合预期
- **v44（本轮出包，图 108/109 三处真机 bug）**：都能对上确定根因，不是猜
  1. **-273.0℃ 负数**：`thermal_zone*/temp` 单位是毫摄氏度，高通驱动用 **-273000（绝对零度）**
     表示「探头未连接」。v43 只做了 `|v|>1000 则 /1000` 换算，把哨兵直接显示成 -273.0℃。
     v44 过滤 `c < -50 || c > 200` 并单独计数，浮窗末尾显示「N 个探头未连接，已隐藏」；
     最多列 12 行避免遮挡。`scene.thermal_nodes` 保留原始输出但加了哨兵说明
  2. **CPU / GPU 未提供**：本地 `/proc/stat`（部分 ROM 限制）和 GPU sysfs
     （Android 10+ SELinux 拦截）都读不到，v43 只回退到 -1。v44 加 **Shizuku(shell 2000) 回退**：
     后台 daemon 线程每 3 秒用一条命令取两次 /proc/stat 快照 + 6 个 GPU 节点，
     结果写 `@Volatile` 缓存，UI 只读缓存不阻塞；本地节点优先、Shizuku 补位。
     页面新增「CPU / GPU 数据来源」卡显示当前通道与数值；新增 `scene.cpu_gpu_shizuku` 诊断能力
  3. **负载监视器一开就崩（确定根因）**：`f()` 原写 `"%.1f$suffix".format(v)`，
     suffix 默认 `"%"` → 运行时拼成 **`"%.1f%"`** → `String.format` 把结尾裸 `%` 当转换符起点 →
     `java.util.UnknownFormatConversionException: Conversion = '%'`。
     只有 **RAM 是正数**时会走到这行；CPU/GPU 为 -1 时走「未提供」分支不崩 ——
     所以「负载必崩、迷你/温度正常」完全对得上。修成 `"%.1f".format(v) + suffix`；
     同时修 `Chart` 里同类隐患 `"%.1f ~ %.1f $unit"`（unit=`%` 时同样会崩）。
     **JVM 实证**：旧串抛异常、新串输出 `62.5%`、曲线输出 `61.0 ~ 62.0 %`
  - 防御式加固：Choreographer 改为**只在打开帧率记录器时**懒启动（Service 无 Window 时
    无条件注册是另一个隐患）；`add()` / `textFor()` / `batteryLine()` / `ramPct()` 全链路
    `runCatching`；Shizuku / `top` 读取挪到 `HandlerThread`，主线程只读缓存；
    单窗口渲染异常只记 `lastError` 并跳过该帧，不再拖垮 Service；页面显示错误与数据源状态
  - 静态 539 个 cap() / 38 组（G38 11 条）
- **v43（本轮出包，Scene 风格功能）**：图 105~107 那批
  - 新页「📈 曲线 / 监视器」：充电 / 耗电曲线（功率 / 电量 / 温度三张 Compose Canvas 折线图 +
    平均功耗 / 能量 Wh / 理论续航统计卡），每秒采样、每 10 点落盘 CSV 供守护恢复
  - **充电不保活、耗电才保活**：开始耗电记录按 `DO setUserControlDisabledPackages(本包)`
    → 失败降级 Shizuku 守护进程（`pidof` 掉了 `am start` 拉起，靠 session 自动续画）
    → 再失败用通知使用权 / 无障碍系统绑定服务重连时 `resumeIfNeeded`；停止时全部撤销
    （DO 传空列表清空；守护用 `/data/local/tmp/hyper_curve_guard.stop` 标记退出，**不用 pkill**）
  - 省电熄屏：临时 5 秒休眠 + 亮度 0 + 退出 FLAG_KEEP_SCREEN_ON，PARTIAL_WAKE_LOCK 保采样；
    通知栏「退出省电熄屏」+ 页面「本次记录不再进入」；退出时恢复原 timeout / 亮度
  - 六个悬浮窗：负载 / 进程 / 线程 / 迷你 / 帧率 / 温度；单击折叠、双击关闭、拖动换位；
    进程排行走 Shizuku `top`，线程读 `/proc/self/task`，温度读 thermal_zone，帧率走 Choreographer
  - 读取后台应用：`dumpsys activity recents/processes`、`top`、温度/电流节点等 **10 条 G38 能力**
  - 底栏仍 5 项，SCENE 只从首页快捷入口 + 能力库 `scene.open_ui` 进
  - ⚠ 边界（不装万能）：帧率记录器只做**实时 FPS**，没做 Scene 那种完整逐帧记录文件；
    进程监视器需 Shizuku（Android 10+ hidepid）；悬浮窗需 SYSTEM_ALERT_WINDOW；
    省电熄屏需 WRITE_SETTINGS；电流节点读不到时功率曲线为 0 并在统计里明说；
    DO 保活需本应用是 DO 或 Dhizuku 已激活，三级都不可用会如实报 `NONE`
- **v42（本轮出包，硬件自检三处 bug）**：图 101~104 三个症状同一个病根——
  v39 加硬件自检时**只写了 SDK 调用，没补 Manifest 权限声明，也没处理 API 哨兵值**
  - 指纹：`AndroidManifest.xml` 缺 `USE_BIOMETRIC`（normal 级，安装即授予、不显示在运行时权限页），
    `BiometricManager.canAuthenticate()` 抛 SecurityException 被 `runCatching` 转成「查询失败」
  - 电池：`getIntProperty(CURRENT_AVERAGE)` / `getLongProperty(ENERGY_COUNTER)` 在驱动无数据时返回
    `Int.MIN_VALUE` / `Long.MIN_VALUE` 哨兵，被直接格式化成 `-2147483648 µA` /
    `-9223372036854775808 nWh`「负电量」
  - 麦克风：缺 `RECORD_AUDIO`（dangerous）→ `requestPermissions()` 连弹窗都不弹、直接回调 denied
  - 修：Manifest 补两条；麦克风已授权直接测（不依赖 ActivityResult 回调）；
    指纹失败给硬件特性兜底 + 说明；电池识别 MIN_VALUE/0 显示「本机未提供」，保留真实负电流
  - ⚠ **三个修复均只做沙盒静态/落盘验证，未真机实测**：指纹能否读、授权框能否弹、
    电池显示是否正常，需装 v42 后由用户实测
- **v41（本轮出包，修版本号）**：`app/build.gradle.kts` 的 versionCode/versionName 不再手写
- **v40（本轮出包，图 89 落地）**：备份组做实 + 去掉 4 条半残占位
  - `backup.bu` 改成主链路：`bu backup`（系统 BackupManagerService，Shizuku shell 2000 免 root）
    → 预检 allowBackup/targetSdk/debuggable → 弹确认框 → 回读 magic+大小
    → 空壳/失败 `exit 2` → **v12 自动升级链切 Root** 跑 CE+DE 完整打包
  - 新增 `Capability.rootCommand`（ROOT 后端改跑别的命令）与 `defaultTimeoutSec`（能力库默认超时，
    解决 v39 那条 20 秒就把弹确认框的 bu 杀掉的真 bug）；`ShellLikeBackend.execute` 按身份选命令
  - 删掉 4 条半残：`backup.probe`（只探测）、`backup.run_as`（仅 debuggable）、
    `backup.ab_info`（被 ab_list 覆盖）、`backup.vendor_ui`（只跳 vivo 互传界面的假入口）
  - 备份组 13 → 9 条；全表 **604 → 600 条**（反射核对）
  - ⚠ 仍**未逐条真机验证**；编译、落盘、dex 内容、shell 语法、空壳/有效两条路径均已在沙盒验证
- **v41（本轮出包）**：修「更新应用不更新版本号」
  - 根因：`app/build.gradle.kts` 里 `versionCode=38` / `versionName="2.27.0-full"` **硬编码**；
    历史 v34~v39 本来每轮 +1（33/2.22.0 → 38/2.27.0），**v40 那轮只改备份逻辑，漏了 +1**
    → 与 v39 完全相同 → 系统安装弹窗显示 `2.27.0-full (38) ▸ 2.27.0-full (38)`
  - 能装但看不出：debug 签名一致；Android 只拦「新 versionCode < 已装 versionCode」，相等允许覆盖
  - 改法：优先 `-PappVersion=N`（构建脚本显式传），没传则从 `out/` 里最大 vN 自动 +1 兜底；
    `versionName = "2.27.0-full.v$appVer"`，安装弹窗一眼可辨
  - 踩坑：`.gradle.kts` 顶层 `java.io.File` 里的 `java` 会被解析成 JavaPluginExtension →
    `Unresolved reference: io`，改 `file(...)`（Project.file）后过

## 未完成 / 未验证

- **v62 真机功能验证**：MT6768 / Lineage GSI 上 `df` 前后读数、`SEC_COUNT` 可读性、写入 256MB 的实际耗时与空间归还、安全门是否误拦 —— 只做到编译 + 落盘 + JVM/mock
- **v61 真机功能验证**：dynsystem / gsid 存在性、`VerificationActivity` 是否收第三方 GSI、`gsi_tool install` 参数格式、验机组 `od`/`strings`/`debugfs` 可用性 —— 只做到编译 + 落盘 + 脚本实跑
- ⚠ **v60 的「G46 宣传片一键录制真机验证」条目已作废**：该组在 v61 整组删除，不必再验
- **v60 真机功能验证**：G46 在你那台 OriginOS 5 / y300i 上的实际表现（frida 运行时、WMS 方法签名、SELinux attach、视频画面、TERM 兜底后的 mp4），全部只做到编译 + 落盘 + JVM/mock 实跑，未真机实测
- **v59 真机功能验证**：G45 两条路线在你那台 OriginOS 5 / y300i 上的实际表现（标记可见性、窗口重建、后台 screenrecord、system_server attach、视频画面），全部只做到编译 + 落盘 + JVM/沙盒 mock 实跑，未真机实测
- **v57 真机功能验证**：`sysapp.env` 探测结果、remount rw 是否被 AVB 拦、`sysapp.convert` 后 `sysapp.verify` 是否真判系统应用、`sysapp.rollback` 能否装回、`sysapp.bind` / umount、`sec.projection` 在 secure 窗口下的黑帧表现，全部只做到编译 + 落盘 + 沙盒静态/脚本实跑，未真机实测
- **v56 真机功能验证**：am restart 在 OriginOS 5 上是否可用（可能需 root）、bind mount 覆盖 /system policy、372B helper 的真实 BPF 装载、可回滚卡一键恢复 + 软重启，全部只做到编译 + 落盘 + 沙盒 mock 实跑，未真机实测
- v39 新增模块的**真机功能验证**（本轮只做到编译 + 落盘 + 完整性 + 同签名）
- **免 root 取应用数据（vivo 互传通道）—— v40 已纠正结论**：

  ⚠ **v39 台账这里写的「暂不做假实现」是过时的、与代码矛盾**：v39 其实已经有 `bu backup`，
  v40 把它做成主链路并删掉半残占位。
  `com.vivo.easyshare` 的 `privateFlags` 带 `PRIVILEGED`、持 `signature|privileged` 权限，注册
  `action = com.mov.action.backupmanager...` 的服务。vivo 本机它是 `/system/priv-app` 平台签名应用，
  真正读数据的是 `system_server` 里的 `BackupManager`（通道自 `adb backup` 时代就有，不需要 root）；
  在 OPPO/小米上则由对方系统的 `com.mov.action.backupmanager.impl` 服务读数据、经协议交给它，
  所以能跨厂商、不需平台签名。两个前提：目标应用 `allowBackup=true`；走「备份」语义，
  `cache` / `no_backup` 天然不在内，数据库经备份代理导出、可能延迟或不一致。
  **单机第三方能复刻的只有设备端那条**：`/system/bin/bu`（adb backup 的本地实现，只接受
  shell(2000)/root uid，Shizuku 直接可跑），v40 已做；**跨厂商互传联盟那条做不进来**——
  既没有平台签名、也没有「对方系统」替它读数据，所以不再留跳界面的假入口。
  完整数据仍要 root 直接 tar `/data/user/0`(CE) + `/data/user_de/0`(DE)，v40 用自动升级链串上。
  遗留边界：Android 12+ targetSdk≥31 排除 adb backup 数据、系统确认框需人工点、adb backup 已废弃。

## 上次成功构建的命令

- **本轮实际成功的命令（v62）**：后台 `nohup setsid bash /data/workspace/.build/v62.sh`（`B=/var/tmp/hypertoolbox-build`，`gradle :app:assembleDebug -PappVersion=62 --console=plain --no-daemon`，六道门槛全过才落盘），结论以 `out/满血工具箱-debug-v62.apk` + sha256 为准，`v62.done=0`；`ROOT_ALIVE` 只 cp 3 个改动文件，23s / 1 executed, 36 up-to-date
- **v61 实际成功的命令**：后台 `nohup setsid bash /data/workspace/.build/v61.sh`（同根，同版本参数 `-PappVersion=61`），`v61.done=0`
- **本轮踩的坑 / 提醒**：① 用户看到「重跑被杀」是**回复被中断**，产物与 `v62.log ALL_DONE` 都已落盘，不要重复编译；② `v62.sh` 开头做了「更新前备份」，但脚本**没写 STATUS.md**，台账同步要收尾补；③ 沙盒动态磁盘的 `df` 报 1PiB 且写文件后数字不动，mock 必须用受控 `df`，否则「前后对比」判定链验不出来；④ 编译期 `nohup setsid` 照旧可能让工具报 TimeoutError，进程其实活着，按 `ps` / `.done` 判定
- **本轮实际成功的命令（v60）**：后台 `nohup setsid bash /data/workspace/.build/v60.sh`（`B=/var/tmp/hypertoolbox-build`，`gradle :app:assembleDebug -PappVersion=60 --console=plain --no-daemon`，六道门槛全过才落盘），结论以 `out/满血工具箱-debug-v60.apk` + sha256 为准，`v60.done=0`。工具侧 `nohup setsid` 报 TimeoutError 但进程活着，按 `ps` 判定
- **v60 新增坑**：dex 字符串池用 CESU-8，supplementary 字符（emoji）不能用标准 UTF-8 子串查；编译期 PATH 覆盖后 node 要用绝对路径；mock 里 sh 不响应 SIGINT 需 TERM 兜底；`wait` 加 25s 超时轮询防构建挂死
- **本轮实际成功的命令（v59）**：后台 `nohup setsid bash /data/workspace/.build/v59.sh`（`B=/var/tmp/hypertoolbox-build`，`gradle :app:assembleDebug -PappVersion=59 --console=plain --no-daemon`，六道门槛全过才落盘），结论以 `out/满血工具箱-debug-v59.apk` + sha256 为准，`v59.done=0`。工具侧 `nohup setsid` 报 TimeoutError 但进程活着，按 `ps` 判定
- **v59 新增坑**：Kotlin raw string 里 shell 的 `$VAR` 必须写成 `${D}VAR`；生成 JS 时 shell 变量展开**不带引号**，字符串字面量要自己写 `'\$p'`；`node --check` 可当生成 JS 的语法门槛；验证脚本退出码别用管道取
- **本轮实际成功的命令（v57）**：后台 `nohup setsid bash /data/workspace/.build/v57.sh`（脚本内 `gradle :app:assembleDebug -PappVersion=57 --console=plain --no-daemon`，`B=/var/tmp/hypertoolbox-build`），以 `out/满血工具箱-debug-v57.apk` 落盘 + sha256 为结论，`v57.done=0`。gradle wrapper 被 MITM 拦仍用 `/data/workspace/tools/gradle-8.9/bin/gradle`；首轮全量 3m15s，修缩进后根存活只 cp 改动文件增量重跑
- **本轮实际成功的命令（v56）**：后台 `nohup setsid bash /data/workspace/.build/v56.sh`（脚本内 `gradle :app:assembleDebug -PappVersion=56 --console=plain --no-daemon`，`B=/var/tmp/hypertoolbox-build`），以 `out/满血工具箱-debug-v56.apk` 落盘 + sha256 为结论，`v56.done=0`。gradle wrapper 被 MITM 拦仍用 `/data/workspace/tools/gradle-8.9/bin/gradle`；构建根在会话内活住时只 cp 改动文件
- **新增已知坑**：① JVM 探针 classpath 必须含 `kotlin-stdlib` 主 jar（只挂 jdk8 会 `NoClassDefFoundError: kotlin/enums/EnumEntriesKt`）② `cmd 2>&1 | tail` 会让 `$?` 变成 tail 的 0，探针/验证必须重定向到文件再取真实退出码 ③ 构建脚本用 `nohup setsid` 后台跑，工具侧可能报 TimeoutError 但进程活着，先 `ps` 再决定，不要重复启动
- 历史（README 记录，v38 及之前）：`cd /data/workspace/HyperToolbox && ./gradlew :app:assembleDebug`
- **本轮实际成功的命令（v40，高速盘）**：见文末「v40 构建记录」，脚本
  `/data/workspace/.build/v40.sh`（步骤2 复制到 `/opt/htb40` → 步骤3 gradle → 落盘 + sha256）
- **v39 的命令（历史，慢盘 19m56s）**：
  ```
  cd /data/workspace/HyperToolbox
  nohup setsid env \
    JAVA_HOME=/data/workspace/tools/jdk17 \
    ANDROID_HOME=/data/workspace/tools/android-sdk \
    ANDROID_SDK_ROOT=/data/workspace/tools/android-sdk \
    PATH=/data/workspace/tools/jdk17/bin:/usr/bin:/bin \
    /data/workspace/tools/gradle-8.9/bin/gradle \
      :app:assembleDebug --console=plain --no-daemon \
    > /data/workspace/.build/v39final2.log 2>&1 < /dev/null &
  ```
  然后 `cp app/build/outputs/apk/debug/app-debug.apk /data/workspace/out/v39.apk`
- 结论以 `out/v39.apk` 落盘 + sha256 为准，不采信日志里的 `BUILD SUCCESSFUL` 字样
- 首轮（v39final.log）编译失败，4 个 Kotlin 错误，已修：
  `BackupTools.kt` 3 处 `$base` → `${D}base`；`CapabilityRegistry.kt:2239` `$p` → `${D}p`
  （裸 `$xxx` 被当成 Kotlin 插值，`D = "$"` 用来输出 shell 的美元符）

## 产物路径 + SHA256

| 版本 | 路径 | 大小 | sha256 |
|---|---|---|---|
| **v65** | `out/满血工具箱-debug-v65.apk` | 29262282 | `ad5862dddbbec28a0366c8384b4b808ea15951eda1e12dfa157a6ec693f48e45` |
| **v64** | `out/满血工具箱-debug-v64.apk` | 29229514 | `706c7f0cc294bd2c6124a2823ddbfcae02e0e1d294662846958b0e2d15878ddf` |
| **v62** | `/data/workspace/out/满血工具箱-debug-v62.apk` | 29016522 | `d5bb072326a273739741ae091328852bf713bf4237b996caf075c4f8fd43d538` |
| **v62 源码** | `/data/workspace/out/满血工具箱-源码.zip` | 见文件 | `68152a4b97de37c75429924c3e79e66436a15cbc3f60b890039083ec78e990b3` |
| **v61** | `/data/workspace/out/满血工具箱-debug-v61.apk` | 28983754 | `874c72ca4276daee5e38f8b35923c906f7a83a35b472a30fd4eb30b4d40cc628` |
| **v60** | `/data/workspace/out/满血工具箱-debug-v60.apk` | 28918218 | `52918528bf3866b50ee800d646a230bfcb99562456fb596a05c3713f47924fb1` |
| v60 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 597874 | `78bb043e1183a8307c42e5f96f6b4ab0e32a97cf866ecfe03470281710d2b7ed` |
| v38 | `/data/workspace/满血工具箱-debug-v38.apk` | 27672794 | `7369319aadd3cd2f7b10b1d59b3fd510826ce21158f3ce62b5d24055d592dffd` |
| **v39** | `/data/workspace/out/v39.apk` | 28016858 | `0ad7c8410f7f3c5773ee754b1c00d2c9d0f757acaae53cdbe7f73240603df2af` |
| **v40** | `/data/workspace/out/满血工具箱-debug-v40.apk` | 28016858 | `8c1cc0c97351ce5989039655e8ffd7534da8e8e252cea4ce328c52fb11031aeb` |
| **v41** | `/data/workspace/out/满血工具箱-debug-v41.apk` | 28016862 | `52a913f65d83aeb9a6e38b5970de7acddfb46e7657e63623b5dfb6fa0d1cc41d` |
| **v42** | `/data/workspace/out/满血工具箱-debug-v42.apk` | 28033318 | `5f9ed423780a3af89cdabf1fbffd6f84762fe47979ef7279bf0a50651e61bb49` |
| **v43** | `/data/workspace/out/满血工具箱-debug-v43.apk` | 28213686 | `b9bf6da6339df9da1850225d7e22b2e20b5e11cf96df100ca4cfd1af5dd4c23a` |
| **v44** | `/data/workspace/out/满血工具箱-debug-v44.apk` | 28230070 | `8ae493d79fd19cbcc2afffb32f7b1bdcaf37316a0a6685d959851840c3b6c66a` |
| **v45** | `/data/workspace/out/满血工具箱-debug-v45.apk` | 28279218 | `12ec8ada846ba8485a1b9d5dd71cce45d262fa0f86674923200306cc545a15c8` |
| **v46** | `/data/workspace/out/满血工具箱-debug-v46.apk` | 28328394 | `2a72d0045c5d5613bad46fd343f1b26e2fe0811b074c850e7ea7fcac99463da0` |
| **v47** | `/data/workspace/out/满血工具箱-debug-v47.apk` | 28328394 | `271af1fb7f6eec07a32180479fab9e1fd07d3431741b17d674bcb7ba7b23a40d` |
| **v48** | `/data/workspace/out/满血工具箱-debug-v48.apk` | 28344778 | `a0ef1fd1c7da500065be4956de3aa1497fe45d310720b6af66049ae0df2a0f92` |
| **v49** | `/data/workspace/out/满血工具箱-debug-v49.apk` | 28344782 | `552ea7b4e8f176c1f9d5692423432e5b0c3337af0c261d967f0e1b2080147d9f` |
| **v50** | `/data/workspace/out/满血工具箱-debug-v50.apk` | 28361162 | `7a09c397554cb92d9e19941cbc471b5382ffb85598e4a6cf6a4cceb73bb51503` |
| **v51** | `/data/workspace/out/满血工具箱-debug-v51.apk` | 28426698 | `156d094a2a3ab2beeb27b889ec6b52fa7095f0f4ad9e14f2652dfc81206d9f0c` |
| v43 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 466409 | `ba429aaff0d149e1d22f2e0e30690830a9957721c1bbf2f7d7a2fc33e1be7f74` |
| v44 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 472554 | `51e007e9cb8dc48d22355e2b177c130f1c53a0e561251fc31b6cc3d032c15c53` |
| v45 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 479360 | `4f11ffde055f31a16131671129e45516d647908410746ccae07e97aefa127ca9` |
| v46 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 488482 | `7e8d5aa8cbdf5b513cfa553025ce9bf458db1afd2561d6b90669adf49aeea6db` |
| v47 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 490697 | `1fddd172b342f7bf79901ea4d8ed295c7d22f3bf2497acf3bb8d0e2031a58d9a` |
| v48 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 494209 | `1a6a2c3da1a2c6102cbd785c7bc28b3c0b75e9354f55595d3fad2973040421b3` |
| v49 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 497226 | `58c43b50ab1f53227bb33cc87cfd97f7c4db0325e319030487eda55a26ed8e0b` |
| v50 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 501080 | `8c4fd4ef064f01aaf685d7ae0c130addd6b0eb55e23a363752440c6c5a3bdc74` |
| v51 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 507763 | `32c30a3c30621212e480c77d3ff8f2094f2789c972b5cd39971481c830d14a2f` |
| v52 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 528416 | `031482dbb5cde572c26b72442f07821caee3bbb335712a0ca042919b1a0a4bd1` |
| **v53** | `/data/workspace/out/满血工具箱-debug-v53.apk` | 28590542 | `1b2c762ffd71639ef13dd8555f2e5bf949d3db24d5bc25a676e631e8de1804e6` |
| **v54** | `/data/workspace/out/满血工具箱-debug-v54.apk` | 28590538 | `f11ee4c2d00197b30a89b5f9546bd97900861cf5e9c5ecef4ed21fd9aab7f6b9` |
| **v55** | `/data/workspace/out/满血工具箱-debug-v55.apk` | 28639690 | `43433fedba8ac66f48da8fe01bede6eae44edaf7a2ec0ba73a3cfe1bcb74836c` |
| v55 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 551345 | `52377816f0871ad14d03b323cf791626fd7ea8ce764ca10259c6f49adcefe9ad` |
| **v56** | `/data/workspace/out/满血工具箱-debug-v56.apk` | 28787146 | `d7abf6b26538894aee346fa7ccf21e03ccce42f1426846a36d712a46e67508fa` |
| v56 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 565204 | `57525bc89c3eff9d86e58525e1808b26c25384b8ed133153300244106f809948` |
| **v58** | `/data/workspace/out/满血工具箱-debug-v58.apk` | 28852686 | `3cbef257c71d073bc5105364574703be74c8854a7eec34bd75970c94d3dfbae7` |
| v58 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 585858 | `707ddfa42ef9ac4081aa0d57d2db887eaa5c75ed7e0b1dc5ae570c59c6e235fe` |
| **v59** | `/data/workspace/out/满血工具箱-debug-v59.apk` | 28885450 | `76e0627d2521e5a93d9af0fe97e11a35c19fe5fda57dab40ad13f1f7fb41856c` |
| v59 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 589130 | `34a103edcecdf738ca7d5b39ae76bfa4163fa4ad8ec6fa197de374d35d7c3f5b` |
| v54 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 539951 | `be99da2c78185ff735a03112d4b762752d74e1d65da492c9b7820e5bd5a27a4f` |
| v53 源码 | `/data/workspace/out/满血工具箱-源码.zip` | 530131 | `5d533ac098dac1f5559b7714f9eefca353f4cc23db74167fd331489a61d68144` |

## 交接约定（2026-11-10 起生效）

### 产物命名（默认规则）
- APK 默认名：**`满血工具箱-debug-vN.apk`**（中文、带 `debug`、带递增版本号），与 v2~v38 历史一致
- 源码包：**`满血工具箱-源码.zip`**
- 产物放 `/data/workspace/out/`；用户提问是中文，命名也用中文
- 例外：某轮用户**显式指定**文件名/路径时按当轮指令（如 v39 那轮指定 `out/v39.apk`），
  但**下一轮自动回归默认命名**，不要把例外当成新规矩
- 用户已自认 `v39.apk` 那个短名是他当轮指定得不太对，不用再纠结，往后按默认来

### 构建参数来源（2026-11-10 已纠正归属）
- ⚠ **上一版台账这里写错了**：图 88 那段（`B=/var/tmp/hypertoolbox-build`、`pkill java`、
  删 `registry.bin`、`nohup run_build.sh`）**不是用户本机/WSL 的脚本，是本模型历史会话里
  自己用过的旧构建脚本**。用户贴图是给新会话看「你以前怎么干的」，不是让我照抄他的环境
- 「不用照抄我文字给你的脚本」= 不机械复用聊天文字里逐行贴的命令；
  **但可以参考历史用过的思路 / 已执行过的代码**，不用从零重推
- 当前基线仍以本台账「上次成功构建的命令」为准：本地 `gradle-8.9` + jdk17 + android-sdk +
  腾讯源镜像 + `gradle.properties` 那组内存参数；不够或环境变了**直接问用户要**
- **本台账只记录产物 / 命令 / 坑，不包含历史推理内容**；用户表示若需要以前的思路或
  执行过的代码，他可以再提供 → 需要时开口要，别假定账本里已经有

### 历史构建思路（用户 2026-11-10 口述补入）
- 账本原本只记产物/命令/坑、**不含推理内容**；这三步是用户主动补的大致流程，记此备查：
  1. **查看已有代码，修改或添加**
  2. **复制所有编译所需程序等到高速盘**（对应下面「磁盘型 tmp 加速」，是同一件事）
  3. **编译（纠错等），出结果**
- 下轮若构建：按 1→2→3 走，第 2 步先 `df -T` / `mount` 确认是磁盘型 tmp 而非内存盘
- 结论仍只认「落盘文件 + sha256」，第 3 步的 `BUILD SUCCESSFUL` 字样不算数

### 旧脚本获取方式（用户原话「如果你需要以前的脚本你教我」）
- **当前不缺**：v39 那轮已用台账「上次成功构建的命令」出包，命令/环境/坑都在本文件里，
  不依赖旧脚本也能构建；不必专门去翻
- 真要对照/复现旧脚本时，**我直接开口说「把那段贴给我」即可**，别让用户猜格式。可给的形式：
  聊天里贴脚本文字、像图 88 那样截图、或把 `.sh` 文件传上来，三种都行
- ⚠ **本轮实际扫描有命中**（上一版台账写「无命中」是凭假设，已纠正）：
  `/data/workspace/.build/run_build.sh`（412 字节）还在，内容是
  `cd HyperToolbox` + 三个 env + `GRADLE_USER_HOME=/data/workspace/.gradle` +
  `gradle-8.9/bin/gradle :app:assembleDebug --console=plain --stacktrace` + 回写 `EXIT=$?`
  → 它**只覆盖第 3 步**，工具链仍指向慢分区 `tools/`，**没有第 2 步「复制到高速盘」**
- 图 88 那版（`B=/var/tmp/hypertoolbox-build` + 清 java daemon + 删 `registry.bin` +
  `nohup run_build.sh`）**未落盘**，`/var/tmp`、`/opt` 跨轮清空符合预期；
  若要对照那一版，仍按上面三种方式向用户要
- 教训：别用「跨轮会被清」的假设代替实际扫描结论——和「只认落盘文件 + sha256」是同一条纪律

### 版本号（v41 起强制）
- 历史人工递增在 **v40 断了**：v39/v40 都是 `versionCode=38 / 2.27.0-full`，安装器分不出版本，
  也是前面几轮「你没装新版吗」类误会的来源之一
- `app/build.gradle.kts` 现在自动推导：`-PappVersion=N` 优先；没传读 `/data/workspace/out/` 最大 vN + 1
- **每轮出包固定动作**：构建脚本传 `-PappVersion=N`（N = vN），落盘后 `aapt2 dump badging`
  核对 versionCode/versionName 相较上一版**确实变了**，写进台账
- versionName 形如 `2.27.0-full.v41`，`(41)` 是 versionCode；中间 39/40 不补，直接对齐 vN

### 构建加速（用户补充的关键信息）
- 之前 18~20 分钟慢，**主因不是 1 核 CPU，是 `/data/workspace/tools/` 所在持久分区 I/O 太慢**
- 构建时把 `jdk17` / `gradle-8.9` / `android-sdk` **复制或移动到基于磁盘的临时目录**再跑；
  注意是**磁盘型 tmp，不是挂载在内存上的那个 tmp（tmpfs / /dev/shm 那类）**
- 当轮构建里把 `JAVA_HOME` / `ANDROID_HOME` / gradle 可执行路径指到临时副本；
  母本仍留在 `tools/` 保证跨轮持久，临时副本用完即弃（`/opt`、`/var/tmp` 跨轮会被清，正好当轮用）
- 具体落点当轮用 `df -T` / `mount` 确认文件系统类型不是内存盘，别误用 tmpfs 把 2G 内存吃满
- 历史佐证：图 88 旧脚本的构建根就是 `/var/tmp/hypertoolbox-build`，和这条「挪到磁盘型 tmp」是同一思路，不是新发明

### 旧流程实证（图 92~100，用户 2026-11-10 提供）
- 构建根**固定** `/var/tmp/hypertoolbox-build`（磁盘型 tmp，非 tmpfs），`run_build.sh` 常驻在根下；
  日志 `$B/.build/build.log`
- 每轮**只 `cp` 本轮改动的少量源文件**到 `$B/HyperToolbox/`（图 98 是 4 个：
  `app/build.gradle.kts` / `core/FileOps.kt` / `core/CapabilityRegistry.kt` / `ui/FileManagerScreen.kt`），
  **不复制整工程、不复制工具链**
- 同步前 `python3` 改 `versionCode/versionName` 并 print 核对；同步后 `grep -o` 核对构建目录里的
  版本号与新字符串，再 `test -f "$B/run_build.sh"` 确认构建根还在
- **只有构建根被清空才「重建工具链再编」**（图 100）；正常情况下 `$B/HyperToolbox/app/build`
  与 `$B/gradle-home` 跨轮保留 → 真增量（图 93「已启动 v38 增量编译」）
- `nohup setsid ... &` 后台启动 + `sleep 90` 短轮询 `build.log`；启动调用报 `TimeoutError`
  但进程已起（图 94），别重复启动；编译期间**并行写 README**（图 92/94/95）
- 编译后固定验证：反射核对 + `bash -n` + 真实执行测试（图 96），再做落盘 + sha256

### v41 为什么反而慢（对照结论）
- v40/v41 每轮新建 `/opt/htbN`，且 `/opt` 跨轮被清空 → **每轮冷启动**
- `v41.sh` 里 `tar --exclude='./app/build' --exclude='./build' --exclude='./.gradle'`
  **主动丢掉全部中间产物与 Gradle 缓存** → 必然全量重编，即使 `/opt` 没被清也没得复用
- 每轮 `cp -a` 三套工具链（实测 978 MB），仅复制阶段就要几分钟
- 改 `app/build.gradle.kts`（版本号逻辑）触发 AGP 配置变更 → Kotlin 全量重编：
  v41 **8m35s** vs v40 **6m11s**（v40 全量但没动配置文件）
- 长 `sleep` 轮询触发 502 → 沙盒重启清空 `/opt` → 又完整重跑一次复制

### 下轮构建固定动作（提速版，v42 起）
1. 开头 `cat STATUS.md`；`df -T` 确认 `/var/tmp` 是 overlay2（磁盘型，非 tmpfs）
2. 若 `$B=/var/tmp/hypertoolbox-build` 存在且 `$B/run_build.sh` 在 → **只 cp 本轮改动文件**，
   保留 `$B/HyperToolbox/app/build` 与 `$B/gradle-home`；不存在/被清空才重建工程 + 工具链
3. `GRADLE_USER_HOME=$B/gradle-home` 固定复用依赖缓存；`local.properties` 的 `sdk.dir` 指构建根内副本
4. 后台启动，显式传 `-PappVersion=N`；`sleep 60~90` 短轮询 `$B/.build/build.log`
5. 编译与 README 更新并行；编译后：反射 + `bash -n` + 真实执行测试 + `aapt2 dump badging`
   核对版本号 + 落盘 `sha256sum`
6. 记录 task 日志里 `UP-TO-DATE` 数量，确认是真增量还是仍被配置变更拖成全量
7. 结尾更新两份 STATUS.md；备份按用户要求单独留存


### v44 新增：跨会话缓存落地（解决 /var/tmp 每轮被清空）

- `/var/tmp/hypertoolbox-build` 跨会话会被沙盒清空，导致每轮全量 6~8 分钟。
- 现在编译后把两份中间产物备份到**持久分区** `/data/workspace/.build/cache/`：
  - `app-build.tar` 100 MB（Kotlin 增量缓存最关键）
  - `gradle-home.tar.aa..al` 12 个 90 MB 分卷（共 1.1 GB）
- **用分卷的原因**：单文件有 200 MB fsize 限制，v44 首轮备份 `gradle-home.tar`
  被截成 209715200 字节并报 `File size limit exceeded`；改 `tar | split -b 90m` 后
  `cat 分卷 | tar -tf -` 校验 exit=0、stderr 为空。
- `v44.sh` 的 STEP1 会先 `cat 分卷 | tar -xf -` 恢复再同步源码；
  **若根还活着（同一会话内），不要跑 v44.sh** —— 直接只 cp 改动文件 +
  `$B/run_build.sh N`，这才是用户教的真增量路径。
- v44 实测：首次全量失败一次（SceneCore.kt 替换时残留了旧 `topProcesses()` 两行尾巴，
  语法错），修掉后**增量重跑 3m41s / 16 executed / 21 UP-TO-DATE** 通过。

### 固定构建根已建立（v42 实际落地）
- ⚠ **v43 实测：`/var/tmp` 跨轮又被清空**，本轮重建了根 → 仍全量 6m40s / 37 executed / 3 UP-TO-DATE。
  「下轮真增量」的前提是根在同一会话内保留；跨会话清空就只能重建，属沙盒限制不是脚本退步
- `B=/var/tmp/hypertoolbox-build`：`df -T` 确认 overlay2 磁盘型（非 tmpfs）；
  内含 `HyperToolbox/`（工程）、`tools/{jdk17,gradle-8.9,android-sdk}`、`gradle-home/`、
  `.build/{build.log,setup.log}`、**`run_build.sh`**
- `run_build.sh` 用法：`run_build.sh <N>`（N=vN）→ `gradle :app:assembleDebug -PappVersion=N
  --console=plain --no-daemon` → 自动 cp 到 `/data/workspace/out/满血工具箱-debug-vN.apk` → 写 GRADLE_EXIT
- **后续每轮只需**：`cp` 本轮改动的少量源文件到 `$B/HyperToolbox/` → `run_build.sh N` →
  短轮询 `$B/.build/build.log`（60~90s）→ 落盘 + sha256 + badging 校验；
  **不要重新复制工程/工具链、不要删 `app/build` 与 `gradle-home`**
- v42 是**首次建立根**，必然全量：`BUILD SUCCESSFUL in 6m30s / 37 actionable tasks: 37 executed`
  （仅 3 个 `UP-TO-DATE`）；下轮若只改 Kotlin 源文件，应看到大量 `UP-TO-DATE`，用这个数确认真增量
- ⚠ 若发现 `$B` 不存在（跨轮被清）→ 才重新跑 `/data/workspace/.build/v42.sh` 那套建立流程

## 已知坑（沙盒）

### v53 本轮新增（重要，避免重复踩）
- **① 假产物**：持久缓存 `app-build.tar` 内含 `build/outputs/apk/debug/app-debug.apk`，是 **v52 的旧包**。
  首轮构建因工具调用超时被中断，脚本仍执行到 `cp` 把旧包复制成 `out/满血工具箱-debug-v53.apk`
  → `versionCode=52`、dex 无 v53 代码、带 1.65MB 中间态空洞。**已删除并重编**。
  以后构建脚本必须先 `rm -f $APK`，编译后验「dex 新字符串 + badging versionCode」两条门槛，全过才落盘。
- **② gradle 发行版复制漏 jar**：`cp -a` 报 `skipping file ... as it was replaced while being copied`，
  漏掉 `lib/plugins/gradle-plugins-jvm-test-suite-8.9.jar` → daemon 起不来
  `UnknownModuleException: Cannot locate JAR for module 'gradle-plugins-jvm-test-suite'`。
  对比母本/副本 jar 集合、补单个 jar 后重跑即过（5m19s / 37 executed）。
- **③ 缓存分卷 Stale file handle**：`cat $CACHE/gradle-home.tar.* | tar -xf -` 从第 5 个分卷起报
  `Stale file handle` + `Unexpected EOF`；但 `app-build.tar` 恢复成功、依赖缓存够用，编译仍通过。
- **④ 长前台调用**：>5min 的同步 bash 调用会触发工具层 502 / TimeoutError；
  改用 `nohup setsid ... &` 后台 + 60~90s 短轮询，日志写持久分区 `/data/workspace/.build/`，别只放 `/var/tmp`。


- 用户提供的环境：**1 核 / 2 GB 内存 / 无 swap / 动态磁盘 >10G / ulimit 已解**，下载建议腾讯源
- **gradle wrapper 被 MITM 拦**（PKIX：`Path does not chain with any of the trust anchors`）：
  改用 `/data/workspace/tools/gradle-8.9/bin/gradle`；仓库已配
  `http://mirrors.cloud.tencent.com/nexus/repository/maven-public/` + `isAllowInsecureProtocol = true`
- **OOM 反复出现**：2G 无 swap，`gradle.properties` 压到 `-Xmx768m / Metaspace 384m / CodeCache 192m`，
  `parallel=false`、`workers.max=2`、`kotlin.compiler.execution.strategy=in-process`。
  v39 实测 dex 阶段 daemon RSS 峰值 ~1.39 GB，未崩
- **高速盘实测（v40）**：`df -T` 确认 `/opt`、`/tmp`、`/var/tmp`、`/` 都是 `overlay2`（磁盘型，非 tmpfs）；`/data/workspace` 是 `virtiofs`。
  8MB 写测速：virtiofs **251.7ms** vs overlay `/opt` **5.7ms**（约 44×）。
  把工程 + jdk17/gradle-8.9/android-sdk + `.gradle` 缓存一起挪到 `/opt/htb40` 后，
  **全量构建 6m11s**（v39 慢盘 19m56s，约 3.2×）；编译期 daemon RSS 峰值 ~1.53 GB 未 OOM。
  ⚠ 本机**无 rsync**，排除旧 build 目录要用 `tar --exclude`，别用 `cp -a` 后再 `rm -rf`
  （`/opt` 上删含大量小文件的目录会报 `Directory not empty`）
- `/opt`、`/var/tmp` 跨轮次会被清空，工具链母本放 `/data/workspace/tools/`（持久）；
  ⚠ **但该分区 I/O 慢**，是构建耗时长的主因 → 按「交接约定」把工具链挪到磁盘型 tmp 当轮用
- ⚠ **`tar --exclude='./app/build' --exclude='./.gradle'` 等于主动冷启动**：v40/v41 的加速只解决了
  I/O 慢，没解决「缓存不复用」；下轮按「下轮构建固定动作」第 2 条改，别再排除中间产物
- ⚠ **改 `app/build.gradle.kts` 会让 AGP 判定配置变更 → Kotlin 全量重编**；版本号现由 `-PappVersion=N` 传入，不必再手写文件，但每轮 versionCode 变化仍可能触发重编，以 task 日志 `UP-TO-DATE` 数为准
- 长时间前台工具调用会被 502 / 超时切断 → `nohup setsid ... &` 后台 + 短轮询日志
  ⚠ 该启动调用本身常报 `TimeoutError`，**但进程已实际起来**；下一条命令查 `ps` + 日志即可，别重复启动
- ⚠ **不要 `pkill -f 'GradleDaemon'`**：`-f` 会匹配到执行它的那条 bash 自身命令行，把自己 SIGTERM 掉（exit -15）
- 单次全量构建约 18~20 分钟（依赖解析约 8 分钟 + Kotlin/dex 约 10 分钟），1 核慢，日志前期长时间只有
  welcome 头属正常，别误判卡死
- **`USE_BIOMETRIC` 是 normal 级权限**：Manifest 声明后安装即自动授予，**不会出现在
  「设置 → 应用权限」那种 dangerous/运行时列表里**。所以那页看着「权限都给够了」不能推出已声明；
  缺声明时 `BiometricManager.canAuthenticate()` 必抛 `SecurityException`
- **`RECORD_AUDIO` 缺 Manifest 声明时 `requestPermissions()` 不弹系统框、直接回调 denied**，
  系统权限页也不会出现「麦克风」项。判断「有没有给权限」要先看 Manifest，不是只看设置页
- **`BatteryManager.getIntProperty/getLongProperty` 用 `Int.MIN_VALUE` / `Long.MIN_VALUE` 当
  「驱动未提供」哨兵**（部分 ROM 返回 0），不是真实数值。电流为负＝放电属正常，
  判定要精确比 `Int.MIN_VALUE`/`Long.MIN_VALUE`/能量≤0，别一刀切把所有负数当无效
- Kotlin 字符串里写 shell 命令：所有 shell 变量用 `${D}var`（`D = "$"`），裸 `$var` 会被当插值而报
  `Unresolved reference` 或 `Function invocation 'p(...)' expected`
- 签名：`HyperToolbox/signing` 下 debug keystore，v3~v39 一致，可 `adb install -r` 覆盖

## 本轮（v39）结果

- 开头 `cat STATUS.md` ✓（已存在，读到审计基线）
- 审计：`out/` 为空的、38 个历史 APK 清单、v38 sha256 复核一致 ✓
- 本地 gradle 首次编译失败 4 个 Kotlin 错误 → 修复 → 第二次编译产物落盘 ✓
- `out/v39.apk`：28016858 字节，sha256 `0ad7c8410f7f3c5773ee754b1c00d2c9d0f757acaae53cdbe7f73240603df2af`
- zip 完整性 / 9 dex / apksigner 证书与 v38 一致 ✓
- 两份 STATUS.md 同步更新 ✓

## 2026-11-10 交接记录（本轮未构建）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户确认：v39 已下载到手机「下载」目录（26.7 MB），命名短了是他当轮指定得不太对
- 新增三条约定：默认命名 `满血工具箱-debug-vN.apk`、构建参数以台账为基线+可参考历史思路、
  工具链构建时挪到**磁盘型 tmp**（非内存盘）加速
- ⚠ 同日用户纠正：图 88 是**模型历史旧脚本**而非用户外部脚本；账本不含推理内容，
  需要历史思路/代码可向用户索取。上方「构建参数来源」已按此重写
- 本轮按用户要求**只确认理解，不编译、不出包**；当前最新可安装产物仍是 `out/v39.apk`
- 下轮若构建：先确认磁盘 tmp 落点 → 拷工具链 → 用台账命令 → 产物按默认命名 → 落盘 + sha256 才算数

## 2026-11-10 第二次交接纠正（本轮未构建）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 纠正上一轮把图 88 误标成「用户本机/WSL 脚本」：实为**本模型历史会话用过的旧构建脚本**
- 用户原意：不必照抄聊天文字里逐行给的命令，但**可参考以前用过的思路/代码**；
  历史推理内容与执行过的代码不在交接文件里，用户可按需再给
- 命名规则、磁盘型 tmp 加速两条不变
- 本轮仍只确认理解，**不编译、不出包**；最新可安装产物仍是 `out/v39.apk`

## 2026-11-10 第三次交接（本轮未构建）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户补入历史三步思路：看/改代码 → 复制工具链到高速盘 → 编译纠错出结果，已写入「交接约定」
- 用户表示旧脚本可按需提供；已记「当前不缺、需要时直接开口要、三种给法」
- 扫描沙盒旧脚本残留：**命中** `/data/workspace/.build/run_build.sh`（412B，仅第 3 步、无高速盘）；
  图 88 那版 `/var/tmp/hypertoolbox-build` 未落盘。已按实际结果纠正台账，不凭假设下结论
- 命名规则、磁盘型 tmp 加速、构建参数归属三条不变
- 本轮仍只确认理解，**不编译、不出包**；最新可安装产物仍是 `out/v39.apk`

## 2026-11-10 v40 构建记录（图 89 落地）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户要求：把图 89 那条免 root 取应用数据做进去，**把现有的半残的去掉**
- 审计发现：v39 已有 `bu backup`，但台账写「暂不做假实现」与代码矛盾；且 `ShellLikeBackend.execute`
  默认 **20 秒超时**，弹系统确认框的 bu 必然被杀 → 这才是真「半残」
- 改动：
  - `Capability` 加 `rootCommand` / `defaultTimeoutSec`；`cap()` 加 `rootCmd` / `timeoutSec`
  - `ShellLikeBackend.execute` 按 `kind` 选命令（ROOT 用 rootCommand），超时改读能力默认值
  - `BackupTools.buBackupScript` 重写：预检 + 可调等待(60/180/300/600) + 回读 magic/大小 + 空壳 exit 2
  - `rootDataScript` 加「② 自动升级」标识；`backup.bu` 配 `rootCmd` 做 CE+DE 兜底
  - 删 4 条半残能力 + BackupTools 里 3 个占位函数 + SdkBackend 的 ab_info 分支
- 构建（三步走）：`/data/workspace/.build/v40.sh` 后台执行 → `/opt/htb40`（overlay2 磁盘型）
  → `gradle :app:assembleDebug --no-daemon` → **6m11s / GRADLE_EXIT=0** → cp 到 out/
- 验证（只认落盘 + 实测，不采信日志里的 BUILD SUCCESSFUL）：
  - sha256 `8c1cc0c97351ce5989039655e8ffd7534da8e8e252cea4ce328c52fb11031aeb`，与 v39 不同
  - zip 170 entries / testzip 无坏项 / 9 dex / 签名证书与 v38/v39 一致
  - **dex 内容核对**：v40 新字符串 HIT；`backup.probe/run_as/ab_info/vendor_ui` 全部消失
  - 反射：`CAPS=600`、`BACKUP_CAPS=9`（v39 是 604 / 13）
  - 4 个新 shell 脚本 `bash -n` 全过；mock 实跑：1KB 空壳 → EXIT=2（触发升级）、
    有效 .ab → EXIT=0；`javap` 确认后端调了 `getRootCommand` / `getDefaultTimeoutSec`
- ⚠ 未做：真机逐条验证（确认框、vivo 互传边界、root 兜底在真机上的表现）
- 产物：`out/满血工具箱-debug-v40.apk` + `out/满血工具箱-源码.zip`（默认命名，已回归）

## 2026-11-10 v41 构建记录（修版本号）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户截图：v39 / v40 安装弹窗都显示 `2.27.0-full (38) ▸ 2.27.0-full (38)`，问为何不更新版本号
- 审计（aapt2 badging 实测）：
  | 包 | versionCode | versionName |
  |---|---|---|
  | v34 | 33 | 2.22.0-full |
  | v35 | 34 | 2.23.0-full |
  | v36 | 35 | 2.24.0-full |
  | v37 | 36 | 2.25.0-full |
  | v38 | 37 | 2.26.0-full |
  | v39 | 38 | 2.27.0-full |
  | **v40** | **38** | **2.27.0-full** ← 漏了 +1 |
  | **v41** | **41** | **2.27.0-full.v41** |
- 改动：仅 `app/build.gradle.kts`（自动推导 + `.vN` 后缀）；功能代码零改动
- 构建：`/data/workspace/.build/v41.sh`，`/opt/htb41`（overlay2 磁盘型）→ `gradle :app:assembleDebug -PappVersion=41`
  - 首轮失败：`.gradle.kts` 顶层 `java.io.File` 的 `java` 被当成 JavaPluginExtension → `Unresolved reference: io`
  - 改 `file(...)` 后重跑；⚠ 期间一次长轮询触发 502，**沙盒重启把 `/opt` 清空**，工具链副本没了 → 完整重跑复制
  - 最终 **8m35s / GRADLE_EXIT=0**（改 build.gradle.kts 触发全量 Kotlin 重编，比 v40 的 6m11s 慢）
- 验证（只认落盘 + 实测）：
  - sha256 `52a913f65d83aeb9a6e38b5970de7acddfb46e7657e63623b5dfb6fa0d1cc41d`，28016862 字节
  - aapt2：`versionCode='41' versionName='2.27.0-full.v41'`
  - zip 170 entries / testzip 无坏项 / 签名证书与 v38~v40 一致
  - dex 内 `2.27.0-full.v41` 字符串存在（AGP 把 versionName 编进 BuildConfig，dex 与 v40 不同属预期）
  - 源码包重新生成 435074 字节
- ⚠ 未做：真机安装弹窗截图验证（沙盒无设备）；按 aapt2 结论，装 v41 应显示
  `2.27.0-full (38) ▸ 2.27.0-full.v41 (41)`
- 环境备忘：**长 `sleep` 轮询会触发 502 且可能重启沙盒清空 `/opt`**，改用 60~90s 短轮询

## 2026-11-10 第四次交接（编译提速复盘，本轮仅对话）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户给了图 92~100（历史会话「处理过程」截图），要求：**仅对话、不改应用、不编译**，
  把提速结论记进交接文件，并**备份交接文件**
- 备份包：`/data/workspace/.build/backups/STATUS-备份-20261110-181739.zip`
  含 `before/`（本轮更新前两份快照，sha256 `65ad7f4adfc5c628046e4c4f06f239216f615f5cd68312e1c059fc8238b2bb19`）
  与 `after/`（本轮更新后两份）
- 最新可安装产物**仍是 v41**：`out/满血工具箱-debug-v41.apk` /
  `52a913f65d83aeb9a6e38b5970de7acddfb46e7657e63623b5dfb6fa0d1cc41d`；**本轮未产出任何 APK**
- 结论已写入「交接约定 → 构建加速」下三个新小节；核心：固定构建根、只同步改动文件、
  保留 Gradle 缓存与中间产物、后台 + 短轮询
- ⚠ 台账仍**只包含产物 / 命令 / 坑 / 规则**，不含历史推理内容；用户给的截图是操作记录，
  已按可执行条目归纳，不逐条复述思考

## 2026-11-10 v42 构建记录（硬件自检权限与哨兵值）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户图 101~104：指纹报 `Must have USE_BIOMETRIC permission`、电池显示
  `-2147483648 µA / -9223372036854775808 nWh`、麦克风「没拿到 RECORD_AUDIO 权限」，
  图 103 系统权限页显示已允许定位/短信/附近的设备/联系人/日历/通话记录等
- **先查代码再下结论**（用户多次强调「别猜了」）：
  - `app/src/main/AndroidManifest.xml` 里**确实没有** `USE_BIOMETRIC`、`RECORD_AUDIO`；
    图 103 列出的正是 Manifest 里已声明的 dangerous 权限 → 完全吻合
  - `HardwareScreen.kt:316` 调 `BiometricManager.canAuthenticate()`，被 `runCatching` 包成「查询失败」
  - `:355-356` 直接格式化两个 property，**无哨兵判定**
  - `:84-91` `micPerm.launch(RECORD_AUDIO)`，缺声明 → launcher 直接回调 `granted=false`
- 改动仅 2 个文件：`AndroidManifest.xml`（补两条权限）、`HardwareScreen.kt`
  （startMic 已授权直测 / 指纹兜底说明 / 电池哨兵判定 / 顶部注释更正）
- 构建：**首次建立固定根** `/var/tmp/hypertoolbox-build`，`/data/workspace/.build/v42.sh`，
  `run_build.sh 42`；6m30s 全量、37 tasks executed、3 UP-TO-DATE、无 OOM
- 验证（只认落盘 + 实测）：
  - sha256 `5f9ed423780a3af89cdabf1fbffd6f84762fe47979ef7279bf0a50651e61bb49`，28033318 字节
  - aapt2：`versionCode='42' versionName='2.27.0-full.v42'`；
    `dump permissions` 含 `USE_BIOMETRIC` + `RECORD_AUDIO`
  - zip 170 entries / testzip 无坏项 / 签名证书与 v38~v41 一致
  - dex 内 `本机未提供` / `Int.MIN_VALUE` / `startMic` / 两条权限名 全部命中
  - 哨兵判定用 Python 模拟 8 组输入：MIN_VALUE 与 0 → 「本机未提供」，真实负电流保留
- ⚠ **未真机验证**：指纹能否读、RECORD_AUDIO 授权框能否弹出、电池卡片显示，等用户装 v42 实测
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-185700.zip`（更新前/后各两份）

## 2026-11-10 v43 构建记录（Scene 风格功能）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 联网核实 `setUserControlDisabledPackages`（API 30+，DO/PO/持 MANAGE_DEVICE_POLICY_APPS_CONTROL）；
  工程里 `DhizukuBackend.kt:249` **已有** `dpm.set_user_control_disabled` 动作、
  `res.set_user_control` 能力，直接复用，没另造半残
- 改动文件 11 个：新增 `SceneCore.kt` / `MonitorOverlayService.kt` / `SceneScreen.kt`；
  改 `AndroidManifest.xml`（2 service + WAKE_LOCK）、`CapabilityRegistry.kt`（G38 10 条）、
  `SdkBackend.kt`（sdk.open_scene）、`HyperRoot.kt`（Page.SCENE + HomeRoot 恢复钩子）、
  `HomeScreen.kt`（入口）、两个 receivers（系统绑定服务重连恢复）
- 构建：`/data/workspace/.build/v43.sh` → 重建 `/var/tmp/hypertoolbox-build` → `run_build.sh 43`；
  `gradle :app:assembleDebug -PappVersion=43`，**6m40s / 37 executed / 3 UP-TO-DATE / 无 OOM**
  - 编译前趁复制阶段修了两组 Kotlin 数值类型隐患（Float/Int/Long 混用、`min()` → `minOrNull()`、
    `Color(Long)` → `Color(Int)`），并 cp 同步到构建根副本 → 一次编译通过
- 验证（只认落盘 + 实测）：
  - sha256 `b9bf6da6339df9da1850225d7e22b2e20b5e11cf96df100ca4cfd1af5dd4c23a`，28213686 字节
  - aapt2：`versionCode='43' versionName='2.27.0-full.v43'`；xmltree 含两个 service + WAKE_LOCK
  - zip 170 entries / testzip 无坏项 / 签名证书与 v38~v42 一致
  - dex 18 个新字符串全命中；守护脚本 + G38 命令模板 `bash -n` 全过；静态 538 个 cap() / 38 组
  - 源码包 `466409` 字节 / `ba429aaff0d149e1d22f2e0e30690830a9957721c1bbf2f7d7a2fc33e1be7f74`
- ⚠ **未真机验证**：曲线采样、六个悬浮窗、三级保活、省电熄屏、后台应用读取都要装 v43 实测；
  沙盒无设备，不把「编译通过」说成「能用」
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-193500.zip`（更新前/后各两份）

## 2026-11-10 v44 构建记录

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动文件 4 个：`SceneCore.kt`（SceneSources 重写：温度过滤 + Shizuku 回退 + 自动刷新）、
  `MonitorOverlayService.kt`（崩因修复 + 懒 Choreographer + 后台线程 + 全链路兜底）、
  `SceneScreen.kt`（Chart 同类修复 + 数据源状态卡）、
  `CapabilityRegistry.kt`（`scene.cpu_gpu_shizuku` + thermal_nodes 哨兵说明）
- 构建：`/data/workspace/.build/v44.sh` 重建根（根跨轮被清空）→ 首轮编译因
  `SceneCore.kt:356` 残留旧 `.getOrElse{}` 尾巴语法错失败 → 删 2 行后
  **只 cp 改动文件 + `run_build.sh 44` 增量重跑 → `BUILD SUCCESSFUL in 3m41s` / 16 executed / 21 UP-TO-DATE**
- 验证（只认落盘 + 实测）：
  - sha256 `8ae493d79fd19cbcc2afffb32f7b1bdcaf37316a0a6685d959851840c3b6c66a`，28230070 字节
  - aapt2：`versionCode='44' versionName='2.27.0-full.v44'`；签名证书与 v38~v43 一致
  - zip 170 entries / testzip 无坏项；dex 16 个新字符串全命中，
    `%.1f%%`（转义正确）/ `%.1f ~ %.1f` 存在，`%.1f ~ %.1f %` 不存在
  - **JVM 实证崩溃与修复**（`FmtCheck.java`）：`"%.1f%"` 抛
    `UnknownFormatConversionException: Conversion = '%'`；新写法输出 `62.5%`
  - 新增命令模板 `bash -n` 全过；静态 539 cap() / 38 组
  - 跨会话缓存：`app-build.tar` 102184960 字节、gradle-home 12 分卷，tar 列表校验 exit 0
- ⚠ **未真机验证**：三处修复都要装 v44 实测；沙盒无设备，不把「编译通过 + JVM 实证」
  说成「真机上一定好」。若仍崩，页面「CPU / GPU 数据来源」卡下面会显示 `lastError`
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-201200.zip`（更新前/后各两份）

## 2026-11-10 v45 构建记录

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动文件 7 个：`SceneCore.kt`（标志/心跳/自检/解锁/时序保护）、
  `CapabilityRegistry.kt`（+3 条恢复能力）、`DhizukuBackend.kt`（+3 action）、
  `SelfOwnerBackend.kt`（+3 action，本应用即 DO 时也能自救）、
  `HyperApplication.kt`（启动自检）、`HomeScreen.kt`（自救卡）、
  另 `DhizukuBackend` 类型收紧
- **构建**：`/var/tmp` 跨会话又被清空 → `.build/v45.sh` 从持久缓存恢复
  `app-build.tar` + 12 个 gradle-home 分卷 → 只同步源码 → 编译。
  `/data/workspace/.build/v45.sh`，`BUILD SUCCESSFUL in 2m44s / 37 executed`。
  未达 v44 那种 21 UP-TO-DATE，主因 `-PappVersion=45` 改了 versionName →
  BuildConfig 重生成触发下游重编；但 2m44s 对比冷启动 6~8 分钟，依赖缓存确实生效。
- 验证（只认落盘 + 实测）：
  - sha256 `12ec8ada846ba8485a1b9d5dd71cce45d262fa0f86674923200306cc545a15c8`，28279218 字节
  - aapt2：`versionCode='45' versionName='2.27.0-full.v45'`；签名证书与 v38~v44 一致
  - zip 170 entries / testzip 无坏项；dex 19 个新字符串全命中
  - **Chart 回归**：`%.1f ~ %.1f` 在、`%.1f ~ %.1f %` 不在、`%.1f%%` 已转义
  - 状态机 6 场景模拟全对；3 个新 action 在两个 DPM 后端都有实现
  - 缓存回备：`app-build.tar` 102471680 字节、gradle-home 12 分卷 1019M
- ⚠ **未真机验证**：装 v45 打开 App 后 `recoverIfStale()` 是否真能清掉用户当前的
  禁控状态，取决于 DO/Dhizuku 身份是否仍可用。失败时首页会显示 ⚠ 并给手动按钮，
  能力库也有 ★ 恢复用户控制 三条兜底。
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-204500.zip`

## 2026-11-10 v46 构建记录

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动 / 新增 8 个文件：新增 `core/HomePrefs.kt`、`ui/FavoritesActivity.kt`、
  `ui/HomeSettingsDialog.kt`；改 `ui/HomeScreen.kt`（切段并列包裹 + 折叠 + 收藏卡）、
  `ui/CapabilitiesScreen.kt`（移除收藏/最近/选项，CapabilityRow 改 internal）、
  `ui/HyperRoot.kt`（TopAppBar 加 ⚙）、`AndroidManifest.xml`（注册 FavoritesActivity）
- **构建**：`/var/tmp` 跨会话又被清空 → `.build/v46.sh` 从持久缓存恢复
  `app-build.tar` + 12 个 gradle-home 分卷 → 只同步源码 → 编译。
  `BUILD SUCCESSFUL in 3m51s / 37 executed`，仍是全量（改 versionName → BuildConfig
  重生成触发下游重编），但比冷启动 6~8 分钟快；缓存回备 102891520 B + 1019M 分卷
- 验证（只认落盘 + 实测）：
  - sha256 `2a72d0045c5d5613bad46fd343f1b26e2fe0811b074c850e7ea7fcac99463da0`，28328394 字节
  - aapt2：`versionCode='46' versionName='2.27.0-full.v46'`；签名证书与 v38~v45 一致
  - Manifest xmltree 实测 3 个 Activity：Main / Sub / **Favorites**（exported=false）
  - zip 170 entries / testzip 无坏项；dex 新字符串全命中；能力库旧字符串
    「⭐ 收藏（ / 🕒 最近用过（ / ⚙ 选项」全部消失
  - 回归：v45 自救链 5 个标记在、v44 Chart 修复在（`%.1f ~ %.1f %` 不在、`%.1f%%` 在）
  - 源码级：全工程无真实 `OnBackInvokedCallback` / `OnBackAnimationCallback` /
    `BackHandler` 注册（关键字只出现在注释与说明文本），预测返回架构保持
  - 静态矩阵：首页 9 块默认 6 显示 / 3 收进设置；身份梯子默认折叠；收藏页 2 Tab 平铺
- ⚠ **未真机验证**：⚙ 设置弹窗、收藏页 Tab 切换、首页显隐实时生效、新 Activity 的
  侧滑预测动画，都需装 v46 实测
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-212500.zip`

## 2026-11-10 v47 构建记录

- 开头读 `STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动：**仅** `app/src/main/java/com/hyper/toolbox/ui/HyperRoot.kt`
  （新增 6 个 import、`title` 换 composable、新增 `AutoSizeTitleText` ~38 行）
- **构建**：`/var/tmp` 跨会话又被清空 → `.build/v47.sh` 从持久缓存恢复
  `app-build.tar`(102912000 B) + 12 个 gradle-home 分卷 → 源码同步 → 编译。
  脚本里已按历史思路做了分支：**根活着时只 `cp` 改动文件**（本轮根被清，走了全量同步分支）。
  `BUILD SUCCESSFUL in 3m55s / 37 executed / 3 UP-TO-DATE`，缓存回备完成
- 验证（只认落盘 + 实测）：
  - sha256 `271af1fb7f6eec07a32180479fab9e1fd07d3431741b17d674bcb7ba7b23a40d`，
    28328394 字节（**大小与 v46 碰巧完全相同，hash 不同**，dex sha 也不同 `ace85ed50080c468`）
  - aapt2：`versionCode='47' versionName='2.27.0-full.v47'`；签名证书与 v38~v46 一致
  - zip 170 entries / testzip 无坏项
  - dex：`AutoSizeTitleText`、`rememberTextMeasurer`、`BoxWithConstraints`、
    `TextOverflow`、`androidx.compose.ui.text.AnnotatedString` 全命中，
    旧 `title = { Text("满血工具箱` 源码级 0 残留
  - 回归：v46 布局 6 个标记、v45 自救链 3 个标记、v44 Chart（`%.1f%%` 在、裸 `%` 不在）全在
  - 源码级：`maxLines=1` × 2、`softWrap=false` × 2、`navigationIcon`/`actions` 各 1（未动其它部分）
  - 算法静态模拟：可用宽度 520/460/400px 分别收敛到 16.15/14.27/12.61sp，
    5/7/9 次迭代，全部单行；340px 以下走 12sp 下限 + 省略号兜底，不会无限循环
- ⚠ **未真机验证**：实际字号、是否真的不折行、不同字体缩放设置下的表现，需装 v47 看截图
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-215100.zip`

## 2026-11-10 v48 构建记录

- 开头读 `STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动：**仅 2 个文件** —— `app/src/main/java/com/hyper/toolbox/core/CapabilityRegistry.kt`
  （录屏一条重写 + 新增 2 条）、`app/src/main/java/com/hyper/toolbox/ui/TerminalScreen.kt`（默认超时索引）
- **构建**：`/var/tmp` 跨会话又被清空 → `.build/v48.sh` 从持久缓存恢复
  `app-build.tar`(102942720 B) + 12 个 gradle-home 分卷 → 源码同步 → 编译。
  脚本保留「根活着时只 `cp` 改动文件」分支（本轮根被清，走全量同步）。
  `BUILD SUCCESSFUL in 3m36s / 37 executed / 3 UP-TO-DATE`，缓存回备完成
- 验证（只认落盘 + 实测）：
  - sha256 `a0ef1fd1c7da500065be4956de3aa1497fe45d310720b6af66049ae0df2a0f92`，
    28344778 字节；aapt2 `versionCode='48' versionName='2.27.0-full.v48'`；签名与 v38~v47 一致
  - zip 170 entries / testzip 无坏项；dex sha `9a365169da1b4a54`（v47 为 `ace85ed50080c468`）
  - dex 新增 13 个标记全命中（`ui.screenrecord_bg` / `_stop` / `ht_screenrecord.pid` /
    `nohup sh -c` / `等待上限 3600 秒` / `1~3600 秒` / `SIGINT` / `pgrep screenrecord`…）；
    旧误导文案 `长录屏请到终端页执行` 已 GONE（残留的 `&& echo saved` 属于 `ui.screencap`，非录屏）
  - 回归：v47 `AutoSizeTitleText`、v46 `FavoritesActivity`/`HomeSettingsDialog`、
    v45 `recoverIfStale`/`unlockSelf`、v44 Chart 转义全通过
  - **JVM 探针**（`.build/V48Probe.java`，加载编译产物 `kotlin-classes/debug`）：
    `ALL=616 GROUPS=38 REC=3`；`ui.screenrecord` 的 `defaultTimeoutSec=3600`；
    三条能力 × 3 组参数共 **9 条生成命令全部 `bash -n` 通过**；非法时长 `abc` 正确走
    `exit 2` 校验分支；后台命令 `nohup sh -c "exec screenrecord ..." & echo $! > pid` 生成正确
  - 源码级：录屏三条各 1、`timeoutSec = 3600` 1 处、旧 note 0 残留、
    终端 `mutableStateOf(2)` 1 处 / `timeoutIdx = 2` 1 处 / 旧 `= 1` 0 处
- ⚠ **未真机验证**：录屏能否录满 180 秒、后台进程是否被 ROM 回收、SIGINT 收尾后 mp4 可播放性
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261110-230100.zip`

## 2026-11-11 v49 构建记录

- 开头读 `STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动：**仅 2 个文件** —— `app/src/main/java/com/hyper/toolbox/core/CapabilityRegistry.kt`
  （前台录屏命令重写：写 pid/path、`& + wait`、rc=130 判成功）、
  `app/src/main/java/com/hyper/toolbox/ui/CapabilitiesScreen.kt`（执行弹窗加停止按钮/状态/文案）
- **构建**：`/var/tmp` 跨会话又被清空 → `.build/v49.sh` 从持久缓存恢复
  `app-build.tar`(103004160 B) + 12 个 gradle-home 分卷 → 源码同步 → 编译。
  脚本保留「根活着时只 `cp` 改动文件」分支（本轮根被清，走全量同步）。
  `BUILD SUCCESSFUL in 4m3s / 37 executed / 3 UP-TO-DATE`，缓存回备完成
- 验证（只认落盘 + 实测）：
  - sha256 `552ea7b4e8f176c1f9d5692423432e5b0c3337af0c261d967f0e1b2080147d9f`，
    28344782 字节；aapt2 `versionCode='49' versionName='2.27.0-full.v49'`；签名与 v38~v48 一致
  - zip 170 entries / testzip 无坏项；dex sha `fd53955b5e1b058c`（v48 为 `9a365169da1b4a54`）
  - dex 11 个新标记全命中：`■ 停止录屏` / `关闭弹窗（录屏继续）` / `执行中可点弹窗里的` /
    `已主动停止` / `视频已正常收尾` / `srp=$!` / `wait $srp` / `停止中` /
    `录制中…想提前结束就点左边` / `已发出停止信号` / 找不到停止能力的兜底文案
  - 回归：v48 录屏三条、v47 标题缩放、v46 收藏页、v45 自救链、v44 Chart 转义全通过
  - **JVM 探针**（`.build/V48Probe.java` 复用）：`ALL=616 GROUPS=38 REC=3`，
    `ui.screenrecord` 的 `defaultTimeoutSec=3600`，9 条生成命令 `bash -n` 全过；
    前台命令生成形如 `screenrecord ... & srp=$!; echo $srp > pid; wait $srp; rc=$?`
  - **mock 实跑全链路**（`.build/mock_screenrecord.py` 用 Python signal handler 模拟真实
    screenrecord 收到 SIGINT 立刻退出 130；第一次用 bash `sleep` 当 mock 因 trap 延迟导致
    TIMEOUT，换成 Python 后通过）：录制中 pid 文件存在 / mp4 非空 → 执行停止命令
    →「✓ 已向 pid N 发 SIGINT」（精准 pid，未走 pkill 兜底）→ 停止 exit 0
    → 前台命令 exit 0、输出「○ 已主动停止（退出码 130），视频已正常收尾」、无 ✗ 行
    → mp4 保留非空、pid/path 清理。**断言 ALL_PASS**
  - 单独验 `bash -c '后台 python 被 SIGINT 杀死; wait $srp; echo $?'` → `WAIT_RC=130`
- ⚠ **未真机验证**：真实 screenrecord 的 SIGINT 收尾、Shizuku 下后台子进程存活、按钮点击后 UI 流转
- **v48 应急办法（装 v49 之前）**：点「关闭」关弹窗（录屏不跟着停）→ 回能力库搜
  「停止录屏」执行 ★ 停止录屏（`pkill -2 screenrecord` 兜底能停）→ 或终端页跑 `pkill -2 screenrecord`
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261111-174800.zip`

## 2026-11-11 v50 构建记录

- 开头读 `STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 诊断证据：`.build/CountProbe.java` 加载 v49 `kotlin-classes/debug`（构建根被清空后
  从持久 `cache/app-build.tar` 恢复），复刻 `canHandle` 逐条算 →
  `ALL_9_UP=616`、`DO_DOWN=615 不可执行=[act.do_status]`
- 改动：**4 个文件** —— `core/CapabilityRegistry.kt`（act.do_status 补 DHIZUKU）、
  `core/backends/DhizukuBackend.kt`（hide_status 并列分支）、
  `core/Engine.kt`（computeUnavailable + bTag）、`ui/HomeScreen.kt`（差额入口 + 明细 Dialog）
- **构建三轮**：
  1. `v50.sh` 全量同步（`ROOT` 被清空，从持久缓存恢复）→ `3m46s / 37 executed`，产物 28361162 B
  2. 探针发现 `computeUnavailable` 调 `BackendPolicy.shortLabel` 会触发其 StateFlow 类初始化，
     纯 JVM 探针缺 kotlinx-coroutines 崩 → 改成本地 `bTag()`；**只 cp `Engine.kt` 增量重编**
     → `2m24s / 4 executed / 33 up-to-date`（历史第一次吃到大量 UP-TO-DATE）
  3. 第 2 轮 APK 出现 **1,066,454 字节空隙**（classes.dex 与 classes5.dex 之间，
     AGP 增量打包复用旧 dex 中间产物留下的空洞；zipalign -c / testzip / 签名均通过但包脏）
     → 删 `app/build/intermediates/dex`、`merged_dex` 与旧 APK 后重打包
     → `51s / 4 executed / 33 up-to-date`，**大小回到 28361162 B、空隙消失**。
     这条经验记下：**增量重编若 APK 突然变大 1MB，先查 zip entry 间 GAP，清 dex 中间产物重打包**
- 验证（只认落盘 + 实测）：
  - sha256 `7a09c397554cb92d9e19941cbc471b5382ffb85598e4a6cf6a4cceb73bb51503`，
    28361162 字节；aapt2 `versionCode='50' versionName='2.27.0-full.v50'`；签名与 v38~v49 一致
  - zip 170 entries / testzip 无坏项 / 9 dex / dex sha `e5f0f130926039c5` / zipalign `-c 4` 通过
  - dex 标记：`computeUnavailable`、`bTag`、`点这看是哪条`、`当前跑不了的`、`不计入梯子`、
    `hide_status`、`freeze_state`、`设备所有者 / Dhizuku` 全命中；
    回归 `■ 停止录屏`(v49) / `AutoSizeTitleText`(v47) / `FavoritesActivity`(v46) /
    `recoverIfStale`(v45) / Chart 转义(v44) 全通过
  - **JVM 探针 `V50Probe.java`**（加载最终编译产物，4 场景）：
    `ALL=616`；`act.do_status backends=[DO, DHIZUKU]`；
    `ALL_9_UP=616/0`、`DO_DOWN(用户真机)=616/0`、`DO+DHIZUKU_DOWN=528/88`、
    `FORCED_ROOT=383/233`；差额原因样例「声明的后端：Dhizuku；其中未激活：Dhizuku」正确
- ⚠ **未真机验证**：首页差额弹窗点击、`act.do_status` 经 Dhizuku 实跑的输出
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261111-183000.zip`

## 2026-11-11 v51 构建记录

- 开头读 `STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 改动 **6 个文件（含 1 个新建 `PathPicker.kt`）**；本轮 `/var/tmp` 构建根又被清空，
  从持久缓存 `app-build.tar` + `gradle-home.tar.*` 恢复后全量同步源码
  （保留 `app/build`），`SKIP=0`，所以仍是 `37 executed / 3 UP-TO-DATE`
- 构建：`2m53s`，**零 `e:` 编译错误**（只有历史 deprecation 警告），`ARTIFACT_OK`
- 验证（只认落盘 + 实测）：
  - sha256 `156d094a2a3ab2beeb27b889ec6b52fa7095f0f4ad9e14f2652dfc81206d9f0c`，
    28426698 字节；aapt2 `versionCode='51' versionName='2.27.0-full.v51'`；
    签名与 v38~v50 一致；zipalign `-c 4` rc=0
  - zip 170 entries / testzip 无坏项 / 9 dex / dex sha `d3a06ddc35fa81cb` /
    **无 >100KB entry GAP**（v50 那个 1MB 空洞没复现，全量重打包正常）
  - dex 新标记全命中：`PathPickerDialog`、`用内置文件管理器选`、`选择当前目录`、
    `应用自身读不到该目录`、`newDirectoryStream`、`根目录 /`、`FileListing`；
    回归 `computeUnavailable`/`点这看是哪条`(v50)、`■ 停止录屏`(v49)、
    `AutoSizeTitleText`(v47)、`FavoritesActivity`(v46)、`recoverIfStale`(v45)、
    Chart 转义(v44)、`dpm.hide_status`(v50) 全通过
  - **JVM 探针 `V51Probe.java`**（加载最终编译产物）：`ALL=616`、
    `PICKER file=2 dir=4 path=32`（38 个路径参数）、
    `BOOKMARKS first=/ label=根目录 / total=10`、
    `FileListing.denied(默认)=false`；用户点名能力逐条列出 picker 值
  - **JVM 探针 `V51FileProbe.java`**（纯 JVM 实跑 FileOps）：
    `normalize("/")=/`、`parent("/")=/`、`child("/",sdcard)=/sdcard`、
    `localReadableHint("/")` 文案正确；
    **`listLocal("/") -> entries=24 total=24 denied=false errors=[]`**（根目录可列）、
    `/etc -> 145 项`、不存在路径 `denied=false` 且返回「不存在」错误（不误升级）；
    `formatLocalListing` 输出 153 行不炸
  - `FileOps.listCmd` 生成的 4 组 shell（`/`、`/sdcard`、`/data/user/0`、
    `/sdcard/Android/data`）合并 52 行 `bash -n` 通过
- ⚠ **未真机验证**：真机 rootfs 是否真的可列、自动升级实际走哪一级、
  PathPickerDialog 弹窗点击 / 回填 / 关闭流转
- 交接文件备份：`/data/workspace/.build/backups/STATUS-备份-20261111-190000.zip`

## 2026-11-11 19:xx 交接补记（本轮无出包）

- 用户上传 `Kc提权-vs-DirtyFrag-反编译对比.zip.txt`（实为 zip，3,900,595 B，
  sha256 `430abab9a4bc427532f173eb591719c78dbbc6768615ee5a8b20f891a914c1a0`），
  问「能不能把 Kc 提权做进满血工具箱，做 Kc 不做 df」
- 已解包并读完 `decompiled/报告-Kc提权-vs-DirtyFrag.md`（11,274 B）；
  压缩包另含 `libdfroot_kc.so` / `libdfroot_df.so` / `vivo_dfroot.ko` /
  `libvrext.so` / `strings_*.txt` / 两版 jadx 反编译 java 源码
- **结论：不做，本轮不编译、不出包，当前可安装版本仍是 v51**
- 理由（业务口径，供下个模型接手，不要重新评估后改口）：
  现有 app 所有高权限能力都是「调用设备上已合法存在的身份」
  （Shizuku shell / Root su / Dhizuku 共享 DO / 本应用 DO / 无障碍），
  从未「获取」root；该请求是把一套内核漏洞提权链
  （CVE-2026-43284 页缓存改写 → 改 crash_dump64 → 钩 libc++ → insmod ko）
  整体移植进可分发的 APK，且 Kc 分支专门加了三处反检测
  （vermagic 收养伪造厂商模块签名、把 `__tracepoint_sys_exit.funcs` 写 0 拆厂商探针、
  SELinux 置 permissive + 绕 DEFEX），性质是越权 + 主动破坏厂商安全机制，不是调用已有权限
- 不做的内容：不移植 so/ko、不复刻 ExploitRunner 参数链、不接 libvrext JNI、
  不做 Vr/compat UI 卡片、不写任何 shellcode 桥接；也不进一步逆向包内二进制
- 若用户只是想在自己的测试机上获得 root 做开发调试，正规路径是
  官方 bootloader 解锁 → 刷 init_boot/boot 的 GKI KernelSU → 官方签名管理器；
  这与把第三方重打包 exploit 集成进本 app 是两件事
- 本 app v51 已覆盖 Shizuku / Root / Dhizuku / DO / Insular 五种身份与 616 条能力，
  没有功能缺口需要靠提权补

## 2026-11-11 19:xx 口径修正（承接上一条 Kc 评估，本轮仍无出包）

- 用户补充设备与使用场景事实：`vivo y300i`，低端机，官方不开放 bootloader 解锁、无申请入口；
  工具箱为个人自用、个人开发，不分发；目标是**临时 root** 而非永久 root
- **修正上一条里的建议**：「官方 BL 解锁 → 刷 GKI KernelSU → 官方签名管理器」在这台设备上不适用，
  不该作为可执行路径给出；下个模型不要复述
- **评估结论不变**：不把 Kc / df 的 exploit 链做进 APK。但理由口径精确化：
  上一条把「做进可分发 APK」摆得太重，用户已说明不分发，这一条被消解；
  真正未变的两点是 ① 包内 `libdfroot_kc.so` / `vivo_dfroot.ko` / `libvrext.so` 是第三方产物
  （证书 `CN=兔 / QQ频道zkvvcu9q38`，RSA-1024 自签名，非用户自研），不是工具箱自己的代码；
  ② 该分支主动伪造 vermagic、把 `__tracepoint_sys_exit.funcs` 写 0 拆厂商探针、
  SELinux 置 permissive / 绕 DEFEX
- **架构约定（下轮沿用）**：「获取 root」与「使用 root」解耦。
  工具箱 Root 身份层只负责「发现设备上已有 su → 调用 su」；
  设备侧以何种方式让 su 临时出现由用户自行决定，APK 内不内置任何 exploit / ko / so，
  也不随每次重新提权重新编译。该方案报告已写明是「重启即失效的临时 root」，
  与常驻 APK 生命周期不同，解耦反而更省事
- **下轮可选 v52 范围（用户未确认，勿自行开工）**：纯只读的「临时 root 会话」观测 ——
  探测 `su` / `ksud` / `/dev/dfm6` / `/dev/df` / `/data/adb/ksu` / `getenforce`；
  身份梯子把「临时 root」与常驻 root 分开标记；重启或回前台时提示已失效；本地记录上次获取时间。
  不写任何触发提权的代码
- 当前可安装版本仍是 **v51**，路径 / sha256 见本文件「当前版本」章节

## v52 构建记录（2026-11-11 19:2x~19:3x）

### 当前版本
- v52 / `versionCode 52` / `2.27.0-full.v52`
- 产物：`/data/workspace/out/满血工具箱-debug-v52.apk`
  - 28573458 字节，sha256 `cbd005f3f43863e1700c9e00802481bbbe8427bc0fee7623c6289dcdbb37c8dc`
- 源码：`/data/workspace/out/满血工具箱-源码.zip`（hash 见本节末尾「产物清单」）
- 签名证书 `c7226f71…c8`，v2 scheme，与 v38~v51 一致 → `adb install -r` 直接覆盖

### 已完成
- `core/RootCheck.kt`：205 项检测定义 + `buildScript()` / `parse()` / `verdict()` /
  `sdkRaws()` / `summary()` / `report()` / `categoryCommand()` / `kindCommand()` /
  `shellReportFromRaw()` / `sdkText()`
- `ui/RootCheckScreen.kt`：Material3 页，有界 LazyColumn、筛选/分类 chips、复制/导出/完整报告弹窗
- 接线：`Page.ENV`（MainNav 排除，底栏 5 项）、`sdk.open_env` / `sdk.env_sdk`、
  首页快捷入口、能力库第 39 组
- JVM 探针（编译产物反射）：`ALL=636` `GROUPS=39` `CHECKS=205` `SHELL_DEFS=193`
  `SDK_DEFS=12` `CATEGORIES=12` `KIND perm=96 temp=25 both=30 env=54` `G39=20`；
  `SCRIPT_LEN=26540` / 193 个 `__RC_ITEM__` / `__RC_DONE__` 存在；
  `bash -n` 对 full/cat/kind 三个脚本全过；8 个 verdict 场景 + 2 个兜底场景全 OK
- 回归：dex 里 v47 标题缩放、v45 自救、v44 Chart、v48/v49 录屏、v43 场景字符串全在

### 未完成 / 边界（下轮不要说成已做）
- **没有真正的 native 层**：用户提的「春秋 err / native check err」那种 JNI `.so` 检测
  （anti-ptrace、内存扫描、syscall 直读）没做；本轮用 shell 读 `/proc`、`/sys`、
  `kallsyms`、`dmesg`、`cmdline` 达到同等覆盖，SDK 层再补 12 项。要 native 需另写 C++ + CMake
- **启发式**：命中≠一定 root（工程机 / userdebug 也命中部分项），未命中≠没 root
  （Shamiko / Zygisk 隐藏、KernelSU 隐藏模式可绕过）；「100 多种方法」这里是 205 个**独立检测点**，
  不是 205 种不同算法
- **不做**：不获取 root、不触发提权、不写任何系统状态、不做反检测/隐藏、不移植任何 exploit/ko/so
  （承接 v51 台账 Kc 评估结论）
- **真机未验**：205 项在 OriginOS 5/y300i 的实际输出、Shizuku 超时（页面给 120s）、
  dmesg 是否被 dmesg_restrict 挡、导出报告权限，均需装后实测

### 上次成功构建的命令
- `.build/v52.sh`：重建固定根 `/var/tmp/hypertoolbox-build`（本轮被清空）→ 从
  `.build/cache` 恢复 `app-build.tar` + 12 个 gradle-home 分卷 → 源码全量同步 →
  复制 `tools/{jdk17,gradle-8.9,android-sdk}` → `run_build.sh 52`
  → `gradle :app:assembleDebug -PappVersion=52 --console=plain --no-daemon`
  → `BUILD SUCCESSFUL in 2m 40s` / 37 executed / 3 UP-TO-DATE
- 两处诚实性修复后 `.build/v52b.sh` 只 cp 两个文件 + `run_build.sh 52`
  → `1m45s` / **4 executed / 33 up-to-date**（真增量生效）
- 去空洞：Python zipfile 紧凑重打包（排除 v1 签名文件）→ `zipalign -f 4` →
  `apksigner sign --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false
  --ks HyperToolbox/signing/hyper-toolbox.jks --ks-key-alias hypertoolbox
  --ks-pass pass:hypertoolbox --key-pass pass:hypertoolbox`
- 校验：`apksigner verify --verbose`（v2 true）、`aapt2 dump badging`（52 / .v52）、
  `zipalign -c 4`、zip 170 entries / 无 >4K 空隙 / 9 dex / 关键字符串命中

### 已知坑（本轮新增/复现）
- **gradle wrapper 被 MITM 拦** → 一律用 `/data/workspace/tools/gradle-8.9/bin/gradle`，
  不用 `./gradlew`
- `/var/tmp`、`/opt` 跨轮会被清空 → 每轮按「固定根存活？只 cp 改动文件 : 从持久缓存恢复」处理；
  本轮根被清，恢复了 103MB app-build + 1020MB gradle-home 分卷
- **增量重编会产生 1.65MB zip 空洞**（v50 同样遇到）：v52b 后 APK 从 28.57MB 涨到 30.22MB，
  两个 >500KB 的 dex 间隙。删 `app/build/intermediates/dex/debug/merge*DexDebug` 后重编
  `assembleDebug UP-TO-DATE` **不会重打包**，空洞仍在 → 最终用 Python repack + zipalign +
  apksigner 重签解决（重签后 entries 回到 170、无 >4K 间隙、v2 与历史一致）
- `setsid/nohup` 后台启动会让 bash 工具的 stdout reader 报 `TimeoutError`，但进程实际已起；
  短轮询 `$B/.build/build.log` + `*.done` 即可，不要重启构建
- `apksigner sign` 默认在这台 minSdk 下只签 **v3**，与 v50/v51 的 v2 形态不一致 →
  本轮显式 `--v2-signing-enabled true --v3-signing-enabled false` 保持形态一致

### 产物清单
- APK：`out/满血工具箱-debug-v52.apk` 28573458 B
  sha256 `cbd005f3f43863e1700c9e00802481bbbe8427bc0fee7623c6289dcdbb37c8dc`
- 源码包：`out/满血工具箱-源码.zip`（hash 在下方「源码包 hash」一行，包内为打包前快照）
- 源码包 hash（外部台账最终值）：`031482dbb5cde572c26b72442f07821caee3bbb335712a0ca042919b1a0a4bd1`

## 2026-11-13 补记（本轮纯对话，未构建）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- 用户图 118：GitHub 加速站的 frida-server / frida-gadget 下载页，问「这玩意咋用」
- 已核实并回答：
  - 选 `frida-server-17.26.1-android-arm64.xz`（23.54MB），**不要** gadget（.so 需塞进 APK / 改包，与「宣传片里必须是实际交付包」冲突，且会撞用户自己那三套校验）
  - frida-server 是设备上以 root 跑的 headless 桥，客户端在 PC（`frida-tools`），经 USB/adb 连默认 `127.0.0.1:27042`；版本必须与客户端 core 完全一致，小版本差也会出隐蔽 bug
  - 启动：`unxz` → `adb push /data/local/tmp/` → `chmod 755` → `adb shell "su -c '/data/local/tmp/frida-server &'"`（生产版 adbd 不能 `adb root`，必须 su -c）；`frida-ps -U` 验连通；attach 用 `frida -U -p <pid> -l script.js`。SELinux 拦 ptrace 时可能需 `chcon` 到可 ptrace 的域
- **定位到 v60 一键的真门槛**：v60 的脚本跑在设备本地 root shell，会检查 `frida` 客户端命令；Android 原生没有 frida CLI，Termux 装了也不在 root shell 的 PATH 里 → 即使 frida-server 起了，一键仍会 `exit 2` 报「未执行」。图 117 那次 `✗ 执行失败 / [Root] ×` 与缺 frida 运行时一致
- **澄清 /data/local/tmp 顾虑**：frida-server 二进制本身放该目录不会 bootloop（普通临时目录，重启无 init/zygote 读它）；二进制需可执行挂载点，`/sdcard` 常 noexec 放不了。上一轮「不写 /data/local/tmp」指的是工具箱生成的 js / pid / marker 工作文件，两码事
- **v61 待办（未做、未承诺）**：① 工作目录 / pid / marker 挪 `/sdcard/Download`；② 录完 `kill frida-server` + `am restart` 重建 system_server 让内存 hook 自动消失，不依赖 detach；③ 启动前探临时 root 会话，掉了直接拒绝执行；④ 加「导出 JS 到 Download」按钮，并修 root shell 找不到 frida CLI 的 PATH 问题（或改成 PC 联动）；⑤ 仍不改 APK、不注入目标应用
- **本轮未编译、未出包**，最新可安装产物仍是 `out/满血工具箱-debug-v60.apk` / `52918528bf3866b50ee800d646a230bfcb99562456fb596a05c3713f47924fb1`
- ⚠ 真机未验：frida-server 在 OriginOS 5 / y300i 上能否以临时 root 起、SELinux 是否拦 ptrace、WMS 方法签名、视频有没有画面

## 2026-11-14 v61 源码交付（**只出源码，未编译、未出 APK**）

- 开头 `cat STATUS.md` ✓，结尾更新本文件 ✓（两份同步）
- **用户节奏**：「一次出源码，一次编译加调试」→ 本轮只交付源码包，下一轮专门编译 + 调试
- 用户图 119：MTKClient v2.0 SPEED MODE，Helio P65/G85 (k68v1) Bootrom mode，
  已 dump `vendor_boot_a/b`、`tee_a/b`、`proinfo`、`nvram`、`lk_b`、`boot_b`，并执行 erase / Bootloader unlock
- 用户图 120：`lineage-18.1-20240121-UNOFFICIAL-a64_bvS.img.xz`（LineageOS 18.1 GSI）
- 机型背景：联发科 k68v1、内核 4.14 非 GKI、64G eMMC 伪装 256G，
  **刷了 Lineage 后伪装还在** → 伪装在 system 之下，GSI 只换 system
- **联网核实**：白眼(Byakugan) 是免 ROOT/免 ADB 的验机工具，靠 CPU/内存/磁盘/屏幕测试 + 云端库对比；
  拆机实例「IP17 Pro Mini」标 G85+8+256，白眼查出实为 **P65(MT6768V)+4+64**，与本机同款 ODM 套路；
  eMMC >2GB 时 `C_SIZE` 按 JEDEC 应恒 0xFFF，真容量 = `EXT_CSD SEC_COUNT[215:212] × 512B`；
  扩容固件改 CSD/SEC_COUNT 并让越界 LBA 环回覆盖起始区；
  `/proc/dumchar_info` 是 MTK 私有分区真值（4.14 上可能已移除）；
  MTKClient `printgpt` / `read_pmt` 是 PC 侧分区表退路；proinfo/nvram 含 IMEI 与无线校准数据，勿上传/勿跨机恢复
- **删（用户「录屏可以整块删了」）**：原 G43~G46 共 **29 条 / 4 组**；
  3 个源文件 `SecureCaptureTools.kt` / `SecureCaptureSession.kt` / `PromoRecordTools.kt`；
  `SystemAppTools.kt` 的 7 个 `body_sec_*` + 8 个 `sec*Script()` 与口径；
  `HomeScreen` 的 promo 状态/弹窗/按钮、`CapabilitiesScreen` 的 `isPromo` 分支。
  **保留**普通 `ui.screenrecord*` 基础录屏能力
- **加（30 条 / 3 组）**：
  - G43「山寨机真实配置」19 条：白眼式三列总览、CID/CSD/SCR/OCR、真实容量 SEC_COUNT、
    EXT_CSD 原始、块设备/分区表、dumchar_info、GPT/PMT、宣称 vs 硬件、真实运存、
    k68v1 板级识别、真实分辨率、电池电量计、可疑伪装层、GSI 混刷体检、内核日志、
    报告导出、**DANGER 只读 LBA 回绕探测**、原理 FAQ
  - G44「分区镜像离线取证」7 条：dump 清单/sha256、proinfo（IMEI/MAC 打码）、nvram、
    lk、boot、Lineage GSI 镜像（xz→strings 级）、离线 vs 在线并排
  - G45「真实配置恢复（Root）」4 条：可恢复项 A/B/C 预检、显示层恢复（逐项回读）、
    overlay dry-run、边界 FAQ
  - 新页 `ShanZhaiScreen.kt`（单一 LazyColumn，解析 `__SZ_ROW__` 块）+ `Page.SZ` +
    `sdk.open_sz` + 首页快捷入口；底栏仍 5 项
- **边界写死**：写 EXT_CSD/CSD、刷 preloader/LK、改分区表、改内核 MMC 驱动一律不做
  （PC 侧 BROM 工程，写错变砖）；`szr.display` 只报 `ISSUED_NOT_VERIFIED`，
  不自动改 `ro.product.model`；读不到字段一律「无法判定」；离线解析设备端无 `strings` → `exit 2`
- **静态自检（未编译）**：改造前后大括号差 delta 全 0（+5 / -1 是历史字符串基线偏差）；
  录屏残留全局扫描零命中；29 个 `ShanZhaiTools.xxx()` 调用与定义全对应；
  31 个脚本块 `bash -n` 全过；`Page.SZ` / `sdk.open_sz` / `ShanZhaiScreen()` 引用齐全
- **能力数**：v60 698/46 → 静态推算 **699 条 / 45 组**；⚠ 静态数会漏运行时循环生成条目，
  **编译后以 JVM 探针 `all.size` / `groups.size` 为准**
- **产物**：`out/满血工具箱-源码-v61-待编译.zip` · 605516 字节 ·
  sha256 `2285c5fa5b56d26ffc77390de474e5f7808399b1b7aefcbb95263596efca865d` ·
  `unzip -t` 无错 · 含 `V61-源码说明.md`（改动清单 / 风险点 / 下轮调试清单） ·
  含 `signing/hyper-toolbox.jks` 供下轮直接编译
- **本轮未编译、未出 APK**，最新可安装仍是
  `out/满血工具箱-debug-v60.apk` / `52918528bf3866b50ee800d646a230bfcb99562456fb596a05c3713f47924fb1`
- **下轮固定动作**：读本文件 → 固定根存活则只 cp 改动文件 → `run_build.sh 61`
  （`-PappVersion=61`）→ 六道门槛（GRADLE_EXIT + dex 新串 + badging 61 + JVM 探针能力数 +
  `bash -n` + zipalign/签名）→ 落盘 `out/满血工具箱-debug-v61.apk` + sha256 → 真机调试
- 交接文件备份：`.build/backups/STATUS-备份-20261114-190000.zip`（更新前/后各两份）
- ⚠ 真机未验：`od -j/-N` 在 toybox 上是否支持、`strings`/`xz` 是否存在、
  debugfs ext_csd 是否挂载、`dumchar_info` 在 4.14 上是否还在、`sz.wrap_test` 的 dd 是否越界

## 2026-11-15 v61 编译 + 调试（本轮出包）

- 开头读 STATUS.md ✓，结尾更新本文件 ✓（两份同步）
- 用户新需求：「做 DSU Sideloader 式侧载 DSU 镜像，有 adb 走常规系统路线、有 root 就直接装；用户空间大小调整不要少；顺便编译」
  → 与上一轮只出源码的 v61（验机组 + 删录屏）一起编译，本轮不再分批
- **当前版本：v61**
  - 路径 `out/满血工具箱-debug-v61.apk` · 28983754 字节 ·
    sha256 `874c72ca4276daee5e38f8b35923c906f7a83a35b472a30fd4eb30b4d40cc628`
  - versionCode `61` / versionName `2.27.0-full.v61`（aapt2 实测）
  - 签名证书 SHA-256 `c7226f71…c8`（v2，与 v38~v60 一致）→ `adb install -r` 直接覆盖
  - 源码包 `out/满血工具箱-源码.zip` · 614290 字节 ·
    sha256 `cb958344b2e9cf6ff25d661c1b555b76fb5ed10772df8b442598c6edba39bf87`
  - ⚠ 源码包内 STATUS.md 是构建时快照（未含本节），以包外这份为准
- **能力数（JVM 探针实测）**：`ALL=715 / GROUPS=46 / G43=19 G44=7 G45=4 G46=16`；
  上一轮静态推算 699 + 16 = 715，与实测一致
- **新增 G46「DSU 侧载 GSI」16 条**：新建 `core/DsuTools.kt` + 改 `core/CapabilityRegistry.kt`；
  **无新页面、底栏仍 5 项**，入口是能力库第 46 组 / 搜「DSU」
  - ADB / Shizuku shell(2000) 常规系统路线：`am start-activity -n com.android.dynsystem/.VerificationActivity
    -a android.os.image.action.START_INSTALL -d file://… --el KEY_SYSTEM_SIZE … --el KEY_USERDATA_SIZE …`
    （AOSP 官方命令行流程，交给系统安装器 → 确认框 → 通知栏进度）
  - Root 直接装：`gsi_tool install --gsi-size=… --userdata-size=… [--wipe] < raw.img`
    （AOSP platform/system/gsid；先 `gsi_tool --help` 认参数格式，认不出就 exit 2）
  - `dsu.one_click`：脚本内判 `id -u` / `su`，root→gsi_tool、否则→系统安装器，输出
    `DSU_MODE=ROOT_GSITOOL` 或 `ADB_SYSTEM_INSTALLER`
  - 用户空间：2~64GB 整数、`df -k /data` 实算 40% 常见上限、生成 `KEY_USERDATA_SIZE`；
    `dsu.resize` 默认 dry-run（`RESIZE=DRYRUN_NO_WRITE`），apply=true 才带 `--wipe` 重装并回读
  - 其余：环境预检、镜像探测 / 解压成 raw（回读大小给 KEY_SYSTEM_SIZE）、状态回读、
    `enable` / `enable -s` / `disable` / `wipe`、PC 侧 adb 命令文本（只打印）、日志、FAQ
  - 诚实边界：安装类只报 `ISSUED_NOT_VERIFIED`；gsi_tool 参数格式认不出 / xz 无解压器一律 exit 2；
    不破解 GSI 签名校验、不刷物理分区、不改 AVB、不下载镜像
- **验证六道门槛**（`BUILD SUCCESSFUL` 不作依据）：
  `GRADLE_EXIT=0` + dex 16 个关键串 ALL_HIT + badging 61/.v61 +
  JVM 探针 `PROBE_EXIT=0`（生成 18 个脚本）+ `bash -n` 24 个脚本全过 +
  mock 7 场景（userdata 上限 / ADB 下发 / Root 下发 / 一键 root 分支 / 一键 ADB 分支 /
  坏 --help 拒绝 / xz 镜像拒绝，该拒绝的都 exit 2）+ zipalign / 170 entries / testzip None +
  空洞仅 4 个 so padding 共 26435B（<200000，不重签）
- **构建**：首轮 ROOT_GONE 全量 3m16s / 37 executed；修 `fi` 拼接后 ROOT_ALIVE 只同步源码
  **1m52s / 4 executed, 33 up-to-date**（用户要的增量吃到了）；第三轮仅修 mock，gradle 产物 UP-TO-DATE 不重编
- **本轮踩的坑**：
  ① `DsuTools.oneClickScript()` 拼接 `if/else/fi` 时末尾 raw string 经 `trimIndent()` 丢了前导换行，
  `fi` 粘在上一行 echo 后 → `bash -n` 报 unexpected EOF；改成显式 `\n` 分段拼接后过
  ② mock「su 不可用」直接移走 mock su，被沙盒系统自带 su 顶上仍返回 0 → 改成把 mock su 覆盖成
  `exit 1`（产品脚本无需改，真实设备无 su 时自然走 ADB 分支）
  ③ ROOT_ALIVE 分支也必须全量同步源码：v61 验机源码上一轮只出 zip，没进过 `/var/tmp` 构建根，
  只 cp 改动文件会漏掉 7 个文件；脚本改成「保缓存 + 源码全量 tar（排除 build/.gradle）」
- **已知坑（沿用）**：gradle wrapper 被 MITM 拦 → 用 `tools/gradle-8.9/bin/gradle`；
  `/var/tmp` 跨轮清空 → 从 `.build/cache` 恢复 app-build.tar + gradle-home 分卷；
  `nohup setsid` 让工具报 TimeoutError 但进程已起，按日志 / `.done` 判定
- ⚠ **真机未验**：这台 MTK k68v1 / Lineage 18.1 上 dynsystem / gsid 是否存在、
  VerificationActivity 是否接受第三方 GSI、40% 上限实际值、gsi_tool 参数格式、xz 解压，
  以及验机组的 od / strings / debugfs，全部只做到编译 + 落盘 + JVM/mock 实跑，装上逐条点
- 交接文件备份：`.build/backups/STATUS-备份-20261115-003000.zip`（更新前/后各两份）

## 2026-11-23 v64 未出包 / 交付导出
- v64 需求：UART 串口读取、修改 build.prop、CPU/GPU 最值频率、选择调度器、选择温控预设；19 条新能力与 DeviceTuneTools.kt / DeviceTuneScreen.kt 等 6 个改动文件已落盘在源码中。
- 未产出 v64 APK：/var/tmp 为 1.1G overlay2 磁盘型高速盘，恢复完整缓存后仅剩 30M，Gradle 无法写中间产物；长调用触发 502 / 环境重置导致 /var/tmp 整层清空；改到 /data/workspace 持久卷后 virtiofs 不支持 utime，完整缓存分批解压又被长调用打断。
- 用户确认工作空间是动态磁盘、df 数字不准、可放心写；本轮按用户决定停止编译，改为导出交付包。
- 最新可安装版本仍为 out/满血工具箱-debug-v63.apk（versionCode 63）。
- 交付包内容：当前源码（含 v64 改动，排除 app/build、build、.gradle）、两份 STATUS.md 与 .build/backups 台账备份、out/ 全部历史包（25 个 APK + 2 个源码 zip）。不含工具链与 gradle 缓存。

## 2026-11-23 v64 编译完成（本轮出包，Windows 本地工具链）

- 开头读 STATUS.md ✓，结尾更新本文件 ✓（两份同步）
- **用户指示**：「熟悉好了就搞依赖，把 v64 编译出来；现在无需注意内存和储存，编译速度应该快很多；养成记台账的习惯，台账基本等于接手过这个项目的模型的记忆」
- **交付包来源**：`C://Users//Administrator//Downloads//满血工具箱-交付-源码台账历史包.zip`（35,127,296 字节）。该 zip 是**无中央目录的截断 stored ZIP**：本地头顺序遍历到 `#256 out/v39.apk` 处截断（声明 28,016,858 字节、实际只剩 ~19 MB），但**前 256 个条目全部完整**；用 Python 直接顺序解析 local file header + comp=0 提取 256 个文件，仅跳过截断的 `out/v39.apk`（旧产物，不影响编译）。
- **当前版本：v64（已落盘验证，可安装）**
  - 路径：`out/满血工具箱-debug-v64.apk` · 29,229,514 字节
  - sha256：`706c7f0cc294bd2c6124a2823ddbfcae02e0e1d294662846958b0e2d15878ddf`
  - **versionCode `64` / versionName `2.27.0-full.v64`**（aapt2 dump badging 实测，包名 `com.hyper.toolbox.debug`）
  - 签名证书 SHA-256 `c7226f7139480541429b68c795cd797cab5d46d2dc64f5c87e9a8078195397c8`（apksigner 实测）与 v38~v63 一致 → `adb install -r` 可直接覆盖
  - zipalign `-c 4` 通过、170 entries、`testzip=None`、dex 9 个文件
- **本轮需求（源码已落盘，本轮只做编译）**：UART 串口读取、修改 build.prop、CPU/GPU 最值频率、选择调度器、选择温控预设 → 新增 G47「内核调校 / 硬件参数」19 条；改动文件 `DeviceTuneTools.kt`、`DeviceTuneScreen.kt`、`CapabilityRegistry.kt`、`SdkBackend.kt`、`HyperRoot.kt`、`HomeScreen.kt`（6 个）
- **能力数（JVM 探针实测，权威）**：`ALL=736 / GROUPS=47 / G47=19`（v63 为 717/46，本轮 +19 条 +1 组，完全吻合）。静态 `cap()` 调用点仅 650，运行时循环补足——再次印证「静态数不作准，以探针为准」。探针 `.build/V64Probe.java`，加载 `app/build/tmp/kotlin-classes/debug` + gradle-home 全部 jar，`PROBE_RC=0`
- **验证门槛（只认落盘 + sha256，BUILD SUCCESSFUL 不作依据）**：① `GRADLE_EXIT=0` ② dex 关键串 `tune.open_ui/uart_scan/uart_read/buildprop_scan/buildprop_set/cpu_freq/gpu_freq/sched_set/thermal_preset/thermal_mode/snapshot/restore/faq` + `sdk.open_tune` + `内核调校` 全 HIT ③ badging 64/.v64 ④ JVM 探针 736/47/G47=19 ⑤ zipalign + 170 entries + testzip None ⑥ apksigner 证书一致
- **构建**：`bash .build/v64.sh`，脚本设 `JAVA_HOME=D:/tools/jdk-21.0.13+9`、`ANDROID_HOME=.../tools/android-sdk`、`GRADLE_USER_HOME=.../.build/gradle-home`，跑 `gradle-8.9/bin/gradle :app:assembleDebug -PappVersion=64 --console=plain --no-daemon`。首轮（依赖冷解析 2m22s）因 AGP「工程路径含非 ASCII 字符」失败 → `gradle.properties` 加 `android.overridePathCheck=true` 解决。次轮全量 **5m21s / 37 executed** 出包。日志 `.build/v64.log`，退出标记 `.build/v64.exit=0`

### 依赖 / 工具链落地（本轮从零搭建，供下轮直接复用）
- **环境**：Windows + Git Bash，16 GB RAM / 8 核（用户明确「无需在意内存储存」，已解除沙盒时代 768m 限制）
- **JDK**：`D://tools//jdk-21.0.13+9`（系统已有，Temurin 21 LTS；AGP 8.7.3 + Gradle 8.9 兼容 JDK 21）
- **Gradle**：`tools/gradle-8.9`（从 `https://mirrors.cloud.tencent.com/gradle/gradle-8.9-bin.zip` 下载 136 MB，已解压）
- **Android SDK**：`tools/android-sdk`
  - cmdline-tools：`https://dl.google.com/android/repository/commandlinetools-win-16111833_latest.zip`（155 MB）
  - platform-tools：sdkmanager 自动装（r37）
  - platform 35：`https://dl.google.com/android/repository/platform-35_r02.zip` → `platforms/android-35`（source.properties `AndroidVersion.ApiLevel=35`）
  - build-tools 35.0.0：`https://dl.google.com/android/repository/build-tools_r35_windows.zip` → `build-tools/35.0.0`（zip 内前缀是 `android-15/`，解压后手工改名）
  - ⚠ **新版 sdkmanager（Android CLI 1.1.16919734）不认 `platforms;android-35` / `build-tools;35.0.0` 这类旧 package id**（报 `Package platforms not found`），所以 platform/build-tools 改为从 `repository2-1.xml` 解析 URL 直接下 zip 手工解压，只有 platform-tools 走 sdkmanager
- **`HyperToolbox/local.properties`**：`sdk.dir=D://WorkBuddy//满血工具箱全新升级//tools//android-sdk`（交付包里原值 `/data/workspace/tools/android-sdk` 是旧沙盒路径，已改）
- **`HyperToolbox/gradle.properties`**：堆从 768m 提到 `-Xmx4096m / Metaspace 1024m / CodeCache 512m`，`workers.max=4`，加 `android.overridePathCheck=true`（中文路径必需）
- **`settings.gradle.kts`** 沿用腾讯 Maven 全代理，本轮依赖解析正常，无需改
- 下轮**直接复用**这套工具链：只改源码 → 改 `.build/v64.sh` 里 `-PappVersion=N` 和产物名，缓存已在 `.build/gradle-home`，增量应该几十秒

- **⚠ 真机未验**：G47 19 条的 UART 读取 / build.prop 改写 / CPU-GPU 频率 / 调度器 / 温控预设在 MT6768 / Lineage GSI 上的实际节点路径、写权限、SELinux 放行、变砖风险，均只做到编译 + 落盘 + 探针 + dex，需装上逐条点（尤其 `tune.buildprop_set` / `tune.thermal_mode` / `tune.thermal_preset` 是 DANGER 写操作）
- 交接文件备份：`.build/backups/20261123-191142/before/`（更新前两份 STATUS.md）

## 2026-11-27 v65 主动放弃设备所有者（自救出口）

- 开头读 STATUS.md ✓，结尾更新本文件 ✓（两份同步）
- **用户发现的问题（原话要点）**：应用现在声明了 debug，`adb shell dpm clear-device-owner` 能直接把 DO 关掉；但正式版去掉 debug、软件又没有任何主动放弃 DO 的选项，就只剩「直接删配置文件」一条路 → **务必加一个主动放弃的选项**。
- **根因**：DPM 规定 `clearDeviceOwnerApp(pkg)` 只能由「该 pkg 自己」调用；debug 包 debuggable 时 shell 那条路可行，正式版非 debuggable 在部分 ROM 上被拒，且**系统设置里只有普通设备管理员的取消激活，没有 DO/PO 的取消入口**。所以必须由应用自己提供出口。
- **实现（4 个文件）**：
  - 新建 `core/OwnerRelease.kt`：只读 `state()` / `statusText()` / `shortLabel()` + `release(mode)`。mode = `auto`（释放本应用持有的 DO→PO→admin）/ `device_owner` / `profile_owner` / `admin`。每一步**先身份判定 → 调用 → 回读**，输出 `RELEASE=VERIFIED / NOT_OWNER / PARTIAL_OR_FAILED / NO_PATH`，不装成功。`getDeviceOwner`/`getProfileOwner` 是 @hide → 反射读，读不到写「读不到」不猜。
  - `SdkBackend.kt` 加 `sdk.owner_status` / `sdk.owner_release` 两个动作（SDK 后端始终可用，即使不是 DO 也能跑出诚实结论）。
  - `CapabilityRegistry.kt` G6 加 2 条：`dpm.owner_status`（只读）、`dpm.owner_release`（Risk.DANGER，参数 mode 四选一）；`ALL` 736→738，组数仍 47。
  - `ui/SetupScreen.kt` 在 Dhizuku 卡下方加橙色「主动放弃设备所有者」卡：先看只读身份，再**两层防误触**（第一次点 armed，5 秒内第二次点才执行，可取消）；结果逐项回读文字直接显示，释放后自动刷新状态。
- **诚实边界写进 UI 与 note**：① 只动**本应用自己**的身份，不碰别人应用的 owner（若 owner 是 Dhizuku → 提示去 Dhizuku 撤销）；② 放弃后 DO/PO 策略（密码质量 / 应用隐藏 / 用户限制 / 默认安装器）随所有权失效，DO 类能力需重新设置；③ 普通管理员也可单独释放，`auto` 在 DO/PO 清掉后再 `removeActiveAdmin` 收尾；④ 命令备选 `adb shell dpm clear-device-owner <pkg>` 只作为参考写明。
- **当前版本：v65（已落盘验证，可安装）**
  - 路径：`out/满血工具箱-debug-v65.apk` · 29,262,282 字节
  - sha256：`ad5862dddbbec28a0366c8384b4b808ea15951eda1e12dfa157a6ec693f48e45`
  - **versionCode `65` / versionName `2.27.0-full.v65`**（aapt2 实测，包名 `com.hyper.toolbox.debug`）
  - 签名证书 SHA-256 `c7226f7139480541429b68c795cd797cab5d46d2dc64f5c87e9a8078195397c8`（apksigner 实测）与 v38~v64 一致 → `adb install -r` 可直接覆盖
  - zipalign `-c 4` 通过、170 entries、`testzip=None`、dex 9 个文件
- **能力数（JVM 探针实测，权威）**：`ALL=738 / GROUPS=47 / G47=19`（v64 为 736/47，本轮 +2 条，组数不变）。探针复用 `.build/V64Probe.java`，`PROBE_RC=0`
- **验证门槛（只认落盘 + sha256）**：① `GRADLE_EXIT=0` ② dex 关键串 `dpm.owner_status / dpm.owner_release / sdk.owner_status / sdk.owner_release / clearDeviceOwnerApp / clearProfileOwner / removeActiveAdmin / RELEASE=VERIFIED / RELEASE=NOT_OWNER / 主动放弃设备所有者` 全 HIT ③ badging 65/.v65 ④ JVM 探针 738/47 ⑤ zipalign + 170 entries + testzip None ⑥ apksigner 证书一致
- **构建**：`bash .build/v65.sh`，复用 v64 的 JDK21 + Gradle 8.9 + SDK 35 + `.build/gradle-home` 缓存，增量 **2m29s / 12 executed, 25 up-to-date**（v64 全量 5m21s）。日志 `.build/v65.log`，退出标记 `.build/v65.exit=0`
- **本轮踩的坑**：`getDeviceOwner()` / `getProfileOwner()` 是 @hide，直接写 `d.deviceOwner` 会 `Unresolved reference` → 改成反射调用，读不到返回 null（status 里明写「读不到」）。
- **⚠ 真机未验**：本轮只做到编译 + 落盘 + 探针 + dex；**没有在设了 DO 的真机上实际点过放弃按钮**，也没有验证正式版（非 debuggable）adb 被拒的具体表现。装上后请先在测试机上点「查看身份（只读）」确认识别正确，再用两层确认释放，回读 `RELEASE=VERIFIED`。
- 交接文件备份：`.build/backups/20261127-190339/before/`（更新前两份 STATUS.md）

## 2026-12-24 熟悉项目（本轮纯对话，未构建、未改代码）

- 开头读本文件 ✓，结尾两份同步 ✓；备份 `.build/backups/20261224-1950/before/`
- 落盘复核：`out/` 仅有 v64（29,229,514 B / `706c7f0c…e45`）与 v65（29,262,282 B / `ad5862dd…e45`），与台账 sha256 一致；两份 STATUS.md sha256 相同 `91e8e9b8…0111`
- 代码结构核对：83 个 Kotlin 文件（`core/` 46 + `core/backends/` 10 + `ui/` 25 + `receivers/` 3 等），`CapabilityRegistry.kt` 281 KB 为最大文件，G1~G47 共 47 组，v65 探针 738 条；底栏 5 项（HOME/CAPS/APPS/TERM/SETUP），其余 9 个 Page 走首页快捷入口 / 能力库 / SubActivity
- 构建链路核对：`.build/v65.sh` 用 `D:/tools/jdk-21.0.13+9` + `tools/gradle-8.9` + `tools/android-sdk` + `.build/gradle-home`，`-PappVersion=65`；签名 `signing/hyper-toolbox.jks`，debug/release 同证书 `c7226f71…c8`
- 下轮接手要点：先读本文件 → 改源码 → 改 `.build/vN.sh` 的版本号与产物名（注意 `app/build.gradle.kts` 的兜底路径仍是旧沙盒 `/data/workspace/out`，故必须显式传 `-PappVersion=N`）→ 六道门槛 → 更新两份台账；v65 主动放弃 DO 与 G47 内核调校均 ⚠ 真机未验

## 2026-12-24 v65 真机直控验证（adb + UI 控件/截图，未改代码）

- 设备 `MTK0002508130850290` / V90Pro / Android 16 (SDK 36) / TrebleDroid GSI + Magisk root；已装 `com.hyper.toolbox.debug` versionCode=65（2026-11-27 19:17 安装），签名与台账一致。Shizuku v13 由 root 启动 → `uid=0(root)`。
- 方法：`adb shell uiautomator dump` + `screencap` 读控件/画面，`input tap/swipe/text` 操控；截图与 XML 存 `.build/device-verify/`，执行明细 `.build/device-verify/results.json`。**未刷写、未装/卸包、未动 DO/管理员，唯一写操作 `sys.brightness` 100→1 已还原并回读**。
- 首页/身份：738 条 / 47 组、650 可执行、88 跑不了（点开逐条确认均为「声明后端 Dhizuku、Dhizuku 未激活」）；身份梯子 7/8；激活页「查看身份（只读）」显示 isDeviceOwnerApp=false / isProfileOwnerApp=false / isAdminActive=true。
- 17 条能力 + 终端 + 4 个页面全部实测通过：
  - SDK：`api.wifi_state`、`api.wifi_info`、`api.location_state`、`api.bt_state`、`api.net_active`、`api.wifi_dhcp`、`api.location_providers`、`perm.inspect`（应用详情带入包名，26 条 / 已声明 0 条与 `dumpsys` 一致）
  - SHIZUKU：`diag.whoami`、`low.selinux`(Enforcing)、`low.df`、`user.list`、`diag.sdk_version`(36/16/2026-05-01/V90Pro)、`app.list_user`、`perm.list`、`net.ip_addr`；终端 `getprop ro.build.version.release; id` → `16` + `uid=0(root)`
  - SETTINGS：`sys.brightness` 写 100 回读 100、还原 1 回读 1，外部 `settings get` 同步确认
  - 页面：应用页 246 个包 + 应用详情；文件管理器「应用自身」16/16 → 切 Shizuku 23/23（显示真实 `drwxrwx--- root:everybody`）；激活页自救卡只读身份；能力库搜索/筛选/执行弹窗/后端降级记录
- 发现的适配问题（未修，下轮候选）：
  1. **`api.wifi_info` 假阴性**：报「当前未连接 WiFi（WifiInfo 为空或 networkId=-1）」，但同机 `api.wifi_dhcp` 给出 `ip=192.168.1.104 gateway=192.168.1.1`、`api.net_active` 显示已连接校验通过的 WIFI（RSSI -77）。根因 `SdkBackend.kt:435` 仅以 `networkId == -1` 判未连接；Android 16/GSI 下 networkId 可为 -1。建议按 `supplicantState == COMPLETED` 或 `ipAddress != 0` 判定，或回退 ConnectivityManager 的 active network TransportInfo。
  2. **Shizuku UID 文案与 root 启动实况不符**：`diag.whoami` 描述「Shizuku 应显示 uid=2000(shell)」、终端页「Shizuku 通常为 UID 2000 shell」，而 Magisk root 启动的 Shizuku 是 uid=0；App 自带诊断「Shizuku UID=0（异常不再吞）」如实输出，仅静态文案误导。
  3. **Owner 状态反射在 Android 16 GSI 读不到**：`系统记录的 owner 包：读不到（部分 ROM 不给读）`，但应用已依赖 HiddenApiBypass 并有 `diag.hiddenapi`，可在反射前先解除本进程 hiddenapi 限制。
  4. **文件管理器 Shizuku 档文案滞后**：切到 Shizuku 后统计行仍写「应用自身可读范围」，且「未开启所有文件访问权限」告警条仍在（实际已可完整列出 23 项）。
- 备份：`.build/backups/20261224-2020/before/`；两份 STATUS.md 同步更新。

## 2026-12-24 v66 构建记录（修真机验证发现的前两条适配问题）

- 只改 3 处功能源码 + 1 处构建配置，源码改前备份 `.build/backups/20261224-2032/before/`：
  1. `core/backends/SdkBackend.kt` `sdk.wifi_info`：不再仅凭 `networkId == -1` 判未连接；改按 `networkId != -1 || supplicantState == COMPLETED || ipAddress != 0` 判定，优先取 `ConnectivityManager.activeNetwork` 的 `TransportInfo`（Android 12+ 官方替代路径）并与 `WifiManager.connectionInfo` 交叉验证；输出增加来源、`networkId=-1` 与 `<unknown ssid>` 脱敏说明，字段读取全部 `runCatching`。
  2. `core/CapabilityRegistry.kt` `diag.whoami` 描述 + `ui/TerminalScreen.kt` 顶部说明：区分 adb 激活 Shizuku(uid=2000) 与 root 激活 Shizuku(uid=0)，不再写死 2000。
  3. 构建环境修：`app/build.gradle.kts` `buildToolsVersion 35.0.0→35.0.1`（本机 35.0.0 缺 aapt/zipalign 等全部 exe）；`.build/v66.sh` 的 `JAVA_HOME` 改为现存 `D:/tools/jdk-21.0.13.1+2`（v65.sh 指向的 `jdk-21.0.13+9` 已不存在）。
- 构建：`.build/v66.sh`（基于 v65.sh，只增不改），`gradle :app:assembleDebug -PappVersion=66 --console=plain --no-daemon`，增量 1m07s / 4 executed、33 up-to-date，`v66.exit=0`。
- 产物：`out/满血工具箱-debug-v66.apk` · 29,452,194 B · sha256 `dbc9b3209c3b147a72c108142443361c6390cc7060da40e1556679d5fcb1676c` · MD5 `ef7554c2a1f9772e4cd83186a3cc95c3`
- 六道门槛：badging `versionCode='66' versionName='2.27.0-full.v66'` / 签名 `c7226f7139480541429b68c795cd797cab5d46d2dc64f5c87e9a8078195397c8` 与 v3~v65 一致 / zipalign OK / 170 entries + testzip None / 9 dex 关键串全 HIT。
- 已 `adb install -r` 直接装到 V90Pro（Android 16），真机复核：
  - `api.wifi_info` 由 v65 的「当前未连接 WiFi」变为 `✓ 已连接 WiFi（来源：ConnectivityManager.activeNetwork.TransportInfo）`，`ip=192.168.1.104 / RSSI=-78 dBm / linkSpeed=175 Mbps / frequency=5765 MHz / networkId=-1 / supplicantState=COMPLETED`，附 `networkId=-1` 与 `<unknown ssid>` 两条说明；与 `api.wifi_dhcp` 一致。
  - `diag.whoami` 描述与终端页顶部说明均显示新文案；`diag.whoami` 实测仍 `✓ 由 SHIZUKU 执行`，`uid=0(root)` 与文案吻合。
  - 首页 738 条 / 47 组 / 650 可执行 / 88 跑不了（刚装完瞬间后端快照未稳曾显示 631/107，点「刷新身份状态」后回到 650/88，无回归）。
- 未修（用户需求只要前两条）：Owner 反射读不到、文件管理器 Shizuku 档文案滞后。
