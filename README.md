# 满血工具箱 HyperToolbox

自己搓的、面向 **Android 15（targetSdk 35 / compileSdk 35，minSdk 29）** 的玩机工具箱。不是恶意软件，也不偷偷提权：所有高权限都得你自己在系统设置 / adb / Shizuku / Dhizuku 里主动授予，每次执行都会显示「用了哪层身份、跑了什么命令、原始输出是什么」。

起因：满血版爱玩机工具箱要钱，那就把「一个安卓应用到底能操控多少东西」自己实现一遍。

## 已经编译出 APK

**请用 `out/满血工具箱-debug-v41.apk`**。v41 只修一件事：版本号不再手写，也不再每轮靠人肉 +1 —— v40 那轮漏改，和 v39 同为 `versionCode 38 / 2.27.0-full`，安装弹窗左右两边一模一样。现在 `versionCode 41 / 2.27.0-full.v41`，装上去一眼能分辨。功能代码相对 v40 **零改动**，签名相同，直接覆盖即可。

```bash
# 装着 v3~v40 的话签名相同，直接覆盖，不用卸
adb install -r out/满血工具箱-debug-v41.apk

# 若还停在 v1 / v2，签名不同，必须先卸一次（这是最后一次）
adb uninstall com.hyper.toolbox.debug
adb install out/满血工具箱-debug-v41.apk
```

- 包名：`com.hyper.toolbox.debug`（debug 构建带 `.debug` 后缀）
- **版本：`2.27.0-full.v41` / versionCode 41**
- **签名：固定自签证书**，SHA-256 `C7:22:6F:71:39:48:05:41:42:9B:68:C7:95:CD:79:7C:AB:5D:46:D2:DC:64:F5:C8:7E:9A:80:78:19:53:97:C8`，与 v3~v40 完全一致，debug 与 release 共用，源码里有 `signing/hyper-toolbox.jks`
- 已验证：`aapt2 dump badging` versionCode=41 / versionName=`2.27.0-full.v41`、compileSdk=35、minSdk=29、targetSdk=35；`apksigner verify --print-certs` 指纹与 keystore 一致；zip 170 entries / 9 dex / `testzip()` 无坏项
- 产物 sha256：`52a913f65d83aeb9a6e38b5970de7acddfb46e7657e63623b5dfb6fa0d1cc41d`（28016862 字节）

> 文档口径：下面各版章节按倒序排列。**v39 及以后以 `STATUS.md` 台账为准**（README 曾断更到 v38，2026-11-10 补回），台账只记「落盘文件 + sha256」。

### v41：版本号自动推导，修「更新应用不更新版本号」

用户截图：v39 / v40 的安装弹窗都显示 `2.27.0-full (38) ▸ 2.27.0-full (38)`。根因是 `app/build.gradle.kts` 里 `versionCode=38`、`versionName="2.27.0-full"` 硬编码，v34~v39 每轮手动 +1（33/2.22.0 → 38/2.27.0），**v40 只改了备份逻辑，漏了 +1**。能装是因为签名一致、Android 只拦「新 versionCode < 已装」，相等允许覆盖。

改成优先读 `-PappVersion=N`，没传就从 `out/` 里最大 vN 自动 +1 兜底；`versionName` 带 `.vN` 后缀。中间 39/40 不补号，直接对齐 vN。踩坑：`.gradle.kts` 顶层写 `java.io.File` 会把 `java` 解析成 JavaPluginExtension，报 `Unresolved reference: io`，改 `file(...)` 后过。

### v40：备份通道做实，删掉 4 条半残占位

`backup.bu` 串起 `bu backup`（系统 BackupManagerService，Shizuku shell 2000 免 root）→ 预检 `allowBackup`/`targetSdk`/`debuggable` → 弹确认框 → 回读 magic + 大小 → 空壳或失败 `exit 2` → 自动升级 Root 跑 CE+DE 完整打包。新增 `Capability.rootCommand` 与 `defaultTimeoutSec`（备份类 660s，修掉 v39 那条 20 秒就把确认框杀掉的真 bug）。删掉只探测的 `probe`、仅 debuggable 的 `run_as`、被覆盖的 `ab_info`、只跳界面的 `vendor_ui`。备份组 13 → 9，全表 **604 → 600 条**。⚠ 未逐条真机验证。

### v39：能力库筛选、应用备份、硬件自检

收藏置顶 / 最近用过 / 按身份与风险筛选 / 「显示危险功能」真隐藏开关；按键面板收成 5 常用 + 更多；应用备份（安装包 + root 下 CE/DE 数据）；硬件自检；按应用筛选的通知历史；显示类一组；桌面快捷方式开关。⚠ 这些模块**只保证编译通过、打进 APK**，未逐条真机验过，不等于「能用」。

### v38：回读判定、所有者/用户组、修改时间

用户截图里 `chmod 666` 输出 `-rw-rw---- 660 u0a0:media_rw /sdcard/lapHelper.txt`，下面却写着「✓ 执行成功」。用户原话：「更改权限完应该看是否真的更改了，命令执行成功但是没有改成功不是误导用户吗」「我知道没更新但是你新版也没修」。**后半句是对的**：v37 加了 `ls -ldZ` + `stat` 回读，但只把实际结果显示出来，**没有拿它判定**，结果头仍是「✓ 执行成功」。这版把判定补上了。

**① chmod 以回读值判定（核心修复）**

- 执行前记 `stat %a`，执行后再记一次；期望与实际都补成 4 位字符串比对（**纯字符串补零**，不用 `printf %d`，因为它会把 `0755` 当八进制解析）。
- 不一致 → `exit 2` → Engine 标 ✗ → 结果标题变成「**✗ 未生效：修改权限 …**」，尾部写「已回读实际结果」。
- 失败诊断会打印 `id`、`stat -f %T` 文件系统类型、挂载项、`ls -ldZ`、`getenforce`，并给出结论：**`/sdcard` 是 FUSE/sdcardfs 模拟外部存储，内核不保存 POSIX mode 位，mode 由挂载选项固定（常见 660/664/770），chmod 返回 0 只是用户态 FS 收下了请求 —— 不是权限不足，切 Root 也不会变。**
- 文件页在 Shizuku 档失败时**自动用 Root 再跑一次**，把两次输出都拼进结果弹窗，于是「Root 也不行」是实测结论而不是我嘴上说。
- 顺手修了另一处一直存在的假成功：`perform()` 的 LOCAL 分支以前是 `ExecResult(local != null, ...)`，**恒为成功**，文本里明明写着 ✗ 也报 ✓。现在按「有没有 ✗ 行」判定；`localChmod` 也改成设完回读 `canRead/Write/Execute` 比对。

**② 结构化属性弹窗（参照你给的 MT 图）**

点「ℹ️ 属性（可改）」→ 权限 / 所有者 / 用户组 / 修改时间四行各带「修改」，点一下直接进对应编辑弹窗，不用回列表翻。数据由 `attrCmd()` 用 `__HT_ATTR_BEGIN__/END__` 块输出 `KEY|VALUE`，`parseAttr()` 只认块内行 —— 沿用 v35 那个「滚木假文件」之后立的规矩，不会被命令回显污染。另留了「🔍 原始 stat」作 ROM 不兼容时的退路。

**③ 更改所有者 / 用户组**

参照 `u0_a0 - 10000` / `media_rw - 1023` 那种显示，做成 **M3 弹窗 + 常用 UID/GID 预设 chips + 数字输入**（比下拉更不容易误触，和 v37 权限预设一致）；留空 = 保持原值，目录可勾 `-R` 递归。`chown uid:gid` 写法失败会自动退成 `chown` + `chgrp` 分两次重试。

**同样回读判定**：`stat %u/%g` 与期望比对，不一致报 ✗ 并说明 `/sdcard` 是 FUSE 模拟存储、uid/gid 由挂载选项固定、**root 也改不动**。「应用自身」档没有 chown 的 File API，会直接拒绝而不是报成功。配套 `file.ids` 列出常用 id + `pm list packages -U` 应用 uid。

**④ 更改修改时间**

参照 MT 的「当前时间 / 取消 / 确定」三按钮。`touch -c` 不创建文件；指定时间用 `touch -t`（本地时间，与 `stat %y` 同时区）→ 回读前 19 字符比对；「当前时间」用 `date +%s` 与 `stat %Y` 的 epoch 差值 ±3 秒判定（容忍执行延迟）。不生效都报 ✗。「应用自身」档用 `File.setLastModified()` + 回读 `lastModified()`（2 秒内容差）。

**能力 569 → 575 条 / 33 组**（新增 `file.attr` / `file.chown` / `file.chgrp` / `file.ids` / `file.touch_time` / `file.touch_now`）。

### v37：mv 原子优先、权限预设、流式摘要复用

用户转来 DS4.1 Flash 对 v36 的三条建议，逐条看过后基本全采纳，**补了两处它没覆盖的 Android 特有坑**，也保留了一处不同意见。

**① 移动到：先 mv，失败才回退（采纳，且改得比 v36 对）**

v36 一律 `cp -r → 校验 → rm -rf`，同分区也白走复制，慢一个数量级，还会丢 SELinux 标签 / 属主 / xattr / 符号链接。现在：

1. 先 `mv`。同分区就是 `rename(2)`，**原子、瞬时，inode 不变，属性全跟着走**，成功即结束（`exit 0`）。
2. 只有跨分区才回退 `cp -a`（失败退 `cp -r`）→ 比 `size` → 比 `SHA-256`（目录则生成「相对路径 → sha256」清单再 `cmp`）→ **一致才 `rm -rf` 源**。
3. 目标已存在直接拒绝覆盖；校验不通过保留源；只有「校验通过但删原失败」才提示两份都在、需手动处理。

**补坑 A（DS 没提）**：Android toybox 的 `mv` 跨分区**可能自己内部 copy+delete 且照样返回 0**。只看退出码会把非原子复制误判成成功、跳过校验。所以脚本回读「源是否还在 + 目标是否存在」来判定是否真走了 rename，不满足就继续走回退校验。已用「假 `mv` 返回 0 但什么也不做」实测触发这条分支。

**补坑 B（反射实测抓到）**：Java `File.renameTo()` 不会自动建目标父目录，不先 `mkdirs()` 就会白白掉进回退分支、丢掉原子性。应用自身档已补上。

**② 权限：预设 + SELinux 边界 + 回读（采纳）**

- 弹窗顶部加 **600 / 644 / 700 / 755 / 777** 预设 chips，点一下即用；自定义八进制框保留作进阶，九宫格与实时 `rw-r--r-- (644)` 不变。
- 明文写清：**chmod 只改 ugo mode 位，改不了 `u:object_r:app_data_file:s0` 这类 SELinux 标签；Android 上标签往往比 mode 更要紧，改错可能导致应用读不到自己的数据。**
- 不再「只报成功」：执行后立刻 `ls -ldZ`（ROM 不支持 `-Z` 则退回 `stat`）+ `stat` 复核，结果弹窗里能看到实际标签与 mode。
- 配套新增 `file.selinux` 查看、`file.chcon` / `file.restorecon`（均标 DANGER，需 root）。

**③ 哈希：一套流式摘要供四个场景复用（采纳，但没删扩展算法）**

抽 `allDigests()`：**一次 64 KiB 流式读**喂给 MD5 / SHA-1 / SHA-256 / SHA-224 / SHA-384 / SHA-512 + CRC32，几百 MB 不进内存也不读 7 遍。它被四处共用：算哈希、复制后校验、移动前校验、比较两个文件。shell 侧对应统一 `verify_pair()`：普通文件比 size + SHA-256，目录按相对路径逐文件比对。

**不同意见一处**：DS 说「MD5 / SHA-1 / SHA-256 / CRC32 够用」。这四项确实够，所以**排到前面标「常用」**；但 SHA-224/384/512 是 `command -v` 探测后顺手算的，ROM 缺了就跳过，成本几乎为零、删了反而少一种核对手段，故**保留为「扩展」**。

新增 3 个可复用入口：`file.compare`（并排列出两边全部摘要逐项 ✓/✗）、`file.copy_verify`（复制后不立刻报成功，先跑同一套校验）、以及文件页的「⚖ 比较两个文件…」「✅ 复制并校验…」「🏷 SELinux 上下文」按钮。

**能力 564 → 569 条 / 33 组**。

### v36：权限九宫格、7 种哈希、移动到

用户发来 MT 管理器的「权限」弹窗截图（3×3 勾选 + 设置UID/设置GID/粘滞 + 底部 `rw-rw----(660)`），三句原话：「修改权限：777 之类，ui 依旧 material3 的弹窗，但是给你个参考」「哈希计算太少了，加点 sha256 之类的」「只有复制到，没有移动到，这个简单，复制好了把原路径的文件删了就行」。

**① 权限九宫格（照参考图做，但用 Material3 控件）**

新增 `PermBits` 位模型（`owner/group/other` 各 0~7 + `suid=4000 / sgid=2000 / sticky=1000`），能从 `stat %A` 的 `-rw-r--r--`、`drwxrwxrwt`、`-rwsr-Sr--` 正确解析，也能从 `644 / 4755 / 1777` 反解。`ChmodDialog` 用 `AlertDialog` + 9 个 `Checkbox` + 3 个特殊位勾选，底下实时显示 `rwx()` 与 `octal()`，另给一个八进制输入框**双向联动**（填 777 自动勾满，点勾选也回写数字）；非法值（8、非 3/4 位）标红并禁用「确定」。

确定后 `chmodCmd` 支持 3~4 位八进制并 `stat -c '%A %a %U:%G %n'` 回读；应用自身档 `localChmod` 用 `File.setReadable/Writable/Executable` 近似，**明确写出「组/其它/特殊位做不全，请切 Shizuku 或 Root」**，不伪装成精确 chmod。

**② 哈希 2 → 7 种**

原来只有 `sha256sum + md5sum`。现在 `hashCmd` 用 `for c in md5sum sha1sum sha224sum sha256sum sha384sum sha512sum; do command -v ...` 逐个探测，ROM 缺哪个就打印「本机不支持，跳过」而不是中断，最后补 POSIX `cksum` 与大小。应用自身档 `localHash` 改成**一次流式读取喂给 6 个 `MessageDigest` + `CRC32`**，大文件不再读 7 遍；输出标明 CRC32 不是密码学哈希。

顺带加 `file.hash_verify`（能力库）：填 64 位十六进制期望值，算实际 SHA-256 比对，一致 ✓ / 不一致 ✗ `exit 2`；期望值先过滤成 `0-9a-f`，`'; echo INJECTED; #` 这种会被削成 `ececed` 并因长度不对直接拒绝，不进命令。

**③ 移动到（复制 → 校验 → 删原）**

完全按用户那句话做，但比裸 `cp && rm` 多两道保险：

```sh
mkdir -p <目标父目录>          # 目标父目录不存在也能移动
cp -r '源' '目标' || exit 2    # 失败：原文件未动
[ -e '目标' ] || exit 2        # 目标不存在：原文件未动
文件则比对两边 stat %s 大小     # 不一致：原文件未动
rm -rf '源'                    # 全通过才删
```

「复制成功但删原失败」会明确写「现在两份都在，请手动处理」并 `exit 3`。应用自身档 `localMoveTo` 同逻辑（复制→校验→`deleteRecursively`），同路径、系统关键目录直接拒绝。文件操作对话框新增「📦 移动到…」，默认目标填 `/sdcard/Download/<名字>`。

**顺手修了反射测出来的真 bug**：`copyRec()` 复制文件到不存在的父目录时 `outputStream` 会抛 `FileNotFoundException`，现在 `dst.parentFile?.mkdirs()`；`copyCmd` / `moveToCmd` 也都先 `mkdir -p` 目标父目录。

**能力 562 → 564 条 / 33 组**（新增 `file.move_to`、`file.hash_verify`；`file.hash`、`file.chmod`、`file.open_ui`、`file.move` 标题与说明同步更新）。

### v35：文件管理器降身份、修假文件、结果改弹窗、换成「用其他应用打开」

用户发来两张图：图 76 是一个叫 `null || echo "UNKNOWN|||||0||$f"`、大小 `0 B`、权限 `%A`、属主 `%U:%G` 的假文件；图 77 是文件管理器页被底部输出框挤到只剩一行 `SwiftBackup`，并且输出框里全是命令回显。四句原话：「身份为什么要那么高呢？管理所有文件的权限不就可以了吗」「这又是什么滚木玩意」「这输出框太高了吧，上面是一点空间都没有啊」「我建议你直接把查看文本删了，然后做一个打开方式，用其他应用打开嘛，然后文件属性什么玩意的用一个单独的弹出的框来显示」。

**① 那个假文件是什么 —— 不是 ROM 的锅，是我把命令回显喂给了解析器**

`ShellLikeBackend.runCommand` / `ShizukuBackend.runCommand` 默认在输出开头拼 `"=== 命令 ===\n$cmd\n\n=== 输出 ===\n..."`。文件管理器把整段 `r.output` 丢给 `FileOps.parse()`，而 `listCmd` 里那行

```sh
stat -c '%F|%A|%U|%G|%s|%y|%n' "$f" 2>/dev/null || echo "UNKNOWN|||||0||$f"
```

恰好含 7 个以上 `|` → `split('|', limit=7)` 得到 7 段 → 被当成一条合法 stat 记录：名字从 `/dev/null || echo ...` 取 `substringAfterLast('/')` 得 `null || echo ...`，`perms=%A`、`owner=%U`、`group=%G`、`time=%y`、`size=0`。图 77 那「21 条读取异常」也是同一批命令回显里格式不对的行。

两道保险一起上：

- `Engine.raw` / `runCommand` 加 `echoCommand` 参数，文件管理器传 **false** → 输出只含真实 stdout，不带回显也不带诊断段；终端页、能力库默认仍保留完整回显方便排查
- `listCmd` 用 `__FM_BLOCK_BEGIN__` / `__FM_BLOCK_END__` 把真实数据段包起来，`parse` 改成**块内状态机**，块外一律忽略（不进 errors）；`formatListing` 的「原始 stat 输出」也只展示块内行
- `needsRoot()` 排除回显里的模板文字（`"echo '__FM_NOT_DIR__'"`），不再因为命令里出现这个字符串就误判成需要 Root

**② 身份：默认降到「应用自身」**

用户说得对，`/sdcard` 根本不需要 shell。新增 `FmMode`：

| 档 | 实现 | 能到哪 |
|---|---|---|
| **应用自身（默认）** | `java.io.File` + `MANAGE_EXTERNAL_STORAGE` | `/sdcard`、外部存储 |
| Shizuku | shell 2000 | `Android/data` 等 |
| Root | uid 0 | `/data/user/0/<pkg>`（0700） |

Manifest 声明 `MANAGE_EXTERNAL_STORAGE`（特殊权限，仍需用户在设置里手动开，页面上有「去授权」直达）；没开会明确提示「列表可能不全」。所有操作在应用自身档也用纯 File API 实现：`localStat / localHash（MessageDigest 流式）/ localDu（递归）/ localFind（walkTopDown 2 层）/ localCopy / localMove / localMkdir / localDelete / localChmod`，`chmod` 如实写明 File API 只能近似设 r/w/x、改不了组与 SELinux 上下文。

**边界讲清**：`MANAGE_EXTERNAL_STORAGE` 只管外部存储，**读不到 `/data/user/0/<pkg>` 的 0700 私有目录**，也读不到别的包内部的 `Android/data`（A11+ 部分 ROM）。从应用详情页跳进内部目录时会自动切 Shizuku，Shizuku 再读不到才自动升 Root —— 但起点永远是最低档，不会一上来就亮 Root。

能力库补一条 `file.list_local`（`sdk.file_list_local`，纯 SDK 中文清单），把这条低权限路径也做成可搜索、可复制输出的能力。

**③ 输出框删掉，全部改成弹窗**

底部那个 `Card` + `heightIn(max=150.dp)` 整块移除，列表 `Card(weight(1f))` 终于能占满屏幕。新增 `resultDialog: Pair<String,String>?`，`AlertDialog` 里 `SelectionContainer` + 320dp 独立滚动 + 「复制全部」/「关闭」。属性 / 哈希 / 占用 / 查找 / 命令执行结果全部走它。

**④ 「文本预览」→「用其他应用打开」**

`file.text` 能力与 `FileOps.textCmd` 一起删掉（DEX 里已确认无残留）。文件操作对话框改成「📤 用其他应用打开」：

- `/sdcard` 下：`FileProvider.getUriForFile` + `ACTION_VIEW`，MIME 由扩展名推断，查询所有候选并逐个 `grantUriPermission`（`createChooser` 时权限不一定自动传给最终目标）
- `/data` 等私有目录：先 shell 复制副本到 `/sdcard/Download/HyperToolbox-open/`，再分享，弹窗里明说「这是副本，原件未动」

