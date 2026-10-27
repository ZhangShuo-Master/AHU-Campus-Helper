# 项目结构与模块说明

> 维护文档 · 对应版本 0.4.0（versionCode 8）· 最后更新 2026-10-27

本文面向后续开发和维护。用户安装说明见 `README.md`；学校门户协议证据见 `docs/portal-protocol.md`；发布验证记录见 `docs/VERIFICATION.md`。

## 1. 项目是什么

### 1.1 目标

面向安徽大学 `ahu.portal` 的非官方 Android 校园网认证工具。用户点“认证网络”在**应用内**从手机可见的 Wi-Fi 列表中选一次网络；点“一键认证”时：

- 当前已连接该网络：直接提交学校门户认证。
- 当前未连接或连接了别的网络：应用向系统请求连接该网络，系统返回 `Network` 后立即认证，全程不打开系统设置页。
- 系统 Wi-Fi 关闭：连接请求会让系统提示开启 Wi-Fi，允许后继续连接并认证。

### 1.2 非目标

- 不生成或伪造网络名称；列表只来自系统扫描结果，不提供手输 SSID 或加密方式。
- 不在后台定时连接或定时认证；连接只在用户点击后发起。
- 不做后台自动登录、开机自启或常驻服务。
- 不支持其他学校、其他门户；服务器地址固定为 `172.16.253.3`。
- 不做广告、统计、云后台、自动更新、账号同步。

### 1.3 平台限制（重要）

Android 对第三方应用的 Wi-Fi 能力有三条硬限制，界面文案与流程都以此为前提：

| 限制 | 后果 |
|---|---|
| 不能直接开启/关闭 Wi-Fi（targetSdk ≥ 29 时 `setWifiEnabled` 无效） | Wi-Fi 关闭时只能由连接请求触发系统“打开 Wi-Fi”确认，或打开系统半屏面板；无法静默打开 |
| 不能枚举系统已保存网络或设置页列表（`getConfiguredNetworks` 受限） | 应用内列表只能读 `getScanResults()`（系统扫描缓存），即手机当前能看到的网络 |
| 不能绕过首次连接确认 | 首次连接某 AP 由系统弹窗确认；批准后同一 AP 可免确认直连（`WifiNetworkSpecifier` 的 bypass 行为） |

可行且已采用的组合：

1. `WifiScanner` 读系统扫描结果，应用内列出真实可见网络（不自行造列表）。
2. `WifiConnector` 用 `WifiNetworkSpecifier` 请求指定网络，系统只弹自己的确认框，不跳设置页。
3. 同时把该网络注册为 `WifiNetworkSuggestion`，让系统在认证后继续为其他应用使用该网络。

### 1.4 技术栈

| 项目 | 取值 |
|---|---|
| 语言 | 原生 Java 17 |
| 构建 | Gradle 8.9 + AGP 8.7.3 |
| SDK | compileSdk / targetSdk 35，minSdk 26 |
| Build Tools | 35.0.0 |
| 包名 | `com.ahu.portalhelper` |
| 第三方依赖 | 无（无 AndroidX、无网络库、无 JSON 库） |
| 界面 | 纯代码 View（无 layout XML），自绘图标/插图 |
| 存储 | Android Keystore + AES-256-GCM，JSON |

## 2. 快速开始

### 2.1 命令

```powershell
# 离线测试
powershell -ExecutionPolicy Bypass -File tools/test.ps1

# release 构建 + lint
powershell -ExecutionPolicy Bypass -File tools/build.ps1

# 只跑部分 Gradle 任务
powershell -ExecutionPolicy Bypass -File tools/build.ps1 -Tasks assembleDebug

# 生成 dist
python tools/package.py

# 界面预览（需已安装 debug 预览包并连接设备）
powershell -ExecutionPolicy Bypass -File tools/capture-preview.ps1 -Scenario ready
```

预期测试输出：

```
PortalProtocol: 117 assertions passed; no network requests performed.
NetworkProfile: 36 assertions passed; no network requests performed.
```

APK 输出：`app/build/outputs/apk/release/app-release.apk`。

### 2.2 便携工具链

| 路径 | 内容 |
|---|---|
| `.tools/jdk/` | JDK 17 |
| `.tools/android-sdk/` | platform 35、build-tools 35.0.0、platform-tools |
| `.tools/gradle-user-home/` | 独立 Gradle 缓存 |
| `.tools/setup_toolchain.py` | 下载并校验 JDK / SDK / Gradle |
| `.tools/finalize_toolchain.py` | 写入 SDK license、`local.properties`、本地发布签名 |

