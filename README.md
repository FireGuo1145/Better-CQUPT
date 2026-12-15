# Better CQUPT

面向重庆邮电大学的 Android 校园应用。客户端使用 Kotlin、Jetpack Compose 和 Miuix，服务端使用 Go 与 SQLite。Android 工程可独立构建。

## 使用方式

- **校方直连**使用 7 位统一认证码和 10 位学号。可查看课表、添加本地待办和设置课前提醒。仅在开启“在本机记住账号”后保存登录信息。
- **风梨通行证**通过系统浏览器授权，首次使用需要绑定校方账号。支持云端待办、好友申请、临时会话和群聊。课表内的空课时可打开“没课约”。
- **课表**可在周视图和列表之间切换，左右滑动切换教学周，点击课程查看时间、地点及冲突。提醒根据上海时区生成，最多排程未来 14 天内的 80 项课程和待办。
- **界面**使用 Miuix 固定底部导航栏，明暗主题跟随系统。在「我的 → 关于」可查看应用版本、系统应用信息和开源许可。

## 安装与升级

应用包名为 `cn.edu.cqupt.better`。如果设备上安装了旧包名的版本，两个应用会并存。请在卸载旧版前备份本地待办和聊天记录。

首次启动需要重新登录，登录信息由 Android Keystore 保护。云端资料、待办及服务器仍保留的消息可重新获取。本地数据不会自动迁移。

## 开发与验证

用 Android Studio 打开 `android/`，或配置好 JDK 17 和 Android SDK 后使用 Gradle Wrapper。SDK 需要 Platform 37（`platforms;android-37.0`）和 Build Tools 36.0.0，最低系统为 Android 7.0（API 24）。本地 SDK 可用 `ANDROID_HOME` 或未纳入版本控制的 `android/local.properties` 指定。

```powershell
Set-Location android
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

macOS 和 Linux 使用 `sh ./gradlew`。调试包生成在 `android/app/build/outputs/apk/debug/app-debug.apk`。默认构建连接正式服务。

### 在 Android 模拟器中使用假数据

可选的本地样例服务只依赖 Node.js 内置模块，只监听 `127.0.0.1`，数据保存在内存中。在仓库根目录运行以下命令，保持终端打开。

```powershell
node tools/dev-server.mjs
```

在第二个终端从仓库根目录构建和安装调试包。以下命令适用于只连接一台测试设备的情况。用 ADB 反向端口转发访问本机服务，Android 17 模拟器也可使用。

```powershell
adb reverse tcp:18765 tcp:18765
Set-Location android
.\gradlew.bat :app:installDebug "-PapiBaseUrl=http://127.0.0.1:18765"
```

可以用示例认证码 `1234567` 和学号 `2023000001` 直连。要验证通行证流程，可在模拟器浏览器中点击返回应用的链接，或在只连接一台测试模拟器时用以下命令触发示例回调。

```powershell
adb shell am start -a android.intent.action.VIEW -d "bettercqupt://auth/callback?ticket=mock-ticket" cn.edu.cqupt.better
```

调试地址仅接受 `127.0.0.1` 或模拟器的 `10.0.2.2` 和显式端口。Release 始终使用正式 HTTPS 地址。模拟服务仅供本地联调，请使用虚拟账号。用 `mock-unbound` 替换示例回调中的 `mock-ticket` 可测试首次绑定。测试完毕用 `adb reverse --remove tcp:18765` 取消转发。

## Release 和 GitHub Actions

[Android 工作流](.github/workflows/android.yml) 在推送 `main` 或手动触发时执行单元测试、Lint 和 Debug 构建。为接续旧版 `1.0.48`（版本码 49），新仓库第 1 次运行使用 `1.0.49`（版本码 50），之后随运行编号递增。

配置以下四项签名信息后，工作流还会生成 Release APK，校验签名、包名和版本后上传 APK 和 `version.json`。四项均未配置时跳过发布，配置不完整或签名无效时构建失败。

| GitHub Actions 密钥 | 用途 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 原有签名证书库的 Base64 内容 |
| `ANDROID_KEYSTORE_PASSWORD` | 证书库密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名 |
| `ANDROID_KEY_PASSWORD` | 密钥密码 |

本地发布需将 `ANDROID_KEYSTORE_PATH` 设为同一证书库的绝对路径，并提供表中后三个环境变量。缺少签名信息会阻止发布。请离线保存证书和密钥，勿提交到仓库。

```powershell
Set-Location android
.\gradlew.bat :app:assembleRelease
```

制品路径为 `android/app/build/outputs/apk/release/app-release.apk`。

## 代码入口

- [Android 客户端](android/app/src/main/kotlin/cn/edu/cqupt/better/) 的 `MainActivity.kt` 处理启动和授权回调，`data/` 负责接口与存储，`ui/` 负责 Miuix 页面和交互。
- [Android 依赖版本](android/gradle/libs.versions.toml) 与 [构建配置](android/app/build.gradle.kts) 统一维护 SDK、编译插件、依赖及签名。
- [Go 服务端](server/README.md) 提供账号、课表、待办、消息和管理后台。可在 `server/` 运行 `go test ./...`。
- [图标生成脚本](tools/generate-icons.py) 使用 Python 3 和 ImageMagick 更新 `assets/` 和 Android 各密度图标，普通构建无需执行。
