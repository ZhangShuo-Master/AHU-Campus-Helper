package com.ahu.portalhelper;

import android.content.Context;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read-only adapter over the phone's Wi-Fi scan results. Only real, visible networks are listed. */
public final class WifiScanner {
    public static final class Nearby {
        public final String ssid;
        /** One of NetworkProfile.SECURITY_*, or -1 when the encryption is unsupported. */
        public final int security;
        public final int level;
        public final String unsupportedReason;

        private Nearby(String ssid, int security, int level, String reason) {
            this.ssid = ssid;
            this.security = security;
            this.level = level;
            this.unsupportedReason = reason;
        }

        public boolean supported() {
            return security >= 0;
        }
    }

    private final WifiManager wifiManager;

    public WifiScanner(Context context) {
        wifiManager = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
    }

    /** Returns false when the platform throttles or rejects the scan; cached results are still read. */
    public boolean startScan() {
        if (wifiManager == null) return false;
        try {
            return wifiManager.startScan();
        } catch (RuntimeException error) {
            return false;
        }
    }

    /** Caller has already obtained foreground location; SecurityException is handled below. */
    @android.annotation.SuppressLint("MissingPermission")
    public List<Nearby> results() {
        List<ScanResult> raw;
        try {
            if (wifiManager == null) return Collections.emptyList();
            raw = wifiManager.getScanResults();
        } catch (RuntimeException error) {
            return Collections.emptyList();
        }
        if (raw == null) return Collections.emptyList();
        Map<String, Nearby> strongest = new LinkedHashMap<>();
        for (ScanResult result : raw) {
            if (result == null || result.SSID == null || result.SSID.isEmpty()) continue;
            int security = NetworkProfile.securityFromCapabilities(result.capabilities);
            String reason = security < 0 ? NetworkProfile.unsupportedReason(result.capabilities) : "";
            Nearby candidate = new Nearby(result.SSID, security, result.level, reason);
            Nearby current = strongest.get(result.SSID);
            if (current == null || better(candidate, current)) strongest.put(result.SSID, candidate);
        }
        List<Nearby> networks = new ArrayList<>(strongest.values());
        networks.sort(Comparator.comparingInt((Nearby network) -> network.level).reversed()
                .thenComparing(network -> network.ssid));
        return networks;
    }

    private static boolean better(Nearby candidate, Nearby current) {
        if (candidate.supported() != current.supported()) return candidate.supported();
        return candidate.level > current.level;
    }

    public static String securityLabel(int security) {
        switch (security) {
            case NetworkProfile.SECURITY_WPA2: return "WPA2";
            case NetworkProfile.SECURITY_WPA3: return "WPA3";
            case NetworkProfile.SECURITY_OPEN: return "开放";
            default: return "不支持";
        }
    }

    public static String signalLabel(int level) {
        if (level >= -55) return "信号强";
        if (level >= -70) return "信号中";
        if (level >= -80) return "信号弱";
        return "信号很弱";
    }
}
