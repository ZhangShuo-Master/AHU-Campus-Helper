# 项目结构与模块说明

> 维护文档 · 对应版本 0.3.1（versionCode 6）· 最后更新 2026-10-27

本文面向后续开发和维护，说明项目目标、目录组织、各模块职责、认证流程、安全边界、测试与发版方式。面向使用者的安装说明见根目录 `README.md`；学校门户的协议证据与边界见 `docs/portal-protocol.md`；最近一次发布验证记录见 `docs/VERIFICATION.md`。

## 1. 项目是什么

### 1.1 目标

面向安徽大学 `ahu.portal` 校园 Wi-Fi 的非官方 Android 认证工具。用户打开应用点击“一键认证”：Android 10+ 上应用先通过系统 `WifiNetworkSpecifier` 连接保存的认证网络，再在本地完成门户页面解析并通过 HTTP GET 向学校 Dr.COM 门户提交账密；Android 10 以下需先手动连接 Wi-Fi。

设计目标：

- 只做一件事：在点击一键认证时连接目标 Wi-Fi 并完成一次门户认证。
- 不需要 Root，不依赖 WebView，不引入第三方运行时。
- 账密与 Wi-Fi 配置只在设备本地加密保存，只发送到固定的学校认证服务器。
- 协议识别失败时停止并给出固定提示，不猜测参数、不反复重试；不做后台自动连接或认证。

### 1.2 非目标（明确不做）

- 不做后台自动登录、定时重连、开机自启或常驻服务；自动连接只发生在用户点击一键认证时。
- 不读取当前已连接 SSID；只有在用户打开“认证网络”选择器时才扫描附近 Wi-Fi，并只显示手机真实扫描到的结果，不生成或手输网络名称。
- 不支持其他学校、其他门户厂商或其他认证方案；服务器地址硬编码为 `172.16.253.3`。
- 不支持企业级加密、隐藏 SSID、WEP/WPA/WAPI/增强开放及需门户页二次确认的加密网络。
- 不做广告、统计、云后台、自动更新、账号同步。
- 不修改学校服务器上的密码，不提供注销入口。

### 1.3 技术栈

| 项目 | 取值 |
|---|---|
| 语言 | 原生 Java 17 |
| 构建 | Gradle 8.9 + Android Gradle Plugin 8.7.3 |
| SDK | compileSdk / targetSdk 35，minSdk 26（Android 8.0） |
| Build Tools | 35.0.0 |
| 包名 | `com.ahu.portalhelper` |
| 第三方依赖 | 无（无 AndroidX、无网络库、无 JSON 库） |
| 界面 | 纯代码构建 View（无 layout XML），自绘图标与插图 |
| 存储 | Android Keystore + AES-256-GCM，JSON 序列化 |

## 2. 快速开始

### 2.1 命令

在项目根目录执行（Windows PowerShell）：

```powershell
# 离线协议测试（不访问网络）
powershell -ExecutionPolicy Bypass -File tools/test.ps1

# release 构建 + lint
powershell -ExecutionPolicy Bypass -File tools/build.ps1

# 只跑部分 Gradle 任务
powershell -ExecutionPolicy Bypass -File tools/build.ps1 -Tasks assembleDebug

# 打包 dist（APK、源码包、SHA256SUMS）
python tools/package.py

# 生成界面预览图（需已安装 debug 预览包并连接设备）
powershell -ExecutionPolicy Bypass -File tools/capture-preview.ps1 -Scenario ready
```

`tools/test.ps1` 的预期输出：

```
PortalProtocol: 117 assertions passed; no network requests performed.
NetworkProfile: 31 assertions passed; no network requests performed.
```

APK 输出路径：`app/build/outputs/apk/release/app-release.apk`。

### 2.2 便携工具链

当前机器在 `.tools/` 下准备了隔离工具链，脚本会自动设置环境变量：

| 路径 | 内容 |
|---|---|
| `.tools/jdk/` | JDK 17 |
| `.tools/android-sdk/` | Android SDK（platform 35、build-tools 35.0.0、platform-tools） |
| `.tools/gradle-user-home/` | 独立 Gradle 缓存与 wrapper 分发 |
| `.tools/setup_toolchain.py` | 下载并校验 JDK / SDK / Gradle 压缩包 |
| `.tools/finalize_toolchain.py` | 写入 SDK license、`local.properties`，并在缺失时生成本地发布签名 |

`tools/build.ps1` 的行为：若存在 `.tools`，设置 `GRADLE_USER_HOME`；若存在 `.tools/jdk` 与 `.tools/android-sdk`，还会覆盖 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_SDK_ROOT`，然后调用 `gradlew.bat` 执行 `assembleRelease lintRelease --no-daemon --console=plain`。

### 2.3 本地配置与签名

- `local.properties`：仅包含 `sdk.dir`，被 Git 忽略；换机后需重新生成或由 Android Studio 写入。
- `.signing/release.properties`：签名配置，字段为 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`，被 Git 忽略。
- `.signing/campus-release.jks`：RSA 3072 发布密钥，被 Git 忽略。
- `app/build.gradle` 只有在 `.signing/release.properties` 存在时才启用 release 签名；缺失时仍可构建未签名 release 或 debug 包。
- 签名材料丢失后无法生成可覆盖安装的更新包。证书 SHA-256 见 `docs/VERIFICATION.md`。

## 3. 目录结构

```text
net_android/
├── app/
│   ├── build.gradle                  # 模块配置：版本、签名、lint、debug 后缀
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml   # 权限、备份策略、网络安全配置
│       │   ├── java/com/ahu/portalhelper/
│       │   │   ├── MainActivity.java      # 唯一界面与交互编排
│       │   │   ├── WifiConnector.java     # 系统 Wi-Fi 连接请求（Android 10+）
│       │   │   ├── WifiScanner.java       # 附近真实 Wi-Fi 扫描结果
│       │   │   ├── NetworkProfile.java    # 认证网络配置模型（纯 Java）
│       │   │   ├── PortalClient.java      # Wi-Fi 绑定与 HTTP 传输
│       │   │   ├── PortalProtocol.java    # 门户解析、URL 构造、结果判定（纯 Java）
│       │   │   ├── LocalStore.java        # 账密/网络/历史的加密存储
│       │   │   ├── ConnectionSettings.java# 端口与超时设置
│       │   │   ├── SignalView.java        # 状态插图（自绘）
│       │   │   └── UiIcon.java            # 线性图标（自绘）
│       │   └── res/
│       │       ├── drawable/ic_campus.xml
│       │       ├── values/strings.xml     # 仅有 app_name
│       │       ├── values/styles.xml
│       │       └── xml/                   # 备份排除、数据提取、网络安全配置
│       └── debug/
│           ├── AndroidManifest.xml   # 移除 INTERNET、注册 instrumentation
│           └── java/.../PreviewCapture.java
├── tests/
│   ├── PortalProtocolTest.java     # 纯 Java 离线协议测试（自定义断言）
│   └── NetworkProfileTest.java     # 认证网络配置校验测试
├── tools/
│   ├── build.ps1                     # 构建 + lint
│   ├── test.ps1                      # 编译并运行协议测试
│   ├── capture-preview.ps1           # adb 驱动合成界面截图
│   └── package.py                    # 生成 dist 产物与校验和
├── docs/
│   ├── portal-protocol.md            # 协议证据、参数来源、边界
│   ├── VERIFICATION.md               # 发布验证记录
│   └── ARCHITECTURE.md               # 本文
├── gradle/wrapper/                   # Gradle 8.9 wrapper
├── build.gradle / settings.gradle / gradle.properties
├── gradlew / gradlew.bat
├── README.md                         # 用户说明与源码构建简述
└── .gitignore
```

被 `.gitignore` 排除、但本地可能存在的目录：

| 目录 | 用途 | 是否入库 |
|---|---|---|
| `.tools/` | 便携 JDK、Android SDK、Gradle 缓存 | 否 |
| `.signing/` | 发布密钥与口令 | 否（切勿提交） |
| `.research/` | 抓取的学校门户脚本副本与 `VerifyObserved.java` 核对脚本 | 否 |
| `dist/` | 打包后的 APK、源码 zip、校验和 | 否 |
| `build/`、`app/build/` | Gradle 与预览输出 | 否 |
| `.gradle/`、`.idea/`、`*.iml` | 构建/IDE 缓存 | 否 |
| `local.properties` | 本机 SDK 路径 | 否 |

## 4. 架构总览

### 4.1 分层

