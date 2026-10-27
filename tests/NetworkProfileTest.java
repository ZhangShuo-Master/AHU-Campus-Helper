import com.ahu.portalhelper.NetworkProfile;

/** Pure JVM validation tests; no Android or network dependency. */
public final class NetworkProfileTest {
    private static int assertions;

    public static void main(String[] args) {
        NetworkProfile campus = NetworkProfile.defaultCampus();
        equal("ahu.portal", campus.ssid, "default campus ssid");
        equal(NetworkProfile.SECURITY_OPEN, campus.security, "default campus is open");
        equal("", campus.passphrase, "default campus has no passphrase");
        equal("开放网络", campus.securityLabel(), "open label");
        equal("WPA2 个人版", new NetworkProfile("lab", NetworkProfile.SECURITY_WPA2,
                "12345678").securityLabel(), "wpa2 label");
        equal("WPA3 个人版", new NetworkProfile("lab", NetworkProfile.SECURITY_WPA3,
                "12345678").securityLabel(), "wpa3 label");

        // Open networks always drop any supplied secret.
        NetworkProfile open = new NetworkProfile("visitor", NetworkProfile.SECURITY_OPEN, "ignored-secret");
        equal("", open.passphrase, "open network discards passphrase");

        // Multi-byte SSIDs count bytes, not characters.
        check(new NetworkProfile("中文校园网SSID占用测试", NetworkProfile.SECURITY_OPEN, "")
                .ssid.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 32,
                "ssid byte length respected");

        reject(() -> new NetworkProfile("", NetworkProfile.SECURITY_OPEN, ""), "reject empty ssid");
        reject(() -> new NetworkProfile("   ", NetworkProfile.SECURITY_OPEN, ""), "reject blank ssid");
        reject(() -> new NetworkProfile(null, NetworkProfile.SECURITY_OPEN, ""), "reject null ssid");
        reject(() -> new NetworkProfile("line\nbreak", NetworkProfile.SECURITY_OPEN, ""), "reject newline ssid");
        reject(() -> new NetworkProfile("a-very-long-network-name-beyond-32-bytes-limit",
                NetworkProfile.SECURITY_OPEN, ""), "reject oversized ssid");
        reject(() -> new NetworkProfile("ssid", 9, ""), "reject unknown security");
        reject(() -> new NetworkProfile("ssid", NetworkProfile.SECURITY_WPA2, ""), "reject empty wpa2 secret");
        reject(() -> new NetworkProfile("ssid", NetworkProfile.SECURITY_WPA2, "short"), "reject short wpa2 secret");
        reject(() -> new NetworkProfile("ssid", NetworkProfile.SECURITY_WPA2,
                "0123456789012345678901234567890123456789012345678901234567890123"), "reject long wpa2 secret");
        reject(() -> new NetworkProfile("ssid", NetworkProfile.SECURITY_WPA3, "short"), "reject short wpa3 secret");

        check(new NetworkProfile("ssid", NetworkProfile.SECURITY_WPA2, "12345678").passphrase.equals("12345678"),
                "wpa2 passphrase kept");
        check(new NetworkProfile("ssid", NetworkProfile.SECURITY_WPA3, "12345678").passphrase.equals("12345678"),
                "wpa3 passphrase kept");

        // Security is derived from the live scan result, never chosen by the user.
        equal(NetworkProfile.SECURITY_WPA2,
                NetworkProfile.securityFromCapabilities("[WPA2-PSK-CCMP][ESS]"), "scan wpa2");
        equal(NetworkProfile.SECURITY_WPA2,
                NetworkProfile.securityFromCapabilities("[WPA2-PSK-CCMP][WPA3-SAE-CCMP][ESS]"),
                "scan wpa2/wpa3 transition");
        equal(NetworkProfile.SECURITY_WPA3,
                NetworkProfile.securityFromCapabilities("[WPA3-SAE-CCMP][ESS]"), "scan wpa3");
        equal(NetworkProfile.SECURITY_OPEN,
                NetworkProfile.securityFromCapabilities("[ESS]"), "scan open");
        equal(-1, NetworkProfile.securityFromCapabilities("[WPA2-EAP-CCMP][ESS]"),
                "reject enterprise");
        equal(-1, NetworkProfile.securityFromCapabilities("[WEP][ESS]"), "reject wep");
        equal(-1, NetworkProfile.securityFromCapabilities("[RSN-OWE-CCMP][ESS]"), "reject owe");
        equal(-1, NetworkProfile.securityFromCapabilities("[WPA-PSK-TKIP][ESS]"), "reject wpa1");
        check(NetworkProfile.unsupportedReason("[WPA2-EAP-CCMP]").contains("企业级"),
                "enterprise reason is local");
        check(NetworkProfile.defaultCampus().sameAs(new NetworkProfile("ahu.portal",
                NetworkProfile.SECURITY_OPEN, "")), "same profile values");
        check(!NetworkProfile.defaultCampus().sameAs(new NetworkProfile("ahu.portal",
                NetworkProfile.SECURITY_WPA2, "12345678")), "different security is not same profile");
        System.out.println("NetworkProfile: " + assertions + " assertions passed; no network requests performed.");
    }

    private static void check(boolean condition, String label) { assertions++; if (!condition) throw new AssertionError(label); }
    private static void equal(Object wanted, Object actual, String label) { check(wanted.equals(actual), label + ": expected " + wanted + ", actual " + actual); }
    private static void reject(Runnable action, String label) {
        assertions++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(label);
    }
}