`file_paths.xml` 已有 `external-path` + `root-path`，不用改 Manifest 结构。

**能力 562 条 / 33 组（不变）。** 图 77 底部那个「文件」tab 是 v33 的旧截图，v34 已经从底栏拿掉了。

### v34：底栏去掉「文件」，只留两处入口

用户发来首页截图（底部 6 个 tab 挤在一起），说「最底下的栏太拥挤了，你这半残的管理器就别单独占一个了，把最底下那栏里的入口删了，只留快捷入口和能力库里的就行」。「半残」是上一版我自己写的定位（没有双窗口 / 压缩解压 / 文本编辑 / APK 反编译），这回照字面理解：文件页保留，但**不配单独占一个底栏入口**。

`ui/HyperRoot.kt` 的 `MainNav` 过滤条件从 `it != Page.VPN` 改成 `it != Page.VPN && it != Page.FILES`，底部回到 5 项。`Page.FILES` 枚举、`SubRoot` 的 `Page.FILES -> FileManagerScreen()` 分支、`SubActivity` 的 `Page.valueOf("FILES")` 全部保留，所以三处入口都能正常进：

1. 首页快捷入口 → `MainActivity` 用 `page=FILES` 起 `SubActivity`
2. 能力库 `file.open_ui`（`sdk.open_files`）→ `NavBus.go("FILES")`，SubActivity 内部切页
3. 应用详情「🗂 在文件管理器打开这个应用的数据目录」→ 写 `FileNav.pendingPath` 后同样 `NavBus.go("FILES")`

进到 FILES 页时这 5 项都不高亮（没有对应 tab），用顶部「←」或系统侧滑回主界面；**没有注册任何返回回调**，v20 那套系统预测动画不受影响。能力表一行没动，仍 **562 条 / 33 组**。

**能力 562 条 / 33 组（不变）。**

### v33：Activity 图标、两个数据目录、轻量文件管理器

用户发来图 74（别的工具那个「请选择多选项目」页，7 个彩蛋 Activity 图标各不相同），说「我记得每个 activity 的图标不同，这个也显示出来吧」；顺带要「每个应用单独的列表里再加查看应用的两个数据目录」，最后补一句「想让你给这个软件内置一个像 MT 或 NP 一样的文件管理器，你能做最好，嫌麻烦就算了」。

**① 每个 Activity 的图标**

`ActivityInfo` 允许单独声明 `android:icon`。`ui/ActivityPicker.kt` 新增 `ActivityIconCache`：用 `PackageManager.getActivityIcon(ComponentName(pkg, cls))` 取（内部走 `ActivityInfo.loadIcon()`，**没声明 icon 时自动回退到应用图标**，所以不会空一片），画到 96×96 ARGB_8888 Bitmap，进程级 HashMap 缓存。列表项从三行纯文字改成「40dp 图标 + 文字列」，`LaunchedEffect` 在 IO 线程按需加载，只组合出来的最多 80 条会触发解码；加载不出来显示 ▣ 占位。说明里写明图标来源。

**② 两个数据目录**

「两个」= ① 内部私有 `/data/user/0/<pkg>`（`/data/data/<pkg>` 是它的软链，0700）② 外部私有 `/sdcard/Android/data/<pkg>`（另列 `/sdcard/Android/obb/<pkg>`）。`FileOps` 里加了 3 条带 `pkg` 的能力，自动进「应用 → 点某个应用」列表，详情页置顶网格也补了「📂 两个数据目录」按钮：

- `app.data_dirs`：一键看两处，带 `du -sh`、顶层项数、`ls -la` 前 40 行；shell 读不到 `/data` 会如实写，不装成功
- `app.data_internal`：检测到 `Permission denied` 就 `exit 2` → Engine 自动升级到 Root 重试；另列 `shared_prefs / databases / files / cache / code_cache / no_backup` 各自占用
- `app.data_external`：Android/data + obb

详情页另加「🗂 在文件管理器打开这个应用的数据目录」：写 `FileNav.pendingPath = /data/user/0/<pkg>`，再 `NavBus.go("FILES")` 切页，页面读一次即清空。

**③ 文件管理器：做了，但先把边界说死**

新增第 6 个底部导航项「文件」+ 首页快捷入口 + `Page.FILES`（`SubActivity` 内部切页，不新开 Activity，也不注册任何返回回调 —— 侧滑仍是系统 cross-activity 动画回首页，页面内用「↑ 上一级」）。

**做了**：路径输入与书签（内部存储 / Download / Android/data / Android/obb / `/data/user/0` / `/data/local/tmp` / `/` / system / vendor）、Shizuku→Root **自动升级**（`/data/user/0` 是 0700，Shizuku 读不到就用 Root 重试并提示）、身份手动切换、文本预览（前 64 KiB）、`stat` / SHA256 / MD5 / `du` / `find -maxdepth 2`、复制 / 移动重命名 / 新建文件夹与空文件 / 删除（二次确认 + 系统关键目录黑名单）/ chmod、结果可选中复制、目录在前排序、最多 300 项。

**没做，也不装半残的**：双窗口、zip/rar 解压与压缩、文本编辑保存、APK 反编译与 DEX/SMALI、图片视频缩略图、批量多选、回收站。这些需要真正的文件解析器和编辑器，不是几行 shell 能糊出来的。

**关键实现选择**：不用 `ls -la` 解析。各 ROM 的时间列有 2/3 段、ACL 的 `+`、SELinux 的 `.`，名字带空格就整体错位。改用 `stat -c '%F|%A|%U|%G|%s|%y|%n'`，格式固定、`%n` 放最后，`split(limit=7)` 后文件名里的空格/竖线都不丢；解析不了的行进「读取异常」区而不是让整页空白，末尾保留原始输出。所有路径经 `q()` 单引号转义，删除拦住 `/`、`/sdcard`、`/data`、`/system` 等。

能力库也同步加了第 33 组 12 条（列目录 / 属性 / 预览 / 哈希 / 占用 / 查找 / 新建 / 复制 / 移动 / 删除 / chmod / 打开页面），让这些命令能搜索、能单独指定后端、能复制输出；`file.list` 复用 `FileOps::formatListing` 输出中文清单。

**能力 547 → 562 条 / 33 组。**

### v32：系统洞察 / 应用详情 18 条 + 组件启动器改成「选应用 → 自动列 Activity」

用户一次点了 7 个功能，随后补了图 73：那张图是「★ 启动任意 Activity」的执行弹窗，「组件（包名/类名）」要手填完整类名，还得自己先去别处查类名。附言「单独的活动启动器里加应用选择，选好了应用之后要自动读取全部 activity 并放在下面选」。这两波其实是同一个毛病：**能力有了，但用起来要先当侦探**。

**① 组件启动器（图 73 那条）**

没走 dumpsys，用的是 `PackageManager.getPackageInfo(GET_ACTIVITIES | GET_DISABLED_COMPONENTS | MATCH_DISABLED_COMPONENTS)` —— 公开 API，普通应用就能拿到**所有声明的 Activity**，包括 `exported=false`、被 `pm disable` 的，不依赖 ROM 的 dump 格式，也不需要 Shizuku。

`ui/ActivityPicker.kt` 里的 `ActivityPickerSection`：

- 「📱 选择应用」复用已有的 `AppPickerDialog`
- `LaunchedEffect(pkg)` 自动后台读清单，选完就列出来，不用再点一次「读取」
- 每条标 ★桌面入口 / 未导出⚠ / 需权限 / 已禁用 / alias→，点一下把 `pkg/类名` 填进 comp 输入框
- 搜索框 + 固定 220dp 自身滚动区（外层 ExecutorDialog 是 `verticalScroll` Column，**必须给固定高度**才能安全嵌套、也不把几百个条目一次性组合出来）
- 挂到 `activity.start` / `activity.probe` 的执行弹窗上；应用详情页点「🧩 组件启动器」走同一个弹窗，只是预带 `pkg` 并清空 comp 默认值

`queryIntentActivities(MAIN/LAUNCHER)` 额外算出「桌面入口」排在最前。说明里写清：未导出 / 需签名权限 / 已禁用的，AMS 照样拒，跳不动先跑探测能力。

**② 应用详情页 5 个置顶按钮**

原来点一个应用是「一个权限按钮 + 500 多条能力的搜索列表」，用户要的 4 类藏在里面。现在置顶成 2 列网格：🧩 组件启动器 / 📦 APK 信息 / 🔑 签名指纹 / 🔖 快捷方式·小组件 / 💥 崩溃日志。`toRun` 从 `Pair<Capability, String>` 改成带完整 `initialArgs` map，组件启动器才能顺手把 comp 默认值清掉。

**③ 18 条新能力（第 32 组）**

| 类别 | 做法 | 边界 |
|---|---|---|
| 查看 WiFi 密码 | 读 `WifiConfigStore.xml`（A11+ 在 `/data/misc/apexdata/com.android.wifi/`）的 SSID / PreSharedKey | 目录 0700，Shizuku(2000) 读不到 → `exit 2` 自动升 Root；没 root 给二维码退路；EAP/SAE 凭据可能是证书或加密 blob |
| 查看使用情况 | SDK `UsageStatsManager` 按前台时长排行 + shell `dumpsys usagestats` 事件明细 | SDK 版要用户手动授「使用情况访问」，adb/root 都替不了，没授权如实报并指路；shell 版不需要授权 |
| 应用耗电排行 | `dumpsys batterystats` 的 `Estimated power use`，Kotlin `outputTransform` 把 `Uid u0a123` 换算成 uid 10123，再用 `cmd package list packages -U` 翻成包名、按 mAh 降序 | BatteryStats 估算值不是硬件实测；统计自上次充满 / `--reset`，末尾保留原始段防 ROM 改格式 |
| APK 信息 / 签名 | `pm path` + `dumpsys package` + `stat/sha256sum`；另用 `GET_SIGNING_CERTIFICATES` 算 MD5/SHA-1/SHA-256 与 Subject/Issuer/有效期/多签名/证书轮换 | 纯 SDK，不需要 shell；dumpsys 的签名段在 A12+ 常改名，所以指纹单独走 SDK |
| 快捷方式 / 小组件 | `dumpsys shortcut`（按包 awk 取段）+ `dumpsys appwidget`（provider / 已放置 / host） | ShortcutManager 只允许应用读自己的；部分 ROM 桌面图标在 launcher.db，需 root，说明里写明 |
| 崩溃日志 | `logcat -d -b crash` + `dumpsys dropbox --print data_app_crash/anr` + 全量 logcat 过滤；另有全局总览、ANR、导出到 Download | crash 缓冲重启即清；`/data/anr` traces 通常只有 root 可读；日志可能含敏感串 |

**④ 顺手**：`SdkBackend` 加 `sdk.usage_stats` / `sdk.app_cert` 两个分派；`AppExtras` 集中放脚本与 SDK 查询，所有包名在 grep / awk 表达式里先过白名单，命令参数位置用 `q()` 单引号包住，防注入。

**能力 529 → 547 条 / 32 组。**

### v31：直驱供电从「探测 + 手填三字段」改成零参数一键开关

用户发来一张截图，把门槛讲得很具体：v24 那一组共 **4 条**（打开设置页 / 探测相关键 / 写入自己填 namespace·key·value / 查看电池状态），**真正把开关打开的那条要手填三个字段，而且得先跑一次探测、再从输出里找键名**。普通用户走不完这套流程，所以「做了」等于「没做」。

然后直接把答案给了：

- `secure/settings_battery_charge_director`（当前 0）
- `secure/settings_battery_charge_director_game_cube`（游戏魔盒那份，也 0）

并且用 adb 写入 `1` 后能读回 `1` —— **可写、能持久化**，验证完已还原成 `0`。这比我 v24 说的「把蓝河 APK 给我反编译」直接得多，也再次说明「查不到公开资料」不等于「做不到」，只是我当时不该把探测成本转嫁给用户。

**改法**

- `ToolboxV24` 新增两个常量 `DIRECT_MAIN` / `DIRECT_GAME`，命名空间固定 `secure`，不再让用户选。
- `directPowerToggle(target, on)`：`main` / `game` / `all` × `开(1)` / `关(0)`，共 6 条一键能力，**全部零参数**。每个键 `settings put` 后立刻 `settings get` 回读，与目标不一致就 `bad=1` → `exit 2`，让 Engine 自动升级到 Root 重试；绝不把「命令返回 0 但状态没变」伪装成成功（v27 那个坑）。
- `directPowerStatus()`：纯只读，打印两个开关值 + `dumpsys battery` 的 AC/USB powered、level、status + secure 表里全部 `charge_director|direct_charge|bypass` 键。值 `null` 表示这台 ROM 没有这个键；`1` 但没插线 / 电量≤20% 时硬件不会真的走直驱，说明里写清。
- 结果输出还会带当前充电条件，方便判断「键写进去了但硬件没切」是不是条件没满足。
- 能力表 G27 从 4 条扩到 11 条：6 条一键开关 + 1 条状态 + 设置页 / 电池状态原样保留 + **探测与自定义写入降级为「高级 / 实验」**，标题和 note 都写明「不用再先跑这条找键名」。`power.direct_set` 的 key 默认值直接填成 `settings_battery_charge_director`，连实验都少填一格。
- 探测脚本里那两句「公开资料里查不到键名 / 把蓝河 APK 给我反编译」同步改成 v31 说明；`ToolboxV24` 顶部「查不到依据就只做探测+让用户填」的设计原则也补了例外。

**边界（照旧如实写）**：这两个是 **OriginOS 的厂商私有 Secure 键**，不是 AOSP 标准项，别的 ROM / 新固件可能没有或改名 → 回读会不一致并自动升级，不会装成功；`settings put secure` 走 Shizuku(2000) 的 shell 权限即可，不需要 root、不需要「修改系统设置」开关，也不需要 `WRITE_SECURE_SETTINGS` grant（用户验证路径就是 adb）。值只代表**开关偏好**：官方条件仍是有线充电中且电量>20%，单次充电生效、拔线自动关。

**能力 522 → 529 条 / 31 组。**

### v30：为什么只有「应用」和「能力库」掉帧（21 / 41 fps，其它页 100 fps）

用户拿帧率悬浮窗量了三张图：终端 **101.0**、应用列表（535 个应用）**21.4**、能力库（共 522 条）**41.8**，问「为什么其它页面都很正常，一到这两个就卡」。这个梯度本身就把锅指得很准——**只有这两个是长列表，而且卡的程度和「列表构造时做了多少同步工作」完全成正比**。

**① 应用页最卡：535 次 `loadLabel()` 跑在组合主线程**

```kotlin
val apps = remember {
    pm.getInstalledApplications(...).map { ai -> ai.loadLabel(pm).toString() }  // ← 535 次
    .sortedBy { it.label.lowercase() }
}
```

`remember {}` 里的代码是**组合阶段同步执行**的。`ApplicationInfo.loadLabel()` 会走 PackageManager 拿应用标签资源，535 次 binder / 资源查找全压在主线程；而且 `SubRoot` 用 `when(page)` 切 tab，页面会被销毁重建 → **每次切回「应用」都重跑一遍**。这就是进页面瞬间卡、比能力库还低一半帧率的原因。

改法：`LaunchedEffect(Unit) + withContext(Dispatchers.IO)` 后台加载，结果写进 `mutableStateOf`，加载期间显示转圈；再加一个进程级 `AppListCache`，切 tab 回来直接出列表，不再重复 loadLabel。

**② 两个列表的懒加载没吃满：LazyColumn 缺 `weight(1f)`**

两个页面都是 `Column(Modifier.fillMaxWidth()) { 头部; LazyColumn { … } }`——根 Column 是 **wrap_content**、`LazyColumn` 没有 `weight` / 固定高度。父层 `Box(fillMaxSize())` 虽有界，但这种写法在部分 Compose / ROM 组合下会让 LazyColumn 拿到宽松的高度约束，退化成「一次性组合全部 535 / 522 个 Card」。首页、终端、激活页都是十来个固定控件，所以完全没感觉。

改法：根 `Column(Modifier.fillMaxSize())`，搜索框固定，`LazyColumn(Modifier.weight(1f).fillMaxWidth())` 拿严格有界高度；`items` 补 `contentType = { "app" / "cap" }`，分组头也加 `contentType = "header"`，减少 diff 开销。

**③ 能力库每帧都扫全表**

```kotlin
val list = CapabilityRegistry.search(query)      // 522 条字符串匹配
val grouped = list.groupBy { it.group }          // 建 31 个分组
```

这两行在 `CapabilitiesScreen()` 函数体里，**任何一次重组都会重跑**（打开弹窗、切主题、状态灯刷新、甚至滚动引起的父重组）。改成 `remember(query) { … }`，只在搜索词变化时算一次。

**④ v29 按键面板的附带开销**

39 个 Button 全在 `KeyPadCard` 同一个重组作用域里，点一个键改 `running` / `result`，整片按钮跟着重画。现在每个按钮抽成独立 `KeyPadButton`，外层 `key(a.id)`，`chunked(2)` 用 `remember(expanded)` 缓存 → 状态读取下沉，只有变化的那一两个重组。

**⑤ 顺带**：应用详情弹窗里 `CapabilityRegistry.forPackage().filter{}` 也改成 `remember(capQuery)`，不再每次重组扫 522 条。

**边界 / 没做的**：应用列表仍是一次性把 535 条 `AppItem` 放进内存（几十 KB，可忽略），没做分页——有界 LazyColumn 只组合可见项，没必要分页；能力库 `grouped.forEach` 仍会为 522 条生成 item *声明*，但那只是 lambda 调用、不组合 composable，开销远小于真正的 measure/layout。帧率悬浮窗本身是别的进程的 overlay，与页面无关。

**能力数不变：522 条 / 31 组。**

### v29：按键模拟面板（一键，不用填 KeyEvent 码）

用户确认 v28 的 Dhizuku 修复生效后，甩来图 67（别的应用的「按键模拟」卡片：返回 / 主页 / 多任务 / 锁屏 / 音量+ / 音量- / 静音 / 截屏）和图 68（本应用里只有一条要手填数字的「发送按键」），一句「这些按键应该都能模拟吧，都做进去，有少了的你也可以加一点」。

之前不是没按键，是**只有 `ui.keyevent` 一条要自己填码**，`ui.split_screen` 固定成 187，`a11y.global` 走无障碍全局动作——想按个返回还得先记住 4 这个数字，确实反人类。

**做法**

- 新增 `core/KeyPad.kt`：`KeyAction(id, label, icon, command, note, caution)`，basic 8 条按图 67 原顺序，extra 31 条补常用键与状态栏动作。命令都是完整 shell 串，由 `input keyevent <码>` / `cmd statusbar ...` / `screencap` 组成，`$(date +%s)` 用 `const val D = "$"` 拼出来避免 Kotlin 模板误解析。
- 能力表新增第 31 组「按键模拟（一键）」：遍历 `KeyPad.all` 生成 `key.*` 能力，固定命令、无需参数。所以**能力库能搜到、能强制某个后端、能复制命令**，面板只是免填码的快捷入口，执行仍走 Engine 的自动升级链（Shizuku → Root）。
- 新增 `ui/KeyPadCard.kt`：M3 卡片，2 列按钮网格；点一下直接 `Engine.run`，按钮转圈、卡片内显示 ✓/✗ 与原始输出（可选中、可复制），下方小字给该按键的说明；「▾ 更多按键」展开剩余 31 个，「自定义 KeyEvent 码」直接打开原来的 `ui.keyevent` 弹窗。
- 能力库页搜索框为空时把面板置顶（搜索时让位）；首页「快捷入口」加了直达按钮。
- 带 ⚠ 的是会改变屏幕 / 通话状态的：锁屏、休眠、长按电源、亮屏并解锁、拨号、挂断。不加二次确认——按键模拟就是即时动作，加确认反而反人类；只在按钮和说明里标出来。

**补了哪些**

亮屏 / 唤醒(224)、休眠(223)、长按电源弹关机菜单、亮屏并解锁（无密码）、菜单(82)、播放暂停(85)、上一曲(88)、下一曲(87)、停止(86)、耳机键(79)、相机(27)、搜索(84)、语音助手(219)、拨号(5)、挂断(6)、回车(66)、退格(67)、空格(62)、Tab(61)、ESC(111)、方向键四个(19~22)与确认(23)、展开通知栏、展开快速设置（失败退回通知栏）、收起通知栏、**截屏并存文件**（`screencap -p`，解决 `KEYCODE_SYSRQ=120` 在部分 ROM 没反应）、数字 0 / 1。