```text
                    ┌──────────────────────────────┐
                    │         MainActivity          │
                    │  界面构建 / 状态机 / 对话框    │
                    │  主线程 + 单线程 Executor      │
                    └───┬──────────┬─────────┬─────┘
                        │          │         │
          ┌─────────────▼───┐ ┌────▼───────┐ ┌▼─────────────────────┐
          │  WifiConnector  │ │PortalClient│ │  LocalStore           │
          │  系统 Wi-Fi 请求 │ │Wi-Fi 绑定  │ │  AES-256-GCM 加密     │
          │  (API 29+)      │ │HTTP 传输   │ │  account/network/     │
          └─────────────────┘ └────┬───────┘ │  history              │
                                 ┌─▼─────────┐└──────────────────────┘
                                 │PortalProtocol│  ┌──────────────────┐
                                 │ 纯函数：解析  │  │ ConnectionSettings│
                                 │ 无网络       │  │ 端口801/超时12s    │
                                 └──────────────┘  └──────────────────┘
```

关键约束：

- `PortalProtocol` 与 `NetworkProfile` 不引用任何 Android 类，可在桌面 JVM 上直接测试；前者负责“把页面文本变成会话”“把会话和账密变成 URL”“把响应文本变成结果”，后者描述认证网络并做输入校验。
- `WifiConnector` 是唯一发起系统 Wi-Fi 连接请求的类（Android 10+），只返回系统回调给出的 `Network` 或失败文案。
- `WifiScanner` 是只读的扫描结果适配器，不发起连接、不保存结果；只在用户打开“认证网络”选择器时调用。
- `PortalClient` 是唯一发起 HTTP 请求的类，负责目标固定校验、超时、重定向拦截和取消；既可使用 `WifiConnector` 返回的 `Network`，也可自行查找已连接的 Wi-Fi。
- `MainActivity` 不直接解析协议、不直接拼 URL，只编排调用和展示固定文案。

### 4.2 一次认证的调用链

```text
点击“一键认证”
  → MainActivity.startLogin()
      → LocalStore.loadAccount()、ConnectionSettings.load()
      → 检查“认证网络”配置与 Android 版本
      → [API 29+] 申请附近设备/定位权限
      → 主线程发起 WifiConnector.connect()
          → ConnectivityManager.requestNetwork(WifiNetworkSpecifier)
          → 系统弹窗/自动批准 → onAvailable(Network)
      → executor.execute()
          → LocalStore.saveNetwork(本次网络)
          → PortalClient.login(account, settings, network)
              → GET http://172.16.253.3/                     (首页)
              → PortalProtocol.parseHomepageAlreadyOnline()
              → GET /drcom/chkstatus?callback=dr1003          (只读状态)
              → PortalProtocol.parseStatus()
              → GET /a41.js                                   (门户脚本)
              → GET :801/eportal/extern/20180816/config.js    (网段配置)
              → PortalProtocol.parseSession() + applyStatus()
              → PortalProtocol.loginUrl() + GET /eportal/?c=Portal&a=login
              → PortalProtocol.parseLoginResponse()
              → ConnectivityManager.reportNetworkConnectivity()
          → LocalStore.addHistory(固定结果文案)
      → runOnUiThread → setStatus() + SignalView.setState()
```

## 5. 模块详解

### 5.1 MainActivity.java

职责：唯一的 Activity，纯代码构建界面，持有 `LocalStore`、`PortalClient`、`WifiConnector` 和单线程 `ExecutorService`。

生命周期与安全设置：

| 位置 | 行为 |
|---|---|
| `onCreate` | 添加 `FLAG_SECURE`（禁止截图/最近任务预览）；设置浅色状态栏与导航栏；API 33+ 调用 `setRecentsScreenshotEnabled(false)`；初始化存储、网络客户端与 `WifiConnector`；`buildScreen()`；`refreshNetworkProfile()`；`refreshAccount()` |
| `onResume` | 非认证中时刷新 Wi-Fi 徽标与默认状态 |
| `onDestroy` | 清空待处理的权限请求数据；`wifiConnector.close()` 注销 Wi-Fi 回调；`client.cancel()` 中断 HTTP；`executor.shutdownNow()` |

界面结构（自上而下）：

1. 品牌行：渐变图标、标题“校园网助手”、副标题、“本地版”标签。
2. 连接卡片：Wi-Fi 徽标、目标 SSID、`SignalView` 状态插图、状态标题/说明、“一键认证”主按钮、“系统 Wi-Fi 设置”次按钮。
3. 账号卡片：显示掩码账号或“添加账号”，点击打开账号对话框。
4. 认证网络卡片：显示当前选中的 SSID 与加密方式，点击打开“附近 Wi-Fi”选择器。
5. 工具行：连接记录、连接设置两个入口。
6. 底部：隐私说明文字与“隐私与使用说明 · v0.3.1”按钮。

响应式规则：`fontScale > 1.3` 或 `screenWidthDp < 360` 时，连接卡片顶部信息、工具行改为纵向排列，避免大字或窄屏重叠。

关键方法：

| 方法 | 说明 |
|---|---|
| `buildScreen()` | 全部视图在此构建；颜色常量集中在类顶部（`INK`、`GREEN` 实为靛蓝 `#4F46E5`、`MUTED`、`BG`、`PALE`、`SUCCESS`、`WARNING`） |
| `refreshAccount()` | 读取账号，成功则显示 `mask(username) + " · 已加密保存"`；解密失败则提示到账号设置处理 |
| `refreshNetworkProfile()` | 读取 `network.v1.enc`；不存在时使用默认 `ahu.portal`/开放网络；解密失败则置 `networkProfileUnreadable` 并提示清除 |
| `updateNetwork()` | 通过 `PortalClient.findWifi()` 判断当前是否已有 Wi-Fi；更新徽标与默认状态文案；未保存网络时提示先选择，已保存时 API 29+ 显示“将自动连接”，以下显示“等待 Wi-Fi” |
| `startLogin()` | 校验账号与网络配置；未保存网络时先打开选择器；API 29+ 再申请权限并启动 `WifiConnector`，连接成功后进入 `runLogin()`；API 26–28 要求已有 Wi-Fi，直接进入 `runLogin()` |
| `continueLogin()` | 计算缺失权限并请求；无缺失时调用 `wifiConnector.connect()`，等 `onAvailable` 再认证 |
| `requiredWifiPermissions()` | API 33+ 返回 `NEARBY_WIFI_DEVICES`；API 29–32 返回 `ACCESS_FINE_LOCATION` 与 `ACCESS_COARSE_LOCATION`；其他返回 null |
| `runLogin()` | 在 executor 中保存本次网络（自动连接路径）、调用 `client.login(account, settings, network)`、写历史，回主线程更新状态 |
| `finishConnectionFailure()` | 系统 Wi-Fi 连接失败时写历史并显示固定文案 |
| `setBusy()` | 禁用主按钮与账号/网络/设置/记录/Wi-Fi 入口，调整透明度；按钮文案由 `busyText` 决定（连接中/认证中） |
| `setStatus(title, body, remember)` | 更新标题/说明；`remember=true` 表示这是结果状态；据此设置 `SignalView` 状态和标题颜色 |
| `showAccount()` | 账号对话框：账号、密码、“显示密码”开关、保存、清除账号；输入长度上限 256 |
| `showNetwork()` | 检查定位/附近设备权限和系统定位开关，扫描手机当前可见的真实 Wi-Fi；列表显示 SSID、自动识别的加密方式和信号，选中后保存。不可支持的加密方式标记为不可选 |
| `requiredScanPermissions()` | Wi-Fi 扫描需要 `ACCESS_FINE_LOCATION`（所有版本），Android 13+ 还需 `NEARBY_WIFI_DEVICES` |
| `showNetworkList()` | `AlertDialog.setItems` 展示扫描结果，支持重新搜索；不提供手输 SSID |
| `showPasswordFor()` | 加密方式由扫描结果固定；仅 WPA2/WPA3 显示密码输入，已保存的同网络密码会预填 |
| `saveNetworkProfile()` | 加密保存选中的网络，切换网络时移除旧系统建议 |
| `showHistory()` | 倒序显示最近 50 条记录（`MM-dd HH:mm:ss`），支持清空 |
| `showSettings()` | 端口（1–65535，默认 801）与超时（5–60 秒，默认 12），支持恢复默认 |
| `showPrivacy()` | 固定的隐私与边界说明 |
| `openWifi()` | API 29+ 打开 Wi-Fi 面板，否则打开系统 Wi-Fi 设置 |
| `input()` | 统一输入框样式；禁用自动填充、状态保存与 `freezesText`；密码使用 `PasswordTransformationMethod` |
| `secureDialog()` / `styleDialog()` | 对话框同样加 `FLAG_SECURE`，统一按钮颜色与最小高度 |

**维护注意（重要耦合）：** `setStatus()` 通过标题字符串判断成功状态：

```java
boolean success = "当前设备已认证".equals(title) || "学校认证已通过".equals(title);
```

修改这两个标题文案时，必须同步修改该判断，否则成功状态会失去绿色标题和插图状态。更稳妥的重构方向是改为显式的状态枚举，但这属于功能改动，需单独评估。

