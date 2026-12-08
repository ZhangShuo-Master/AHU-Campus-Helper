import com.ahu.portalhelper.ConnectionAttempt;

public final class ConnectionAttemptTest {
    private static int count;
    public static void main(String[] args) {
        ConnectionAttempt gate = new ConnectionAttempt();
        long first = gate.begin("ahu.portal");
        check(!gate.accept(first, "home"), "other connected Wi-Fi cannot trigger credentials");
        check(!gate.accept(first, null), "redacted identity cannot trigger credentials");
        check(!gate.accept(first, "AHU.PORTAL"), "SSID matching is exact");
        check(gate.isWaiting(first), "wrong-network events leave attempt pending");
        check(gate.accept(first, "ahu.portal"), "matching target accepted");
        check(!gate.accept(first, "ahu.portal"), "repeated capabilities never submit twice");
        check(!gate.isWaiting(first), "timeout cannot fail an accepted connection");
        long second = gate.begin("campus-2");
        check(!gate.accept(first, "ahu.portal"), "late callback from older attempt ignored");
        gate.cancel();
        check(!gate.accept(second, "campus-2"), "cancelled request cannot authenticate");
        check(!gate.isWaiting(second), "cancel removes pending timeout eligibility");
        long third = gate.begin("campus-2");
        check(!gate.accept(second, "campus-2"), "retry uses fresh generation even for same SSID");
        check(gate.accept(third, "campus-2"), "retry can complete normally");
        System.out.println("ConnectionAttempt: " + count + " assertions passed; no network requests performed.");
    }
    private static void check(boolean ok, String label) { count++; if (!ok) throw new AssertionError(label); }
}
