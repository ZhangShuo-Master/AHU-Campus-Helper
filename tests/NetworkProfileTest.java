import com.ahu.portalhelper.NetworkProfile;

/** Pure JVM validation tests; no Android or network dependency. */
public final class NetworkProfileTest {
    private static int assertions;

    public static void main(String[] args) {
        NetworkProfile campus = NetworkProfile.defaultCampus();
        equal("ahu.portal", campus.ssid, "default campus ssid");
        equal(NetworkProfile.SECURITY_OPEN, campus.security, "default is open");
        equal("", campus.passphrase, "default has no passphrase");
        check(new NetworkProfile("中文校园网SSID", NetworkProfile.SECURITY_OPEN, "").ssid
                .equals("中文校园网SSID"), "unicode ssid kept");
        check(new NetworkProfile("  campus  ", NetworkProfile.SECURITY_OPEN, "").ssid
                .equals("  campus  "), "ssid spaces preserved");
        check(new NetworkProfile("12345678901234567890123456789012",
                NetworkProfile.SECURITY_OPEN, "").ssid.length() == 32, "32-byte ssid accepted");

        reject(() -> new NetworkProfile("", NetworkProfile.SECURITY_OPEN, ""), "reject empty ssid");
        reject(() -> new NetworkProfile("   ", NetworkProfile.SECURITY_OPEN, ""), "reject blank ssid");
        reject(() -> new NetworkProfile(null, NetworkProfile.SECURITY_OPEN, ""), "reject null ssid");
        reject(() -> new NetworkProfile("line\nbreak", NetworkProfile.SECURITY_OPEN, ""),
                "reject newline ssid");
        reject(() -> new NetworkProfile("a-very-long-network-name-beyond-32-bytes-limit",
                NetworkProfile.SECURITY_OPEN, ""), "reject oversized ssid");

        // Passphrase rules: open networks drop it, personal networks need 8-63 bytes.
        equal("", new NetworkProfile("campus", NetworkProfile.SECURITY_OPEN, "ignored").passphrase,
                "open network drops passphrase");
        equal("12345678", new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "12345678")
                .passphrase, "wpa2 passphrase kept");
        equal("12345678", new NetworkProfile("campus", NetworkProfile.SECURITY_WPA3, "12345678")
                .passphrase, "wpa3 passphrase kept");
        reject(() -> new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "short"),
                "reject short wpa2 passphrase");
        reject(() -> new NetworkProfile("campus", NetworkProfile.SECURITY_WPA3, ""),
                "reject empty wpa3 passphrase");
        reject(() -> new NetworkProfile("campus", 7, "12345678"), "reject unknown security");
        check(new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "12345678")
                .needsPassphrase(), "wpa2 needs passphrase");
        check(!new NetworkProfile("campus", NetworkProfile.SECURITY_OPEN, "").needsPassphrase(),
                "open network needs no passphrase");

        // Labels stay fixed so no secret is ever rendered.
        equal("开放网络", NetworkProfile.defaultCampus().securityLabel(), "open label");
        equal("WPA2", new NetworkProfile("c", NetworkProfile.SECURITY_WPA2, "12345678")
                .securityLabel(), "wpa2 label");
        equal("WPA3", new NetworkProfile("c", NetworkProfile.SECURITY_WPA3, "12345678")
                .securityLabel(), "wpa3 label");

        // Scan capabilities are mapped without user input.
        equal(NetworkProfile.SECURITY_OPEN,
                NetworkProfile.securityFromCapabilities("[ESS]"), "open capabilities");
        equal(-1, NetworkProfile.securityFromCapabilities(null), "missing capabilities cannot imply open");
        equal(-1, NetworkProfile.securityFromCapabilities("[RSN-UNKNOWN][ESS]"), "unknown protection rejected");
        equal(-1, NetworkProfile.securityFromCapabilities("[FUTURE][ESS]"), "future protection rejected");
        reject(() -> new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "密码密码密码密码"), "unsupported unicode passphrase rejected before OS request");
        equal(NetworkProfile.SECURITY_WPA2,
                NetworkProfile.securityFromCapabilities("[WPA2-PSK-CCMP][ESS]"), "wpa2 capabilities");
        equal(NetworkProfile.SECURITY_WPA2,
                NetworkProfile.securityFromCapabilities("[RSN-PSK-CCMP][ESS]"), "rsn capabilities");
        equal(NetworkProfile.SECURITY_WPA3,
                NetworkProfile.securityFromCapabilities("[RSN-SAE-CCMP][ESS]"), "sae capabilities");
        equal(NetworkProfile.SECURITY_WPA2,
                NetworkProfile.securityFromCapabilities("[RSN-SAE][RSN-PSK-CCMP]"),
                "wpa2/wpa3 transition maps to wpa2");
        equal(-1, NetworkProfile.securityFromCapabilities("[WPA2-EAP-CCMP][ESS]"),
                "enterprise rejected");
        equal(-1, NetworkProfile.securityFromCapabilities("[WEP][ESS]"), "wep rejected");
        equal(-1, NetworkProfile.securityFromCapabilities("[WPA-PSK-TKIP][ESS]"), "wpa1 rejected");
        equal(-1, NetworkProfile.securityFromCapabilities("[RSN-OWE][ESS]"), "owe rejected");

        check(NetworkProfile.open("ahu.portal").security == NetworkProfile.SECURITY_OPEN,
                "open factory is open");
        check(new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "12345678")
                .sameAs(new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "12345678")),
                "same profiles match");
        check(!new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "12345678")
                .sameAs(new NetworkProfile("campus", NetworkProfile.SECURITY_WPA2, "87654321")),
                "different passphrases differ");
        check(!new NetworkProfile("campus", NetworkProfile.SECURITY_OPEN, "")
                .sameAs(new NetworkProfile("other", NetworkProfile.SECURITY_OPEN, "")),
                "different ssids differ");
        System.out.println("NetworkProfile: " + assertions + " assertions passed; no network requests performed.");
    }

    private static void check(boolean condition, String label) { assertions++; if (!condition) throw new AssertionError(label); }
    private static void equal(Object wanted, Object actual, String label) {
        check(wanted.equals(actual), label + ": expected " + wanted + ", actual " + actual);
    }
    private static void reject(Runnable action, String label) {
        assertions++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(label);
    }
}
