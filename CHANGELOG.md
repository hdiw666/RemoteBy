# 更新日志（Changelog）

本项目版本变更记录。预编译 APK 下载地址：[GitHub releases/](https://github.com/hdiw666/RemoteBy/tree/main/releases) · [Gitee releases/](https://gitee.com/hdiw666/RemoteBy/tree/master/releases)

---

## v1.4.0（versionCode 13）

- **新增 Moonlight / Sunshine 游戏串流接收**（重大功能）：可连接 Sunshine / GeForce Experience 主机，PIN 配对、应用列表、H.264/HEVC 硬解、音频、触摸转鼠标与虚拟键回传。基于 GPLv3 的 moonlight-common-c 核心（已交叉编译 arm64 / armeabi-v7a），与本项目许可证兼容。
  - 主页新增「串流」分类标签；新增连接时可选「串流」类型（HTTPS 端口默认 47989）。
  - 串流主机证书本地保存，配对一次后免重复配对；三档画质（流畅/均衡/高清）。
- **修复 SSH 顶栏状态「已连接」在英文模式下未翻译**：状态文案改为按连接状态走字符串资源本地化。
- **优化 SSH 终端字号自适应**：目标列数由固定 80 列改为竖屏约 40 列（平板 80 列），字号上限提高到 20sp，手机上字符更饱满、右侧留白减少。

## v1.3.8（versionCode 12）

- **SSH 同一连接可开多个终端**：新建标签不再被去重拦截（原逻辑遇到已存在的连接会切回旧标签，表现为"新建失败"）；同一连接可开多个独立会话，标签名自动加序号区分。
- **主页分类标签支持左右滑动切换**（全部 / VNC / SSH / RDP），点击标签与滑动手势双向联动。
- **SSH 会话标签改为胶囊形**圆角样式，选中态更清晰。
- **SSH 终端字号自适应屏幕**：按屏宽以约 80 列推算字号（11–18sp），行高按 1.25 倍，不同尺寸屏幕显示比例一致。
- **补全英文国际化**：此前 VNC/RDP/SSH/首页/设置/日志诊断/触摸板等界面大量硬编码中文未随语言切换，现已全部提取为字符串资源并提供英文翻译。

## v1.3.7（versionCode 11）

- **修复 SSH 报“连接配置不存在”导致连不上**：连接列表由 DataStore 异步加载，原逻辑只在导航 ID 变化时尝试打开会话，配置尚未加载完成时就误判为不存在；改为按实际加载到的配置触发打开。
- **修复 VNC 触摸板滑动“发得出去但看不到光标动”**：根因是服务端（Linux 的 x11vnc/TigerVNC 等）启用本地光标后不再自行绘制指针，而客户端此前未渲染本地光标纹理。现已接入 AVNC 原生光标纹理渲染，滑动即时可见；并把相对移动的 PointerEvent 改为可靠发送（阻塞读锁，避免高频滑动时被静默丢弃），日志如实记录每次 native 写入结果。
- 指针位置在首帧兜底与进入触摸板模式时同步到 native，保证光标从首帧即显示在正确位置。

## v1.3.6（versionCode 10）

- **修复独立触摸板无响应**：触摸板手势由双 `pointerInput`（drag/tap 争抢事件）改为原生 `View + GestureDetector` 统一处理，滑动/轻点/长按/双击均可靠生效（VNC、RDP 同步受益）。
- **画板滑动模式方向取反**：VNC「画板滑动」相对位移方向反转，改为手指滑动方向即画面跟手方向。
- 采用 **GPL-3.0-or-later** 协议并附完整 LICENSE。
- 预编译 APK 存放于主仓库 `releases/` 目录（普通 Git 文件，无需 LFS）；主仓库改用 Gitee 原生仓库镜像 webhook 即时同步。

## v1.3.5（versionCode 9）

- 高级功能与外观改进：剪贴板同步、截图、屏幕常亮；动态取色不可用时支持手动取色；设置页主菜单底部导航；虚拟键盘栏 UI 统一；多更新源（GitHub/Gitee）切换；关于页 Gitee 仓库跳转。

## v1.3.4（versionCode 8）

- 原生输入法桥接（`ImeBridge`）修复中文九宫格"打不出字"：改用原生透明 `EditText` + 自定义 `InputConnection`，支持组合上屏、退格、回车。
- VNC 独立触摸板区域；RDP 同步 VNC 快捷键菜单/鼠标菜单/键盘布局；参考 ConnectBot / YukiSSH 实现 SSH 输入。

## v1.3.3（versionCode 7）

- 修复 VNC 系统输入法退格/回车/组合输入中断：按输入法组合状态区分，退格映射远端 BackSpace、回车映射 Return；英文数字一致。

## v1.3.2

- 修复 VNC 隐藏输入框边框露出（改用完全透明的输入法桥接）。

## v1.3.1

- 双 flavor 构建：arm64 minSdk 23（so 不压缩、省空间），v7a minSdk 21（兼容老机）。
- VNC 移除底部输入框，改为「弹出输入法键盘」按钮（折叠模式可用）。

## v1.3.0

- 修复关于页版本号硬编码（读取 BuildConfig）。
- 新增自动检查更新（GitHub/Gitee 多源）；minSdk 降至 21。

## v1.2.0

- 关于页新增 GitHub 仓库链接；VNC/SSH/RDP 会话页新增设置按钮，主页设置只留一个。
- 新增「附近设备」搜索（AVNC NSD/mDNS 扫描 `_rfb._tcp`）。

## 早期版本

- v1.1.0 / v1.0.0：初始版本，VNC + SSH + SFTP，Material Design 3，SSH 隧道等基础能力。
