# 项目结构与模块说明

> 维护文档 · 对应版本 0.3.2（versionCode 7）· 最后更新 2026-10-27

本文面向后续开发和维护。用户安装说明见 `README.md`；学校门户协议证据见 `docs/portal-protocol.md`；发布验证记录见 `docs/VERIFICATION.md`。

## 1. 项目是什么

### 1.1 目标

面向安徽大学 `ahu.portal` 的非官方 Android 校园网认证工具。用户点“认证网络”打开**手机系统 Wi-Fi 列表**，在系统界面连接校园网络；返回应用后读取当前 SSID 并记住。点“一键认证”时：

- 当前已连接记住的网络：直接提交学校门户认证。
- 当前未连接或连接了别的网络：打开系统 Wi-Fi 列表；用户连接后返回，应用自动认证。

### 1.2 非目标

- 不自行扫描或枚举 Wi-Fi，不生成/伪造网络名称，不提供手输 SSID 或加密方式。
- 不保存 Wi-Fi 密码；Wi-Fi 连接、密码、加密类型由 Android 系统设置管理。
- 不做后台自动登录、定时重连、开机自启或常驻服务。
- 不支持其他学校、其他门户；服务器地址固定为 `172.16.253.3`。
- 不做广告、统计、云后台、自动更新、账号同步。

### 1.3 平台限制

Android 不允许普通第三方应用直接读取“设置页里显示的 Wi-Fi 列表”或已保存网络。应用能做的是：

1. 启动系统 Wi-Fi 设置页，由用户查看并选择系统显示的列表；
2. 用户连接后，应用读取当前连接的 SSID（受定位权限和系统定位开关限制）；
3. 认证请求绑定当前 Wi-Fi 的 `Network`。

因此首次选择或换网必须经过系统界面，无法在 Android 10+ 上完全静默切换。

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
NetworkProfile: 9 assertions passed; no network requests performed.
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
│       │   │   ├── MainActivity.java      # 界面、系统 Wi-Fi 列表入口、认证编排
│       │   │   ├── PortalClient.java      # 当前 Wi-Fi 绑定与 HTTP 传输
│       │   │   ├── PortalProtocol.java    # 门户解析/URL/结果判定（纯 Java）
│       │   │   ├── LocalStore.java        # 账密、上次网络、历史的加密存储
│       │   │   ├── ConnectionSettings.java# 端口与超时
│       │   │   ├── NetworkProfile.java    # 上次 Wi-Fi 名称（纯 Java）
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
        ┌──────────────────────────────┐
        │         MainActivity          │
        │ 界面 / 系统 Wi-Fi 入口 / 状态  │
        │ 主线程 + 单线程 Executor       │
        └───────┬──────────────┬────────┘
                │              │
      ┌─────────▼────────┐  ┌──▼──────────────┐
      │  PortalClient     │  │  LocalStore      │
      │  当前 Wi-Fi 绑定   │  │  AES-256-GCM     │
      │  HTTP 传输         │  │  account/network/│
      └─────────┬────────┘  │  history         │
                │           └──────────────────┘
      ┌─────────▼────────────┐  ┌──────────────────┐
      │  PortalProtocol      │  │ ConnectionSettings│
      │  纯函数解析/判定      │  │ 端口801/超时12s   │
      └──────────────────────┘  └──────────────────┘