线程模型：`WifiConnector` 的系统回调固定在主线程 `Handler`；HTTP 与文件写入在单线程 `executor` 中执行；所有 View 操作通过 `runOnUiThread` 回到主线程。`busy` 防止重复点击，认证期间禁用主按钮与五个主要入口（隐私说明按钮仍可打开）。没有应用层重试循环，也不会在后台自动连接或认证。

权限降级：权限被拒绝时，如果已有可用 Wi-Fi，则用当前网络按旧流程认证；否则提示手动连接。API 26–28 不申请新权限，直接走“先手动连接、再一键认证”的路径。

### 5.2 PortalClient.java

职责：选择正确的 Wi-Fi 网络、执行受限 HTTP GET、把底层异常映射为固定的用户文案、支持取消。

Wi-Fi 选择：

- `login(account, settings, preferredNetwork)`：若提供 `preferredNetwork`（来自 `WifiConnector.onAvailable()`），直接使用该系统回调返回的 `Network`，保证请求与刚连接的目标网络一致。
- 未提供时走 `login(account, settings)`：`findWifi()` 先看 `getActiveNetwork()`，若是 Wi-Fi 且不是 VPN 则直接使用；否则遍历 `getAllNetworks()` 找第一个满足条件的 Wi-Fi。
- 通过 `Network.openConnection(url, Proxy.NO_PROXY)` 绑定到该 Wi-Fi，即使移动数据是默认网络也不会走蜂窝。
- 没有 Wi-Fi 时直接提示“请先连接 ahu.portal，再点击一键认证。”

请求约束（`get()`）：

| 约束 | 实现 |
|---|---|
| 协议 | 只允许 `http` |
| 主机 | 必须是 `172.16.253.3`（`HOST` 常量）；拒绝 `userInfo` 与 `ref` |
| 代理 | `Proxy.NO_PROXY` |
| 重定向 | `setInstanceFollowRedirects(false)`；3xx 直接报错“认证地址发生跳转，已停止发送” |
| 超时 | 连接与读取均为 `settings.timeoutSeconds`；读取循环另有总截止时间 |
| 缓存 | `setUseCaches(false)` + `Cache-Control: no-store` |
| 响应码 | 非 200 视为服务不可用 |
| 大小 | 响应上限 1 MiB；超过则停止处理 |
| 编码 | 解析 `Content-Type` 的 `charset`，缺失或非法时回退 UTF-8 |
| 取消 | `cancel()` 置位并 `disconnect()`；读取循环每块检查 `cancelled` 与线程中断 |

固定请求头：`User-Agent: Mozilla/5.0 (Linux; Android 15) CampusHelper/0.1`、`Referer: http://172.16.253.3/`。

认证阶段与错误映射：

| `phase` 取值 | 触发点 |
|---|---|
| 访问认证首页 | 首次 GET 首页 |
| 检查在线状态 | GET `/drcom/chkstatus` |
| 读取认证脚本 | GET `/a41.js` |
| 读取认证配置 | GET `config.js` |
| 提交认证 | GET 登录接口 |

- `SocketTimeoutException` → `<phase>超时，认证结果未确认。请查看 Wi-Fi 状态后再试。`
- 其他 `IOException` → `<phase>失败。请确认已连接 ahu.portal，认证结果未确认。`
- `PortalProtocol.ProtocolException`（本地固定文案）→ 原样展示。
- 其他 `IllegalArgumentException` → 统一“学校认证页面或配置无法识别，请使用网页登录并反馈问题。”，避免异常文本带出 URL 或凭据。

`login()` 的顺序：

1. 首页 GET；若命中 `<!--Dr.COMWebLoginID_3.htm-->` 在线标记，直接返回“已在线”，不读状态接口。
2. 状态接口 GET；`known=false` 时立即报错，**尚未提交账密**。
3. `online=true` 时返回“已在线”。
4. 读取 `a41.js` 与 `config.js`，解析会话并用状态接口补全占位 MAC。
5. 构造登录 URL 并 GET；解析结果；失败则抛出固定文案。
6. 成功后调用 `ConnectivityManager.reportNetworkConnectivity(wifi, true)`，让系统重新评估强制门户状态。

`notifyConnected()` 的异常被吞掉：系统连通性通知不能覆盖学校已确认的登录结果。

### 5.3 PortalProtocol.java

职责：纯 Java 的门户适配层。不执行 JavaScript，不跟随服务器给出的任何地址，不发起网络请求。

常量：

| 常量 | 值 |
|---|---|
| `HOST` | `172.16.253.3` |
| `HOME_URL` | `http://172.16.253.3/` |
| `SCRIPT_URL` | `http://172.16.253.3/a41.js` |
| `CALLBACK` | `dr1003` |
| `MAX_INPUT` | 512K 字符（所有上游文本的长度上限） |

数据结构：

- `Session`：`ip`、`mac`、`ipv6`、`jsVersion`、`accountPrefix`、`accountSuffix`、`loginMethod`、`pageIndex`、`alreadyOnline`。
- `Result`：`success`、`alreadyOnline`、`message`（只含本地固定文案）。
- `Status`：`known`、`online`、`mac`（只保留归一化 MAC，不含 `uid` 或账号）。
- `ProtocolException`：继承 `IllegalArgumentException`，消息只由本地代码生成。

#### 5.3.1 首页与状态

- `parseHomepageAlreadyOnline(html)`：用多行模式匹配**独立成行**的 `<!--Dr.COMWebLoginID_3.htm-->`。引号内或脚本字符串里的同样文本不算，普通“登录成功”文字也不算。
- `statusUrl()`：`http://172.16.253.3/drcom/chkstatus?callback=dr1003`。
- `parseStatus(body)`：只接受顶层 `result` 为 `1`/`"1"`（在线）或 `0`/`"0"`（离线）；其他值、布尔、嵌套、重复键均判为未知。`ss4` 归一化后必须是 12 位十六进制，且不能是 `000000000000` / `111111111111` 占位。
- `applyStatus(session, status)`：仅当会话 MAC 是占位值时用状态接口的有效 MAC 补全；已有真实 MAC 不覆盖。

#### 5.3.2 配置与网段匹配（`parseSession`）

输入：首页 HTML、`a41.js`、`config.js`。

1. 检查首页在线标记：命中则返回空会话（`alreadyOnline=true`），后续不会提交。
2. 首页必须包含独立成行的 `<!--Dr.COMWebLoginID_0.htm-->`，否则报“当前页面不是预期的校园网认证页”。
3. 提取客户端 IP，优先级：`v46ip` → `ss5` → `v4ip`；都没有时尝试把 8 位十六进制 `ss3` 转成点分 IPv4。
4. 校验 IPv4 合法，拒绝 `0.0.0.0` 与 `255.255.255.255`。
5. `config.js` 的 `pageSetting` 必须为 `2`（按 IP 选页），否则报“学校认证配置已变化”。
6. 解析 `ipPageAry[i] = "..."`，只接受 `i > 0`、字段数为 8、第 6 个字段（索引 5，审核标志）为 `1` 的行。
7. 每行第 2、3 字段（索引 1、2）是以 `;` 分隔的起止 IP 列表，长度必须一致；按索引升序取**第一个**命中的网段，与网页顺序一致。
8. 第 7 个字段（索引 6）是认证方式，只支持 `1` 与 `8`；其他值报“当前网段的认证方式暂不支持”。
9. `a41.js` 的 `jsVersion` 必须匹配 `[0-9.]{1,20}`。
10. 账号前缀：`accountPrefix=1` 时，`customPerceive=1` 用 `,b,`，否则用 `,1,`；`accountPrefix=0` 时为空。
11. 账号后缀：先取 `accountSuffix`；`machineno` 与网段行第 4 字段（索引 3）共同决定“机器号”后缀——网段字段非空且与原机器号不同、长度大于 4 时取末 4 位并加 `@`；字段本身含 `@` 时直接作为后缀。最终后缀长度不超过 64，字符集限 `[A-Za-z0-9@._-]`。
12. MAC 取首页 `ss4`，去 `:` 与 `-`；为空时用 `000000000000`；必须是 12 位十六进制。
13. `eportalv6` 必须为 `0`；非 0 表示学校启用了新的 IPv6 流程，当前版本不支持，直接报错。
14. 返回 `Session`，其中 `ipv6` 固定为空字符串（与当前网页一致）。

`configUrl(script, port)` 从 `a41.js` 的 `page.name` 提取 1–20 位数字作为方案目录，再拼 `.../eportal/extern/<scheme>/config.js`。只允许数字，避免路径穿越。

#### 5.3.3 登录 URL（`loginUrl`）

固定路径：`http://172.16.253.3:<port>/eportal/?c=Portal&a=login`。

参数顺序与来源：

