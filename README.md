# RemoteBy — 手机端 VNC + RDP + SSH 工具（Material Design 3）

<div align="center">

[![GitHub 仓库](https://img.shields.io/badge/GitHub-源码与下载-181717?style=for-the-badge&logo=github&logoColor=white)](https://github.com/hdiw666/RemoteBy)
[![Gitee 仓库](https://img.shields.io/badge/Gitee-国内镜像-C71D36?style=for-the-badge&logoColor=white)](https://gitee.com/hdiw666/RemoteBy)

![AI 生成水印](https://img.shields.io/badge/AI%20Generated-Tencent%20Hunyuan-7B68EE?style=for-the-badge)

</div>

一款 Android 原生 App：手机作为 **VNC 客户端（主控端）** 连接并操控远程桌面，新增 **RDP 远程桌面（Windows RDP）**，同时提供 **SSH 交互式终端** 与 **SFTP 文件管理**。整体采用 Google Material Design 3 设计语言，支持动态取色（Android 12+）与深色/浅色模式。

> ✅ v1.3.3：修复 VNC 系统键盘输入法——按输入法组合状态区分「拼音组合中/已上屏」，避免逐字母误发与打断输入法；退格映射为远端 BackSpace，回车键映射为远端回车（KEY_RETURN）。中英文/数字输入、退格、回车均可用。
>
> ✅ v1.3.2：修复 VNC 隐藏输入框边框露出的问题（改用完全透明的 BasicTextField）。
>
> ✅ v1.3.1：改为**双 flavor 构建**——arm64 包 minSdk 23 且 so 不压缩（安装后省空间、加载快），v7a 包 minSdk 21 兼容 Android 5–7 老机；VNC 移除底部输入框，改为**「弹出输入法键盘」按钮**（折叠键盘时也可用，输入仍是即时发送）。
>
> ✅ v1.3.0：修复关于页版本号硬编码（改为读取 BuildConfig 动态版本）；**新增自动检查更新**（GitHub Releases API，发现新版本弹窗提示并跳转下载）；**minSdk 降到 21**（Android 5.0，VNC/RDP 运行库最低支持版本，v7a 老设备可安装）。
>
> ✅ v1.2.0：关于页新增 GitHub 仓库链接；VNC/SSH/RDP 会话页新增设置快捷按钮、主页设置入口去重；**新增「附近 VNC 设备」发现功能**（NSD/mDNS 扫描局域网 `_rfb._tcp` 服务，一键添加连接，移植自 AVNC）。
>
> ✅ 已通过 `./gradlew assembleDebug` **完整编译验证**。源码与预编译 APK 已发布到 GitHub：
> - 仓库：https://github.com/hdiw666/RemoteBy
> - 预编译版本（arm64 / v7a / universal 三个包）：https://github.com/hdiw666/RemoteBy/releases/latest
>
> ABI 支持：`arm64-v8a`（推荐）、`armeabi-v7a`（v7a 32 位），两套 native 库（VNC + RDP）均齐全。

---

## 一、功能概览

| 模块 | 能力 |
|------|------|
| **远程桌面（VNC）** | **已替换为 AVNC 的 native 内核（libvncclient，GPLv3）**：RFB 3.3/3.8、VNC Auth/TLS/VeNCrypt、Raw/CoRRE/Hextile/**ZRLE/Tight** 等多种编码，OpenGL ES 纹理渲染（高画质不卡）；触摸映射鼠标、长按右键、双指缩放；虚拟键盘（**简洁 / Win / Linux / Mac 四种布局**）、**组合快捷键独立菜单**、**键盘可折叠**、**VNC Viewer 风格鼠标菜单**、文本批量发送；**VNC over SSH 隧道**：连接可绑定一条已保存的 SSH 连接作跳板，经本地端口转发访问内网/本机 VNC 服务 |
| **远程桌面（RDP）** | **新增**：基于 FreeRDP 2.x native 内核（Apache-2.0），支持 NLA/TLS、用户名密码认证、图形管道（RFX）、鼠标/键盘输入、虚拟键盘；连接管理与 VNC/SSH 统一 |

| **SSH 终端** | JSch 交互式 Shell、ANSI/VT100 转义解析（SGR 颜色、256 色、**24 位真彩色**、**反显**、下划线、光标定位、清屏）、**增量 UTF-8 解码 + 内置 Nerd Font**（完美显示 zsh p10k 主题图标/powerline）、可切换终端字体、**Termux 风格虚拟键**（Esc/Ctrl/Alt/Tab/- /｜/~ + 方向键，Ctrl/Alt 为粘滞修饰键配合手机键盘输入组合键）、**输入即发送**（逐字符直发，回车执行） |
| **SSH 隧道** | **新增**：本地转发（手机端口→远端目标）、远程转发（远端端口→手机侧目标）、**动态 SOCKS5 代理**（自建轻量 SOCKS5 + direct-tcpip channel）；隧道 Tab 可视化增删/启停，配置随连接持久化 |
| **SFTP 文件管理** | 目录浏览、上传、下载（SAF 系统文件选择器）、新建目录、删除、排序（文件夹优先） |
| **连接管理** | 新建/编辑/删除连接，DataStore 持久化，VNC/SSH 分类展示 |
| **界面** | MD3 TopAppBar / NavigationBar / FAB / ElevatedCard / Dialog / Switch / Tab，自适应深色模式与动态配色 |
| **多语言** | 界面支持**简体中文 / English / 跟随系统**切换（设置页即时生效） |

## 二、技术栈

- **语言**：Kotlin 2.0.21
- **UI**：Jetpack Compose + Material3（Compose BOM 2024.11.00）
- **导航**：Navigation Compose 2.8.4
- **架构**：Composable + ViewModel（StateFlow）
- **存储**：DataStore Preferences + kotlinx.serialization
- **SSH/SFTP**：JSch（`com.github.mwiede:jsch:0.2.16`，维护分支，支持现代算法）
- **终端字体**：内置 JetBrains Mono Nerd Font / Meslo Nerd Font（OFL 许可，覆盖 p10k 所需 PUA 图标字形）、Noto Sans、Ubuntu Sans Mono（共 4 款可切换）
- **多语言**：`values/strings.xml`（中文默认）+ `values-en/strings.xml`（英文），SharedPreferences 保存语言偏好
- **构建**：Android Gradle Plugin 8.6.1 + Gradle Wrapper 8.7
- **SDK 要求**：compileSdk 35 / arm64 包 minSdk 23（so 不压缩、安装后省空间）/ v7a 与 universal 包 minSdk 21（Android 5.0，兼容老机）

## 三、目录结构

```
RemoteBy/
├── app/src/main/java/com/remoteby/app/
│   ├── MainActivity.kt                 # 入口，应用主题与导航
│   ├── data/
│   │   ├── ConnectionProfile.kt        # 连接配置数据模型
│   │   └── ConnectionRepository.kt     # DataStore 持久化
│   ├── vnc/
│   │   ├── RfbClient.kt                # VNC 门面（委托给开源内核，接口不变）
│   │   └── rfb/                        # 移植自 android-vnc-viewer (GPLv2)
│   │       ├── OpenSourceVncEngine.java # 协议循环 + 7 种编码解码器
│   │       ├── RfbProto.java            # RFB 握手/认证/输入（原样移植）
│   │       ├── DH.java / DesCipher.java # 认证加密
│   │       └── InStream / ZlibInStream / ColorModel* ...
│   │   ├── VncSurfaceView.kt           # SurfaceView 帧缓冲渲染 + 手势
│   │   └── VncViewModel.kt
│   ├── ssh/
│   │   ├── SshManager.kt               # JSch 会话与交互式 Shell
│   │   ├── TerminalEmulator.kt         # ANSI 终端模拟器
│   │   ├── SftpManager.kt              # SFTP 文件操作
│   │   └── SshViewModel.kt
│   └── ui/
│       ├── theme/                      # MD3 配色/排版/主题
│       ├── navigation/AppNavHost.kt    # 页面路由
│       └── screens/                    # 首页/VNC/SSH/SFTP/设置/连接编辑
├── app/src/main/res/                   # Manifest、主题、字符串、自适应图标
├── preview/index.html                  # MD3 高保真 Web 预览原型
├── gradle/wrapper/                     # Gradle Wrapper
├── local.properties                    # SDK 路径（本地环境）
└── README.md
```

## 四、编译指南（proot Ubuntu 环境）

### 1. 环境准备

```bash
# JDK 17（AGP 8.6 要求）
sudo apt install openjdk-17-jdk

# Android SDK：下载命令行工具并用 sdkmanager 安装
mkdir -p $HOME/android-sdk/cmdline-tools
wget https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -O /tmp/cmdtools.zip
unzip /tmp/cmdtools.zip -d $HOME/android-sdk/cmdline-tools
mv $HOME/android-sdk/cmdline-tools/cmdline-tools $HOME/android-sdk/cmdline-tools/latest

export ANDROID_HOME=$HOME/android-sdk
export PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"
```

### 2. 配置 SDK 路径

修改项目根目录的 `local.properties`：

```properties
sdk.dir=/你的/实际/sdk/路径
```

> 若你直接拷贝项目到 proot 环境，请删除旧的 `local.properties` 并重新生成，或编辑 `sdk.dir` 指向正确路径。

### 3. 编译

```bash
cd RemoteBy
./gradlew assembleDebug
# 启用 ABI split，同时产出三个包：
#   app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
#   app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk   (v7a)
#   app/build/outputs/apk/debug/app-universal-debug.apk
```

首次编译会下载 Gradle 8.7 与依赖，需要几分钟。国内网络可在 `settings.gradle.kts` 的仓库列表中保留腾讯云镜像（已配置）。

### 4. 安装到手机

```bash
# 64 位 ARM（推荐）
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
# 32 位 ARM（v7a）
adb install -r app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk
```

## 五、使用说明

1. 打开 App → 首页点击右下角 **「新建连接」**。
2. 选择类型：
   - **VNC**：填写名称、主机、端口（默认 5900）、VNC 密码 → 保存 → 点击卡片连接。
   - **SSH**：填写名称、主机、端口（默认 22）、用户名、密码（或私钥 PEM 内容）→ 保存 → 点击卡片进入终端。
3. VNC 页面：底部控制栏可切换 **三种输入模式**（选择后自动保存）：
   - **鼠标模式**（默认）：手指点哪，鼠标就到哪；单指按下并拖动 = 按住左键移动，长按 = 右键。
   - **触摸板模式**：手指滑动产生**相对位移**移动指针（不按键），轻点 = 左键单击，长按 = 右键。
   - **点击模式**：轻触某处 = 指针移动到该处并单击左键，拖动 = 平移画面，长按 = 右键。
   双指缩放画面，底部虚拟键盘**输入即发送**（无需点发送按钮，旁边的键为「空格」）。
4. SSH 页面：**终端** Tab **输入即发送**（逐字符直发到终端，按回车执行，无需点「执行」）；**文件** Tab 浏览目录、上传/下载/新建/删除；**隧道** Tab 管理 SSH 端口转发。
5. 设置页可切换深色模式、动态配色、终端字体、VNC 键盘布局、**图像质量（高分辨率显示不全时切换「流畅/省电」）**与界面语言（中/英）。

## 六、zsh + p10k 乱码修复说明

SSH 连接后若使用 zsh 的 PowerLevel10k 主题出现方框/乱码，按以下方式处理：

1. **终端字体**：进入「设置 → 终端字体」，选择 **Meslo Nerd Font**（p10k 官方推荐）或 **JetBrains Mono Nerd Font**。系统默认等宽字体不含图标字形，必然显示方框。
2. **自动修复的原理**：
   - 终端模拟器已改为**增量 UTF-8 解码**——p10k 的图标是 3 字节 UTF-8（PUA 区 U+E000–U+F8FF），旧实现逐字节转字符导致 1 个图标变 3 个乱码字符；
   - 新增 **24 位真彩色（38;2 / 48;2）** 与 **反显（SGR 7/27）** 支持，这是 p10k powerline 箭头背景着色的关键。
3. **服务端无需额外配置**：p10k 检测到终端支持 Nerd Font 后会自动启用图标；如仍显示 ascii 风格，可在服务器执行 `p10k configure` 重新选择图标模式。
4. **虚拟键盘**：
   - SSH 采用 Termux 风格虚拟键：`Esc / Ctrl / Alt / Tab / - / / / | / ~` + 方向键；`Ctrl`、`Alt` 是**粘滞修饰键**（点击高亮后，用手机软键盘输入字符即发送组合键，如 Ctrl 高亮后按 `c` 发送 Ctrl+C）。
   - VNC 键盘布局在设置页切换：**简洁 / Windows / Linux / macOS**，完整布局按 OS 显示对应修饰键（⌘/⊞/Alt/Option）；组合快捷键集中在键盘上方的「快捷键」菜单；键盘可用箭头按钮折叠。
   - VNC「鼠标」菜单提供 VNC Viewer 风格操作：先在画面上触摸定位，再点左键/中键/右键/滚轮/双击。

## 七、VNC 卡在“连接中”的修复

早期版本进入 VNC 后一直显示“正在连接”，根因在适配层而非协议内核：

- **漏写客户端版本消息**：`OpenSourceVncEngine.run()` 调用 `readVersionMsg()` 后没有调用 `writeVersionMsg()`，导致服务端等待客户端版本号、客户端等待服务端安全类型列表——双方互相等待死锁。已按原库正确顺序补上 `writeVersionMsg()`，并加入 UltraVNC（Ultra34）认证分支。
- **socket 无连接超时**：`RfbProto` 原来用 `new Socket()` 直连，网络不可达时永久阻塞。已改为 `connect(addr, 15000)`（15 秒连接超时）。

因此**无需更换内核**——移植的 android-vnc-viewer 协议栈本身是完好的，问题出在适配层调用顺序。若仍连不上，请确认服务端类型与 VNC 密码，并通过 logcat 查看 `VncEngine` 标签的日志。

## 八、图像质量与“显示不全 / OOM”修复

在 1920×1080 桌面（ZRLE 编码）下，早期版本会出现**画面显示不全**，根因是**内存溢出（OOM）**：

- **根因**：`publishFrame()` 在 7 个解码方法末尾都被调用（Hextile 甚至每 16 行调用一次），每次都执行 `frameBitmap.copy()` 新建一张 1920×1080 的 ARGB_8888 Bitmap（约 8.3MB）。一帧更新含几十个矩形时，瞬间分配几百 MB，触发 OOM；而异常被 catch 吞掉，表现就是“画面卡在旧帧 / 显示不全”。
- **修复**：
  1. **一帧一次发布**：移除所有解码方法内的 `publishFrame()`，改在主循环一个 FramebufferUpdate 的全部矩形解码完成后统一发布一次。
  2. **尺寸上限**：拒绝超过 1200 万像素的异常帧缓冲，防止恶意/错误服务端导致 OOM。
  3. **Bitmap 所有权收归绘制线程（关键）**：早期用两张 Bitmap 交替的双缓冲方案仍会在高帧率（尤其「高清」不限帧）下崩溃——RFB 线程对某张 Bitmap `setPixels` 的同时，SurfaceView 绘制线程可能正在 `drawBitmap` 同一张，属于 native 层并发读写，会触发 SIGSEGV 直接杀进程（Java 的 try/catch 拦不住），表现为**「画面能显示，但过一会闪退」**。现改为：引擎只维护 `int[] framePixels` 并递增 `frameSeq`（`FrameSource` 接口），**完全不持有 Bitmap**；SurfaceView 绘制线程独占一张 Bitmap，检测到 `frameSeq` 变化后自行 `setPixels` 再 `drawBitmap`。同一 Bitmap 全程只被一个线程访问，从根本上消除并发崩溃。
  4. **质量档位保留**：色深与帧率节流继续用于降低内存/CPU 压力。

### 图像质量档位（设置页 → 远程桌面 → 图像质量）

| 档位 | 帧率上限 | 适用 |
|------|---------|------|
| **高清** | 不限帧 | 小分辨率、追求画质 |
| **均衡**（默认） | 30 fps | 日常使用 |
| **流畅** | 20 fps | 高分辨率、低内存设备 |
| **省电** | 15 fps | 最省 CPU/电量 |

> 注：VNC 内核已切换为 AVNC native 引擎，渲染改为 OpenGL ES 纹理直传，不再经过上面的 Bitmap 双缓冲路径。质量档位现映射为 libvncclient 的 `imageQuality`（JPEG/Tight 压缩质量），高分屏低带宽时切到「流畅/省电」可显著降低流量。

## 九、AVNC 内核“能连上但黑屏”的修复

换用 AVNC native 内核后，出现 **状态显示已连接、但画面全黑**（原版 AVNC 同一服务端正常）。已核对：native so、`VncClient.kt`、shader、JNI 回调签名与原版逐字一致，问题不在内核，而在我移植时重写的渲染驱动层：

- **根因 1（主因）**：原版 Renderer 在 `onDrawFrame` 里**每帧**读取 `viewModel.client`；我最初用 `AndroidView.factory` 里的 `setEngine(vm.getEngine())` **一次性注入**。由于连接是异步的，factory 执行时 engine 还是 null，若后续重组未触发 `update`，renderer 的 client 始终为空 → `onDrawFrame` 直接 return → 黑屏。
  **修复**：改为 `setEngineProvider { vm.getEngine() }`，Renderer 每帧动态获取当前 engine/client，与原版一致。
- **根因 2**：帧缓冲尺寸通过 `LaunchedEffect` 异步传给 GL 视图，时序不当会导致尺寸一直为 0 而不绘制。**修复**：Renderer 每帧兜底从 engine 的 native 回调尺寸（`frameWidth/Height`）读取。
- **根因 3**：部分服务端握手后不主动推首帧。**修复**：连接成功后主动调用 `refreshFrameBuffer()` 请求首帧。
- **附加**：补上 GLSurfaceView 的 `onResume/onPause`（attach/detach 时），避免 Compose 导航返回后渲染线程停止；并在 `VncGlView` 首帧打印一条 `onDrawFrame` 诊断日志（engine/client/connected/尺寸），便于真机排查。
- **新增三种输入模式**（底部控制栏切换，自动保存）：鼠标 / 触摸板 / 点击，详见「使用步骤」第 3 条。

若真机仍黑屏，请抓取 logcat 中 `VncGlView` 与 `VncEngine` 标签的日志：
- `client=false` → engine 未注入；`connected=false` → 协议连接未成功；`fb=0x0` → 尺寸回调未到达。

## 十、已知限制与扩展方向

- **终端模拟器**为轻量实现，覆盖常见 ANSI 序列，但不包含完整 VT100/xterm 状态机（如复杂字符属性、鼠标协议）。
- **连接密码**目前以明文存入 DataStore，生产环境建议接入 Android Keystore（`androidx.security:security-crypto`）加密。
- **VNC 内核 = AVNC（GPLv3）**：`com.gaurav.avnc.*` 包与 `libnative-vnc.so` 来自 [AVNC](https://github.com/gujjwal00/avnc) v3.3.1（GPL-3.0-or-later），底层 libvncclient 静态链接了 libjpeg-turbo/wolfSSL/sshlib。**这是 GPLv3 组件，整个 App 分发须以 GPLv3 开源**，闭源/商业分发请评估合规。旧的纯 Java 内核（`com.remoteby.app.vnc.rfb`， GPLv2）保留在源码中但不再启用。
- **RDP 内核 = FreeRDP 2.x（Apache-2.0）**：`com.freerdp.freerdpcore.services.LibFreeRDP` 精简自 [FreeRDP](https://github.com/FreeRDP/FreeRDP) Android 端口，`libfreerdp*/winpr/ssl/crypto/avcodec` 等 so 取自 [aRDP](https://github.com/iiordanov/remote-desktop-clients)。当前仅启用基础连接 + 图形管道；音频重定向、剪贴板双向同步、网关、多屏等高级通道未接入。
- **ABI 限制**：因 FreeRDP native 库目前仅提供 arm64-v8a，本项目通过 `abiFilters` **只打包 arm64-v8a**。适配 64 位主流机型（含 Android 10）；x86/32 位设备不支持。
- **RDP 证书**：当前使用 `/cert-ignore`，未做严格主机/证书校验，仅适合可信局域网。
- **SFTP 下载**通过系统 SAF 选择保存位置大文件体验一般，可扩展为应用内下载队列 + 通知栏进度。
- 未实现会话级 SSH 密钥主机校验（当前 `StrictHostKeyChecking=no`），生产环境建议改为 known_hosts 校验。

## 十、界面预览

`preview/index.html` 是纯前端高保真原型，可直接用浏览器打开，点击手机内底部导航切换页面（首页 / VNC / SSH 终端 / SFTP / 设置），用于快速确认 MD3 视觉效果。

```bash
cd preview && python3 -m http.server 8899
# 浏览器打开 http://localhost:8899
```

---

## AI 生成水印（AI Watermark）

> 🤖 **AI 生成声明**：本文档及项目中的部分源码由人工智能助手 **腾讯混元（Tencent Hunyuan / Hy）** 辅助生成与撰写，并经项目作者审阅、修改与测试后发布。保留此水印标记，用于标明内容中包含 AI 参与创作的部分。

---

**License**：仅供学习交流。
