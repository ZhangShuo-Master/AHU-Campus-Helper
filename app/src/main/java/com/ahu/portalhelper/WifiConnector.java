package com.ahu.portalhelper;

import android.content.Context;
import android.content.Intent;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSuggestion;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Collections;

/** Observes system internet Wi-Fi, including captive portals. Never requests app-only local Wi-Fi. */
public final class WifiConnector {
    public interface Callback {
        void onConnected(Network network);
        void onConfirmationNeeded(boolean wifiEnabled);
        void onFailure(String message);
    }

    private final Context context;
    private final ConnectivityManager connectivity;
    private final WifiManager wifi;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ConnectionAttempt attempt = new ConnectionAttempt();
    private ConnectivityManager.NetworkCallback observer;

    public WifiConnector(Context context) {
        this.context = context.getApplicationContext();
        connectivity = (ConnectivityManager) this.context.getSystemService(Context.CONNECTIVITY_SERVICE);
        wifi = (WifiManager) this.context.getSystemService(Context.WIFI_SERVICE);
    }

    public boolean wifiEnabled() { return wifi != null && wifi.isWifiEnabled(); }

    public boolean locationEnabled() {
        LocationManager location = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (location == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return location.isLocationEnabled();
        return location.isProviderEnabled(LocationManager.GPS_PROVIDER)
                || location.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    public void connect(NetworkProfile profile, Callback callback) {
        close();
        long token = attempt.begin(profile.ssid);
        if (Build.VERSION.SDK_INT >= 31) {
            observer = new ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    acceptNetwork(network, caps, token, callback);
                }
            };
        } else {
            observer = new ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    acceptNetwork(network, caps, token, callback);
                }
            };
        }
        try {
            // INTERNET is present before validation on a real captive-portal Wi-Fi connection.
            connectivity.registerNetworkCallback(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), observer, handler);
            if (Build.VERSION.SDK_INT < 31) {
                Network connected = findConnected(profile.ssid);
                if (connected != null && attempt.accept(token, profile.ssid)) {
                    stopObserving();
                    callback.onConnected(connected);
                    return;
                }
            }
            if (Build.VERSION.SDK_INT >= 29 && wifi != null) {
                try { wifi.addNetworkSuggestions(Collections.singletonList(suggestion(profile))); }
                catch (RuntimeException ignored) { /* The explicit OS consent flow remains available. */ }
            }
            handler.postDelayed(() -> {
                if (attempt.isWaiting(token)) callback.onConfirmationNeeded(wifiEnabled());
            }, wifiEnabled() ? 3500 : 0);
            handler.postDelayed(() -> {
                if (!attempt.isWaiting(token)) return;
                close();
                callback.onFailure("连接等待超时。请确认所选网络在附近、Wi-Fi 已开启，并允许系统连接提示后重试。");
            }, 90000);
        } catch (RuntimeException error) {
            close();
            callback.onFailure("无法确认所选 Wi-Fi，请允许附近设备和精确定位权限，并开启系统定位后重试。");
        }
    }

    private void acceptNetwork(Network network, NetworkCapabilities caps, long token, Callback callback) {
        if (normalWifi(caps) && attempt.accept(token, ssid(caps))) {
            stopObserving();
            callback.onConnected(network);
        }
    }

    public Network findConnected(String expected) {
        try {
            for (Network network : connectivity.getAllNetworks()) {
                NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
                if (normalWifi(caps) && expected.equals(ssid(caps))) return network;
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    /**
     * UI badge helper only: never returns a Network or authorizes portal credential submission.
     * On Android 12+ synchronous NetworkCapabilities redacts SSID, so allow a single-Wi-Fi fallback
     * only when exactly one non-VPN Wi-Fi network exists and it has INTERNET capability.
     */
    public boolean isBadgeConnected(String expected) {
        if (expected == null || expected.isEmpty()) return false;
        if (findConnected(expected) != null) return true;
        if (Build.VERSION.SDK_INT < 31 || wifi == null) return false;
        try {
            int allWifiCount = 0;
            NetworkCapabilities singleInternetWifiCaps = null;
            for (Network network : connectivity.getAllNetworks()) {
                NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    allWifiCount++;
                    if (normalWifi(caps)) singleInternetWifiCaps = caps;
                }
            }
            if (allWifiCount == 1 && singleInternetWifiCaps != null
                    && ssid(singleInternetWifiCaps).isEmpty()) {
                return expected.equals(extractSsid(wifi.getConnectionInfo()));
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private boolean normalWifi(NetworkCapabilities caps) {
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private String ssid(NetworkCapabilities caps) {
        WifiInfo info = null;
        if (Build.VERSION.SDK_INT >= 29 && caps.getTransportInfo() instanceof WifiInfo) {
            info = (WifiInfo) caps.getTransportInfo();
        }
        // Older devices expose only one infrastructure Wi-Fi connection through WifiManager.
        if (info == null && Build.VERSION.SDK_INT < 31 && wifi != null) info = wifi.getConnectionInfo();
        return extractSsid(info);
    }

    private static String extractSsid(WifiInfo info) {
        if (info == null) return "";
        String value = info.getSSID();
        if (value == null || WifiManager.UNKNOWN_SSID.equals(value)) return "";
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        return value;
    }

    @android.annotation.TargetApi(29)
    private WifiNetworkSuggestion suggestion(NetworkProfile profile) {
        WifiNetworkSuggestion.Builder builder = new WifiNetworkSuggestion.Builder().setSsid(profile.ssid);
        if (profile.security == NetworkProfile.SECURITY_WPA2) builder.setWpa2Passphrase(profile.passphrase);
        if (profile.security == NetworkProfile.SECURITY_WPA3) builder.setWpa3Passphrase(profile.passphrase);
        return builder.build();
    }

    /** Android 11+ explicit save/connect consent, not the full Settings application. */
    @android.annotation.TargetApi(30)
    public Intent consentIntent(NetworkProfile profile) {
        ArrayList<WifiNetworkSuggestion> networks = new ArrayList<>();
        networks.add(suggestion(profile));
        return new Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, networks);
    }

    public void removeSuggestion(NetworkProfile profile) {
        if (Build.VERSION.SDK_INT < 29 || wifi == null || profile == null) return;
        try { wifi.removeNetworkSuggestions(Collections.singletonList(suggestion(profile))); }
        catch (RuntimeException ignored) { }
    }

    private void stopObserving() {
        handler.removeCallbacksAndMessages(null);
        ConnectivityManager.NetworkCallback old = observer;
        observer = null;
        if (old != null) {
            try { connectivity.unregisterNetworkCallback(old); }
            catch (RuntimeException ignored) { }
        }
    }

    public void close() { attempt.cancel(); stopObserving(); }
}
