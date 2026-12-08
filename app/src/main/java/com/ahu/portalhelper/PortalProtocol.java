package com.ahu.portalhelper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure, offline-testable adapter for the school's observed Dr.COM ePortal (v4.X).
 * Never executes JavaScript and never follows a server-supplied destination.
 */
public final class PortalProtocol {
    public static final String HOST = "172.16.253.3";
    public static final String HOME_URL = "http://" + HOST + "/";
    public static final String SCRIPT_URL = HOME_URL + "a41.js";
    public static final String VERSION_SCRIPT_URL = HOME_URL + "a59.js";
    public static final String BUNDLE_SCRIPT_URL = HOME_URL + "a40.js";
    public static final int DEFAULT_PORT = 803;
    public static final int LEGACY_DEFAULT_PORT = 801;
    public static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 15) CampusHelper/0.6";
    private static final int MAX_INPUT = 1024 * 1024;
    private static final String CALLBACK = "dr1003";

    private PortalProtocol() { }

    /** Messages are fixed local text; callers may display these without server-data leakage. */
    public static final class ProtocolException extends IllegalArgumentException {
        private ProtocolException(String message) { super(message); }
    }

    public static final class Session {
        public final String ip, mac, ipv6, vlan, jsVersion, programIndex, pageIndex;
        public final String accountPrefix, accountSuffix, rcn;
        public final int loginMethod, encryptKey;
        public final boolean base64Credentials, encryptData, alreadyOnline;

        private Session(String ip, String mac, String ipv6, String vlan, String version,
                        String programIndex, String pageIndex, String prefix, String suffix,
                        String rcn, int method, boolean base64Credentials, boolean encryptData,
                        int encryptKey, boolean online) {
            this.ip = ip; this.mac = mac; this.ipv6 = ipv6; this.vlan = vlan;
            this.jsVersion = version; this.programIndex = programIndex; this.pageIndex = pageIndex;
            this.accountPrefix = prefix; this.accountSuffix = suffix; this.rcn = rcn;
            this.loginMethod = method; this.base64Credentials = base64Credentials;
            this.encryptData = encryptData; this.encryptKey = encryptKey;
            this.alreadyOnline = online;
        }
    }

    public static final class Result {
        public final boolean success, alreadyOnline;
        public final String message;
        private Result(boolean success, boolean alreadyOnline, String message) {
            this.success = success; this.alreadyOnline = alreadyOnline; this.message = message;
        }
    }

    /** Deliberately excludes uid, account and every other field from the school's response. */
    public static final class Status {
        public final boolean known, online;
        public final String mac;
        private Status(boolean known, boolean online, String mac) {
            this.known = known; this.online = online; this.mac = mac;
        }
    }

    private static final class ClientInfo {
        final String ip, mac, vlan;
        ClientInfo(String ip, String mac, String vlan) {
            this.ip = ip; this.mac = mac; this.vlan = vlan;
        }
    }

    public static String statusUrl() {
        return HOME_URL + "drcom/chkstatus?callback=" + CALLBACK;
    }

    public static Status parseStatus(String body) {
        try {
            Map<?, ?> object = responseObject(body);
            Object result = object.get("result");
            boolean online = Long.valueOf(1).equals(result) || "1".equals(result);
            boolean offline = Long.valueOf(0).equals(result) || "0".equals(result);
            if (!online && !offline) return new Status(false, false, "");
            String mac = "";
            Object reportedMac = object.get("ss4");
            if (reportedMac instanceof String) {
                String candidate = ((String) reportedMac).trim().replace(":", "").replace("-", "");
                if (candidate.matches("[0-9a-fA-F]{12}") && !placeholderMac(candidate)) mac = candidate;
            }
            return new Status(true, online, mac);
        } catch (IllegalArgumentException ignored) {
            return new Status(false, false, "");
        }
    }

    /** Match the official page: status may fill missing MAC, never override a real home-page MAC. */
    public static Session applyStatus(Session session, Status status) {
        if (session == null) throw invalid("缺少本次认证信息，请重新连接校园 Wi-Fi");
        if (status == null || !status.known || status.mac.isEmpty() || !placeholderMac(session.mac)) {
            return session;
        }
        return new Session(session.ip, status.mac, session.ipv6, session.vlan, session.jsVersion,
                session.programIndex, session.pageIndex, session.accountPrefix, session.accountSuffix,
                session.rcn, session.loginMethod, session.base64Credentials, session.encryptData,
                session.encryptKey, session.alreadyOnline);
    }

    private static boolean placeholderMac(String mac) {
        return mac.isEmpty() || "000000000000".equals(mac)
                || "111111111111".equals(mac) || "123456789012".equals(mac);
    }

    public static int resolveApiPort(String portalScript, int configuredPort) {
        origin(configuredPort);
        if (configuredPort != DEFAULT_PORT && configuredPort != LEGACY_DEFAULT_PORT) {
            return configuredPort;
        }
        if (portalScript != null && portalScript.length() <= MAX_INPUT) {
            String clean = stripJsComments(portalScript);
            if (!containsUnsupportedDynamicJs(clean)) {
                int detected = jsIntValue(clean, "epHTTPPort", -1, false, false);
                if (detected >= 1 && detected <= 65535) return detected;
            }
        }
        return configuredPort;
    }

    public static boolean needsVersionScript(String portalScript) {
        bounded(portalScript);
        String clean = stripJsComments(portalScript);
        if (containsUnsupportedDynamicJs(clean)) return true;
        String version = extractJsVersion(clean);
        return version == null || version.isEmpty();
    }

    public static String loadConfigUrl(String homeHtml, String portalScript, int apiPort) {
        origin(apiPort);
        bounded(homeHtml);
        if (parseHomepageAlreadyOnline(homeHtml)) throw invalid("当前无需读取认证配置");
        ClientInfo client = extractHomepageClient(homeHtml);
        bounded(portalScript);
        validatePortalFlags(stripJsComments(portalScript));
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("callback", CALLBACK);
        fields.put("program_index", "");
        fields.put("wlan_vlan_id", client.vlan);
        fields.put("wlan_user_ip", base64Utf8(client.ip));
        fields.put("wlan_user_ipv6", "");
        fields.put("wlan_user_ssid", "");
        fields.put("wlan_user_areaid", "");
        fields.put("wlan_ac_ip", "");
        fields.put("wlan_ap_mac", "000000000000");
        fields.put("gw_id", "000000000000");
        fields.put("page_index", "");
        fields.put("jsVersion", "4.X");
        return buildQueryUrl(origin(apiPort) + "/eportal/portal/page/loadConfig", fields);
    }

    public static boolean parseHomepageAlreadyOnline(String html) {
        if (html == null || html.length() > MAX_INPUT) return false;
        return Pattern.compile("(?m)^\\s*<!--\\s*Dr\\.COMWebLoginID_3\\.htm\\s*-->\\s*$").matcher(html).find();
    }

    public static Session parseSession(String homeHtml, String portalScript,
                                       String versionScript, String loadConfigBody) {
        bounded(homeHtml);
        if (parseHomepageAlreadyOnline(homeHtml)) {
            return new Session("", "", "", "", "", "", "", "", "", "", 0, false, false, 0, true);
        }
        ClientInfo client = extractHomepageClient(homeHtml);
        bounded(portalScript);
        bounded(loadConfigBody);
        String cleanScript = stripJsComments(portalScript);
        validatePortalFlags(cleanScript);

        int encryptMode = jsIntValue(cleanScript, "page_data_encrypt", -1, false, false);
        if (encryptMode != 0 && encryptMode != 1) {
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        }
        boolean encryptData = encryptMode == 1;
        int encryptKey = 0;
        if (encryptData) {
            int encryptionType = jsIntValue(cleanScript, "encryption_type", 0, false, false);
            if (encryptionType == 1) {
                String secretKey = jsStringValue(cleanScript, "secret_key", false, false);
                if (secretKey == null || secretKey.isEmpty() || !secretKey.matches("[ -~]{1,64}")) {
                    throw invalid("学校认证配置已变化，请使用网页登录并反馈");
                }
                encryptKey = xorKey(secretKey);
            } else if (encryptionType == 0) {
                encryptKey = xorKey(client.ip);
            } else {
                throw invalid("学校认证配置已变化，请使用网页登录并反馈");
            }
        }

        String version = extractJsVersion(cleanScript);
        if (version == null) {
            throw invalid("学校页面版本无法识别，请使用网页登录并反馈");
        }
        if (version.isEmpty() && versionScript != null && !versionScript.isEmpty()) {
            bounded(versionScript);
            String cleanVersion = stripJsComments(versionScript);
            if (containsUnsupportedDynamicJs(cleanVersion)) {
                throw invalid("学校页面版本无法识别，请使用网页登录并反馈");
            }
            version = extractJsVersion(cleanVersion);
        }
        if (version == null || version.isEmpty() || version.length() > 20) {
            throw invalid("学校页面版本无法识别，请使用网页登录并反馈");
        }

        Map<?, ?> root = parseConfigEnvelope(loadConfigBody);
        Object code = root.get("code");
        if (Long.valueOf(0).equals(code) || "0".equals(code)) {
            throw invalid("手机 IP 未匹配学校认证配置，请确认连接 ahu.portal 后重试");
        }
        if (!Long.valueOf(1).equals(code) && !"1".equals(code)) {
            throw invalid("学校认证配置无法识别，请使用网页登录并反馈");
        }
        Object dataObject = root.get("data");
        if (!(dataObject instanceof Map)) {
            throw invalid("学校认证配置无法识别，请使用网页登录并反馈");
        }
        Map<?, ?> data = (Map<?, ?>) dataObject;
        String programIndex = requiredTokenField(data, "program_index", "[A-Za-z0-9_-]{1,64}",
                "无法识别学校页面方案，请使用网页登录并反馈");
        String pageIndex = requiredTokenField(data, "page_index", "[A-Za-z0-9_-]{1,64}",
                "无法识别学校页面方案，请使用网页登录并反馈");
        int method = intField(data, "login_method", -1);
        if (method < 0) throw invalid("学校认证方式无法识别，请使用网页登录并反馈");
        if (method != 1 && method != 8) throw invalid("当前网段的认证方式暂不支持，请使用学校网页登录");
        if (intField(data, "captcha_enable", 0) != 0) {
            throw invalid("学校已启用登录验证码，请使用学校网页登录");
        }
        if (intField(data, "ipv6_state", 0) != 0) {
            throw invalid("学校已启用新的 IPv6 认证流程，请使用网页登录并反馈");
        }
        if (intField(data, "en_md5", 0) != 0
                || intField(data, "password_cut", 0) != 0
                || intField(data, "enable_r3", 0) != 0
                || intField(data, "check_online_method", 0) != 0) {
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        }
        int prefixMode = intField(data, "account_prefix", 0);
        if (prefixMode != 0 && prefixMode != 1) {
            throw invalid("学校账号规则无法识别，请使用网页登录并反馈");
        }
        String prefix = prefixMode == 1 ? ",1," : "";
        String suffix = optionalStringField(data, "account_suffix");
        if (suffix.length() > 64 || !suffix.matches("[A-Za-z0-9@._-]*")) {
            throw invalid("学校账号后缀无法识别，请使用网页登录并反馈");
        }
        int noFilter = intField(data, "no_filter_accandpwd", 0);
        if (noFilter != 0 && noFilter != 1) {
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        }
        String rcn = optionalStringField(data, "rcn");
        if (rcn.length() > 128 || !rcn.matches("[A-Za-z0-9._-]*")) {
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        }
        return new Session(client.ip, client.mac, "", client.vlan, version, programIndex,
                pageIndex, prefix, suffix, rcn, method, noFilter == 1, encryptData,
                encryptKey, false);
    }

    /** Contains credentials: never log, persist, show, or follow redirects from this URL. */
    public static String loginUrl(Session session, String username, String password, int apiPort) {
        if (session == null || session.alreadyOnline) throw invalid("当前无需提交认证请求");
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            throw invalid("请先填写账号和密码");
        }
        if (username.length() > 256 || password.length() > 1024) {
            throw invalid("账号或密码过长，请检查输入");
        }
        String base = origin(apiPort) + "/eportal/portal/login";
        String fullAccount = session.accountPrefix + username + session.accountSuffix;
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("callback", CALLBACK);
        fields.put("login_method", Integer.toString(session.loginMethod));
        fields.put("is_base64encode", session.base64Credentials ? "1" : "0");
        fields.put("user_account", session.base64Credentials ? base64Utf8(fullAccount) : fullAccount);
        fields.put("user_password", session.base64Credentials ? base64Utf8(password) : password);
        fields.put("wlan_user_ip", session.ip);
        fields.put("wlan_user_ipv6", session.ipv6);
        fields.put("wlan_user_mac", session.mac);
        fields.put("wlan_vlan_id", session.vlan);
        fields.put("wlan_ac_ip", "");
        fields.put("wlan_ac_name", "");
        fields.put("authex_enable", "");
        fields.put("jsVersion", session.jsVersion);
        fields.put("uuid", "");
        fields.put("terminal_type", "2");
        fields.put("lang", "zh-cn");
        fields.put("user_agent", USER_AGENT);
        fields.put("enable_r3", "0");
        fields.put("mac_type", "1");
        fields.put("rcn", session.rcn);
        fields.put("operate", "portal_login");
        fields.put("business_type", "1");
        fields.put("program_index", session.programIndex);
        fields.put("page_index", session.pageIndex);
        if (session.encryptData) {
            for (Map.Entry<String, String> entry : fields.entrySet()) {
                entry.setValue(xorHex(entry.getValue(), session.encryptKey));
            }
            fields.put("encrypt", "1");
        }
        return buildQueryUrl(base, fields);
    }

    public static Result alreadyOnline() {
        return new Result(true, true, "学校确认当前设备已在线，无需重复认证。此状态不代表已验证本次保存的账号密码。");
    }

    public static Result parseLoginResponse(String body) {
        try {
            Map<?, ?> response = responseObject(body);
            Object result = response.get("result");
            if (Long.valueOf(1).equals(result) || "1".equals(result) || "ok".equals(result)) {
                return new Result(true, false, "学校服务器已确认认证成功");
            }
            if (Long.valueOf(0).equals(result) || "0".equals(result) || "fail".equals(result)) {
                // School a43.js portal_login_err: ret_code 2 = current terminal IP online.
                // This is not proof that these credentials were checked or a new login occurred.
                Object code = response.get("ret_code");
                if (Long.valueOf(2).equals(code) || "2".equals(code)) return alreadyOnline();
                return new Result(false, false, failureMessage(response));
            }
            return unknown();
        } catch (IllegalArgumentException ignored) {
            return unknown();
        }
    }

    private static String failureMessage(Map<?, ?> response) {
        String message = "学校未接受本次认证，请确认校园网络及账户状态";
        Object overMac = response.get("over_mac_list");
        if (overMac instanceof List && !((List<?>) overMac).isEmpty()) {
            message = "学校提示登录设备数量已达上限，请先在网页或自服务下线其他设备";
        } else {
            for (String field : new String[] {"rad_user_msg", "msg"}) {
                Object value = response.get(field);
                if (!(value instanceof String)) continue;
                String classification = ((String) value).trim().toLowerCase(Locale.ROOT);
                // Exact allowlist only. Do not copy any untrusted text to UI or local history.
                switch (classification) {
                    case "已在线": case "已登录": case "您已经登录": case "您已在线": case "您已登录":
                    case "already online": case "already logged in":
                    case "in use": case "账号正在使用": case "该账号正在使用中，请您与网管联系":
                        message = "学校提示账号已在线，请确认当前设备的网络状态";
                        break;
                    case "密码错误": case "用户密码错误": case "账号或密码错误": case "用户名或密码错误":
                    case "账号或密码不对，请重新输入":
                    case "userid error2": case "userid error3":
                    case "auth error99": case "auth error198": case "auth error199":
                    case "password error": case "invalid password": case "incorrect password":
                        message = "学校提示账号或密码有误，请核对本机保存的账密";
                        break;
                    case "账号不存在": case "用户不存在": case "用户名不存在":
                    case "userid error1":
                    case "account does not exist": case "user not found": case "unknown user":
                        message = "学校提示账号不存在，请核对账号及所属网络";
                        break;
                    default:
                        continue;
                }
                break;
            }
        }
        Long code = safeErrorCode(response.get("ret_code"));
        if ("学校未接受本次认证，请确认校园网络及账户状态".equals(message) && Long.valueOf(3L).equals(code)) {
            message = "学校认证系统繁忙，请稍后重试";
        }
        return code == null ? message : message + "（学校错误码：" + code + "）";
    }

    private static ClientInfo extractHomepageClient(String homeHtml) {
        if (!Pattern.compile("(?m)^\\s*<!--\\s*Dr\\.COMWebLoginID_0\\.htm\\s*-->\\s*$").matcher(homeHtml).find()) {
            throw invalid("当前页面不是预期的校园网认证页，请确认连接 ahu.portal");
        }
        String cleanHome = stripJsComments(homeHtml);
        if (containsUnsupportedDynamicJs(cleanHome)) {
            throw invalid("学校终端信息无法识别，请重新连接校园 Wi-Fi");
        }
        String v46ip = jsStringValue(cleanHome, "v46ip", true, false);
        String ss5 = jsStringValue(cleanHome, "ss5", true, false);
        String v4ip = jsStringValue(cleanHome, "v4ip", true, false);
        if (v46ip == null || ss5 == null || v4ip == null) {
            throw invalid("学校页面未返回有效的手机 IP，请重新连接校园 Wi-Fi");
        }
        String ip = firstNonempty(v46ip, ss5, v4ip);
        if (ip.isEmpty()) {
            String hex = jsStringValue(cleanHome, "ss3", true, false);
            if (hex == null) throw invalid("学校页面未返回有效的手机 IP，请重新连接校园 Wi-Fi");
            if (hex.matches("[0-9a-fA-F]{8}")) {
                ip = Integer.parseInt(hex.substring(0, 2), 16) + "."
                        + Integer.parseInt(hex.substring(2, 4), 16) + "."
                        + Integer.parseInt(hex.substring(4, 6), 16) + "."
                        + Integer.parseInt(hex.substring(6, 8), 16);
            }
        }
        long clientIp = ipv4(ip);
        if (clientIp <= 0 || clientIp == 0xffffffffL) {
            throw invalid("学校页面未返回有效的手机 IP，请重新连接校园 Wi-Fi");
        }
        String rawMac = jsStringValue(cleanHome, "ss4", true, false);
        if (rawMac == null) throw invalid("学校终端信息无法识别，请重新连接校园 Wi-Fi");
        String mac = rawMac.replace(":", "").replace("-", "");
        if (mac.isEmpty()) mac = "000000000000";
        if (!mac.matches("[0-9a-fA-F]{12}")) {
            throw invalid("学校终端信息无法识别，请重新连接校园 Wi-Fi");
        }
        String vlan = extractVlan(cleanHome);
        return new ClientInfo(ip, mac, vlan);
    }

    private static String extractVlan(String cleanHome) {
        int vlan = jsIntValue(cleanHome, "vlanid", 1, true, true);
        if (vlan < 0) throw invalid("学校终端信息无法识别，请重新连接校园 Wi-Fi");
        return Integer.toString(vlan);
    }

    private static void validatePortalFlags(String cleanScript) {
        if (containsUnsupportedDynamicJs(cleanScript)
                || jsIntValue(cleanScript, "port_mode", 0, false, false) != 0
                || jsIntValue(cleanScript, "apg_switch", 0, false, false) != 0) {
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        }
        int https = jsIntValue(cleanScript, "enableHttps", 0, false, false);
        if (https != 0 && https != 2) {
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        }
    }

    private static String extractJsVersion(String clean) {
        String candidate = jsStringValue(clean, "jsVersion", false, true);
        if (candidate == null) return null;
        if (candidate.isEmpty()) return "";
        if (candidate.length() <= 20 && candidate.matches("[0-9]+(?:\\.[0-9A-Za-z]+){1,4}")) {
            return candidate;
        }
        return null;
    }

    private static Map<?, ?> parseConfigEnvelope(String body) {
        try {
            return responseObject(body);
        } catch (IllegalArgumentException error) {
            throw invalid("学校认证配置无法识别，请使用网页登录并反馈");
        }
    }

    private static String requiredTokenField(Map<?, ?> map, String key, String regex, String message) {
        Object value = map.get(key);
        if (!(value instanceof String)) throw invalid(message);
        String text = ((String) value).trim();
        if (!text.matches(regex)) throw invalid(message);
        return text;
    }

    private static String optionalStringField(Map<?, ?> map, String key) {
        if (!map.containsKey(key) || map.get(key) == null) return "";
        Object value = map.get(key);
        if (!(value instanceof String)) throw invalid("学校认证配置无法识别，请使用网页登录并反馈");
        return ((String) value).trim();
    }

    private static int intField(Map<?, ?> map, String key, int fallback) {
        if (!map.containsKey(key)) return fallback;
        Object value = map.get(key);
        if (value instanceof Long) {
            long num = (Long) value;
            if (num < Integer.MIN_VALUE || num > Integer.MAX_VALUE) {
                throw invalid("学校认证配置无法识别，请使用网页登录并反馈");
            }
            return (int) num;
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if (text.matches("-?[0-9]{1,9}")) return Integer.parseInt(text);
        }
        throw invalid("学校认证配置无法识别，请使用网页登录并反馈");
    }

    private static Long safeErrorCode(Object value) {
        Long code = null;
        if (value instanceof Long) code = (Long) value;
        else if (value instanceof String && ((String) value).matches("-?[0-9]{1,6}")) {
            try { code = Long.valueOf((String) value); }
            catch (NumberFormatException ignored) { return null; }
        }
        return code != null && code >= -999999L && code <= 999999L ? code : null;
    }

    private static Map<?, ?> responseObject(String body) {
        bounded(body);
        String json = body.trim();
        if (json.startsWith("\uFEFF")) json = json.substring(1).trim();
        if (!json.startsWith("{")) {
            Matcher wrapper = Pattern.compile("(?s)" + CALLBACK + "\\s*\\((.*)\\)\\s*;?\\s*").matcher(json);
            if (!wrapper.matches()) throw invalid("学校返回的认证数据格式无法识别");
            json = wrapper.group(1).trim();
        }
        Object value = new Json(json).parse();
        if (!(value instanceof Map)) throw invalid("学校返回的认证数据格式无法识别");
        return (Map<?, ?>) value;
    }

    private static Result unknown() {
        return new Result(false, false, "无法识别认证结果，请打开学校网页确认");
    }

    private static String origin(int port) {
        if (port < 1 || port > 65535) throw invalid("认证端口须为 1 至 65535");
        return "http://" + HOST + ":" + port;
    }

    private static String buildQueryUrl(String base, Map<String, String> fields) {
        StringBuilder url = new StringBuilder(base);
        char separator = '?';
        for (Map.Entry<String, String> field : fields.entrySet()) {
            url.append(separator).append(encode(field.getKey())).append('=').append(encode(field.getValue()));
            separator = '&';
        }
        long cacheBuster = 500L + ((System.nanoTime() & 0x7fffffffL) % 10000L);
        url.append("&v=").append(cacheBuster).append("&lang=zh");
        return url.toString();
    }

    private static String base64Utf8(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static int xorKey(String keyMaterial) {
        int ret = 0;
        for (int i = 0; i < keyMaterial.length(); i++) {
            ret ^= keyMaterial.charAt(i);
        }
        return ret & 0xff;
    }

    private static String xorHex(String value, int key) {
        if (value == null || value.isEmpty()) return "";
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int x = (b & 0xff) ^ key;
            if (x < 16) out.append('0');
            out.append(Integer.toHexString(x));
        }
        return out.toString();
    }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    private static String firstNonempty(String... values) {
        for (String value : values) if (!value.isEmpty()) return value;
        return "";
    }

    private static final String AMBIGUOUS_JS_SENTINEL = "\u0000__AMBIGUOUS_JS__\u0000";
    private static final int SLASH_DIVISION = 0;
    private static final int SLASH_REGEX = 1;
    private static final int SLASH_AMBIGUOUS = 2;
    private static final int FRAME_KIND_MASK = 0x7;
    private static final int FRAME_ROOT = 0;
    private static final int FRAME_PAREN = 1;
    private static final int FRAME_BRACKET = 2;
    private static final int FRAME_BRACE = 3;
    private static final int FRAME_TEMPLATE_EXPR = 4;
    private static final int FRAME_FLAG_CTRL_PAREN = 1 << 3;
    private static final int FRAME_FLAG_IN_VAR_LET = 1 << 4;

    /**
     * Strips JS comments (including Annex B HTML comments and hashbang) and normalizes
     * unambiguous regex literals to {@code /./}; returns {@link #AMBIGUOUS_JS_SENTINEL}
     * on context-sensitive slashes after {@code }}, {@code of}, {@code await}, {@code yield},
     * or uninitialized {@code var}/{@code let} bindings followed by a line terminator.
     */
    private static String stripJsComments(String source) {
        if (source == null || source.isEmpty()) return "";
        int len = source.length();
        StringBuilder out = new StringBuilder(len);
        char quote = 0;
        boolean inTemplate = false;
        ArrayList<Integer> frameStack = new ArrayList<>();
        frameStack.add(FRAME_ROOT);
        int lastRegexEnd = -1;
        int lastCloseParenOutPos = -1;
        boolean lastCloseParenWasCtrl = false;
        int startIndex = 0;
        if (len >= 2 && source.charAt(0) == '#' && source.charAt(1) == '!') {
            startIndex = 2;
            while (startIndex < len && !isLineTerminator(source.charAt(startIndex))) startIndex++;
        }
        for (int i = startIndex; i < len; i++) {
            char c = source.charAt(i);
            if (quote != 0) {
                out.append(c);
                if (c == '\\' && i + 1 < len) {
                    char next = source.charAt(++i);
                    out.append(next);
                    if (next == '\r' && i + 1 < len && source.charAt(i + 1) == '\n') {
                        out.append(source.charAt(++i));
                    }
                } else if (c == quote || isLineTerminator(c)) {
                    quote = 0;
                }
                continue;
            }
            if (inTemplate) {
                out.append(c);
                if (c == '\\' && i + 1 < len) {
                    char next = source.charAt(++i);
                    out.append(next);
                    if (next == '\r' && i + 1 < len && source.charAt(i + 1) == '\n') {
                        out.append(source.charAt(++i));
                    }
                } else if (c == '`') {
                    inTemplate = false;
                } else if (c == '$' && i + 1 < len && source.charAt(i + 1) == '{') {
                    out.append('{');
                    i++;
                    inTemplate = false;
                    frameStack.add(FRAME_TEMPLATE_EXPR);
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                out.append(c);
                continue;
            }
            if (c == '`') {
                inTemplate = true;
                out.append(c);
                continue;
            }
            if (c == '<' && i + 3 < len && source.charAt(i + 1) == '!'
                    && source.charAt(i + 2) == '-' && source.charAt(i + 3) == '-') {
                i += 4;
                while (i < len && !isLineTerminator(source.charAt(i))) i++;
                if (i < len) out.append(source.charAt(i));
                continue;
            }
            if (c == '-' && i + 2 < len && source.charAt(i + 1) == '-'
                    && source.charAt(i + 2) == '>' && isAtLineStart(out)) {
                i += 3;
                while (i < len && !isLineTerminator(source.charAt(i))) i++;
                if (i < len) out.append(source.charAt(i));
                continue;
            }
            if (c == '/' && i + 1 < len) {
                char next = source.charAt(i + 1);
                if (next == '/') {
                    i += 2;
                    while (i < len && !isLineTerminator(source.charAt(i))) i++;
                    if (i < len) out.append(source.charAt(i));
                    continue;
                }
                if (next == '*') {
                    boolean hasNewline = false;
                    i += 2;
                    while (i + 1 < len && !(source.charAt(i) == '*' && source.charAt(i + 1) == '/')) {
                        if (isLineTerminator(source.charAt(i))) hasNewline = true;
                        i++;
                    }
                    if (i + 1 < len) {
                        i++;
                    } else {
                        if (i < len && isLineTerminator(source.charAt(i))) hasNewline = true;
                        i = len;
                    }
                    out.append(hasNewline ? '\n' : ' ');
                    continue;
                }
                boolean inVarLetFrame = (frameStack.get(frameStack.size() - 1) & FRAME_FLAG_IN_VAR_LET) != 0;
                int slashKind = classifySlashBefore(out, out.length(), lastRegexEnd,
                        lastCloseParenOutPos, lastCloseParenWasCtrl, inVarLetFrame, source, i);
                if (slashKind == SLASH_AMBIGUOUS) {
                    return AMBIGUOUS_JS_SENTINEL;
                }
                if (slashKind == SLASH_REGEX) {
                    int reEnd = skipRegexLiteral(source, i);
                    if (reEnd > i) {
                        out.append("/./");
                        lastRegexEnd = out.length() - 1;
                        i = reEnd - 1;
                        continue;
                    }
                }
            }
            if (c >= '0' && c <= '9') {
                int p = i;
                while (p < len) {
                    char nc = source.charAt(p);
                    if (isIdentChar(nc)) {
                        p++;
                    } else if (nc == '\\') {
                        int[] esc = parseUnicodeEscape(source, p);
                        if (esc != null && isJsIdentPart(esc[0])) p = esc[1];
                        else break;
                    } else {
                        break;
                    }
                }
                out.append(source, i, p);
                i = p - 1;
                continue;
            }
            if (isIdentStart(c) || c == '\\' || c >= 128) {
                IdentToken id = readJsIdentifier(source, i);
                if (id != null) {
                    if (("var".equals(id.name) || "let".equals(id.name))
                            && !isPrecededByDot(out, out.length())) {
                        int top = frameStack.size() - 1;
                        frameStack.set(top, frameStack.get(top) | FRAME_FLAG_IN_VAR_LET);
                    }
                    out.append(source, id.start, id.end);
                    i = id.end - 1;
                    continue;
                }
            }
            if (c == ';') {
                int top = frameStack.size() - 1;
                frameStack.set(top, frameStack.get(top) & ~FRAME_FLAG_IN_VAR_LET);
            } else if (c == '(') {
                boolean isCtrl = isSlashControlHeaderBeforeParen(out, out.length());
                frameStack.add(FRAME_PAREN | (isCtrl ? FRAME_FLAG_CTRL_PAREN : 0));
            } else if (c == '[') {
                frameStack.add(FRAME_BRACKET);
            } else if (c == '{') {
                frameStack.add(FRAME_BRACE);
            } else if (c == ')') {
                int top = frameStack.size() - 1;
                if (top > 0 && (frameStack.get(top) & FRAME_KIND_MASK) == FRAME_PAREN) {
                    int popped = frameStack.remove(top);
                    lastCloseParenOutPos = out.length();
                    lastCloseParenWasCtrl = (popped & FRAME_FLAG_CTRL_PAREN) != 0;
                } else {
                    lastCloseParenOutPos = -1;
                    lastCloseParenWasCtrl = false;
                }
            } else if (c == ']') {
                int top = frameStack.size() - 1;
                if (top > 0 && (frameStack.get(top) & FRAME_KIND_MASK) == FRAME_BRACKET) {
                    frameStack.remove(top);
                }
            } else if (c == '}') {
                int top = frameStack.size() - 1;
                if (top > 0) {
                    int kind = frameStack.get(top) & FRAME_KIND_MASK;
                    if (kind == FRAME_TEMPLATE_EXPR) {
                        frameStack.remove(top);
                        inTemplate = true;
                    } else if (kind == FRAME_BRACE) {
                        frameStack.remove(top);
                    }
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean isAtLineStart(CharSequence out) {
        int k = out.length() - 1;
        while (k >= 0 && isHorizontalSpace(out.charAt(k))) k--;
        return k < 0 || isLineTerminator(out.charAt(k));
    }

    private interface RhsHandler {
        /** Returns end index after RHS on valid literal assignment, or -1 on invalid/conflicting RHS. */
        int parseAssignRhs(String clean, int rhs);
    }

    private static int jsIntValue(String clean, String name, int fallback,
                                  boolean allowEmptyQuotedFallback, boolean allowHtmlScriptEnd) {
        final boolean[] found = new boolean[1];
        final int[] resolved = new int[1];
        boolean ok = scanJsAssignments(clean, name, allowHtmlScriptEnd, false, (src, rhs) -> {
            int len = src.length();
            char rc = src.charAt(rhs);
            boolean quoted = rc == '\'' || rc == '"';
            String raw;
            int valueEnd;
            if (quoted) {
                int qEnd = findPlainQuotedEnd(src, rhs);
                if (qEnd < 0) return -1;
                raw = src.substring(rhs + 1, qEnd).trim();
                valueEnd = qEnd + 1;
            } else {
                int p = rhs;
                if (src.charAt(p) == '-') p++;
                int digits = 0;
                while (p < len && src.charAt(p) >= '0' && src.charAt(p) <= '9') {
                    p++;
                    digits++;
                }
                if (digits == 0 || digits > 6) return -1;
                raw = src.substring(rhs, p);
                valueEnd = p;
            }
            if (!checkStatementEnd(src, valueEnd, allowHtmlScriptEnd)) return -1;
            int parsed;
            if (quoted && raw.isEmpty() && allowEmptyQuotedFallback) {
                parsed = fallback;
            } else if (raw.matches("-?[0-9]{1,6}")) {
                parsed = Integer.parseInt(raw);
            } else {
                return -1;
            }
            if (found[0] && parsed != resolved[0]) return -1;
            found[0] = true;
            resolved[0] = parsed;
            return valueEnd;
        });
        if (!ok) return Integer.MIN_VALUE;
        return found[0] ? resolved[0] : fallback;
    }

    /** Returns null on invalid/conflicting/mutated assignment, "" if absent, or trimmed string literal. */
    private static String jsStringValue(String clean, String name, boolean allowHtmlScriptEnd,
                                        boolean ignoreNonGlobalMemberAssign) {
        final boolean[] found = new boolean[1];
        final String[] resolved = new String[1];
        boolean ok = scanJsAssignments(clean, name, allowHtmlScriptEnd, ignoreNonGlobalMemberAssign, (src, rhs) -> {
            char rc = src.charAt(rhs);
            if (rc != '\'' && rc != '"') return -1;
            int qEnd = findPlainQuotedEnd(src, rhs);
            if (qEnd < 0) return -1;
            int valueEnd = qEnd + 1;
            if (!checkStatementEnd(src, valueEnd, allowHtmlScriptEnd)) return -1;
            String parsed = src.substring(rhs + 1, qEnd).trim();
            if (found[0] && !parsed.equals(resolved[0])) return -1;
            found[0] = true;
            resolved[0] = parsed;
            return valueEnd;
        });
        if (!ok) return null;
        return found[0] ? resolved[0] : "";
    }

    private static int findPlainQuotedEnd(String clean, int startQuote) {
        char rc = clean.charAt(startQuote);
        int qEnd = startQuote + 1;
        int len = clean.length();
        while (qEnd < len) {
            char qc = clean.charAt(qEnd);
            if (qc == '\\' || isLineTerminator(qc)) return -1;
            if (qc == rc) return qEnd;
            qEnd++;
        }
        return -1;
    }

    private static boolean checkStatementEnd(String clean, int valueEnd, boolean allowHtmlScriptEnd) {
        int len = clean.length();
        int after = valueEnd;
        while (after < len && isHorizontalSpace(clean.charAt(after))) after++;
        if (after >= len) return true;
        char ac = clean.charAt(after);
        if (ac == ';' || ac == ',' || (allowHtmlScriptEnd && matchesHtmlScriptEnd(clean, after))) {
            return true;
        }
        if (!isLineTerminator(ac)) return false;
        int next = after;
        while (next < len && isJsSpace(clean.charAt(next))) next++;
        if (next >= len) return true;
        char nc = clean.charAt(next);
        IdentToken nextId = readJsIdentifier(clean, next);
        return nc == ';' || nc == ',' || nc == '}'
                || (allowHtmlScriptEnd && matchesHtmlScriptEnd(clean, next))
                || (nextId != null && !"in".equals(nextId.name) && !"instanceof".equals(nextId.name));
    }

    /**
     * Scans JS tokens (ignoring string/template contents) for all direct, member, bracket,
     * parenthesized, destructured, for-loop or reflective updates to {@code name}.
     */
    private static boolean scanJsAssignments(String clean, String name, boolean allowHtmlScriptEnd,
                                             boolean ignoreNonGlobalMemberAssign, RhsHandler handler) {
        int len = clean.length();
        ArrayList<Integer> templateBraces = new ArrayList<>();
        int i = 0;
        while (i < len) {
            char c = clean.charAt(i);
            if (c == '\'' || c == '"') {
                int litStart = i++;
                boolean closed = false;
                while (i < len) {
                    char sc = clean.charAt(i++);
                    if (sc == '\\' && i < len) {
                        char esc = clean.charAt(i++);
                        if (esc == '\r' && i < len && clean.charAt(i) == '\n') i++;
                    } else if (sc == c) {
                        closed = true;
                        break;
                    } else if (isLineTerminator(sc)) {
                        break;
                    }
                }
                int litEnd = i;
                if (closed) {
                    int check = checkQuotedPropertyTarget(clean, name, litStart, litEnd, false,
                            ignoreNonGlobalMemberAssign, handler);
                    if (check < 0) return false;
                    if (check > litEnd) {
                        i = check;
                        continue;
                    }
                }
                continue;
            }
            if (c == '`') {
                int tplStart = i++;
                int res = consumePlainTemplate(clean, i);
                if (res >= 0) {
                    int litEnd = res;
                    int check = checkQuotedPropertyTarget(clean, name, tplStart, litEnd, true,
                            ignoreNonGlobalMemberAssign, handler);
                    if (check < 0) return false;
                    i = Math.max(litEnd, check);
                    continue;
                }
                templateBraces.add(0);
                i = (-res) - 1;
                continue;
            }
            if (!templateBraces.isEmpty()) {
                if (c == '{') {
                    int top = templateBraces.size() - 1;
                    templateBraces.set(top, templateBraces.get(top) + 1);
                    i++;
                    continue;
                }
                if (c == '}') {
                    int top = templateBraces.size() - 1;
                    int depth = templateBraces.get(top);
                    if (depth == 0) {
                        templateBraces.remove(top);
                        int res = consumePlainTemplate(clean, i + 1);
                        if (res >= 0) {
                            i = res;
                        } else {
                            templateBraces.add(0);
                            i = (-res) - 1;
                        }
                        continue;
                    }
                    templateBraces.set(top, depth - 1);
                    i++;
                    continue;
                }
            }
            if (c >= '0' && c <= '9') {
                while (i < len) {
                    char nc = clean.charAt(i);
                    if (isIdentChar(nc)) {
                        i++;
                    } else if (nc == '\\') {
                        int[] esc = parseUnicodeEscape(clean, i);
                        if (esc != null && isJsIdentPart(esc[0])) i = esc[1];
                        else break;
                    } else {
                        break;
                    }
                }
                continue;
            }
            IdentToken id = readJsIdentifier(clean, i);
            if (id == null) {
                i++;
                continue;
            }
            i = id.end;
            if (!id.name.equals(name)) {
                continue;
            }
            int idStart = id.start;
            int idEnd = id.end;

            int dot = prevNonSpace(clean, idStart - 1);
            boolean isSpread = dot >= 2 && clean.charAt(dot) == '.'
                    && clean.charAt(dot - 1) == '.' && clean.charAt(dot - 2) == '.';
            int exprStart = idStart;
            int exprEnd = idEnd;
            boolean isPlainBare = true;
            if (dot >= 0 && clean.charAt(dot) == '.' && !isSpread) {
                int recEndPos = dot - 1;
                if (recEndPos >= 0 && clean.charAt(recEndPos) == '?') recEndPos--;
                int recLast = prevNonSpace(clean, recEndPos);
                if (recLast >= 0) {
                    if (ignoreNonGlobalMemberAssign && !isGlobalReceiver(clean,
                            walkMemberStartBackward(clean, recLast), recLast + 1)) {
                        continue;
                    }
                    exprStart = walkMemberStartBackward(clean, recLast);
                    isPlainBare = false;
                }
            }

            if (isPlainBare) {
                int afterId = nextNonSpace(clean, idEnd);
                if (afterId < len && clean.charAt(afterId) == ':') {
                    continue;
                }
            }

            int afterTarget = evaluateTargetMutation(clean, name, exprStart, exprEnd, isPlainBare, handler);
            if (afterTarget < 0) return false;
            if (afterTarget > idEnd) i = afterTarget;
        }
        return true;
    }

    /**
     * Scans template text starting right after opening {@code `} or interpolated {@code }}.
     * Returns index right after closing {@code `} if no interpolation starts, or {@code -(afterDollarBrace + 1)} if {@code ${} begins.
     */
    private static int consumePlainTemplate(String clean, int start) {
        int len = clean.length();
        int i = start;
        while (i < len) {
            char sc = clean.charAt(i++);
            if (sc == '\\' && i < len) {
                char esc = clean.charAt(i++);
                if (esc == '\r' && i < len && clean.charAt(i) == '\n') i++;
            } else if (sc == '`') {
                return i;
            } else if (sc == '$' && i < len && clean.charAt(i) == '{') {
                return -(i + 1) - 1;
            }
        }
        return len;
    }

    private static int checkQuotedPropertyTarget(String clean, String name, int litStart, int litEnd,
                                                 boolean isTemplate, boolean ignoreNonGlobalMemberAssign,
                                                 RhsHandler handler) {
        String decoded = decodeJsString(clean, litStart + 1, litEnd - 1, !isTemplate);
        if (decoded == null || !decoded.equals(name)) return 0;

        int len = clean.length();
        int keyStart = litStart;
        int keyEnd = litEnd;
        while (true) {
            int lp = prevNonSpace(clean, keyStart - 1);
            int rp = nextNonSpace(clean, keyEnd);
            if (lp >= 0 && rp < len && clean.charAt(lp) == '(' && clean.charAt(rp) == ')'
                    && !isCallCalleeBeforeParen(clean, lp)) {
                keyStart = lp;
                keyEnd = rp + 1;
            } else {
                break;
            }
        }
        int lBracket = prevNonSpace(clean, keyStart - 1);
        int rBracket = nextNonSpace(clean, keyEnd);
        if (lBracket >= 0 && clean.charAt(lBracket) == '[' && rBracket < len && clean.charAt(rBracket) == ']') {
            int recLast = stepPastOptionalDot(clean, prevNonSpace(clean, lBracket - 1));
            if (recLast >= 0 && isReceiverExprEnd(clean, recLast)) {
                int exprStart = walkMemberStartBackward(clean, recLast);
                if (ignoreNonGlobalMemberAssign && !isGlobalReceiver(clean, exprStart, recLast + 1)) {
                    return 0;
                }
                int res = evaluateTargetMutation(clean, name, exprStart, rBracket + 1, false, handler);
                return res < 0 ? -1 : res;
            }
        }
        return 0;
    }

    private static int evaluateTargetMutation(String clean, String name, int exprStart, int exprEnd,
                                              boolean isPlainBare, RhsHandler handler) {
        int len = clean.length();
        boolean grouped = false;
        while (true) {
            int lp = prevNonSpace(clean, exprStart - 1);
            int rp = nextNonSpace(clean, exprEnd);
            if (lp >= 0 && rp < len && clean.charAt(lp) == '(' && clean.charAt(rp) == ')'
                    && !isCallCalleeBeforeParen(clean, lp)) {
                exprStart = lp;
                exprEnd = rp + 1;
                isPlainBare = false;
                grouped = true;
            } else {
                break;
            }
        }
        if (hasPrefixIncDec(clean, exprStart) || hasPostfixIncDec(clean, exprEnd)) return -1;

        int op = nextNonSpace(clean, exprEnd);
        if (op < len && isCompoundAssign(clean, op)) return -1;
        if (isDestructuringOrForLoopTarget(clean, exprStart, exprEnd)) return -1;
        if (op >= len) return grouped ? exprEnd : 0;

        char oc = clean.charAt(op);
        if (oc == '=' && !(op + 1 < len && (clean.charAt(op + 1) == '=' || clean.charAt(op + 1) == '>'))) {
            if (!isPlainBare) return -1;
            int rhs = nextNonSpace(clean, op + 1);
            if (rhs >= len) return -1;
            return handler.parseAssignRhs(clean, rhs);
        }
        return grouped ? exprEnd : 0;
    }

    private static boolean hasPrefixIncDec(String clean, int exprStart) {
        int prev = exprStart - 1;
        boolean newlineBefore = false;
        while (prev >= 0 && isJsSpace(clean.charAt(prev))) {
            if (isLineTerminator(clean.charAt(prev))) newlineBefore = true;
            prev--;
        }
        if (prev >= 1 && ((clean.charAt(prev) == '+' && clean.charAt(prev - 1) == '+')
                || (clean.charAt(prev) == '-' && clean.charAt(prev - 1) == '-'))) {
            int beforeOp = prev - 2;
            char beforeInc = beforeOp >= 0 ? clean.charAt(beforeOp) : 0;
            boolean postfixOnPrior = newlineBefore && beforeOp >= 0
                    && (beforeInc == ')' || beforeInc == ']' || readJsIdentBackward(clean, beforeOp) != null);
            return !postfixOnPrior;
        }
        return false;
    }

    private static boolean hasPostfixIncDec(String clean, int exprEnd) {
        int len = clean.length();
        int op = exprEnd;
        while (op < len && isHorizontalSpace(clean.charAt(op))) op++;
        return op + 1 < len
                && ((clean.charAt(op) == '+' && clean.charAt(op + 1) == '+')
                || (clean.charAt(op) == '-' && clean.charAt(op + 1) == '-'));
    }

    private static boolean isDestructuringOrForLoopTarget(String clean, int exprStart, int exprEnd) {
        int len = clean.length();
        int op = nextNonSpace(clean, exprEnd);
        if (op < len && (matchesWordAt(clean, op, "in") || matchesWordAt(clean, op, "of"))
                && isInsideForHeader(clean, exprStart)) {
            return true;
        }
        int prev = prevNonSpace(clean, exprStart - 1);
        if (prev < 0) return false;
        char pc = clean.charAt(prev);
        boolean validPrefix = pc == '{' || pc == ',' || pc == ':'
                || (pc == '.' && prev >= 2 && clean.charAt(prev - 1) == '.' && clean.charAt(prev - 2) == '.');
        if (!validPrefix && pc == '[') {
            int beforeBracket = prevNonSpace(clean, prev - 1);
            validPrefix = beforeBracket < 0 || !isReceiverExprEnd(clean, beforeBracket);
        }
        if (!validPrefix) return false;

        int paren = 0;
        int bracket = 0;
        int brace = 0;
        ArrayList<Integer> templateBraces = new ArrayList<>();
        int p = exprEnd;
        while (p < len) {
            char ch = clean.charAt(p);
            if (ch == '\'' || ch == '"') {
                p = skipStringForward(clean, p);
                continue;
            }
            if (ch == '`') {
                int tplEnd = consumePlainTemplate(clean, p + 1);
                if (tplEnd >= 0) {
                    p = tplEnd;
                } else {
                    templateBraces.add(0);
                    p = (-tplEnd) - 1;
                }
                continue;
            }
            if (!templateBraces.isEmpty()) {
                if (ch == '{') {
                    int top = templateBraces.size() - 1;
                    templateBraces.set(top, templateBraces.get(top) + 1);
                    p++;
                    continue;
                }
                if (ch == '}') {
                    int top = templateBraces.size() - 1;
                    int depth = templateBraces.get(top);
                    if (depth == 0) {
                        templateBraces.remove(top);
                        int tplEnd = consumePlainTemplate(clean, p + 1);
                        if (tplEnd >= 0) {
                            p = tplEnd;
                        } else {
                            templateBraces.add(0);
                            p = (-tplEnd) - 1;
                        }
                        continue;
                    }
                    templateBraces.set(top, depth - 1);
                    p++;
                    continue;
                }
            }
            if (ch == '(') { paren++; p++; continue; }
            if (ch == ')') {
                if (paren == 0) return false;
                paren--;
                p++;
                continue;
            }
            if (ch == '[') { bracket++; p++; continue; }
            if (ch == '{') { brace++; p++; continue; }
            if (ch == ';') {
                if (paren == 0) return false;
                p++;
                continue;
            }
            if (ch == ']' || ch == '}') {
                if (paren == 0 && ((ch == ']' && bracket == 0) || (ch == '}' && brace == 0))) {
                    int openPos = findMatchingOpen(clean, p, ch == ']' ? '[' : '{', ch);
                    if (openPos >= 0) {
                        int beforeOpen = prevNonSpace(clean, openPos - 1);
                        if (beforeOpen >= 0 && clean.charAt(beforeOpen) == '='
                                && !(beforeOpen >= 1 && clean.charAt(beforeOpen - 1) == '=')) {
                            return false;
                        }
                    }
                    int afterClose = nextNonSpace(clean, p + 1);
                    if (afterClose < len) {
                        char ac = clean.charAt(afterClose);
                        if (ac == '=' && !(afterClose + 1 < len
                                && (clean.charAt(afterClose + 1) == '=' || clean.charAt(afterClose + 1) == '>'))) {
                            return true;
                        }
                        if (matchesWordAt(clean, afterClose, "in") || matchesWordAt(clean, afterClose, "of")) {
                            return isInsideForHeader(clean, openPos >= 0 ? openPos : p);
                        }
                    }
                    p++;
                    continue;
                }
                if (ch == ']') bracket--;
                else brace--;
                p++;
                continue;
            }
            p++;
        }
        return false;
    }

    private static boolean isInsideForHeader(String clean, int pos) {
        int p = prevNonSpace(clean, pos - 1);
        IdentToken kw = p >= 0 ? readJsIdentBackward(clean, p) : null;
        if (kw != null && ("var".equals(kw.name) || "let".equals(kw.name) || "const".equals(kw.name))) {
            p = prevNonSpace(clean, kw.start - 1);
        }
        if (p < 0 || clean.charAt(p) != '(') return false;
        int forEnd = prevNonSpace(clean, p - 1);
        IdentToken forTok = forEnd >= 0 ? readJsIdentBackward(clean, forEnd) : null;
        if (forTok != null && "for".equals(forTok.name)) return true;
        if (forTok != null && "await".equals(forTok.name)) {
            int beforeAwait = prevNonSpace(clean, forTok.start - 1);
            IdentToken fTok = beforeAwait >= 0 ? readJsIdentBackward(clean, beforeAwait) : null;
            return fTok != null && "for".equals(fTok.name);
        }
        return false;
    }

    private static final class CalleeProp {
        final String name;
        final int segStart;
        final int recvLast;
        CalleeProp(String name, int segStart, int recvLast) {
            this.name = name;
            this.segStart = segStart;
            this.recvLast = recvLast;
        }
    }

    /** Conservative fail-closed gate rejecting reflective/dynamic JS APIs and ambiguous slash contexts. */
    private static boolean containsUnsupportedDynamicJs(String clean) {
        if (clean == AMBIGUOUS_JS_SENTINEL) return true;
        int len = clean.length();
        ArrayList<Integer> templateBraces = new ArrayList<>();
        int i = 0;
        while (i < len) {
            char c = clean.charAt(i);
            if (c == '\'' || c == '"') {
                int litStart = i++;
                boolean closed = false;
                while (i < len) {
                    char sc = clean.charAt(i++);
                    if (sc == '\\' && i < len) {
                        char esc = clean.charAt(i++);
                        if (esc == '\r' && i < len && clean.charAt(i) == '\n') i++;
                    } else if (sc == c) {
                        closed = true;
                        break;
                    } else if (isLineTerminator(sc)) {
                        break;
                    }
                }
                if (closed && hasUnsupportedDynamicBracketKey(clean, litStart, i, false)) return true;
                continue;
            }
            if (c == '`') {
                int tplStart = i++;
                int res = consumePlainTemplate(clean, i);
                if (res >= 0) {
                    if (hasUnsupportedDynamicBracketKey(clean, tplStart, res, true)) return true;
                    i = res;
                    continue;
                }
                templateBraces.add(0);
                i = (-res) - 1;
                continue;
            }
            if (!templateBraces.isEmpty()) {
                if (c == '{') {
                    int top = templateBraces.size() - 1;
                    templateBraces.set(top, templateBraces.get(top) + 1);
                    i++;
                    continue;
                }
                if (c == '}') {
                    int top = templateBraces.size() - 1;
                    int depth = templateBraces.get(top);
                    if (depth == 0) {
                        templateBraces.remove(top);
                        int res = consumePlainTemplate(clean, i + 1);
                        if (res >= 0) {
                            i = res;
                        } else {
                            templateBraces.add(0);
                            i = (-res) - 1;
                        }
                        continue;
                    }
                    templateBraces.set(top, depth - 1);
                    i++;
                    continue;
                }
            }
            if (c >= '0' && c <= '9') {
                while (i < len) {
                    char nc = clean.charAt(i);
                    if (isIdentChar(nc)) {
                        i++;
                    } else if (nc == '\\') {
                        int[] esc = parseUnicodeEscape(clean, i);
                        if (esc != null && isJsIdentPart(esc[0])) i = esc[1];
                        else break;
                    } else {
                        break;
                    }
                }
                continue;
            }
            IdentToken id = readJsIdentifier(clean, i);
            if (id == null) {
                i++;
                continue;
            }
            i = id.end;
            String word = id.name;
            int beforeDot = prevNonSpace(clean, id.start - 1);
            if ("with".equals(word)) {
                int after = nextNonSpace(clean, i);
                if (!(beforeDot >= 0 && clean.charAt(beforeDot) == '.')
                        && after < len && clean.charAt(after) == '(') {
                    return true;
                }
                continue;
            }
            int recvLast = -1;
            if (beforeDot >= 0 && clean.charAt(beforeDot) == '.') {
                recvLast = stepPastOptionalDot(clean, beforeDot);
                if (recvLast == beforeDot) recvLast = prevNonSpace(clean, beforeDot - 1);
            }
            if (isUnsupportedDynamicKey(clean, recvLast, word)) return true;
        }
        return false;
    }

    private static boolean hasUnsupportedDynamicBracketKey(String clean, int litStart, int litEnd, boolean isTemplate) {
        int len = clean.length();
        int keyStart = litStart;
        int keyEnd = litEnd;
        while (true) {
            int lp = prevNonSpace(clean, keyStart - 1);
            int rp = nextNonSpace(clean, keyEnd);
            if (lp >= 0 && rp < len && clean.charAt(lp) == '(' && clean.charAt(rp) == ')'
                    && !isCallCalleeBeforeParen(clean, lp)) {
                keyStart = lp;
                keyEnd = rp + 1;
            } else {
                break;
            }
        }
        int lBracket = prevNonSpace(clean, keyStart - 1);
        int rBracket = nextNonSpace(clean, keyEnd);
        if (lBracket >= 0 && clean.charAt(lBracket) == '['
                && rBracket < len && clean.charAt(rBracket) == ']') {
            String key = decodeJsString(clean, litStart + 1, litEnd - 1, !isTemplate);
            if (key == null || !isCandidateUnsupportedDynamicName(key)) {
                return false;
            }
            int beforeBracket = prevNonSpace(clean, lBracket - 1);
            int recLast = stepPastOptionalDot(clean, beforeBracket);
            if (recLast >= 0 && isReceiverExprEnd(clean, recLast)) {
                return isUnsupportedDynamicKey(clean, recLast, key);
            }
            if (beforeBracket >= 0 && (clean.charAt(beforeBracket) == '{' || clean.charAt(beforeBracket) == ',')) {
                int afterBracket = nextNonSpace(clean, rBracket + 1);
                if (afterBracket < len && clean.charAt(afterBracket) == ':') {
                    return isUnsupportedDynamicKey(clean, -1, key);
                }
            }
            return false;
        }
        if (!isTemplate && keyStart == litStart) {
            int prev = prevNonSpace(clean, litStart - 1);
            int next = nextNonSpace(clean, litEnd);
            if (prev >= 0 && (clean.charAt(prev) == '{' || clean.charAt(prev) == ',')
                    && next < len && clean.charAt(next) == ':') {
                String key = decodeJsString(clean, litStart + 1, litEnd - 1, true);
                return key != null && isUnsupportedDynamicKey(clean, -1, key);
            }
        }
        return false;
    }

    private static boolean isCandidateUnsupportedDynamicName(String name) {
        switch (name) {
            case "Reflect": case "defineProperty": case "defineProperties":
            case "eval": case "Function": case "Proxy": case "setPrototypeOf":
            case "assign":
                return true;
            default:
                return false;
        }
    }

    private static boolean isUnsupportedDynamicKey(String clean, int recvLast, String name) {
        switch (name) {
            case "Reflect": case "defineProperty": case "defineProperties":
            case "eval": case "Function": case "Proxy": case "setPrototypeOf":
                return true;
            case "assign":
                if (recvLast < 0) return true;
                CalleeProp recv = extractCalleeProp(clean, recvLast);
                return recv == null || !"location".equals(recv.name);
            default:
                return false;
        }
    }

    private static int stepPastOptionalDot(CharSequence clean, int pos) {
        if (pos >= 1 && clean.charAt(pos) == '.' && clean.charAt(pos - 1) == '?') {
            return prevNonSpace(clean, pos - 2);
        }
        return pos;
    }

    private static CalleeProp extractCalleeProp(String clean, int endPos) {
        int pos = endPos;
        while (pos >= 0 && clean.charAt(pos) == ')') {
            int open = findMatchingOpen(clean, pos, '(', ')');
            if (open < 0 || isCallCalleeBeforeParen(clean, open)) break;
            pos = prevNonSpace(clean, pos - 1);
        }
        if (pos < 0) return null;
        char ch = clean.charAt(pos);
        if (ch == ']') {
            int lBracket = findMatchingOpen(clean, pos, '[', ']');
            if (lBracket < 0) return null;
            int innerStart = nextNonSpace(clean, lBracket + 1);
            int innerEnd = prevNonSpace(clean, pos - 1);
            while (innerStart <= innerEnd && clean.charAt(innerStart) == '(' && clean.charAt(innerEnd) == ')') {
                int matchOpen = findMatchingOpen(clean, innerEnd, '(', ')');
                if (matchOpen != innerStart) break;
                innerStart = nextNonSpace(clean, innerStart + 1);
                innerEnd = prevNonSpace(clean, innerEnd - 1);
            }
            if (innerStart > innerEnd) return null;
            char q = clean.charAt(innerStart);
            int expectedEnd;
            if (q == '\'' || q == '"') expectedEnd = skipStringForward(clean, innerStart) - 1;
            else if (q == '`') expectedEnd = consumePlainTemplate(clean, innerStart + 1) - 1;
            else return null;
            if (expectedEnd != innerEnd) return null;
            String prop = decodeJsString(clean, innerStart + 1, innerEnd, q != '`');
            if (prop == null) return null;
            int recvLast = stepPastOptionalDot(clean, prevNonSpace(clean, lBracket - 1));
            return new CalleeProp(prop, lBracket, recvLast);
        }
        IdentToken id = readJsIdentBackward(clean, pos);
        if (id != null) {
            int beforeId = prevNonSpace(clean, id.start - 1);
            int recvLast = -1;
            if (beforeId >= 0 && clean.charAt(beforeId) == '.') {
                int dotPrev = beforeId - 1;
                if (dotPrev >= 0 && clean.charAt(dotPrev) == '?') dotPrev--;
                recvLast = prevNonSpace(clean, dotPrev);
            }
            return new CalleeProp(id.name, id.start, recvLast);
        }
        return null;
    }

    private static int walkMemberStartBackward(CharSequence clean, int lastCharPos) {
        int pos = lastCharPos;
        while (pos >= 0) {
            char ch = clean.charAt(pos);
            if (ch == ']') {
                int open = findMatchingOpen(clean, pos, '[', ']');
                if (open < 0) return pos;
                int before = stepPastOptionalDot(clean, prevNonSpace(clean, open - 1));
                if (before >= 0 && isReceiverExprEnd(clean, before)) { pos = before; continue; }
                return open;
            }
            if (ch == ')') {
                int open = findMatchingOpen(clean, pos, '(', ')');
                if (open < 0) return pos;
                if (isCallCalleeBeforeParen(clean, open)) {
                    int before = prevNonSpace(clean, open - 1);
                    if (before >= 0) { pos = before; continue; }
                }
                return open;
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                return Math.max(0, findQuotedStart(clean, pos));
            }
            IdentToken id = readJsIdentBackward(clean, pos);
            if (id != null) {
                int before = prevNonSpace(clean, id.start - 1);
                if (before >= 0 && clean.charAt(before) == '.'
                        && !(before >= 2 && clean.charAt(before - 1) == '.' && clean.charAt(before - 2) == '.')) {
                    int nextPos = before - 1;
                    if (nextPos >= 0 && clean.charAt(nextPos) == '?') nextPos--;
                    int prevTok = prevNonSpace(clean, nextPos);
                    if (prevTok >= 0) { pos = prevTok; continue; }
                }
                return id.start;
            }
            return pos;
        }
        return 0;
    }

    /**
     * Finds the matching {@code openCh} for {@code closeCh} at {@code closePos} by scanning
     * comment-stripped JS forward, accurately skipping line-continuation strings and nested templates.
     */
    private static int findMatchingOpen(CharSequence clean, int closePos, char openCh, char closeCh) {
        if (closePos <= 0 || closePos >= clean.length()) return -1;
        char quote = 0;
        boolean inTemplate = false;
        ArrayList<Integer> templateBraces = new ArrayList<>();
        ArrayList<Integer> openStack = new ArrayList<>();
        for (int p = 0; p <= closePos; p++) {
            char c = clean.charAt(p);
            if (quote != 0) {
                if (c == '\\' && p + 1 <= closePos) {
                    char next = clean.charAt(++p);
                    if (next == '\r' && p + 1 <= closePos && clean.charAt(p + 1) == '\n') p++;
                } else if (c == quote || isLineTerminator(c)) {
                    quote = 0;
                }
                continue;
            }
            if (inTemplate) {
                if (c == '\\' && p + 1 <= closePos) {
                    char next = clean.charAt(++p);
                    if (next == '\r' && p + 1 <= closePos && clean.charAt(p + 1) == '\n') p++;
                } else if (c == '`') {
                    inTemplate = false;
                } else if (c == '$' && p + 1 <= closePos && clean.charAt(p + 1) == '{') {
                    p++;
                    inTemplate = false;
                    templateBraces.add(0);
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '`') {
                inTemplate = true;
                continue;
            }
            if (!templateBraces.isEmpty()) {
                if (c == '{') {
                    int top = templateBraces.size() - 1;
                    templateBraces.set(top, templateBraces.get(top) + 1);
                    if (openCh == '{') openStack.add(p);
                    continue;
                }
                if (c == '}') {
                    int top = templateBraces.size() - 1;
                    int depth = templateBraces.get(top);
                    if (depth == 0) {
                        templateBraces.remove(top);
                        inTemplate = true;
                        if (p == closePos) return -1;
                        continue;
                    }
                    templateBraces.set(top, depth - 1);
                    if (closeCh == '}') {
                        int match = openStack.isEmpty() ? -1 : openStack.remove(openStack.size() - 1);
                        if (p == closePos) return match;
                    }
                    continue;
                }
            }
            if (c == openCh) {
                openStack.add(p);
            } else if (c == closeCh) {
                int match = openStack.isEmpty() ? -1 : openStack.remove(openStack.size() - 1);
                if (p == closePos) return match;
            }
        }
        return -1;
    }

    /**
     * Finds the opening quote/backtick index for the string or template literal ending at {@code endQuotePos}
     * by scanning comment-stripped JS forward.
     */
    private static int findQuotedStart(CharSequence clean, int endQuotePos) {
        if (endQuotePos <= 0 || endQuotePos >= clean.length()) return 0;
        char quote = 0;
        int quoteStart = -1;
        boolean inTemplate = false;
        ArrayList<Integer> templateBraces = new ArrayList<>();
        ArrayList<Integer> templateStarts = new ArrayList<>();
        for (int p = 0; p <= endQuotePos; p++) {
            char c = clean.charAt(p);
            if (quote != 0) {
                if (c == '\\' && p + 1 <= endQuotePos) {
                    char next = clean.charAt(++p);
                    if (next == '\r' && p + 1 <= endQuotePos && clean.charAt(p + 1) == '\n') p++;
                } else if (c == quote) {
                    if (p == endQuotePos) return quoteStart;
                    quote = 0;
                    quoteStart = -1;
                } else if (isLineTerminator(c)) {
                    quote = 0;
                    quoteStart = -1;
                }
                continue;
            }
            if (inTemplate) {
                if (c == '\\' && p + 1 <= endQuotePos) {
                    char next = clean.charAt(++p);
                    if (next == '\r' && p + 1 <= endQuotePos && clean.charAt(p + 1) == '\n') p++;
                } else if (c == '`') {
                    int start = templateStarts.isEmpty() ? 0 : templateStarts.remove(templateStarts.size() - 1);
                    if (p == endQuotePos) return start;
                    inTemplate = false;
                } else if (c == '$' && p + 1 <= endQuotePos && clean.charAt(p + 1) == '{') {
                    p++;
                    inTemplate = false;
                    templateBraces.add(0);
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                quoteStart = p;
                continue;
            }
            if (c == '`') {
                inTemplate = true;
                templateStarts.add(p);
                continue;
            }
            if (!templateBraces.isEmpty()) {
                if (c == '{') {
                    int top = templateBraces.size() - 1;
                    templateBraces.set(top, templateBraces.get(top) + 1);
                } else if (c == '}') {
                    int top = templateBraces.size() - 1;
                    int depth = templateBraces.get(top);
                    if (depth == 0) {
                        templateBraces.remove(top);
                        inTemplate = true;
                    } else {
                        templateBraces.set(top, depth - 1);
                    }
                }
            }
        }
        return 0;
    }

    private static int skipStringForward(String clean, int startQuote) {
        char q = clean.charAt(startQuote);
        int i = startQuote + 1;
        int len = clean.length();
        while (i < len) {
            char sc = clean.charAt(i++);
            if (sc == '\\' && i < len) {
                char esc = clean.charAt(i++);
                if (esc == '\r' && i < len && clean.charAt(i) == '\n') i++;
            } else if (sc == q || isLineTerminator(sc)) {
                break;
            }
        }
        return i;
    }

    private static boolean isPrecededByDot(CharSequence s, int tokenStart) {
        int beforeDot = prevNonSpace(s, tokenStart - 1);
        return beforeDot >= 0 && s.charAt(beforeDot) == '.'
                && !(beforeDot >= 2 && s.charAt(beforeDot - 1) == '.' && s.charAt(beforeDot - 2) == '.');
    }

    private static boolean isReceiverExprEnd(CharSequence clean, int pos) {
        char ch = clean.charAt(pos);
        if (ch == '\'' || ch == '"' || ch == '`' || ch == ']') return true;
        if (ch == ')') {
            int lp = findMatchingOpen(clean, pos, '(', ')');
            return lp >= 0 && !isControlHeaderBeforeParen(clean, lp);
        }
        IdentToken id = readJsIdentBackward(clean, pos);
        if (id != null) {
            return isPrecededByDot(clean, id.start) || !isKeywordBeforeBracketOrParen(id.name);
        }
        return false;
    }

    private static boolean isControlHeaderBeforeParen(CharSequence clean, int lParen) {
        int before = prevNonSpace(clean, lParen - 1);
        if (before < 0) return false;
        IdentToken id = readJsIdentBackward(clean, before);
        if (id == null || isPrecededByDot(clean, id.start)) return false;
        if ("await".equals(id.name)) {
            int beforeAwait = prevNonSpace(clean, id.start - 1);
            IdentToken forTok = beforeAwait >= 0 ? readJsIdentBackward(clean, beforeAwait) : null;
            return forTok != null && "for".equals(forTok.name) && !isPrecededByDot(clean, forTok.start);
        }
        switch (id.name) {
            case "if": case "while": case "for": case "with": case "switch": case "catch":
                return true;
            default:
                return false;
        }
    }

    private static boolean isSlashControlHeaderBeforeParen(CharSequence clean, int lParen) {
        int before = prevNonSpace(clean, lParen - 1);
        if (before < 0) return false;
        IdentToken id = readJsIdentBackward(clean, before);
        if (id == null || isPrecededByDot(clean, id.start)) return false;
        if ("await".equals(id.name)) {
            int beforeAwait = prevNonSpace(clean, id.start - 1);
            IdentToken forTok = beforeAwait >= 0 ? readJsIdentBackward(clean, beforeAwait) : null;
            return forTok != null && "for".equals(forTok.name) && !isPrecededByDot(clean, forTok.start);
        }
        switch (id.name) {
            case "if": case "while": case "for": case "with":
                return true;
            default:
                return false;
        }
    }

    private static boolean isCallCalleeBeforeParen(CharSequence clean, int lParen) {
        int before = prevNonSpace(clean, lParen - 1);
        if (before < 0) return false;
        char ch = clean.charAt(before);
        if (ch == ']') return true;
        if (ch == ')') {
            int prevLp = findMatchingOpen(clean, before, '(', ')');
            return prevLp >= 0 && !isControlHeaderBeforeParen(clean, prevLp);
        }
        IdentToken id = readJsIdentBackward(clean, before);
        if (id == null) return false;
        return isPrecededByDot(clean, id.start) || !isKeywordBeforeBracketOrParen(id.name);
    }

    private static boolean isKeywordBeforeBracketOrParen(String word) {
        switch (word) {
            case "typeof": case "void": case "delete": case "return": case "throw":
            case "yield": case "await": case "in": case "of": case "instanceof":
            case "case": case "else": case "do": case "new": case "extends":
            case "var": case "let": case "const":
            case "if": case "while": case "for": case "with": case "switch": case "catch":
                return true;
            default:
                return false;
        }
    }

    private static boolean isGlobalReceiver(String clean, int start, int end) {
        int curEnd = prevNonSpace(clean, end - 1);
        int depth = 0;
        while (curEnd >= start && depth++ < 16) {
            CalleeProp seg = extractCalleeProp(clean, curEnd);
            if (seg == null) return false;
            switch (seg.name) {
                case "window": case "self": case "globalThis": case "this":
                case "frames": case "parent": case "top":
                    break;
                default:
                    return false;
            }
            if (seg.recvLast < start) {
                int before = prevNonSpace(clean, seg.segStart - 1);
                if (before < start) return true;
                char bc = clean.charAt(before);
                return bc == '(' || bc == ',' || bc == ':' || bc == '?' || bc == '|' || bc == '&';
            }
            curEnd = seg.recvLast;
        }
        return false;
    }

    private static String decodeJsString(String clean, int start, int end, boolean allowLegacyOctal) {
        if (end < start) return null;
        if (clean.indexOf('\\', start) < 0 || clean.indexOf('\\', start) >= end) {
            return clean.substring(start, end);
        }
        StringBuilder sb = new StringBuilder(end - start);
        for (int k = start; k < end; k++) {
            char ch = clean.charAt(k);
            if (ch != '\\' || k + 1 >= end) {
                sb.append(ch);
                continue;
            }
            char esc = clean.charAt(++k);
            switch (esc) {
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'v': sb.append('\u000b'); break;
                case '\\': case '\'': case '"': case '`': sb.append(esc); break;
                case '\r':
                    if (k + 1 < end && clean.charAt(k + 1) == '\n') k++;
                    break;
                case '\n': case '\u2028': case '\u2029':
                    break;
                case 'x':
                    if (k + 2 < end) {
                        int cp = parseHex(clean, k + 1, 2);
                        if (cp >= 0) { sb.append((char) cp); k += 2; break; }
                    }
                    sb.append(esc);
                    break;
                case 'u':
                    if (k + 1 < end && clean.charAt(k + 1) == '{') {
                        int close = clean.indexOf('}', k + 2);
                        if (close > k + 2 && close < end) {
                            int cp = parseUnicodeBraceHex(clean, k + 2, close - (k + 2));
                            if (cp >= 0) {
                                sb.append(Character.toChars(cp));
                                k = close;
                                break;
                            }
                        }
                    } else if (k + 4 < end) {
                        int cp = parseHex(clean, k + 1, 4);
                        if (cp >= 0) { sb.append((char) cp); k += 4; break; }
                    }
                    sb.append(esc);
                    break;
                case '0': case '1': case '2': case '3':
                case '4': case '5': case '6': case '7':
                    if (allowLegacyOctal) {
                        int code = esc - '0';
                        int maxMore = (esc <= '3') ? 2 : 1;
                        while (maxMore > 0 && k + 1 < end) {
                            char oc = clean.charAt(k + 1);
                            if (oc < '0' || oc > '7') break;
                            code = (code << 3) | (oc - '0');
                            k++;
                            maxMore--;
                        }
                        sb.append((char) code);
                        break;
                    }
                    if (esc == '0' && (k + 1 >= end || clean.charAt(k + 1) < '0' || clean.charAt(k + 1) > '9')) {
                        sb.append('\0');
                        break;
                    }
                    return null;
                default:
                    sb.append(esc);
                    break;
            }
        }
        return sb.toString();
    }

    private static int parseHex(CharSequence s, int off, int count) {
        int val = 0;
        for (int i = 0; i < count; i++) {
            int d = Character.digit(s.charAt(off + i), 16);
            if (d < 0) return -1;
            val = (val << 4) | d;
        }
        return val;
    }

    private static int parseUnicodeBraceHex(CharSequence s, int off, int count) {
        if (count <= 0) return -1;
        int val = 0;
        for (int i = 0; i < count; i++) {
            int d = Character.digit(s.charAt(off + i), 16);
            if (d < 0) return -1;
            val = (val << 4) | d;
            if (val > 0x10FFFF) return -1;
        }
        return val;
    }

    private static final class IdentToken {
        final String name;
        final int start;
        final int end;
        IdentToken(String name, int start, int end) {
            this.name = name;
            this.start = start;
            this.end = end;
        }
    }

    private static int[] parseUnicodeEscape(CharSequence s, int backslashPos) {
        int len = s.length();
        if (backslashPos < 0 || backslashPos + 1 >= len || s.charAt(backslashPos) != '\\' || s.charAt(backslashPos + 1) != 'u') {
            return null;
        }
        if (backslashPos + 2 < len && s.charAt(backslashPos + 2) == '{') {
            int k = backslashPos + 3;
            while (k < len && Character.digit(s.charAt(k), 16) >= 0) k++;
            if (k == backslashPos + 3 || k >= len || s.charAt(k) != '}') return null;
            int cp = parseUnicodeBraceHex(s, backslashPos + 3, k - (backslashPos + 3));
            return cp >= 0 ? new int[] { cp, k + 1 } : null;
        }
        if (backslashPos + 6 > len) return null;
        int cp = parseHex(s, backslashPos + 2, 4);
        return cp >= 0 ? new int[] { cp, backslashPos + 6 } : null;
    }

    private static IdentToken readJsIdentifier(CharSequence clean, int start) {
        int len = clean.length();
        if (start < 0 || start >= len) return null;
        char first = clean.charAt(start);
        if (isIdentStart(first)) {
            int i = start + 1;
            while (i < len && isIdentChar(clean.charAt(i))) i++;
            if (i == len || (clean.charAt(i) != '\\' && clean.charAt(i) < 128)) {
                return new IdentToken(clean.subSequence(start, i).toString(), start, i);
            }
        } else if (first != '\\' && first < 128) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        int p = start;
        boolean firstElem = true;
        while (p < len) {
            int cp;
            int nextP;
            if (clean.charAt(p) == '\\') {
                int[] esc = parseUnicodeEscape(clean, p);
                if (esc == null) break;
                cp = esc[0];
                nextP = esc[1];
            } else {
                cp = Character.codePointAt(clean, p);
                nextP = p + Character.charCount(cp);
            }
            if (firstElem ? !isJsIdentStart(cp) : !isJsIdentPart(cp)) break;
            sb.appendCodePoint(cp);
            p = nextP;
            firstElem = false;
        }
        return firstElem ? null : new IdentToken(sb.toString(), start, p);
    }

    private static int matchIdentElementBackward(CharSequence clean, int pos) {
        if (pos < 0) return -1;
        char ch = clean.charAt(pos);
        if (ch == '}') {
            int k = pos - 1;
            while (k >= 0 && Character.digit(clean.charAt(k), 16) >= 0) k--;
            if (k < pos - 1 && k >= 2 && clean.charAt(k) == '{'
                    && clean.charAt(k - 1) == 'u' && clean.charAt(k - 2) == '\\') {
                int cp = parseUnicodeBraceHex(clean, k + 1, pos - (k + 1));
                if (cp >= 0 && isJsIdentPart(cp)) return k - 2;
            }
            return -1;
        }
        if (pos >= 5 && clean.charAt(pos - 5) == '\\' && clean.charAt(pos - 4) == 'u') {
            int cp = parseHex(clean, pos - 3, 4);
            if (cp >= 0 && isJsIdentPart(cp)) return pos - 5;
        }
        int cp = Character.codePointBefore(clean, pos + 1);
        if (!isJsIdentPart(cp)) return -1;
        return (pos + 1) - Character.charCount(cp);
    }

    private static IdentToken readJsIdentBackward(CharSequence clean, int endPos) {
        if (endPos < 0 || endPos >= clean.length()) return null;
        char last = clean.charAt(endPos);
        if (isIdentChar(last)) {
            int s = endPos;
            while (s > 0 && isIdentChar(clean.charAt(s - 1))) s--;
            if (s == 0 || (clean.charAt(s - 1) != '\\' && clean.charAt(s - 1) != '}' && clean.charAt(s - 1) < 128)) {
                return isIdentStart(clean.charAt(s))
                        ? new IdentToken(clean.subSequence(s, endPos + 1).toString(), s, endPos + 1)
                        : null;
            }
        } else if (last != '}' && last < 128) {
            return null;
        }
        int p = endPos;
        int identStart = -1;
        while (p >= 0) {
            int elemStart = matchIdentElementBackward(clean, p);
            if (elemStart < 0) break;
            identStart = elemStart;
            p = elemStart - 1;
        }
        if (identStart < 0) return null;
        IdentToken tok = readJsIdentifier(clean, identStart);
        return tok != null && tok.end == endPos + 1 ? tok : null;
    }

    private static boolean isJsIdentStart(int cp) {
        if (cp < 128) {
            return (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || cp == '_' || cp == '$';
        }
        return Character.isUnicodeIdentifierStart(cp);
    }

    private static boolean isJsIdentPart(int cp) {
        if (cp < 128) return isJsIdentStart(cp) || (cp >= '0' && cp <= '9');
        return Character.isUnicodeIdentifierPart(cp) || cp == 0x200C || cp == 0x200D;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isHtmlCloseTagAt(CharSequence src, int ltPos) {
        int len = src.length();
        if (ltPos < 0 || ltPos + 2 >= len || src.charAt(ltPos) != '<'
                || src.charAt(ltPos + 1) != '/' || !isAsciiLetter(src.charAt(ltPos + 2))) {
            return false;
        }
        int p = ltPos + 3;
        while (p < len) {
            char c = src.charAt(p);
            if (isAsciiLetter(c) || (c >= '0' && c <= '9') || c == '-' || c == ':') p++;
            else break;
        }
        while (p < len && isHorizontalSpace(src.charAt(p))) p++;
        return p < len && src.charAt(p) == '>';
    }

    private static boolean isRegexPrefixKeyword(String word) {
        switch (word) {
            case "return": case "case": case "throw": case "else": case "do":
            case "typeof": case "void": case "delete": case "in":
            case "instanceof": case "new": case "export": case "default":
            case "debugger": case "break": case "continue":
                return true;
            default:
                return false;
        }
    }

    private static boolean hasLineTerminatorBetween(CharSequence s, int fromExclusive, int toExclusive) {
        for (int i = fromExclusive + 1; i < toExclusive; i++) {
            if (isLineTerminator(s.charAt(i))) return true;
        }
        return false;
    }

    private static boolean isJumpLabel(CharSequence before, int labelStart) {
        int prev = prevNonSpace(before, labelStart - 1);
        if (prev < 0 || hasLineTerminatorBetween(before, prev, labelStart)) return false;
        IdentToken kw = readJsIdentBackward(before, prev);
        return kw != null && !isPrecededByDot(before, kw.start)
                && ("break".equals(kw.name) || "continue".equals(kw.name));
    }

    private static boolean isUninitializedVarOrLetBinding(CharSequence before, int identStart, boolean inVarLetFrame) {
        int prev = prevNonSpace(before, identStart - 1);
        if (prev < 0) return false;
        if (before.charAt(prev) == ',') return inVarLetFrame;
        IdentToken directKw = readJsIdentBackward(before, prev);
        return directKw != null && !isPrecededByDot(before, directKw.start)
                && ("var".equals(directKw.name) || "let".equals(directKw.name));
    }

    /**
     * Classifies a non-comment {@code /} token using forward lexer state:
     * <ul>
     *   <li>{@link #SLASH_REGEX}: ECMAScript positions where division is always a syntax error
     *       (including {@code debugger}/{@code break}/{@code continue}, jump labels, spread {@code ...},
     *       odd {@code +}/{@code -} runs via maximal munch, and control-header {@code )}).</li>
     *   <li>{@link #SLASH_DIVISION}: positions where a regex literal is always a syntax error (or HTML {@code </tag>}).</li>
     *   <li>{@link #SLASH_AMBIGUOUS}: context-sensitive tokens ({@code }}, {@code of}, {@code await}, {@code yield},
     *       uninitialized {@code var}/{@code let} bindings followed by a line terminator, or unbalanced {@code )})
     *       that fail closed unconditionally so no regex-vs-division misparse can hide dynamic JS.</li>
     * </ul>
     */
    private static int classifySlashBefore(CharSequence before, int beforeLen, int lastRegexEnd,
                                           int lastCloseParenOutPos, boolean lastCloseParenWasCtrl,
                                           boolean inVarLetFrame, String source, int slashPos) {
        int prev = prevNonSpace(before, beforeLen - 1);
        if (prev < 0) return SLASH_REGEX;
        if (prev == lastRegexEnd) return SLASH_DIVISION;
        char pc = before.charAt(prev);
        if (pc == '<') {
            return (prev == beforeLen - 1 && slashPos > 0 && source.charAt(slashPos - 1) == '<'
                    && isHtmlCloseTagAt(source, slashPos - 1)) ? SLASH_DIVISION : SLASH_REGEX;
        }
        if (pc == '+' || pc == '-') {
            int run = 1;
            while (prev - run >= 0 && before.charAt(prev - run) == pc) run++;
            return (run & 1) == 1 ? SLASH_REGEX : SLASH_DIVISION;
        }
        if (pc == '.') {
            return (prev >= 2 && before.charAt(prev - 1) == '.' && before.charAt(prev - 2) == '.')
                    ? SLASH_REGEX : SLASH_DIVISION;
        }
        if (pc == '(' || pc == '[' || pc == '{' || pc == ',' || pc == ';' || pc == ':'
                || pc == '?' || pc == '=' || pc == '!' || pc == '&' || pc == '|' || pc == '^'
                || pc == '~' || pc == '*' || pc == '/' || pc == '%' || pc == '>') {
            return SLASH_REGEX;
        }
        if (pc == ')') {
            if (prev == lastCloseParenOutPos) {
                return lastCloseParenWasCtrl ? SLASH_REGEX : SLASH_DIVISION;
            }
            return SLASH_AMBIGUOUS;
        }
        IdentToken id = readJsIdentBackward(before, prev);
        if (id != null) {
            if (isPrecededByDot(before, id.start)) return SLASH_DIVISION;
            if (isRegexPrefixKeyword(id.name)) return SLASH_REGEX;
            if (isJumpLabel(before, id.start)) return SLASH_REGEX;
            if ("of".equals(id.name) || "await".equals(id.name) || "yield".equals(id.name)) {
                return SLASH_AMBIGUOUS;
            }
            if (hasLineTerminatorBetween(before, prev, beforeLen)
                    && isUninitializedVarOrLetBinding(before, id.start, inVarLetFrame)) {
                return SLASH_AMBIGUOUS;
            }
            return SLASH_DIVISION;
        }
        if (pc == '}') return SLASH_AMBIGUOUS;
        return SLASH_DIVISION;
    }

    private static int skipRegexLiteral(String src, int slashPos) {
        int len = src.length();
        if (slashPos + 1 >= len) return -1;
        char first = src.charAt(slashPos + 1);
        if (first == '/' || first == '*' || isLineTerminator(first)) return -1;
        boolean inClass = false;
        int p = slashPos + 1;
        while (p < len) {
            char ch = src.charAt(p);
            if (ch == '\\') {
                if (p + 1 >= len || isLineTerminator(src.charAt(p + 1))) return -1;
                p += 2;
                continue;
            }
            if (isLineTerminator(ch)) return -1;
            if (ch == '[' && !inClass) {
                inClass = true;
                p++;
                continue;
            }
            if (ch == ']' && inClass) {
                inClass = false;
                p++;
                continue;
            }
            if (ch == '/' && !inClass) {
                p++;
                while (p < len && isIdentChar(src.charAt(p))) p++;
                return p;
            }
            p++;
        }
        return -1;
    }

    private static int prevNonSpace(CharSequence s, int pos) {
        while (pos >= 0 && isJsSpace(s.charAt(pos))) pos--;
        return pos;
    }

    private static int nextNonSpace(CharSequence s, int pos) {
        int len = s.length();
        while (pos < len && isJsSpace(s.charAt(pos))) pos++;
        return pos;
    }

    private static boolean matchesWordAt(String clean, int pos, String word) {
        if (pos < 0 || pos >= clean.length()) return false;
        if (pos > 0 && isIdentChar(clean.charAt(pos - 1))) return false;
        IdentToken tok = readJsIdentifier(clean, pos);
        return tok != null && word.equals(tok.name);
    }

    private static boolean isIdentStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_' || c == '$';
    }

    private static boolean isIdentChar(char c) {
        return isIdentStart(c) || (c >= '0' && c <= '9');
    }

    private static boolean isLineTerminator(char c) {
        return c == '\r' || c == '\n' || c == '\u2028' || c == '\u2029';
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t' || c == '\f' || c == '\u000b' || c == '\u00a0' || c == '\ufeff';
    }

    private static boolean isJsSpace(char c) {
        return isHorizontalSpace(c) || isLineTerminator(c);
    }

    private static boolean isCompoundAssign(String s, int op) {
        if (op + 1 >= s.length()) return false;
        char c0 = s.charAt(op);
        char c1 = s.charAt(op + 1);
        if (c1 == '=' && (c0 == '+' || c0 == '-' || c0 == '*' || c0 == '/'
                || c0 == '%' || c0 == '&' || c0 == '^' || c0 == '|')) {
            return true;
        }
        if (op + 2 < s.length() && s.charAt(op + 2) == '=') {
            if ((c0 == '*' && c1 == '*') || (c0 == '<' && c1 == '<')
                    || (c0 == '>' && c1 == '>') || (c0 == '&' && c1 == '&')
                    || (c0 == '|' && c1 == '|') || (c0 == '?' && c1 == '?')) {
                return true;
            }
        }
        return op + 3 < s.length() && c0 == '>' && c1 == '>'
                && s.charAt(op + 2) == '>' && s.charAt(op + 3) == '=';
    }

    private static boolean matchesHtmlScriptEnd(String clean, int pos) {
        if (!clean.regionMatches(true, pos, "</script", 0, 8)) return false;
        int end = pos + 8;
        return end == clean.length() || clean.charAt(end) == '>' || isJsSpace(clean.charAt(end));
    }

    private static long ipv4(String value) {
        if (value == null || !value.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}")) {
            throw invalid("学校返回的 IP 地址格式异常，请重新连接校园 Wi-Fi");
        }
        long address = 0;
        for (String octet : value.split("\\.")) {
            int n = Integer.parseInt(octet);
            if (n > 255) throw invalid("学校返回的 IP 地址格式异常，请重新连接校园 Wi-Fi");
            address = (address << 8) | n;
        }
        return address;
    }

    private static void bounded(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_INPUT) {
            throw invalid("学校页面响应异常，请稍后重试");
        }
    }

    private static ProtocolException invalid(String message) {
        return new ProtocolException(message);
    }

    /** Small strict parser: duplicate keys, nested fake result fields and trailing JS fail closed. */
    private static final class Json {
        private final String text;
        private int index;
        Json(String text) { this.text = text; }
        Object parse() {
            Object result = value(0); space();
            if (index != text.length()) throw invalid("invalid JSON");
            return result;
        }
        Object value(int depth) {
            if (depth > 20) throw invalid("invalid JSON");
            space(); if (index >= text.length()) throw invalid("invalid JSON");
            char c = text.charAt(index);
            if (c == '{') {
                index++; space(); Map<String, Object> map = new LinkedHashMap<>();
                if (take('}')) return map;
                do {
                    space(); String key = string(); space(); require(':');
                    if (map.containsKey(key)) throw invalid("invalid JSON");
                    map.put(key, value(depth + 1)); space();
                    if (take('}')) return map;
                    require(',');
                } while (true);
            }
            if (c == '[') {
                index++; space(); List<Object> list = new ArrayList<>();
                if (take(']')) return list;
                do {
                    list.add(value(depth + 1)); space();
                    if (take(']')) return list;
                    require(',');
                } while (true);
            }
            if (c == '"') return string();
            if (text.startsWith("true", index)) { index += 4; return Boolean.TRUE; }
            if (text.startsWith("false", index)) { index += 5; return Boolean.FALSE; }
            if (text.startsWith("null", index)) { index += 4; return null; }
            int start = index;
            take('-');
            if (!take('0')) {
                if (index >= text.length() || text.charAt(index) < '1' || text.charAt(index) > '9') throw invalid("invalid JSON");
                while (index < text.length() && digit(text.charAt(index))) index++;
            }
            boolean integer = true;
            if (take('.')) {
                integer = false; int before = index;
                while (index < text.length() && digit(text.charAt(index))) index++;
                if (index == before) throw invalid("invalid JSON");
            }
            if (take('e') || take('E')) {
                integer = false; if (!take('+')) take('-'); int before = index;
                while (index < text.length() && digit(text.charAt(index))) index++;
                if (index == before) throw invalid("invalid JSON");
            }
            String number = text.substring(start, index);
            try {
                if (integer) return Long.valueOf(number);
                return Double.valueOf(number);
            } catch (NumberFormatException e) { throw invalid("invalid JSON"); }
        }
        String string() {
            require('"'); StringBuilder result = new StringBuilder();
            while (index < text.length()) {
                char c = text.charAt(index++);
                if (c == '"') return result.toString();
                if (c < 0x20) throw invalid("invalid JSON");
                if (c == '\\') {
                    if (index >= text.length()) throw invalid("invalid JSON");
                    c = text.charAt(index++);
                    switch (c) {
                        case '"': case '\\': case '/': break;
                        case 'b': c = '\b'; break;
                        case 'f': c = '\f'; break;
                        case 'n': c = '\n'; break;
                        case 'r': c = '\r'; break;
                        case 't': c = '\t'; break;
                        case 'u':
                            if (index + 4 > text.length()) throw invalid("invalid JSON");
                            try { c = (char) Integer.parseInt(text.substring(index, index + 4), 16); }
                            catch (NumberFormatException e) { throw invalid("invalid JSON"); }
                            index += 4; break;
                        default: throw invalid("invalid JSON");
                    }
                }
                result.append(c);
            }
            throw invalid("invalid JSON");
        }
        boolean take(char c) { if (index < text.length() && text.charAt(index) == c) { index++; return true; } return false; }
        void require(char c) { if (!take(c)) throw invalid("invalid JSON"); }
        void space() { while (index < text.length() && " \t\r\n".indexOf(text.charAt(index)) >= 0) index++; }
        static boolean digit(char c) { return c >= '0' && c <= '9'; }
    }
}
