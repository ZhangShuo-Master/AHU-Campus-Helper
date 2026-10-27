package com.ahu.portalhelper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure, offline-testable adapter for the school's observed Dr.COM portal.
 * Never executes JavaScript and never follows a server-supplied destination.
 */
public final class PortalProtocol {
    public static final String HOST = "172.16.253.3";
    public static final String HOME_URL = "http://" + HOST + "/";
    public static final String SCRIPT_URL = HOME_URL + "a41.js";
    private static final int MAX_INPUT = 512 * 1024;
    private static final String CALLBACK = "dr1003";

    private PortalProtocol() { }

    /** Messages are fixed local text; callers may display these without server-data leakage. */
    public static final class ProtocolException extends IllegalArgumentException {
        private ProtocolException(String message) { super(message); }
    }

    public static final class Session {
        public final String ip, mac, ipv6, jsVersion, accountPrefix, accountSuffix;
        public final int loginMethod, pageIndex;
        public final boolean alreadyOnline;

        private Session(String ip, String mac, String ipv6, String version, String prefix,
                        String suffix, int method, int index, boolean online) {
            this.ip = ip; this.mac = mac; this.ipv6 = ipv6; this.jsVersion = version;
            this.accountPrefix = prefix; this.accountSuffix = suffix;
            this.loginMethod = method; this.pageIndex = index; this.alreadyOnline = online;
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
        return new Session(session.ip, status.mac, session.ipv6, session.jsVersion,
                session.accountPrefix, session.accountSuffix, session.loginMethod, session.pageIndex,
                session.alreadyOnline);
    }

    private static boolean placeholderMac(String mac) {
        return mac.isEmpty() || "000000000000".equals(mac) || "111111111111".equals(mac);
    }

    public static String configUrl(int apiPort) {
        return origin(apiPort) + "/eportal/extern/20180816/config.js";
    }

    public static String configUrl(String portalScript, int apiPort) {
        bounded(portalScript);
        Matcher scheme = Pattern.compile("\\bname\\s*:\\s*['\"]([0-9]{1,20})['\"]").matcher(portalScript);
        if (!scheme.find()) throw invalid("无法识别学校页面方案，请使用网页登录并反馈");
        return origin(apiPort) + "/eportal/extern/" + scheme.group(1) + "/config.js";
    }

    public static boolean parseHomepageAlreadyOnline(String html) {
        if (html == null || html.length() > MAX_INPUT) return false;
        return Pattern.compile("(?m)^\\s*<!--\\s*Dr\\.COMWebLoginID_3\\.htm\\s*-->\\s*$").matcher(html).find();
    }

