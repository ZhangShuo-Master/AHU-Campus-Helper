# 校园门户协议核对记录

校方页面与接口只读观测日期：2026-12-07；源码与文档复核日期：2026-12-08。仅访问公开页面、页面引用脚本及只读状态/配置/在线查询接口，没有提交真实或虚构账密，没有登录或注销网络。此记录不包含用户个人凭据或设备标识。

## 实际页面证据（Dr.COM ePortal v4.5.2，2026-12-07 观测）

- 根页面 `http://172.16.253.3/` 响应头为 `Server: DrcomServer1.0`，含 `<!--Dr.COMWebLoginID_0.htm-->`（离线）或 `<!--Dr.COMWebLoginID_3.htm-->`（在线），动态写入 `v46ip`、`ss5`、`ss3`、`ss4`、`vlanid` 等当前客户端参数。
- 根页面加载 `http://172.16.253.3/a41.js`：
  - 声明 `epHTTPPort=803`、`enableHttps=0`、`page_data_encrypt='1'`、`encryption_type='1'`、`secret_key='drcom'`、`port_mode='0'`、`apg_switch='0'`；
  - 当 `isJSMin=1` 时浏览器加载 `/a40.js`，未压缩脚本拆分为 `/a42.js`、`/a43.js`、`/a44.js`、`/a59.js` 等。版本号 `jsVersion='4.5.2'` 声明于 `/a59.js`（以及 `/a40.js` 末尾）。
- 迁移背景（2026-12-07 观测）：校方早年使用的静态文件 `/eportal/extern/20180816/config.js` 在 801/803 端口均已返回 HTTP 404（本应用不再依赖该路径），`a41.js` 改为通过动态接口获取页面方案配置：
  - `http://172.16.253.3:<epPort>/eportal/portal/page/loadConfig`（该接口不经 `page_data_encrypt` 加密，其中 `wlan_user_ip` 以 UTF-8 Base64 传入）；
  - 实测返回 `code: 1`、`data.program_index`、`data.page_index`、`data.login_method`（观测值为 `1`）、`data.no_filter_accandpwd`（`"1"`）、`data.account_prefix`（`"0"`）、`data.account_suffix`（`""`）、`data.captcha_enable`（0）、`data.ipv6_state`（`"0"`）、`data.en_md5`（0）、`data.password_cut`（0）、`data.enable_r3`（0）、`data.check_online_method`（`"0"`）。
- `a44.js` 中 `login.login_portal` 与 `login.login_aruba_xml` 调用 `login.portal_login`（`a43.js`），最终经 `a41.js` `util._jsonp` 向 `http://172.16.253.3:<epPort>/eportal/portal/login` 发起 JSONP GET 请求：
  - 当 `no_filter_accandpwd == 1` 时设置 `is_base64encode=1`，并将 `user_account`（含前缀后缀）与 `user_password` 先做 UTF-8 Base64 编码；
  - 当 `page_data_encrypt == 1` 时，按 `encryption_type` 取 `secret_key`（1）或 `term.ip`（0）计算 `getkey`（逐字符 `charCodeAt` 异或），对 `params.data` 中所有非空参数值（包含 `callback="dr1003"`）按 UTF-8 字节逐字节异或 `key` 后编码为 2 位小写十六进制字符串（`enc_pwd`，空字符串保持空），并附带明文 `encrypt=1`；公共 URL 构造逻辑统一在尾部追加防缓存 `v` 与 `lang=zh`。已在只读接口 `http://172.16.253.3:803/eportal/portal/online_list` 验证该编码格式可被服务端正确解码并返回 `dr1003({...})`。
- `a43.js` 仍以顶层 `result == 1` 或 `result == 'ok'` 判断登录成功，并将 `ret_code=2` 定义为“终端IP已经在线”；超限终端返回非空 `over_mac_list`，系统忙对应 `ret_code=3`。

## 认证参数（App 构造规则）