**边界**：`input keyevent 120` 在不少 ROM 上不触发截屏，用「截屏并存文件」兜底；`--longpress` 旧版 input 不支持时自动退回普通电源键；`cmd statusbar expand-settings` 子命令名因 ROM 而异，已加兜底；`wm dismiss-keyguard` 只对无密码 / 已解锁设备有效。Shell 注入按键走的就是 adb shell input 那条通道，Shizuku(2000) 够用，不需要 root。

**能力口径修正**：此前各版 README 写的「436 / 443 / 448 / 449 条」是静态数 `cap(` 调用点，漏了运行时由循环生成的能力（用户限制全表、Settings 45 个页面、本次 39 个按键等）。以 `CapabilityRegistry.all.size` 为准：**v28 = 483 条 / 30 组**（用户图 68 搜索框显示的「共 483 条」正是这个数），**v29 = 522 条 / 31 组**，新增 39 条全是按键。以下历史段里的能力数只作相对增量参考。

### v28：真正的病根 —— DPM 实例的 mContext 包名 ≠ binder 转发后的 uid

v27 装好后用户回了两张图，一句「没啥区别啊」：

- 图 A（DO 视角状态查询）显示 **「✓ 由 DHIZUKU 执行」**，可输出里 `isApplicationHidden` / `isPackageSuspended` 都是 `读取失败: Caller with uid 10410 is not com.hyper.toolbox.debug`，只有 `isUninstallBlocked = false` 成功。
- 图 B（解挂，强制 Dhizuku）仍是 `SecurityException: Caller with uid 10410 is not com.hyper.toolbox.debug`，诊断里本应用 uid 却是 **10459**。

两个 uid 不一样，把线索钉死了：**10410 是 Dhizuku 服务端转发后的 `Binder.getCallingUid()`，而异常里那个包名 `com.hyper.toolbox.debug` 是 DevicePolicyManager 自己传出去的**。

AOSP 的 `DevicePolicyManager` 会把 `mContext.getPackageName()` 当作 `callingPackage` 显式塞进 `IDevicePolicyManager` 的 binder 调用（例如 `installCaCert` 就是 `mService.installCaCert(admin, mContext.getPackageName(), certBuffer)`），服务端再拿它和 `Binder.getCallingUid()` 比对。v26/v27 的 `proxyDpm()` 用**本应用 ctx** 反射新建 DPM 实例，于是系统收到「我是 com.hyper.toolbox.debug」，可 binder 实际来自 Dhizuku 进程 → 校验拒绝。`isUninstallBlocked` 不传/不校验 callingPackage，所以它能过，正好解释了图 A 那个半成功。

**Dhizuku-API 官方 README 的写法**是先用 owner 包名创建 Context 再取 DPM：

```kotlin
val context = appContext.createPackageContext(
    Dhizuku.getOwnerComponent().packageName, Context.CONTEXT_IGNORE_SECURITY)
val manager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
// 再把 mService 换成 Dhizuku.binderWrapper(...)
```

我 v3 为了「不污染全局单例」改成反射新建实例，却把 `ctx` 一起带过去了，跳过了最关键的那一步。

**改法**

- `DhizukuClient.proxyDpm()`：用 `createPackageContext(ownerPkg, CONTEXT_IGNORE_SECURITY)` 得到 `ownerCtx`，反射构造 `DevicePolicyManager(ownerCtx, proxiedIface)`。DPM 自报包名变成 `com.rosan.dhizuku`，与转发后的 uid 一致，校验通过。`createPackageContext` 失败会退回本应用 ctx 并在诊断里写明。
- **v27 的「自动申请 DELEGATION_PACKAGE_ACCESS」整个撤掉**：binder 代理路径伪装成 owner 直调，压根不走 delegate 校验，申请了也白申请，还会 `invalidate()` 掉刚建好的代理缓存。改成只在捕获 uid 不匹配时，自动切**路径 B**：本应用系统 DPM + 委托（这时 uid 与自报包名都是本应用，DPMS 才走 delegate 校验）。两次尝试的输出都保留。
- **修假成功**：`freeze_state` 里任一字段读取失败现在标 `✗`，结果判失败；`hide_app` 回读不是预期布尔值也算失败。图 A 那种「两项失败还打 ✓」不会再出现。
- **新增「★ Dhizuku 调用身份诊断」**：只读，打印 DPM 实例自报包名 / owner 包名 / 两者是否一致 / uid / activeAdmins / delegated scopes。装上先跑这条，一致就说明修对了。
- 诊断输出加了「DPM 实例自报包名 ← 必须等于 Dhizuku owner 包名」和异常提示，不用再靠猜。

**边界**：`createPackageContext` 拿不到 owner 包名、或反射构造签名在个别 ROM 上变化时，路径 B 兜底；两条都失败会如实报，不装成功。挂起若由**另一个 owner**（别的 PO / 已卸载的 DO）设置，同一 admin 也未必解得了，回读会报不一致——这时回原工具用原模式，或走 root 改 `package-restrictions.xml`。

**能力 448 → 449 条 / 30 组。**

### v27：别的工具挂起的应用解不掉 —— 不是权限，是「来源」和「委托」

**现象**：用雹把 AcFun 挂起后，桌面点图标弹「已被工作政策禁用」；用本工具「解除暂停应用」走 Shizuku 显示「✓ 自动升级后由 SHIZUKU 执行成功」，`pm unsuspend` 输出也没有报错，但应用**仍然挂起**。强制走 Dhizuku 则报 `SecurityException: Caller with uid 10410 is not com.hyper.toolbox.debug`。而 OwnDroid 打开应用详情，「挂起」开关能正确读到开、点一下就关掉。用户明确说「别猜了，也不需要雹的 API，雹就是调用一下」。

**三处真问题**

1. **挂起按 `suspendingPackage` 归属**。AOSP `SuspendPackageHelper.setPackagesSuspended` 把状态存在 `suspendParamsMap`，key 是 `UserPackage`（设置者 + 用户）。DPM `setApplicationHidden/setPackagesSuspended` 设的那条，和 `pm unsuspend`（suspendingPackage = shell）不是同一条；shell 清不掉 DPM 来源的，但 `pm` 仍返回 0 → 脚本一路 `echo` 到底，UI 显示「执行成功」。这就是图里那个假成功。雹 README 原话也是「冻结的应用需要通过相同工作模式解冻」。
2. **DELEGATION_PACKAGE_ACCESS 没接进执行路径**。`setPackagesSuspended` 除了 DO/PO 本人，还可以由被授予该 scope 的 delegate 调用。走 Dhizuku 代理时本应用只是 delegate，而 `DhizukuClient.grantDelegatedScopes()` 从 v8 起就只挂在「激活引导」的一个按钮上，`DhizukuBackend.execute()` **从没调过** → 调用被系统拒。OwnDroid / 雹的 HDhizuku 都会在授权后设这个委托范围。
3. **admin 组件是猜的**。v26 在 `DhizukuBackend.admin()` 里硬编码了 `com.rosan.dhizuku/...DhizukuDAReceiver` 当兜底，还在 `selfOwner` 时无脑返回本应用的 `HyperDeviceAdminReceiver`。服务端校验「admin 所属包 == 调用者 uid 所属包」，传错组件就抛 `Caller with uid 10410 is not com.hyper.toolbox.debug`。OwnDroid 能正常操作，用的是系统里**真实激活的 owner admin**。

**改法**

- **不再猜组件**：`admin(args, dpm)` 依次取 ① 用户显式填的 → ② `Dhizuku.getOwnerComponent()` → ③ `getActiveAdmins()` 里 `isDeviceOwnerApp/isProfileOwnerApp` 为真的那个 → ④ 只有一个激活 admin 就用它 → ⑤ 本应用确实是 DO/PO 才用自己的 receiver → ⑥ 都没有就明确报「探测不到」，让用户填 OwnDroid 里显示的组件。硬编码的 Dhizuku 类名整个删掉。`SelfOwnerBackend` 同样处理。
- **自动确保委托**：执行 `hide_app` / `suspend_app` / `block_uninstall` / `freeze_state` 前检查 `delegatedScopesText()`，缺 `delegation-package-access` 才 `grantDelegatedScopes()`（已有就不重复申请，避免反复 invalidate 代理缓存）。另加一条可手动跑的「申请 Dhizuku 包访问委托」能力。
- **执行后回读校验**：DPM 路径调完 `setPackagesSuspended` 立刻 `isPackageSuspended()` 回读，状态不符就返回失败并写明「这个挂起可能是另一个 admin 设的」；shell 路径 `pm unsuspend` 后 `dumpsys package | grep suspended=`，仍是 true、或压根读不到字段，都 `exit 3` 让 Engine 继续升级并如实报错，**绝不显示「执行成功」**。异常输出里附上实际 admin、调用者 uid、Dhizuku owner、当前 scopes，不用再猜。
- **新增「识别冻结状态与来源」**：像 OwnDroid 那个开关一样，把各 User 的 `hidden/suspended/enabled/suspendParams/suspendingPackage` 读出来，并解释「已被工作政策禁用 = DPM 来源」「图标灰掉 = shell 来源」「图标消失 = disable/hide，别用 unsuspend 解」。另有 DO/Dhizuku 视角的 `isPackageSuspended/isApplicationHidden/isUninstallBlocked` 查询。
- **root 兜底（DANGER）**：`act.unfreeze_root` 备份 `package-restrictions.xml` 后把 `suspended/hidden/enabled` 位改回去，配一条「软重启框架」让它生效；明确写这是最后手段、字段名跨版本可能不同。

**边界**：如果挂起是**另一个 owner**（比如另一个工作资料的 PO、或已经卸载的 DO）设的，同一个 Dhizuku owner 也未必能解 —— 回读会如实报不一致，不会装成功；这时要么回原工具用原模式解冻，要么走 root 改 XML。桌面弹「已被工作政策禁用」这个文案只说明是 DPM 来源，不保证一定由当前 admin 解除。`pm unsuspend` 的回读依赖 `dumpsys` 输出格式，个别 ROM 只写 `suspendParams`，脚本会明确说「无法自动确认」并判失败。

**能力 443 → 448 条 / 30 组。**

### v26：动作 × 后端矩阵（每条能力单独挑执行方式）

用户发来一张玩机工具的「设置」页截图：里面是「Root - 强行停止 / Root - 停用 / Root - 隐藏 / Root - 暂停 / Dhizuku - 隐藏 / Dhizuku - 暂停 / 设备所有者 - 隐藏 / 设备所有者 - 暂停 / 炼妖壶·Insular - 隐藏 / 炼妖壶·Insular - 暂停 / 系统应用 - 强行停止 / 系统应用 - 停用」这样的动作下拉，每个动作各自固定一种执行方式。

之前本工具只有 `BackendPolicy` 一把总闸（首页选「强制 Dhizuku」→ 全 app 436 条能力都只走那层），而且同一个动作被拆成两条能力：`app.hide`(pm hide，Shizuku→Root) 和 `dpm.hide_app`(setApplicationHidden，Dhizuku)，用户没法在一个动作里挑。

**① 每条能力的覆盖（`CapBackendPrefs`）**

按 `cap.id` 存进 SharedPreferences，跨重启保留，StateFlow 供 UI 即时重组。取值四态：

| 值 | 含义 |
|---|---|
| `GLOBAL`（默认） | 跟随首页全局策略 |
| `AUTO` | 这条能力忽略全局强制，走自己的自动升级链 |
| `INSULAR` | 炼妖壶/Insular：走 shell，自动把命令指向工作资料用户 |
| `Backend.name` | 这条能力强制只用该后端，不升级不降级 |

`Engine.run()` 优先级：**能力覆盖 > 首页全局策略 > 自动升级链**。结果头部与「后端尝试记录」都会写明本次用的是哪种方式，不再只显示「自动升级 / 强制 X」。

执行弹窗新增「执行方式」卡片 + 下拉，**只列这条能力真正能跑的后端**（`Engine.eligibleBackends()` 用 `canHandleForced` 过滤），选中后立刻生效并显示「恢复跟随全局」。首页策略卡也写明「这是总闸，每条能力可单独覆盖」及当前已设置的条数。另有「清空所有能力的执行方式覆盖」一键回退（不动首页全局策略）。

**② 把「设备所有者」从 Dhizuku 里拆出来**

`DhizukuBackend` 原来的 `resolveDpm()` 是「先试本应用是不是 DO/PO → 不是就借 Dhizuku binder 代理」，一个绿灯里混了两种身份，截图里那两行「设备所有者」「Dhizuku」没法分别选。v26 新增 `Backend.DO` + `SelfOwnerBackend`：**只认** `isDeviceOwnerApp / isProfileOwnerApp`，直接用系统 DPM，绝不退化成 Dhizuku 代理；没设过就明确报未激活并给出 `dpm set-device-owner` 的提示。

它接管 `setApplicationHidden` / `setPackagesSuspended` / `setUninstallBlocked` 与状态查询（正好是截图「设备所有者 - 隐藏 / 暂停」那两行）；其余 DPM 策略仍走 Dhizuku 后端，报错里明说，不装全能。`BackendPolicy` 里两项也拆成「设备所有者（本应用 DO/PO）」和「Dhizuku（共享 DO）」。

**③ 统一动作分组（G30，7 条）**

| 能力 | 可选方式 |
|---|---|
| ★ 强行停止 | Shizuku / Root / Insular |
| ★ 停用 / 启用 | Shizuku / Root / Insular |
| ★ 隐藏应用 | **DO / Dhizuku / Shizuku / Root** / Insular |
| ★ 暂停 / 挂起 | **DO / Dhizuku / Shizuku / Root** / Insular |
| 设备所有者状态查询 | DO |
| 查看应用动作状态 | Shizuku / Root |
| 清空所有覆盖 | SDK |

关键技巧：一条能力**同时带** `sdkAction = "dpm.hide_app"` 和 `command = "pm hide ..."`，于是 `canHandleForced` 对 DO/DHIZUKU（认 `dpm.` 前缀）和 SHIZUKU/ROOT（认 command）都返回 true，四个后端都能跑，不用为每个后端复制一条能力。DO 与 DHIZUKU 走 DPM，Shizuku/Root 走 `pm` 命令。

**④ 炼妖壶 / Insular 是真实现，不是假选项**

选中后 Engine 注入 `user=auto`，脚本用 `pm list users` 找非 0 的第一个用户（工作资料 / 分身 / 多用户），再对 `am force-stop --user U` / `pm hide --user U` / `pm suspend --user U` 执行。部分 Android 版本的 `pm suspend` 不带 `--user`，脚本会**先试带用户的、输出里出现错误关键词就回退当前用户并如实打印**，不会假装成功。找不到非 0 用户会 `exit 2` 并提示先去「多用户与工作资料」创建。也可以手动把用户 ID 填进「目标用户」参数。

**边界（都写进能力说明）**：设备管理员（ADMIN）没有隐藏/暂停应用的 DPM 接口，不列为选项；`exported=false` 之类 AMS 校验 root 也绕不过（v24 已记）；DO 与 Dhizuku 共用 `Identity.DHIZUKU` 这一行状态灯，激活引导里不会多出一行；「系统应用」在截图里是目标应用类型而非后端，这里用「目标用户」参数覆盖，没有单独做目标类型筛选。

**能力 436 → 443 条 / 30 组。**

### v25：Toast 报 `Looper.prepare()` —— 不是权限，是线程

用户跑「弹出 Toast」得到一屏堆栈：

```
java.lang.NullPointerException: Can't toast on a thread that has not called Looper.prepare()
  at android.widget.Toast.getLooper(Toast.java:205)
  at android.widget.Toast.makeText(Toast.java:592)
  at com.hyper.toolbox.core.backends.SdkBackend.execute(SdkBackend.kt:497)
  at com.hyper.toolbox.core.Engine$run$2.invokeSuspend(Engine.kt:168)
  at kotlinx.coroutines...DispatchedTask.run(...)
```

**根因**：`Engine.run()` 从 v1 起就整体包在 `withContext(Dispatchers.IO)` 里。shell / root / DPM / 读取类动作在 IO 线程都没问题，但 `Toast` 构造时会 `Looper.myLooper()` 建 `Handler`，IO 线程没有 Looper → 抛 NPE（异常名很误导，跟「空对象」没关系，是 `checkNotNull(looper)` 没过）。截图里「身份：普通 SDK / 可用后端：SDK」「所有 1 个可用后端都失败了」正好说明后端没选错、也不是权限不足。

**为什么 434 条里现在才炸**：绝大多数能力是 shell 命令、DPM 调用或纯读状态，只有少数几个真的碰 UI。同一个坑还藏着 `RotationOverlay.apply()` 的 `WindowManager.addView / updateViewLayout`（v6 加的悬浮窗全局强制旋转），只是还没被点到。

**改法（没有一刀切主线程）**：

- 不能把整个 `SdkBackend` 切 `Dispatchers.Main` —— `locationResolution()` 里 `Tasks.await(..., 8, SECONDS)`、`WifiManager` 扫描、`SettingsActions` / `PermissionCatalog` 反射探测都是阻塞调用，全压主线程会 ANR。
- `execute` 拆成 `executeOn(cap, args, forceMain)`：按 `isUiAction(sdkAction)` 白名单选 `Dispatchers.Main`，其余仍 `Dispatchers.IO`。白名单：`sdk.toast`、`sdk.clipboard`、`sdk.notification`、`sdk.rot_permission`、`sdk.rot_force`、`sdk.rot@*`。
- **兜底**：`catch` 里用 `isLooperError()` 沿异常链找 `Looper.prepare` / `not called Looper` / `Can't create handler inside thread` / `ViewRootImpl`，命中且还没重试过就自动 `executeOn(..., forceMain = true)` 切主线程重跑一次，用户看不到第一次失败；重试仍失败才返回，并在输出里写明「这是线程问题，不是权限 / 身份不足」。
- `sdk.toast` 改用 `appCtx`（Application Context 弹 Toast 本来就是推荐写法）。
- 排查过 `launch()`（startActivity）、`PendingIntent.send()`、`NotificationManager.notify`、`Vibrator.vibrate` 均不要求调用线程有 Looper，保持 IO 不动；其它后端（无障碍 / 通知 / Admin / Dhizuku / Shizuku / root）全工程无 UI 调用。

**边界**：兜底重试理论上会让「先写配置、后弹 Toast」这类复合动作重复一次；当前白名单里都是单一 UI 调用，没有副作用。若以后还有能力报同样的错，输出会带能力 id 提示，直接把它加进白名单即可。

顺带一提：用户截图状态栏时间是 `13:25:20` / `13:25:29` 这种带秒的格式 —— v22 的 `clock_seconds` 在这台 OriginOS 5 上确实生效了 😄

### v24：任意 Activity 跳转 + 直驱供电 + 锁屏 + 权限整合 + 创建用户

用户原话：「都做了跳转原生设置，为什么不再加上随便跳转 activity 呢，sdk 跳不到就用 shell 跳，shell 不行就用 root，还有可能无可启动 activity。」

**① 任意 Activity 跳转（自动升级链）**

`cap.backends = SDK_SHELL`（SDK → SHIZUKU → ROOT），正好就是 v12 那条自动升级链，一行不用改：

- `★ 启动任意 Activity`：填 `包名/类名`（支持 `pkg/.Cls` 简写），可带 action / data URI / `--user` / 字符串 extras
- **SDK 层** `intent.start_component` 用 `Intent().setClassName()`；Activity 不存在/未导出时 `startActivity` 抛异常 → `launch()` 返回 `ok=false` → Engine 自动升到 Shizuku
- **shell 层**跑 `am start -n`，但 `am start` 失败时**退出码仍可能是 0**，所以脚本用 `grep -qiE 'Error type 3|does not exist|Permission Denial|SecurityException|Unable to find|not exported|No Activity'` 判定，命中就 `exit 2`，Engine 才继续升到 root 
- **root 层**同一个脚本检测到 `id -u == 0`，会额外试 `cmd activity start-activity --user 0 -n`、`am start --user 0 -n`，并打印 `cmd package resolve-activity` 结果 —— 是「多试一档」而不是原地重跑
- **无可启动 Activity** 单独做成 `★ 探测组件是否可启动`：查包是否安装、Manifest 里有没有该类、resolve-activity 结果、全部 Activity 清单，并明确列出 5 种原因（类名错 / `exported=false` / 组件要权限 / 用户不对 / ROM 删了）。**`exported=false` 是 AMS 框架校验，root 也不一定绕得过** ，说明里写清楚了，不装万能
- 配套「列出应用全部 Activity」（中文清单，可直接复制组件名）、「查 Action 由谁响应」（解释 v23 那个 ACTION_SETTINGS 劫持）