```

关键约束：

- `PortalProtocol`、`NetworkProfile` 不引用 Android 类，可在桌面 JVM 测试。
- `PortalClient` 是唯一 HTTP 请求类，负责固定目标、超时、禁重定向、取消。
- `MainActivity` 不拼 URL、不解析协议；Wi-Fi 选择交给系统设置页。

## 5. 模块详解

### 5.1 MainActivity.java

职责：唯一 Activity，纯代码构建界面；打开系统 Wi-Fi 列表、读取当前 SSID、编排认证。

生命周期：

| 位置 | 行为 |
|---|---|
| `onCreate` | `FLAG_SECURE`、浅色状态栏、API 33+ 禁止最近任务截图；初始化存储/客户端；`buildScreen()`；`refreshNetworkProfile()`；`refreshAccount()` |
| `onResume` | 若 `awaitingWifiSelection`，调用 `completeWifiSelection()`；否则刷新 Wi-Fi 徽标/状态 |
| `onDestroy` | 清空待处理选择/权限状态；取消 HTTP；关闭 executor |

界面：

1. 品牌行。
2. 连接卡片：Wi-Fi 徽标、当前目标 SSID、状态插图、状态文案、一键认证、系统 Wi-Fi 设置。
3. 账号卡片。
4. 认证网络卡片：显示上次 SSID 或“未选择网络”，点击打开系统 Wi-Fi 列表。
5. 工具行：连接记录、连接设置。
6. 底部隐私说明。

关键方法：

| 方法 | 说明 |
|---|---|
| `refreshNetworkProfile()` | 读取 `network.v1.enc`；不存在则 `networkProfileSaved=false`，显示“未选择网络” |
| `startLogin()` | 校验账号/网络配置；检查读取 SSID 的权限和系统定位开关；当前 Wi-Fi 与记住的 SSID 一致则直接 `runLogin()`，否则 `requestWifiSelection()` |
| `requestWifiSelection(account, settings)` | 记录待认证账号/设置（可为空），置 `awaitingWifiSelection=true`，打开系统 Wi-Fi 设置 |
| `completeWifiSelection()` | 返回应用时读取当前 Wi-Fi 与 SSID；保存 SSID；若有待认证账号则自动 `runLogin()` |
| `currentSsid()` | `WifiManager.getConnectionInfo().getSSID()`，去除引号，过滤 `<unknown ssid>`；异常返回空 |
| `rememberNetwork(ssid)` | 校验并加密保存 `NetworkProfile`，更新界面 |
| `showNetwork()` | 认证网络卡片：必要时请求权限，然后打开系统 Wi-Fi 列表 |
| `requiredWifiInfoPermissions()` | 精确/大致定位 + Android 13+ 附近的设备 |
| `runLogin()` | executor 中调用 `client.login(account, settings, network)`，写历史，回主线程更新 |
| `setBusy()` | 禁用主按钮与账号/网络/设置/记录/Wi-Fi 入口 |
| `setStatus()` | 更新标题/说明和插图；成功标题字符串用于状态判断（见下方耦合） |
| `showAccount()` | 账号/密码对话框，输入上限 256 |
| `showHistory()` | 最近 50 条记录，支持清空 |
| `showSettings()` | 端口、超时 |
| `showPrivacy()` | 固定隐私说明 |
| `openWifi()` | `Settings.ACTION_WIFI_SETTINGS` |

**重要耦合：** `setStatus()` 通过标题字符串判断成功：

```java
boolean success = "当前设备已认证".equals(title) || "学校认证已通过".equals(title);
```

改标题必须同步改判断。

线程：系统设置返回在 `onResume`（主线程）；HTTP 与写文件在单线程 executor；View 操作回主线程。`busy` 防止重复点击。没有后台连接/认证。

### 5.2 PortalClient.java

职责：在指定 Wi-Fi 上执行受限 HTTP GET。

- `login(account, settings, preferredNetwork)`：优先使用 `preferredNetwork`（`onResume` 时由 `findWifi()` 取得）；否则 `findWifi()` 查找当前/任一非 VPN Wi-Fi。
- `Network.openConnection(url, Proxy.NO_PROXY)` 绑定当次 Wi-Fi，不走移动数据。
- 只允许 `http://172.16.253.3`；拒绝 `userInfo`、`ref`、3xx 重定向；非 200 报错。
- 连接/读取超时为 `ConnectionSettings`；响应上限 1 MiB；UTF-8 charset 回退；支持取消。
- 阶段文案：访问认证首页 / 检查在线状态 / 读取认证脚本 / 读取认证配置 / 提交认证。
- 所有异常映射为固定本地文案，不打印 URL/凭据。

### 5.3 PortalProtocol.java

纯 Java 门户适配层，不执行 JS、不跟随服务器地址、不发网络请求。

常量：`HOST=172.16.253.3`、`HOME_URL=http://172.16.253.3/`、`SCRIPT_URL=/a41.js`、`CALLBACK=dr1003`、`MAX_INPUT=512K 字符`。

#### 5.3.1 首页与状态

