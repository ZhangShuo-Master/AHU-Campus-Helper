# 校园门户协议核对记录

核对日期：2026-10-26。仅访问公开页面、页面引用脚本及只读状态接口，没有提交真实或虚构账密，没有登录或注销网络。此记录不包含用户个人凭据。

## 实际页面证据

- 根页面 `http://172.16.253.3/` 的响应头为 `DrcomServer1.0`，页面含 `<!--Dr.COMWebLoginID_0.htm-->`，动态写入 `v46ip`、`ss5`、`ss4` 等当前客户端参数。
- 根页面加载 `a41.js`。此脚本声明 `jsVersion='3.3.2'`、`page.name='20180816'`，`page.eportal` 为同一主机的 `801/eportal/`；`accountPrefix=0`、`accountSuffix=''`、`eportalv6=0`。
- `http://172.16.253.3:801/eportal/extern/20180816/config.js` 声明 `pageSetting=2`，按终端 IPv4 选择 `ipPageAry` 中第一个已审核匹配网段。多个现用网段对应认证方式 `1`，另有网段为 `8`。
- `a42.js` 中 `login.login_portal` 和 `login.login_aruba_xml` 最终走同一个 `portal_login`；请求是 JSONP GET，目标为 `http://172.16.253.3:801/eportal/?c=Portal&a=login`。这是当前网页实际流程；根 HTML 中旧 `authloginpath=/eportal/?c=ACSetting&a=Login` 不能直接当作实际移动网页接口。
- `a42.js` 以顶层 `result == 1` 或 `result == 'ok'` 判断登录成功。其 `portal_login_err` 明确将 `ret_code=2` 映射为“终端IP已经在线”；0.1.2 在已识别的失败响应结构内将数字 `2` 或字符串 `"2"` 单独作为当前设备在线处理，不声称完成了新登录或验证了保存的账密。其他错误码、任意消息文本、嵌套字段均不能据此判定已在线。
- 已查看默认 `ip/0/mobile.js`：它显示“你的IP似乎迷路了”，没有正常登录表单。因此未匹配已启用网段时不提交凭据，而是提示用户确认校园 Wi-Fi。注意：第一条配置包含较宽的 IP 范围，必须按网页顺序选择首次匹配，不能仅凭某个网段的名称判断适用页面；电脑只读检查不能代替手机登录实测。

## 认证参数

| 参数 | 来源 |
|---|---|
| `callback` | 应用固定为 `dr1003`，响应仅接受此 JSONP 回调或纯 JSON |
| `login_method` | 使用手机当次 IP 匹配学校实时配置，支持已核实的 `1`、`8` |
| `user_account` | 本人账号；当前学校配置不添加前缀或运营商后缀 |
| `user_password` | 本人密码，按 UTF-8 百分号编码，保留所有空格和特殊符号 |
| `wlan_user_ip` | 手机通过选定 Wi-Fi 获取首页时，服务器返回的当前 IP，绝不硬编码开发电脑 IP |
| `wlan_user_ipv6` | 空字符串，与当前关闭 IPv6 联动的页面一致 |
| `wlan_user_mac` | 当前首页 `ss4`，没有时为官方默认 `000000000000` |
| `wlan_ac_ip`、`wlan_ac_name` | 当前直接入口未带对应查询参数时为空，与原页面相同 |
| `jsVersion` | 实时 `a41.js` 中的版本值 |
| `v` | 防缓存随机/时序值 |

## 隐私及边界

协议类只构造数据、不发网络请求。请求地址固定为学校 IP，网页或 JSON 返回的域名不能改写账密接收方。HTTP 传输与 URL 参数中的账密会对路径上的设备可见，百分号编码不是加密；应用本地加密不能解决学校 HTTP 传输问题。传输层必须禁用重定向和缓存，且不得把请求 URL、异常原文或响应全文写入日志、历史或 UI。协议结果只有固定脱敏中文。

根页面的明确成功标记 `<!--Dr.COMWebLoginID_3.htm-->` 或 `/drcom/chkstatus` 的顶层 `result=1` 可直接判定已在线，避免再次提交。状态接口也可补全首页的占位 MAC。实机曾出现状态接口返回离线、登录接口却报告代码 2 的情况，因此提交后的代码 2 也须按上述校方定义处理。普通“登录成功”“账号已在线”文本不能替代结构化状态。

2026-10-27 修订：用户确认旧版的代码 2 发生在网络已经认证后再次提交。0.1.2 已覆盖安装，用户真机确认重复点击显示“当前设备已认证”。原先将代码 2 一律视为失败的判断已纠正。此结论不等同于外网连通性测试或保存账密正确性验证。

实现针对已观察到的直接入口、IPv4、无验证码及 `pageSetting=2` 配置。若学校修改为其他方案、需要 AC 查询参数、开启新的 IPv6 流程或验证码，应补充协议适配；应用会停止而不是猜测参数反复提交。必须在用户自己的 Android 15 手机连接 `ahu.portal` 后验证实际成功、错误密码提示及离开后重连流程。

## 离线测试

`tests/PortalProtocolTest.java` 使用虚构账密和合成网段，覆盖特殊字符编码、动态 IP、网段选择、禁用配置、未知页面、固定请求主机、端口限制、在线标记、JSONP、嵌套/重复结果字段和凭据回显脱敏。测试不访问网络。

```powershell
javac -encoding UTF-8 -d build/protocol-tests app/src/main/java/com/ahu/portalhelper/PortalProtocol.java tests/PortalProtocolTest.java
java -cp build/protocol-tests PortalProtocolTest
```
