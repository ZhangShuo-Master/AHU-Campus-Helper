package com.ahu.portalhelper;

import java.nio.charset.StandardCharsets;

/** The last Wi-Fi the user connected through the system picker. */
public final class NetworkProfile {
    public final String ssid;

    public NetworkProfile(String ssid) {
        if (ssid == null || ssid.trim().isEmpty()
                || ssid.getBytes(StandardCharsets.UTF_8).length > 32
                || ssid.indexOf('\n') >= 0 || ssid.indexOf('\r') >= 0 || ssid.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Wi-Fi 名称不能为空、不能超过 32 字节，也不能包含换行");
        }
        this.ssid = ssid;
    }

    public static NetworkProfile defaultCampus() {
        return new NetworkProfile("ahu.portal");
    }
}
