# SilentCam (SysMonitor)

一款极简、无第三方依赖的 Android 后台拍照/分段循环录像工具（纯 Java + Android SDK 原生 Camera2 / MediaRecorder 实现，APK 体积仅约 28 KB）。

> **安装包下载**
>
> - **最新版本（v1.3.1 · 修复首次安装无权限时按钮无反应、增加自动弹窗申请权限与 Android 14 存储兼容）**：
>   - GitHub Releases：[v1.3.1 Release](https://github.com/jun945/silentcam/releases/tag/v1.3.1) · [`SysMonitor-v1.3.1.apk`](https://github.com/jun945/silentcam/releases/download/v1.3.1/SysMonitor-v1.3.1.apk)
>   - 仓库直链：[`release/SysMonitor-v1.3.1.apk`](release/SysMonitor-v1.3.1.apk)
> - **历史版本**：[`v1.3`](release/SysMonitor-v1.3.apk) · [`v1.2`](release/SysMonitor-v1.2.apk)
> - **SHA-256 校验**：见 [`release/SHA256SUMS.txt`](release/SHA256SUMS.txt)
> - **包名 / 版本**：`com.silent.cam` · `v1.3.1`（`versionCode = 5`）
> - **SDK 要求**：`minSdkVersion = 26`（Android 8.0+），`targetSdkVersion = 29`
>
> **升级提示**：若设备已安装 `v1.2` 或 `v1.3`，请先卸载旧版再安装 `v1.3.1`（后续版本将复用本地签名密钥，支持直接覆盖安装）。

## 功能特性

- **极简轻量**：零第三方库、零网络权限（无 `INTERNET` 权限），纯本地离线运行。
- **分段循环录制（v1.3 新增）**：
  - 按设定分段时长（默认 `180` 秒，支持 `15` ~ `3600` 秒）自动切分并安全落盘（每次切分正确写入 MP4 `moov` 索引），即使意外中断也能保证已完成的旧片段全部可正常播放。
  - 基于 Camera2 + MediaRecorder（H.264 + AAC，30fps，8Mbps），无麦克风权限时自动降级为纯视频录制。
- **存储空间配额与自动滚动清理（v1.3 新增）**：
  - 支持在界面或广播参数中自定义录像存储上限（默认 `500 MB`，支持 `50 MB` ~ `204800 MB`，设 `0` 为不限配额）。
  - **新分段开始前**：自动预留下一分段所需空间，按时间从旧到新删除已完成的旧视频（绝不删除当前正在写入的文件）。
  - **录制中每 10 秒巡检**：目录占用达到上限 **90%** 或设备物理剩余空间低于 **100 MB** 时，立即滚动删除最旧片段直至回落到上限 **75%** 以下；若单个分段体积逼近上限 80%，提前切分。
- **锁屏与后台清退抗中断（v1.3 增强）**：
  - 录制期间持有 `PARTIAL_WAKE_LOCK`，避免息屏/锁屏休眠导致录停或计时漂移。
  - `CamService` 配置 `android:stopWithTask="false"` + `START_STICKY` + 持久化录制状态（`SharedPreferences`），划掉最近任务卡片不会停止前台服务；进程被系统内存回收后支持自动恢复循环录制。
  - 覆写 `onTaskRemoved()` 与 `onDestroy()`：系统销毁服务前先优雅 `mr.stop()` 保存当前片段（避免 MP4 损坏），并在开启“自动续录”时通过 `AlarmManager` 调度重启看门狗尝试拉起续录；摄像头异常断开时自动 3 秒重连。
- **多种触发方式**：
  - **主界面（`MainActivity`）**：显示实时状态/已用容量/片段数，提供前/后摄拍照、前/后摄循环录像、停止录制、容量上限与分段时长配置、手动立即清理。
  - **下拉快捷磁贴（`RecTileService`）**：系统快捷设置栏一键启停循环录像。
  - **广播 / ADB 指令（`CmdReceiver`）**：支持脚本或自动化工具远程/定时控制。

## 项目结构

```text
.
├── AndroidManifest.xml                # 应用清单（权限、stopWithTask=false 等声明）
├── build.sh                           # 一键命令行编译、对齐与签名脚本
├── release/
│   ├── SysMonitor-v1.3.apk            # v1.3 发布安装包（~28.4 KB）
│   ├── SysMonitor-v1.2.apk            # v1.2 原始归档安装包（~16.4 KB）
│   └── SHA256SUMS.txt                 # SHA-256 校验文件
├── res/
│   └── values/strings.xml             # 应用名称资源
└── src/com/silent/cam/
    ├── MainActivity.java              # 控制界面与容量/分段设置面板
    ├── CamService.java                # 前台服务：分段循环录制、配额清理、WakeLock 与重启恢复
    ├── RecTileService.java            # 下拉通知栏 Quick Settings 磁贴
    └── CmdReceiver.java               # 广播触发与看门狗续录接收器
```

## 安装与使用

### 1. 安装与授权

```bash
# 若曾安装 v1.2，先卸载：adb uninstall com.silent.cam
adb install release/SysMonitor-v1.3.apk

# 授予必要权限
adb shell pm grant com.silent.cam android.permission.CAMERA
adb shell pm grant com.silent.cam android.permission.RECORD_AUDIO
adb shell pm grant com.silent.cam android.permission.WRITE_EXTERNAL_STORAGE
adb shell pm grant com.silent.cam android.permission.READ_EXTERNAL_STORAGE
```

### 2. 输出文件位置

- 照片：`/sdcard/DCIM/Camera/.syscache/a/IMG_yyyyMMdd_HHmmss.jpg`
- 循环视频：`/sdcard/DCIM/Camera/.syscache/b/VID_yyyyMMdd_HHmmss.mp4`

### 3. 通过广播 / ADB 触发

```bash
# 启动后摄无限循环录像（设置容量上限 1024MB、每段 120 秒）
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action video --es facing back --ei seconds 0 --ei max_mb 1024 --ei segment 120

# 停止循环录像（同时清除自动续录标记）
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action stop

# 前摄拍照
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action photo --es facing front

# 手动触发一次旧视频配额清理
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action prune
```

### 4. 系统保活说明（Android 系统限制边界）

`v1.3` 已在 Android 公开规范允许的范围内做了完整的抗清退与分段防损坏优化，但请注意 Android 系统底层机制边界：
- **普通划卡 / 内存回收 / 锁屏**：`stopWithTask="false"` + `START_STICKY` + `PARTIAL_WAKE_LOCK` + `AlarmManager` 续录看门狗可保持持续循环录制或自动拉起恢复。
- **国产 ROM 强力清理 / `Force Stop`（强行停止）**：若系统执行了 `am force-stop`，Android 会把应用置为 `stopped` 状态并拦截所有广播、闹钟和 `START_STICKY` 重启；同时 Android 11+ 对纯后台静默拉起摄像头存在系统级限制。
- **推荐系统配置**：在最近任务中将 `SysMonitor` 加锁，在系统设置中开启 **允许完全后台运行 / 自启动 / 电池优化设为无限制**，并关闭国产系统的“应用速冻 / 墓碑”。

## 从源码构建

无需 Gradle 或 Android Studio，只需安装 JDK、`aapt`、`d8`（或 `dx`）、`zipalign`、`apksigner` 及任意版本 `android.jar`（推荐 API 34）：

```bash
chmod +x build.sh
./build.sh
```

默认输出到 `build/SysMonitor.apk`，如未指定签名库会自动在 `build/debug.keystore` 生成本地签名密钥。自定义签名可通过环境变量传入：

```bash
ANDROID_JAR=/path/to/android.jar \
KEYSTORE=/path/to/my.keystore \
KEY_ALIAS=myalias \
KEY_PASS=mypassword \
./build.sh
```

## 校验信息

| 版本 | versionCode | 文件 | 体积 | APK SHA-256 |
| --- | --- | --- | --- | --- |
| **v1.3.1** | **5** | `release/SysMonitor-v1.3.1.apk` | 29,069 B | `a69fd050cd0a134cc5728947683729100e126117c84fc2fe4627149f58047491` |
| v1.3 | 4 | `release/SysMonitor-v1.3.apk` | 29,069 B | `eaaaa650c8cc6fafef8b339b1019ab2cbc3af1c05bec0860cfc43ec25300d9d6` |
| v1.2 | 3 | `release/SysMonitor-v1.2.apk` | 16,775 B | `2f670705fcb10ba817b16099e31d4a334d40fa28a3c3012d5cc7f599e92a42b7` |

## 免责声明

本项目仅供个人设备合法授权场景下的技术学习与交流研究使用。请严格遵守所在国家与地区的法律法规及隐私保护规范，严禁用于任何未经授权的偷拍、窃听或侵犯他人隐私的行为。

## License

[MIT License](LICENSE)
