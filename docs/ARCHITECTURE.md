# 项目结构与模块说明

> 维护文档 · 对应版本 0.6.0（versionCode 10）· 最后更新 2026-12-08

本文面向后续开发与维护，并包含本仓库唯一权威的「变更-文档同步矩阵」。用户安装说明见 `README.md`；学校门户协议证据见 `docs/portal-protocol.md`；自动连网说明见 `docs/auto-wifi.md`；当前版本验证记录见 `docs/VERIFICATION.md`；仓库维护总则见 `AGENTS.md`。

## 1. 项目是什么

### 1.1 目标

面向安徽大学 `ahu.portal` 的非官方 Android 校园网认证工具。用户可保持默认上次网络，或在“认证网络 · 记住上次 / 切换”中从手机当前可见的 Wi-Fi 列表中选择网络；点击“一键认证”时：

- **Android 12 及以上（`SDK_INT >= 31`）**：即使当前已连接目标 Wi-Fi，`WifiConnector.connect()` 也跳过同步 `findConnected()` 快速路径，始终等待系统投递带 `FLAG_INCLUDE_LOCATION_INFO` 的匹配网络能力回调后再提交认证。
- **Android 11 及以下（`SDK_INT < 31`）**：先检查同步已连接的目标 Wi-Fi；未连接时在 Android 10+ 尝试 `WifiNetworkSuggestion`，Android 11+ 支持 `Settings.ACTION_WIFI_ADD_NETWORKS` 保存/连接确认，必要时回退系统 Wi-Fi 面板（`Settings.Panel.ACTION_WIFI`），确认匹配目标 SSID 后自动认证。
- 认证过程全程绑定当次确认的 `Network`；若首页在线标记或 `/drcom/chkstatus` 已确认在线则提前结束，不再请求后续脚本、配置或登录接口；认证/在线确认后尽力调用 `reportNetworkConnectivity(wifi, true)` 提示系统复检连通性，不切移动数据也不打开完整系统设置页。

### 1.2 非目标

- 不使用仅限应用内局域网的 `WifiNetworkSpecifier`。
- 不生成或伪造网络名称；列表只来自系统扫描结果，不提供手输 SSID。
- 不在后台定时连接或定时认证；连接只在用户点击后发起。
- 不做后台自动登录、开机自启或常驻服务。
- 不支持其他学校、其他门户；服务器地址固定为 `172.16.253.3`。
- 不做广告、统计、云后台、自动更新、账号同步。

### 1.3 技术栈

| 项目 | 取值 |
|---|---|
| 语言 | 原生 Java 17 |
| 构建 | Gradle 8.9 + AGP 8.7.3 |
| SDK | compileSdk / targetSdk 35，minSdk 26 |
| Build Tools | 35.0.0 |
| 包名 | `com.ahu.portalhelper`（debug 预览变体 `com.ahu.portalhelper.preview`） |
| 第三方依赖 | 无（无 AndroidX、无网络库、无 JSON 库） |
| 界面 | 纯代码 View（无 layout XML），自绘图标/插图 |
| 存储 | Android Keystore + AES-256-GCM，JSON |

## 2. 快速开始

```powershell
# 1. 仓库离线测试（2,730 项断言）
powershell -ExecutionPolicy Bypass -File tools/test.ps1

# 2. release 构建 + lint（支持非 ASCII 路径下自动建立临时 ASCII Junction）
powershell -ExecutionPolicy Bypass -File tools/build.ps1

# 2b. 强制绕过缓存重跑 release + lint
powershell -ExecutionPolicy Bypass -Command "& '.\tools\build.ps1' -Tasks @('assembleRelease', 'lintRelease', '--no-build-cache', '--rerun-tasks')"

# 2c. 单独构建隔离 debug 预览包
powershell -ExecutionPolicy Bypass -Command "& '.\tools\build.ps1' -Tasks @('assembleDebug')"

# 3. 隔离验收打包器与事务恢复（正式 dist/ 提交前置门槛，不触碰正式 dist/）
python -B tools/test_package.py

# 4. 正式打包五件交付至 dist/（内置证书、对齐、文档摘要与源码清单硬校验）
python -B tools/package.py
```