| 参数 | 来源与 App 行为 |
|---|---|
| `callback` | 应用固定为 `dr1003`（`page_data_encrypt=1` 时随参数一并 XOR-hex 编码；响应仍返回明文 `dr1003({...})`） |
| `login_method` | `loadConfig` 返回的当前网段方法：2026-12-07 现网观测值为 `1`；`PortalProtocol` 代码同时兼容 `8`（方式 8 未单独现网实测），其余值拒绝 |
| `is_base64encode` | 对应 `no_filter_accandpwd`（`1` 或 `0`） |
| `user_account` | 拼接 `account_prefix`（`1` 时 `,1,`，`0` 时空）+ 账号 + `account_suffix`；`is_base64encode=1` 时先做 UTF-8 Base64 |
| `user_password` | 本人密码，保留所有空格和特殊符号；`is_base64encode=1` 时先做 UTF-8 Base64 |
| `wlan_user_ip` | 手机通过选定 Wi-Fi 获取首页时，服务器返回的当前 IP，绝不硬编码开发电脑 IP |
| `wlan_user_ipv6` | 空字符串，与当前关闭 IPv6 联动（`ipv6_state=0`）一致 |
| `wlan_user_mac` | 当前首页 `ss4` 或 `/drcom/chkstatus` 补全值，占位值 `000000000000`/`111111111111`/`123456789012` 均视作待补全 |
| `wlan_vlan_id` | 当前首页 `vlanid`（缺失默认 `1`） |
| `program_index`、`page_index` | `loadConfig` 返回的当前页面方案与页面标识 |
| `jsVersion` | `a59.js` / `a40.js` 中的版本值（观测值 `4.5.2`） |
| `terminal_type`、`mac_type`、`lang`、`enable_r3`、`operate`、`business_type` | 固定匹配移动网页普通表单提交格式（`2`、`1`、`zh-cn`、`0`、`portal_login`、`1`） |
| `encrypt` | 仅在 `page_data_encrypt=1` 时由应用附带明文 `encrypt=1` |
| `v`、`lang`（尾部） | 由应用公共登录 URL 构造逻辑统一追加：`v` 为基于 `System.nanoTime()` 派生的 `500..10499` 防缓存值，尾部附 `lang=zh` |

**字符编码细节：** `is_base64encode=1` 时应用对账号和密码使用标准 UTF-8 Base64；对于 ASCII 及包括中文在内的 BMP 字符，与校方 `a41.js` 的 `base64Encode`（ES5 `charCodeAt` UTF-8 编码）逐字节一致；若密码包含 Unicode 补充平面字符（如 Emoji），标准 UTF-8 输出四字节序列而 `a41.js` ES5 循环输出两个三字节 UTF-16 代理项。

## 隐私及边界

协议类只构造数据、不发网络请求。请求地址固定为 `172.16.253.3`，网页或 JSON 返回的域名不能改写账密接收方。HTTP 传输与参数编码（UTF-8 Base64 与单字节 XOR）属于校方前端脚本兼容性混淆，**不提供通信机密性**；本地 Keystore 加密也不替代传输层安全。传输层必须禁用重定向和缓存，且不得把请求 URL、异常原文、服务器 `msg` 原文或 `uid` 写入日志、历史或 UI。协议结果只有固定脱敏中文与有界整数错误码。

根页面的明确成功标记 `<!--Dr.COMWebLoginID_3.htm-->` 或 `/drcom/chkstatus` 的顶层 `result=1` 可直接判定已在线，避免再次提交。状态接口也可补全首页的占位 MAC。普通“登录成功”“账号已在线”文本不能替代结构化状态。

实现针对已观察到的直接入口（`port_mode=0`、`apg_switch=0`）、IPv4、`en_md5=0`、无验证码及 `login_method` 1（代码兼顾方式 8）。`PortalProtocol` 面向已观测门户脚本子集实现保守失败关闭的静态 JS 扫描器（不引入或模拟 JS 执行引擎，也不声称对任意 JavaScript 语法提供完备语义解析），用于提取脚本开关（`epHTTPPort`、`enableHttps`、`port_mode`、`apg_switch`、`page_data_encrypt`、`encryption_type`、`secret_key`、`jsVersion`）及首页客户端变量（`v46ip`、`ss5`、`v4ip`、`ss3`、`ss4`、`vlanid`）：