`tools/build.ps1` 会在 `.tools` 存在时设置 `GRADLE_USER_HOME`，并在 `.tools/jdk`、`.tools/android-sdk` 存在时设置 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_SDK_ROOT`，然后执行 `assembleRelease lintRelease --no-daemon`。

### 2.3 签名与本地配置

- `local.properties`：`sdk.dir`，被 Git 忽略。
- `.signing/release.properties`：`storeFile`、`storePassword`、`keyAlias`、`keyPassword`，被 Git 忽略。
- `.signing/campus-release.jks`：RSA 3072 发布密钥，被 Git 忽略；丢失后无法生成可覆盖安装的更新。

## 3. 目录结构

```text
net_android/
├── app/
│   ├── build.gradle
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/ahu/portalhelper/
│       │   │   ├── MainActivity.java      # 界面、应用内网络选择、认证编排
│       │   │   ├── PortalClient.java      # 指定 Network 上的 HTTP 传输
│       │   │   ├── PortalProtocol.java    # 门户解析/URL/结果判定（纯 Java）
│       │   │   ├── LocalStore.java        # 账密、认证网络、历史的加密存储
│       │   │   ├── ConnectionSettings.java# 端口与超时
│       │   │   ├── NetworkProfile.java    # 认证网络配置与加密方式识别（纯 Java）
│       │   │   ├── WifiScanner.java       # 系统扫描结果读取与去重
│       │   │   ├── WifiConnector.java     # 应用内连接请求 + 系统建议
│       │   │   ├── SignalView.java
│       │   │   └── UiIcon.java
│       │   └── res/ (values/xml/drawable)
│       └── debug/
│           ├── AndroidManifest.xml
│           └── java/.../PreviewCapture.java
├── tests/
│   ├── PortalProtocolTest.java
│   └── NetworkProfileTest.java
├── tools/ (build/test/preview/package)
├── docs/ (portal-protocol / VERIFICATION / ARCHITECTURE)
├── gradle/wrapper/
├── build.gradle / settings.gradle / gradle.properties
├── gradlew / gradlew.bat
├── README.md
└── .gitignore
```

被忽略：`.tools/`、`.signing/`、`.research/`、`dist/`、`build/`、`app/build/`、`.gradle/`、`.idea/`、`*.iml`、`local.properties`。

## 4. 架构总览

```text
        ┌──────────────────────────────────────────┐
        │              MainActivity                 │
        │ 界面 / 应用内网络选择 / 状态机 / 认证编排   │
        │ 主线程 + 单线程 Executor                   │
        └───┬───────────────┬──────────────┬───────┘
            │               │              │
  ┌─────────▼────────┐ ┌────▼─────────┐ ┌──▼──────────────┐
  │  WifiScanner     │ │ WifiConnector│ │  LocalStore      │
  │  读系统扫描缓存   │ │ 请求指定网络  │ │  AES-256-GCM     │
  │  去重/排序/识别   │ │ 注册系统建议  │ │ account/network/ │
  └──────────────────┘ └────┬─────────┘ │ history          │
                            │ Network   └──────────────────┘
                    ┌───────▼──────────┐  ┌──────────────────┐
                    │  PortalClient    │  │ ConnectionSettings│
                    │  绑定该 Network  │  │ 端口801/超时12s   │
                    │  HTTP 传输       │  └──────────────────┘
                    └───────┬──────────┘
                    ┌───────▼──────────┐
                    │  PortalProtocol  │
                    │  纯函数解析/判定  │
                    └──────────────────┘