**② 直驱供电**

查到的公开资料只有 GUI 路径：`设置>电池>电池健康与充电>直驱供电`、控制中心快捷图标、游戏侧边栏>游戏工具；条件是有线充电 + 电量>20%，单次充电生效、拔线自动关 。蓝河工具箱「强开直驱供电」说明里写「该功能代码来自可白」，**但键名没公开**，几轮检索也查不到。

所以延续 v22 处理显秒的规矩：**不编假键**。做了 `★ 打开电池/直驱供电设置页`（SDK→shell 显式组件→root→隐式 action 多级回退）、`★ 探测本机直驱供电相关键`（`settings list` 三表 + `getprop` + `dumpsys battery` + `dumpsys -l` 里过滤 `bypass|direct|drive|charge|supply`）、`写入本机直驱供电键`（自己填 ns/key/value，写前写后都回读）、`查看电池/充电状态`。把蓝河 APK 给我反编译，就能照着做进 v25。

> **【v31 更正】** 上面这段「不编假键、等 APK」的结论已在 v31 被实测推翻：用户自己在本机把两个键探出来并验证可写，见文首 v31 复盘。一键开关现已落地，探测/手填不再是前置步骤。

**③ 自动锁屏时间**

`Settings.System.screen_off_timeout`，中文下拉：15秒/30秒/1分/2分/5分/10分/30分/永不休眠（`2147483647`），写前写后都回读，附 `stay_on_while_plugged_in` 与恢复默认。原来 G4 里那条 `sys.screen_timeout` 是同一个键，只是要自己填毫秒；说明里互相指了路。该值持久化到 `/data/system/users/0/`，重启保留 。

**④ 权限整合控制台**

用户要的「拒绝、允许、忽略（空白信息）、查看授权状态」整合进**一条能力** `★ 权限控制台`：选应用 + 选权限 + 选动作。

- 允许 = `pm grant` + `cmd appops set <op> allow`
- 拒绝 = `pm revoke` + `appops deny`（会抛 `SecurityException`，不给权限就罢工的应用可能闪退）
- **忽略（空白信息）= `appops ignore`**，即 `MODE_IGNORED`：不抛异常、返回空数据（空联系人/空剪贴板/空位置），应用照常跑 —— 就是权限狗/爱玩机那第三个选项的本体 
- 交还默认 = `appops default`
- 查看授权状态 = `dumpsys package` 的 `granted=` 行 + `cmd appops get` 的 `mode=` 行，经 `outputTransform` 翻成中文清单（✓已允许 / ✗未授予 / 忽略 / 拒绝 / 默认），末尾保留原始输出

`cmd appops` 的 op 名由运行时权限自动映射（`ACCESS_FINE_LOCATION → FINE_LOCATION` 等），AOSP `AppOpsCommand` 会依次试 `strOpToOp`、整数、`strDebugOpToOp` ，所以给大写 debug 名可用；报 Unknown operation 时说明里让用户去终端试大写名或数字编号。另有「批量设置某应用全部运行时权限」。

**⑤ 创建用户 / 工作用户**

原来 G12 只有 `pm create-user` 纯 adb 那条，补上：`★ 打开系统设置创建用户（GUI）`（SDK `android.settings.USER_SETTINGS` → shell 显式组件 `users.UserSettings` / `Settings` 内部类 `UserSettingsActivity` / `VivoSubSettings` → root → 隐式 action，多级回退并打印每次失败）、`★ 创建工作资料（托管用户）`（`pm create-user --profileOf 0 --managed`，附创建前后用户列表）、`启动指定用户`、`把已装应用复制到某用户`（`pm install-existing --user`）、`列出某用户已装应用`。一台设备只能有一个工作资料，说明里写了。

**边界**：GUI 多用户入口常被国产 ROM 藏掉甚至整页删除；真没有就用 `pm create-user`。root 也绕不过 AMS 对 `exported` 的校验。直驱供电当时没有公开键（**v31 已由用户实测补齐两个键**）。这些都写在能力说明里，不装成功。

### v23：「原生设置」其实不原生 + 拨号暗码查询

用户直接把证据摆出来了，不用再猜：

- 幻·实验室点「原生设置」→ 执行成功弹窗写着 `Starting: Intent { cmp=com.android.settings/com.vivo.settings.VivoSubSettings }`，出来的是 **AOSP 原生设置首页**（网络和互联网 / 已连接的设备 / 应用 / 通知 / 电池 / 存储空间 / 提示音和振动 / 显示），子页「网络和互联网」里是「互联网 / SIM 卡 / 飞行模式 / 热点和网络共享 / 省流模式 / VPN / 专用 DNS」
- 我那个 `ACTION_SETTINGS` → 出来的是 **vivo OriginOS 定制设置**（大标题「设置」+ 搜索框 + Elsa&弹吉他账号卡片 + 飞行模式/WLAN/蓝牙/移动网络/更多连接 + 通知与状态栏/声音与振动/显示与亮度），WLAN 子页也是 vivo 自己的

**根因**：`ACTION_SETTINGS` 是隐式 Intent，厂商把默认响应者改成了自己的 `VivoSettings`。要 AOSP 原生必须 `am start -n` **显式组件**。幻·实验室那个组件名有点反直觉（包名 `com.android.settings`，类名却是 `com.vivo.settings.VivoSubSettings`），但确实能显示原生分类页，照抄即可。

**v23 改法**：

- 原 `settings.native_home` 老实改名「打开厂商设置首页（ACTION_SETTINGS）」，说明里写明在 OriginOS 5 落到 vivo 定制设置
- 新增 `★ 打开 AOSP 原生设置（幻·实验室同款）`：按 `VivoSubSettings → homepage.SettingsHomepageActivity → .Settings → 简写 .Settings` 逐级显式启动，**靠输出文本判定失败**（`am start` 在 Activity 不存在/未导出时退出码可能仍是 0，不能用 `&&`），命中即停并打印每次尝试
- 配套「自定义组件打开原生设置」「用显式组件跳 AOSP 原生子页」「探测本机原生设置组件」（列 `com.android.settings` 里所有 Settings/SubSettings/Vivo* Activity，并显示 `ACTION_SETTINGS` 被解析到谁）
- 分组改名「设置直达（含 AOSP 原生）」，旧的 `.Settings` 硬编码那条也改为走同一套回退

**拨号暗码查询**（顺手加的，用户图48 是爱玩机工具箱「应用暗码查寻：发现暗码 56 个」）：

- 原理：遍历所有包里注册 `android.provider.Telephony.SECRET_CODE` + `android_secret_code://<host>` 的 BroadcastReceiver，**host 就是暗码**；`dumpsys package r` 会打出 Receiver Resolver Table，shell(2000) 就能跑，不需要 root 
- 新增 `★ 扫描本机全部拨号暗码（中文清单）`：`dumpsys package r` → Kotlin 侧解析 `Host: "xxxx"` / 组件行 → 输出「暗码 → `*#*#<code>#*#*` → 应用中文名 → Receiver 类」，末尾保留原始 dumpsys 片段供核对。为这条给 `Capability` 加了可选 `outputTransform`，在 `ShellLikeBackend.execute` 层统一套用，**Shizuku 覆写 `runCommand` 的路径也能生效**
- 配套：原始 dumpsys 片段、内置常见/vivo 暗码速查（225 版本测试、2288 5G 开关、86583 视频彩铃、4244 高刷策略、0000、5656/5858 COTA、2828136/34834/46739、4636、06 —— 均抄自用户截图，标注未逐条验证）、打开拨号盘填入 `*#*#<code>#*#*`、直接发 `SECRET_CODE` 广播、MMI 形式 `*#<code>#`、查某个包注册了哪些暗码
- `ACTION_DIAL` 的 URI 里 `#` 是 fragment 分隔符，必须 `Uri.encode` 成 `%23`，否则拨号盘只收到前半段；两种暗码形式（SECRET_CODE 广播 vs MMI/USSD）明确分开，不混用

⚠️ 暗码可能直接改网络模式、刷新率或工程配置，能力里写明「不确定用途别拨，先看接收器类名」。

### v22：状态栏显秒 —— 不是 ROM 不行，是我把 AOSP 讲反了

用户给的证据：幻·实验室「时钟显秒」、蓝河/爱玩机「状态栏显示秒」在 **OriginOS 5（Android 15）** 上都能免 root 开；并明确指出「没有用修改系统设置，只是 adb」。我 v21 却在能力说明里写了「AOSP 原生 SystemUI 没有秒数开关，写了也多半不生效」，等于拿 AOSP 当挡箭牌。

**查证后的事实（这轮联网查的）：**

- AOSP `frameworks/base/packages/SystemUI/src/com/android/systemui/statusbar/policy/Clock.java` 从 Android 11 起就有 `public static final String CLOCK_SECONDS = "clock_seconds"`，`onTuningChanged()` 里 `TunerService.parseIntegerSwitch()` 决定 `mShowSeconds`，再 `updateShowSeconds()` 
- `TunerServiceImpl` 用 `ContentObserver` 监听 `Settings.Secure` 的该键，**值一变化就分发给 Clock，状态栏立即刷新** 
- 所以 `adb shell settings put secure clock_seconds 1` 直接生效，免 root、不需要「修改系统设置」开关（shell 自带写 Secure 表的能力）。爱玩机官方文档里那句「状态栏时间显秒 … shell」配的正是 `pm grant ... WRITE_SECURE_SETTINGS`，也就是给自己授权后直接写表，不是让用户去设置里翻开关 
- 厂商删掉的只是 **System UI Tuner（系统界面调节工具）的 UI 入口**。爱玩机/开发助手的「系统界面调节工具」按钮就是 `pm enable com.android.systemui/.tuner.TunerActivity` + `am start -n ...`；教程明确列出 **Vivo Origin OS 属于支持机型**，MIUI/华为/三星才被阉割 
- vivo 官方社区确认：OriginOS 5 起「时间」选项被从调谐器里删了，但用 **Shizuku + Sam Helper → 系统设置 → 系统界面调节 → 手动关闭再重新开启「时间显秒」** 依然能开 

**「手动关闭再重新开启」就是关键**：`ContentObserver` 只在**值发生变化**时触发。若 `clock_seconds` 之前已经是 1（别的工具写过、或上次开过），再 `put 1` 不会刷新。教程原话「如果之前写过这个 settings 值就先写 0 再写 1 让他刷新」 。

**v21 为什么不行（两个自伤）：**

1. 一次写 8 个不同键名，其中包含正确的 `secure clock_seconds`，但**直接写 1、没做 0→1 切换** → 值没变，`TunerService` 不分发 → 状态栏不动
2. 结尾 `am force-stop com.android.systemui`。教程防重启失效用的是 **`killall com.android.systemui`**；vivo 守护会立刻拉起 SystemUI，`force-stop` 可能丢掉刚写的状态，而且根本不需要重启 SystemUI —— Tuner 的 ContentObserver 本来就负责刷新 

**v22 改法：**

- 只写 `clock_seconds` 这一个键（`secure` + `system` 两张表，教程建议探测哪张有效就都写），**去掉其余 7 个臆造候选键**
- 开启默认做 `0 → sleep 1 → 1`，并回读前后值；另留一条「切换刷新显秒（先关后开）」对应 Sam Helper 那一步
- **彻底不再 `am force-stop`**；单独给一条「防重启失效：killall SystemUI」（标 MEDIUM，说明状态栏会消失 1~3 秒）
- 「探测」改成读 `secure/system/global` 三张表的 `clock_seconds` + 查 `TunerActivity` 是否在，并写明「三张全 null 只是没写过，不代表不支持」
- 删除恢复默认也只删这一个键，并说明删除本身就是一次值变化
- 顺手把那个被藏起来的入口做成能力：`pm enable + am start com.android.systemui/.tuner.TunerActivity`，注明 OriginOS 5 删了里面的「时间」项，所以直接写键
- 再加两条有 AOSP 依据的 Tuner 键：`Settings.Secure.icon_blacklist`（隐藏状态栏图标，对应图41/42 那个开关）和 `Settings.Global.sysui_demo_allowed`（Demo Mode）。**没有依据的私有键一律不编**

**边界**：如果 v22 在你这台 OriginOS 5 上仍不显秒，说明 vivo 真的改写/移除了 `Clock` 里的监听，那就不是猜键名能解决的了 —— 把幻·实验室和蓝河工具箱的安装包给我，我用 jadx 反编译看它到底写了哪个键、有没有发 vivo 私有广播，再照着做进 v23。用户已经主动提出给包，这是最可靠的路径。

**顺带澄清权限**：用户说「只是 adb」是对的。`settings put secure` 走 Shizuku(shell 2000) 就能写，不需要应用侧 `WRITE_SETTINGS`，也不需要 `WRITE_SECURE_SETTINGS` 的 `pm grant`（那是爱玩机给自己应用进程用的另一条路）。我 v21 的显秒能力本来就在 SHELL 后端，方向没错，错的是命令细节。

### v21：补功能 + 把「手填」改成「选出来」

用户实测 v20 的预测返回终于稳定，于是继续点功能。这轮六块：

**① 重启不该要 root（我标错了）**
`reboot` 在 Android 上走的是 `setprop sys.powerctl <reason>`，AOSP `property_contexts` 里 shell(2000) 就有 `set_prop` 权限，Shizuku 直接能跑，不需要 `su`。原来三条全标 `ROOT_ONLY` 是我拍脑袋。现在改成 `SHELL`（Shizuku / root 都能跑），并补齐用户点名的六种：`reboot`、`reboot fastboot`（userspace fastboot）、`reboot recovery`、`reboot bootloader`、`reboot edl`（高通 9008）、`reboot -p` 关机；另外送 `sideload`、`download`（三星 Odin）和一条「探测重启通道」（看 UID、reboot 二进制、sys.powerctl）。每条都带 `setprop sys.powerctl` 回退，并注明「成功即重启、进程不会返回、输出为空/超时属正常」。

**② 设备名称**
`settings put global device_name`（公开常量 `Settings.Global.DEVICE_NAME`），同时尽量同步 `secure:bluetooth_name` 与 `system:device_name` 并回读；另有用公开 API 免权限读取、只改蓝牙名两条。写 global/secure 表需要 `WRITE_SECURE_SETTINGS`，shell 自带。诚实注明部分 ROM 读 `ro.product.model` 或私有键，回读没变就是 ROM 不认。

**③ 状态栏显示秒数**
❌ **本段结论是错的，v22 已推翻**：当时写「AOSP 原生 SystemUI 没有这个开关，各家国产 ROM 私有键名还不一样」，于是列了 8 个候选键一把梭 + `am force-stop com.android.systemui`。事实是 AOSP 从 Android 11 起就有 `clock_seconds`（见 v22 复盘）。保留原文以记录错误。

**④ 跳转安卓原生设置**
新增 `SettingsActions`：`Settings.ACTION_*` 常量名用反射取值，45 个页面配中文标签做成只读下拉，一键直达（首页、Wi-Fi、蓝牙、应用、通知、显示、关于手机、开发者选项……）。自动给「需要包名」的页带上 `package:` data 或 `EXTRA_APP_PACKAGE`。另有「探测本机可用的设置页」列出所有真实 action 字符串并标出本机 SDK 反射不到的隐藏常量、用 `am start -a` 强制跳的 shell 备用、以及 `settings list global/secure/system` 全表读取。

**⑤ 应用权限管理不再靠猜**
- `ParamSpec` 新增 `picker`：`PKG_P` 全表挂 `"app"`、`PERM_P` 挂 `"perm"`。于是**所有 100 多条要填包名的能力**都多一个「📱 选择已安装应用」按钮（异步读列表、带搜索、显示应用名/包名/系统应用标记）
- 「🔐 选择权限」弹窗用 `PackageManager.getPackageInfo(GET_PERMISSIONS)` 读出目标应用**声明的全部权限**，逐条标注 ✓已授予/✗未授予、运行时/签名级/特殊授权(AppOps)/安装时自动，并附常见运行时权限里该应用未声明的对照项（标黄提醒 grant 会失败）。清单有 60+ 条常见权限的中文名
- 新增 `sdk.perm_inspect` 能力「查看这个应用有哪些权限（中文清单）」，纯 SDK 无需任何权限；应用管理页点开某个 app 也置顶了这个按钮，还加了能力搜索框
- `pm grant/revoke` 本身就带权限选择器，选完直接执行，不用再背 `android.permission.CAMERA`

**⑥ root 分区镜像（刷写 / 读取 / 备份字库）**
新增第 24 组，全部 root：列出 `/dev/block/by-name` 全部软链与大小、查单分区大小、`dd` 读取分区到镜像、`dd` 刷写镜像到分区（**刷写前自动把原分区备份成 `<part>-before-flash.img`**）、老式 `flash_image`、校验 `SHA256SUMS`、`lpdump` 动态分区、以及**一键备份字库**——按 `modemst|fsg|efs|nvram|nvdata|protect|proinfo|persist|frp|modem|...` 正则探测全部基带/校准分区，逐个 `dd` 到 `/sdcard/Download/HyperToolbox/ziku-<时间戳>/`，生成 `SHA256SUMS.txt` 并 `tar.gz` 打包；配套「恢复字库备份」。分区名走白名单过滤防注入；`dd` 类能力带 `timeout` 参数（默认 600 秒，上限 3600），不会被 20 秒默认超时腰斩。

⚠️ 诚实边界：字库 = EFS / modemst / NVRAM 一类含 **IMEI、基带校准、网络锁、密钥材料** 的分区，备份绝对别外传，恢复必须同一台同固件版本，跨机型/跨大版本写回去可能无服务甚至变砖；刷写分区前确认分区名与镜像匹配，动态分区设备上 `boot`/`vendor_boot`/`vbmeta` 尤其危险。这些能力全标 DANGER 并二次确认。

### v20：为什么「重装的第一次能触发、之后再也不行」—— 我一直在跟系统抢动画权

用户给了决定性证据：Shizuku **每次**都能触发预测动画；本应用**只有重装后第一次**能触发，之后无论「进子页面返回」还是「退桌面再进」（进程没死）都不行，**清数据没用，重装又只第一次行**。

先纠正一个我从 v17 就搞错的前提：**用户要的一直是系统原生动画**（页面缩小、露出后面的东西，图 35/37 里 Shizuku「应用管理 → 主界面」那种 cross-activity 预览），不是我在单 Activity 里自绘的 `graphicsLayer` 缩放。Shizuku 是多 Activity，系统自己画；我为了拿到逐帧进度，非得注册能接收事件的回调。

而**只要应用注册了 `OnBackAnimationCallback`（或 `PredictiveBackHandler`，它内部就是注册这个），系统就把动画权交给应用、不再自己绘制预览**；窗口侧的这个状态注销后不一定会恢复。于是：

- 重装后第一次：还没进过子页面 → 没注册过回调 → 系统动画正常（图 38 那种首页缩小）
- 一旦进过子页面 → 注册过动画回调 → 系统窗口被标记为「app 自己画」 → 连回首页后也不再显示系统动画
- 退桌面再进、清数据：状态在**系统窗口 / 系统进程**，两边都改不到 → 没用
- 重装 = 新窗口 / 新 task → 回到「没注册过」→ 又能触发一次

v19 那个「Activity 重建丢引用」只是叠加伤害，不是主因；所以修完引用也只解决了返回行为，没解决动画。

**改法：不抢了，全交给系统。**

- 拆成双 Activity：`MainActivity` 只放首页，`SubActivity` 承载能力库 / 应用 / 终端 / 激活 / VPN。首页点入口 → `startActivity(SubActivity)`；子页面 `finish()` → 系统 **cross-activity 预测动画**，后面露出的是真的 MainActivity（和 Shizuku 一模一样），松手回首页
- **全工程删掉**：平台 `OnBackAnimationCallback`、`OnBackInvokedDispatcher` 注册、AndroidX `OnBackPressedCallback` 的四方法覆写、`PredictiveBackHandler`、`graphicsLayer` 自绘缩放、`SideEffect` 动态翻 `isEnabled`。首页和子页都**不消费返回**，也就没有任何状态可丢
- 首页侧滑 → 系统 back-to-home 预览 → 退出应用；子页侧滑 → 系统跨页预览 → 回首页。行为与动画都由系统保证，跟装了多久、切没切主题、清没清数据无关
- `NavBus` 只由 `SubActivity` 收集（能力库「打开本地 VPN 防火墙页 ⭐」等内部跳页）；`MainActivity` 不收集，避免同一次事件被两个 Activity 处理
- `BackGesture` 退化为纯诊断数据。首页「预测式返回」卡片现在显示架构与「自定义动画回调：○ 无（正确）」，并写明**逐帧计数恒为 0 是正常的**——事件由系统内部处理，不发给应用
- 底部导航两个 Activity 共用一份 `MainNav`，选中态与视觉一致；子页 TopAppBar 多了「←」返回箭头

