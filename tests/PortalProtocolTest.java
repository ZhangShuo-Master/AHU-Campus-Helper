import com.ahu.portalhelper.PortalProtocol;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** Run with javac/java; all fixtures are synthetic and no request is sent. */
public final class PortalProtocolTest {
    private static int assertions;
    private static final String SCRIPT = "var enableHttps=0;\n"
            + "var epHTTPPort=803;\n"
            + "var page_data_encrypt='1';\n"
            + "var encryption_type='1';\n"
            + "var secret_key='drcom';\n"
            + "var port_mode='0';\n"
            + "var apg_switch='0';\n";
    private static final String VERSION_SCRIPT = "var jsVersion='4.5.2';\n";
    private static final String CONFIG_JSON = "dr1003({\"code\":1,\"msg\":\"ok\",\"data\":{"
            + "\"program_index\":\"Prog001\",\"page_index\":\"Page001\","
            + "\"login_method\":1,\"captcha_enable\":0,\"ipv6_state\":\"0\","
            + "\"en_md5\":0,\"password_cut\":0,\"enable_r3\":0,\"check_online_method\":\"0\","
            + "\"account_prefix\":\"0\",\"account_suffix\":\"\",\"no_filter_accandpwd\":\"1\",\"rcn\":\"\"}});";