```

关键约束：

- `PortalProtocol`、`NetworkProfile` 不引用 Android 类，可在桌面 JVM 测试。
- `WifiScanner` 只读系统扫描结果，不构造名称、不扫描隐藏网络。
- `WifiConnector` 是唯一发起 Wi-Fi 连接请求的类，不跳系统设置页。
- `PortalClient` 是唯一 HTTP 请求类，负责固定目标、超时、禁重定向、取消。
- `MainActivity` 不拼 URL、不解析协议，只编排“选择 → 连接 → 认证”。

## 5. 模块详解

### 5.1 MainActivity.java

职责：唯一 Activity，纯代码构建界面；应用内网络选择、发起连接、编排认证。

生命周期：

| 位置 | 行为 |
|---|---|
| `onCreate` | `FLAG_SECURE`、浅色状态栏、API 33+ 禁止最近任务截图；初始化 `LocalStore`/`PortalClient`/`WifiConnector`/`WifiScanner`；`buildScreen()`；`refreshNetworkProfile()`；`refreshAccount()` |
| `onResume` | 非认证中时刷新 Wi-Fi 徽标与默认状态；不再依赖“从设置页返回” |
| `onDestroy` | 清空待处理账号/配置/权限标记；`wifiConnector.close()` 注销回调；取消 HTTP；关闭 executor |

界面：

1. 品牌行。
2. 连接卡片：Wi-Fi 徽标、目标 SSID、状态插图、状态文案、一键认证、系统 Wi-Fi 面板入口。
3. 账号卡片。
4. 认证网络卡片：显示 `SSID · 加密方式` 或“从手机可见的 Wi-Fi 中选择”，点击打开应用内列表。
5. 工具行：连接记录、连接设置。
6. 底部隐私说明。

关键方法：

| 方法 | 说明 |
|---|---|
| `refreshNetworkProfile()` | 读取 `network.v1.enc`；不存在则 `networkProfileSaved=false` |
| `showNetwork()` | 校验配置可读 → 申请定位权限 → 检查系统定位开关 → `showNetworkList()` |
| `showNetworkList()` | 应用内选择框：立即渲染缓存结果，随后每 1.2 秒刷新最多 6 次；空列表时给出“打开系统 Wi-Fi 开关”入口 |
| `networkRow()` | 单行：SSID、加密方式、信号 0–4；不支持的加密方式标“不可用”且不可点 |
| `showPassphraseFor()` | WPA2/WPA3 才弹密码框（8–63 位），保存前校验 |
| `selectNetwork()` | 保存配置 → 若已连接该 SSID 则提示可直接认证 → 否则立即 `requestAutoConnect()` |
| `startLogin()` | 校验账号/网络配置 → 已连接该 SSID 则 `runLogin()` → 否则 `requestAutoConnect()` |
| `requestAutoConnect()` | 检查定位/附近设备权限；缺失则暂存账号与配置后申请，回调再继续 |
| `connectNow()` | `setBusy(true)`，调用 `wifiConnector.connect()`；`onAvailable` 后进入认证，`onFailure` 结束并记录 |
| `isConnectedTo(ssid)` | `findWifi() != null` 且 `currentSsid()` 等于目标 |
| `currentSsid()` | `getConnectionInfo().getSSID()`，去引号，过滤 `<unknown ssid>`；异常返回空 |
| `rememberNetwork(profile)` | 保存 `NetworkProfile`；切换网络时移除旧建议 |
| `requiredScanPermissions()` | 扫描/读 SSID：精确 + 大致定位 |
| `requiredWifiConnectPermissions()` | 上述 + Android 13+ 附近的设备 |
| `runLogin()` | executor 中调用 `client.login(account, settings, network)`，写历史，回主线程更新；追加“建议未生效/保存失败”提示 |
| `finishConnectionFailure()` | 记录连接失败并恢复按钮 |
| `setBusy()` | 禁用主按钮与账号/网络/设置/记录/Wi-Fi 入口 |
| `setStatus()` | 更新标题/说明和插图；成功标题字符串用于状态判断（见下方耦合） |
| `showAccount()` | 账号/密码对话框，输入上限 256 |
| `showHistory()` | 最近 50 条记录，支持清空 |
| `showSettings()` | 端口、超时 |
| `showPrivacy()` | 固定隐私说明 |
| `openWifi()` | 兜底：API 29+ 打开系统半屏 Wi-Fi 面板，否则系统 Wi-Fi 设置 |

**重要耦合：** `setStatus()` 通过标题字符串判断成功：

```java
boolean success = "当前设备已认证".equals(title) || "学校认证已通过".equals(title);
```

改标题必须同步改判断。更稳妥的方向是改成显式状态枚举，属独立重构。

线程：连接回调在主线程 Handler；HTTP 与写文件在单线程 executor；所有 View 操作回主线程。`busy` 防止重复点击，连接与认证期间禁用主要入口。没有应用层重试循环。

### 5.2 WifiScanner.java

职责：读取系统已经发现（缓存）的 Wi-Fi，供应用内列表使用。

- `results()`：`WifiManager.getScanResults()` → 过滤空 SSID / `<unknown ssid>` → 按 SSID 去重取最强信号 → 按信号降序。
- `securityFromCapabilities()` 在 `NetworkProfile` 中完成；企业级（EAP）、WEP、OWE、WAPI、WPA1-only 标记为不支持。
- `requestRefresh()`：`startScan()` 只作为刷新提示；失败不报错，继续用缓存。
- `hasPermission()`：没有定位权限直接返回空列表，不抛异常。
- `wifiEnabled()`：用于在空列表时区分“Wi-Fi 未开”和“扫描不到”。
- 结果只在对话框打开期间使用，不落盘、不上传。

### 5.3 WifiConnector.java

职责：在应用内连接指定网络，并把该网络注册给系统。

| 项目 | 实现 |
|---|---|
| 支持版本 | API 29+；以下由 `MainActivity` 走“手动连接后认证” |
| 请求 | `WifiNetworkSpecifier.Builder().setSsid()`，按加密方式调用 `setWpa2Passphrase()` / `setWpa3Passphrase()`；开放网络不设密码 |
| NetworkRequest | `TRANSPORT_WIFI`，移除 `NET_CAPABILITY_INTERNET`（门户在系统验证互联网前可访问） |
| 执行 | `requestNetwork(request, callback, mainHandler, 60_000)` |
| 成功 | `onAvailable(Network)` 返回系统网络对象，交给 `PortalClient` |
| 失败 | `onUnavailable()` / 权限异常 / 参数异常 → 固定文案，并注销回调 |
| 系统建议 | `addNetworkSuggestions()` 让认证后的网络可供其他应用使用；`removeNetworkSuggestions()` 在换网时清理 |
| 生命周期 | `close()` 注销回调；回调检查 `activeCallback == this`，忽略被替换的旧回调 |
| 安全 | 不打印 SSID/密码；只接受调用方给出的配置 |

**平台行为：**

- Wi-Fi 关闭时，`requestNetwork` 会让系统弹出“打开 Wi-Fi”确认；应用无法直接打开 Wi-Fi 开关。
- 首次连接某 AP 时系统显示连接确认；用户批准后同一 AP 可免确认直连。
- 系统还可能显示一次“允许保存网络”的建议确认；拒绝时认证仍继续，但结果会附加“可能只对本应用生效”。

### 5.4 PortalClient.java

职责：在指定 Wi-Fi 上执行受限 HTTP GET。

- `login(account, settings, network)`：使用 `WifiConnector` 返回的 `Network`（或 `findWifi()` 找到的当前 Wi-Fi）；没有 Wi-Fi 时报固定文案。
- `Network.openConnection(url, Proxy.NO_PROXY)` 绑定该 Wi-Fi，不走移动数据。
- 只允许 `http://172.16.253.3`；拒绝 `userInfo`、`ref`、3xx 重定向；非 200 报错。
- 连接/读取超时为 `ConnectionSettings`；响应上限 1 MiB；UTF-8 charset 回退；支持取消。
- 阶段文案：访问认证首页 / 检查在线状态 / 读取认证脚本 / 读取认证配置 / 提交认证。
- 所有异常映射为固定本地文案，不打印 URL/凭据。