- 在 `stripJsComments` 中通过统一前向帧栈 `frameStack` 剥离行/块注释、Annex B HTML 单行注释（`<!--` 及行首 `-->`）与 ES2023 `#!` 行首注释，跳过普通字符串（含反斜杠续行）与模板字面量文本（仅进入 `${...}` 插值块），并跟踪括号/中括号/大括号/模板插值、控制头 `)`（`if`/`while`/`for`/`for await`/`with`）以及当前帧 `var`/`let` 状态；
- 对非注释 `/` 实行**三分法保守分类**（`classifySlashBefore`）：无歧义正则位置（起始/操作符/展开 `...`/最大匹配奇数连写 `+` 与 `-`/16 个严格保留前缀关键字含 `debugger`/`break`/`continue`/同行 `break`/`continue` 跳转标签/前向匹配控制头 `)`）归一化为 `/./`；无歧义除法位置与 HTML `</tag>` 关闭标签保留为除法；上下文敏感词元（`}`、非成员访问的 `of`/`await`/`yield`、无初始化器 `var`/`let` 绑定后跨行 `/` 及未匹配 `)`）之后紧跟非注释 `/` 时无条件失败关闭；
- 赋值与括号接收者解析统一采用前向精确匹配（`findMatchingOpen`/`findQuotedStart`），解码合法 Unicode 转义标识符与十六进制/Unicode/经典八进制字符串转义，跳过非代码字符串遮蔽，并拦截成员点/方括号赋值及增减（含括号接收者与逗号/条件全局接收者、分组键）、解构（含插值模板默认值）、`for-in/for-of/for await` 目标、冲突重赋值与复合修改；
- 一旦非注释/非普通字符串/非正则代码中出现反射或动态元编程 API 引用（`Reflect`、`defineProperty`、`defineProperties`、除 `location.assign` 外的 `assign`、`eval`/`Function`/`Proxy`/`setPrototypeOf`/`with (...)`，覆盖 Unicode 转义标识符、括号接收者、分组方括号键、经典八进制字符串键及对象/解构键）或上下文敏感 `/` 歧义，均无条件失败关闭（首页与伴随版本脚本同样拒绝，`resolveApiPort` 亦不采信其动态端口）。

## 离线测试

`tests/PortalProtocolTest.java`：2,679 项断言，使用虚构账密与合成脚本/配置，覆盖 `resolveApiPort`、`needsVersionScript`、`loadConfigUrl`、动态 IP、`ss3` 回退、`vlanid`（含无分号及注释/续行边界）、特殊字符密码 XOR+Base64 往返解码还原、`business_type=1`、`v` 范围 `500..10499`、固定目标、端口边界、在线标记、JSONP、`ret_code=2`、`over_mac_list`、显式 `null`/`""`、JS 块注释/续行/Annex B `<!--` 与行首 `-->`/ES2023 `#!`/全局成员与解构（含插值模板默认值）/循环目标赋值失败关闭、动态及反射元编程语法（含 `.apply` 展开、含行续接字符串与嵌套模板的括号接收者、逗号全局接收者与分组键、Unicode 转义标识符、经典八进制字符串键、对象/解构键与含引号正则字面量归一化）、ASI 语句与跳转标签（`debugger`/`break`/`continue`/同行标签、含行续接字符串与嵌套模板初值的无初始化器 `var`/`let` 跨行 `/` 歧义）、控制头含行续接字符串与嵌套模板后的正则、展开 `...` 与最大匹配 `+++`/`---` 后的正则，以及上下文敏感 `/`（`}`、`of`、`await`、`yield` 之后）无条件拒收；另有无歧义正则 `/Reflect|Proxy/`、无歧义除法、`}` 后注释、模板插值文本、`</script></html>` 边界与 `location.assign` 放行、字符串遮蔽隔离（`secret_key`/`jsVersion`/`v46ip`）、嵌套/重复结果字段及凭据回显脱敏。测试不访问网络。

```powershell
powershell -ExecutionPolicy Bypass -File tools/test.ps1
```