    public static Session parseSession(String homeHtml, String portalScript, String configScript) {
        bounded(homeHtml);
        if (parseHomepageAlreadyOnline(homeHtml)) {
            return new Session("", "", "", "", "", "", 0, 0, true);
        }
        if (!Pattern.compile("(?m)^\\s*<!--\\s*Dr\\.COMWebLoginID_0\\.htm\\s*-->\\s*$").matcher(homeHtml).find())
            throw invalid("当前页面不是预期的校园网认证页，请确认连接 ahu.portal");
        bounded(portalScript); bounded(configScript);
        String ip = firstNonempty(stringValue(homeHtml, "v46ip"), stringValue(homeHtml, "ss5"),
                stringValue(homeHtml, "v4ip"));
        if (ip.isEmpty()) {
            String hex = stringValue(homeHtml, "ss3");
            if (hex.matches("[0-9a-fA-F]{8}")) {
                ip = Integer.parseInt(hex.substring(0, 2), 16) + "." +
                        Integer.parseInt(hex.substring(2, 4), 16) + "." +
                        Integer.parseInt(hex.substring(4, 6), 16) + "." +
                        Integer.parseInt(hex.substring(6, 8), 16);
            }
        }
        long clientIp = ipv4(ip);
        if (clientIp <= 0 || clientIp == 0xffffffffL) throw invalid("学校页面未返回有效的手机 IP，请重新连接校园 Wi-Fi");
        if (integerValue(configScript, "pageSetting", -1) != 2)
            throw invalid("学校认证配置已变化，请使用网页登录并反馈");
        TreeMap<Integer, String[]> entries = new TreeMap<>();
        Matcher rows = Pattern.compile("\\bipPageAry\\s*\\[\\s*([0-9]{1,4})\\s*]\\s*=\\s*(['\"])([^'\"\\r\\n]*)\\2").matcher(configScript);
        while (rows.find()) {
            int index = Integer.parseInt(rows.group(1));
            if (index > 0 && !rows.group(3).isEmpty()) entries.put(index, rows.group(3).split("\\|", -1));
        }
        int matchIndex = -1;
        String[] match = null;
        for (Map.Entry<Integer, String[]> entry : entries.entrySet()) {
            String[] row = entry.getValue();
            if (row.length != 8 || !"1".equals(row[5])) continue;
            String[] starts = row[1].split(";", -1), ends = row[2].split(";", -1);
            if (starts.length != ends.length) throw invalid("学校 IP 配置无法识别，请使用网页登录并反馈");
            for (int i = 0; i < starts.length; i++) {
                if (clientIp >= ipv4(starts[i]) && clientIp <= ipv4(ends[i])) {
                    matchIndex = entry.getKey(); match = row; break;
                }
            }
            if (match != null) break;
        }
        // The default template actually says the IP is lost, so do not send credentials to it.
        if (match == null) throw invalid("手机 IP 未匹配学校认证配置，请确认连接 ahu.portal 后重试");
        int method;
        try { method = Integer.parseInt(match[6]); }
        catch (NumberFormatException e) { throw invalid("学校认证方式无法识别，请使用网页登录并反馈"); }
        if (method != 1 && method != 8) throw invalid("当前网段的认证方式暂不支持，请使用学校网页登录");
        String version = stringValue(portalScript, "jsVersion");
        if (!version.matches("[0-9.]{1,20}")) throw invalid("学校页面版本无法识别，请使用网页登录并反馈");
        int prefixMode = integerValue(portalScript, "accountPrefix", -1);
        if (prefixMode != 0 && prefixMode != 1) throw invalid("学校账号规则无法识别，请使用网页登录并反馈");
        String prefix = prefixMode == 1 ? (integerValue(portalScript, "customPerceive", 0) == 1 ? ",b," : ",1,") : "";
        String suffix = stringValue(portalScript, "accountSuffix");
        String machine = stringValue(portalScript, "machineno");
        String virtualMachine = match[3].isEmpty() ? machine : match[3];
        if (!virtualMachine.equals(machine) && virtualMachine.length() > 4)
            suffix = "@" + virtualMachine.substring(virtualMachine.length() - 4);
        if (virtualMachine.contains("@")) suffix = virtualMachine;
        if (suffix.length() > 64 || !suffix.matches("[A-Za-z0-9@._-]*"))
            throw invalid("学校账号后缀无法识别，请使用网页登录并反馈");
        String mac = stringValue(homeHtml, "ss4").replace(":", "").replace("-", "");
        if (mac.isEmpty()) mac = "000000000000";
        if (!mac.matches("[0-9a-fA-F]{12}")) throw invalid("学校终端信息无法识别，请重新连接校园 Wi-Fi");
        // Current school scheme has IPv6 linkage disabled; copy the browser's empty IPv6.
        if (integerValue(portalScript, "eportalv6", 0) != 0)
            throw invalid("学校已启用新的 IPv6 认证流程，请使用网页登录并反馈");
        return new Session(ip, mac, "", version, prefix, suffix, method, matchIndex, false);
    }

    /** Contains credentials: never log, persist, show, or follow redirects from this URL. */
    public static String loginUrl(Session session, String username, String password, int apiPort) {
        if (session == null || session.alreadyOnline) throw invalid("当前无需提交认证请求");
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty())
            throw invalid("请先填写账号和密码");
        if (username.length() > 256 || password.length() > 1024)
            throw invalid("账号或密码过长，请检查输入");
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("callback", CALLBACK);
        fields.put("login_method", Integer.toString(session.loginMethod));
        fields.put("user_account", session.accountPrefix + username + session.accountSuffix);
        fields.put("user_password", password);
        fields.put("wlan_user_ip", session.ip);
        fields.put("wlan_user_ipv6", session.ipv6);
        fields.put("wlan_user_mac", session.mac);
        fields.put("wlan_ac_ip", "");
        fields.put("wlan_ac_name", "");
        fields.put("jsVersion", session.jsVersion);
        fields.put("v", Long.toString(System.nanoTime() & 0x7fffffffL));
        StringBuilder url = new StringBuilder(origin(apiPort)).append("/eportal/?c=Portal&a=login");
        for (Map.Entry<String, String> field : fields.entrySet()) {
            url.append('&').append(encode(field.getKey())).append('=').append(encode(field.getValue()));
        }
        return url.toString();
    }