一点代价，如实说：子页面 Activity 内部用 Compose 切 5 个 tab，**这些 tab 之间互切没有转场动画**（只有「首页 ↔ 子页」这一层有系统动画）。要连 tab 切换都有 cross-activity 预览，得把每个 tab 再拆成独立 Activity——目前没做，因为用户抱怨的是返回链路。另外双 Activity 会各自创建一次 Compose 树，但状态全在单例（`StatusCenter` / `BackendPolicy` / `ThemePrefs` / `QuickCmdStore`），不会丢配置。

### v19：为什么「前两次能用、之后就没了」—— 别把回调引用放在会被清掉的地方

用户实测：v18 覆盖安装后**头两次侧滑有预测动画，之后完全没有**，清数据也没用，而且返回**直接退桌面而不是回主界面**。这台机器别的 app（Shizuku）预测正常，所以不是 ROM 不派发事件。

翻代码钉死的自伤链路：

1. `BackGesture` 单例里存了 `@Volatile var callback: OnBackPressedCallback?`，`MainActivity.onDestroy` 会把它置 null
2. `HyperRoot` 的 `SideEffect` 每次重组都调 `setIntercepting(page != HOME)`，里面 `callback?.isEnabled = v` —— 靠**反复翻 isEnabled** 来切换接管
3. 而 `OnBackPressedDispatcher` 在 `hasEnabledCallbacks` 变化时会重新配置系统侧那个 `OnBackInvokedCallback`；反复 false↔true 容易让 ROM 把它降级成非动画版，甚至没重新 enable
4. 更致命的是：**用户刚玩过动态取色 / 深浅色切换**，`uiMode` 配置变更会让 Activity 重建。旧实例 `onDestroy` 与新实例 `onCreate` 一交错，单例引用被旧实例清成 null，之后 `setIntercepting` 的 `callback?.isEnabled = true` 全是空操作 → callback 恒 disabled → **返回不被消费直接退桌面，逐帧事件也收不到**。头两次能用，是因为初始实例还活着

这跟 SharedPreferences 无关，所以「清数据」当然没用。

**改法（彻底去掉动态 isEnabled）：**

- **API 34+（用户这台就是 35）**：`HyperRoot` 用 `DisposableEffect(page)` 直接向平台 `onBackInvokedDispatcher` 注册 `OnBackAnimationCallback`。子页面注册 → `onBackStarted/Progressed/Cancelled/Invoked` 逐帧必到、返回回主界面；**首页不注册** → 系统自己显示 back-to-home 预览并退出应用。`key` 是 page，切主题/重组都不会重复注册
- **API < 34**：`MainActivity` 里留一个**恒 enabled** 的 AndroidX 回退回调，是不是子页面在 `handleOnBackPressed` 里读 `BackGesture.intercepting` 判断。两边不共存，避免「同时注册原生 + AndroidX 回调互相抢优先级」这个官方明确警告过的坑
- `BackGesture` **不再持有任何回调对象**，只存状态与计数；`onDestroy` 那段清理整个删掉
- 首页诊断卡新增「**回调：✓ 已注册 / ○ 未注册 · 模式**」，并改成按当前页面给判断：首页显示「本就该交还系统」；子页面却未注册会**红字报警**（那就是退桌面的原因）；已注册但 `progressed=0` 才是 ROM 不派发事件。不用再靠猜

行为约定不变：子页面返回 → 回主界面；主界面返回 → 退出应用（首页不注册回调，所以系统自己的 back-to-home 预览也回来了，比 v18 更贴近 M3）。键盘弹出时系统仍优先收 IME。

逐帧动画依旧要 Android 13+ 且手势导航；三键导航 / ROM 不派发 `onBackProgressed` 时没跟手动画，但返回行为不受影响。

### v18：预测动画为什么不跟手 —— 换注册层 + 加诊断

v17 的现象很典型：**返回能回主界面，但从左 / 从右侧滑都没有缩放动画**。用户机器上别的 app（Shizuku）预测正常，所以不是系统开关没开。

`activity-compose` 的 `PredictiveBackHandler` 提交分支（`onBack` 的 flow 正常结束）能到，但 `handleOnBackStarted` / `handleOnBackProgressed` 没派发下来，于是 `Animatable` 永远是 0。官方文档给的稳妥路径是：在 `OnBackPressedCallback` 上直接覆写那四个方法，或用平台 `OnBackAnimationCallback`（API 34+），并且**不要同时注册原生回调和 AndroidX 回调**，否则两者优先级不同、只有一个生效或同一次返回被处理两遍。

改法：

- **MainActivity 在 `setContent` 之前注册全 app 唯一一个 `OnBackPressedCallback`**，覆写 `handleOnBackStarted` / `handleOnBackProgressed` / `handleOnBackCancelled` / `handleOnBackPressed`；**彻底删掉 HyperRoot 里的 `PredictiveBackHandler`**（已确认全工程只有那一个返回注册点，不会互相抢优先级）
- 事件写进 `BackGesture`：`progress` 是 `mutableFloatStateOf`，`graphicsLayer {}` 延迟读取，变化只 invalidate layer 不重组页面树；进度**带符号**，左边缘为正、右边缘为负，缩放侧移跟着你从哪边滑往哪边让
- 取消用 `ValueAnimator` + `DecelerateInterpolator` 220ms 归零，不再瞬间跳回；提交则 `NavBus.go("HOME")` 回主界面
- `SideEffect { BackGesture.setIntercepting(page != HOME) }` **同步**切换 `isEnabled`：子页面接管返回、首页交还系统（这样首页仍能看到系统自己的 back-to-home 预览）。用协程会有一帧延迟，手势刚开始那一刻可能还没接管
- Manifest 在 `<activity>` 上也补了一份 `android:enableOnBackInvokedCallback="true"`（per-activity 值优先于 `<application>`，部分 ROM 只认这一层）
- **首页「预测式返回诊断」卡片**：实时显示 API 版本、started / progressed / cancelled / invoked 四个计数、最后进度、滑动边缘、当前是否接管返回，外加一句判断——`progressed` 一直为 0 就是 ROM 没派发逐帧事件（返回仍会回主界面），>0 但没动画则是 UI 层问题。带「清零」按钮

诚实边界：逐帧进度依旧需要 Android 13+ 且**手势导航**；三键导航或 ROM 不派发 `onBackProgressed` 时没有跟手动画，但返回回主界面/退出应用的行为不受影响。诊断卡片就是用来把这两种情况分开的，不用再靠猜。

### v17：返回回主界面 + 预测式返回手势

之前所有页面都是 `when (page)` 切 Composable，`page` 只是 Activity 内部状态。系统返回键 / 侧滑手势压根不知道有「上一页」，直接 `finish()` → 退桌面。VPN 页没有底部导航项、又是从首页按钮进的，所以最先被撞见。

改法：

- `HyperRoot` 加 `PredictiveBackHandler(enabled = page != Page.HOME)`：手势逐帧给 `BackEventCompat`，把进度存进 `Animatable`；flow 正常结束（松手提交、或 Android 13 以下普通返回）就把 `page` 复位到 `HOME`；中途松手被取消则 `scope.launch` 一个 `spring()` 弹簧回弹
- **进度是「有符号」的**：左边缘手势为正、右边缘为负，于是 `translationX = signed * 28.dp` 会跟着你从哪边滑往哪边让，不是死板地永远右移
- 视觉按 M3 那套：`scale 1 → 0.92`、`translationX`、`alpha 1 → 0.95`、`shadowElevation`，全部写在 `graphicsLayer {}` 里读 `Animatable.value`（延迟读取，只重绘不重组，拖动时不掉帧）
- **主界面常驻底层**：拖动缩小后露出来的是真的首页（连滚动位置都还在），不是一块黑底。上层子页面用 `background(surface)` 保证不透明，避免两层文字叠在一起
- 底部导航切 tab、VPN 页「← 返回首页」按钮也统一归零动画状态
- Manifest 显式写 `android:enableOnBackInvokedCallback="true"`（targetSdk 35 默认已开，写出来避免 ROM 差异）；`VpnScreen` 那种页面内按钮不受影响
- 顺手修了另一个隐患：能力库「打开本地 VPN 防火墙页 ⭐」原来用 `startActivity(Intent(MainActivity).putExtra("open_page","VPN"))`，会在 task 上再压一个 Activity，按返回先回旧的能力库页、再按才退桌面。现在改走 `NavBus` 让 `HyperRoot` 直接切页，全 app 只有一个 Activity

行为约定：在任意子页面按返回 → 回主界面；**在主界面再按返回才退出应用**（系统默认）。这跟 Material 3 底部导航「返回回到起始目的地」的推荐一致。键盘弹出时系统仍优先让 IME 收起，不会误触发切页。

版本边界：逐帧进度事件需要 **Android 13+ 且使用手势导航**；三键导航 / 更老版本没有中间进度，但 `PredictiveBackHandler` 的 flow 会立刻结束，返回照样回主界面，只是没有跟手动画。个别 ROM 不派发 `onBackProgressed` 时同理，功能不丢、动画降级。

### v16：Material You 动态取色

之前 `HyperTheme` 是写死的 `lightColorScheme` / `darkColorScheme`（primary 一个固定蓝 0xFF3B5BDB），只用 `LocalConfiguration.uiMode` 判断深色——深色跟随系统做对了，但配色完全没接上 Material 3 的动态取色。

改法：

- `ThemePrefs` 存两份设置：`dynamicColor`（默认 **开**）、`darkMode`（默认 **跟随系统**），都是 `StateFlow` + SharedPreferences，首页点开关立即重组 `HyperTheme`，跨重启保留
- `HyperTheme` 在 Android 12(API 31)+ 且开启动态取色时用 `dynamicLightColorScheme(context)` / `dynamicDarkColorScheme(context)`，从系统壁纸 / 主题色生成 primary、secondary、tertiary、surface 等整套配色；取色资源不全的 ROM 用 `runCatching` 回落到原本那套蓝色，不会崩
- 首页新增「外观」卡片：动态取色开关（低于 Android 12 会置灰并写明不支持）、深色模式三态（跟随系统 / 浅色 / 深色，选中项高亮）、以及 **主色 / 次色 / 强调 / 表面 四个实时色块预览**，改系统主题色后能一眼看出有没有生效
- 深色默认仍是「跟随系统」，原来的自动切深色行为一点没动；手动选项只是覆盖它
- 语义色（成功绿、危险红、超时橙）仍是硬编码，不跟着取色变——这类状态色本来就该保持稳定，避免不同壁纸下认不出来

一点边界：动态取色读的是**系统的 Monet 调色板**，不是应用自己解析壁纸；部分国产 ROM 早期 Android 12/13 实现不完整会回落到默认蓝。想验证就换一张系统壁纸或改一下系统主题色，看首页四个色块变不变。

### v15：快捷命令交互 —— 别把删除按钮摆在外面

v14 把 ✎ / ✕ 直接挂在每条命令后面，误碰一下条目就没了，确实反人类。而且用户截图里那个像回形针的符号（字体把 ✎ 渲染成了那样）被理解成「每条后面用剪头移动」——其实 v14 压根没渲染移动按钮，`move()` 只写在 Store 里没接 UI。

改法：

- **默认只读态**：列表只做一件事，点命令填进输入框。右上角一个「编辑」按钮，点了才切换成编辑态；再点「完成」退出
- **编辑态**才出现：左侧 **☰ 拖拽手柄**、✎ 改名/改命令、✕ 删除，以及 `+ 添加` / `恢复默认` / `全清`
- **删除二次确认**：点 ✕ 弹对话框，把显示名称和完整命令都列出来，确认才 `remove()`；「清空全部」本来就有确认
- **拖拽排序**：按住左侧 ☰ 上下拖，跨过一行的整数倍就调 `QuickCmdStore.moveBy(id, steps)` 实时换位。用 `key(q.id)` 包住每一行，换位后 Composable 实例保留、`pointerInput` 不重启，所以拖动手势不会断。拖动中的手柄会高亮
- **顺手修排版**：命令文字改成左对齐、单行超长省略（v14 截图里 `getprop ro.build...` 被 TextButton 居中折成两行很难看）；行高固定 52.dp，拖拽换算才有稳定基准

教训记一句：编辑类操作默认应该是「看」而不是「改」，破坏性动作要藏在第二层并加确认。

### v14：本地 VPN 防火墙 + 快捷命令自定义

**① 本地 VPN（`VpnService`，免 root / 免 Shizuku，一次系统确认）**

从首页「◈ 本地 VPN 防火墙」或能力库第 21 组进入。两种模式：

- **域名黑名单（DNS 过滤）**：只把 `10.10.0.1:53` 路由进 tun。命中黑名单 → 伪造 `NXDOMAIN` 回写；未命中 → `protect()` 一个 `DatagramSocket` 转发到上游 DNS（默认 223.5.5.5）再包回 tun。**真实 TCP/UDP 流量不进 tun，不占带宽**。黑名单每行一个域名、`#` 注释、写 `example.com` 连子域一起拦，内置一份广告/统计域名预设，可自由编辑
- **按应用黑洞**：`addAllowedApplication(pkg)` 把指定应用圈进 tun，IPv4+IPv6 全量路由，**不转发任何包** → WiFi + 蜂窝一起彻底断。留空会拒绝启动，避免误把整机流量全部导进 tun 丢掉

配套：启动/停止、运行中状态、累计拦截数、最近 120 条日志（可选中复制）、上游 DNS 配置、系统 VPN 设置直达。能力库第 21 组另有 14 条（状态、日志、黑名单增删查、预设、`private_dns_mode` 查/关/恢复、`dumpsys` 探测）。

诚实边界（页面里也写了）：会**占掉设备唯一的 VPN 槽**，与真实 VPN / AdGuard 二选一；系统「私人 DNS」设成 DoT/DoH 会绕过 tun，需设为自动/关（能力库给了 `settings put global private_dns_mode off`）；**硬编码 IP 直连、不走域名解析的请求不受域名黑名单影响**，这类要用黑洞模式兜底；不做完整 tun2socks，也不按端口/URL 路径过滤。与 v13 的 chain3 正好互补：chain3 不占 VPN 槽但重启失效，这个配置持久化但占槽。

**② 终端快捷命令改成可自定义**

原来那 6 条是写死在 `TerminalScreen.kt` 里的常量。现在存进 SharedPreferences（`QuickCmdStore`），跨重启保留：

- 点命令填进输入框；`✎` 编辑（显示名称 + 多行命令分开）、`✕` 删除
- `+ 添加` 会把输入框里当前那条命令带进来当起点，方便直接存常用长命令
- `恢复默认` 找回初始 6 条、`全清` 有二次确认
- 每条**显示名称与实际命令分离**，长命令可以给个短名字，不再一屏塞满

顺手修了个小 bug：能力库里「打开 VPN 设置」用的 `intent.vpn` / `intent.vpn_ui` 在 `SdkBackend` 里少一个分发分支，现在都补上了。

### v13：按应用断网 —— 我上轮把路径说窄了

上一轮我写「shell UID 2000 没有 CAP_NET_ADMIN，彻底断网必须 root 或 VPN」。这是把 **iptables 手插规则**当成了唯一路径。用户用 ShizuWall 实测打脸：勾选系统升级 `com.bbk.updater`，前台打开直接弹「未连接网络」，全程只有 Shizuku、没有 root、没有 VPN。

**真机制：Android 15 新增的 `cmd connectivity` chain 3**

```sh
cmd connectivity set-chain3-enabled true                       # 开总链
cmd connectivity set-package-networking-enabled false <包名>   # 断
cmd connectivity set-package-networking-enabled true  <包名>   # 放
cmd connectivity set-chain3-enabled false                      # 关总链
```

应用并不是自己跑 iptables，而是 shell(2000) 通过 binder 调 `ConnectivityService` → netd，由 **netd 把该包的 deny bit 写进 `FIREWALL_CHAIN_OEM_DENY_3` 对应的内核 eBPF owner map**。写 map 的是有特权的 netd，所以不需要 `CAP_NET_ADMIN`；规则落在内核里，Shizuku 停掉依然生效，没有常驻隧道、不占 VPN 槽位。ShizuWall / NetControl / App Manager 用的都是这四条。

边界（都写进能力说明里）：**Android 15+ 才有**（14 上全部失败）；**重启会被系统清空**，需重新执行；粒度是整包开/关，不分 WiFi/蜂窝、不分端口域名；共享 UID 的应用连坐；部分 ROM 砍了 chain3 子命令，先跑「探测本 ROM 是否支持 chain3」。

**新增第 20 组「按应用断网 · 防火墙」27 条**

- **chain3（12 条）**：开/关总链、单包断/放、**一键开链+断包**、批量（逗号分隔 / 工作资料 `150:包名`）、全部三方应用断/放、**白名单模式**、help 探测、`dumpsys` 状态回读。参数经过 `q()` 单引号转义 + `grep -E '^[A-Za-z0-9_.:]+'` 白名单过滤，不会命令注入
- **UID / netpolicy（11 条）**：`cmd package list packages -U`、按包名查 UID、后台拒网/放行黑白名单增删查、app-idle 临时白名单、restrict-background 总开关查询、metered-network、`dumpsys netpolicy`、start-watching。每条都标了「⚠ 不是彻底断网：只管后台 + 计费网络，前台和不计费 WiFi 仍可上网」
- **root 兜底（4 条）**：按 UID 往 `fw_INPUT/fw_OUTPUT/fw_FORWARD` 插 IPv4+IPv6 DROP（先 -D 再 -I，幂等不堆重复规则）、恢复、查看三条框架链与四个子链、清空本工具插入的 UID DROP 规则（危险）

配合 v12 的自动升级链：chain3 那条失败会如实报错并继续尝试更高级身份；root 专属的 iptables 能力只在 ROOT 层登记，不会被 Shizuku 误跑。

**两条误操作退路**：「关闭防火墙总链」= 立刻恢复所有 chain3 规则；「恢复全部用户应用联网」= 逐包放行。白名单模式标了 DANGER 并二次确认。

### v12：失败自动升级 + 首页强制后端

起因是「三个动画速度」那条能力报 `SecurityException: Permission denial, must have one of: [android.permission.WRITE_SECURE_SETTINGS]`。三个动画缩放键都在 **Settings.Global** 表，写 Global / Secure 需要 `WRITE_SECURE_SETTINGS`，而「修改系统设置」开关给的 `WRITE_SETTINGS` **只管 System 表**。链里明明还有 Shizuku（`settings put global ...` 天生够格），但旧执行器「取第一个可用后端，失败直接返回」，撞上 SETTINGS 就停了。

**① 自动升级链（默认）**

`Engine.run()` 不再只跑一个后端：按能力声明的低权限→高权限顺序**逐个尝试**，任一级失败（权限不足 / 抛异常 / 退出码非 0 / 主动报 ✗）就升级到下一级，直到成功或全部试完。

- 结果里附完整「**后端尝试记录**」：第几级、成功还是失败、失败输出前 6 行
- 升级成功时标题显示「✓ 自动升级后由 XXX 执行成功」，输出里带 `SETTINGS ✗ → SHIZUKU ✓` 这样的链，以及每个失败级的原始输出，不藏错
- 全失败时把每一级的完整输出拼在一起返回，不再只留最后一个
- 首页「可执行 N 条」按当前策略重算，强制模式下显示的是「该后端能执行 N 条」

**② 首页「执行后端策略」卡片**

点「更改后端策略」弹列表：**自动选择（推荐）** / 强制 SDK / SETTINGS / 无障碍 / 通知使用权 / 设备管理员 / Dhizuku / Shizuku / Root。

- 强制模式**只走选中那一层**，不降级也不升级；该层未激活、或这条能力没有它需要的执行素材（shell 命令模板 / settings key / 对应 sdkAction），直接给出具体原因，不假装成功
- 身份梯子上会给被强制的那一级打「★ 强制」标记
- 选择写进 SharedPreferences，**跨重启保留**；卡片上有「恢复自动（推荐）」一键回退
- 终端页保留自己的 Shizuku / Root 按钮，属于「本页临时指定」，不受全局策略覆盖；页面上会显示当前全局策略，免得两个控件打架

**③ 顺手修的三件小事**