| 参数 | 值 |
|---|---|
| `callback` | `dr1003` |
| `login_method` | 网段匹配得到的 `1` 或 `8` |
| `user_account` | `accountPrefix + username + accountSuffix` |
| `user_password` | 原文密码，UTF-8 百分号编码（空格编码为 `%20`） |
| `wlan_user_ip` | 首页返回的当前手机 IP，绝不使用开发机 IP |
| `wlan_user_ipv6` | 空字符串 |
| `wlan_user_mac` | 首页 `ss4` 或状态接口补全的 MAC |
| `wlan_ac_ip` / `wlan_ac_name` | 空字符串 |
| `jsVersion` | `a41.js` 中的版本 |
| `v` | `System.nanoTime() & 0x7fffffff`，防缓存 |

输入校验：会话不能为空或已在线；账号非空且不超过 256；密码非空且不超过 1024；端口 1–65535。

该方法生成的 URL **包含凭据**：不得打印、持久化、写入历史或界面，也不得跟随其响应中的任何跳转。

#### 5.3.4 结果判定（`parseLoginResponse`）

| 响应 | 判定 |
|---|---|
| `result` 为 `1`、`"1"`、`"ok"` | 成功，`alreadyOnline=false` |
| `result` 为 `0`、`"0"`、`"fail"` 且 `ret_code` 为 `2` 或 `"2"` | 成功，`alreadyOnline=true`（学校定义：终端 IP 已在线；不代表本次账密被校验） |
| `result` 为 `0`/`"0"`/`"fail"`，其他错误码 | 失败；按白名单分类文案，必要时附安全错误码 |
| 其他结构 | 未知，提示打开学校网页确认 |

失败文案分类只匹配**完全相等**的固定文本（中英文），不会把服务器文本拼进界面：

- “已在线 / 已登录 / already online / already logged in” → 提示账号已在线。
- “密码错误 / 账号或密码错误 / password error …” → 提示核对账密。
- “账号不存在 / 用户不存在 / user not found …” → 提示核对账号。
- `ret_code` 为 −999999 至 999999 的整数（或纯数字字符串）时追加“（学校错误码：N）”；小数、布尔、超范围、带其他字符的值一律忽略。

#### 5.3.5 严格 JSON 解析器

内部类 `Json` 是手写解析器，用于处理纯 JSON 或 `dr1003({...})` JSONP：

- 拒绝重复键（防止 `{"result":0,"result":1}` 覆盖）。
- 拒绝嵌套深度超过 20、尾随内容、非法转义、未闭合结构。
- 数字区分整数与小数，`1.5` 不会等于 `1`。
- 不执行任何 JavaScript；`dr1003` 之外的 callback 或 `dr1003(...);alert(1)` 均失败。
- 解析输入上限 512K 字符。

### 5.4 LocalStore.java

职责：设备本地的认证数据存储。写入前加密，读取时校验认证标签；不写明文。

存储位置：`Context.getNoBackupFilesDir()`（应用私有、不参与系统备份/迁移）。

| 文件 | 内容 | AAD |
|---|---|---|
| `account.v1.enc` | `{"version":1,"username":"…","password":"…"}` | `account` |
| `network.v1.enc` | `{"version":1,"ssid":"…","security":0,"passphrase":"…"}` | `network` |
| `history.v1.enc` | `{"version":1,"entries":[{"timestamp":…,"message":"…"}]}` | `history` |

加密格式：

```text
MAGIC(4 字节 'C','P','H',0x01) | IV(12 字节) | AES-GCM 密文与 128 位认证标签
```

- 算法：`AES/GCM/NoPadding`，密钥 256 位。
- 密钥：AndroidKeyStore，别名 `com.ahu.portalhelper.local-store.v1`；`setRandomizedEncryptionRequired(true)`；不要求用户认证。
- 密钥只在没有既有密文文件时创建；若存在任一密文（账号、网络或历史）但密钥丢失，读取会抛错而不是静默重建。
- 写入使用 `AtomicFile`（`.new` / `.bak`），失败时调用 `failWrite`，不主动清除原数据。
- 单文件上限 1 MiB；历史最多 50 条，写入时裁剪最旧记录。
- 账号与网络配置保存前都会先读取旧值：若旧数据损坏，必须显式清除后才能重写，避免覆盖后无法恢复。
- 读取时校验：MAGIC、最小长度、`version == 1`、字段类型与长度；损坏统一抛 `IOException`，消息为本地固定文案。
- `clearAccount()` / `clearNetwork()` / `clearHistory()` 删除后会再次检查 `.bak` 与 `.new` 是否残留。

API：`loadAccount()`、`saveAccount()`、`clearAccount()`、`loadNetwork()`、`saveNetwork()`、`clearNetwork()`、`loadHistory()`（最旧在前）、`addHistory()`、`clearHistory()`。

### 5.5 ConnectionSettings.java

职责：保存非敏感连接参数，同样放在 `noBackupFilesDir`，避免随备份迁移。

- 文件：`connection.properties`（`AtomicFile`）。
- 字段：`port`、`timeoutSeconds`。
- 默认值：`801`、`12`。
- 合法范围：端口 1–65535，超时 5–60 秒；越界抛 `IllegalArgumentException`。
- 文件不存在（含 `.bak`）时返回默认值；内容损坏时抛 `IOException("连接设置损坏，请重新保存。")`。
- 保存失败抛 `IOException("无法保存连接设置。")`。

### 5.6 SignalView.java / UiIcon.java

两者都是自绘 `View`，用于避免引入图片资源和第三方图标库。

`SignalView`：

- 4 个状态：`0` 准备、`1` 认证中、`2` 已认证、`3` 需处理。
- `onMeasure` 以 108dp 为基准取正方形；绘制时缩放到 108×108 坐标。
- 认证中状态绘制旋转弧线；已认证为绿色对勾徽标；需处理为琥珀色感叹号徽标。
- 标记为无障碍忽略（`IMPORTANT_FOR_ACCESSIBILITY_NO`），状态同时由文字表达。
- `setState()` 会裁剪到 0–3 并重绘。

`UiIcon`：

- 支持 `wifi`（默认）、`account`、`history`、`settings`、`shield`、`arrow`、`check`。
- 24dp 基准坐标，`Paint.Style.STROKE` 线宽 1.75（`wifi` 圆点为填充）。
- 同样对无障碍隐藏，由外层控件提供 `contentDescription`。

### 5.7 PreviewCapture.java（debug）

职责：在**隔离的 debug 包**中渲染合成界面并导出 PNG，用于检查布局，不读取正式应用数据、不截屏。

- 仅在 `src/debug` 中编译，作为 `instrumentation` 注册。
- 强制校验 `applicationId` 为 `com.ahu.portalhelper.preview`；debug 变体通过 `applicationIdSuffix '.preview'` 实现隔离。
- debug manifest 用 `tools:node="remove"` 移除 `INTERNET` 权限，因此预览包无法向学校提交认证。
- 场景：`ready`、`success`、`error`、`empty`；除 `empty` 外写入虚构账号 `demo2026` / `preview-only-not-a-real-password`。
- 启动 `MainActivity`，等待 15 秒；通过反射调用 `setStatus`、设置 `networkBadge` 文本、调用 `signalView.setState`。
- 将 decor view 绘制到 `Bitmap`，写入 `files/ui-preview-<scenario>.png`，通过 instrumentation 结果返回文件路径。
- `tools/capture-preview.ps1` 用 `adb shell am instrument` 驱动，在检测到 `stage=waiting_for_activity` 时从 `adb shell` 显式启动预览 Activity（规避部分 OEM 对后台启动的限制），再用 `run-as` 以二进制方式复制 PNG 到 `build/ui-previews/`。

注意：预览包不能用于真实认证；正式发布使用 release APK。

### 5.8 WifiConnector.java 与 NetworkProfile.java

`NetworkProfile` 为纯 Java 配置模型：

- 字段：`ssid`、`security`（`0` 开放 / `1` WPA2 / `2` WPA3）、`passphrase`。
- SSID 不能为空或纯空白，UTF-8 不超过 32 字节，不能含换行或 NUL。
- 开放网络忽略密码；WPA2/WPA3 密码须为 8–63 字符。
- 默认网络：`ahu.portal` + 开放网络（首次使用前的占位）；没有保存过网络时，一键认证会先打开选择器，必须从手机当前扫描结果中选一次。加密方式由扫描结果自动识别，WPA2/WPA3 选中后输入密码。
- `securityFromCapabilities()`：纯 Java 的扫描能力字符串映射，WPA2/WPA3 transition 归为 WPA2，企业级/WEP/WPA/增强开放返回不支持。
- `securityLabel()` 只返回固定中文，供界面展示；不重写 `toString()`，避免密码被意外打印。

`WifiConnector` 封装 Android 10+ 的系统 Wi-Fi 连接：