### 5.5 PortalProtocol.java

纯 Java 门户适配层，不执行 JS、不跟随服务器地址、不发网络请求。

常量：`HOST=172.16.253.3`、`HOME_URL=http://172.16.253.3/`、`SCRIPT_URL=/a41.js`、`CALLBACK=dr1003`、`MAX_INPUT=512K 字符`。

#### 5.5.1 首页与状态

- `parseHomepageAlreadyOnline`：匹配独立成行的 `<!--Dr.COMWebLoginID_3.htm-->`。
- `statusUrl()`：`/drcom/chkstatus?callback=dr1003`。
- `parseStatus`：顶层 `result` 为 `1`/`"1"` 在线、`0`/`"0"` 离线；其他/布尔/嵌套/重复键为未知；`ss4` 归一化后必须 12 位十六进制且非占位。
- `applyStatus`：只在会话 MAC 为占位值时补全。

#### 5.5.2 配置与网段（parseSession）

1. 首页在线标记 → 空会话 `alreadyOnline=true`。
2. 首页必须含独立成行的 `<!--Dr.COMWebLoginID_0.htm-->`。
3. IP 优先级：`v46ip` → `ss5` → `v4ip`；否则 `ss3` 8 位十六进制转点分。
4. 校验 IPv4，拒绝 `0.0.0.0`/`255.255.255.255`。
5. `pageSetting` 必须为 `2`。
6. `ipPageAry[i]`：只取 `i>0`、8 字段、第 6 字段（索引 5）为 `1` 的行。
7. 起止 IP 字段（索引 1、2）以 `;` 分隔且等长；按索引升序取第一个命中，与网页顺序一致。
8. 认证方式（索引 6）只支持 `1`、`8`。
9. `jsVersion` 匹配 `[0-9.]{1,20}`。
10. 账号前缀：`accountPrefix=1` 时 `customPerceive=1` 用 `,b,`，否则 `,1,`；`0` 为空。
11. 后缀：`accountSuffix`；`machineno` 与网段索引 3 决定机器号后缀；长度 ≤64，字符集 `[A-Za-z0-9@._-]`。
12. MAC：`ss4` 去 `:`/`-`，空则 `000000000000`，必须 12 位十六进制。
13. `eportalv6` 必须为 `0`。
14. 返回会话，`ipv6` 固定空。