- `SettingsBackend` 加**按命名空间预检**：System 表查 `canWrite()`，Secure / Global 查 `WRITE_SECURE_SETTINGS`；缺权限时直接返回 ✗ 说明（不再抛一屏 Parcel 堆栈），引擎随即升级到 Shizuku
- 激活引导「修改系统设置」卡片加 **「一键授权 WRITE_SECURE_SETTINGS（走 Shizuku）」** 按钮，本机执行 `pm grant <本包> android.permission.WRITE_SECURE_SETTINGS`，不用电脑；授权跨重启保留，卸载重装后需再来一次
- 能力库结果标签不再一律写「命令退出码非 0 / 执行失败」——SDK 抛异常时根本没有退出码，现在改成「执行失败（见原始输出，不一定与权限有关）」，并单独标出「自动升级后成功」

### v11：v10 判错了，不是超时，是命令被自己杀掉

**先认账**：v10 我把「有权限却失败」归因为「启动脚本 20 秒不退出 → 超时」。用户实测「选 10 分钟也瞬间出结果、连 `id` 都跑不了、别的工具（蓝河 / 黑阈 / 爱玩机）终端都正常」——超时假说完全站不住。

**真根因（反编译 `dev.rikka.shizuku:api:13.1.5` 的 classes.jar，`javap -p -c` 确认）**：

`ShizukuRemoteProcess extends java.lang.Process`，但这个类是用**旧版 android.jar** 编译的，它覆写的是老 Android 基类方法：

```
getInputStream() / getErrorStream()   ✓ 覆写
waitFor()                             ✓ 覆写（走 AIDL）
waitForTimeout(long, TimeUnit)        ✓ 覆写（走 IRemoteProcess AIDL）
alive() / destroy()                   ✓ 覆写
waitFor(long, TimeUnit)               ✗ 没有
isAlive()                             ✗ 没有
destroyForcibly()                     ✗ 没有
```

而 Android 15 的 `java.lang.Process` 是 Java 8 新版（`waitFor(long,unit)` / `isAlive()` / `destroyForcibly()`）。我 v10 里调的正好**全是基类默认实现**，它们依赖 `exitValue()` 抛 `IllegalThreadStateException`；但 `ShizukuRemoteProcess.exitValue()` 是直接 binder 调远端，进程没结束时抛的不是这个异常 → 异常冒出来 → `runCatching{}.getOrDefault(false)` 把它吞成「超时」→ 立刻 `destroyForcibly()`（基类默认转调 `destroy()`）→ **刚拉起的 `sh -c id` 被杀、stdout/stderr 还没读就被关** → 空输出 + 瞬间返回 + 假「超时」标签。

换句话说：**命令确实启动了，但在几毫秒内被我亲手杀了。** 蓝河 / 黑阈 / 爱玩机用的是 `waitFor()` 无参、`waitForTimeout()` 或直接调 `IShizukuService.newProcess()` 拿 AIDL，所以没问题。

**修法**：

- `ShizukuBackend` 覆写 `runCommand()`，走 `ShizukuHolder.exec()`：全程只用 `ShizukuRemoteProcess` 自己的 `inputStream` / `errorStream` / `waitForTimeout(long,TimeUnit)` / `waitFor()` / `destroy()` / `exitValue()`，**完全不碰 `java.lang.Process` 的新版默认方法**
- `waitForTimeout` 反射失败时兜底「无参 `waitFor()` 放独立线程 + `CountDownLatch` 看门狗」，双保险
- `ShellProcess`（root 路径）也改成同一套「无参 waitFor + latch + destroy()」，不再用 `waitFor(long,unit)`
- **异常一律不再吞**：输出里附完整「Shizuku 诊断」段（UID、server version、权限、newProcess 是否成功、流是否拿到、waitForTimeout 返回值、exitValue、每一步异常全文）
- 终端页加「🩺 Shizuku 自检（跑 id，附完整诊断）」一键按钮
- 命令依旧**原样交给 `sh -c`，不拼接 `adb shell` 前缀**（无线调试本机启动不需要，加了反而失败）

判断技巧更正：v10 那句「`exit=-1` 就是超时」是错的——那其实是异常被吞后的假超时。v11 里 `exitCode` 为 `null` 且诊断段有异常，才是真出错。

### v10：命令没有套 `adb shell`（⚠ 本节「超时」结论已被 v11 推翻，保留作排查记录）

**先回答「是不是加了 adb shell」：没有，而且不该加。**

`ShizukuHolder.newProcess()` 反射调的是 `Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null)`——命令**原样**交给 Shizuku 服务端，服务端本身已经跑在 shell(2000) 身份下。无线调试本机启动时再拼 `adb shell` 反而会失败：设备上通常没有可直接调用的 adb 二进制，adb 还会去连 5555 绕一圈。终端页现在把这行说明直接写在界面上了。

**那为什么绿灯还报错？** 看原始输出里的 `exit=-1`：这是 `ShellProcess.collect()` 里 **`waitFor(20, SECONDS)` 超时**的标记，不是 shell 的真实退出码。流程是：进程启动成功 → 20 秒没退出 → `destroyForcibly()` → `code=-1` → `ShellLikeBackend` 判 `ok=false` → UI 一律显示「✗ 失败 / 身份不足」。像 `sh .../up.sh` 这种启动脚本，把服务拉起来后继续挂着（或派生后台进程继承了 stdout 管道），本来就不会自己退出——**Shizuku 很可能已经被它起起来了**，界面却在说权限不够。

改了这些：

- `ShellProcess` 返回结构化 `Outcome(code, output, timedOut, stillAlive)`，超时单独标记、保留超时前收到的全部输出、超时后多给 400ms 收尾
- `ShellLikeBackend.runCommand()` 区分四种结局：**✓ 退出码 0** / **✗ 退出码非 0（命令自己报错）** / **⏱ 超时（可能已生效，明确写「不是权限问题」）** / **↗ 后台已启动**。能力库的结果标签同步改掉，不再一律「身份不足」
- 终端页新增 **超时档位**（5 秒 / 20 秒 / 1 分钟 / 3 分钟 / 10 分钟，点一下循环）和 **「后台执行」开关**：勾上后只提交命令、排空管道、立刻返回，不等退出，专治 up.sh / start.sh / 常驻服务
- `Engine.raw()` 不再伪造一个 `Capability` 绕一圈，直接把 timeout / detach 传给后端

一个判断小技巧：以后看到 `exit=-1` 就是超时，去 Shizuku 状态页核对实际效果；看到 `exit=1/127` 之类才是命令真报错（127 一般是命令不存在）。

### v9：终端输出与刷新按钮

**① 终端「执行完输出在哪看」** —— 不是没执行，是**看不到**：整个页面 `Column` 没加 `verticalScroll`，输出区又排在 6 个「快捷命令」按钮之后，内容总高超过一屏 → 输出被挤出屏幕外且滚不动。截图正好停在最后一条快捷命令、下面被导航栏切掉。

现在：

- 整页加 `verticalScroll(pageScroll)`，输出卡片里再套一个独立的 `outScroll`（固定 240 dp 高，长输出自己滚，不跟页面抢）
- **输出卡片紧跟「执行」按钮**，点完立刻在视野里，不用往下翻
- 执行时先把输出置为「执行中…（超时上限 20 秒）」并转圈；结束后标题栏显示 `✓ 完成于 HH:mm:ss` / `✗ 失败 / 身份不足`，保留「复制全部输出」和长按局部选择
- 多加「清空输出」，底部留 24 dp 白，最后一条快捷命令不再被底部栏压住

**② 首页刷新按钮是空蓝块** —— 那行 `Row` 里长标题「身份梯子（越往下能力越强，风险越高）」没给 `weight`，把整行宽度吃满，`Spacer(weight(1f))` 被挤成 0，Button 只剩右边一条窄缝，`Icon + 刷新` 被裁到边界外。不是没写内容，是压没了。现在标题给 `weight(1f)` 允许换行、Button 固定 42 dp 高 + `maxLines = 1`，图标和文字都完整可见。

顺手校正：应用实际盘点是 **360 条能力 / 19 组**（README 之前写的 361 是我静态数 `cap()` 调用时把函数定义和 `res()` 包装器多算了一次，以应用内 `CapabilityRegistry.all.size` 为准）。终端说明也从写死的「Shizuku = UID 2000」改成「以执行 `id` 的输出为准」——毕竟有人能从 Zygote 那边把 Shizuku 起成 UID 1000 😄

### v8：DO 安装（Install with Options）+ 系统级用户限制

之前 G6 里只有 `setUninstallBlocked(pkg)` 这种**单应用**策略，用户点名的三件事全没做：DO 装应用、全局禁卸载、禁止第三方安装。现在补成两个新分组，能力 **299 → 360**。

**「DO 安装应用（Install with Options）」20 条**

- `OwnerInstaller.kt`：把 InstallerX 那套 flags 全搬过来——`INSTALL_GRANT_RUNTIME_PERMISSIONS`（安装时自动授权）、`INSTALL_FROM_ADB`、`INSTALL_DISABLE_VERIFICATION`、`INSTALL_ALLOW_DOWNGRADE` / `REQUEST_DOWNGRADE`、`INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK`、`INSTALL_REQUEST_UPDATE_OWNERSHIP`、`INSTALL_ALL_USERS`、`INSTALL_DONT_KILL_APP`、`INSTALL_DRY_RUN` 等 23 个。**不硬编码数值**：运行时从设备的 `PackageManager` 反射读常量，取不到的如实列出；「探测本机全部 INSTALL_* flags」能力会把真实数值和中文说明全打出来。
- `createSession → openWrite → fsync → commit`，用动态注册的 BroadcastReceiver + `CountDownLatch` 等 `EXTRA_STATUS`，结果里给 sessionId、包名、系统消息。
- **DO 自动赋予权限**：解析 APK / 已安装包的 `requestedPermissions`，逐条 `setPermissionGrantState(..., GRANTED)`——这是「用户在设置里也撤销不掉」的强制授权，比 `INSTALL_GRANT_RUNTIME_PERMISSIONS` 更狠；另有单项授予 / 拒绝 / 交还用户 / 查询状态四条。特殊权限（无障碍、通知使用权、悬浮窗、所有文件访问）DO 也授不了，如实说明。
- **真静默的三条路**：本应用自己是 DO/PO 时 `Session.commit()` 按官方 API 无需确认；`pm install`（Shizuku shell，flags 最全）；`pm install-create/write/commit` 会话命令。另有批量安装、恢复系统应用、设默认安装器（`addPersistentPreferredActivity`，InstallerX Revived 的 Dhizuku 做法）、列出/查看/放弃会话。
- 所有带 `apk` 参数的能力都加了「📂 选择 APK 文件」按钮（SAF `OpenDocument` + 持久读权限），不用手敲路径。

⚠️ **别被「DO 安装」四个字骗了**：走 Dhizuku 共享时，我们只是把 **DPM 调用**代理给 DO，`PackageInstaller` 的调用者 UID 仍是本应用，`commit()` 照样可能弹确认——InstallerX Revived 的 Dhizuku 实现也只用它做 `setDefaultInstaller`，没在共享模式下做 session 静默安装。执行结果里会把这条身份边界原样写出来，绝不把「可能弹窗」说成「已静默」。你那台有 TCP 5555 的设备直接走 shell 版就行。

**「DO 用户限制（全局策略）」42 条**

- `UserRestrictions.kt`：运行时反射 `android.os.UserManager` 的**全部** `DISALLOW_*` 常量（不同 Android 版本 / 厂商新增的自动可见），配中文标签；「列出本机全部限制项」能看全表。
- 用户点名的三条做成中文一键开关（ON 添加 / OFF 清除）：**全局禁止卸载所有应用**（`no_uninstall_apps`，和单应用 `setUninstallBlocked` 完全不是一个量级）、**全局禁止安装应用**（`no_install_apps`，连 DO 自己都禁，特意标了危险并写了退路）、**禁止未知来源安装**（`no_install_unknown_sources`，另有全局版、含已注册商店版）。
- 「禁用用户控制」也补上了：`DISALLOW_APPS_CONTROL`（用户不能强停 / 清数据 / 禁用）+ `setUserControlDisabledPackages`（按包精细控制）+ 查询。
- 另外把常用的配置类限制做成 30+ 条中文开关：Wi-Fi / 蓝牙 / VPN / 定位 / 热点 / 移动网络、USB 文件传输、调试功能、恢复出厂、安全模式、截屏、相机、麦克风、悬浮窗、增删用户、账号、飞行模式、漫游、音量、短信、拨号、位置共享、壁纸、NFC、打印……连 AOSP 那条 `DISALLOW_FUN` 都在。
- 管理面：查询当前已启用、任意限制中文下拉、批量添加、**一键清空全部限制**（从误操作里恢复的退路）。

`addUserRestriction` 里的 `admin` 必须是 DO/PO 组件，所以固定走 `DhizukuClient.ownerComponent()`；本应用自己被设为 DO 时用自身 `DeviceAdminReceiver`，和 v2 修过的组件名逻辑一致。

### v7：输出终于能选中、能复制了

之前三处输出都是裸 `Text`，Compose 默认**不可选中**，长按没反应——「读取活跃通知」返回的一堆包名 / 标题 / 正文 / key 只能看不能抄，确实反人类。

现在：

- **能力库执行结果**：输出外面包 `SelectionContainer`（长按可局部选择），并加「**复制全部结果**」按钮一键把完整 `r.output` 写进剪贴板；换一条执行结果时「✓ 已复制」提示自动收回
- **自由命令终端**：同样可选中 +「复制全部输出」
- **激活引导的执行日志**：可选中，另加「复制日志」——列表里只显示前 3 行 180 字符摘要，这个按钮复制的是**每条的完整原始输出**
- 页面底部都加了一行小字说明怎么复制

通知使用权能读到验证码和聊天预览，复制出去注意别贴到不该贴的地方。

### v6：中文方向标签 + 不用 adb 的全局强制横屏

之前那条「强制屏幕方向」名不副实：它只做 `settings put system user_rotation N`，而 `USER_ROTATION` 在方向决策链里**优先级低于** Manifest 的 `screenOrientation` 和 `setRequestedOrientation()`——桌面声明了 portrait，你写 `1` 它照样竖着，只有本应用自己跟着转。图里那个叫 **Rotation** 的 App 能做到「强制横屏 / 强制反向竖屏 / 覆盖系统」，靠的不是 adb、不是 root、也不是无障碍。

原理是 WMS 的方向遍历：系统从上往下扫可见窗口，只要碰到一个**非 Activity 窗口**且它的 `LayoutParams.screenOrientation` 不是 `UNSPECIFIED / BEHIND`，就立即结束遍历、拿它当全屏方向，后面所有 Activity 的方向请求一概不看。于是加一个 **0×0、透明、不可触、z-order 很高的 `TYPE_APPLICATION_OVERLAY` 窗口**，把它的 `screenOrientation` 设成目标值，就能连没有横屏的桌面 / 锁屏 / 系统设置一起掰过去。只需要「显示在其他应用上层」这一个用户可点的开关，**不需要 adb、Shizuku、root 或无障碍**。

v6 因此新增 `RotationOverlay.kt` + 一组「全局强制方向（悬浮窗）」能力：强制竖屏 / 横屏 / 反向竖屏 / 反向横屏 / 传感器竖屏 / 传感器横屏 / 强制自动旋转（四向）/ 跟随用户 / 锁定当前方向 / 取消强制，外加一个「选择方向（全部选项）」把 12 种模式用中文列全。未授予悬浮窗权限时会如实报失败并引导去授权页，还会尝试 `TYPE_TOAST` 兜底（Android 8+ 多数 ROM 会拒绝，也会写明）。

同时把方向参数从裸数字改成中文标签：`ParamSpec` 新增 `labels`，UI 里带标签的参数变成只读选择框 + 分排按钮，`0/1/2/3` 显示为「竖屏 / 横屏 / 反向竖屏 / 反向横屏」，`0/1` 显示为「关闭自动旋转 / 开启自动旋转」。原来的能力改名为「用户旋转偏好（不覆盖应用）」并在说明里讲清它不算强制。

有 Shizuku 的话另给了更硬的四条 shell 能力：`cmd window user-rotation lock N`、`fixed-to-user-rotation enabled`、`set-ignore-orientation-request true` 和恢复命令。AOSP 的 `WindowManagerShellCommand` 里这几个是分开的，配合起来才能让 WMS 完全不采信应用方向请求；但**普通用户不需要这些**，悬浮窗那条路就够了。

两个如实说明：悬浮窗窗口随本应用进程存活，进程被系统回收时强制自动解除（点「取消强制」可主动恢复）；Android 16+ 大屏设备（≥600dp）默认 `ignoreOrientationRequest`，方向行为可能不同。

> 为什么 v1→v2→v3 签名会变：前两版用 AGP 默认的 `Android Debug` 密钥，沙盒重建后每次生成的密钥都不同（实测三个包指纹分别是 `ce915307…` / `2ff68e3e…` / `c7226f71…`），而版本号又一直没动，于是系统既不让覆盖也不认为是升级。v3 起换成工程内置的固定 keystore，这个问题根除了。仅用于自测，别拿去分发。

源码工程打包为 `满血工具箱-源码.zip`，导入 Android Studio（Ladybug+ / JDK 17 / SDK Platform 35 + Build Tools 35.0.0）即可继续改：

```bash
./gradlew :app:assembleDebug      # 产物 app/build/outputs/apk/debug/
./gradlew :app:assembleRelease    # release 包名为 com.hyper.toolbox
```

工程里已包含 `gradlew` / `gradlew.bat` / `gradle-wrapper.jar`，wrapper 指向腾讯云 Gradle 镜像。

## v5：激活引导不用 adb，点一下直接跳设置页

你说得对，我又把应用 API 看扁了一次：那几张卡片明明全都有公开的 Settings Action，我却只给了一串 `adb shell pm grant / dpm set-active-admin`，把「跳设置页」这个最简单的能力藏了起来。

现在每张卡片都有一个**主按钮**，点了直接 `startActivity` 到对应页面：

| 卡片 | 直达的 Action | 备注 |
|---|---|---|
| 普通 SDK | `ACTION_APPLICATION_DETAILS_SETTINGS` + `package:` | 本应用详情：权限、通知、耗电 |
| 修改系统设置 | `ACTION_MANAGE_WRITE_SETTINGS` + `package:` | 直接落到本应用的「修改系统设置」开关。注意给的是 `WRITE_SETTINGS`，写 Secure 表仍需 `WRITE_SECURE_SETTINGS`，卡片里如实写明了 |
| 无障碍 | `ACTION_ACCESSIBILITY_SETTINGS` | 进「已下载应用」启用 |
| 通知使用权 | `ACTION_NOTIFICATION_LISTENER_SETTINGS` | Android 13+ 侧载应用可能被拦，自动退回系统设置首页并提示 |
| 设备管理员 | **`DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN`** + `EXTRA_DEVICE_ADMIN` + `EXTRA_ADD_EXPLANATION` | 比翻「安全 → 设备管理器」更直接：弹出本应用的激活确认页，点一下就激活 |
| Dhizuku | `getLaunchIntentForPackage("com.rosan.dhizuku")` | DO 本身只能 adb 设，这里给的是打开 Dhizuku 本体；卡片里保留了共享 / 独占两种路径说明 |
| Shizuku | `ACTION_APPLICATION_DEVELOPMENT_SETTINGS` | 开发者选项 → 无线调试 |
| Root | Magisk / KernelSU / APatch 的 launch intent | 都没装时如实提示「本机没找到」，不假装跳转成功 |

配套改动：

- **adb 命令收进「adb 备选」折叠区**，默认不显示；只有无图形界面 / 批量部署时才展开复制。
- **三级兜底**：主入口 → 备用入口 → `ACTION_SETTINGS` 首页。任何一级成功都会显示「✓ 已打开…（用了哪个入口）」；全失败才显示红色错误和原因，不静默吞异常。
- **从设置页返回自动刷新状态灯**：用 `LifecycleEventObserver` 监听 `ON_RESUME` 触发 `StatusCenter.requestRefresh(force=true)`，授权完回来立刻变绿，不用手点刷新。
- Manifest 补 `<queries>`：`moe.shizuku.privileged.api`、`com.topjohnwu.magisk`、`me.weishu.kernelsu`、`me.bmax.apatch`。Android 11+ 不声明包可见性时 `getLaunchIntentForPackage` 会返回 null，按钮会误报「没装」。
- 设备管理员的 `ComponentName` 用 `HyperDeviceAdminReceiver::class.java` 编译期取类名，避免 debug 包名带 `.debug` 后缀时拼错组件路径。

DO 那一层是唯一没有图形入口的：`dpm set-device-owner` 系统没给设置页，adb 仍然保留在折叠区，这是 Android 的限制不是偷懒。

