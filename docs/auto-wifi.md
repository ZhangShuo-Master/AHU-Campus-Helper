# 自动连接与认证流程

对应版本：**0.6.0（versionCode 10）** · 最后更新：2026-12-08。本文说明应用在不同 Android 版本下的 Wi-Fi 连接、系统确认弹层、权限门控及与学校 Dr.COM ePortal v4.5.2 门户认证的衔接边界。

## 操作顺序

1. 加载上次成功连接的加密配置，首次默认开放网络 `ahu.portal`。
2. 用户点击“一键认证”，先校验校园账号、运行期 Wi-Fi 权限及系统定位开关。
3. 发起连接监听（`TRANSPORT_WIFI` + `NET_CAPABILITY_INTERNET`）：
   - **Android 12 及以上（`SDK_INT >= 31`）**：显式使用 `ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO)` 构造网络回调；在 `WifiConnector.connect()` 中跳过同步 `findConnected()` 快速路径，即使当前已连接目标 Wi-Fi 也始终等待包含位置信息的异步能力回调确认匹配目标 SSID 后才继续认证。
   - **Android 11 及以下（`SDK_INT < 31`）**：注册普通 `NetworkCallback`，并保留同步 `findConnected()` 快速路径（已连接目标网络时可直接进入认证）。
   - **首页 UI 徽标辅助**：`isBadgeConnected()` 仅供主界面徽标展示，绝不返回 `Network` 或授权提交凭据；在 Android 12+ 且系统中仅存在单个非 VPN Wi-Fi 网络且具备 INTERNET 能力时，才允许回退比对 `WifiManager.getConnectionInfo()` 去引号 SSID。
   - `NET_CAPABILITY_INTERNET` 不等于 `NET_CAPABILITY_VALIDATED`，尚未完成门户认证的校园网同样满足此条件。
4. 若未立即进入认证：
   - **Android 10 及以上（`SDK_INT >= 29`）**：先向系统提交 `WifiNetworkSuggestion`，并在 Wi-Fi 已开启时等待 3.5 秒（未开启时立即触发）后进入交互引导。
   - **Android 11 及以上（`SDK_INT >= 30`）**：Wi-Fi 开启时弹出系统保存/连接网络确认（`Settings.ACTION_WIFI_ADD_NETWORKS`）；系统返回结果必须同时满足 `RESULT_OK` 且 `EXTRA_WIFI_NETWORK_RESULT_LIST` 仅含单个条目为 `ADD_WIFI_RESULT_SUCCESS` 或 `ADD_WIFI_RESULT_ALREADY_EXISTS`。即使保存确认成功，也**不视为已连接或已认证**，仍须等待匹配目标 SSID 的实际系统 `Network` 回调（若 10 秒内仍未连上则弹出系统 Wi-Fi 面板）。
   - **Android 10（`SDK_INT == 29`）**：无 `ACTION_WIFI_ADD_NETWORKS` 保存确认流程，在尝试 `WifiNetworkSuggestion` 后以系统 Wi-Fi 面板（`Settings.Panel.ACTION_WIFI`）回退引导。
   - **Android 8–9（`SDK_INT <= 28`）**：不支持此自动连网引导，保留预先手动连接后点击认证的路径，不跳转完整系统设置页。
   - 单次连接等待总上限为 90 秒。
5. 收到匹配目标 SSID 的系统 `Network` 后，记住本次已连接网络配置，并将该同一个 `Network` 传入 `PortalClient`：
   - `PortalClient` 先访问学校首页，若已含在线标记（`<!--Dr.COMWebLoginID_3.htm-->`）则提前结束；否则查询 `/drcom/chkstatus`，若顶层 `result=1` 亦提前结束，**跳过后续脚本读取、`loadConfig` 与登录提交**；
   - 仅在未确认在线时，继续在同一个 `Network` 上执行 `a41.js`（按需 `a59.js` / `a40.js`）→ `/eportal/portal/page/loadConfig` → `/eportal/portal/login`；网络断开时报告失败，绝不切换移动网络或其他 Wi-Fi；
   - 在线确认或认证成功后，尽力调用 `reportNetworkConnectivity(wifi, true)` 提示系统重新评估网络连通性。
6. 取消、旧代次操作回调、重复能力事件均由 `ConnectionAttempt` 拦截，不能触发额外认证。认证请求一旦已发出，取消无法撤回学校已经完成的认证。

只记住本应用确认连接成功的网络，不追踪手机日常连接的其他网络。扫描缓存可能过时或被系统限频，最终以系统连接事件为准。网络选择与校园门户适配是两件事：切换 SSID 不会改变固定学校服务器地址（`172.16.253.3`），其他学校网络不因此获得支持。

## 权限与数据

- 运行期权限门控以精确定位（`ACCESS_FINE_LOCATION`，未授予时一并请求 `ACCESS_FINE_LOCATION` 与 `ACCESS_COARSE_LOCATION`）为实际门槛；Android 13 及以上（`SDK_INT >= 33`）同时请求 `NEARBY_WIFI_DEVICES`（清单声明 `neverForLocation`）。应用不调用获取经纬度的定位 API。
- 附近网络列表仅在选择弹窗打开时留在内存，不落盘、不上传。
- 网络配置独立写入 `noBackupFilesDir/network.v1.enc`，沿用 Keystore AES-256-GCM 与原账户密钥，AAD 用 `network` 区分用途。损坏配置必须由用户明确重置，不能静默降级覆盖；旧版仅保存 SSID 的开放网络配置在读取时按兼容逻辑默认 `OPEN`。
- 系统保存网络的同意框会把 Wi-Fi 配置交给系统管理，因此系统的 Wi-Fi 备份/同步设置不受应用控制。校园账号与密码仍只在本应用私有存储中，并且只向学校门户发送，从不写入系统的 Wi-Fi 配置。

## 平台依据

- [Wi-Fi suggestion API](https://developer.android.com/develop/connectivity/wifi/wifi-suggest)：最终选网由系统决定，建议本身不能强制切换。
- [保存 Wi-Fi 网络](https://developer.android.com/develop/connectivity/wifi/wifi-save-network-passpoint-config)：Android 11+ 系统确认保存配置后触发连接，但仍需监听实际连接状态。
- [Wi-Fi 请求 API](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap)：`WifiNetworkSpecifier` 为设备配网/局域网连接设计，不提供整机互联网接入，因此本功能不使用它。
- [Wi-Fi 权限](https://developer.android.com/develop/connectivity/wifi/wifi-permissions)：扫描与读取真实 SSID 仍需要前台精确定位，附近设备权限不能代替全部扫描权限。
- [Settings Panel](https://developer.android.com/reference/android/provider/Settings.Panel)：使用 Wi-Fi 面板作为系统交互界面，不调用完整 `ACTION_WIFI_SETTINGS`。