- `parseHomepageAlreadyOnline`：匹配独立成行的 `<!--Dr.COMWebLoginID_3.htm-->`。
- `statusUrl()`：`/drcom/chkstatus?callback=dr1003`。
- `parseStatus`：顶层 `result` 为 `1`/`"1"` 在线、`0`/`"0"` 离线；其他/布尔/嵌套/重复键为未知；`ss4` 归一化后必须 12 位十六进制且非占位。
- `applyStatus`：只在会话 MAC 为占位值时补全。

#### 5.3.2 配置与网段（parseSession）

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

#### 5.3.3 登录 URL

路径：`http://172.16.253.3:<port>/eportal/?c=Portal&a=login`。

参数：`callback=dr1003`、`login_method`、`user_account=prefix+username+suffix`、`user_password`、`wlan_user_ip`、`wlan_user_ipv6=""`、`wlan_user_mac`、`wlan_ac_ip=""`、`wlan_ac_name=""`、`jsVersion`、`v=nanoTime`。UTF-8 百分号编码，空格 `%20`。

校验：会话非空/未在线；账号 ≤256，密码 ≤1024；端口 1–65535。URL 含凭据，禁止日志/落盘/重定向。

#### 5.3.4 结果判定

| 响应 | 判定 |
|---|---|
| `result` 为 `1`/`"1"`/`"ok"` | 成功 |
| `result` 为 `0`/`"0"`/`"fail"` 且 `ret_code` 为 `2`/`"2"` | 已在线（不证明本次账密被校验） |
| 其他失败 | 失败；白名单分类文案 + 安全错误码 |
| 其他结构 | 未知 |

失败文案只匹配完全相等的固定文本；`ret_code` 仅接受 −999999 至 999999 整数/纯数字字符串。

#### 5.3.5 JSON 解析

手写严格解析器：拒绝重复键、嵌套深度 >20、尾随内容、非法转义、未闭合；区分整数/小数；不执行 JS。

### 5.4 LocalStore.java

- 目录：`noBackupFilesDir`。
- 文件：`account.v1.enc`（AAD=`account`）、`network.v1.enc`（AAD=`network`，仅 `ssid`）、`history.v1.enc`（AAD=`history`）。
- 格式：`MAGIC(4: C,P,H,1) | IV(12) | AES-GCM 密文+128 位 tag`。
- 密钥：AndroidKeyStore 别名 `com.ahu.portalhelper.local-store.v1`，AES-256，随机 IV，不要求用户认证。
- 无密文时按需建密钥；有密文但密钥丢失则报错，不重建。
- `AtomicFile` 写入；单文件 ≤1 MiB；历史 ≤50 条。
- 账号/网络保存前先读取旧值；旧数据损坏必须显式清除，不能静默覆盖。
- 读取校验 MAGIC、版本、字段类型；损坏统一抛本地文案 `IOException`。
- `network.v1.enc` 旧版本可能含 security/passphrase 字段，新版本只读 `ssid`，下次保存时自动清掉旧字段。

API：`loadAccount/saveAccount/clearAccount`、`loadNetwork/saveNetwork/clearNetwork`、`loadHistory/addHistory/clearHistory`。

### 5.5 ConnectionSettings.java

`connection.properties`（`AtomicFile`，noBackupFilesDir）：端口 1–65535（默认 801）、超时 5–60 秒（默认 12）。损坏抛 `IOException`。

### 5.6 SignalView / UiIcon

自绘 View，避免图片/图标库。`SignalView` 0 准备 / 1 认证中 / 2 已认证 / 3 需处理；`UiIcon` 支持 wifi/account/history/settings/shield/arrow/check。两者对无障碍隐藏，由外层文字/控件说明状态。

### 5.7 PreviewCapture（debug）

隔离包 `com.ahu.portalhelper.preview` 的 instrumentation：清除/写入合成账号，启动 Activity，反射设置状态，绘制 decor 到 PNG，输出 `files/ui-preview-<scenario>.png`。debug 包移除 INTERNET，不能真实认证。

## 6. 认证流程

```text
点击“认证网络”或“一键认证”且需换网
  → 检查定位/附近设备权限
  → 打开系统 Wi-Fi 设置（Settings.ACTION_WIFI_SETTINGS）
  → 用户在系统列表中选择并连接
  → 返回应用 onResume
  → 读取当前 SSID，加密保存为上次网络
  → 若有待认证账号：直接进入认证
  → 否则提示点击一键认证

点击“一键认证”且当前 SSID 与上次一致
  → executor
  → GET 首页 → 在线标记？
  → GET /drcom/chkstatus → 未知/在线判定
  → GET /a41.js → GET config.js
  → parseSession + applyStatus
  → GET 登录接口 → parseLoginResponse
  → reportNetworkConnectivity → 写历史 → 更新界面
```