## v4：应用 API 不止「跳设置」，通知监听也没接

**先认账**：之前把「普通 SDK」这一层写窄了，只放了一堆跳设置页的 Intent，看起来像「应用 API 什么都干不了」。真机截图打脸得很清楚——某个玩机 App 里点「开启定位」，弹出 GMS 的「位置信息精确度」对话框，点一下「开启」，WiFi 扫描列表立刻从「定位服务未开启」变成 `CU_yR7U -59 dBm` / `gousheng -61 dBm`。这不是用户自己进设置翻开关，是**应用 API 发起 + 一次系统确认即生效**。同类截图里还标着 `WifiManager` 的「扫描 wifi / 连接 wifi / 调整 wifi 状态」和「读取网络日志 [应用API] BroadcastReceiver」。

正确的分档是三档，不是「行 / 不行」两档：

| 档 | 能不能 | targetSdk 35 的真实情况 |
|---|---|---|
| A 读取类 | **完全可用，无需确认** | `WifiManager.startScan()` / `getScanResults()` / `getConnectionInfo()` / `getDhcpInfo()`、`ConnectivityManager.NetworkCallback` 与 `getNetworkCapabilities()`、`LocationManager.isLocationEnabled()`、`BluetoothAdapter` 状态、`Settings.Secure` 读值 |
| B 应用发起 + 一次确认 | **能，且体验就是原地弹窗** | `Settings.Panel.ACTION_WIFI`、`BluetoothAdapter.ACTION_REQUEST_ENABLE`、`WifiNetworkSpecifier` + `requestNetwork()`、GMS `LocationSettingsRequest` 的 `ResolvableApiException.resolution`（就是那个「开启定位」弹窗）、`ACTION_REQUEST_ENABLE` 蓝牙 |
| C 无确认静默开关 | **普通第三方确实被挡** | `setWifiEnabled()` targetSdk≥29 返回 false；`BluetoothAdapter.enable()` targetSdk≥33 返回 false；写 `Secure.LOCATION_MODE` 需要 signature 级 `WRITE_SECURE_SETTINGS`。豁免只有 DO/PO、系统应用、GMS，或把 targetSdk 降到 28 以下（不少玩机工具就是这么干的） |

之前错在把 B 档粗暴归进「跳设置让用户确认」，又把 A 档整个漏掉。图里那个 App 能把 WiFi 状态写成 `[应用API] WifiManager`，要么是 targetSdk≤28 走了 C 档豁免，要么走的是 B 档面板/`WifiNetworkSpecifier`——我们保持 targetSdk 35，所以 C 档如实报系统拒绝并列出四条替代路径，绝不伪装成功。

**v4 具体补了什么（+46 条）**：

- 新身份层 **`NOTIF` 通知使用权**（L3，与无障碍同级）。之前只在 Manifest 声明了 `HyperNotificationListener`、能力表里放了一条「跳授权页」，**服务本身压根没接进 Engine**——这个偷懒被点名了。现在 `NotifBackend` 是真实后端：`getActiveNotifications()` 读标题/正文/包名/key、`cancelNotification()` 取消、`cancelAllNotifications()`、`snoozeNotification()` 隐藏/延后、`getCurrentRanking()`、勿扰过滤、`requestListenerHints()` 抑制通知声、`requestRebind()`；服务里记录 200 条 posted/removed/渠道变更事件，全部只在内存，不写文件不上传。
- 新支撑件 `AppApiSupport`：`registerDefaultNetworkCallback` 网络事件日志（就是「读取网络日志」的现代等价，`CONNECTIVITY_ACTION` 在 Android 7+ 已不能静态注册）、`WifiNetworkSpecifier` 连接与撤销、`addNetworkSuggestions` / `removeNetworkSuggestions`。
- `SdkBackend` 从「一堆 Intent」扩成 **WiFi 读取 6 条 + 面板 4 条 + 连接/建议 5 条 + 定位 5 条 + 蓝牙 7 条 + 网络日志 7 条**。其中 `sdk.location_resolution` 用 GMS `LocationSettingsRequest` → `Tasks.await` 拿 `ResolvableApiException` → `resolution.send()` 弹出截图里那个确认框；无 GMS 的设备自动降级到 `ACTION_LOCATION_SOURCE_SETTINGS`。
- Manifest 补 `ACCESS_NETWORK_STATE` / `NEARBY_WIFI` / `BLUETOOTH_SCAN(neverForLocation)` 与通知默认过滤类型；`MainActivity` 改成一次性批量申请 `POST_NOTIFICATIONS` / `ACCESS_FINE_LOCATION` / `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` / `NEARBY_WIFI`。
- 依赖新增 `com.google.android.gms:play-services-location:21.3.0`（腾讯 Maven 全代理里能直接拉到）。

## v3 修复：刷新图标、卡顿、状态灯闪烁、签名与版本号

四条都是真机反馈，逐条对应代码改动：

**① 刷新按钮只有蓝块没有图标**
之前是 `Button { Text("刷新") }`，文字在某些主题/字号下被挤没了。现在换成 `Icons.Filled.Refresh` 图标 + 文字，按钮刷新时显示「刷新中」并禁用，卡片上还会显示 `状态更新于 HH:mm:ss`，能直观看出到底刷没刷。加了 `androidx.compose.material:material-icons-core` 依赖。

**② 界面掉到 17 帧**
根因是首页/激活页在 composition 里直接调 `Engine.status()` 和 `Engine.availableCount()`：后者会跑「234 条能力 × 7 个后端」逐个 `available()`，每个 `available()` 都是一次系统服务 IPC（Dhizuku 还带 hiddenapi + 反射 + binder 包装），**每次重组全压在主线程重跑一遍**；激活页还叠加了 2.5 秒无脑轮询。

改成 `StatusCenter`：探测只在 `Dispatchers.IO` 做一次，结果缓存成 `StateFlow<StatusSnapshot>`，UI 只读快照；`computeAvailableCount()` 用现成的布尔表算，不再逐个调 `available()`；`Engine.run()` / `raw()` 也改读缓存。自动轮询删掉，改为「进页面刷一次 + 显式刷新按钮」，授权/委托操作成功后自动刷一次。

**③ 设备管理员 / Dhizuku 过一会显示「没了」，实际是开着的**
这个最隐蔽。`proxyDpm()` 之前直接把 `ctx.getSystemService(DEVICE_POLICY_SERVICE)` 返回的 **DPM 单例**的 `mService` 字段换成 Dhizuku 代理——而那个对象是全进程共享的，于是 `AdminBackend.isAdminActive()` 也走了代理，结果异常 → 设备管理员灯灭。同时 `resolveDpm()` 每 5 秒重探测一次，第二次把「已经包装过的」binder 再包一层就失败 → Dhizuku 灯也灭。其它四个后端不碰 DPM，所以只有这两个出问题，和截图完全对得上。

修法：
- `proxyDpm()` 改为 `newInstance` 一个**独立的** `DevicePolicyManager`，只给这个私有实例注入代理接口，全局单例保持原样；构造签名 `(Context, IDevicePolicyManager)` / 三参数版都兼容，失败就返回 null 并原样报错，**绝不污染全局**。
- 成功结果**永久缓存**，不再周期性重建；失败结果节流 10 秒；授权状态变化时由 `invalidate()` 显式重建。
- `DhizukuClient.status()` 拆成 `refreshStatus()`（IO 线程真 IPC）和 `statusCached()`（composition 里 O(1) 读字符串）。

**④ 签名变了、版本号没变**
见上方「已经编译出 APK」：工程内置固定 keystore，`signingConfigs.selfsign` 同时绑到 debug / release，versionCode 升到 2。以后改代码只要递增 versionCode 就能直接覆盖安装。

## v2 修复：为什么 Dhizuku「应用管理」里看不到本应用

截图里的现象是正常的，两个页面统计的是**完全不同的东西**：

| 页面 | 数据来源 | 出现条件 |
|---|---|---|
| 应用管理 | Dhizuku 自己 Room 数据库 + PackageManager 扫描 | **Manifest 声明了 `com.rosan.dhizuku.permission.API`**，或**曾调用过 `Dhizuku.requestPermission()` 留下记录** |
| 激活（通过 Dhizuku） | 系统枚举所有 `DeviceAdminReceiver` | 只要 Manifest 里声明了 `HyperDeviceAdminReceiver` 就出现，跟 Dhizuku API 毫无关系 |

v1 三条全不沾：Manifest 没声明那个权限、代码里只反射探测 `com.iamr0s.dhizuku.*`（现版包名其实是 `com.rosan.dhizuku`）、也从未发起授权请求。所以它在 DO 转移列表里看得见，在应用管理里看不见。

> ⚠️ **别在「激活（通过 Dhizuku）」里勾满血工具箱再点确认。** 那个操作是把 Device Owner **从 `com.rosan.dhizuku/.server.DhizukuDAReceiver` 转移**到本应用，不是给本应用授权。后果：Dhizuku 失去所有者权限，MT管理器、雹、OwnDroid、爱玩机工具箱、幻·实验室、InstallerX、AppShare 这些已授权应用全部失效；想恢复得先取消激活再重新设 DO，而设备有账号时 `dpm set-device-owner` 常被系统拒绝。好处是本应用自己变成 DO 后 29 条 DO 策略会立刻全可用——但代价是独占，自己权衡。

**v2 的做法（保留 Dhizuku 共享，不抢 DO）**：

1. 引入官方客户端 `io.github.iamr0s:Dhizuku-API:2.5.4`，它的 AAR Manifest 自带 API 权限声明和 `<queries>`；本工程 Manifest 里也显式补了一份 → 装完就出现在「应用管理」列表。
2. 新增 `DhizukuClient.kt`：`init()` → `isPermissionGranted()` → `requestPermission()`，激活页多了「向 Dhizuku 申请授权」按钮。点了会弹 Dhizuku 的同意/拒绝对话框，同意后服务端把本应用（按 UID + 签名）登记进数据库。
3. 「授予委托作用域」按钮调 `Dhizuku.setDelegatedScopes()`，把隐藏/挂起应用、禁止卸载、权限强授、应用限制等作用域委托给本应用，之后用**自己的** `DevicePolicyManager` 就能调这些接口。
4. 需要完整 DO 时，`DhizukuClient.proxyDpm()` 用 `Dhizuku.binderWrapper()` 包装 `device_policy` binder，反射替换 `DevicePolicyManager.mService`（配 `HiddenApiBypass` 豁免），得到经 Dhizuku 转发的代理 DPM。这是「尽力而为」，Android 15 上字段若变化会原样报 `binderWrapper: ...`，不会假装成功。
5. `DhizukuBackend` 修正了 admin 组件名：本应用自己是 DO 时用自身 receiver，走共享时用 `Dhizuku.getOwnerComponent()`；老的 `com.iamr0s.dhizuku` 硬编码已删掉。

**装完 v2 的操作顺序**：

```
打开本应用 → 激活引导 → 「向 Dhizuku 申请授权」→ 弹窗点同意
→ 去 Dhizuku → 应用管理 → 应该能看到「满血工具箱」，开关已打开
→ 回本应用 → 「授予委托作用域」
→ 能力库里跑任意 DO 策略，看输出里的 [Dhizuku binder 代理] 或错误原因
```

如果只想让 DO 策略全部可用、不在乎其他应用，也可以直接走上面说的 DO 转移——转移后 `DhizukuBackend` 会检测到「本应用已是 Device Owner」，自动切到系统 DPM。

## 360 条能力，一个执行器

「把所有功能做进去」不是写 360 个 Activity，而是：

- **一张能力表** `CapabilityRegistry.kt`：每条声明 `id / 分组 / 说明 / 可用后端 / 最低身份 / 风险等级 / 参数 / 命令模板 / settings key / SDK 动作 / 版本备注`。
- **一个执行器** `Engine.kt`：按能力声明的后端顺序，取「第一个当前可用且能处理它」的身份执行。顺序是 `SDK → SETTINGS → ACCESSIBILITY → NOTIF → ADMIN → DHIZUKU → SHIZUKU → ROOT`，也就是**能用公开 API 就绝不用高权限**。
- **8 个真实后端**：`SdkBackend`（应用 API：WiFi 扫描 / 网络日志 / 定位 / 蓝牙 / 各类设置面板，外加 Toast、通知、剪贴板、自身组件开关）、`SettingsBackend`（Secure/Global/System 表 put 并回读）、`AccessibilityBackend`（全局动作 / 手势 / 按文本点节点 / 节点树 dump）、`NotifBackend`（读 / 取消 / 隐藏通知、排行、勿扰）、`AdminBackend`（DevicePolicyManager 策略）、`DhizukuBackend`（代理 DO/PO 的 DPM，拿不到就如实报未激活）、`ShizukuBackend`（shell UID 2000 执行 pm/am/cmd/settings/svc/input/wm/dumpsys）、`RootBackend`（`su -c`，带 UID 0 校验）。
- **UI 五页**：首页（身份状态灯 + 当前可执行条数）、能力库（搜索 / 参数 / 危险操作二次确认 / 原始输出）、应用（已装包列表，直接对它执行带 pkg 参数的能力）、终端（自由命令 + 后端切换）、激活引导（每层身份的 adb 命令 + 执行日志）。

| 组 | 条数 | 代表能力 |
|---|---|---|
| 应用包管理 | 29 | 静默卸载 / 强停 / 清数据 / 禁用 / 隐藏 / 挂起 / 静默安装 / 提取 APK / 默认桌面拨号短信浏览器 / 应用链接 |
| 组件与权限 | 15 | 组件禁用启用、pm grant/revoke/reset、AppOps set/get/reset、模拟位置授权、悬浮窗与修改系统设置授权页 |
| 网络与连接 | 29 | Wi-Fi / 移动数据 / 飞行模式 / 蓝牙 / NFC / 私人 DNS / 漫游 / 热点探测 / netpolicy / APN / iptables 防火墙 / 路由 / ping |
| 系统设置与显示 | 36 | 亮度 / 休眠 / 旋转 / 字体 / 动画速度 / 开发者选项位 / 默认输入法 / 深色模式 / wm size & density / 沉浸式 / 勿扰 / 刷新率 / 伪造电量 / 任意 settings 读写 |
| 设备管理员 Admin | 10 | 立即锁屏、相机禁用、密码策略、失败擦除、擦除数据 |
| Device Owner / Dhizuku | 29 | 隐藏挂起应用、禁止卸载、用户限制、写 Global/Secure 设置、锁定任务、始终 VPN、网络日志、权限强授、应用限制、IME / 无障碍白名单 |
| 电池与性能 | 19 | Doze 白名单与强制 idle、待机分桶、后台限制、am kill、meminfo / cpuinfo / 温度 / gfxinfo、常驻前台服务 |
| 界面与交互 | 16 | screencap / screenrecord、input 按键点击滑动文本、uiautomator dump、状态栏展开、Toast / 振动 / 通知 |
| 自动化与无障碍 | 10 | 全局动作、点击 / 长按 / 滑动、按文本点节点、输入框写文本、节点树 dump |
| 数据与账户 | 9 | usagestats、短信 / 联系人 / 日历 / 通话 Provider 查询、账户同步、通知 dump、logcat |
| 文件系统与底层 | 15 | getprop / setprop、SELinux 状态与 setenforce、任意 dumpsys、build.prop、/data 目录、avc 日志、iptables、重启三种模式 |
| 多用户与工作资料 | 7 | 用户列表 / 创建 / 删除 / 切换、当前用户、设备策略状态 |
| 身份与诊断 | 10 | 我是谁（shell / root）、版本与验证启动、hiddenapi 豁免、Play 线索、无线调试入口、shell 子命令探测 |
| 应用 API · WiFi / 网络 | 23 | WiFi 状态与扫描结果、WifiInfo / DHCP、Settings.Panel、WifiNetworkSpecifier 连接、网络建议、静默开关如实报拒绝、NetworkCallback 网络日志、网络能力判定 |
| 应用 API · 定位 / 蓝牙 | 10 | 定位状态与提供者、**开启定位（GMS 一次确认弹窗）**、蓝牙状态 / 已配对 / 扫描 / ACTION_REQUEST_ENABLE、静默开关如实报拒绝 |
| 通知监听 | 13 | 读取活跃通知与标题正文、通知事件历史、取消指定 / 按包名 / 全部、延后隐藏、排行、勿扰、抑制通知声、重新绑定 |
| 全局强制方向（悬浮窗） | 15 | **强制竖屏 / 横屏 / 反向竖屏 / 反向横屏**、传感器竖屏 / 横屏、强制自动旋转（四向）、跟随用户、锁定当前方向、取消强制、中文全选项、悬浮窗授权页。不用 adb / root / 无障碍 |
| 系统设置与显示（旋转补齐） | +4 | `cmd window user-rotation lock N`、`fixed-to-user-rotation enabled`、`set-ignore-orientation-request true`、恢复命令（需 Shizuku） |
| DO 安装应用（Install with Options） | 20 | 全套 INSTALL_* flags、会话安装、自动赋予权限、默认安装器、会话管理、shell 真静默 |
| DO 用户限制（全局策略） | 42 | 全局禁卸载 / 禁装应用 / 禁未知来源、禁用用户控制、30+ 中文一键开关、查询 / 批量 / 重置 |

完整清单在 App「能力库」页可搜索，或直接看 `CapabilityRegistry.kt`。

## Android 15 上把权限拉满

**优先用 App「激活引导」页的直达按钮**（v5 起每张卡片都有，点一下跳到对应开关，从设置返回自动刷新状态）。下面这些 adb 命令是折叠区里的高级备选，只在没有图形界面 / 批量部署 / 设置 DO 时才需要（**debug 版包名用 `com.hyper.toolbox.debug`**）：

```bash
# 1) 修改系统设置（Secure/Global 表直写）
adb shell pm grant com.hyper.toolbox.debug android.permission.WRITE_SECURE_SETTINGS

# 2) 设备管理员
adb shell dpm set-active-admin com.hyper.toolbox.debug/.receivers.HyperDeviceAdminReceiver

# 3) Device Owner —— 二选一
adb shell dpm set-device-owner com.rosan.dhizuku/.server.DhizukuDAReceiver   # 推荐：Dhizuku 当 DO，用 v2 的共享模式
adb shell dpm set-device-owner com.hyper.toolbox.debug/.receivers.HyperDeviceAdminReceiver  # 独占方案：会让 Dhizuku 失效

# 4) Shizuku：开发者选项 → 无线调试 → 配对 → 在 Shizuku 里启动服务 → 本应用点「请求授权」
adb devices

# 5) root：Magisk / KernelSU / APatch 里给本应用 su 授权
```

设置 DO 的硬前提：设备没登录账号、没有其他 DO、没有工作资料冲突；设置后通常只能恢复出厂设置解除。这不是应用能绕过的。无障碍、通知使用权、使用情况访问、悬浮窗、VPN、默认应用必须用户手动进设置开，应用只负责把页面拉起来。

## 哪些在 Android 15 上大概率不好使

命令返回 `Success` 不等于真的生效，界面会原样显示输出供你判断：

- `svc wifi / svc data`：普通应用（targetSdk≥29）的 `WifiManager.setWifiEnabled` 固定返回 false，`BluetoothAdapter.enable()`（targetSdk≥33）同理；shell 的 svc 在部分 Android 15 ROM 也会被权限控制器拒绝。能力库里这几条会如实显示「被系统拒绝」并列出替代路径。
- `settings put global airplane_mode_on` + 广播：多数 ROM 不再吃这套，需要 radio 层权限。
- 热点 / tethering、蓝牙、NFC 的 shell 入口：AOSP 与厂商差异极大，能力库里放了「探测命令」条目，先 `cmd ... help` 看本机支持什么。
- `secure:location_mode`、写表启用无障碍、写 `adb_enabled`：现代版本已迁移或加了校验，高级保护模式还可能直接撤销非辅助类无障碍权限。
- `pm uninstall -k`、`pm hide` 的 `--user` 细节、DO 的 `setStatusBarDisabled` / `setAutoTimeRequired`：随版本与 ROM 变化。
- `killBackgroundProcesses()`：Android 14 起第三方只能影响自身；强停别的应用得走 shell 的 `am force-stop`。
- 后台启动 Activity（Android 10+）、前台服务类型（Android 14+ 必须声明 `specialUse`，已声明）、`POST_NOTIFICATIONS`（Android 13+ 运行时授权，已处理）。
- `QUERY_ALL_PACKAGES`：能用，但 Google Play 有政策审核，别指望上架。
- `HiddenApiBypass`：只是本进程豁免，**豁免 ≠ 获得系统 UID/权限**，隐藏接口照样会鉴权失败。

