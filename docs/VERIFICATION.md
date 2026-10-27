# 0.3.1 验证记录

日期：2026-10-27（Asia/Shanghai）

版本：0.3.1 / versionCode 6；包名：`com.ahu.portalhelper`。

本版改动：新增应用内自动连接 Wi-Fi 与附近网络选择器。“认证网络”只列出手机当前扫描到的真实 Wi-Fi，加密方式由扫描结果识别，用户选择网络并在需要时输入密码；选择结果与密码 AES-GCM 加密保存。一键认证在 Android 10+ 先通过系统 `WifiNetworkSpecifier` 连接目标 Wi-Fi，`onAvailable` 后复用该 `Network` 提交认证、记住本次网络，并通过 `WifiNetworkSuggestion` 把网络注册给系统供其他应用联网。Android 10 以下保持手动连接后一键认证。界面沿用 0.2.0，认证协议未修改。

## 已完成

- Windows 本地执行 `assembleRelease` 与 `lintRelease`：`BUILD SUCCESSFUL`，Android Lint `No issues found.`
- 纯 Java 离线测试：`PortalProtocolTest` 117 项断言 + `NetworkProfileTest` 31 项断言，合计 148 项，全部通过，无网络提交。
- 学校公开首页、页面脚本及 IP 配置沿用 0.2.0 只读核对结论，本版未重新抓取。
- 打包后 Manifest 权限核对：INTERNET、ACCESS_NETWORK_STATE、ACCESS_WIFI_STATE、CHANGE_NETWORK_STATE、CHANGE_WIFI_STATE、ACCESS_FINE_LOCATION、ACCESS_COARSE_LOCATION、NEARBY_WIFI_DEVICES。无存储、通讯录、相机、通知权限。
- 本地源代码审查：网络配置与账密同样存入 noBackupFilesDir 加密文件（AAD=network）；Wi-Fi 密码不进入历史、日志或界面回显；扫描结果只存在于选择器内存中，不落盘；`WifiConnector` 请求回调注销于 Activity 销毁；错误文案仍为固定本地文本。
- 签名沿用既有 `.signing/campus-release.jks`；`apksigner verify` 通过（APK Signature Scheme v2），`zipalign -c -v 4` 通过。证书 SHA-256：`e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb`。覆盖安装 0.3.0 及更早版本不受影响（versionCode 5 → 6）。

## 系统边界与设计依据

- Android 10+ 的 `WifiNetworkSpecifier` 连接：首次连接某 AP 需系统弹窗确认；用户批准后，对同一 AP 的再次特定请求系统会跳过确认直接连接（官方文档“绕过用户批准”）。应用退出或注销回调后，系统按默认策略处理该连接。
- 扫描：点击“认证网络”时请求 `ACCESS_FINE_LOCATION`（Android 系统对 Wi-Fi 扫描的强制要求，所有版本）并检查系统定位开关；Android 13+ 另请求 `NEARBY_WIFI_DEVICES` 用于连接。扫描结果只用于本次选择，不保存位置、不上传；隐藏网络、企业级、WEP/WPA/增强开放不显示或不可选。
- 系统建议：`WifiNetworkSpecifier` 连接成功后调用 `WifiManager.addNetworkSuggestions()`，让认证后的网络可供设备其他应用使用；首次可能显示一次“允许保存网络”确认。拒绝时认证仍继续，但结果会提示可能只对本应用生效。
- 认证仍绑定当次请求返回的 Wi-Fi `Network`，不使用移动数据通道；门户在系统验证互联网前即可访问，因此网络请求移除 `NET_CAPABILITY_INTERNET`。

## 实机验证及剩余范围

尚未在本次更新中完成真机验证（无已连接设备）：

1. 小米 15 Ultra / Android 15 覆盖安装 0.3.1。
2. 首次一键认证：定位权限、附近设备权限、系统 Wi-Fi 连接确认弹窗、连接后自动认证成功；观察“允许保存网络”建议确认及拒绝后的提示。
3. 第二次一键认证：同一网络免系统确认直接连接并认证。
4. “认证网络”选择器：仅列出当前真实可见的 Wi-Fi；开放网络直接保存，WPA2/WPA3 输入密码；拒绝定位/关闭定位/关闭 Wi-Fi 时的空列表提示；“重新搜索”行为；选择后一键认证使用新网络。
5. 权限被拒绝时的降级路径：使用当前已连 Wi-Fi 认证或提示手动连接。
6. Android 10 以下设备的手动连接路径提示。

没有为测试注销当前会话或提交错误账密。若加密数据因系统变化无法读取，可先清除账号、记录和网络配置；仍无法恢复时，在系统应用设置中清除本应用数据后重新填写。

学校接口使用 HTTP，APK 无法在不改变校方服务器的前提下把这一段通信升级为可靠的 HTTPS；本地加密与传输安全是不同边界。
