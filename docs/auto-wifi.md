# 自动连接与认证流程

分支：`feat/auto-wifi-login`，直接基于 `main`（ea5d2eb，0.2.0）。复用了 dev 分支中独立的扫描、配置模型与加密存储代码，并修正了未知加密类型及同名不同安全类型的处理；没有合并 dev，也没有使用其局域网连接流程。

## 操作顺序

1. 加载上次成功连接的加密配置，首次默认开放网络 ahu.portal。
2. 用户点击认证，校验校园账号、Wi-Fi 权限及系统定位开关。
3. 监听系统的 Wi-Fi INTERNET 网络，接收包含 SSID 的能力回调；已连接目标网络可立即继续。INTERNET 不等于 VALIDATED，未认证的校园网也可以进入此步骤。
4. 使用 WifiNetworkSuggestion 让系统考虑自动连接。3.5 秒内未连上则请求系统保存/连接确认；Wi-Fi 关闭时显示系统 Wi-Fi 面板。Android 10 仅提供面板，Android 8–9 保留已连接后认证路径。
5. 保存网络的 RESULT_OK 仅表示配置保存成功，不视为已连接，更不视为认证成功。必须另外收到匹配目标 SSID 的系统网络回调才继续。必要时显示系统面板，总等待上限 90 秒。
6. 记住本次已连接网络，再将回调中的同一个 Network 传入 PortalClient。所有门户请求绑定该 Network；断开时报告失败，不切换移动网络或另一 Wi-Fi。
7. 取消、旧操作回调、重复能力事件均不能触发额外的认证。认证请求一旦已发出，取消无法撤回学校已经完成的认证。

只记住本应用确认连接成功的网络，不追踪手机日常连接的其他网络。扫描缓存可能过时或被系统限频，最终以系统连接事件为准。网络选择与校园门户适配是两件事：切换 SSID 不会改变固定学校服务器地址，其他学校网络不因此获得支持。

## 权限与数据

使用 ACCESS_FINE_LOCATION/ACCESS_COARSE_LOCATION 获取扫描结果、读取 SSID，Android 13+ 请求 NEARBY_WIFI_DEVICES；不调用获取经纬度的 API。网络列表仅在选择时留在内存。网络配置独立写入 noBackupFilesDir/network.v1.enc，沿用 Keystore AES-GCM 与原账户密钥，AAD 用 network 区分用途。损坏配置必须由用户明确重置，不能静默降级覆盖。

系统保存网络的同意框会把 Wi-Fi 配置交给系统管理，因此系统的 Wi-Fi 备份/同步设置不受应用控制。校园账号与密码仍只在本应用私有存储中，并且只向学校门户发送；从不写入系统的 Wi-Fi 配置。

## 平台依据

- [Wi-Fi suggestion API](https://developer.android.com/develop/connectivity/wifi/wifi-suggest)：最终选网由系统决定，建议本身不能强制切换。
- [保存 Wi-Fi 网络](https://developer.android.com/develop/connectivity/wifi/wifi-save-network-passpoint-config)：Android 11+ 系统确认保存配置后触发连接，但仍需监听实际连接状态。
- [Wi-Fi 请求 API](https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap)：WifiNetworkSpecifier 为设备配网/局域网连接设计，不提供整机互联网接入，因此本功能不使用它。
- [Wi-Fi 权限](https://developer.android.com/develop/connectivity/wifi/wifi-permissions)：扫描仍需要前台精确定位，附近设备权限不能代替全部扫描权限。
- [Settings Panel](https://developer.android.com/reference/android/provider/Settings.Panel)：使用 Wi-Fi 面板作为系统交互界面，不调用完整 ACTION_WIFI_SETTINGS。
