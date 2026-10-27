package com.ahu.portalhelper;

import java.nio.charset.StandardCharsets;

/**
 * One Wi-Fi network the app may connect to.
 *
 * <p>The SSID always comes from a scan result shown inside the app; the security type is derived
 * from the same scan result, so the user never types an SSID or picks an encryption mode.
 */
public final class NetworkProfile {
    public static final int SECURITY_OPEN = 0;
    public static final int SECURITY_WPA2 = 1;
    public static final int SECURITY_WPA3 = 2;

    public final String ssid;
    public final int security;
    public final String passphrase;

    public NetworkProfile(String ssid, int security, String passphrase) {
        if (ssid == null || ssid.trim().isEmpty()
                || ssid.getBytes(StandardCharsets.UTF_8).length > 32
                || ssid.indexOf('\n') >= 0 || ssid.indexOf('\r') >= 0 || ssid.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Wi-Fi 名称不能为空、不能超过 32 字节，也不能包含换行");
        }
        if (security != SECURITY_OPEN && security != SECURITY_WPA2 && security != SECURITY_WPA3) {
            throw new IllegalArgumentException("不支持的 Wi-Fi 加密方式");
        }
        String secret = passphrase == null ? "" : passphrase;
        if (security == SECURITY_OPEN) {
            secret = "";
        } else {
            int length = secret.getBytes(StandardCharsets.UTF_8).length;
            if (length < 8 || length > 63) {
                throw new IllegalArgumentException("Wi-Fi 密码应为 8–63 个字符");
            }
            if (!secret.matches("[ -~]{8,63}")) {
                throw new IllegalArgumentException("Wi-Fi 密码须为 8–63 位可打印 ASCII 字符");
            }
        }
        this.ssid = ssid;
        this.security = security;
        this.passphrase = secret;
    }

    public static NetworkProfile defaultCampus() {
        return new NetworkProfile("ahu.portal", SECURITY_OPEN, "");
    }

    /** Open network profile for a scanned SSID that needs no password. */
    public static NetworkProfile open(String ssid) {
        return new NetworkProfile(ssid, SECURITY_OPEN, "");
    }

    public String securityLabel() {
        switch (security) {
            case SECURITY_WPA2: return "WPA2";
            case SECURITY_WPA3: return "WPA3";
            default: return "开放网络";
        }
    }

    public boolean needsPassphrase() {
        return security != SECURITY_OPEN;
    }

    /**
     * Maps capabilities reported by a scan result to a supported security type.
     *
     * @return {@link #SECURITY_OPEN}, {@link #SECURITY_WPA2}, {@link #SECURITY_WPA3},
     *         or -1 when the network uses a scheme this app cannot join (WEP, WPA, 802.1X, OWE…).
     */
    public static int securityFromCapabilities(String capabilities) {
        if (capabilities == null || capabilities.isEmpty()) return -1;
        String caps = capabilities.toUpperCase(java.util.Locale.ROOT);
        if (caps.contains("WEP") || caps.contains("EAP") || caps.contains("SUITE_B_192")
                || caps.contains("OWE") || caps.contains("WAPI")) {
            return -1;
        }
        boolean sae = caps.contains("SAE");
        boolean psk = caps.contains("PSK");
        boolean rsn = caps.contains("RSN") || caps.contains("WPA2");
        // A capabilities string that only mentions WPA (no RSN/WPA2/SAE) is legacy WPA1/TKIP.
        if (!rsn && !sae && caps.contains("WPA")) return -1;
        // WPA2/WPA3 transition networks advertise both SAE and PSK; a WPA2 passphrase works there.
        if (sae && psk) return SECURITY_WPA2;
        if (sae) return SECURITY_WPA3;
        if (rsn && psk) return SECURITY_WPA2;
        if (rsn || psk) return -1;
        return caps.matches("(?:\\[(?:ESS|WPS)\\])+") ? SECURITY_OPEN : -1;
    }

    /** Compares values without exposing the passphrase in logs or UI. */
    public boolean sameAs(NetworkProfile other) {
        return other != null && ssid.equals(other.ssid) && security == other.security
                && passphrase.equals(other.passphrase);
    }
}