Release APK 输出：`app/build/outputs/apk/release/app-release.apk`；Debug 预览 APK 输出：`app/build/outputs/apk/debug/app-debug.apk`。

## 3. 目录结构

### 3.1 受跟踪源码与文档（共 43 项，与 `tools/package.py` 的 `SOURCE_MANIFEST` 完全一致）

```text
net_android/
├── AGENTS.md                       # 维护与文档同步总则（引用本文第 6 节权威矩阵）
├── README.md                       # 用户安装、使用、安全边界与构建说明（发布复制到 dist/使用说明.md）
├── .gitignore                      # 忽略本地工具链、签名、构建输出、dist/、旧残留目录与本机配置
├── build.gradle / settings.gradle / gradle.properties
├── gradlew / gradlew.bat           # Gradle Wrapper（ZIP 中保留 gradlew 0755 权限）
├── gradle/wrapper/                 # gradle-wrapper.jar + gradle-wrapper.properties
├── app/
│   ├── build.gradle                # 版本号（versionCode 10 / versionName 0.6.0）与签名配置
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/ahu/portalhelper/
│       │   │   ├── MainActivity.java       # 界面、权限流程、连接/认证编排与取消
│       │   │   ├── WifiScanner.java        # 系统扫描结果读取、去重、加密识别
│       │   │   ├── WifiConnector.java      # 系统 Wi-Fi 建议、保存确认 Intent、网络回调监听
│       │   │   ├── ConnectionAttempt.java  # 代次与 SSID 门控（纯 Java）
│       │   │   ├── PortalClient.java       # 指定 Network 上的受限 HTTP 传输
│       │   │   ├── PortalProtocol.java     # Dr.COM ePortal v4.5.2 解析/编码/静态门控（纯 Java）
│       │   │   ├── LocalStore.java         # 账密、认证网络、历史的 AES-256-GCM 加密存储
│       │   │   ├── ConnectionSettings.java # 默认端口 803 与超时 12s
│       │   │   ├── NetworkProfile.java     # 认证网络配置与加密方式识别（纯 Java）
│       │   │   ├── SignalView.java
│       │   │   └── UiIcon.java
│       │   └── res/ (values/xml/drawable)
│       └── debug/
│           ├── AndroidManifest.xml         # 移除 INTERNET 权限的隔离预览清单
│           └── java/com/ahu/portalhelper/PreviewCapture.java
├── tests/
│   ├── PortalProtocolTest.java     # 2,679 项离线协议断言
│   ├── NetworkProfileTest.java     # 39 项 Wi-Fi 配置断言
│   └── ConnectionAttemptTest.java  # 12 项连接状态机断言
├── tools/
│   ├── build.ps1                   # 自动 ASCII 联接 + 便携工具链构建入口
│   ├── test.ps1                    # 纯 Java 离线单元测试入口
│   ├── package.py                  # 可恢复事务发布、APK/源码包硬校验与旧版清理
│   ├── test_package.py             # 31 组隔离打包、故障恢复与边界验收回归入口
│   └── capture-preview.ps1         # 隔离预览包本地截图脚本（输出 build/ui-previews/）
└── docs/
    ├── ARCHITECTURE.md             # 本文档（含唯一权威文档同步矩阵）
    ├── auto-wifi.md                # 自动连网、系统弹层与权限边界
    ├── portal-protocol.md          # 学校门户协议观测证据与静态扫描边界
    └── VERIFICATION.md             # 当前版本验证记录（发布复制到 dist/VERIFICATION.md）
```

### 3.2 本机专用与构建产出目录（不提交 Git，严禁打入源码包）

