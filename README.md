# SilentCam (SysMonitor)

一款极简、无第三方依赖的 Android 后台拍照/录像工具（纯 Java + Android SDK 原生 Camera2 / MediaRecorder 实现，APK 体积仅约 16 KB）。

> **安装包下载（v1.2 原始编译归档）**
>
> - **仓库直链**：[`release/SysMonitor-v1.2.apk`](release/SysMonitor-v1.2.apk)
> - **SHA-256 校验**：见 [`release/SHA256SUMS.txt`](release/SHA256SUMS.txt)
> - **包名 / 版本**：`com.silent.cam` · `v1.2`（`versionCode = 3`）
> - **SDK 要求**：`minSdkVersion = 26`（Android 8.0+），`targetSdkVersion = 29`

## 功能特性

- **极简轻量**：零第三方库、零网络权限（无 `INTERNET` 权限），纯本地离线运行。
- **前台服务后台采集**（`CamService`）：
  - 基于 Camera2 API，自动匹配前后摄分辨率，采用 JPEG + YUV 双流配置兼容常见 HAL 限制。
  - 录像支持 H.264 + AAC（MP4，30fps，8Mbps），无麦克风权限时自动降级为纯视频录制。
  - 支持手动切换启停（再点一次停止并保存）或指定录制定时秒数自动停止。
- **多种触发方式**：
  - **应用主界面（`MainActivity`）**：4 个快捷按钮分别对应前摄拍照（`Check A1`）、后摄拍照（`Check A2`）、前摄录像（`Sync B1`）、后摄录像（`Sync B2`）。
  - **下拉快捷磁贴（`RecTileService`）**：支持在系统快捷设置栏一键切换开始/停止录像，状态同步显示。
  - **广播 / ADB 指令触发（`CmdReceiver`）**：支持通过 `am broadcast` 指定动作、摄像头方向与录制时长。

## 项目结构

```text
.
├── AndroidManifest.xml                # 应用清单（权限与组件声明）
├── build.sh                           # 一键命令行编译、对齐与签名脚本
├── release/
│   ├── SysMonitor-v1.2.apk            # 原始构建归档安装包（~16.4 KB）
│   └── SHA256SUMS.txt                 # SHA-256 校验文件
├── res/
│   └── values/strings.xml             # 应用名称资源
└── src/com/silent/cam/
    ├── MainActivity.java              # 极简控制界面
    ├── CamService.java                # 前台服务：Camera2 拍照与 MediaRecorder 录像
    ├── RecTileService.java            # 下拉通知栏 Quick Settings 磁贴
    └── CmdReceiver.java               # 广播触发接收器
```

## 安装与使用

### 1. 安装与授权

```bash
adb install release/SysMonitor-v1.2.apk

# 授予必要权限
adb shell pm grant com.silent.cam android.permission.CAMERA
adb shell pm grant com.silent.cam android.permission.RECORD_AUDIO
adb shell pm grant com.silent.cam android.permission.WRITE_EXTERNAL_STORAGE
adb shell pm grant com.silent.cam android.permission.READ_EXTERNAL_STORAGE
```

### 2. 输出文件位置

拍摄结果保存在本机存储：

- 照片：`/sdcard/DCIM/Camera/.syscache/a/IMG_yyyyMMdd_HHmmss.jpg`
- 视频：`/sdcard/DCIM/Camera/.syscache/b/VID_yyyyMMdd_HHmmss.mp4`

### 3. 通过广播 / ADB 触发

```bash
# 前摄拍照
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action photo --es facing front

# 后摄录像 10 秒自动停止
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action video --es facing back --ei seconds 10

# 手动模式录像（seconds=0 表示持续录制，再次触发停止）
adb shell am broadcast -n com.silent.cam/.CmdReceiver \
  --es action video --es facing front --ei seconds 0
```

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

## v1.2 归档包校验信息

- **文件**：`release/SysMonitor-v1.2.apk`（16,775 bytes）
- **APK SHA-256**：`2f670705fcb10ba817b16099e31d4a334d40fa28a3c3012d5cc7f599e92a42b7`
- **签名证书 DN**：`CN=SilentCam, O=Local`
- **签名证书 SHA-256**：`fb3beebb4d3cf4e4bb35efdfe97f97fa247d9a90607adc179e43e4d42d6e690c`

## 免责声明

本项目仅供个人设备合法授权场景下的技术学习与交流研究使用。请严格遵守所在国家与地区的法律法规及隐私保护规范，严禁用于任何未经授权的偷拍、窃听或侵犯他人隐私的行为。

## License

[MIT License](LICENSE)