“已在线”来源：首页 `_3` 标记、状态接口 `result=1`、登录 `result=0` 且 `ret_code=2`。均提示“不代表保存账密被重新校验”。

界面状态：未保存账号 → 先保存账号；未选网络 → 先选择认证网络；已选 → 准备就绪；认证中；成功；失败（本次认证未完成 / 尚未连接 Wi-Fi）。`resultShown` 防止 `onResume` 覆盖结果。

典型失败文案：

| 文案 | 含义 |
|---|---|
| 未检测到已连接的 Wi-Fi。请再次点击“认证网络”… | 返回时无 Wi-Fi 或 SSID 不可读 |
| 需要定位权限才能读取当前 Wi-Fi… | 权限被拒绝 |
| 请先连接 ahu.portal，再点击一键认证。 | 无可用 Wi-Fi |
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
| 上次 Wi-Fi 名称 | `network.v1.enc` | 否 |
| 连接历史 ≤50 | `history.v1.enc` | 否 |
| 端口/超时 | `connection.properties` | 否 |
| AES 密钥 | AndroidKeyStore | 不适用 |

权限：

| 权限 | 用途 |
|---|---|
| `INTERNET` | 门户请求 |
| `ACCESS_NETWORK_STATE` | 判断 Wi-Fi 状态 |
| `ACCESS_WIFI_STATE` | 读取 Wi-Fi 信息 |
| `ACCESS_FINE_LOCATION` / `COARSE` | 读取当前 SSID（系统限制） |
| `NEARBY_WIFI_DEVICES` | Android 13+ Wi-Fi 信息 |

不申请修改 Wi-Fi、存储、通讯录、相机、通知权限；Wi-Fi 密码不进入应用。

安全不变量：

1. 只允许本地固定文案进入界面/历史；服务器文本、URL、异常原文不得展示或记录。
2. 目标固定 `172.16.253.3`；禁重定向、userInfo、ref。
3. 不打印/落盘登录 URL 或凭据。
4. 不用 WebView、不执行服务器 JS。
5. 本地加密不替代 HTTP 传输安全。
6. 协议未知/失败关闭，不猜参数。
7. `FLAG_SECURE` 覆盖 Activity/对话框；输入禁用自动填充/状态保存；API 33+ 禁止最近任务截图。
8. Wi-Fi 名称/位置：只读取当前 SSID，不扫描、不保存位置；SSID 加密保存。
9. 连接由系统设置完成，用户可见；应用不静默改 Wi-Fi。
10. 无第三方运行时依赖。

## 8. 测试与验证

`tests/PortalProtocolTest.java`：117 项断言，纯 Java，无网络；覆盖 IP/网段/编码/固定目标/JSONP/在线判定/错误码/脱敏。

`tests/NetworkProfileTest.java`：9 项断言，覆盖 SSID 空/空白/换行/超长/32 字节/Unicode。

`tools/test.ps1` 编译 `PortalProtocol.java`、`NetworkProfile.java` 并运行两个测试；合计 126 项。

`tools/build.ps1` 执行 `assembleRelease` + `lintRelease`；`lint { abortOnError true }`。0.3.2 结果：`BUILD SUCCESSFUL`、`No issues found.`

`docs/VERIFICATION.md` 记录签名、权限、真机范围。0.3.2 尚未真机验证：系统 Wi-Fi 列表返回、SSID 读取、自动认证、换网、权限拒绝。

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
4. 同步 `docs/portal-protocol.md` 与本文 5.3/6。
5. 跑测试、release/lint、真机验证。

### 10.2 改 Wi-Fi 流程

