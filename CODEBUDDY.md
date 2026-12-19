# RemoteBy — 项目上下文（给 AI / WorkBuddy 项目模式）

> 本文件是项目级记忆，WorkBuddy / CodeBuddy 打开本项目时会自动读取。
> 面向人类用户的介绍见 [README.md](README.md)，更新日志见 [CHANGELOG.md](CHANGELOG.md)，
> 完整开发文档见 [docs/INDEX.md](docs/INDEX.md)（本文件末尾已 `@` 导入）。

## 一句话定位

Android 原生 Material 3 远程控制 App，手机端同时作为 **VNC 客户端 / RDP 客户端 / SSH+SFTP 终端 / Moonlight-Sunshine 游戏串流接收端 / SSH MCP 服务端**。当前版本 **v1.5.5fix1（versionCode 28）**，GPL-3.0-or-later 开源。

> 版本命名约定：**bug 修复**用 `x.y.zfixN`（versionCode 递增），**小功能更新**用 `x.y.(z+1)`，**大功能更新**用 `x.(y+1).0`。

## 接手前必须知道的 5 件事

1. **这是 AI 辅助生成的真实可运行项目**，不是 demo。改代码前先看 [docs/03-构建与发布.md](docs/03-构建与发布.md) 确认编译/签名/发布流程，改完必须三 ABI 编译通过再交付。
2. **VNC 内核是 AVNC（GPLv3）+ libvncclient native so**，RDP 内核是 FreeRDP 2.x，串流内核是 moonlight-common-c（JNI）。这些 native 库在 `app/src/main/jniLibs/`，**不要删改 so**，否则四个功能全废。旧的纯 Java VNC 内核保留在 `com.remoteby.app.vnc.rfb` 但**已不启用**。
3. **串流（Stream）与 RDP 尚未真机完整测试**——这是已知状态，不是 bug。用户反馈相关问题时优先怀疑未验证的 native 路径，并让用户导出日志。
4. **严禁硬编码面向用户的文案（2026-12-13 用户明确要求，适用于今后所有代码）**：静态 UI 一律 `stringResource(R.string.xxx)`（`values/strings.xml` + `values-en/strings.xml` 两个文件都要加，键名一致）；运行时状态/错误消息（如连接提示）一律 `L10n.pick(中文, English)`。注释、日志（`AppLogger` / `Log.x`）不属于 UI 文案，可保留中文。**任何面向上屏的文本都不得直接写字符串字面量**，详见 [docs/06-本地化指南.md](docs/06-本地化指南.md)。提交前执行本地化检查命令确认零遗漏。
5. **发布 = 编译三 ABI → 更新 CHANGELOG/版本号 → git commit + tag → 推 GitHub → 建 GitHub Release 上传 APK**。主仓库**不内嵌 `releases/`**（仅本地中转）；APK 走 GitHub Releases 附件 + Gitee 独立仓库 `RemoteBy-Releases`，CI 自动镜像代码并同步 APK。debug keystore 签名（CN=Android Debug），可覆盖安装。详见 [docs/03](docs/03-构建与发布.md)。

## 常用命令

```bash
# 三 ABI 编译（必须用 --no-parallel，否则偶发 dex merge 失败）
./gradlew :app:assembleArm64Debug :app:assembleV7aDebug :app:assembleUniversalDebug --no-parallel

# 产物路径
app/build/outputs/apk/arm64/debug/app-arm64-debug.apk
app/build/outputs/apk/v7a/debug/app-v7a-debug.apk
app/build/outputs/apk/universal/debug/app-universal-debug.apk

# 签名验证（SHA-256 应与实际 keystore 一致，当前 8bbd4bbe...）
/opt/android-sdk/build-tools/35.0.0/apksigner verify --print-certs releases/RemoteBy-v1.4.6-arm64-v8a.apk
```

## 技术栈速查

Kotlin 2.0.21 · Jetpack Compose + Material3（BOM 2024.11.00）· Navigation Compose 2.8.4 · DataStore Preferences · JSch 0.2.16 · AGP 8.6.1 / Gradle 8.7 · compileSdk 35 · Kotlin + Java + C/C++(JNI)。

## 代码约定

- 包名根：`com.remoteby.app`。移植/第三方代码保留原包名（`com.gaurav.avnc`、`com.freerdp`、`com.limelight`）。
- Composable + ViewModel(StateFlow) 架构，无 Hilt/DI，手动构造 ViewModel。
- 所有连接配置/设置持久化在 DataStore（`ConnectionRepository`）。
- 日志统一走 `AppLogger`，诊断日志由设置项 `sshDebugLog` 控制。
- 改 UI 文案必须中英双份；字符串键名两文件保持一致。

## 文档索引

详见下方导入的 `docs/INDEX.md`，按主题挑选阅读：

@docs/INDEX.md
