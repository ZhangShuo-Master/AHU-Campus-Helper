import com.ahu.portalhelper.PortalProtocol;
import java.net.URI;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Map;

/** Run with javac/java; all fixtures are synthetic and no request is sent. */
public final class PortalProtocolTest {
    private static int assertions;
    private static final String SCRIPT = "var jsVersion='3.3.2';\nvar accountPrefix=0;\nvar accountSuffix=\"\";\nvar customPerceive=0;\nvar eportalv6=0;\nvar machineno='';\nvar page={name:'20180816'};";
    private static final String CONFIG = "var pageSetting=2;\n"
            + "ipPageAry[0]=\"default|0.0.0.0|255.255.255.255|||1|1|\";\n"
            + "ipPageAry[1]=\"portal|10.40.0.1;172.28.0.1|10.40.255.254;172.28.255.254|||1|1|admin\";\n"
            + "ipPageAry[2]=\"xml|10.32.0.1|10.32.1.254|||1|8|admin\";\n"
            + "ipPageAry[3]=\"disabled|10.22.0.1|10.22.255.254|||0|1|admin\";\n";

    public static void main(String[] args) throws Exception {
        PortalProtocol.Session first = session("10.40.12.34");
        equal("10.40.12.34", first.ip, "read current Wi-Fi IP");
        equal(1, first.loginMethod, "select portal method");
        equal(1, first.pageIndex, "select config row");
        equal("", first.accountPrefix, "no invented mobile prefix");
        equal("", first.accountSuffix, "no invented ISP suffix");
        equal(8, session("10.32.0.9").loginMethod, "select XML method from actual row");
        equal(1, session("172.28.42.55").pageIndex, "parallel subnet ranges");
        PortalProtocol.Session next = session("10.40.66.77");
        String password = " s+&=%?#中文\\\"\n ";
        String account = "student+tag@example.test";
        String url = PortalProtocol.loginUrl(next, account, password, 801);
        URI parsed = new URI(url);
        equal("172.16.253.3", parsed.getHost(), "fixed credential destination");
        equal(801, parsed.getPort(), "configured port");
        equal("/eportal/", parsed.getPath(), "observed endpoint");
        Map<String, String> query = query(parsed.getRawQuery());
        equal("Portal", query.get("c"), "observed controller");
        equal("login", query.get("a"), "observed action");
        equal("dr1003", query.get("callback"), "expected JSONP callback");
        equal("10.40.66.77", query.get("wlan_user_ip"), "never reuse previous IP");
        equal(account, query.get("user_account"), "account encoded once");
        equal(password, query.get("user_password"), "special password roundtrip unchanged");
        equal("000000000000", query.get("wlan_user_mac"), "school-supplied MAC");
        check(!url.contains(password), "raw password must not appear");
        equal("http://172.16.253.3:801/eportal/extern/20180816/config.js",
                PortalProtocol.configUrl(SCRIPT, 801), "scheme path");
        equal("http://172.16.253.3:802/eportal/extern/20261026/config.js",
                PortalProtocol.configUrl(SCRIPT.replace("20180816", "20261026"), 802), "new numeric scheme path");
        reject(() -> PortalProtocol.configUrl("var page={name:'../../evil'}", 801), "reject scheme path traversal");
        reject(() -> PortalProtocol.configUrl(0), "reject zero port");
        reject(() -> PortalProtocol.configUrl(65536), "reject excessive port");
        reject(() -> PortalProtocol.loginUrl(first, "u", "", 801), "reject empty password");
        reject(() -> session("10.22.9.108"), "unmatched/disabled subnet must not submit");
        reject(() -> session("256.40.2.3"), "reject invalid IP");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, CONFIG.replace("pageSetting=2", "pageSetting=3")), "reject changed selection algorithm");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, CONFIG.replace("|||1|1|admin", "|||1|3|admin")), "reject unsupported method");
        reject(() -> PortalProtocol.parseSession("<html>not a portal</html>", SCRIPT, CONFIG), "require expected homepage");
        PortalProtocol.Session maliciousHost = PortalProtocol.parseSession(home("10.40.1.2") + "\nauthloginIP='attacker.example';", SCRIPT, CONFIG);
        equal("172.16.253.3", new URI(PortalProtocol.loginUrl(maliciousHost, "u", "p", 801)).getHost(), "ignore server-provided destination");
        check(PortalProtocol.parseHomepageAlreadyOnline("<html>\n<!--Dr.COMWebLoginID_3.htm-->\n</html>"), "explicit online marker");
        check(!PortalProtocol.parseHomepageAlreadyOnline("<script>var text='<!--Dr.COMWebLoginID_3.htm-->'</script>"), "quoted online marker is not status");
        check(!PortalProtocol.parseHomepageAlreadyOnline("登录成功"), "text alone is not online state");
        PortalProtocol.Session online = PortalProtocol.parseSession("<!--Dr.COMWebLoginID_3.htm-->", null, null);
        check(online.alreadyOnline, "online page needs no IP or config");
        reject(() -> PortalProtocol.loginUrl(online, "u", "p", 801), "already online never resubmits");

        check(PortalProtocol.parseLoginResponse("dr1003({\"result\":1});").success, "valid JSONP success");
        check(PortalProtocol.parseLoginResponse("\uFEFF {\"result\":\"ok\"}").success, "plain JSON success");
        check(PortalProtocol.parseLoginResponse("{\"result\":\"1\"}").success, "string result one");
        check(!PortalProtocol.parseLoginResponse("dr1003({\"result\":0,\"msg\":\"认证成功\"})").success, "message cannot override failure");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"nested\":{\"result\":1}}").success, "nested result cannot override failure");
        check(!PortalProtocol.parseLoginResponse("{\"nested\":{\"result\":1}}").success, "missing top-level result");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"result\":1}").success, "duplicate result rejected");
        check(!PortalProtocol.parseLoginResponse("dr9999({\"result\":1})").success, "unexpected callback rejected");
        check(!PortalProtocol.parseLoginResponse("dr1003({\"result\":1});alert(1)").success, "trailing script rejected");
        check(!PortalProtocol.parseLoginResponse("{\"result\":1,}").success, "malformed JSON rejected");
        check(!PortalProtocol.parseLoginResponse("{\"result\":true}").success, "boolean is not numeric one");
        check(!PortalProtocol.parseLoginResponse("{\"result\":10}").success, "numeric prefix not success");
        check(!PortalProtocol.parseLoginResponse("{\"result\":1.5}").success, "fraction not success");
        PortalProtocol.Result terminalOnline = PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":2}");
        check(terminalOnline.success && terminalOnline.alreadyOnline, "school code 2 confirms current terminal online");
        check(terminalOnline.message.contains("不代表已验证"), "online state does not validate saved credentials");
        check(PortalProtocol.parseLoginResponse("dr1003({\"result\":\"0\",\"ret_code\":\"2\"});").alreadyOnline, "school string code 2 in JSONP");
        check(PortalProtocol.parseLoginResponse("{\"result\":\"fail\",\"ret_code\":2}").alreadyOnline, "recognized failure envelope with current terminal online");
        check(!PortalProtocol.parseLoginResponse("{\"result\":1,\"ret_code\":2}").alreadyOnline, "successful login remains a new login");
        for (String body : new String[] {
                "{\"ret_code\":2}", "{\"result\":true,\"ret_code\":2}", "{\"result\":9,\"ret_code\":2}",
                "{\"result\":0,\"nested\":{\"ret_code\":2}}", "{\"result\":0,\"ret_code\":2,\"ret_code\":1}",
                "{\"result\":0,\"ret_code\":2.0}", "{\"result\":0,\"ret_code\":true}",
                "{\"result\":0,\"ret_code\":\"2SECRET\"}", "{\"result\":0,\"ret_code\":\"02\"}",
                "dr9999({\"result\":0,\"ret_code\":2})", "dr1003({\"result\":0,\"ret_code\":2});alert(1)"}) {
            check(!PortalProtocol.parseLoginResponse(body).success, "malformed or ambiguous online code rejected");
        }
        for (int code : new int[] {1, 3, 4, 5, 6, 7, 8, 9, 10, 11}) {
            check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":" + code + "}").success,
                    "other school error codes remain failures");
        }
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":2,\"msg\":\"SECRET\"}")
                .message.contains("SECRET"), "already online result never echoes server text");
        check(!PortalProtocol.parseLoginResponse("<html>result:1</html>").success, "HTML is not JSON");
        check(!PortalProtocol.parseLoginResponse(null).success, "null response fails closed");
        PortalProtocol.Result failure = PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"password=SECRET_ACCOUNT_SECRET\"}");
        check(!failure.message.contains("SECRET"), "server-echoed secrets never displayed or recorded");
        check(!failure.alreadyOnline, "failure cannot imply online");

        equal("http://172.16.253.3/drcom/chkstatus?callback=dr1003",
                PortalProtocol.statusUrl(), "fixed read-only status endpoint");
        PortalProtocol.Status offline = PortalProtocol.parseStatus("dr1003({\"result\":0,\"ss4\":\"02:12:34:56:78:9a\"});");
        check(offline.known && !offline.online, "explicit offline status");
        equal("02123456789a", offline.mac, "valid normalized status MAC");
        PortalProtocol.Session completed = PortalProtocol.applyStatus(first, offline);
        equal("02123456789a", completed.mac, "status completes zero MAC");
        equal(first.ip, completed.ip, "MAC completion preserves current Wi-Fi IP");
        equal(first.loginMethod, completed.loginMethod, "MAC completion preserves login method");
        Map<String, String> completedQuery = query(new URI(PortalProtocol.loginUrl(completed, "u", "p", 801)).getRawQuery());
        equal("02123456789a", completedQuery.get("wlan_user_mac"), "completed MAC is actually submitted");
        PortalProtocol.Session existingMac = PortalProtocol.parseSession(home("10.40.1.2").replace("000000000000", "AABBCCDDEEFF"), SCRIPT, CONFIG);
        equal("AABBCCDDEEFF", PortalProtocol.applyStatus(existingMac, offline).mac, "status never overrides existing MAC");
        PortalProtocol.Session onesMac = PortalProtocol.parseSession(home("10.40.1.2").replace("000000000000", "111111111111"), SCRIPT, CONFIG);
        equal("02123456789a", PortalProtocol.applyStatus(onesMac, offline).mac, "status completes all-one placeholder");
        equal("", PortalProtocol.parseStatus("{\"result\":0,\"ss4\":\"000000000000\"}").mac, "zero MAC is not a usable completion");
        equal("", PortalProtocol.parseStatus("{\"result\":0,\"ss4\":\"111111111111\"}").mac, "one MAC is not a usable completion");
        equal("", PortalProtocol.parseStatus("{\"result\":0,\"ss4\":\"not-a-mac\"}").mac, "reject malformed status MAC");
        PortalProtocol.Status onlineStatus = PortalProtocol.parseStatus("{\"result\":1,\"uid\":\"SECRET_ACCOUNT\"}");
        check(onlineStatus.known && onlineStatus.online, "explicit online status without account exposure");
        check(PortalProtocol.parseStatus("{\"result\":\"1\"}").online, "string one status");
        check(PortalProtocol.parseStatus("{\"result\":\"0\"}").known, "string zero status");
        check(!PortalProtocol.parseStatus("{\"result\":\"ok\"}").known, "login ok string is not a status result");
        check(!PortalProtocol.parseStatus("{\"nested\":{\"result\":1}}").known, "nested status result rejected");
        check(!PortalProtocol.parseStatus("{\"result\":0,\"result\":1}").known, "duplicate status result rejected");
        check(!PortalProtocol.parseStatus("dr9999({\"result\":1})").known, "unknown status callback rejected");
        check(!PortalProtocol.parseStatus("{\"result\":true}").known, "status boolean is not online");
        check(!PortalProtocol.parseStatus("{\"result\":2,\"ss4\":\"02123456789a\"}").known, "unknown result cannot supply MAC");
        check(!PortalProtocol.parseStatus(null).known, "null status is unknown");
        equal(first.mac, PortalProtocol.applyStatus(first, PortalProtocol.parseStatus("broken")).mac, "unknown status does not alter session");
        try {
            PortalProtocol.parseSession("not a portal", SCRIPT, CONFIG);
            throw new AssertionError("typed exception expected");
        } catch (PortalProtocol.ProtocolException expected) {
            check(!expected.getMessage().contains("not a portal"), "typed exception includes only local message");
        }
        PortalProtocol.Result codeFailure = PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":123,\"msg\":\"SECRET_ACCOUNT\"}");
        check(!codeFailure.success && codeFailure.message.endsWith("（学校错误码：123）"), "safe integer error code shown without message echo");
        check(!codeFailure.message.contains("SECRET"), "error-code rendering never copies server text");
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":\"-999999\"}").message.contains("-999999"), "bounded negative string code accepted");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":1000000}").message.contains("1000000"), "large error code rejected");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":-1000000}").message.contains("1000000"), "large negative code rejected");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":1.5}").message.contains("错误码"), "fraction code rejected");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":true}").message.contains("错误码"), "boolean code rejected");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":\"123SECRET\"}").message.contains("SECRET"), "non-numeric code never leaked");
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"密码错误\"}").message.contains("账号或密码有误"), "exact password failure classification");
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"rad_user_msg\":\"User not found\"}").message.contains("账号不存在"), "exact account failure classification");
        PortalProtocol.Result onlineFailure = PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"already online\",\"ret_code\":1}");
        check(!onlineFailure.success && !onlineFailure.alreadyOnline, "online words never override explicit failure");
        check(onlineFailure.message.contains("学校提示账号已在线"), "online failure classified as status to check");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"SECRET 密码错误\"}").message.contains("SECRET"), "partial allowlist text cannot echo secret");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"nested\":{\"ret_code\":123,\"msg\":\"密码错误\"}}").message.contains("错误码"), "nested diagnostic fields ignored");
        System.out.println("PortalProtocol: " + assertions + " assertions passed; no network requests performed.");
    }

    private static String home(String ip) {
        return "<html>\n<!--Dr.COMWebLoginID_0.htm-->\n<script>v46ip='" + ip + "   ';ss4='000000000000';</script></html>";
    }
    private static PortalProtocol.Session session(String ip) { return PortalProtocol.parseSession(home(ip), SCRIPT, CONFIG); }
    private static Map<String, String> query(String query) throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            fields.put(URLDecoder.decode(parts[0], "UTF-8"), URLDecoder.decode(parts[1], "UTF-8"));
        }
        return fields;
    }
    private static void check(boolean condition, String label) { assertions++; if (!condition) throw new AssertionError(label); }
    private static void equal(Object wanted, Object actual, String label) { check(wanted.equals(actual), label + ": expected " + wanted + ", actual " + actual); }
    private static void reject(Runnable action, String label) {
        assertions++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(label);
    }
}
