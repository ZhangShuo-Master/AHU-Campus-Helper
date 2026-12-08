# 0.6.0 验证记录

- 应用标识：`com.ahu.portalhelper`，`versionCode 10`，`versionName 0.6.0`
- 文档更新日期：2026-12-08（Asia/Shanghai）
- 本轮干净构建与离线验证日期：2026-12-08（Asia/Shanghai）
- 校方现网页面与接口观测日期：2026-12-07（Asia/Shanghai，见 `docs/portal-protocol.md`）

## 1. 本轮干净构建与离线验证（2026-12-08）

以下结果均基于当前同一份工作树快照，在清理旧 `build/` 与 `app/build/` 后执行：

- **仓库可复跑离线单元测试（`tools/test.ps1`）**：退出码 0，门户协议 `PortalProtocolTest` 2,679 项、Wi-Fi 配置 `NetworkProfileTest` 39 项、异步连接状态 `ConnectionAttemptTest` 12 项，合计 **2,730 项断言全部通过**（零网络请求）。覆盖 `resolveApiPort`、`needsVersionScript`、`loadConfigUrl`、UTF-8 Base64 + 单字节 XOR 十六进制参数编码往返还原、`business_type=1`、`v` 范围 `500..10499`、占位 MAC 补全、`ret_code=2`、`over_mac_list`、错误白名单、保守静态 JS 扫描器（前向帧栈、三分法正则/除法分类、行续接字符串与嵌套模板、展开 `...` 与最大匹配 `+++`/`---`、上下文敏感 `/` 与反射/动态 API 失败关闭）、字符串/模板遮蔽隔离、JSONP 严格包裹与防秘密回显。
- **干净 Release 构建与 Lint**：通过 `powershell -ExecutionPolicy Bypass -Command "& '.\tools\build.ps1' -Tasks @('assembleRelease', 'lintRelease', '--no-build-cache', '--rerun-tasks')"` 执行，`BUILD SUCCESSFUL`（`48 actionable tasks: 48 executed`，确认 `compileReleaseJavaWithJavac`、`packageRelease`、`lintAnalyzeRelease`、`lintReportRelease`、`lintRelease`、`assembleRelease` 全部实际执行覆盖最终源码），Lint 输出 `No issues found.`（`lint-results-release.xml` 中 `<issue>` 为 `0`）。
- **APK 身份、签名与对齐核验**：
  - 当前发布 APK：`AHU-Campus-Helper-0.6.0.apk`，大小 **`71,624` 字节**（`71624` bytes），SHA-256：**`c16a0e64b1f54be75769205ac4235c7a0f531c43f3caacd1315ff0d6cf945d17`**。
  - `aapt2 dump badging` 确认包名 `com.ahu.portalhelper`、`versionCode='10'`、`versionName='0.6.0'`、非 debuggable。
  - `apksigner verify --verbose --print-certs` 通过：APK Signature Scheme v2（RSA 3072，单签名者），发布证书 SHA-256 为 `e1f6ac98c9e234581a61370963e16bae977c70921e1744ef17b9b7d6c13c14eb`（与既有同应用 ID、同签名且 `versionCode <= 10` 的安装满足覆盖升级条件）。
  - `zipalign -c -v 4` 校验通过。
- **源码分享包与交付清单**：为避免验证文档归档进源码包产生摘要自引用，源码包 `AHU-Campus-Helper-0.6.0-source.zip` 的最终 SHA-256 请以同目录（或交付目录 `dist/`）的 `SHA256SUMS.txt` 及打包命令输出为准。正式提交至 `dist/` 前已通过仓库内 `python -B tools/test_package.py` 全量 31 组隔离打包与恢复验收；打包脚本 `tools/package.py` 在暂存区强制校验 CRC、单一前缀 `AHU-Campus-Helper/`、43 项 `SOURCE_MANIFEST` 与 `git ls-files` 三方一致、专用当前发布 APK 文档记录行严格绑定、全量禁入路径/后缀规则以及 `gradlew`（`0755`）/`gradlew.bat`（`0644`）权限。
- **权限清单核对**：仅保留 `INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`、`ACCESS_COARSE_LOCATION`、`ACCESS_FINE_LOCATION`、`NEARBY_WIFI_DEVICES`（`neverForLocation`），无后台定位、通知或存储权限，无第三方运行时依赖；`allowBackup=false` 并保留数据提取与备份排除规则。