    public static Result alreadyOnline() {
        return new Result(true, true, "学校确认当前设备已在线，无需重复认证。此状态不代表已验证本次保存的账号密码。");
    }

    public static Result parseLoginResponse(String body) {
        try {
            Map<?, ?> response = responseObject(body);
            Object result = response.get("result");
            if (Long.valueOf(1).equals(result) || "1".equals(result) || "ok".equals(result))
                return new Result(true, false, "学校服务器已确认认证成功");
            if (Long.valueOf(0).equals(result) || "0".equals(result) || "fail".equals(result)) {
                // School a42.js portal_login_err: ret_code 2 = current terminal IP online.
                // This is not proof that these credentials were checked or a new login occurred.
                Object code = response.get("ret_code");
                if (Long.valueOf(2).equals(code) || "2".equals(code)) return alreadyOnline();
                return new Result(false, false, failureMessage(response));
            }
            return unknown();
        } catch (IllegalArgumentException ignored) { return unknown(); }
    }

    private static String failureMessage(Map<?, ?> response) {
        String message = "学校未接受本次认证，请确认校园网络及账户状态";
        for (String field : new String[] {"rad_user_msg", "msg"}) {
            Object value = response.get(field);
            if (!(value instanceof String)) continue;
            String classification = ((String) value).trim().toLowerCase(Locale.ROOT);
            // Exact allowlist only. Do not copy any untrusted text to UI or local history.
            switch (classification) {
                case "已在线": case "已登录": case "您已经登录": case "您已在线": case "您已登录":
                case "already online": case "already logged in":
                    message = "学校提示账号已在线，请确认当前设备的网络状态";
                    break;
                case "密码错误": case "用户密码错误": case "账号或密码错误": case "用户名或密码错误":
                case "password error": case "invalid password": case "incorrect password":
                    message = "学校提示账号或密码有误，请核对本机保存的账密";
                    break;
                case "账号不存在": case "用户不存在": case "用户名不存在":
                case "account does not exist": case "user not found": case "unknown user":
                    message = "学校提示账号不存在，请核对账号及所属网络";
                    break;
                default:
                    continue;
            }
            break;
        }
        Long code = safeErrorCode(response.get("ret_code"));
        return code == null ? message : message + "（学校错误码：" + code + "）";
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

    private static String encode(String value) {
        try { return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    private static String firstNonempty(String... values) {
        for (String value : values) if (!value.isEmpty()) return value;
        return "";
    }

    private static String stringValue(String source, String name) {
        Matcher m = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(name) + "\\s*=\\s*(['\"])([^'\"\\r\\n]*)\\1").matcher(source);
        return m.find() ? m.group(2).trim() : "";
    }

    private static int integerValue(String source, String name, int fallback) {
        Matcher m = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(name) + "\\s*=\\s*([0-9]{1,6})\\s*[;,]").matcher(source);
        return m.find() ? Integer.parseInt(m.group(1)) : fallback;
    }

    private static long ipv4(String value) {
        if (value == null || !value.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}"))
            throw invalid("学校返回的 IP 地址格式异常，请重新连接校园 Wi-Fi");
        long address = 0;
        for (String octet : value.split("\\.")) {
            int n = Integer.parseInt(octet);
            if (n > 255) throw invalid("学校返回的 IP 地址格式异常，请重新连接校园 Wi-Fi");
            address = (address << 8) | n;
        }
        return address;
    }

    private static void bounded(String input) {
        if (input == null || input.length() == 0 || input.length() > MAX_INPUT)
            throw invalid("学校页面响应异常，请稍后重试");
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