`configUrl` 从 `a41.js` 的 `page.name` 取 1–20 位数字作为方案目录，禁止路径穿越。

#### 5.5.3 登录 URL

路径：`http://172.16.253.3:<port>/eportal/?c=Portal&a=login`。

参数：`callback=dr1003`、`login_method`、`user_account=prefix+username+suffix`、`user_password`、`wlan_user_ip`、`wlan_user_ipv6=""`、`wlan_user_mac`、`wlan_ac_ip=""`、`wlan_ac_name=""`、`jsVersion`、`v=nanoTime`。UTF-8 百分号编码，空格 `%20`。

校验：会话非空/未在线；账号 ≤256，密码 ≤1024；端口 1–65535。URL 含凭据，禁止日志/落盘/重定向。

#### 5.5.4 结果判定

| 响应 | 判定 |
|---|---|
| `result` 为 `1`/`"1"`/`"ok"` | 成功 |
| `result` 为 `0`/`"0"`/`"fail"` 且 `ret_code` 为 `2`/`"2"` | 已在线（不证明本次账密被校验） |
| 其他失败 | 失败；白名单分类文案 + 安全错误码 |
| 其他结构 | 未知 |

失败文案只匹配完全相等的固定文本；`ret_code` 仅接受 −999999 至 999999 整数/纯数字字符串。

#### 5.5.5 JSON 解析

手写严格解析器：拒绝重复键、嵌套深度 >20、尾随内容、非法转义、未闭合；区分整数/小数；不执行 JS。

### 5.6 NetworkProfile.java

纯 Java 配置模型：`ssid`、`security`（0 开放 / 1 WPA2 / 2 WPA3）、`passphrase`。

- SSID：非空、≤32 字节、不含换行/空字符；不做 trim，保留原样。
- 开放网络强制清空密码；WPA2/WPA3 密码 8–63 字节。
- `securityFromCapabilities()`：由扫描结果识别；EAP/WEP/OWE/WAPI/WPA1 → `-1`（不支持）；SAE+PSK（WPA2/WPA3 过渡）→ WPA2，兼顾兼容性。
- `sameAs()` 比较全部字段，供“是否需要重新保存/清理建议”判断。
- `securityLabel()` 只返回固定中文，不重写 `toString()`，避免密码被打印。

### 5.7 LocalStore.java

- 目录：`noBackupFilesDir`。
- 文件：`account.v1.enc`（AAD=`account`）、`network.v1.enc`（AAD=`network`）、`history.v1.enc`（AAD=`history`）。
- 格式：`MAGIC(4) | IV(12) | AES-GCM 密文+128 位 tag`。
- 密钥：AndroidKeyStore 别名 `com.ahu.portalhelper.local-store.v1`，AES-256，随机 IV，不要求用户认证。
- 无密文时按需建密钥；有密文但密钥丢失则报错，不重建。
- `AtomicFile` 写入；单文件 ≤1 MiB；历史 ≤50 条。
- 账号/网络保存前先读取旧值；旧数据损坏必须显式清除，不能静默覆盖。
- 读取校验 MAGIC、版本、字段类型；损坏统一抛本地文案 `IOException`。
- `network.v1.enc` 字段：`ssid`、`security`、`passphrase`；0.3.x 只写过 `ssid`，读取时缺失字段按“开放网络、空密码”兼容，下次保存自动补齐。

API：`loadAccount/saveAccount/clearAccount`、`loadNetwork/saveNetwork/clearNetwork`、`loadHistory/addHistory/clearHistory`。

### 5.8 ConnectionSettings.java

`connection.properties`（`AtomicFile`，noBackupFilesDir）：端口 1–65535（默认 801）、超时 5–60 秒（默认 12）。损坏抛 `IOException`。

### 5.9 SignalView / UiIcon

自绘 View，避免图片/图标库。`SignalView` 0 准备 / 1 认证中 / 2 已认证 / 3 需处理；`UiIcon` 支持 wifi/account/history/settings/shield/arrow/check。两者对无障碍隐藏，由外层文字/控件说明状态。

### 5.10 PreviewCapture（debug）

隔离包 `com.ahu.portalhelper.preview` 的 instrumentation：清除/写入合成账号，启动 Activity，反射设置状态，绘制 decor 到 PNG，输出 `files/ui-preview-<scenario>.png`。debug 包移除 INTERNET，不能真实认证。

## 6. 认证流程

