# Project Amadeus Android

<img src="app/src/main/res/drawable-nodpi/amadeus_logo_colored.webp" alt="Amadeus Logo" width="220">

这是 Project Amadeus 的 Android 客户端。手机显示红莉栖 Live2D，并提供文字、相机和麦克风输入。配对后，由 [ProjectAmadeus 电脑服务](https://github.com/Tachibana-Rui/ProjectAmadeus) 处理对话、图像理解、语音识别和角色语音。

## 主要功能

- **连接电脑**。扫描网页生成的二维码，或输入 4 位配对码。支持手机可达的 IPv4 和 IPv6 HTTPS 地址。
- **对话和附件**。在手机上和角色聊天、语音输入，拍照或发送图片。导入视频后，Amadeus 会选取画面供模型理解。
- **语音和视频通话**。在手机上发起并接听角色语音。开启视频时，电脑网页可以同步查看手机摄像头。
- **手机工具与屏幕操作**。按需设置闹钟、访问日历、短信和通话记录。启用屏幕操作后，可以让 Amadeus 查看并操作指定 App。

## 界面截图

示例对话和手机功能设置，拍摄自实际运行的 Android 客户端。

<table>
  <tr><th>对话与 Live2D</th><th>手机功能设置</th></tr>
  <tr>
    <td valign="top"><img src="docs/screenshots/android-chat.png" width="340" alt="Android 上的示例对话和红莉栖 Live2D"></td>
    <td valign="top"><img src="docs/screenshots/android-tools.png" width="340" alt="Android 上独立启用手机工具和屏幕操作的设置页"></td>
  </tr>
</table>

## 安装和连接

先部署电脑服务，并在电脑上安装语音和检索模型。手机需要能访问服务的 HTTPS 地址，证书须受 Android 信任。[电脑端模型下载](https://github.com/Tachibana-Rui/ProjectAmadeus/blob/main/docs/MODEL_DOWNLOADS.md) · [AI 编程工具部署说明](https://github.com/Tachibana-Rui/ProjectAmadeus/blob/main/docs/DEPLOYMENT_AI.md)

1. 安装 [发布页的 APK](https://github.com/Tachibana-Rui/ProjectAmadeus_Android/releases/latest)，手机需 Android 8.0 或更新版本。
2. 在 PC 网页打开「设置 → 连接 → Android 设备」，生成二维码。在 App 里点「扫码连接」。也可手动输入服务器地址和 4 位配对码，再在 PC 上确认。
3. 配对后可聊天、发送图片或视频，也可以从电话菜单发起语音或视频通话。

## 使用手机功能

在「设置 → 连接 → 手机功能」开启「使用手机工具」和「操作手机屏幕」，两项可独立开启并会记住状态。闹钟、日历等操作按提示确认。屏幕操作需要 Android 14+ 和 Amadeus 无障碍服务。发送任务后选择目标 App，随时可点「停止 Amadeus」。

## 从源码构建

安装 JDK 17 和 Android SDK 35。运行 `./gradlew assembleDebug`，Windows 使用 `.\gradlew.bat assembleDebug`。APK 在 `app/build/outputs/apk/debug/`。