| 行为 | 实现 |
|---|---|
| 支持版本 | `Build.VERSION.SDK_INT >= 29`；以下版本由 `MainActivity` 走手动连接 |
| 系统建议 | `onAvailable` 后调用 `WifiManager.addNetworkSuggestions()`，让系统在认证后把该网络用于设备互联网；`STATUS_NETWORK_SUGGESTIONS_SUCCESS` 或 `DUPLICATE` 视为成功；失败只追加提示，不阻断认证 |
| 目标过滤 | `WifiNetworkSpecifier.Builder().setSsid(profile.ssid)`；按加密方式调用 `setWpa2Passphrase()` 或 `setWpa3Passphrase()`，开放网络不设密码 |
| 网络请求 | `NetworkRequest` 添加 `TRANSPORT_WIFI`，移除 `NET_CAPABILITY_INTERNET`（门户在系统验证互联网前可访问），设置 specifier |
| 执行 | `ConnectivityManager.requestNetwork(request, callback, mainHandler, 60_000)` |
| 成功 | `onAvailable(Network)` 返回系统网络对象；请求保持注册，直到 Activity 销毁 |
| 失败 | `onUnavailable()` 或异常 → 固定文案；注销回调 |
| 生命周期 | `close()` 注销回调；回调中检查 `activeCallback == this`，忽略被新请求或关闭替换的旧回调 |
| 安全 | 不打印 SSID 密码；不跟随未知网络；捕获 `SecurityException` / `IllegalArgumentException` / `RuntimeException` 并转成本地文案 |

首次连接某个 AP 时 Android 会显示系统连接确认；用户批准后，对同一 AP 的特定请求系统会跳过确认直接连接（官方“绕过用户批准”行为）。这使第二次起的一键认证通常无需再确认；如果用户“忘记”该网络或拒绝，下一次仍需确认。

**为什么还要 Suggestion：** 官方说明 `WifiNetworkSpecifier` 的连接不保证给应用或设备提供互联网，因此连接成功后同时添加 `WifiNetworkSuggestion`；系统可能显示一次“允许保存网络”的确认。用户拒绝时，应用仍完成本次认证，但会在结果里提示“认证可能只对本应用生效”。切换或清除网络时，`MainActivity` 调用 `removeSuggestion(旧配置)`，避免系统继续自动加入旧网络。

**平台限制：** 该 API 只支持 Android 10+，且一次请求只能匹配一个 SSID/凭据组合；不支持企业级 802.1X、隐藏 SSID 扫描发现或后台静默连接。应用不读取当前 SSID，因此界面显示的是“保存的目标网络”，不是系统当前网络名。

### 5.9 WifiScanner.java

职责：把系统 Wi-Fi 扫描结果转换成可选择的真实网络列表，不发起认证、不保存结果。

- `startScan()`：调用 `WifiManager.startScan()`；系统限频或权限不足时返回 false，界面继续读取缓存结果。
- `results()`：读取 `getScanResults()`，过滤空 SSID（隐藏网络不显示），按 SSID 去重并保留最强信号，按信号从强到弱排序。
- 使用 `NetworkProfile.securityFromCapabilities()` 解析 `ScanResult.capabilities`，自动得到开放/WPA2/WPA3 或不支持原因；用户不再选择加密方式。
- `securityLabel()` / `signalLabel()` 只返回固定本地文案，避免把扫描原始字符串直接拼进界面。
- 扫描需要前台定位权限和系统定位开关；调用方 `MainActivity` 负责权限请求和开关提示，`WifiScanner` 自身捕获 `SecurityException` 返回空列表。
- 列表只来自手机当前扫描结果，绝不把保存过但当前不可见的网络混入；找不到时提示重新搜索。

## 6. 认证流程与判定规则

### 6.1 完整时序

```text
点击“一键认证”
        │
        ├─ 尚未选择网络 → 打开附近 Wi-Fi 扫描选择器 → 用户从真实结果中选一个 → 保存
        │
        ├─ API 26–28 → 已连 Wi-Fi？是→认证；否→提示手动连接并打开系统设置
        │
        └─ API 29+
             │  缺少附近设备/定位权限 → 系统权限请求 → 拒绝则尝试当前 Wi-Fi
             ▼
        WifiConnector.connect(保存的 NetworkProfile)
             │  首次：系统连接确认；已批准：直接连接
             ├─ onUnavailable / 超时 → 固定失败提示，不提交账密
             ▼
        onAvailable(Network)
             │  注册系统 Wi-Fi 建议（可选提示）；保存本次网络为默认
             ▼
GET http://172.16.253.3/  ── 含 <!--Dr.COMWebLoginID_3.htm--> ──→ 已在线，结束
        │
        ▼
GET /drcom/chkstatus?callback=dr1003
        │  unknown → 报错，不提交账密
        │  online=1 → 已在线，结束
        ▼
GET /a41.js → GET /eportal/extern/<name>/config.js
        │
        ▼
parseSession：pageSetting=2、IP 命中 ipPageAry、method ∈ {1,8}、eportalv6=0
        │  任一不满足 → 报错，不提交账密
        ▼
applyStatus：占位 MAC 用状态接口补全
        │
        ▼
GET /eportal/?c=Portal&a=login（携带账密）
        │
        ▼
parseLoginResponse
        ├─ result=1/ok → 成功
        ├─ result=0 + ret_code=2 → 当前设备已在线
        └─ 其他 → 失败/未知
        │
        ▼
reportNetworkConnectivity → 写一条历史 → 更新界面
```

### 6.2 “已在线”的三种来源

1. 首页出现独立的 `<!--Dr.COMWebLoginID_3.htm-->`。
2. `/drcom/chkstatus` 顶层 `result=1`。
3. 登录响应 `result=0` 且 `ret_code=2`（学校 `a42.js` 的定义：终端 IP 已经在线）。

三者都显示“当前设备已认证”，并明确提示：这不代表保存的账密被重新校验，也不代表当前账号一定是本机保存的账号。

### 6.3 结果状态机（界面）

| 条件 | 标题 | 插图状态 | 颜色 |
|---|---|---|---|
| 网络配置损坏 | 网络配置需要处理 | 3 需处理 | 琥珀色 |
| 未保存账号 | 先保存账号 | 0 准备 | 墨色 |
| 已保存账号但未选网络 | 先选择认证网络 | 0 准备 | 墨色 |
| 已保存账号与网络 | 准备就绪 | 0 准备 | 墨色 |
| 申请权限 / 连接 Wi-Fi | 正在准备网络 / 正在连接 Wi-Fi… | 1 认证中 | 墨色 |
| 认证中 | 正在认证… | 1 认证中 | 墨色 |
| 成功（新登录） | 学校认证已通过 | 2 已认证 | 绿色 |
| 成功（已在线） | 当前设备已认证 | 2 已认证 | 绿色 |
| 失败/需处理 | 本次认证未完成 / Wi-Fi 连接未完成 等 | 3 需处理 | 琥珀色 |

`resultShown` 标记用户是否刚看到结果；为 `true` 时 `updateNetwork()` 不会用“准备就绪”覆盖结果。修改账号、网络配置后重置。API 26–28 的“等待校园 Wi-Fi”状态仍然存在。

### 6.4 典型失败文案

| 文案 | 含义 / 位置 |
|---|---|
| 请先连接 ahu.portal，再点击一键认证。 | 没有可用 Wi-Fi（`PortalClient.login`） |
| 未能连接目标 Wi-Fi。请确认网络在范围内、名称和密码正确，并在系统弹窗中允许连接；Android 10–12 还需开启系统定位。 | `WifiConnector.onUnavailable` / 60 秒超时 |
| 系统未允许应用连接 Wi-Fi。请授予附近设备或定位权限后重试，也可以在系统 Wi-Fi 设置中手动连接。 | Wi-Fi 请求 `SecurityException` |
| 网络名称、加密方式或密码不符合系统要求，请检查认证网络设置。 | specifier 构造 `IllegalArgumentException` |
| 未获得系统 Wi-Fi 连接权限。请手动连接 … 后重试，或授予权限。 | 权限被拒绝且当前没有 Wi-Fi |
| 当前页面不是预期的校园网认证页，请确认连接 ahu.portal | 首页缺少 `_0` 标记（可能是强制门户劫持或未连接） |
| 学校在线状态接口响应无法识别，尚未提交账号密码。 | `chkstatus` 返回未知结构 |
| 手机 IP 未匹配学校认证配置，请确认连接 ahu.portal 后重试 | `ipPageAry` 无命中，或只命中未启用行 |
| 当前网段的认证方式暂不支持，请使用学校网页登录 | `login_method` 不是 1/8 |
| 学校已启用新的 IPv6 认证流程，请使用网页登录并反馈 | `eportalv6 != 0` |
| 学校认证配置已变化，请使用网页登录并反馈 | `pageSetting != 2` |
| 认证地址发生跳转，已停止发送。请先检查校园 Wi-Fi。 | 3xx 响应 |
| 学校认证服务暂时不可用，请稍后重试。 | 非 200 |
| `<phase>超时，认证结果未确认。` | 连接/读取超时 |
| 无法识别认证结果，请打开学校网页确认 | 登录响应结构变化 |
| 账号数据无法解密，请在账号设置中处理 | 密钥丢失或密文损坏 |
| 配置无法解密，请清除后重设 | 网络配置密文损坏 |