- `.signing/`：本机发布签名密钥（`campus-release.jks` 与 `release.properties`），严禁删除、提交或外传。
- `.tools/`：本机便携工具链，仅保留 `jdk/`（JDK 17）、`android-sdk/`（SDK 35、Build Tools 35.0.0、platform-tools）与 `gradle-user-home/`（Gradle 缓存）。
- `.gradle/`：Gradle 8.9 项目级缓存及 `tools/package.py` 的可恢复发布事务目录 `.gradle/package-tx/`（含稳定锁文件 `package.lock`）。
- `local.properties`：本机 SDK 路径配置，由 `tools/build.ps1` 按需维护 `sdk.dir`，不提交、不打包。
- `build/` 与 `app/build/`：离线测试编译产物、Gradle 构建输出与按需生成的 `build/ui-previews/`。
- `dist/`：仅保留当前版本（`0.6.0`）的五件交付（APK、源码 ZIP、`SHA256SUMS.txt`、`使用说明.md`、`VERIFICATION.md`）。

## 4. 模块职责与关键设计

- **`PortalProtocol`（纯 Java，无网络/Android 依赖）**：
  - 适配 Dr.COM ePortal v4.5.2：`resolveApiPort` 在默认端口 `803`/`801` 下读取 `a41.js` 的 `epHTTPPort`；`needsVersionScript` 判断是否需读取 `a59.js`（回退 `a40.js`）提取 `jsVersion`；
  - `loadConfigUrl` 校验 `port_mode=0`、`apg_switch=0`、`enableHttps`（`0` 或 `2`）及首页客户端 IPv4/`vlanid`，构造 `/eportal/portal/page/loadConfig` 请求（`wlan_user_ip` UTF-8 Base64）；
  - `parseSession` 解析 `page_data_encrypt`、`encryption_type`、`secret_key` 及 `loadConfig` 返回字段（代码支持 `login_method` 1 和 8，现网观测为 1；对 `captcha_enable`、`ipv6_state`、`en_md5`、`password_cut`、`enable_r3`、`check_online_method` 非 0 全部失败关闭）；
  - `loginUrl` 构造 `/eportal/portal/login?...` 参数（含 `business_type=1`、按需 UTF-8 Base64 与 XOR-hex 编码、加密开启时附带 `encrypt=1`、公共构造逻辑追加纳秒时钟派生的 `v` `500..10499` 与 `lang=zh`），始终锁定 `172.16.253.3`；
  - `parseLoginResponse` 判定成功（`result=1/"1"/"ok"`）、代码 2 已在线、`over_mac_list` 设备超限、`ret_code=3` 系统繁忙及白名单错误码，绝不回显服务器原文；
  - **保守失败关闭静态 JS 扫描器**（面向已观测的门户脚本子集，不引入 JS 引擎，亦不声称对任意 JavaScript 提供完备语义保证）：`stripJsComments` 以统一前向帧栈 `frameStack` 剥离注释（含 Annex B `<!--`/行首 `-->` 与 `#!`）、跳过行续接字符串与嵌套模板、维护控制头 `)` 与当前帧 `var`/`let` 状态，通过三分法 `classifySlashBefore` 将无歧义正则位置归一化为 `/./`、保留无歧义除法，并对上下文敏感词元（`}`、`of`、`await`、`yield`、无初始化器 `var`/`let` 跨行 `/`、未匹配 `)`）及非注释代码中的反射/动态 API（`Reflect`/`defineProperty`/`defineProperties`/非 `location.assign` 之 `assign`/`eval`/`Function`/`Proxy`/`setPrototypeOf`/`with (...)`）无条件失败关闭；其余括号与引号边界统一由前向 `findMatchingOpen`/`findQuotedStart` 定位。