Dhizuku 集成现在走官方 API（v2）：`init` / `requestPermission` / `setDelegatedScopes` 都是真实调用，能用的前提是用户主动在弹窗里同意、且 Dhizuku 自己已是 DO。`binderWrapper` 代理 DPM 是尽力而为——它依赖 `DevicePolicyManager.mService` 这个非公开字段，Android 15 各厂商 ROM 若改了字段名会失败并原样报错；此时退化路径是「只跑委托作用域覆盖的那些接口」或「把本应用设为 DO 用系统 DPM」。绝不假装执行成功。

## 构建复盘：为什么之前一直编不过

这一节留给同样在沙盒 / 低配环境里自己编译的人，坑按踩到的顺序：

1. **国外源全 403**，Google Maven / Gradle 官方分发都连不上。改用腾讯云镜像后全通：Gradle 发行包 `mirrors.cloud.tencent.com/gradle/`、Android SDK 包 `mirrors.cloud.tencent.com/AndroidSDK/`、Maven 全代理 `mirrors.cloud.tencent.com/nexus/repository/maven-public/`（同时代理 Maven Central / Google / Plugin Portal）。工程里 `settings.gradle.kts` 默认走这个代理。
2. **JDK 只有 11**。AGP 8.7.3 要 JDK 17，apt 源切到腾讯后装好；持久化时 Debian JDK 有 97 个软链指向 `/etc/java-17-openjdk`，直接 `cp -a` 会留下悬空链接导致 `java.security` 加载失败（报 `NoClassDefFoundError: org/slf4j/LoggerFactory`）。已把所有软链解引用成实体文件，并把 CA 导入 `lib/security/cacerts`。
3. **MITM 代理证书**：沙盒出网走 TLS 代理，`curl` 认得 CA，但 Java/Gradle 客户端不认，报 `PKIX path validation failed`。两种解法：把代理 CA 用 `keytool -importcert` 导入 JDK 信任库；或者像本工程这样把仓库 URL 换成 `http://` + `isAllowInsecureProtocol = true`。**在你自己的机器上建议改回 https**（同一镜像支持 https），把 `settings.gradle.kts` 里两处 `http://` 改成 `https://` 并删掉 `isAllowInsecureProtocol` 即可。
4. **ulimit 真的是一个坑**（感谢提醒）：默认 `ulimit -f 204800`（单文件 100 MB）、`ulimit -s 8192`（栈 8 MB）、`ulimit -c 0`。Kotlin 大表达式编译需要深栈，Gradle 缓存里也有大文件。构建脚本里已加：
   ```bash
   ulimit -s 65536
   ulimit -f unlimited
   ulimit -c unlimited
   ulimit -l unlimited
   ```
   环境允许的话这几条都能解开，解完不再出现「写到一半进程消失」。
5. **Build Tools 版本**：只装了 35.0.0，AGP 默认找 34.0.0 并报 `Failed to find Build Tools revision 34.0.0`。已在 `app/build.gradle.kts` 显式写 `buildToolsVersion = "35.0.0"`。
6. **内存 2.4 GB**：最初 `org.gradle.jvmargs=-Xmx2560m` 直接被 OOM killer 干掉（daemon disappeared unexpectedly）。改成 `-Xmx1024m -XX:MaxMetaspaceSize=384m -XX:TieredStopAtLevel=1` 后稳了。
7. **worker 死锁**：为了省内存把 `org.gradle.workers.max=1`，结果 AGP 的 dex 合并任务在 `mergeDebugGlobalSynthetics` 之后一直等资源锁；放回 `workers.max=2` 后 25 秒跑完剩余任务。
8. **I/O**：`/data/workspace` 挂载盘同步写只有 ~430 kB/s，Gradle 文件快照会卡几分钟。把工程、JDK、SDK、依赖缓存整体搬到 `/tmp` 高速盘后配置阶段从几分钟降到几十秒。

9. **Dhizuku-API 版本别追新**：2.7.0 的 `aar-metadata.properties` 写 `minCompileSdk=36`、2.6.0 写 `37`，在 compileSdk 35 + AGP 8.7.3 下 `checkDebugAarMetadata` 直接失败。选 **2.5.4**（`minCompileSdk=1`），`binderWrapper` / `setDelegatedScopes` / `getOwnerComponent` / `requestPermission` 全都有，minSdk 26 也不影响我们 29。
10. **CodeCache 也会爆**：加了 Dhizuku-API 后 Kotlin FIR 变大，`-XX:TieredStopAtLevel=1` 让所有方法都走 C1、产生大量 lambda form，报 `VirtualMachineError: Out of space in CodeCache for method handle intrinsic`。去掉这个参数并加 `-XX:ReservedCodeCacheSize=256m` 后通过。

11. **OOM 是反复出现的**：沙盒总内存 2.4 GB，残留 Gradle daemon 会和新 daemon 抢内存，`dmesg` 里能看到 `Out of memory: Killed process ... (java) anon-rss:1747620kB`，表现是 `Gradle build daemon disappeared unexpectedly`。构建前清掉旧 daemon / registry.bin，重跑增量即可。加 `material-icons-core` 后 Kotlin 编译变重，第一轮被打断过一次，干净重跑 `BUILD SUCCESSFUL in 3m 35s`。

12. **`Manifest.permission.NEARBY_WIFI` 常量在部分 platform 35 的 android.jar 里没导出**，Kotlin 报 `Unresolved reference 'NEARBY_WIFI'`。权限本身是有效的，改成字符串字面量 `"android.permission.NEARBY_WIFI"` 即可。
13. **GMS 依赖能直接从腾讯 Maven 全代理拉到**：`play-services-location:21.3.0` 连带 base / basement / tasks 四个 AAR，aar 里没有 `minCompileSdk` 元数据，compileSdk 35 + AGP 8.7.3 不报 `checkDebugAarMetadata`。先 `javap` 确认 `LocationRequest.Builder(int,long)` / `LocationSettingsRequest.Builder.setNeedBle(boolean)` / `Priority.PRIORITY_HIGH_ACCURACY` 签名都在，避免白跑一轮编译。

14. **v5 又撞了一次 OOM**：首轮 Kotlin 编译完成后 daemon 被 OOM killer 干掉（`DaemonDisappearedException`，`dmesg` 里 `anon-rss:1745396kB`）。清空残留 java 进程、删 `registry.bin` 后重跑增量，`BUILD SUCCESSFUL in 2m 58s`。顺带记一个自坑：想用 `pkill -9 -f 'GradleDaemon'` 清进程，结果这条命令自己的命令行里也含该字符串，把自己一起杀了（`exit -9`）；改用 `ps -C java` 列 PID 再 kill 就没事。

最终：v2 `1m 18s`；v3 `3m 35s`；v4 `1m 53s`；v5 `2m 58s`；v6 `1m 18s`（首轮 dex 阶段又被 OOM 杀掉 daemon，按 PID 清干净 java 进程后重跑增量，Kotlin 任务 UP-TO-DATE 直接过）；v7 走固定持久目录 `/opt/hypertoolbox-build`，只同步改过的源码、缓存全热；v8 同目录重建一次后增量 `BUILD SUCCESSFUL in 1m 53s`；v9 `47s`（跨轮次重建后首轮在 dex 阶段被 OOM killer 干掉、重跑仍崩一次，清干净 java 进程第三次 `BUILD SUCCESSFUL in 47s`，14 executed / 23 up-to-date）；v10 `1m 13s`（首轮与次轮 OOM，第三次成功）；v11 `58s`（首轮 OOM，重跑成功）；v12 `2m 9s`（首轮 OOM，重跑成功）；v13 `2m 36s`（首轮 OOM，重跑成功）；v14 `2m 54s`（首轮 4 条 `Result<Unit>` 类型错误，改块体后重跑成功）；v15 `55s`（前两轮 OOM，压低 JVM 四项内存参数后成功）；v16 `7m 12s`（metaspace 不够触发 daemon 轮换，调参后增量 `31s`）；v17 `7m 1s`（固定目录被清空后全量重建，无 OOM）；v18 `7m 9s`（固定目录被清空后全量重建）；v19 `1m 44s`（3 个 Kotlin 类型错误修完后一次过）；v20 `6m 47s`（固定目录被清空后全量重建）；v21 `5m 37s` 全量 + `1m 17s` 增量；v22 `5m 48s` 全量；v23 `2m 25s` 增量；v24 `3m 2s`；v25 `5m 50s`；v26 `8m 13s`；v27 `2m 58s`；v28 `6m 17s`；v29 `5m 58s`；v30 `5m 57s`；v31 `5m 57s`；v32 `1m 1s`（首轮 5 个 Kotlin 错误：AppsScreen 漏 import `Row`、给函数类型变量用了命名参数 `clearComp=`，以及由此连带的 Composable 上下文误判；补 import + 改成位置参数后增量 `1m 51s` 通过，最后两处小修再 `1m 28s`，零 OOM）；v33 `6m 4s`（37 tasks 全 executed，零编译错误、无 OOM，一次过）。v32 全量重建时新增 `AppExtras.kt` / `ActivityPicker.kt` 与 18 条能力，反射核对 `all.size` = 547 / 32 组，12 个新脚本全跑 `bash -n`；v33 新增 `FileOps.kt` / `FileManagerScreen.kt`、Page.FILES、15 条能力，反射核对 `all.size` = 562 / 33 组（G32 = 21、G33 = 12、3 条 `app.data_*` 都带 pkg），15 个文件管理/数据目录脚本全跑 `bash -n`，并用伪造 stat 输出验证 `parse` 目录排前、含空格文件名完整、`formatListing` 出中文清单。v34 `6m 14s`（37 tasks 全 executed，零编译错误、无 OOM，一次过；`/var/tmp` 又被清空、全量重建）。v35 `3m 14s` 全量 + `1m 32s` 增量（首轮 1 个 Kotlin 错误：覆写函数不允许指定默认参数，去掉 ShizukuBackend 的 `= true` 后过；随后给 `hasAllFilesAccess()` 加 `runCatching` 再增量一次，零 OOM）。编译后反射核对 `all.size` = 562 / 33 组、`file.text` 已消失、`file.list_local` 存在；**用图 76 的完整命令回显文本复现解析**：条目只剩 3 个真实文件、错误 0、无 `null`/`UNKNOWN`/`%A` 假文件，`formatListing` 不再含 `=== 命令 ===`，`needsRoot` 带回显时 false / 真非目录时 true；纯 JVM 临时目录把 `listLocal / formatLocalListing / localStat / localHash / localDu / localFind / localCopy / localMove / localChmod / localMkdir / localDelete` 全跑一遍；6 个脚本 `bash -n` 全过；`aapt2 dump permissions` 确认 `MANAGE_EXTERNAL_STORAGE` 已进 APK。v36 `8m 11s` 全量（37 tasks 全 executed，零编译错误、无 OOM）+ `2m 7s` 增量（4 executed / 33 up-to-date，`/var/tmp` 跨轮又被清空，重建工具链一次过）。编译后反射核对 `all.size` = 564 / 33 组、`file.move_to` / `file.hash_verify` 存在；`PermBits` 用 6 种真实 stat 字符串做 fromSymbol→octal→fromOctal 往返全 OK，`4755`→`-rwsr-xr-x`、`1777`→`-rwxrwxrwt`，`888/12/abcde` 均被拒；`localHash` 用 `abc` 核对出标准 MD5/SHA-1/SHA-224/SHA-256/SHA-384/SHA-512 与 CRC32；**15 个生成脚本 `bash -n` 全过**，并在沙盒真实执行了 `moveTo / chmod 4755 / 多算法哈希 / 校验一致 / 校验不一致 / 注入串 / 复制到新父目录 / 列目录`：移动到不存在的父目录成功、源被删、`chmod 4755` 回读 `-rwsr-xr-x 4755`、哈希 7 段全出、注入串被过滤后拒绝执行。首轮反射暴露 `copyRec` 不建父目录的 bug，修复后增量重编复测通过。v37 `3m 1s` 增量（12 executed / 25 up-to-date）+ `2m 11s` 增量（4 executed / 33 up-to-date），零编译错误、无 OOM。反射核对 `all.size` = 569 / 33 组，6 个新能力 id 全在；`localCompare` 相同/不同/目录改动、`localCopyVerify`、目录逐文件比对全 OK；**10 个生成脚本 `bash -n` 全过**，并在沙盒真实执行了 8 个场景：同分区真 `mv` 走原子 rename、假 `mv` exit 1 强制回退并 SHA-256 校验通过、假 `mv` exit 0 啥也不干时正确识别「疑似非原子」并继续校验、不同文件比较 exit 2、复制并校验通过、`chmod 755` 回读 `-rwxr-xr-x 755`、哈希 7 段全出、SELinux 查看在沙盒无 `-Z` 时如实退回 stat。首轮反射暴露 `renameTo` 不建父目录导致白白回退，修复后复测输出含「同分区 rename」。v38 `3m 3s` 增量（12 executed / 25 up-to-date），零编译错误、无 OOM。除 Kotlin 编译外，另用编译产物反射生成 7 个新 shell 脚本跑 `bash -n`，并在沙盒真实执行：正常 chmod 生效判 ✓、`chmod 666` 落回 660 判 ✗ 且 exit 2、chown/touch 指定时间与「当前时间」两条路径、结构化属性块解析（含带 `|` 的 SELinux 行）、local 侧 setLastModified 回读。能力（静态计数）**436 → 443 → 448 → 449 → 475 → 490 条 / 33 组**；运行时口径见文首 v29 / v30 / v31 / v32 / v33 段。v4 起 deprecation 警告变多但都是预期内的旧接口（`startScan` / `getConnectionInfo` / `configuredNetworks` / `formatIpAddress` / `cancelNotification` 三参版 / `VIBRATOR_SERVICE`），功能正常。v3 起签名不再随环境变化，v7 可直接覆盖 v3 / v4 / v5 / v6。

15. **别再每轮 `rm -rf /tmp/hbN` + 全量 cp 了**（用户提醒，实测有效）：慢的只有 `/data/workspace`（virtiofs，500 个小文件 create/stat/unlink 要 68 秒），而 `/`、`/tmp`、`/var/tmp`、`/home`、`/opt` 都是同一块 `overlay2`（同样 500 个文件只要 23 ms，约 3000 倍差距）。`/tmp` 并**不是** tmpfs，写进去不占内存配额；之前 `free` 从 2.3 GB 掉回 580 MB 是杀掉 1.7 GB 的 Gradle daemon，不是删文件的功劳——上轮把这两笔账算串了。真正浪费的是每轮新建目录、重拷 JDK/SDK/AAR、把 Kotlin 增量缓存和 dex 中间产物全丢掉。

    现在固定用 **`/opt/hypertoolbox-build`**（overlay2，5 GB 配额；`/dev/shm` 是 tmpfs 但只有 64 MB，塞不下 JDK+SDK）：

    - `run_build.sh`：固定 `JAVA_HOME` / `ANDROID_HOME` / `GRADLE_USER_HOME`，**不删目录、不重建环境**；OOM 或编译报错后只按 PID 清 daemon，再跑同一个脚本即可
    - 源码有改动时只 `cp` 改过的 `.kt` / `build.gradle.kts`，不碰 `build/` 与 `.gradle/`（沙盒里**没有 rsync**，之前写的 `sync.sh` 用不了）
    - 只有最终 APK / 源码 zip 落回 `/data/workspace` 交付

    实测（v6 同一份源码）：首轮暖缓存约 6 分钟在 dex 阶段被 OOM killer 干掉；**不删任何东西、原目录直接重跑 → `BUILD SUCCESSFUL in 1m 17s`，`compileDebugKotlin UP-TO-DATE`，只补 dex 合并与打包**；零改动再跑 → **4 秒 / 37 个任务全 up-to-date**（daemon 常驻复用）。v7 改了三个 UI 文件，原目录重跑 `BUILD SUCCESSFUL in 1m 55s`（中间一轮因 `SetupScreen` 漏了 `clip` 变量报 `Unresolved reference`，补一行后直接过）。

    ⚠️ **「持久」只在同一次会话内成立**：v7 开工时发现 `/opt/hypertoolbox-build` 整个没了，`/` 的 overlay upperdir 占用从 3.1 GB 掉回 7.2 MB——容器跨轮次把 `/` 的非基础层清掉了。所以跨轮次仍需从 `/data/workspace`（真正持久，但慢）重建一次环境；**同轮内 OOM / 编译失败重跑才是热的**。把 2 GB 的 Gradle 缓存打包到 `/data/workspace` 不可行，那个卷只剩约 226 MB 配额。可接受的做法是：同轮内绝不删目录，跨轮次认一次重建成本（约 1 分钟），别再每轮换 `hbN` 新目录把缓存全丢掉。

    注意：常驻 daemon 会占约 1.2 GB 匿名内存，长时间不编译就按 PID 清掉，别用 `pkill -f GradleDaemon`（命令行自匹配会把 shell 自己也杀掉）。

16. **v8 两个编译错误，都是 API 签名想当然**：① `@Volatile` 不能标在局部变量上（Kotlin 只允许属性/幕后字段），安装结果那四个变量改成普通 `var`——`CountDownLatch.countDown()` 的写对 `await()` 之后的读本来就有 happens-before，不需要 volatile；② 以为 `setUserControlDisabledPackages()` 返回包列表 `joinToString()`，实际 AOSP 返回的是 **boolean**，改成直接打印返回值。另外 `/opt` 跨轮次确实又被清空了（overlay upperdir 回到 7.2 MB），按 README 第 15 条重建一次约 1 分钟，同轮内后续重跑仍是热的（两次失败重跑都在 1 分钟内出结果）。


17. **构建目录跨轮会被清空**：`/var/tmp/hypertoolbox-build`（早期）和 `/opt/htbNN`（高速盘 overlay2 副本）都可能在沙盒重启后消失，工具链副本跟着没；**母本始终是 `/data/workspace/HyperToolbox` + `/data/workspace/tools/`**，每轮按「复制到高速盘 → 编译」重建即可，别以为上次还在。
18. **`nohup ... &` 必然报工具超时，但编译其实已经起来了**：日志重定向到文件也挡不住 shell 子进程持有 stdout 导致的 TimeoutError。正确做法是**短轮询（60~90s）读 `build.log`**，不要重试启动（会起两个 daemon 抢内存）。另外**长 `sleep` 轮询会触发 502 并可能连带重启沙盒清空 `/opt`**，「502 把整批命令吞了」时改分步小命令。
19. **版本号别再手写**：v40 漏 +1 的教训见 v41 章节；出包后必须用 `aapt2 dump badging` 核对 versionCode/versionName 相较上一版确实变了，只认落盘产物，不认 `BUILD SUCCESSFUL` 文字。

## 安全边界（请认真看）

- **Shizuku 授权 = 把 ADB shell 交出去**：能强停、清数据、隐藏包、改设置、读 logcat。只授权给可信应用，用完关掉无线调试。开机后是否要重新配对取决于启动方式：常驻 `adb tcpip 5555` / root 启动可免配对；默认的图形「无线调试」开关重启会关、端口随机，才需要重新走配对码——不是「设计上必须重来」。
- **Dhizuku / Device Owner = 交出整机或工作资料管理权**：密码策略、应用安装卸载、擦除、网络、账号、用户限制都在里面。不要给来路不明的「全能工具」。
- **通知使用权 = 能读到所有通知的正文**：包括验证码和聊天预览。本工程只把内容留在内存环形缓冲里，不写文件、不联网、不上传；取消 / 延后通知标了高风险或危险，UI 会二次确认。别把通知使用权给来路不明的工具。
- **GMS 定位分辨率**：`LocationSettingsRequest` 依赖设备装有 Google Play 服务；无 GMS 时会自动降级成打开位置设置页，执行结果里会如实写明。
- **root 不是万能**：UID 0 绕不过 SELinux 的域判定；`setenforce 0`、改防火墙、重启、擦除都标了「危险」，UI 会二次确认。
- 工程不含任何自动点击开发者选项、自动配对无线调试、自动授权无障碍的逻辑——那类「无感提权」是高风险反模式。
- 只在你自己拥有、可恢复的设备上测试。短信 / 联系人 / 日历 / 通话记录相关条目只是演示 ContentProvider 调用路径，需要相应运行时权限，且不应读取他人数据。

## 加新功能只要一行

```kotlin
cap("my.new.thing", "网络与连接", "我的新开关", "说明",
    SHELL, risk = Risk.MEDIUM,
    params = listOf(ps("value", "值", "1")),
    cmd = { "cmd my_service set ${V(it)}" },
    note = "取决于版本/厂商 ROM")
```

加完能力库、应用页、终端、日志、身份降级全部自动生效，不用写页面。