## 7. 本地数据与安全边界

### 7.1 存储清单

| 数据 | 位置 | 形态 | 是否备份 |
|---|---|---|---|
| 账号、密码 | `noBackupFilesDir/account.v1.enc` | AES-256-GCM 密文 | 否 |
| 认证网络（SSID/加密方式/Wi-Fi 密码） | `noBackupFilesDir/network.v1.enc` | AES-256-GCM 密文，AAD=`network` | 否 |
| 连接历史（≤50） | `noBackupFilesDir/history.v1.enc` | AES-256-GCM 密文 | 否 |
| 端口、超时 | `noBackupFilesDir/connection.properties` | 明文属性文件（非敏感） | 否 |
| 加密密钥 | AndroidKeyStore | 系统托管，不可导出 | 不适用 |

备份策略：`allowBackup=false`；`backup_rules.xml` 与 `data_extraction_rules.xml` 对云备份和设备迁移排除所有域。卸载或清除应用数据后必须重新填写账号和网络配置。

### 7.2 权限

| 权限 | 用途 | 类型 |
|---|---|---|
| `INTERNET` | 访问学校门户 | 普通 |
| `ACCESS_NETWORK_STATE` | 查询 Wi-Fi 网络状态 | 普通 |
| `ACCESS_WIFI_STATE` | 读取 Wi-Fi 状态 | 普通 |
| `CHANGE_WIFI_STATE` | 发起系统 Wi-Fi 连接请求 | 普通 |
| `CHANGE_NETWORK_STATE` | `requestNetwork` | 普通 |
| `ACCESS_FINE_LOCATION` | 扫描附近 Wi-Fi（所有受支持版本） | 危险权限，打开选择器时请求 |
| `ACCESS_COARSE_LOCATION` | Android 12 同时声明的兼容权限 | 危险权限，打开选择器时请求 |
| `NEARBY_WIFI_DEVICES` | Android 13+ 连接选中的 Wi-Fi | 运行时权限 |

扫描结果只包含手机当前能看到的 SSID、信号与自动识别的加密方式，仅用于本次选择，不写入磁盘、不写入历史、不上传；应用不保存位置，也不读取当前已连接 SSID。没有存储、通讯录、相机、通知权限。

### 7.3 安全不变量（修改代码时必须保持）

1. **只允许本地固定文案进入界面与历史。** 服务器返回的 `msg`、`rad_user_msg`、URL、异常原文都不得展示、记录或打印；错误码仅接受受限整数。
2. **凭据目标固定。** 所有请求主机必须是 `172.16.253.3`，禁止重定向、`userInfo`、`ref`，禁止使用服务器提供的地址或域名。
3. **不记录凭据。** 不打印请求 URL；`PortalProtocol.loginUrl()` 的结果只作为一次请求使用，不落盘、不写日志。
4. **不使用 WebView、不保存 Cookie、不执行服务器 JavaScript。** 协议解析是纯文本正则与手写 JSON。
5. **本地加密不替代传输安全。** 学校接口是 HTTP GET，账密作为查询参数发送；百分号编码不是加密，路径上的设备可能看到。应用不绕过证书校验，也不假装这段链路是安全的。
6. **失败关闭。** 页面结构、网段、认证方式、IPv6 流程任一未知即停止，不尝试猜测参数；Wi-Fi 连接失败也停止，不向未确认的网络提交账密。
7. **界面防泄露。** `FLAG_SECURE` 覆盖 Activity 与所有对话框；输入框禁用自动填充与状态保存；API 33+ 关闭最近任务截图。
8. **Wi-Fi 配置同样敏感。** `NetworkProfile.passphrase` 只进入加密的 `network.v1.enc`，不写日志、不进历史、不在界面回显（显示密码开关除外）；`toString()` 不输出密码。
9. **连接目标可见。** 只连接用户从本次扫描列表中选中的 SSID；扫描仅在用户打开选择器时进行，不生成网络、不手输 SSID、不自动加入其他网络；系统连接确认不可绕过（首次）。
10. **最小依赖。** 没有第三方运行时 SDK；`android.useAndroidX=false`。

### 7.4 网络与明文流量

- `network_security_config.xml`：全局禁止明文，仅对 `172.16.253.3` 放行明文。
- Manifest 中同时声明 `android:usesCleartextTraffic="false"`；存在 `networkSecurityConfig` 时以网络安全配置为准，因此只有该 IP 可以走 HTTP。修改其中任一文件时都要保持这一组合语义。
- 学校门户当前只提供 HTTP，应用不会尝试无证书校验的 HTTPS；也不把这段链路当作安全传输。

## 8. 测试与验证

### 8.1 离线协议测试

`tests/PortalProtocolTest.java` 是自定义断言的 `main()` 程序，只编译 `PortalProtocol.java`，不依赖 Android SDK，不访问网络。当前共 **117 项断言**。`tests/NetworkProfileTest.java` 单独覆盖认证网络配置与扫描加密类型识别，共 **31 项断言**；`tools/test.ps1` 会依次运行两个测试，合计 148 项。

覆盖范围：

- 动态 IP 读取、`v46ip`/`ss5`/`v4ip`/`ss3` 回退。
- 重叠网段的首匹配优先级、禁用行、未匹配网段、非法 IP。
- 特殊字符密码（空格、`+`、`&`、`=`、`%`、`?`、`#`、中文、反斜杠、换行）的编码往返。
- 固定目标主机、端口范围、路径穿越拒绝。
- `pageSetting` 变化、认证方式 3、缺失首页标记。
- 在线标记（独立注释 vs 引号内文本 vs 普通文字）。
- JSONP/纯 JSON、BOM、嵌套/重复字段、尾随脚本、错误 callback、类型与小数。
- `ret_code=2` 的在线语义、其他错误码、错误文本不回显、错误码边界。
- 状态接口的 MAC 归一化、占位 MAC、未知结构、嵌套/重复字段。
- 异常消息只含本地文案。
- 网络配置：默认 SSID、开放网络丢弃密码、SSID 字节长度、空/空白/换行/超长 SSID、未知加密方式、WPA2/WPA3 密码长度边界。
- 扫描加密类型识别：开放、WPA2、WPA3、WPA2/WPA3 transition、企业级/WEP/WPA1/OWE 拒绝、同配置比较。

运行方式见 2.1；也可手工执行：

```powershell
javac -encoding UTF-8 -d build/protocol-tests app/src/main/java/com/ahu/portalhelper/PortalProtocol.java app/src/main/java/com/ahu/portalhelper/NetworkProfile.java tests/PortalProtocolTest.java tests/NetworkProfileTest.java
java -cp build/protocol-tests PortalProtocolTest
java -cp build/protocol-tests NetworkProfileTest
```

### 8.2 构建与 lint

`tools/build.ps1` 默认执行 `assembleRelease` 与 `lintRelease`：

- `lint { abortOnError true; checkReleaseBuilds true }`，lint 问题会阻断构建。
- release 不启用 `minifyEnabled`、`debuggable=false`。
- 0.3.1 的验证结果：`BUILD SUCCESSFUL`、`No issues found.`；离线测试 148 项通过。详见 `docs/VERIFICATION.md`。

### 8.3 界面预览

流程：

1. `tools/build.ps1 -Tasks assembleDebug`。
2. `adb install -r app/build/outputs/apk/debug/app-debug.apk`（包名 `com.ahu.portalhelper.preview`）。
3. `tools/capture-preview.ps1 -Scenario ready|success|error|empty`。
4. 检查 `build/ui-previews/ui-preview-<scenario>.png`。

预览包与正式包数据隔离、无 INTERNET 权限，仅用于布局检查。

### 8.4 真机与发布验证

`docs/VERIFICATION.md` 记录每次发布的构建、lint、签名、权限、真机范围。当前 0.3.1 已完成构建、lint 与权限核对，真机部分待验证：

- 0.2.0 曾确认小米 15 Ultra / Android 15 覆盖安装成功、账号可保存、重复点击显示“当前设备已认证”。
- 0.3.1 待验证：覆盖安装、附近网络扫描列表、首次权限与连接确认、第二次免确认、离开后回连一键认证、WPA2 网络、权限拒绝降级。
- 界面预览（0.2.0）准备/成功/失败无重叠；0.3.1 新增网络选择器后需重新渲染检查。

真机验证时不要导出账密、完整请求 URL 或包含凭据的抓包；只反馈界面固定文案。

## 9. 构建产物与发布

### 9.1 APK