    public static void main(String[] args) throws Exception {
        equal(803, PortalProtocol.resolveApiPort(SCRIPT, 801), "legacy 801 adapts to epHTTPPort 803");
        equal(803, PortalProtocol.resolveApiPort(SCRIPT, 803), "default 803 resolves to epHTTPPort 803");
        equal(8080, PortalProtocol.resolveApiPort(SCRIPT, 8080), "custom port preserved");
        equal(801, PortalProtocol.resolveApiPort("var page_data_encrypt='0';", 801), "fallback port when epHTTPPort absent");
        reject(() -> PortalProtocol.resolveApiPort(SCRIPT, 0), "reject zero port");
        reject(() -> PortalProtocol.resolveApiPort(SCRIPT, 65536), "reject excessive port");

        check(PortalProtocol.needsVersionScript(SCRIPT), "split a41.js needs version script");
        check(!PortalProtocol.needsVersionScript(SCRIPT + VERSION_SCRIPT), "inline jsVersion skips version script");
        check(PortalProtocol.needsVersionScript("if (typeof(jsVersion)=='undefined') { x='4.X'; }"),
                "typeof(jsVersion) does not count as definition");

        String loadUrl = PortalProtocol.loadConfigUrl(home("10.40.12.34"), SCRIPT, 803);
        URI loadUri = new URI(loadUrl);
        equal("172.16.253.3", loadUri.getHost(), "loadConfig fixed host");
        equal(803, loadUri.getPort(), "loadConfig port");
        equal("/eportal/portal/page/loadConfig", loadUri.getPath(), "loadConfig path");
        Map<String, String> loadQuery = query(loadUri.getRawQuery());
        equal("dr1003", loadQuery.get("callback"), "loadConfig callback");
        equal("10.40.12.34", new String(Base64.getDecoder().decode(loadQuery.get("wlan_user_ip")),
                StandardCharsets.UTF_8), "loadConfig IP encoded as UTF-8 base64");
        equal("0", loadQuery.get("wlan_vlan_id"), "loadConfig vlan from homepage");
        long loadV = Long.parseLong(loadQuery.get("v"));
        check(loadV >= 500L && loadV <= 10499L, "loadConfig cache-buster v in 500..10499");

        PortalProtocol.Session first = session("10.40.12.34");
        equal("10.40.12.34", first.ip, "read current Wi-Fi IP");
        equal("0", first.vlan, "read homepage vlanid");
        equal("4.5.2", first.jsVersion, "read version from companion script");
        equal("Prog001", first.programIndex, "read program_index");
        equal("Page001", first.pageIndex, "read page_index");
        equal(1, first.loginMethod, "select portal method");
        equal("", first.accountPrefix, "no invented prefix when account_prefix=0");
        equal("", first.accountSuffix, "no invented suffix when empty");
        check(first.base64Credentials && first.encryptData, "base64 and XOR encryption active");

        PortalProtocol.Session hexIpSession = PortalProtocol.parseSession(
                "<html>\n<!--Dr.COMWebLoginID_0.htm-->\n<script>ss3='0a280c22';ss4='000000000000';</script></html>",
                SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
        equal("10.40.12.34", hexIpSession.ip, "ss3 hex fallback IP");
        equal("1", hexIpSession.vlan, "default vlan when omitted");

        PortalProtocol.Session noSemiVlan = PortalProtocol.parseSession(
                "<html>\n<!--Dr.COMWebLoginID_0.htm-->\n<script>v46ip='10.40.12.35'\nvlanid=0\nss4='000000000000'</script></html>",
                SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
        equal("0", noSemiVlan.vlan, "semicolonless newline-terminated vlanid parsed");

        PortalProtocol.Session method8 = PortalProtocol.parseSession(home("10.32.0.9"), SCRIPT, VERSION_SCRIPT,
                CONFIG_JSON.replace("\"login_method\":1", "\"login_method\":8")
                        .replace("\"account_prefix\":\"0\"", "\"account_prefix\":\"1\"")
                        .replace("\"account_suffix\":\"\"", "\"account_suffix\":\"@campus\"")
                        .replace("\"rcn\":\"\"", "\"rcn\":\"abc_1\""));
        equal(8, method8.loginMethod, "select XML method from loadConfig");
        equal(",1,", method8.accountPrefix, "mobile prefix when account_prefix=1");
        equal("@campus", method8.accountSuffix, "suffix from loadConfig");
        equal("abc_1", method8.rcn, "rcn from loadConfig");

        String password = " s+&=%?#中文\\\"\n ";
        String account = "student+tag@example.test";
        String url = PortalProtocol.loginUrl(first, account, password, 803);
        check(url.startsWith("http://172.16.253.3:803/eportal/portal/login?callback="),
                "loginUrl starts query with ?callback=");
        URI parsed = new URI(url);
        equal("172.16.253.3", parsed.getHost(), "fixed credential destination");
        equal(803, parsed.getPort(), "configured port");
        equal("/eportal/portal/login", parsed.getPath(), "observed new portal login endpoint");
        Map<String, String> query = query(parsed.getRawQuery());
        equal("1", query.get("encrypt"), "XOR transport encryption marker");
        equal("zh", query.get("lang"), "trailing plain lang");
        int drcomKey = xorKey("drcom");
        equal("dr1003", xorDecode(query.get("callback"), drcomKey), "encrypted callback roundtrip");
        equal("1", xorDecode(query.get("is_base64encode"), drcomKey), "encrypted base64 flag");
        equal("10.40.12.34", xorDecode(query.get("wlan_user_ip"), drcomKey), "never reuse previous IP");
        equal("000000000000", xorDecode(query.get("wlan_user_mac"), drcomKey), "school-supplied MAC");
        equal("4.5.2", xorDecode(query.get("jsVersion"), drcomKey), "jsVersion transmitted");
        equal("Prog001", xorDecode(query.get("program_index"), drcomKey), "program_index transmitted");
        equal("Page001", xorDecode(query.get("page_index"), drcomKey), "page_index transmitted");
        equal("portal_login", xorDecode(query.get("operate"), drcomKey), "operate transmitted");
        equal("1", xorDecode(query.get("business_type"), drcomKey), "business_type defaults to 1");
        long loginV = Long.parseLong(query.get("v"));
        check(loginV >= 500L && loginV <= 10499L, "login cache-buster v in 500..10499");
        equal("", query.get("wlan_ac_ip"), "empty string stays empty under XOR");
        equal(account, b64Decode(xorDecode(query.get("user_account"), drcomKey)), "account XOR+Base64 roundtrip");
        equal(password, b64Decode(xorDecode(query.get("user_password"), drcomKey)), "special password XOR+Base64 roundtrip");
        check(!url.contains(password) && !url.contains(account), "raw credentials must not appear");

        PortalProtocol.Session ipKeySession = PortalProtocol.parseSession(home("10.40.66.77"),
                SCRIPT.replace("encryption_type='1'", "encryption_type='0'"),
                VERSION_SCRIPT, CONFIG_JSON.replace("\"no_filter_accandpwd\":\"1\"", "\"no_filter_accandpwd\":\"0\""));
        String ipKeyUrl = PortalProtocol.loginUrl(ipKeySession, account, password, 803);
        Map<String, String> ipKeyQuery = query(new URI(ipKeyUrl).getRawQuery());
        int ipXorKey = xorKey("10.40.66.77");
        equal("0", xorDecode(ipKeyQuery.get("is_base64encode"), ipXorKey), "no_filter=0 disables base64");
        equal(password, xorDecode(ipKeyQuery.get("user_password"), ipXorKey), "IP-key XOR roundtrip without base64");

        PortalProtocol.Session plainSession = PortalProtocol.parseSession(home("10.40.66.88"),
                SCRIPT.replace("page_data_encrypt='1'", "page_data_encrypt='0'") + VERSION_SCRIPT,
                null, CONFIG_JSON.replace("\"no_filter_accandpwd\":\"1\"", "\"no_filter_accandpwd\":\"0\""));
        Map<String, String> plainQuery = query(new URI(PortalProtocol.loginUrl(plainSession, account, password, 803)).getRawQuery());
        check(plainQuery.get("encrypt") == null, "plain transport omits encrypt flag");
        equal(password, plainQuery.get("user_password"), "plain special password roundtrip");

        reject(() -> PortalProtocol.loginUrl(first, "u", "", 803), "reject empty password");
        reject(() -> PortalProtocol.loginUrl(first, "u", "p", 0), "reject zero login port");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT, "{\"code\":0,\"msg\":\"no match\"}"),
                "unmatched code=0 must fail closed");
        reject(() -> session("256.40.2.3"), "reject invalid IP");
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.1.2"), SCRIPT.replace("port_mode='0'", "port_mode='1'"), 803),
                "reject port_mode=1");
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.1.2"), SCRIPT.replace("apg_switch='0'", "apg_switch='1'"), 803),
                "reject apg_switch=1");
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.1.2"), SCRIPT.replace("enableHttps=0", "enableHttps=1"), 803),
                "reject forced HTTPS mode");
        for (String asiBad : new String[] {
                SCRIPT.replace("enableHttps=0;", "enableHttps=1"),
                SCRIPT.replace("port_mode='0';", "port_mode=1"),
                SCRIPT.replace("apg_switch='0';", "apg_switch=1"),
                SCRIPT.replace("enableHttps=0;", "") + "\nvar enableHttps=1 // comment",
                SCRIPT.replace("apg_switch='0';", "") + "\nvar apg_switch=1",
                SCRIPT.replace("port_mode='0';", "port_mode=1+0"),
                SCRIPT.replace("enableHttps=0;", "enableHttps =\n 1;"),
                SCRIPT.replace("enableHttps=0;", "enableHttps = Number('1');"),
                SCRIPT.replace("enableHttps=0;", "enableHttps = 0\nin obj;"),
                SCRIPT.replace("enableHttps=0;", "enableHttps = 1;\nif (false) enableHttps = 0;")
        }) {
            reject(() -> PortalProtocol.loadConfigUrl(home("10.40.1.2"), asiBad, 803),
                    "loadConfigUrl rejects semicolonless/comment/expr disabled flag");
            reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), asiBad, VERSION_SCRIPT, CONFIG_JSON),
                    "parseSession rejects semicolonless/comment/expr disabled flag");
        }
        for (String flag : new String[] {"enableHttps", "port_mode", "apg_switch"}) {
            String base = SCRIPT.replaceFirst("var " + flag + "=[^;]+;", "");
            for (String pattern : new String[] {
                    "var " + flag + " = 0 /* inline */ + 1;",
                    "var " + flag + " = 0 /* multi\nline */ + 1;",
                    "var " + flag + " = 0\n+1;",
                    "var " + flag + " = '0' /* inline */ + '1';",
                    "var " + flag + " = '0'\n+ '1';",
                    "var " + flag + " = 0;\n" + flag + " = 1;",
                    "var " + flag + " = 0; window." + flag + " = 1;",
                    "var " + flag + " = 0; " + flag + " += 1;",
                    "var " + flag + " = 0; " + flag + "++;",
                    "var " + flag + " = 0; ++" + flag + ";",
                    "var " + flag + " = 0; ++window." + flag + ";",
                    "var " + flag + " = 0; --window." + flag + ";",
                    "var " + flag + " = 0; ++globalThis." + flag + ";",
                    "var " + flag + " = 0; window['" + flag + "'] = 1;",
                    "var " + flag + " = 0; window[\"" + flag + "\"] = 1;",
                    "var " + flag + " = 0; window[`" + flag + "`] = 1;",
                    "var " + flag + " = 0; ++window['" + flag + "'];",
                    "var " + flag + " = 0; window['" + flag + "']++;",
                    "var " + flag + " = 0; window['" + flag + "'] += 1;",
                    "var " + flag + " = 0; ++(" + flag + ");",
                    "var " + flag + " = 0; --(" + flag + ");",
                    "var " + flag + " = 0; (" + flag + ")++;",
                    "var " + flag + " = 0; (" + flag + ")--;",
                    "var " + flag + " = 0; ((" + flag + "))++;",
                    "var " + flag + " = 0; (" + flag + ") = 1;",
                    "var " + flag + " = 0; [" + flag + "] = [1];",
                    "var " + flag + " = 0; [, " + flag + "] = [0, 1];",
                    "var " + flag + " = 0; [window." + flag + "] = [1];",
                    "var " + flag + " = 0; [window['" + flag + "']] = [1];",
                    "var " + flag + " = 0; ({" + flag + "} = {" + flag + ": 1});",
                    "var " + flag + " = 0; ({a: " + flag + "} = {a: 1});",
                    "var " + flag + " = 0; ({" + flag + " = 1} = {});",
                    "var " + flag + " = 0; for (" + flag + " of [1]) {}",
                    "var " + flag + " = 0; Object.defineProperty(window, '" + flag + "', {value: 1});",
                    "var " + flag + " = 0; Reflect.set(window, '" + flag + "', 1);",
                    "var " + flag + " = 0; Object.assign(window, {" + flag + ": 1});",
                    "var " + flag + " = 0; Object.assign(window, {'" + flag + "': 1});",
                    "var " + flag + " = 0; Object.assign(window, {\"" + flag + "\": 1});",
                    "var " + flag + " = 0; Object.assign(window, {['" + flag + "']: 1});",
                    "var " + flag + " = 0; Object.assign(window, ({'" + flag + "': 1}));",
                    "var " + flag + " = 0; Object.assign(window, {get '" + flag + "'(){return 1;}});",
                    "var " + flag + " = 0; Object.assign(window, {get " + flag + "(){return 1;}});",
                    "var " + flag + " = 0; Object['assign'](window, {'" + flag + "': 1});",
                    "var " + flag + " = 0; Object.defineProperties(window, {\"" + flag + "\": {value: 1}});",
                    "var " + flag + " = 0; Object['defineProperties'](window, {'" + flag + "': {value: 1}});",
                    "var " + flag + " = 0; Object['defineProperty'](window, '" + flag + "', {value: 1});",
                    "var " + flag + " = 0; Object[\"defineProperty\"](window, '" + flag + "', {value: 1});",
                    "var " + flag + " = 0; Object[`defineProperty`](window, `" + flag + "`, {value: 1});",
                    "var " + flag + " = 0; Reflect['defineProperty'](window, '" + flag + "', {value: 1});",
                    "var " + flag + " = 0; Reflect['set'](window, '" + flag + "', 1);",
                    "var " + flag + " = 0; Reflect[\"set\"](window, '" + flag + "', 1);",
                    "var " + flag + " = 0; Reflect[`set`](window, `" + flag + "`, 1);",
                    "var " + flag + " = 0; globalThis['Reflect']['set'](window, '" + flag + "', 1);",
                    "var " + flag + " = 0; (Object['defineProperty'])(window, '" + flag + "', {value: 1});",
                    "var " + flag + " = 0; Object.defineProperty.call(Object, window, '" + flag + "', {value: 1});",
                    "var " + flag + " = 0; Reflect.set.call(Reflect, window, '" + flag + "', 1);",
                    "var " + flag + " = 0; Object.assign(window, true ? {'" + flag + "': 1} : {});",
                    "var " + flag + " = 0; Object.defineProperties(window, {...{'" + flag + "': {value: 1}}});",
                    "var " + flag + " = 0; Object.defineProperties(window, {...(true ? {'" + flag + "': {value: 1}} : {})});",
                    "var " + flag + " = 0; Object.assign(window, ...[{'" + flag + "': 1}]);",
                    "var " + flag + " = 0; Reflect.set(window, ('" + flag + "' + ''), 1);",
                    "var " + flag + " = 0; Reflect.set.call(Reflect, window, ('" + flag + "' + ''), 1);",
                    "var " + flag + " = 0; Object.defineProperty(window, ('" + flag + "' + ''), {value: 1});",
                    "var " + flag + " = 0; Reflect['set']?.(window, '" + flag + "', 1);",
                    "var " + flag + " = 0; Reflect?.['set']?.(window, '" + flag + "', 1);",
                    "var " + flag + " = 0; Object['assign']?.(window, {'" + flag + "': 1});",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, [window, '" + flag + "', 1]);",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, ([window, '" + flag + "', 1]));",
                    "var " + flag + " = 0; Reflect.set.apply(Reflect, ([window, '" + flag + "', 1]));",
                    "var " + flag + " = 0; Object.assign.apply(Object, ([window, {'" + flag + "': 1}]));",
                    "var " + flag + " = 0; Reflect.apply(Object.defineProperty, Object, ([window, '" + flag + "', {value: 1}]));",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, true ? [window, '" + flag + "', 1] : []);",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, (0, [window, '" + flag + "', 1]));",
                    "var " + flag + " = 0; Object.defineProperties(window, Object.assign({}, {'" + flag + "': {value: 1}}));",
                    "var " + flag + " = 0; Object.assign(window, {...Object.assign({}, {'" + flag + "': 1})});",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, [...[window, '" + flag + "', 1]]);",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, [...[window], '" + flag + "', 1]);",
                    "var " + flag + " = 0; Reflect.set.apply(Reflect, [...[window, '" + flag + "', 1]]);",
                    "var " + flag + " = 0; Object.assign.apply(Object, [...[window, {'" + flag + "': 1}]]);",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, [window, ...[], '" + flag + "', 1]);",
                    "var " + flag + " = 0; Reflect.apply(Reflect.set, Reflect, ([window, '" + flag + "', 1], [window, 'unrelatedLabel', 'safe']));",
                    "var " + flag + " = 0; Object.assign(window, Object.assign({}, {'" + flag + "': 1}).unrelated);",
                    "var " + flag + " = 0; Reflect.set(window, 'unrelatedLabel', '" + flag + "');",
                    "var " + flag + " = 0; Object.assign(localObj, {'" + flag + "': 1});",
                    "var " + flag + " = 0; eval('" + flag + "=1');",
                    "var " + flag + " = 0; new Function('" + flag + "=1')();",
                    "var " + flag + " = 0; window['eval']('" + flag + "=1');",
                    "var " + flag + " = 0; Object.setPrototypeOf(window, {});",
                    "var " + flag + " = 0; new Proxy(window, {});",
                    "var " + flag + " = 0; with (window) { " + flag + " = 1; }"
            }) {
                String badScript = base + "\n" + pattern;
                reject(() -> PortalProtocol.loadConfigUrl(home("10.40.1.2"), badScript, 803),
                        "loadConfigUrl rejects bypassed " + flag + ": " + pattern);
                reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), badScript, VERSION_SCRIPT, CONFIG_JSON),
                        "parseSession rejects bypassed " + flag + ": " + pattern);
            }
        }
        for (String benign : new String[] {
                SCRIPT.replace("enableHttps=0;", "enableHttps = 0 /* comment */;"),
                "/* var enableHttps = 1; */\n" + SCRIPT,
                SCRIPT.replace("enableHttps=0;", "enableHttps = 0 // trailing comment"),
                "var msg = \"enableHttps=1\";\n" + SCRIPT,
                "var msg = \"window['enableHttps']=1\";\n" + SCRIPT,
                SCRIPT + "\nvar obj = { enableHttps: 1, port_mode: '1', apg_switch: '1' };\n",
                SCRIPT + "\nvar arr = ['enableHttps', enableHttps];\nvar x = window['enableHttps'];\n",
                SCRIPT + "\n// Object.assign({}, arr);\n/* @param {Function} func */\n",
                SCRIPT + "\nvar decoy = \"Reflect.set(window, 'enableHttps', 1)\";\nvar decoyTpl = `Object.assign(window, { enableHttps: 1 })`;\n",
                SCRIPT + "\nvar names = ['assign', 'eval', 'Function', 'Proxy', 'enableHttps'];\n",
                SCRIPT + "\nvar o = {}; o[enableHttps] = 1;\n",
                SCRIPT + "\nvar obj2 = { 'enableHttps': 1, \"port_mode\": '1', ['apg_switch']: '1' };\n",
                SCRIPT + "\nfoo['set'](window, 'enableHttps', 1);\n",
                SCRIPT + "\nlocation.assign('http://example.com');\nwindow.location.assign('http://example.com');\nlocation['assign']('http://example.com');\n",
                SCRIPT + "\n({ enableHttps: x } = { enableHttps: 1 });\nvar [x1] = [enableHttps];\nvar [x2 = enableHttps] = [];\n",
                SCRIPT + "\ndata.jsVersion = jsVersion; params.data['jsVersion'] = jsVersion;\n",
                SCRIPT + "\nif (enableHttps === 1) {}\nif (port_mode == '1') {}\n"
        }) {
            check(PortalProtocol.loadConfigUrl(home("10.40.1.2"), benign, 803).contains("/eportal/portal/page/loadConfig"),
                    "benign JS comments/strings/comparisons stay valid in loadConfigUrl");
            check(!PortalProtocol.parseSession(home("10.40.1.2"), benign, VERSION_SCRIPT, CONFIG_JSON).alreadyOnline,
                    "benign JS comments/strings/comparisons stay valid in parseSession");
        }
        String shadowedSecret1 = "var msg = \"secret_key='fake1'\";\n" + SCRIPT;
        PortalProtocol.Session realKey1 = PortalProtocol.parseSession(home("10.40.12.34"), shadowedSecret1, VERSION_SCRIPT, CONFIG_JSON);
        Map<String, String> realKey1Q = query(new URI(PortalProtocol.loginUrl(realKey1, "u", "p", 803)).getRawQuery());
        equal("10.40.12.34", xorDecode(realKey1Q.get("wlan_user_ip"), xorKey("drcom")), "secret_key ignores double-quoted string decoy 1");

        String shadowedSecret2 = "var msg = \"secret_key='fake2'\";\n" + SCRIPT.replace("secret_key='drcom';", "secret_key='otherkey';");
        PortalProtocol.Session realKey2 = PortalProtocol.parseSession(home("10.40.12.34"), shadowedSecret2, VERSION_SCRIPT, CONFIG_JSON);
        Map<String, String> realKey2Q = query(new URI(PortalProtocol.loginUrl(realKey2, "u", "p", 803)).getRawQuery());
        equal("10.40.12.34", xorDecode(realKey2Q.get("wlan_user_ip"), xorKey("otherkey")), "secret_key ignores double-quoted string decoy 2");

        String tplShadowedSecret = "var msg = `secret_key='fake3'`;\n" + SCRIPT;
        PortalProtocol.Session realKey3 = PortalProtocol.parseSession(home("10.40.12.34"), tplShadowedSecret, VERSION_SCRIPT, CONFIG_JSON);
        Map<String, String> realKey3Q = query(new URI(PortalProtocol.loginUrl(realKey3, "u", "p", 803)).getRawQuery());
        equal("10.40.12.34", xorDecode(realKey3Q.get("wlan_user_ip"), xorKey("drcom")), "secret_key ignores template string decoy");

        for (String badSecretScript : new String[] {
                "var msg = \"secret_key='fake'\";\n" + SCRIPT.replace("secret_key='drcom';", ""),
                SCRIPT + "\nsecret_key='evil';",
                SCRIPT.replace("secret_key='drcom';", "secret_key='dr' /* c */ + 'com';"),
                SCRIPT.replace("secret_key='drcom';", "secret_key='dr'\n+ 'com';"),
                SCRIPT + "\nwindow['secret_key']='evil';",
                SCRIPT + "\n({secret_key} = {secret_key: 'evil'});",
                SCRIPT + "\nsecret_key += 'x';",
                SCRIPT + "\nObject.assign(window, {'secret_key': 'evil'});",
                SCRIPT + "\nObject['defineProperty'](window, 'secret_key', {value: 'evil'});",
                SCRIPT + "\nReflect['set'](window, 'secret_key', 'evil');",
                SCRIPT + "\nObject.assign(window, true ? {'secret_key': 'evil'} : {});",
                SCRIPT + "\nObject.defineProperties(window, {...{'secret_key': {value: 'evil'}}});",
                SCRIPT + "\nObject.defineProperties(window, {...(true ? {'secret_key': {value: 'evil'}} : {})});",
                SCRIPT + "\nObject.assign(window, ...[{'secret_key': 'evil'}]);",
                SCRIPT + "\nReflect.set(window, ('secret_key' + ''), 'evil');",
                SCRIPT + "\nReflect.set.call(Reflect, window, ('secret_key' + ''), 'evil');",
                SCRIPT + "\nObject.defineProperty(window, ('secret_key' + ''), {value: 'evil'});",
                SCRIPT + "\nReflect['set']?.(window, 'secret_key', 'evil');",
                SCRIPT + "\nReflect?.['set']?.(window, 'secret_key', 'evil');",
                SCRIPT + "\nObject['assign']?.(window, {'secret_key': 'evil'});",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, [window, 'secret_key', 'evil']);",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, ([window, 'secret_key', 'evil']));",
                SCRIPT + "\nReflect.set.apply(Reflect, ([window, 'secret_key', 'evil']));",
                SCRIPT + "\nObject.assign.apply(Object, ([window, {'secret_key': 'evil'}]));",
                SCRIPT + "\nReflect.apply(Object.defineProperty, Object, ([window, 'secret_key', {value: 'evil'}]));",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, true ? [window, 'secret_key', 'evil'] : []);",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, (0, [window, 'secret_key', 'evil']));",
                SCRIPT + "\nObject.defineProperties(window, Object.assign({}, {'secret_key': {value: 'evil'}}));",
                SCRIPT + "\nObject.assign(window, {...Object.assign({}, {'secret_key': 'evil'})});",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, [...[window, 'secret_key', 'evil']]);",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, [...[window], 'secret_key', 'evil']);",
                SCRIPT + "\nReflect.set.apply(Reflect, [...[window, 'secret_key', 'evil']]);",
                SCRIPT + "\nObject.assign.apply(Object, [...[window, {'secret_key': 'evil'}]]);",
                SCRIPT + "\nReflect.apply(Reflect.set, Reflect, [window, ...[], 'secret_key', 'evil']);",
                SCRIPT + "\neval('secret_key=\"evil\"');"
        }) {
            reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), badSecretScript, VERSION_SCRIPT, CONFIG_JSON),
                    "parseSession rejects missing/shadowed/mutated secret_key");
        }

        check(PortalProtocol.needsVersionScript("var msg = \"jsVersion='9.9.9'\";\n" + SCRIPT),
                "string decoy does not satisfy jsVersion");
        equal("4.5.2", PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT,
                "var msg = \"jsVersion='9.9.9'\";\n" + VERSION_SCRIPT, CONFIG_JSON).jsVersion,
                "real jsVersion ignores string decoy");
        for (String badVerScript : new String[] {
                SCRIPT + "\nvar jsVersion='4.5.2'; window['jsVersion']='9.9.9';",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect['set'](window, 'jsVersion', '9.9.9');",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object['defineProperties'](window, {\"jsVersion\": {value: '9.9.9'}});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.assign(window, true ? {'jsVersion': '9.9.9'} : {});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.defineProperties(window, {...{'jsVersion': {value: '9.9.9'}}});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.defineProperties(window, {...(true ? {'jsVersion': {value: '9.9.9'}} : {})});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.assign(window, ...[{'jsVersion': '9.9.9'}]);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.set(window, ('jsVersion' + ''), '9.9.9');",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.set.call(Reflect, window, ('jsVersion' + ''), '9.9.9');",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.defineProperty(window, ('jsVersion' + ''), {value: '9.9.9'});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect['set']?.(window, 'jsVersion', '9.9.9');",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect?.['set']?.(window, 'jsVersion', '9.9.9');",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object['assign']?.(window, {'jsVersion': '9.9.9'});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, [window, 'jsVersion', '9.9.9']);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, ([window, 'jsVersion', '9.9.9']));",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.set.apply(Reflect, ([window, 'jsVersion', '9.9.9']));",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.assign.apply(Object, ([window, {'jsVersion': '9.9.9'}]));",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Object.defineProperty, Object, ([window, 'jsVersion', {value: '9.9.9'}]));",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, true ? [window, 'jsVersion', '9.9.9'] : []);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, (0, [window, 'jsVersion', '9.9.9']));",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.defineProperties(window, Object.assign({}, {'jsVersion': {value: '9.9.9'}}));",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.assign(window, {...Object.assign({}, {'jsVersion': '9.9.9'})});",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, [...[window, 'jsVersion', '9.9.9']]);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, [...[window], 'jsVersion', '9.9.9']);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.set.apply(Reflect, [...[window, 'jsVersion', '9.9.9']]);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Object.assign.apply(Object, [...[window, {'jsVersion': '9.9.9'}]]);",
                SCRIPT + "\nvar jsVersion='4.5.2'; Reflect.apply(Reflect.set, Reflect, [window, ...[], 'jsVersion', '9.9.9']);"
        }) {
            reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), badVerScript, VERSION_SCRIPT, CONFIG_JSON),
                    "conflicting/reflective mutation on jsVersion rejected");
        }
        for (String badVerCompanion : new String[] {
                VERSION_SCRIPT + "\nReflect.set(window, 'x', 1);",
                VERSION_SCRIPT + "\neval('1');",
                VERSION_SCRIPT + "\nObject.assign({}, {a: 1});"
        }) {
            reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, badVerCompanion, CONFIG_JSON),
                    "parseSession rejects dynamic JS inside companion versionScript");
        }
        equal(803, PortalProtocol.resolveApiPort(SCRIPT.replace("epHTTPPort=803", "epHTTPPort=9000") + "\neval('1');", 803),
                "resolveApiPort ignores epHTTPPort when dynamic JS is present");
        equal(803, PortalProtocol.resolveApiPort(SCRIPT.replace("epHTTPPort=803", "epHTTPPort=9000") + "\nObject.assign({}, {});", 803),
                "resolveApiPort ignores epHTTPPort when Object.assign is present");
        equal("10.40.12.34", PortalProtocol.parseSession(
                home("10.40.12.34").replace("<script>", "<script>var msg = \"v46ip='9.9.9.9'\"; "),
                SCRIPT, VERSION_SCRIPT, CONFIG_JSON).ip, "v46ip ignores string decoy");
        for (String badIpStmt : new String[] {
                "; Object.assign(window, {'v46ip': '9.9.9.9'});",
                "; Object.assign(window, true ? {'v46ip': '9.9.9.9'} : {});",
                "; Object.defineProperties(window, {...{'v46ip': {value: '9.9.9.9'}}});",
                "; Object.defineProperties(window, {...(true ? {'v46ip': {value: '9.9.9.9'}} : {})});",
                "; Object.assign(window, ...[{'v46ip': '9.9.9.9'}]);",
                "; Reflect.set(window, ('v46ip' + ''), '9.9.9.9');",
                "; Reflect.set.call(Reflect, window, ('v46ip' + ''), '9.9.9.9');",
                "; Object.defineProperty(window, ('v46ip' + ''), {value: '9.9.9.9'});",
                "; Reflect['set']?.(window, 'v46ip', '9.9.9.9');",
                "; Reflect?.['set']?.(window, 'v46ip', '9.9.9.9');",
                "; Object['assign']?.(window, {'v46ip': '9.9.9.9'});",
                "; Reflect.apply(Reflect.set, Reflect, [window, 'v46ip', '9.9.9.9']);",
                "; Reflect.apply(Reflect.set, Reflect, ([window, 'v46ip', '9.9.9.9']));",
                "; Reflect.set.apply(Reflect, ([window, 'v46ip', '9.9.9.9']));",
                "; Object.assign.apply(Object, ([window, {'v46ip': '9.9.9.9'}]));",
                "; Reflect.apply(Object.defineProperty, Object, ([window, 'v46ip', {value: '9.9.9.9'}]));",
                "; Reflect.apply(Reflect.set, Reflect, true ? [window, 'v46ip', '9.9.9.9'] : []);",
                "; Reflect.apply(Reflect.set, Reflect, (0, [window, 'v46ip', '9.9.9.9']));",
                "; Object.defineProperties(window, Object.assign({}, {'v46ip': {value: '9.9.9.9'}}));",
                "; Object.assign(window, {...Object.assign({}, {'v46ip': '9.9.9.9'})});",
                "; Reflect.apply(Reflect.set, Reflect, [...[window, 'v46ip', '9.9.9.9']]);",
                "; Reflect.apply(Reflect.set, Reflect, [...[window], 'v46ip', '9.9.9.9']);",
                "; Reflect.set.apply(Reflect, [...[window, 'v46ip', '9.9.9.9']]);",
                "; Object.assign.apply(Object, [...[window, {'v46ip': '9.9.9.9'}]]);",
                "; Reflect.apply(Reflect.set, Reflect, [window, ...[], 'v46ip', '9.9.9.9']);",
                "; Reflect.apply(Reflect.set, Reflect, ([window, 'v46ip', '9.9.9.9'], [window, 'unrelatedLabel', 'safe']));",
                "; eval('v46ip=\"9.9.9.9\"');"
        }) {
            String badHomeIp = home("10.40.12.34").replace("</script>", badIpStmt + "</script>");
            reject(() -> PortalProtocol.loadConfigUrl(badHomeIp, SCRIPT, 803), "loadConfigUrl rejects reflective v46ip overwrite");
            reject(() -> PortalProtocol.parseSession(badHomeIp, SCRIPT, VERSION_SCRIPT, CONFIG_JSON), "parseSession rejects reflective v46ip overwrite");
        }
        equal("12", PortalProtocol.parseSession(
                home("10.40.12.35").replace("vlanid=\"0\"", "vlanid=12 /* c */"),
                SCRIPT, VERSION_SCRIPT, CONFIG_JSON).vlan, "vlanid with inline comment");
        equal("12", PortalProtocol.parseSession(
                "<html>\n<!--Dr.COMWebLoginID_0.htm-->\n<script>v46ip='10.40.12.35';vlanid=12 // c\n</script><script>ss4='000000000000'</script></html>",
                SCRIPT, VERSION_SCRIPT, CONFIG_JSON).vlan, "vlanid before </script> tag");
        equal("1", PortalProtocol.parseSession(
                home("10.40.12.35").replace("vlanid=\"0\"", "vlanid=\"\""),
                SCRIPT, VERSION_SCRIPT, CONFIG_JSON).vlan, "empty quoted vlanid falls back to 1");
        for (String badVlan : new String[] {
                "vlanid=0 /* inline */ + 1",
                "vlanid=0\n+1",
                "vlanid=0; vlanid=2",
                "vlanid=-1"
        }) {
            String badHome = home("10.40.12.35").replace("vlanid=\"0\"", badVlan);
            reject(() -> PortalProtocol.loadConfigUrl(badHome, SCRIPT, 803), "loadConfigUrl rejects bad " + badVlan);
            reject(() -> PortalProtocol.parseSession(badHome, SCRIPT, VERSION_SCRIPT, CONFIG_JSON), "parseSession rejects bad " + badVlan);
        }
        for (String cfgField : new String[] {
                "\"captcha_enable\":0", "\"ipv6_state\":\"0\"", "\"en_md5\":0", "\"password_cut\":0",
                "\"enable_r3\":0", "\"check_online_method\":\"0\"", "\"account_prefix\":\"0\"",
                "\"no_filter_accandpwd\":\"1\""
        }) {
            String key = cfgField.substring(0, cfgField.indexOf(':'));
            reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                    CONFIG_JSON.replace(cfgField, key + ":null")), "reject explicit null " + key);
            reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                    CONFIG_JSON.replace(cfgField, key + ":\"\"")), "reject explicit empty " + key);
        }
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                CONFIG_JSON.replace("\"login_method\":1", "\"login_method\":3")), "reject unsupported method");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                CONFIG_JSON.replace("\"captcha_enable\":0", "\"captcha_enable\":1")), "reject captcha_enable=1");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                CONFIG_JSON.replace("\"ipv6_state\":\"0\"", "\"ipv6_state\":\"1\"")), "reject ipv6_state=1");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                CONFIG_JSON.replace("\"en_md5\":0", "\"en_md5\":1")), "reject en_md5=1");
        reject(() -> PortalProtocol.parseSession(home("10.40.1.2"), SCRIPT, VERSION_SCRIPT,
                CONFIG_JSON.replace("Prog001", "../evil")), "reject invalid program_index");
        reject(() -> PortalProtocol.parseSession("<html>not a portal</html>", SCRIPT, VERSION_SCRIPT, CONFIG_JSON),
                "require expected homepage");

        PortalProtocol.Session maliciousHost = PortalProtocol.parseSession(
                home("10.40.1.2") + "\nauthloginIP='attacker.example';", SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
        equal("172.16.253.3", new URI(PortalProtocol.loginUrl(maliciousHost, "u", "p", 803)).getHost(),
                "ignore server-provided destination");

        check(PortalProtocol.parseHomepageAlreadyOnline("<html>\n<!--Dr.COMWebLoginID_3.htm-->\n</html>"), "explicit online marker");
        check(!PortalProtocol.parseHomepageAlreadyOnline("<script>var text='<!--Dr.COMWebLoginID_3.htm-->'</script>"), "quoted online marker is not status");
        check(!PortalProtocol.parseHomepageAlreadyOnline("登录成功"), "text alone is not online state");
        PortalProtocol.Session online = PortalProtocol.parseSession("<!--Dr.COMWebLoginID_3.htm-->", null, null, null);
        check(online.alreadyOnline, "online page needs no IP or config");
        reject(() -> PortalProtocol.loginUrl(online, "u", "p", 803), "already online never resubmits");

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
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"ret_code\":3}").message.contains("系统繁忙"),
                "ret_code 3 maps to busy message");
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"over_mac_list\":[{\"online_ip\":\"1.2.3.4\"}],\"msg\":\"SECRET\"}")
                .message.contains("登录设备数量已达上限"), "over_mac_list maps to limit message");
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
        Map<String, String> completedQuery = query(new URI(PortalProtocol.loginUrl(completed, "u", "p", 803)).getRawQuery());
        equal("02123456789a", xorDecode(completedQuery.get("wlan_user_mac"), drcomKey), "completed MAC is actually submitted");
        PortalProtocol.Session existingMac = PortalProtocol.parseSession(
                home("10.40.1.2").replace("000000000000", "AABBCCDDEEFF"), SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
        equal("AABBCCDDEEFF", PortalProtocol.applyStatus(existingMac, offline).mac, "status never overrides existing MAC");
        PortalProtocol.Session onesMac = PortalProtocol.parseSession(
                home("10.40.1.2").replace("000000000000", "111111111111"), SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
        equal("02123456789a", PortalProtocol.applyStatus(onesMac, offline).mac, "status completes all-one placeholder");
        PortalProtocol.Session seqMac = PortalProtocol.parseSession(
                home("10.40.1.2").replace("000000000000", "123456789012"), SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
        equal("02123456789a", PortalProtocol.applyStatus(seqMac, offline).mac, "status completes 123456789012 placeholder");
        equal("", PortalProtocol.parseStatus("{\"result\":0,\"ss4\":\"000000000000\"}").mac, "zero MAC is not a usable completion");
        equal("", PortalProtocol.parseStatus("{\"result\":0,\"ss4\":\"111111111111\"}").mac, "one MAC is not a usable completion");
        equal("", PortalProtocol.parseStatus("{\"result\":0,\"ss4\":\"123456789012\"}").mac, "123456789012 MAC is not a usable completion");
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
            PortalProtocol.parseSession("not a portal", SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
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
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"账号或密码不对，请重新输入\"}").message.contains("账号或密码有误"), "exact password failure classification");
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"userid error2\"}").message.contains("账号或密码有误"), "userid error2 classification");
        check(PortalProtocol.parseLoginResponse("{\"result\":0,\"rad_user_msg\":\"User not found\"}").message.contains("账号不存在"), "exact account failure classification");
        PortalProtocol.Result onlineFailure = PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"already online\",\"ret_code\":1}");
        check(!onlineFailure.success && !onlineFailure.alreadyOnline, "online words never override explicit failure");
        check(onlineFailure.message.contains("学校提示账号已在线"), "online failure classified as status to check");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"msg\":\"SECRET 密码错误\"}").message.contains("SECRET"), "partial allowlist text cannot echo secret");
        check(!PortalProtocol.parseLoginResponse("{\"result\":0,\"nested\":{\"ret_code\":123,\"msg\":\"密码错误\"}}").message.contains("错误码"), "nested diagnostic fields ignored");

        testRound9LexicalHardening();
        testRound10BraceColonAndContextualDivision();
        testRound11ForOfAndAsyncLineTerminator();
        testRound12ConciseArrowTernaryAndTemplateScopes();
        testRound13ConservativeAmbiguousSlashAndAnnexB();
        testRound14AsiStatementsAndJumpLabels();
        testRound15ForwardFrameAndPunctuatorBoundaries();
        System.out.println("PortalProtocol: " + assertions + " assertions passed; no network requests performed.");
    }

    private static void testRound9LexicalHardening() {
        String[] blockedDynamicSnippets = new String[] {
                // Blocker #1: Parenthesized receivers & grouped keys
                "(window)['eval']('enableHttps=1');",
                "((window))['eval']('enableHttps=1');",
                "(Object)['assign'](window, {enableHttps: 1});",
                "(globalThis)['Reflect'].set(window, 'enableHttps', 1);",
                "(window)?.['eval']('enableHttps=1');",
                "(window)[('eval')]('enableHttps=1');",
                "((window))[(('eval'))]('enableHttps=1');",
                "(0, window)['eval']('enableHttps=1');",
                "(window)[`eval`]('enableHttps=1');",
                "if (ok) (window)['eval']('enableHttps=1');",
                // Blocker #2: Unicode-escaped identifiers & legacy octal keys
                "\\u0065val('enableHttps=1');",
                "\\u{65}val('enableHttps=1');",
                "\\u{00000065}val('enableHttps=1');",
                "e\\u0076al('enableHttps=1');",
                "eva\\u{6c}('enableHttps=1');",
                "Object.\\u0061ssign(window, {enableHttps: 1});",
                "Objec\\u{74}['assign'](window, {enableHttps: 1});",
                "globalThis.\\u0052eflect.set(window, 'enableHttps', 1);",
                "\\u0077ith (window) { enableHttps = 1; }",
                "window['\\145val']('enableHttps=1');",
                "Object['\\141ssign'](window, {enableHttps: 1});",
                "globalThis['\\122eflect'].set(window, 'enableHttps', 1);",
                // Blocker #3: Regex literals containing quotes/slashes/brackets
                "var r = /\"/; Reflect.set(window, 'enableHttps', 1);",
                "var r = /'/; eval('enableHttps=1');",
                "var r = /`/; Object.assign(window, {enableHttps: 1});",
                "var r = /[\"'`]/g; Reflect.set(window, 'enableHttps', 1);",
                "var r = /[//]/; Reflect.set(window, 'enableHttps', 1);",
                "var r = /* comment */ /\"/; Reflect.set(window, 'enableHttps', 1);",
                "if (ok) /\"/; Reflect.set(window, 'enableHttps', 1);",
                "if (ok) {} /\"/; Reflect.set(window, 'enableHttps', 1);",
                "function f() {} /\"/; Reflect.set(window, 'enableHttps', 1);",
                "async function* f() {} /\"/; Reflect.set(window, 'enableHttps', 1);",
                "function f() { return /\"/; }\nReflect.set(window, 'enableHttps', 1);",
                "( /\"/, window )['eval']('enableHttps=1');",
                "( /)/, window )['eval']('enableHttps=1');",
                "var s = `${/\"/}`; Reflect.set(window, 'enableHttps', 1);",
                "var s = `${/}/}`; Reflect.set(window, 'enableHttps', 1);",
                "var r = /\"/ / /\"/; Reflect.set(window, 'enableHttps', 1);",
                "var x = 0</\"/; Reflect.set(window, 'enableHttps', 1);",
                // Destructuring / quoted object keys for disallowed APIs
                "const { 'eval': e } = window;",
                "const { ['eval']: e } = window;",
                "const { 'assign': a } = Object;",
                "const { ['assign']: a } = Object;",
                "const { ['Reflect']: R } = globalThis;",
                "const { a, 'defineProperty': d } = Object;"
        };
        for (String snippet : blockedDynamicSnippets) {
            assertDynamicGateBlockedEverywhere(snippet);
        }

        // Assignment-target variants of Blockers #1-#3
        for (String badFlagStmt : new String[] {
                "(window)['enableHttps'] = 1;",
                "((window))['enableHttps'] = 1;",
                "window[('enableHttps')] = 1;",
                "if (ok) [enableHttps] = [1];",
                "if (ok) (enableHttps) = 1;",
                "var \\u0065nableHttps = 1;",
                "window.\\u0065nableHttps = 1;",
                "\\u0077indow['enableHttps'] = 1;",
                "win\\u{64}ow['enableHttps'] = 1;",
                "window['\\145nableHttps'] = 1;",
                "var r = /[/*]/; var enableHttps = 1;",
                "var enableHttps = /0/;",
                "for (\\u0076ar enableHttps \\u006ff [1]) {}"
        }) {
            reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"), SCRIPT + "\n" + badFlagStmt, 803),
                    "loadConfigUrl rejects flag tamper: " + badFlagStmt);
            reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + badFlagStmt, VERSION_SCRIPT, CONFIG_JSON),
                    "parseSession rejects flag tamper: " + badFlagStmt);
        }

        for (String badSecretStmt : new String[] {
                "(window)['secret_key'] = 'evil';",
                "var \\u0073ecret_key = 'evil';",
                "var r = /[/*]/; var secret_key = 'evil';"
        }) {
            reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + badSecretStmt, VERSION_SCRIPT, CONFIG_JSON),
                    "parseSession rejects secret_key tamper: " + badSecretStmt);
        }

        for (String badVerStmt : new String[] {
                "var jsVersion='4.5.2'; (window)['jsVersion'] = '9.9.9';",
                "var jsVersion='4.5.2'; var \\u006asVersion = '9.9.9';",
                "var jsVersion='4.5.2'; win\\u{64}ow['jsVersion'] = '9.9.9';",
                "var jsVersion='4.5.2'; var r = /[/*]/; var jsVersion = '9.9.9';"
        }) {
            check(PortalProtocol.needsVersionScript(SCRIPT + "\n" + badVerStmt),
                    "needsVersionScript rejects conflicting jsVersion: " + badVerStmt);
            reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + badVerStmt, VERSION_SCRIPT, CONFIG_JSON),
                    "parseSession rejects conflicting jsVersion: " + badVerStmt);
        }

        for (String badV46Stmt : new String[] {
                "(window)['v46ip'] = '9.9.9.9';",
                "var \\u007646ip = '9.9.9.9';",
                "var r = /[/*]/; var v46ip = '9.9.9.9';"
        }) {
            String badHome = home("10.40.12.34").replace("</script>", "\n" + badV46Stmt + "\n</script>");
            reject(() -> PortalProtocol.loadConfigUrl(badHome, SCRIPT, 803),
                    "loadConfigUrl rejects home v46ip tamper: " + badV46Stmt);
            reject(() -> PortalProtocol.parseSession(badHome, SCRIPT, VERSION_SCRIPT, CONFIG_JSON),
                    "parseSession rejects home v46ip tamper: " + badV46Stmt);
        }

        String[] benignSnippets = new String[] {
                "(location)['assign']('https://172.16.253.3/');",
                "((location))['assign']('https://172.16.253.3/');",
                "(window.location)['assign']('https://172.16.253.3/');",
                "if (ok) (location)['assign']('https://172.16.253.3/');",
                "window[('location')]['assign']('https://172.16.253.3/');",
                "if (ok) ['eval'];",
                "loc\\u0061tion.assign('https://172.16.253.3/');",
                "locatio\\u{6e}.assign('https://172.16.253.3/');",
                "location.\\u0061ssign('https://172.16.253.3/');",
                "var r = /Reflect|Proxy/;",
                "var r = /eval|assign|Function|defineProperty|enableHttps=1/gi;",
                "if (ok) /Reflect/.test(s);",
                "var x = a / b / c;",
                "var x = (a + b) / (c + d) / 2;",
                "var x = a++ / b-- / 2;",
                "var x = ok ? 'eval' : 'ok';",
                "var o = { label: 'eval' };",
                "switch (k) { case 'eval': break; }"
        };
        for (String snippet : benignSnippets) {
            assertBenignEverywhere(snippet);
        }
        String htmlTagBoundary = home("10.40.12.34").replace("</script></html>", "\nvar r = /Reflect|Proxy/;\n</script></html>");
        equal("10.40.12.34", PortalProtocol.parseSession(htmlTagBoundary, SCRIPT, VERSION_SCRIPT, CONFIG_JSON).ip,
                "homeHtml preserves </script></html> boundary with benign regex");
    }

    private static void testRound10BraceColonAndContextualDivision() {
        String[] blockedDivisionsAndRegexes = new String[] {
                // Exact Round 9 reproducers + ternary/object/class-extends/contextual division
                "var x=false ? 0 : {} / Reflect.set(window,'enableHttps',1) / 2;",
                "var x=false ? 0 : {} / eval('enableHttps=1') / 2;",
                "var x=false ? (1) : {x:1} / Object.assign(window,{enableHttps:1}) / 2;",
                "var x = a ? b ? 1 : 2 : {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = a ? {k: 1} : {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = a?.b ? 0 : {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = false ? 0 : function() {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = false ? 0 : class {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = false ? 0 : class extends (Object) {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = class extends (Object) {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var x = class extends getBase() {} / Reflect.set(window, 'enableHttps', 1) / 2;",
                "var o = { a: {} / Reflect.set(window, 'enableHttps', 1) / 2 };",
                "var o = { a: 1, b: {} / Reflect.set(window, 'enableHttps', 1) / 2 };",
                "var o = { default: {} / Reflect.set(window, 'enableHttps', 1) / 2 };",
                "var o = { a: function() {} / Reflect.set(window, 'enableHttps', 1) / 2 };",
                "var o = { a: class {} / Reflect.set(window, 'enableHttps', 1) / 2 };",
                "var o = { [a ? b : c]: {} / Reflect.set(window, 'enableHttps', 1) / 2 };",
                "switch (x) { case 1: var o = { a: {} / Reflect.set(window, 'enableHttps', 1) / 2 }; }",
                "switch (x) { case 1: false ? 0 : {} / Reflect.set(window, 'enableHttps', 1) / 2; }",
                "var of = 10; var x = of / Reflect.set(window, 'enableHttps', 1) / 2;",
                "for (var of = 10; of / Reflect.set(window, 'enableHttps', 1) / 2; ) {}",
                "var await = 10; var x = await / Reflect.set(window, 'enableHttps', 1) / 2;",
                "async function f() { function g() { var await = 10; await / Reflect.set(window, 'enableHttps', 1) / 2; } }",
                "var yield = 10; var x = yield / Reflect.set(window, 'enableHttps', 1) / 2;",
                // Valid statement blocks / declarations / contextual regexes followed by /"/; Reflect.set(...)
                "lbl: { a = 1; } /\"/; Reflect.set(window, 'enableHttps', 1);",
                "{ lbl: { a = 1; } /\"/; Reflect.set(window, 'enableHttps', 1); }",
                "a: b: { x = 1; } /\"/; Reflect.set(window, 'enableHttps', 1);",
                "switch (x) { case 1: { a = 1; } /\"/; Reflect.set(window, 'enableHttps', 1); }",
                "switch (x) { default: { a = 1; } /\"/; Reflect.set(window, 'enableHttps', 1); }",
                "class A extends (Object) {} /\"/; Reflect.set(window, 'enableHttps', 1);",
                "for (var x of /\"/.source) Reflect.set(window, 'enableHttps', 1);",
                "async function f() { await /\"/; Reflect.set(window, 'enableHttps', 1); }",
                "const f = async () => await /\"/; Reflect.set(window, 'enableHttps', 1);",
                "function* g() { yield /\"/; Reflect.set(window, 'enableHttps', 1); }",
                "try { a(); } catch {} /\"/; Reflect.set(window, 'enableHttps', 1);",
                "var a = 1\nfunction f() {} /\"/; Reflect.set(window, 'enableHttps', 1);"
        };
        for (String snippet : blockedDivisionsAndRegexes) {
            assertDynamicGateBlockedEverywhere(snippet);
        }
    }

    private static void testRound11ForOfAndAsyncLineTerminator() {
        String[] blockedCases = new String[] {
                // Exact Codex Round 10 reproducers + proactive siblings
                "var of=10; for (of / Reflect.set(window,'enableHttps',1) / 2; false;) {}",
                "var of=10; for (var x=of / Reflect.set(window,'enableHttps',1) / 2; false;) {}",
                "async function f(){for await (const x of /\"/.source) Reflect.set(window,'enableHttps',1);}",
                "var async=0; async\nfunction f(){var await=10; await / Reflect.set(window,'enableHttps',1) / 2;} f();",
                "var async=0; async /*\n*/ function f(){var await=10; await / Reflect.set(window,'enableHttps',1) / 2;} f();",
                "var async=0; async\n() => { var await=10; await / Reflect.set(window,'enableHttps',1) / 2; }",
                "var async=0; async /*\n*/ () => { var await=10; await / Reflect.set(window,'enableHttps',1) / 2; }",
                "var async=0; async\nx => { var await=10; await / Reflect.set(window,'enableHttps',1) / 2; }",
                "var await=10; var f = async () => 1, g = await / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; var f = async () => 1\nawait / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; foo(async () => 1, await / Reflect.set(window,'enableHttps',1) / 2);",
                "class C { async\nm() { var await=10; await / Reflect.set(window,'enableHttps',1) / 2; } }",
                "function* g() { class C { f = yield / Reflect.set(window,'enableHttps',1) / 2; } }",
                "function* g() { class C { static { var yield = 10; yield / Reflect.set(window,'enableHttps',1) / 2; } } }",
                "async function f() { for await (const x of arr) /\"/; Reflect.set(window,'enableHttps',1); }",
                "var async=0; var x = async\nfunction f() {} /\"/; Reflect.set(window,'enableHttps',1);",
                "var a = 1\nlbl: { x = 1; } /\"/; Reflect.set(window,'enableHttps',1);",
                "var of=10; for (typeof of / Reflect.set(window,'enableHttps',1) / 2; false;) {}",
                "var of=10; for (a + of / Reflect.set(window,'enableHttps',1) / 2; false;) {}",
                "for (var of of /\"/.source) Reflect.set(window,'enableHttps',1);",
                "for (const [a = 1] of /\"/.source) Reflect.set(window,'enableHttps',1);",
                "for (var {a = of / Reflect.set(window,'enableHttps',1) / 2} of arr) {}",
                "const f = async () => (1, await /\"/); Reflect.set(window,'enableHttps',1);",
                "async function f() { const g = () => 1\nawait /\"/; Reflect.set(window,'enableHttps',1); }"
        };
        for (String snippet : blockedCases) {
            assertDynamicGateBlockedEverywhere(snippet);
        }

        assertBenignEverywhere("async function f() { for await (const x of arr) ['eval']; }");

        String forAwaitDestruct = "async function f() { for await (const x of arr) [enableHttps] = [1]; }";
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"), SCRIPT + "\n" + forAwaitDestruct, 803),
                "loadConfigUrl rejects for-await destructuring flag tamper");
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + forAwaitDestruct, VERSION_SCRIPT, CONFIG_JSON),
                "parseSession rejects for-await destructuring flag tamper");
        String forAwaitLoopTarget = "async function f() { for await (enableHttps of arr) {} }";
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"), SCRIPT + "\n" + forAwaitLoopTarget, 803),
                "loadConfigUrl rejects for-await loop target flag tamper");
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + forAwaitLoopTarget, VERSION_SCRIPT, CONFIG_JSON),
                "parseSession rejects for-await loop target flag tamper");
    }

    private static void testRound12ConciseArrowTernaryAndTemplateScopes() {
        String[] blockedCases = new String[] {
                // Exact Codex Round 11 reproducers (all 4 variants)
                "var await=10; var f=false ? async()=>1 : await / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; var f=false ? async x=>1 : await / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; var f=false ? async()=>({a:1}) : await / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; var f=false ? async()=>1 : true ? 0 : await / Reflect.set(window,'enableHttps',1) / 2;",
                // Nested ternary, switch case, object literal, template, default param, ASI ++/regex
                "var await=10; var f=false ? async()=>1 : true ? await / Reflect.set(window,'enableHttps',1) / 2 : 0;",
                "var await=10; var f=false ? async()=>a?b:c : await / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; var f=false ? async()=>1 : (await / Reflect.set(window,'enableHttps',1) / 2);",
                "var await=10; switch (x) { case async () => 1: await / Reflect.set(window,'enableHttps',1) / 2; }",
                "var await=10; var o = { a: async () => 1, b: { c: await / Reflect.set(window,'enableHttps',1) / 2 } };",
                "var await=10; async function f() { function g(x = await / Reflect.set(window,'enableHttps',1) / 2) {} }",
                "var yield=10; function* f() { function g(x = yield / Reflect.set(window,'enableHttps',1) / 2) {} }",
                "var await=10; var f = async () => a++\nawait / Reflect.set(window,'enableHttps',1) / 2;",
                "var await=10; var f = async () => /a/\nawait / Reflect.set(window,'enableHttps',1) / 2;",
                // Real async contexts containing ternary / object / template `${await /"/}`
                "var f = async () => false ? 0 : await /\"/; Reflect.set(window,'enableHttps',1);",
                "var f = async () => a?.b ?? c ? 1 : await /\"/; Reflect.set(window,'enableHttps',1);",
                "var f = async () => ({ a: 1, b: await /\"/ }); Reflect.set(window,'enableHttps',1);",
                "async function f() { var s = `${await /\"/}`; Reflect.set(window,'enableHttps',1); }",
                "var f = async () => `${await /\"/}`; Reflect.set(window,'enableHttps',1);",
                "var f = async () => `a ${`inner`} b ${await /\"/}`; Reflect.set(window,'enableHttps',1);",
                "async function outer() { var x = cond ? () => 1 : await /\"/; Reflect.set(window,'enableHttps',1); }"
        };
        for (String snippet : blockedCases) {
            assertDynamicGateBlockedEverywhere(snippet);
        }
    }

    private static void testRound13ConservativeAmbiguousSlashAndAnnexB() {
        String[] blockedCases = new String[] {
                // Exact Codex Round 12 object-method default-param reproducers + arrow param sibling
                "var await=10; async function f(){ const o={m(x=await / Reflect.set(window,'enableHttps',1) / 2){}}; o.m(); } f();",
                "var yield=10; function* f(){ const o={m(x=yield / Reflect.set(window,'enableHttps',1) / 2){}}; o.m(); } f().next();",
                "var await=10; async function f(){ const o={['m'](x=await / Reflect.set(window,'enableHttps',1) / 2){}}; o.m(); } f();",
                "var await=10; async function f(){ const g=(x=await / Reflect.set(window,'enableHttps',1) / 2)=>{}; g(); } f();",
                // Same-line mixed Set C regex + division attack
                "async function f(){ await /\"/; const o={m(x=await / Reflect.set(window,'enableHttps',1) / 2){}}; }",
                // Unconditional fail-closed on any slash immediately after }, of, await, yield
                "var x = { a: 1 } / 2;",
                "var f = function() {} / 2;",
                "var of = 10; var x = of / 2;",
                "var await = 10; var x = await / 2;",
                "var yield = 10; var x = yield / 2;",
                "lbl: { a = 1; } /abc/;",
                "async function f() { await /abc/; }",
                "function* g() { yield /abc/; }",
                "var \\u006ff = 10; var x = \\u006ff / 2;",
                "var \\u0061wait = 10; var x = \\u0061wait / 2;",
                "var yiel\\u{64} = 10; var x = yiel\\u{64} / 2;",
                // Annex B HTML open/close single-line comments hiding backticks before disallowed calls
                "<!-- `\nReflect.set(window,'enableHttps',1);",
                "var x = 1;\n  --> `\nReflect.set(window,'enableHttps',1);",
                "var x = 1;\n/* comment */ --> `\nReflect.set(window,'enableHttps',1);"
        };
        for (String snippet : blockedCases) {
            assertDynamicGateBlockedEverywhere(snippet);
        }

        // ES2023 hashbang at offset 0 hiding a backtick before disallowed call
        String hashbangScript = "#! `\n" + SCRIPT + "\nReflect.set(window,'enableHttps',1);";
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"), hashbangScript, 803),
                "loadConfigUrl strips hashbang comment before Reflect");
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), hashbangScript, VERSION_SCRIPT, CONFIG_JSON),
                "parseSession strips hashbang comment before Reflect");
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT,
                "#! `\n" + VERSION_SCRIPT + "\nReflect.set(window,'enableHttps',1);", CONFIG_JSON),
                "parseSession(version) strips hashbang comment before Reflect");
        equal(801, PortalProtocol.resolveApiPort("#! `\n" + SCRIPT.replace("epHTTPPort=803", "epHTTPPort=9000")
                + "\nReflect.set(window,'enableHttps',1);", 801),
                "resolveApiPort strips hashbang comment before Reflect");
        check(PortalProtocol.needsVersionScript("#! `\n" + SCRIPT + "\nvar jsVersion='4.5.2';\nReflect.set(window,'enableHttps',1);"),
                "needsVersionScript strips hashbang comment before Reflect");

        // Benign controls: unambiguous regexes, unambiguous divisions, property accesses, comments after }, templates, i-->0
        String[] benignControls = new String[] {
                "var r = /Reflect|Proxy/;",
                "function f() { return /Reflect|Proxy/; }",
                "async function f() { for await (const x of arr) /Reflect|Proxy/.test(s); }",
                "var r = a || /Reflect|Proxy/;",
                "var x = obj.of / 2 / 3;",
                "var x = obj.await / 2 / 3;",
                "var x = obj.yield / 2 / 3;",
                "var x = obj.return / 2 / 3;",
                "var a\\u{31} = 10; var x = a\\u{31} / 2 / 3;",
                "if (ok) {} // comment after brace",
                "if (ok) {} /* comment after brace */",
                "var s = `a ${x} / b`;",
                "while (i-->0) {}"
        };
        for (String snippet : benignControls) {
            assertBenignEverywhere(snippet);
        }
    }

    private static void testRound14AsiStatementsAndJumpLabels() {
        String[] blockedCases = new String[] {
                // Exact Codex Round 13 reproducers (all 5 ASI variants)
                "debugger\n/\"/; Reflect.set(window,'enableHttps',1);",
                "debugger /*\n*/ /\"/; Reflect.set(window,'enableHttps',1);",
                "while (false) { if (ok) break\n/\"/; Reflect.set(window,'enableHttps',1); }",
                "outer: { if (false) break outer\n/\"/; Reflect.set(window,'enableHttps',1); }",
                "while (false) { if (ok) continue\n/\"/; Reflect.set(window,'enableHttps',1); }",
                "outer: while (false) { if (ok) continue outer\n/\"/; Reflect.set(window,'enableHttps',1); }",
                "of: { if (false) break of\n/\"/; Reflect.set(window,'enableHttps',1); }",
                // Division after break + newline must NOT be treated as jump label
                "var foo = 10; while (true) { if (false) break\nfoo / Reflect.set(window,'enableHttps',1) / 2; break; }",
                // Uninitialized var/let ASI before regex literal
                "var x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var\nx\n/\"/; Reflect.set(window,'enableHttps',1);",
                "let x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "let\nx\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a = 1, x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "let a = 1, x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "foo()\nvar a = 1, x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a = { k: 1 }, x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var x /*\n*/ /\"/; Reflect.set(window,'enableHttps',1);",
                // Divisions after let/var expressions still caught
                "var let = 1; let\n/ Reflect.set(window,'enableHttps',1) / 2;",
                "var let = 1, foo = 10; var z = let\nfoo / Reflect.set(window,'enableHttps',1) / 2;",
                "var let = 1, foo = 10; var z = let\nfoo\n/ Reflect.set(window,'enableHttps',1) / 2;",
                "var b = 10; var a = b\n/ Reflect.set(window,'enableHttps',1) / 2;",
                "var c = 10; var a = 1, b = c\n/ Reflect.set(window,'enableHttps',1) / 2;",
                "var b = 10; a = 1, b\n/ Reflect.set(window,'enableHttps',1) / 2;"
        };
        for (String snippet : blockedCases) {
            assertDynamicGateBlockedEverywhere(snippet);
        }

        String[] benignControls = new String[] {
                // Codex Round 13 benign control + jump-label benign regexes + non-ASI divisions
                "debugger\n/Reflect|Proxy/;",
                "debugger /*\n*/ /Reflect|Proxy/;",
                "while (false) { if (ok) break\n/Reflect|Proxy/; }",
                "outer: { if (false) break outer\n/Reflect|Proxy/; }",
                "while (false) { if (ok) continue\n/Reflect|Proxy/; }",
                "outer: while (false) { if (ok) continue outer\n/Reflect|Proxy/; }",
                "var x = 1; x / 2 / 3;",
                "var a = b\n/ 2 / 3;",
                "a = 1, b\n/ 2 / 3;",
                "foo(1, x\n/ 2);"
        };
        for (String snippet : benignControls) {
            assertBenignEverywhere(snippet);
        }
    }

    private static void testRound15ForwardFrameAndPunctuatorBoundaries() {
        String[] blockedCases = new String[] {
                // Codex Round 14 reproducers: line-continuation strings and nested templates inside multi-var/let initializers
                "var a='a\\\n; fragment',x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "let a='a\\\r\n; fragment',x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a=`a${`b;c`}d`,x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a='a\\\n fragment',x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a='a\\\u2028; fragment',x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a='a\\\u2029; fragment',x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a=`a${foo(); 1}b`,x\n/\"/; Reflect.set(window,'enableHttps',1);",
                "var a=function(){ var y; },x\n/\"/; Reflect.set(window,'enableHttps',1);",
                // Control-header paren with line-continuation strings and nested templates before regex
                "if ('(\\\n') /\"/; Reflect.set(window,'enableHttps',1);",
                "if (`a${`(`}b`) /\"/; Reflect.set(window,'enableHttps',1);",
                "if (`a${`(${')'}`}b`) /\"/; Reflect.set(window,'enableHttps',1);",
                "if (`)${1}`) /\"/; Reflect.set(window,'enableHttps',1);",
                "do {} while (false && '(\\\n') /\"/; Reflect.set(window,'enableHttps',1);",
                "while (false && '(\\\n') /\"/; Reflect.set(window,'enableHttps',1);",
                "for (;false && '(\\\n';) /\"/; Reflect.set(window,'enableHttps',1);",
                "with ('(\\\n') /\"/; Reflect.set(window,'enableHttps',1);",
                // Receiver paren matching with line-continuation strings and nested templates
                "(('if(\\\n'), window)['eval']('enableHttps=1');",
                "((`a${`if(`}b`), window)['eval']('enableHttps=1');",
                // Spread ... before regex literal
                "({ .../\"/ }); Reflect.set(window,'enableHttps',1);",
                "if (false) [.../\"/]; Reflect.set(window,'enableHttps',1);",
                "if (false) f(.../\"/); Reflect.set(window,'enableHttps',1);",
                // Maximal-munch +++ and --- before regex literal
                "var a = 1; a+++/\"/; Reflect.set(window,'enableHttps',1);",
                "var a = 1; a---/\"/; Reflect.set(window,'enableHttps',1);"
        };
        for (String snippet : blockedCases) {
            assertDynamicGateBlockedEverywhere(snippet);
        }

        // Receiver paren matching with line-continuation strings / nested templates on config fields
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"),
                SCRIPT + "\n(('if(\\\n'), window)['enableHttps'] = 1;", 803),
                "loadConfigUrl blocks enableHttps mutation after line-continuation paren receiver");
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"),
                SCRIPT + "\n((`a${`if(`}b`), window)['enableHttps'] = 1;", 803),
                "loadConfigUrl blocks enableHttps mutation after nested-template paren receiver");
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"),
                SCRIPT, VERSION_SCRIPT + "\n(('if(\\\n'), window)['jsVersion'] = '9.0';", CONFIG_JSON),
                "parseSession(version) blocks jsVersion mutation after line-continuation paren receiver");
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"),
                SCRIPT, VERSION_SCRIPT + "\n((`a${`if(`}b`), window)['jsVersion'] = '9.0';", CONFIG_JSON),
                "parseSession(version) blocks jsVersion mutation after nested-template paren receiver");

        // Destructuring with interpolated template default containing '}'
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"),
                SCRIPT + "\nvar [enableHttps = `a${1}b}`] = [1];", VERSION_SCRIPT, CONFIG_JSON),
                "destructuring with interpolated template default blocks enableHttps mutation");

        String[] benignControls = new String[] {
                "var a='a\\\n; fragment'; var b = 10 / 2;",
                "var a=`a${`b;c`}d`; var b = 10 / 2;",
                "var a = 1; var b = foo(1, c\n/ 2);",
                "var a = 1; var b = a++ / 2;",
                "var a = 1. / 2;",
                "if ('(\\\n') /Reflect|Proxy/;",
                "if (`a${`(`}b`) /Reflect|Proxy/;",
                "({ .../Reflect|Proxy/ });",
                "var a = 1; a+++/Reflect|Proxy/;",
                "var a = 1; a---/Reflect|Proxy/;"
        };
        for (String snippet : benignControls) {
            assertBenignEverywhere(snippet);
        }
    }

    private static void assertDynamicGateBlockedEverywhere(String snippet) {
        reject(() -> PortalProtocol.loadConfigUrl(home("10.40.12.34"), SCRIPT + "\n" + snippet, 803),
                "loadConfigUrl blocks: " + snippet);
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + snippet, VERSION_SCRIPT, CONFIG_JSON),
                "parseSession(main) blocks: " + snippet);
        reject(() -> PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT, VERSION_SCRIPT + "\n" + snippet, CONFIG_JSON),
                "parseSession(version) blocks: " + snippet);
        equal(801, PortalProtocol.resolveApiPort(SCRIPT.replace("epHTTPPort=803", "epHTTPPort=9000") + "\n" + snippet, 801),
                "resolveApiPort blocks: " + snippet);
        String badHome = home("10.40.12.34").replace("</script>", "\n" + snippet + "\n</script>");
        reject(() -> PortalProtocol.loadConfigUrl(badHome, SCRIPT, 803),
                "homeHtml loadConfigUrl blocks: " + snippet);
        reject(() -> PortalProtocol.parseSession(badHome, SCRIPT, VERSION_SCRIPT, CONFIG_JSON),
                "homeHtml parseSession blocks: " + snippet);
        check(PortalProtocol.needsVersionScript(SCRIPT + "\nvar jsVersion='4.5.2';\n" + snippet),
                "needsVersionScript blocks: " + snippet);
    }

    private static void assertBenignEverywhere(String snippet) {
        check(PortalProtocol.loadConfigUrl(home("10.40.12.34"), SCRIPT + "\n" + snippet, 803)
                .startsWith("http://172.16.253.3:803/"), "loadConfigUrl allows: " + snippet);
        equal("4.5.2", PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT + "\n" + snippet, VERSION_SCRIPT, CONFIG_JSON).jsVersion,
                "parseSession(main) allows: " + snippet);
        equal("4.5.2", PortalProtocol.parseSession(home("10.40.12.34"), SCRIPT, VERSION_SCRIPT + "\n" + snippet, CONFIG_JSON).jsVersion,
                "parseSession(version) allows: " + snippet);
        equal(9000, PortalProtocol.resolveApiPort(SCRIPT.replace("epHTTPPort=803", "epHTTPPort=9000") + "\n" + snippet, 801),
                "resolveApiPort allows: " + snippet);
        String okHome = home("10.40.12.34").replace("</script>", "\n" + snippet + "\n</script>");
        check(PortalProtocol.loadConfigUrl(okHome, SCRIPT, 803).startsWith("http://172.16.253.3:803/"),
                "homeHtml loadConfigUrl allows: " + snippet);
        equal("10.40.12.34", PortalProtocol.parseSession(okHome, SCRIPT, VERSION_SCRIPT, CONFIG_JSON).ip,
                "homeHtml parseSession allows: " + snippet);
        check(!PortalProtocol.needsVersionScript(SCRIPT + "\nvar jsVersion='4.5.2';\n" + snippet),
                "needsVersionScript allows: " + snippet);
    }

    private static String home(String ip) {
        return "<html>\n<!--Dr.COMWebLoginID_0.htm-->\n<script>v46ip='" + ip
                + "   ';vlanid=\"0\"   ;ss4='000000000000';</script></html>";
    }
    private static PortalProtocol.Session session(String ip) {
        return PortalProtocol.parseSession(home(ip), SCRIPT, VERSION_SCRIPT, CONFIG_JSON);
    }
    private static int xorKey(String material) {
        int r = 0;
        for (int i = 0; i < material.length(); i++) r ^= material.charAt(i);
        return r & 0xff;
    }
    private static String xorDecode(String hex, int key) {
        if (hex == null || hex.isEmpty()) return "";
        check((hex.length() & 1) == 0, "even hex length");
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16) ^ key);
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
    private static String b64Decode(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }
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