## 2. 此前历史记录（本轮未重跑，按原制品与范围归属）

以下记录均来自本次目录清理与文档重构前的实测/验证，**不作为本轮干净重建 APK（`c16a0e64...`）的直接真机复测结论**：

1. **此前独立 Wi-Fi 桩验证记录（13 项断言，未纳入 `tools/test.ps1` 常驻入口，本轮未重跑）**：此前使用临时离线 JVM 桩对真实 `WifiConnector`、`NetworkProfile`、`ConnectionAttempt` 验证了 Android 12+（API 35）在 `connect()` 跳过同步 `findConnected()` 并等待 `FLAG_INCLUDE_LOCATION_INFO` 回调、拒绝错网/脱敏/VPN/无 INTERNET 回调、仅接收一次正确 `Network`，以及 API 30 同步路径与 API 35 单 Wi-Fi `isBadgeConnected()` 回退。
2. **此前校方现网只读解析（2026-12-07 观测，后经多轮只读复验）**：针对 `http://172.16.253.3/`、`a41.js`、`a59.js`、`a40.js` 及 `:803/eportal/portal/page/loadConfig` 调用 `PortalProtocol` 解析入口均返回 `port=803`、`version=4.5.2`、`login_method=1`、`is_base64encode=1`、`page_data_encrypt=1`。
3. **此前 `0.6.0` 构建的真机覆盖安装与前台状态（设备：Redmi `23013RK75C` / Android 15 / HyperOS `OS3.0.8.0.VMNCNXM`）**：
   - 在前序同源码 `0.6.0` 构建（SHA-256 `6ec96da02efcc03ebc9694dd32fddfc178c49afae3e76487cc091cfd20813e74`）上通过 `adb install -r` 无损覆盖安装，原有 AES-256-GCM 加密保存的校园账号与默认目标 `ahu.portal` 保留，冷启动前台显示 `● 目标 Wi-Fi 已连接`、`准备就绪`、`v0.6.0`，`wlan0` IPv4 HTTPS 访问返回 `200`。本轮干净重建 APK（`c16a0e64...`）因严格遵守不擅自调用 ADB 覆盖安装的红线，未再次推送至真机。
   - 在更早前序 `0.6.0` 构建（同 `versionCode 10`，用户授权现场点击「一键认证」）上，设备已在线且 `/drcom/chkstatus` 返回 `result=0`（ME60 旁路特性）条件下，完整走通新版 v4.5.2 链路（首页 → `chkstatus` → `a41.js` → `a59.js` → `:803/eportal/portal/page/loadConfig` → UTF-8 Base64 + XOR 编码提交至 `:803/eportal/portal/login`），正确解析服务端 `dr1003` 返回的 `ret_code=2` 并显示「**当前设备已认证**」。

## 3. 未覆盖的真机分支与安全边界

- **未实测冷启动离线 RADIUS 新登录（`result=1`）**：遵守不擅自注销用户当前在线会话、不人为制造离线状态的原则，未在真机触发从离线状态经 RADIUS 校验返回 `result=1`（“学校认证已通过”）的分支；`tests/PortalProtocolTest.java` 中的编码往返还原与登录响应解析断言（含 `result=1` 响应解析用例 `PortalProtocolTest.java:478–485`）仅验证本地编解码与响应解析逻辑，不能替代服务端实际完成冷启动 RADIUS 校验的现场证明，待用户自然下线重连时直接观察。
- **未单独现网实测 `login_method=8`**：当前校方现网观测值为方式 `1`，方式 `8` 为代码保留兼容分支。
- **传输边界**：校方认证接口为明文 HTTP GET，Base64 与单字节 XOR 仅为前端脚本兼容混淆，不构成端到端密码学加密；请仅在可信校园 Wi-Fi 下使用。
