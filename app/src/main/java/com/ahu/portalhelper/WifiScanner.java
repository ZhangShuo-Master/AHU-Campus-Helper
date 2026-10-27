package com.ahu.portalhelper;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the Wi-Fi networks the system itself has discovered.
 *
 * <p>The app never invents or accepts a typed SSID: every entry comes from
 * {@link WifiManager#getScanResults()}, the same data source the system Wi-Fi list uses. Results
 * are used only while the picker is open and are never stored or uploaded.
 *
 * <p>{@link WifiManager#startScan()} is only a hint. Several Android builds throttle or reject
 * direct scan requests, so the picker always shows the cached results first and refreshes.
 */
public final class WifiScanner {
    /** One visible network, deduplicated by SSID. */
    public static final class Nearby {
        public final String ssid;
        public final int level;
        public final int security;

        Nearby(String ssid, int level, int security) {
            this.ssid = ssid;
            this.level = level;
            this.security = security;
        }

        public boolean supported() {
            return security >= 0;
        }

        public String securityLabel() {
            if (security < 0) return "不支持的加密方式";
            switch (security) {
                case NetworkProfile.SECURITY_WPA2: return "WPA2";
                case NetworkProfile.SECURITY_WPA3: return "WPA3";
                default: return "开放网络";
            }
        }

        /** 0–4 bars, derived from the reported signal level. */
        public int bars() {
            if (level >= -55) return 4;
            if (level >= -67) return 3;
            if (level >= -78) return 2;
            if (level >= -88) return 1;
            return 0;
        }
    }

    private final Context context;
    private final WifiManager wifiManager;

    public WifiScanner(Context context) {
        this.context = context.getApplicationContext();
        wifiManager = (WifiManager) this.context.getSystemService(Context.WIFI_SERVICE);
    }

    /** Scanning needs foreground location on every supported Android version. */
    public boolean hasPermission() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** True when the app can request a specific network through the system. */
    public static boolean supportsSuggestions() {
        return Build.VERSION.SDK_INT >= 29;
    }

    public boolean wifiEnabled() {
        try {
            return wifiManager != null && wifiManager.isWifiEnabled();
        } catch (RuntimeException error) {
            return false;
        }
    }

    /** Asks the system to refresh its scan cache. Failure is not fatal: cached results remain. */
    public boolean requestRefresh() {
        try {
            return wifiManager != null && wifiManager.startScan();
        } catch (RuntimeException error) {
            return false;
        }
    }

    /**
     * Visible networks, strongest signal per SSID, sorted by signal.
     *
     * <p>Hidden networks (empty SSID) and placeholder names are dropped, so every row corresponds to
     * a name the system list would also show.
     */
    @android.annotation.SuppressLint("MissingPermission")
    public List<Nearby> results() {
        if (!hasPermission()) return Collections.emptyList();
        List<ScanResult> raw;
        try {
            if (wifiManager == null) return Collections.emptyList();
            raw = wifiManager.getScanResults();
        } catch (RuntimeException error) {
            return Collections.emptyList();
        }
        if (raw == null || raw.isEmpty()) return Collections.emptyList();

        Map<String, Nearby> strongest = new LinkedHashMap<>();
        for (ScanResult result : raw) {
            if (result == null) continue;
            String ssid = result.SSID == null ? "" : result.SSID;
            if (ssid.isEmpty() || "<unknown ssid>".equals(ssid) || ssid.indexOf('\0') >= 0) continue;
            int security = NetworkProfile.securityFromCapabilities(result.capabilities);
            Nearby existing = strongest.get(ssid);
            if (existing == null) {
                strongest.put(ssid, new Nearby(ssid, result.level, security));
            } else {
                // Keep the strongest signal; prefer a supported row when duplicate BSSIDs disagree.
                int bestLevel = Math.max(existing.level, result.level);
                int bestSecurity = existing.security >= 0 ? existing.security : security;
                strongest.put(ssid, new Nearby(ssid, bestLevel, bestSecurity));
            }
        }
        List<Nearby> list = new ArrayList<>(strongest.values());
        Collections.sort(list, (left, right) -> Integer.compare(right.level, left.level));
        return list;
    }
}