```text
点击“认证网络”（可选，换网时）
  → 检查定位权限与系统定位开关
  → showNetworkList()：读系统扫描缓存，应用内列表 + 定时刷新
  → 点击网络：开放网络直接选中；WPA2/WPA3 输入密码；加密方式来自扫描结果
  → 保存 NetworkProfile
  → 未连接 → 立即 requestAutoConnect()（进入下面“连接”分支）

点击“一键认证”
  ├─ 未保存账号 → 账号对话框
  ├─ 未选择网络 → 打开应用内列表
  ├─ 已连接该 SSID → 直接认证
  └─ 未连接 → requestAutoConnect()
        → 检查定位/附近设备权限（缺失则申请后继续）
        → WifiConnector.connect(profile)
            → 注册 WifiNetworkSuggestion
            → requestNetwork(WifiNetworkSpecifier)
            → Wi-Fi 关闭时系统提示开启；首次连接系统确认
        → onAvailable(Network) → runLogin(account, settings, network)
            → executor
            → GET 首页 → 在线标记？
            → GET /drcom/chkstatus → 未知/在线判定
            → GET /a41.js → GET config.js
            → parseSession + applyStatus
            → GET 登录接口 → parseLoginResponse
            → reportNetworkConnectivity → 写历史 → 更新界面
        → onUnavailable → 记录“Wi-Fi 连接未完成”
```

“已在线”来源：首页 `_3` 标记、状态接口 `result=1`、登录 `result=0` 且 `ret_code=2`。均提示“不代表保存账密被重新校验”。

界面状态：未保存账号 → 先保存账号；未选网络 → 先选择认证网络；已选 → 准备就绪；连接中；认证中；成功；失败（本次认证未完成 / Wi-Fi 连接未完成）。`resultShown` 防止 `onResume` 覆盖结果。

典型失败文案：

| 文案 | 含义 |
|---|---|
| 未能连接 `<SSID>`。请确认网络在范围内、密码正确… | `onUnavailable` / 60 秒超时 |
| 系统未允许应用连接 Wi-Fi… | 权限被拒（附近设备 / 定位） |
| 暂未扫描到网络。请确认系统定位已开启… | 扫描缓存为空 |
| 系统 Wi-Fi 已关闭。请先开启 Wi-Fi… | Wi-Fi 开关关闭且列表为空 |
| 此网络使用企业级或旧式加密，暂不支持自动连接。 | EAP/WEP/WPA1/OWE |
| 请先连接 ahu.portal，再点击一键认证。 | 无可用 Wi-Fi（API 28 及以下） |
| 当前页面不是预期的校园网认证页… | 门户未连接/改版 |
| 学校在线状态接口响应无法识别… | chkstatus 未知 |
| 手机 IP 未匹配学校认证配置… | ipPageAry 无命中 |
| 当前网段的认证方式暂不支持… | method 非 1/8 |
| 学校已启用新的 IPv6 认证流程… | eportalv6 != 0 |
| 学校认证配置已变化… | pageSetting != 2 |
| 认证地址发生跳转… | 3xx |
| 学校认证服务暂时不可用… | 非 200 |
| `<phase>超时，认证结果未确认。` | 超时 |
| 账号数据无法解密… | 密钥/密文问题 |

## 7. 数据、权限与安全

存储：

| 数据 | 文件 | 备份 |
|---|---|---|
| 账号/密码 | `account.v1.enc` | 否 |
| Wi-Fi 名称/加密方式/密码 | `network.v1.enc` | 否 |
| 连接历史 ≤50 | `history.v1.enc` | 否 |
| 端口/超时 | `connection.properties` | 否 |
| AES 密钥 | AndroidKeyStore | 不适用 |

权限：

| 权限 | 用途 |
|---|---|
| `INTERNET` | 门户请求 |
| `ACCESS_NETWORK_STATE` | 判断 Wi-Fi 状态 |
| `ACCESS_WIFI_STATE` | 读取 Wi-Fi 信息与扫描结果 |
| `CHANGE_WIFI_STATE` | 发起指定网络连接请求 / 系统建议 |
| `ACCESS_FINE_LOCATION` / `COARSE` | 扫描可见网络、读取当前 SSID（系统限制） |
| `NEARBY_WIFI_DEVICES`（neverForLocation） | Android 13+ 扫描与连接指定网络 |

不申请存储、通讯录、相机、通知权限。

安全不变量：

1. 只允许本地固定文案进入界面/历史；服务器文本、URL、异常原文不得展示或记录。
2. 目标固定 `172.16.253.3`；禁重定向、userInfo、ref。
3. 不打印/落盘登录 URL 或凭据。
4. 不用 WebView、不执行服务器 JS。
5. 本地加密不替代 HTTP 传输安全。
6. 协议未知/失败关闭，不猜参数。
7. `FLAG_SECURE` 覆盖 Activity/对话框；输入禁用自动填充/状态保存；API 33+ 禁止最近任务截图。
8. 网络列表只来自系统扫描结果，不接受手输 SSID；扫描结果不落盘、不上传、不用于定位。
9. Wi-Fi 连接只由用户点击触发；不后台定时连接、不静默加入未知网络。
10. Wi-Fi 密码不进历史、日志、界面回显；只在创建连接请求时读取。
11. 无第三方运行时依赖。