- 输出：`app/build/outputs/apk/release/app-release.apk`。
- 签名：存在 `.signing/release.properties` 时使用 `campus-release.jks`（RSA 3072）；签名方案 v2，minSdk 26 无需 v1。
- 校验命令（路径按本机 SDK 调整）：

```powershell
.tools/android-sdk/build-tools/35.0.0/apksigner.bat verify --print-certs app/build/outputs/apk/release/app-release.apk
.tools/android-sdk/build-tools/35.0.0/zipalign.exe -c -v 4 app/build/outputs/apk/release/app-release.apk
```

### 9.2 dist 源码包

`tools/package.py` 的行为：

1. 从 `app/build.gradle` 读取 `versionName`。
2. 复制 release APK 为 `dist/AHU-Campus-Helper-<version>.apk`。
3. 复制 `README.md` 为 `dist/使用说明.md`，复制 `docs/VERIFICATION.md`。
4. 按**白名单**打包源码：根构建文件、`app/src`、`tests`、`docs`、`tools` 下的脚本、`gradle/wrapper`。
5. 断言压缩包内不含 `.jks` 或 `local.properties`，且不包含 `.signing`、`.research`、`.tools`、`build`。
6. 生成 `dist/SHA256SUMS.txt`。

`dist/` 被 Git 忽略，发布产物需单独归档。

## 10. 维护指南

### 10.1 修改协议或适配学校变更

1. 先只读抓取学校公开首页、`a41.js`、`config.js`，放入 `.research/`（已被忽略），不要提交脚本副本。
2. 用 `.research/VerifyObserved.java` 或临时脚本核对真实脚本与解析假设。
3. 修改 `PortalProtocol` 时保持纯 Java、无网络、无 Android 依赖。
4. 在 `tests/PortalProtocolTest.java` 增加正例与反例；所有未知结构必须失败关闭。
5. 同步更新 `docs/portal-protocol.md`（证据、参数来源、边界）和本文第 5.3、6 节。
6. 运行 `tools/test.ps1`、`tools/build.ps1`，再按 8.4 做真机验证。
7. 若新增认证方式或 IPv6，需明确 UI 提示与回退策略，不得静默猜测参数。

常见改动点：

- 学校更换方案目录：`page.name` 已动态解析，通常无需改代码；验证 `configUrl` 的正则。
- 新增网段：`ipPageAry` 动态解析，通常无需改代码；确认新网段的 `login_method` 在支持列表。
- 新增认证方式：扩展 `parseSession` 中 `method != 1 && method != 8` 的判断，并确认登录参数差异。
- 学校启用 IPv6：当前直接拒绝；需要新增参数与 IPv6 地址处理，不能只删掉检查。
- 学校改用 HTTPS：需要证书策略与网络安全配置同步调整，不能简单关闭校验。

### 10.2 修改界面

- 所有界面在 `MainActivity.buildScreen()` 中以代码构建；`res/values/strings.xml` 只有 `app_name`，其余文案硬编码在 Java 中。若要国际化，需要先把文案抽取到资源，这是一次独立重构。
- 保持 `FLAG_SECURE`、输入框禁用自动填充/保存、对话框同样加 `FLAG_SECURE`。
- 修改 `setStatus` 的成功标题时同步修改其字符串判断（见 5.1）。
- “认证网络”点击后先申请定位/附近设备权限并检查系统定位开关，再扫描附近真实 Wi-Fi；列表用 `AlertDialog.setItems` 展示，加密方式由扫描结果自动识别，WPA2/WPA3 才要求输入密码。不要在界面恢复手输 SSID 或加密方式下拉框。
- 损坏的网络配置只能先清除，清除后重新打开选择器；不要静默覆盖。
- 新增图标：在 `UiIcon` 的 `switch` 中增加分支，保持 24×24 坐标系与线宽。
- 新增插图状态：同步 `SignalView.setState` 的 0–3 约定与 `setStatus` 的映射。
- 大字/窄屏适配：用 `fontScale > 1.3` 或 `screenWidthDp < 360` 的现有分支验证；用 `capture-preview.ps1` 或真机检查重叠。
- 新增可点击卡片时设置 `setFocusable(true)` 与 `contentDescription`，保证无障碍可聚焦。
- 新增入口时记得加入 `setBusy()` 的禁用列表，避免认证中并发修改配置。

### 10.3 修改自动连接与本地存储

- `WifiConnector` 的请求超时为 60 秒；回调在主线程。若调整，需同时检查 `onUnavailable` 与 Activity 销毁后的回调抑制。
- `WifiNetworkSpecifier` 的安全类型必须与真实网络一致；开放网络不要设置密码，WPA2/WPA3 不要混用。
- 不要改为后台静默连接或定时认证；Android 10+ 的首次连接确认由系统控制，无法绕过。
- 修改 JSON 结构时必须提升 `version` 并实现迁移；当前读取只接受 `version == 1`。
- 保持 AAD 与文件用途绑定（`account` / `network` / `history`），不要复用同一 AAD。
- 不要把明文写入 `SharedPreferences`、普通文件或日志。
- 保持 `AtomicFile` 写入与失败回滚；不要静默删除无法解密的数据。
- 历史记录只存固定结果文案，禁止写入账号、Wi-Fi 密码、URL、服务器原文。
- 如需扩大历史上限，同时调整 `HISTORY_LIMIT` 与读取时的数量校验。

### 10.4 发版清单

版本号出现的位置：

| 位置 | 当前值 |
|---|---|
| `app/build.gradle` `versionCode` | 6 |
| `app/build.gradle` `versionName` | `0.3.1` |
| `MainActivity` 底部按钮文案 | `v0.3.1` |
| `README.md` | 版本说明、APK 文件名、隐私清单 |
| `docs/VERIFICATION.md` | 标题与版本说明 |
| `docs/ARCHITECTURE.md` | 文首版本标注与版本表 |
| `tools/package.py` | 自动读取 `versionName`，无需手改 |

步骤：

1. 更新上述版本号与 `docs/VERIFICATION.md`。
2. `tools/test.ps1` 全部通过。
3. `tools/build.ps1`（`assembleRelease` + `lintRelease`）。
4. `apksigner verify`、`zipalign -c` 校验。
5. `python tools/package.py` 生成 dist 与 SHA256SUMS。
6. 真机覆盖安装，按 8.4 检查。
7. 提交并打标签（如 `v0.3.1`），不要提交 `.signing/`、`.tools/`、`.research/`、`dist/`。

签名密钥与口令必须单独备份；丢失后无法覆盖安装旧版本。

### 10.5 常见问题排查

| 症状 | 可能原因 | 处理 |
|---|---|---|
| 点认证后一直停在“正在连接 Wi-Fi…” | 目标网络不在范围、密码/加密方式不符、系统弹窗被忽略 | 检查 SSID 与加密方式；确认 Wi-Fi 已开启；60 秒超时后重试 |
| “系统未允许应用连接 Wi-Fi” | 拒绝附近设备/定位权限，或系统策略限制 | 在系统应用权限中授予附近设备（Android 13+）和定位（扫描必需） |
| 打开认证网络没有反应/列表为空 | 未授予定位权限、系统定位关闭、Wi-Fi 未开启或扫描被限频 | 授予定位权限、打开系统定位与 Wi-Fi，点“重新搜索” |
| “未能连接目标 Wi-Fi” | 密码错误、开放/WPA2 选错、AP 拒绝 | 修改认证网络；用系统 Wi-Fi 设置手动验证同一密码 |
| 一直提示“请先连接 ahu.portal” | 未获得 Wi-Fi、只连了移动数据、Wi-Fi 被识别为 VPN | 检查系统 Wi-Fi；关闭 VPN |
| “当前页面不是预期的校园网认证页” | 未连校园网、门户劫持、学校改版 | 用浏览器打开 `http://172.16.253.3/` 对比 |
| “手机 IP 未匹配学校认证配置” | 新网段未在 `ipPageAry` 启用、IP 变化 | 核对 `config.js` 与当前 IP |
| “学校认证配置已变化” | `pageSetting` 不再是 2 | 重新核对协议，勿强行放行 |
| “当前网段的认证方式暂不支持” | 新 `login_method` | 分析网页登录参数后再扩展 |
| “学校已启用新的 IPv6 认证流程” | `eportalv6 != 0` | 需要新增 IPv6 适配 |
| “认证地址发生跳转” | 强制门户劫持或 DNS 干扰 | 检查 Wi-Fi，勿跟随跳转 |
| “账号数据无法解密” | Keystore 密钥丢失、系统迁移、密文损坏 | 账号设置中清除后重填；仍失败则清除应用数据 |
| “网络配置需要处理” | `network.v1.enc` 损坏或密钥不匹配 | 认证网络卡片中清除配置后重设 |
| 认证成功但网页打不开 | 学校仅确认门户登录，外网/DNS 仍可能异常 | 用浏览器验证；不是应用能保证的范围 |
| 构建报 `JAVA_HOME` 错误 | 未安装 JDK 17 或 `.tools/jdk` 缺失 | 安装 JDK 17 或运行 `.tools/setup_toolchain.py` |
| release 未签名 | `.signing/release.properties` 缺失 | 恢复签名材料或改用 debug |