- **`PortalClient`**：在指定的 Wi-Fi `Network` 上以 `Proxy.NO_PROXY` 执行受限 HTTP GET（禁 3xx、响应上限 1 MiB、检查 `172.16.253.3`）。先访问首页，若已含在线标记则直接结束；否则查询 `/drcom/chkstatus`，若顶层 `result=1` 亦直接结束；仅在未确认在线时继续读取 `a41.js`（按需 `a59.js` 回退 `a40.js`）→ `loadConfig` → `login`。在线确认或认证成功后尽力调用 `reportNetworkConnectivity(wifi, true)`（异常被捕获忽略，不覆盖服务端结论）。
- **`ConnectionSettings`**：默认端口 `803`（`PortalProtocol.DEFAULT_PORT`）、超时 `12` 秒。
- **`WifiConnector` & `ConnectionAttempt`**：监听 `TRANSPORT_WIFI` + `NET_CAPABILITY_INTERNET`；仅 Android 12+（`SDK_INT >= 31`）使用 `FLAG_INCLUDE_LOCATION_INFO` 构造 `NetworkCallback` 并在 `connect()` 中跳过同步 `findConnected()` 快速路径；Android 11 及以下保留同步 `findConnected()` 快速路径；另提供仅限首页 UI 徽标使用的 `isBadgeConnected()`（单非 VPN Wi-Fi 环境下回退比对 `WifiInfo` SSID，绝不返回 `Network` 或授权认证）；通过 `ConnectionAttempt` 代次号与目标 SSID 门控，防止过期或错误网络回调触发认证。
- **`MainActivity`**：主界面与状态编排，`FLAG_SECURE`、API 33+ `setRecentsScreenshotEnabled(false)`；运行期以 `ACCESS_FINE_LOCATION` 为门控，Android 13+（`API 33+`）同时请求 `NEARBY_WIFI_DEVICES`；Android 11+ 保存网络确认需同时满足 `RESULT_OK` 与单项 `ADD_WIFI_RESULT_SUCCESS`/`ADD_WIFI_RESULT_ALREADY_EXISTS`。
- **`LocalStore`**：`account.v1.enc`、`network.v1.enc`、`history.v1.enc` 存入 `noBackupFilesDir`，使用 AndroidKeyStore AES-256-GCM 独立 AAD 加密，并保留对旧版已保存开放网络配置缺失 `security` 字段的运行时兼容回落。

## 5. 构建与发版约束

- Windows 中文工程路径下，`gradle.properties` 设置 `android.overridePathCheck=true`（并启用并行与构建缓存），`tools/build.ps1` 自动按规范化目标路径 SHA-256 前缀在临时目录建立 `Junction` 并写入 `local.properties` 的 `sdk.dir`，规避非 ASCII 路径问题及并发联接冲突。
- 版本位置：`app/build.gradle`（`versionCode 10`、`versionName '0.6.0'`）、`MainActivity.java` 底部版本文本、`README.md`、`docs/`。
- `tools/package.py` 通过真实仓库根下的 `.gradle/package-tx/package.lock` 排他锁与四态持久日志（`committing` / `committed` / `rollback_pending` / `rolled_back`）提供可恢复提交：先对单一暂存 APK 快照校验包名、版本、非 debuggable、独立固定证书 SHA-256（`e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb`）、v2 单签名者、`zipalign` 及 `docs/VERIFICATION.md` 摘要匹配，构建并核验固定时间戳/权限的确定性源码 ZIP（`gradlew` `0755`，其余 `0644`），校验通过后再替换 `dist/` 五件交付并自动清理符合严格 ASCII 规范命名的旧版 APK/ZIP 与旧 `注意事项.txt`（未知条目保留并报错）。

## 6. 文档同步与发版维护规范（唯一权威矩阵）

每次修改项目后，必须对照下表核查全部五份文档（`README.md`、`docs/ARCHITECTURE.md`、`docs/portal-protocol.md`、`docs/auto-wifi.md`、`docs/VERIFICATION.md`），并在同批次更新所有受影响文档；在变更说明或复核报告中明确列出**已更新文档**以及**已复核且确认无需改写的文档**。

### 6.1 变更-文档同步矩阵

