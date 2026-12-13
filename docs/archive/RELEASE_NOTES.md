# RemoteBy v1.3.3

修复 VNC 使用手机系统输入法时的退格、回车与"输入一个字后卡住"问题。

## 变更
- **退格键可用**：隐藏输入框不再每输入一个字符就清空，退格删除的字符数会映射为同等数量的远端 BackSpace。
- **回车映射为远端回车**：`onSend/onDone/onGo` 均发送 `KEY_RETURN`，不再只是清空输入框（键帽仍显示"发送"图标，因当前 Compose 版本无 `ImeAction.Enter`）。
- **中文/英文/数字输入不再卡住**：用输入法组合状态（`composition`）区分"拼音组合中"与"字符已上屏"：组合中的临时字母不再误发到远端、也不清空输入框，避免打断输入法；字符上屏后才把增量发往远端。

## 下载（按设备架构选择）
- `RemoteBy-v1.3.3-arm64-v8a.apk` — 64 位 ARM（推荐，43MB）
- `RemoteBy-v1.3.3-armeabi-v7a.apk` — 32 位 ARM / 老设备（32MB）
- `RemoteBy-v1.3.3-universal.apk` — 通用兜底（44MB）

> 均为 debug 签名。