### 10.6 Git 工作流约定

- `main`：0.2.0 原始基线，只保留可发布的稳定状态；0.3.x 的改动位于 `dev`，验证通过后再合并。
- `dev`：日常开发分支；功能与文档改动先在此提交。
- 提交信息建议使用 `type: 简述`（如 `fix: 修正状态接口 MAC 补全`、`docs: 补充模块说明`）。
- 不要提交 `.tools/`、`.signing/`、`.research/`、`dist/`、`local.properties`；`.gitignore` 已覆盖，新增本地目录时先确认。
- `gradlew` 在索引中保留了可执行位；跨平台检出时不要丢失。

## 11. 已知限制与待办

协议与网络：

- 仅适配 `ahu.portal` / `172.16.253.3` 的 Dr.COM 门户；当前观察到的方案目录为 `20180816`，`pageSetting=2`。
- 仅支持 IPv4；`ipv6` 固定为空，`eportalv6 != 0` 直接拒绝。
- 仅支持认证方式 `1` 与 `8`；不支持验证码、AC 查询参数、Aruba 其他变体。
- 学校接口为 HTTP GET，账密在查询参数中传输；这是校方协议限制，应用无法在本地修复。
- 服务器地址硬编码，换校区或换门户需要改代码。
- 自动连接仅 Android 10+；Android 8/9 仍需手动连接。Android 首次连接某 AP 必须由系统确认，无法完全静默。
- 自动连接只支持开放网络与 WPA2/WPA3 个人版，不支持企业级 802.1X、隐藏 SSID、WEP/WPA/WAPI/增强开放。
- “认证网络”只显示手机当前扫描到的真实 SSID；首次使用必须先从列表选一次，之后默认使用保存的网络。扫描需要前台定位权限和系统定位开关（Android 13+ 还需附近设备权限）。不提供手输 SSID、不显示隐藏网络。
- 应用不读取当前 SSID；界面显示的是已选中的目标网络，实际是否已连接以系统状态为准。
- `WifiNetworkSpecifier` 建立的连接是应用请求连接，注销回调或进程退出后由系统决定是否保留；认证完成后的外网可用性仍取决于学校网关与系统网络策略。
- “认证网络”需要定位权限和系统定位开关（Android 13+ 还需附近设备权限）；这是系统扫描 Wi-Fi 的硬性要求，不是应用自行读取位置。

功能与工程：

- 无后台自动认证、无定时重试、无开机自启；每次需手动点击。
- UI 文案硬编码在 Java 中，未做资源化与国际化。
- 测试为自定义 `main()` 断言，未接入 JUnit/CI；无自动化真机测试。
- `minifyEnabled=false`，APK 未做代码压缩混淆。
- 版本号在多处手工维护，容易遗漏。
- `setStatus` 依赖标题字符串判断成功状态，属于已知耦合。
- debug 预览包不能认证；release 签名材料不在仓库中。
- 未验证其他厂商/系统版本的 Wi-Fi 绑定、系统弹窗与后台限制差异。

真机待验证项：0.3.1 覆盖安装、附近网络扫描列表、首次权限/连接确认、第二次免确认、WPA2 网络、权限拒绝降级、离开校园后重连再认证、错误账密提示、修改/清除账号与网络、查看/清空记录、其他机型兼容性、窄屏与大字号逐档实测。

## 12. 术语表

| 术语 | 含义 |
|---|---|
| Dr.COM / 城市热点 | 学校使用的校园网认证网关产品 |
| 门户（Portal） | 未认证时拦截 HTTP 请求并展示登录页的认证入口 |
| `eportal` | Dr.COM 的认证接口路径前缀，如 `/eportal/?c=Portal&a=login` |
| JSONP | 用 `<callback>({...})` 包裹 JSON 的响应形式；本项目固定 callback 为 `dr1003` |
| `pageSetting` | 门户选页策略；`2` 表示按客户端 IP 选择页面 |
| `ipPageAry` | 按 IP 网段列出页面与认证方式的配置数组 |
| `login_method` | 网段对应的认证方式；当前支持 `1`（Portal）与 `8`（XML/Aruba 变体） |
| `jsVersion` | 门户脚本版本，登录请求需回传 |
| `ss4` / `ss5` / `v46ip` | 门户页面写入的客户端 MAC / IPv4 / IP 变量 |
| `ret_code` | 登录响应中的学校错误码；`2` 表示终端 IP 已在线 |
| AAD | AES-GCM 的附加认证数据；本项目用 `account` / `network` / `history` 区分用途 |
| 强制门户（Captive Portal） | 系统检测到需登录的网络时弹出的认证页机制 |

## 附录 A 关键常量速查

| 常量 | 值 | 位置 |
|---|---|---|
| 认证服务器 | `172.16.253.3` | `PortalProtocol.HOST` |
| 首页 | `http://172.16.253.3/` | `PortalProtocol.HOME_URL` |
| 门户脚本 | `http://172.16.253.3/a41.js` | `PortalProtocol.SCRIPT_URL` |
| 状态接口 | `/drcom/chkstatus?callback=dr1003` | `PortalProtocol.statusUrl()` |
| 配置接口 | `http://172.16.253.3:801/eportal/extern/20180816/config.js` | `PortalProtocol.configUrl()` |
| 登录接口 | `http://172.16.253.3:801/eportal/?c=Portal&a=login` | `PortalProtocol.loginUrl()` |
| JSONP callback | `dr1003` | `PortalProtocol.CALLBACK` |
| 默认端口 | `801` | `ConnectionSettings` 默认值 |
| 默认超时 | `12` 秒 | `ConnectionSettings` 默认值 |
| 端口范围 | 1–65535 | `ConnectionSettings` |
| 超时范围 | 5–60 秒 | `ConnectionSettings` |
| 单次响应上限 | 1 MiB | `PortalClient.get()` |
| 解析输入上限 | 512K 字符 | `PortalProtocol.MAX_INPUT` |
| 默认认证网络 | `ahu.portal` / 开放网络 | `NetworkProfile.defaultCampus()` |
| Wi-Fi 连接超时 | 60 秒 | `WifiConnector.CONNECT_TIMEOUT_MS` |
| 支持自动连接的系统 | Android 10+（API 29） | `WifiConnector.isSupported()` |
| 历史上限 | 50 条 | `LocalStore.HISTORY_LIMIT` |
| 单文件上限 | 1 MiB | `LocalStore.MAX_FILE_BYTES` |
| IV 长度 | 12 字节 | `LocalStore.IV_LENGTH` |
| Keystore 别名 | `com.ahu.portalhelper.local-store.v1` | `LocalStore.KEY_ALIAS` |
| 正式包名 | `com.ahu.portalhelper` | `app/build.gradle` |
| 预览包名 | `com.ahu.portalhelper.preview` | `applicationIdSuffix` |

## 附录 B 文件与职责索引

| 文件 | 职责 | 修改频率 |
|---|---|---|
| `MainActivity.java` | 界面、交互、状态机、对话框 | 高 |
| `WifiConnector.java` | 系统 Wi-Fi 连接请求与回调 | 中 |
| `WifiScanner.java` | 附近真实 Wi-Fi 扫描结果与加密识别 | 中 |
| `NetworkProfile.java` | 认证网络配置模型与校验 | 中 |
| `PortalProtocol.java` | 门户解析、URL、结果判定 | 学校改版时 |
| `PortalClient.java` | Wi-Fi 绑定、HTTP、超时、取消 | 低 |
| `LocalStore.java` | 加密存储、历史裁剪 | 低 |
| `ConnectionSettings.java` | 端口/超时读写 | 低 |
| `SignalView.java` | 状态插图 | 界面调整时 |
| `UiIcon.java` | 线性图标 | 界面调整时 |
| `PreviewCapture.java` | debug 合成截图 | 低 |
| `AndroidManifest.xml` | 权限、备份、明文策略 | 低（谨慎） |
| `app/build.gradle` | 版本、签名、lint | 每次发版 |
| `tests/PortalProtocolTest.java` | 协议回归测试 | 每次协议改动 |
| `tests/NetworkProfileTest.java` | 网络配置校验测试 | 网络配置改动 |
| `tools/*.ps1`、`tools/package.py` | 构建、测试、预览、打包 | 低 |
| `docs/portal-protocol.md` | 协议证据与边界 | 协议改动时 |
| `docs/VERIFICATION.md` | 发布验证记录 | 每次发版 |
| `docs/ARCHITECTURE.md` | 项目结构与模块说明（本文） | 结构或流程改动时 |