- 不要恢复应用内自建扫描或手输 SSID；Android 系统列表就是唯一可靠来源。
- `showNetwork()`/`requestWifiSelection()` 打开 `Settings.ACTION_WIFI_SETTINGS`；`completeWifiSelection()` 在 `onResume` 读取 SSID。
- 读取 SSID 前必须申请定位/附近设备权限并确认系统定位已开启；`currentSsid()` 处理 `<unknown ssid>`。
- 不要在应用内保存 Wi-Fi 密码；系统负责连接。
- 若未来要自动连接某开放网络，可评估 `WifiNetworkSpecifier`，但需明确系统弹窗、无密码和互联网限制，不能静默绕过。

### 10.3 改存储

- 改 JSON 版本并迁移；当前 `version=1`，network 只读 `ssid`。
- AAD 固定 `account`/`network`/`history`。
- 不写明文密码/SSID 位置到日志；不静默删除损坏数据。
- 历史只存固定结果文案。

### 10.4 发版

版本位置：

| 位置 | 当前 |
|---|---|
| `app/build.gradle` versionCode | 7 |
| versionName | `0.3.2` |
| MainActivity 底部 | `v0.3.2` |
| README | 版本/APK 文件名 |
| docs/VERIFICATION.md | 标题/版本 |
| docs/ARCHITECTURE.md | 文首/版本表 |

步骤：改版本 → `tools/test.ps1` → `tools/build.ps1` → apksigner/zipalign → `tools/package.py` → 真机 → 提交打标。不要提交 `.signing/`、`.tools/`、`.research/`、`dist/`。

### 10.5 排查

| 症状 | 处理 |
|---|---|
| 点认证网络打开系统设置但没有列表 | 系统 Wi-Fi 开关/定位服务；系统设置页本身是否显示网络 |
| 返回后提示尚未连接 | 在系统列表实际连接成功后再返回；确认 Wi-Fi 已开启 |
| 需要定位权限才能读取当前 Wi-Fi | 授予定位/附近设备；这是系统读取 SSID 的限制 |
| 认证成功但网页打不开 | 学校仅确认门户登录，外网/DNS 可能仍异常 |
| “当前页面不是预期…” | 用浏览器打开 `http://172.16.253.3/` 对比 |
| “手机 IP 未匹配…” | 新网段/配置变化，核对 `config.js` |
| “学校认证配置已变化” | `pageSetting != 2`，勿强行放行 |
| 账号/网络配置无法解密 | 在对应设置中清除后重设；仍失败清除应用数据 |
| 构建 `JAVA_HOME` 错误 | 安装 JDK 17 或保留 `.tools/jdk` |
| release 未签名 | 恢复 `.signing/release.properties` |

### 10.6 Git

- `main`：0.2.0 基线；`dev`：0.3.x 开发。
- 提交 `type: 简述`；不提交工具链、签名、研究脚本、dist。

## 11. 已知限制

- 无法枚举系统 Wi-Fi 列表；必须由用户通过系统设置选择。
- 无法在 Android 10+ 静默连接任意 Wi-Fi；首次/换网需要系统界面。
- 读取当前 SSID 依赖定位权限（Android 13+ 还依赖附近设备），权限被拒绝则无法记住网络。
- 只有当前已连接 SSID 与保存值一致时才直接认证；否则会要求打开系统列表。
- 门户仅支持 `ahu.portal`/`172.16.253.3`、IPv4、`pageSetting=2`、方式 1/8；不支持验证码/IPv6。
- 学校接口为 HTTP，账密在查询参数中传输。
- 无后台自动认证/定时重试；UI 文案硬编码；测试非 JUnit/CI；minify 关闭；版本号多处维护。
- 真机待验证：系统列表选择、SSID 读取、返回自动认证、换网、权限拒绝、覆盖安装。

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
| 历史 | 50 条 |
| 单文件上限 | 1 MiB |
| 包名 | `com.ahu.portalhelper` |
| 预览包 | `com.ahu.portalhelper.preview` |

## 附录 B 文件索引

| 文件 | 职责 |
|---|---|
| MainActivity | 界面、系统 Wi-Fi 列表、SSID 读取、认证编排 |
| PortalClient | 当前 Wi-Fi 绑定、HTTP、限制 |
| PortalProtocol | 门户解析/URL/结果 |
| LocalStore | 加密存储 |
| ConnectionSettings | 端口/超时 |
| NetworkProfile | SSID 校验 |
| SignalView/UiIcon | 自绘 UI |
| PreviewCapture | debug 预览 |
| tests | 协议/配置回归 |
