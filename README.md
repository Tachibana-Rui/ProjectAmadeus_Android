# Project Amadeus Android

先部署 [ProjectAmadeus 电脑服务](https://github.com/Tachibana-Rui/ProjectAmadeus)。手机需要能访问服务的 HTTPS 地址，证书须受 Android 信任。

## 安装和连接

1. 安装 [发布页的 APK](https://github.com/Tachibana-Rui/ProjectAmadeus_Android/releases/latest)，手机需 Android 8.0 或更新版本。
2. 在 PC 网页打开「设置 → 连接 → Android 设备」，生成二维码。在 App 里点「扫码连接」。也可手动输入服务器地址和 4 位配对码，再在 PC 上确认。
3. 配对后可聊天、发送图片或视频，也可以从电话菜单发起语音或视频通话。

## 使用手机功能

在「设置 → 连接 → 手机功能」开启「使用手机工具」和「操作手机屏幕」，两项可独立开启并会记住状态。闹钟、日历等操作按提示确认。屏幕操作需要 Android 14+ 和 Amadeus 无障碍服务。发送任务后选择目标 App，随时可点「停止 Amadeus」。

## 从源码构建

安装 JDK 17 和 Android SDK 35。运行 `./gradlew assembleDebug`，Windows 使用 `.\gradlew.bat assembleDebug`。APK 在 `app/build/outputs/apk/debug/`。
