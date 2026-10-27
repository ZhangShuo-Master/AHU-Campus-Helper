import com.ahu.portalhelper.NetworkProfile;

/** Pure JVM validation tests; no Android or network dependency. */
public final class NetworkProfileTest {
    private static int assertions;

    public static void main(String[] args) {
        NetworkProfile campus = NetworkProfile.defaultCampus();
        equal("ahu.portal", campus.ssid, "default campus ssid");
        check(new NetworkProfile("中文校园网SSID").ssid.equals("中文校园网SSID"), "unicode ssid kept");
        check(new NetworkProfile("  campus  ").ssid.equals("  campus  "), "ssid spaces preserved");
        check(new NetworkProfile("12345678901234567890123456789012").ssid.length() == 32,
                "32-byte ssid accepted");

        reject(() -> new NetworkProfile(""), "reject empty ssid");
        reject(() -> new NetworkProfile("   "), "reject blank ssid");
        reject(() -> new NetworkProfile(null), "reject null ssid");
        reject(() -> new NetworkProfile("line\nbreak"), "reject newline ssid");
        reject(() -> new NetworkProfile("a-very-long-network-name-beyond-32-bytes-limit"),
                "reject oversized ssid");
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