## 8. 测试与验证

`tests/PortalProtocolTest.java`：117 项断言，纯 Java，无网络；覆盖 IP/网段/编码/固定目标/JSONP/在线判定/错误码/脱敏。

`tests/NetworkProfileTest.java`：36 项断言，覆盖 SSID 校验、密码长度、加密方式识别（开放/WPA2/WPA3/过渡/EAP/WEP/WPA1/OWE）、标签与比较。

`tools/test.ps1` 编译 `PortalProtocol.java`、`NetworkProfile.java` 并运行两个测试；合计 153 项。

`tools/build.ps1` 执行 `assembleRelease` + `lintRelease`；`lint { abortOnError true }`。0.4.0 结果：`BUILD SUCCESSFUL`、`No issues found.`

`docs/VERIFICATION.md` 记录签名、权限、真机范围。0.4.0 尚未真机验证：应用内列表、首次连接确认、免确认重连、Wi-Fi 关闭时的系统提示、切换网络、自动认证。

## 9. 构建与发布

- APK：`app/build/outputs/apk/release/app-release.apk`。
- 签名：`.signing/release.properties` 存在时使用 RSA 3072，v2；`apksigner verify`、`zipalign -c 4`。
- `tools/package.py`：复制 APK/README/VERIFICATION，生成源码白名单 zip 与 SHA256SUMS；断言无 `.jks`/`local.properties`/工具链。
- `dist/` 被 Git 忽略，需单独归档。

## 10. 维护指南

### 10.1 改协议

1. 只读抓取学校公开首页/`a41.js`/`config.js` 到 `.research/`（忽略）。
2. 修改 `PortalProtocol` 保持纯 Java、无网络。
3. 增加正/反例测试；未知结构必须失败关闭。
4. 同步 `docs/portal-protocol.md` 与本文 5.5/6。
5. 跑测试、release/lint、真机验证。

### 10.2 改 Wi-Fi 流程

- 不要改成手输 SSID。列表唯一来源是 `WifiScanner.results()`（系统扫描缓存）。
- 不要改成打开 `Settings.ACTION_WIFI_SETTINGS` 让用户去系统页选择；连接用 `WifiConnector`。
- `WifiNetworkSpecifier` 请求已移除 `NET_CAPABILITY_INTERNET`，否则门户网络不满足条件。改这里会导致连接一直 `onUnavailable`。
- 首次连接确认、“打开 Wi-Fi”确认、建议确认都由系统弹出，无法绕过；不要试图用 `setWifiEnabled`（targetSdk 29+ 无效）。
- 新增加密方式：同时改 `NetworkProfile.securityFromCapabilities()`、`securityLabel()`、`WifiConnector` 的 builder 分支与测试。
- 扫描结果刷新有节流；界面已用“缓存先显示 + 定时重读”，不要依赖 `startScan()` 返回值判断成功。
- 读取 SSID 前必须检查定位权限；`currentSsid()` 处理 `<unknown ssid>`。

### 10.3 改存储

- 改 JSON 版本并迁移；当前 `version=1`，network 含 `ssid/security/passphrase`，缺字段按开放网络兼容。
- AAD 固定 `account`/`network`/`history`。
- 不写明文密码/SSID 到日志；不静默删除损坏数据。
- 历史只存固定结果文案。

### 10.4 发版

版本位置：

| 位置 | 当前 |
|---|---|
| `app/build.gradle` versionCode | 8 |
| versionName | `0.4.0` |
| MainActivity 底部 | `v0.4.0` |
| README | 版本/APK 文件名 |
| docs/VERIFICATION.md | 标题/版本 |
| docs/ARCHITECTURE.md | 文首/版本表 |

步骤：改版本 → `tools/test.ps1` → `tools/build.ps1` → apksigner/zipalign → `tools/package.py` → 真机 → 提交打标。不要提交 `.signing/`、`.tools/`、`.research/`、`dist/`。

### 10.5 排查