| 变更类型 | 必核查与同步更新的文档 | 同步要点 |
|---|---|---|
| 1. 用户路径、界面文案、权限或隐私边界变更 | `README.md`、`docs/auto-wifi.md`、`docs/ARCHITECTURE.md`、`docs/VERIFICATION.md` | 更新操作步骤、权限清单与系统版本条件、界面状态文案与预览说明；同步 `README.md`（交付时复制到 `dist/使用说明.md`）。 |
| 2. 门户协议解析、编码、传输、脱敏或协议测试变更 | `docs/portal-protocol.md`、`docs/ARCHITECTURE.md`、`docs/VERIFICATION.md`、`README.md` | 严格区分校方现网观测事实与 App 代码兼容分支；更新扫描规则边界、仓库离线断言数与复核日期（不重写原现网观测日期）。 |
| 3. 模块职责、源码/文档文件增删或依赖边界变更 | `docs/ARCHITECTURE.md`、`tools/package.py`（`SOURCE_MANIFEST`）、`README.md`、`AGENTS.md` | 同步目录树与模块职责；更新 `SOURCE_MANIFEST` 确保与 `git ls-files` 三方一致；保持零第三方运行时依赖声明准确。 |
| 4. 构建脚本、工具链、打包逻辑或忽略规则变更 | `docs/ARCHITECTURE.md`、`README.md`、`AGENTS.md`、`docs/VERIFICATION.md` | 更新构建/预览/打包命令（含无签名开发模式与 `--recover` 恢复入口）、目录角色与忽略边界；验证源码包禁入规则。 |
| 5. 版本号升级、正式构建或真机实测状态变更 | `app/build.gradle`、`MainActivity.java`、`README.md`、`docs/ARCHITECTURE.md`、`docs/auto-wifi.md`、`docs/VERIFICATION.md` | 统一版本号与 `versionCode`；在 `docs/VERIFICATION.md` 记录最新 APK 字节数与 SHA-256（源码 ZIP 摘要指向 `SHA256SUMS.txt`）、实际构建/Lint 任务结果，分级标注当前本地验证、既有授权真机实测与未覆盖分支。 |

### 6.2 每次正式发版的统一快照验收清单

对同一份输入快照逐项核验通过后，才可完成发版：

1. **离线测试**：运行 `tools/test.ps1` 退出码 0，记录各测试类准确断言数与总数（与文档一致）。
2. **构建与 Lint**：干净执行 `assembleRelease` 与 `lintRelease`（必要时加 `--no-build-cache --rerun-tasks`），确认任务实际执行覆盖最终源码且 Lint `0` 问题。
3. **隔离打包与恢复验收（正式提交前置门槛）**：更新 `docs/VERIFICATION.md` 当前发布 APK 记录行后、**在首次向正式 `dist/` 执行提交前**，必须运行 `python -B tools/test_package.py` 全部通过（覆盖合成 11 件旧版清理、确定性重复打包、未知/前导零/大小写变体与同名目录保护、写入后故障注入与 `committing`/`committed`/`rolled_back`/回滚失败/写日志前中断/进程强退遗留临时文件恢复、损坏日志零污染、双进程排他锁、文档当前 APK 行严格绑定、错有效证书拒绝、无 Git 清单及无签名开发模式边界）。
4. **APK 身份与安全**：核验 `applicationId`、`versionCode`、`versionName`、非 debuggable、Manifest 权限清单（无新增越权权限）、v2 单签名者固定证书 SHA-256（`e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb`）及 `zipalign -c -v 4`。
5. **源码 ZIP 与一致性**：通过 `python -B tools/package.py` 核验 CRC 全通过、`AHU-Campus-Helper/` 单一前缀、`SOURCE_MANIFEST == git ls-files == ZIP 成员`、全量大小写不敏感禁入路径/后缀规则、`gradlew`（`0755`）与 `gradlew.bat`（`0644`）权限；在同一输入快照与归档环境下，因固定成员顺序、时间戳 `(2026, 1, 1, 0, 0, 0)`、权限与压缩等级，重复打包的成员集合、内容与 ZIP 字节摘要保持一致。
6. **文档副本与 `dist/` 五件**：确认 `dist/` 仅含当前版本的五件交付，`dist/使用说明.md` 与 `README.md`、`dist/VERIFICATION.md` 与 `docs/VERIFICATION.md` 逐字节一致，`dist/SHA256SUMS.txt` 匹配 APK 与 ZIP，且所有受跟踪文本文件为无 BOM UTF-8 + LF、`git diff --check` 退出码 0。
7. **红线复查**：未泄露任何真实账号、密码、`uid` 或真实 MAC；未提交或打包 `.signing/`、`.tools/`、`local.properties`、`dist/`；未经用户明确授权未调用 ADB 安装、触发认证或注销会话。
