package com.ahu.portalhelper;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Last Wi-Fi selected for authentication. Kept free of Android APIs for offline tests. */
public final class NetworkProfile {
    public static final int SECURITY_OPEN = 0;
    public static final int SECURITY_WPA2 = 1;
    public static final int SECURITY_WPA3 = 2;

    public final String ssid;
    public final int security;
    /** Empty for open networks. Never include this value in logs or history. */
    public final String passphrase;

    public NetworkProfile(String ssid, int security, String passphrase) {
        if (ssid == null || ssid.trim().isEmpty()
                || ssid.getBytes(StandardCharsets.UTF_8).length > 32
                || ssid.indexOf('\n') >= 0 || ssid.indexOf('\r') >= 0 || ssid.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Wi-Fi 名称不能为空、不能超过 32 字节，也不能包含换行");
        }
        if (security != SECURITY_OPEN && security != SECURITY_WPA2 && security != SECURITY_WPA3) {
            throw new IllegalArgumentException("暂不支持此 Wi-Fi 加密方式");
        }
        String secret = passphrase == null ? "" : passphrase;
        if (security == SECURITY_OPEN) {
            secret = "";
        } else if (secret.length() < 8 || secret.length() > 63) {
            throw new IllegalArgumentException("WPA2/WPA3 密码须为 8 至 63 个字符");
        }
        this.ssid = ssid;
        this.security = security;
        this.passphrase = secret;
    }

    public static NetworkProfile defaultCampus() {
        return new NetworkProfile("ahu.portal", SECURITY_OPEN, "");
    }

    /** Maps a scan-result capability string to a supported security type, or -1 if unsupported. */
    public static int securityFromCapabilities(String capabilities) {
        if (capabilities == null || capabilities.trim().isEmpty()) return SECURITY_OPEN;
        String caps = capabilities.toUpperCase(Locale.ROOT);
        if (caps.contains("EAP") || caps.contains("IEEE8021X") || caps.contains("WEP")
                || caps.contains("OWE") || caps.contains("WAPI")) {
            return -1;
        }
        if (caps.contains("SAE") || caps.contains("WPA3")) {
            // WPA2/WPA3 transition networks are most compatible through WPA2-PSK.
            return caps.contains("WPA2") || caps.contains("PSK")
                    ? SECURITY_WPA2 : SECURITY_WPA3;
        }
        if (caps.contains("WPA2") || caps.contains("RSN")) {
            return SECURITY_WPA2;
        }
        if (caps.contains("WPA")) return -1;
        if (caps.contains("PSK")) return SECURITY_WPA2;
        return SECURITY_OPEN;
    }

    /** Fixed local reason for an unsupported scan result; never includes server or scan text. */
    public static String unsupportedReason(String capabilities) {
        String caps = capabilities == null ? "" : capabilities.toUpperCase(Locale.ROOT);
        if (caps.contains("EAP") || caps.contains("IEEE8021X")) return "企业级认证暂不支持";
        if (caps.contains("WEP")) return "WEP 加密暂不支持";
        if (caps.contains("OWE")) return "增强开放网络暂不支持";
        if (caps.contains("WAPI")) return "WAPI 加密暂不支持";
        return "该网络加密方式暂不支持";
    }

    /** Compares values without exposing the passphrase in logs or UI. */
    public boolean sameAs(NetworkProfile other) {
        return other != null && ssid.equals(other.ssid) && security == other.security
                && passphrase.equals(other.passphrase);
    }

    public String securityLabel() {
        switch (security) {
            case SECURITY_WPA2: return "WPA2 个人版";
            case SECURITY_WPA3: return "WPA3 个人版";
            default: return "开放网络";
        }
    }
}
