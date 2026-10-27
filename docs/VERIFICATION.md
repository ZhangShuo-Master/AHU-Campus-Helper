# 0.3.2 验证记录

日期：2026-10-27（Asia/Shanghai）

版本：0.3.2 / versionCode 7；包名：`com.ahu.portalhelper`。

本版改动：认证网络改为使用手机系统 Wi-Fi 列表。点击“认证网络”调用 `Settings.ACTION_WIFI_SETTINGS`，用户在系统界面连接后返回应用；应用读取当前 SSID，加密保存为上次网络。一键认证在当前 SSID 与保存值一致时直接认证，否则打开系统列表并在返回后自动认证。移除应用内自建扫描、手输 SSID/加密方式和 Wi-Fi 密码保存；认证协议未修改。

## 已完成

- Windows 本地执行 `assembleRelease` 与 `lintRelease`：`BUILD SUCCESSFUL`，Android Lint `No issues found.`
- 纯 Java 离线测试：`PortalProtocolTest` 117 项断言 + `NetworkProfileTest` 9 项断言，合计 126 项，全部通过，无网络提交。
- 打包后 Manifest 权限核对：INTERNET、ACCESS_NETWORK_STATE、ACCESS_WIFI_STATE、ACCESS_FINE_LOCATION、ACCESS_COARSE_LOCATION、NEARBY_WIFI_DEVICES。无修改 Wi-Fi、存储、通讯录、相机、通知权限。
- 本地源代码审查：不自行扫描 Wi-Fi、不保存 Wi-Fi 密码；只读取当前 SSID 并加密保存；认证仍绑定当前 `Network`；错误文案为固定本地文本。
- 签名沿用既有 `.signing/campus-release.jks`；`apksigner verify` 通过（APK Signature Scheme v2），`zipalign -c -v 4` 通过。证书 SHA-256：`e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb`。覆盖安装 0.3.1 及更早版本不受影响（versionCode 6 → 7）。

## 系统边界与设计依据

- Android 不允许普通第三方应用枚举系统设置页中的 Wi-Fi 列表或已保存网络；应用只能打开系统设置页，由用户选择和连接。
- 读取当前 SSID 使用 `WifiManager.getConnectionInfo().getSSID()`；系统要求前台定位权限（Android 13+ 另需附近设备权限），无权限时返回 `<unknown ssid>`。
- 应用不保存 Wi-Fi 密码；加密方式、企业级认证和系统已保存凭据全部由系统 Wi-Fi 设置管理。
- 认证绑定当前 Wi-Fi `Network`，不使用移动数据通道；门户在系统验证互联网前即可访问。

## 实机验证及剩余范围

尚未在本次更新中完成真机验证（无已连接设备）：

1. 小米 15 Ultra / Android 15 覆盖安装 0.3.2。
2. “认证网络”打开系统 Wi-Fi 列表；连接后返回，应用正确显示并记住 SSID。
3. 首次一键认证：未连接目标网络时打开系统列表，连接后返回自动认证。
4. 当前已连接记住网络时，一键认证直接成功；再次点击显示已认证。
5. 换网：系统列表连接另一网络后返回，应用更新上次网络并按新网络认证。
6. 权限被拒绝、拒绝定位、Wi-Fi 关闭、返回时未连接等失败路径。
7. Android 8/9 系统设置页返回与 SSID 读取兼容性。

没有为测试注销当前会话或提交错误账密。若加密数据因系统变化无法读取，可先清除账号、记录和网络配置；仍无法恢复时，在系统应用设置中清除本应用数据后重新填写。

学校接口使用 HTTP，APK 无法在不改变校方服务器的前提下把这一段通信升级为可靠的 HTTPS；本地加密与传输安全是不同边界。