| 症状 | 处理 |
|---|---|
| 列表为空 | 系统 Wi-Fi 是否开启、定位权限与定位开关；下拉刷新节流，等 1–2 秒或重新打开 |
| 列表有网络但选中后连不上 | 密码是否正确、网络是否在范围内；首次确认是否点了允许 |
| 点一键认证只弹系统确认就结束 | 用户取消了系统确认 → `onUnavailable`；重新点击即可 |
| Wi-Fi 关闭时没有自动打开 | 平台限制；系统会弹“打开 Wi-Fi”确认，或点“系统 Wi-Fi 面板” |
| 认证成功但网页打不开 | 建议确认被拒时认证只对本应用生效；学校也可能只确认门户登录 |
| “当前页面不是预期…” | 用浏览器打开 `http://172.16.253.3/` 对比 |
| “手机 IP 未匹配…” | 新网段/配置变化，核对 `config.js` |
| “学校认证配置已变化” | `pageSetting != 2`，勿强行放行 |
| 账号/网络配置无法解密 | 在对应设置中清除后重设；仍失败清除应用数据 |
| 构建 `JAVA_HOME` 错误 | 安装 JDK 17 或保留 `.tools/jdk` |
| release 未签名 | 恢复 `.signing/release.properties` |

### 10.6 Git

- `main`：0.2.0 基线；`dev`：0.3.x / 0.4.0 开发。
- 提交 `type: 简述`；不提交工具链、签名、研究脚本、dist。

## 11. 已知限制

- 无法枚举系统已保存网络；应用内列表只显示系统**当前扫描到**的网络，隐藏 SSID 与不在范围内的网络不会出现。
- 无法直接开关 Wi-Fi；Wi-Fi 关闭时依赖系统确认或半屏面板。
- 首次连接某 AP 必须由系统确认，无法完全静默。
- 只支持开放网络与 WPA2/WPA3 个人版；不支持企业级 802.1X、WEP、WPA1、OWE。
- `WifiNetworkSpecifier` 建立的是应用请求连接；认证后其他应用能否联网依赖系统建议是否被允许。
- 门户仅支持 `ahu.portal`/`172.16.253.3`、IPv4、`pageSetting=2`、方式 1/8；不支持验证码/IPv6。
- 学校接口为 HTTP，账密在查询参数中传输。
- 无后台自动认证/定时重试；UI 文案硬编码；测试非 JUnit/CI；minify 关闭；版本号多处维护。
- 真机待验证：应用内列表、首次确认、免确认重连、Wi-Fi 关闭提示、换网、自动认证、权限拒绝降级。

## 12. 术语

| 术语 | 含义 |
|---|---|
| Dr.COM | 学校认证网关 |
| 门户 / Captive Portal | 未认证时拦截 HTTP 的登录入口 |
| `eportal` | Dr.COM 认证路径前缀 |
| JSONP | `callback({...})` 响应；本项目 `dr1003` |
| `pageSetting` | 选页策略，2=按 IP |
| `ipPageAry` | IP 网段配置数组 |
| `login_method` | 认证方式，支持 1/8 |
| `ss4`/`ss5`/`v46ip` | 页面写入的 MAC/IP 变量 |
| `ret_code` | 学校错误码，2=终端已在线 |
| SSID | Wi-Fi 名称 |
| `WifiNetworkSpecifier` | 应用请求连接某个指定网络的系统 API |
| `WifiNetworkSuggestion` | 向系统建议一个网络，供设备与其它应用使用 |
| SAE / WPA3 | 新一代个人版 Wi-Fi 加密 |
| AAD | AES-GCM 附加认证数据 |

## 附录 A 常量

| 常量 | 值 |
|---|---|
| 认证服务器 | `172.16.253.3` |
| 首页 | `http://172.16.253.3/` |
| 脚本 | `/a41.js` |
| 状态 | `/drcom/chkstatus?callback=dr1003` |
| 配置 | `:801/eportal/extern/20180816/config.js` |
| 登录 | `:801/eportal/?c=Portal&a=login` |
| 默认端口/超时 | 801 / 12 秒 |
| 连接请求超时 | 60 秒 |
| 历史 | 50 条 |
| 单文件上限 | 1 MiB |
| 包名 | `com.ahu.portalhelper` |
| 预览包 | `com.ahu.portalhelper.preview` |

## 附录 B 文件索引

| 文件 | 职责 |
|---|---|
| MainActivity | 界面、应用内网络选择、连接编排、认证 |
| WifiScanner | 系统扫描结果读取、去重、排序 |
| WifiConnector | `WifiNetworkSpecifier` 连接、系统建议 |
| PortalClient | 指定 Network 绑定、HTTP、限制 |
| PortalProtocol | 门户解析/URL/结果 |
| LocalStore | 加密存储 |
| ConnectionSettings | 端口/超时 |
| NetworkProfile | 网络配置与加密方式识别 |
| SignalView/UiIcon | 自绘 UI |
| PreviewCapture | debug 预览 |
| tests | 协议/配置回归 |
