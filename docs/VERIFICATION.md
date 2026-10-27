# 0.4.0 验证记录

日期：2026-10-27（Asia/Shanghai）

版本：0.4.0 / versionCode 8；包名：`com.ahu.portalhelper`。

本版改动：恢复应用内网络选择与连接。新增 `WifiScanner`（读取系统扫描缓存，按 SSID 去重排序，过滤隐藏网络）与 `WifiConnector`（`WifiNetworkSpecifier` 请求指定网络 + `WifiNetworkSuggestion` 注册系统建议）。点击“认证网络”不再打开系统设置页，而是在应用内列出手机可见的真实 Wi-Fi；开放/WPA2/WPA3 由扫描结果自动识别，只有加密网络需要输入密码。一键认证在当前已连接该 SSID 时直接认证，否则在应用内发起连接，`onAvailable` 后用系统返回的 `Network` 提交认证。Wi-Fi 关闭时由连接请求触发系统“打开 Wi-Fi”确认。`network.v1.enc` 重新保存 `ssid/security/passphrase`，旧版仅含 `ssid` 的数据按开放网络兼容。认证协议未修改。

## 已完成

- Windows 本地执行 `assembleRelease`、`lintRelease`、`assembleDebug`：全部 `BUILD SUCCESSFUL`，Android Lint `No issues found.`
- 纯 Java 离线测试：`PortalProtocolTest` 117 项断言 + `NetworkProfileTest` 36 项断言，合计 153 项，全部通过，无网络提交。
- 打包后 Manifest 权限核对：INTERNET、ACCESS_NETWORK_STATE、ACCESS_WIFI_STATE、CHANGE_WIFI_STATE、ACCESS_FINE_LOCATION、ACCESS_COARSE_LOCATION、NEARBY_WIFI_DEVICES（neverForLocation）。无存储、通讯录、相机、通知权限。
- 本地源代码审查：网络列表只来源于 `getScanResults()`，无手输 SSID 分支；扫描结果不落盘、不上传；Wi-Fi 密码只用于构建连接请求，不进历史、日志或界面回显；认证仍绑定系统返回的 `Network`；错误文案为固定本地文本。
- 签名沿用既有 `.signing/campus-release.jks`；`apksigner verify` 通过（APK Signature Scheme v2），`zipalign -c -v 4` 通过。覆盖安装 0.3.2 及更早版本不受影响（versionCode 7 → 8）。

## 系统边界与设计依据

- Android 10+ 不允许普通第三方应用调用 `setWifiEnabled` 打开 Wi-Fi，也无法枚举系统已保存网络，因此应用内列表只能基于系统扫描缓存。
- `WifiNetworkSpecifier` 请求可让系统连接指定 AP：首次显示系统确认，批准后同一 AP 免确认直连；Wi-Fi 关闭时系统会先询问是否开启。应用不会打开系统 Wi-Fi 设置页。
- 网络请求移除 `NET_CAPABILITY_INTERNET`：门户在系统完成互联网验证前即可访问，保留该能力会导致请求迟迟不满足。
- 同时调用 `addNetworkSuggestions()`，让认证后的网络可供设备其他应用使用；系统可能显示一次“允许保存网络”确认，拒绝时认证继续但结果附加提示。
- 读取扫描结果与当前 SSID 需要前台定位权限；Android 13+ 连接指定网络还需要 `NEARBY_WIFI_DEVICES`，已声明 `neverForLocation`。

## 实机验证及剩余范围

尚未在本次更新中完成真机验证（无已连接设备）：

1. 小米 15 Ultra / Android 15 覆盖安装 0.4.0。
2. “认证网络”在应用内列出附近 Wi-Fi（含学校网络），加密方式与信号显示正确，无手输入口。
3. 选择学校网络：开放网络直接连接；WPA2/WPA3 输入密码后连接；首次系统确认弹窗出现且允许后连接成功。
4. 一键认证：未连接时自动连接并认证成功；已连接时直接认证；再次点击显示“当前设备已认证”。
5. 关闭系统 Wi-Fi 后点一键认证，确认系统提示开启 Wi-Fi，允许后继续连接并认证。
6. 第二次一键认证：同一网络免系统确认直接连接。
7. 切换网络：列表选择另一网络后保存并连接，旧网络的系统建议被移除。
8. 权限被拒绝（定位/附近设备）、扫描为空、密码错误、连接超时等失败路径。
9. Android 8/9 设备：应用内连接不可用，保留手动连接后认证路径的提示。

没有为测试注销当前会话或提交错误账密。若加密数据因系统变化无法读取，可先清除账号、记录和网络配置；仍无法恢复时，在系统应用设置中清除本应用数据后重新填写。

学校接口使用 HTTP，APK 无法在不改变校方服务器的前提下把这一段通信升级为可靠的 HTTPS；本地加密与传输安全是不同边界。
