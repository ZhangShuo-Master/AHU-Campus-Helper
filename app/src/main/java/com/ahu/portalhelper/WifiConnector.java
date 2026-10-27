package com.ahu.portalhelper;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.net.wifi.WifiNetworkSuggestion;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.Collections;
import java.util.List;

/**
 * Connects to the selected network from inside the app, without opening system Settings.
 *
 * <p>On Android 10+ a {@link WifiNetworkSpecifier} request asks the system to join one specific
 * SSID. The system shows its own connection prompt the first time (and whenever Wi-Fi is off it
 * asks to enable Wi-Fi), then remembers the approval and reconnects without further prompts.
 *
 * <p>The same network is also registered as a {@link WifiNetworkSuggestion} so the platform can
 * keep using it for other apps after the portal login succeeds.
 */
public final class WifiConnector {
    public interface Callback {
        void onAvailable(Network network, boolean suggestionReady);
        void onFailure(String message);
    }

    private static final int CONNECT_TIMEOUT_MS = 60_000;

    private final ConnectivityManager connectivity;
    private final WifiManager wifiManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback activeCallback;

    public WifiConnector(Context context) {
        Context app = context.getApplicationContext();
        connectivity = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        wifiManager = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
    }

    /** True when the in-app connection request is available (Android 10+). */
    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= 29;
    }

    public boolean wifiEnabled() {
        try {
            return wifiManager != null && wifiManager.isWifiEnabled();
        } catch (RuntimeException error) {
            return false;
        }
    }

    /**
     * Requests the saved network. The returned {@link Network} is the system object used for the
     * portal request, so the traffic never falls back to mobile data.
     */
    public void connect(NetworkProfile profile, Callback callback) {
        if (!isSupported()) {
            callback.onFailure("此系统版本不支持应用内自动连接，请在系统 Wi-Fi 设置中连接 "
                    + profile.ssid + " 后重试。");
            return;
        }
        close();
        // Register first: the system may join on its own once the network is in range.
        final boolean suggestionReady = registerSuggestion(profile);

        final WifiNetworkSpecifier specifier;
        try {
            WifiNetworkSpecifier.Builder builder = new WifiNetworkSpecifier.Builder()
                    .setSsid(profile.ssid);
            if (profile.security == NetworkProfile.SECURITY_WPA2) {
                builder.setWpa2Passphrase(profile.passphrase);
            } else if (profile.security == NetworkProfile.SECURITY_WPA3) {
                builder.setWpa3Passphrase(profile.passphrase);
            }
            specifier = builder.build();
        } catch (RuntimeException error) {
            callback.onFailure("无法为此网络创建连接请求，请重新选择网络。");
            return;
        }

        // A captive portal answers before the system validates internet access, so the request
        // must not require NET_CAPABILITY_INTERNET.
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build();

        final ConnectivityManager.NetworkCallback requestCallback = new ConnectivityManager.NetworkCallback() {
            private boolean available;

            @Override public void onAvailable(Network network) {
                // Ignore late callbacks from a request that close() or a newer connect() replaced.
                if (activeCallback != this || available) return;
                available = true;
                callback.onAvailable(network, suggestionReady);
            }

            @Override public void onUnavailable() {
                if (activeCallback != this) return;
                release(this);
                callback.onFailure("未能连接 " + profile.ssid + "。请确认网络在范围内、密码正确，"
                        + "并在系统提示中允许连接后重试。");
            }
        };

        activeCallback = requestCallback;
        try {
            connectivity.requestNetwork(request, requestCallback, mainHandler, CONNECT_TIMEOUT_MS);
        } catch (SecurityException error) {
            release(requestCallback);
            callback.onFailure("系统未允许应用连接 Wi-Fi。请在应用权限中允许“附近的设备”"
                    + "（Android 13 及以上）或定位（Android 10–12）后重试。");
        } catch (RuntimeException error) {
            release(requestCallback);
            callback.onFailure("无法发起 Wi-Fi 连接请求，请稍后重试。");
        }
    }

    /** Cancels the pending request and releases the callback. */
    public void close() {
        ConnectivityManager.NetworkCallback callback = activeCallback;
        activeCallback = null;
        if (callback != null) {
            try { connectivity.unregisterNetworkCallback(callback); }
            catch (RuntimeException ignored) { }
        }
    }

    /** Adds the network as a system suggestion so other apps can use it after authentication. */
    private boolean registerSuggestion(NetworkProfile profile) {
        if (!isSupported() || wifiManager == null) return false;
        try {
            WifiNetworkSuggestion.Builder builder = new WifiNetworkSuggestion.Builder()
                    .setSsid(profile.ssid);
            if (profile.security == NetworkProfile.SECURITY_WPA2) {
                builder.setWpa2Passphrase(profile.passphrase);
            } else if (profile.security == NetworkProfile.SECURITY_WPA3) {
                builder.setWpa3Passphrase(profile.passphrase);
            }
            int status = wifiManager.addNetworkSuggestions(
                    Collections.singletonList(builder.build()));
            return status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS;
        } catch (RuntimeException error) {
            return false;
        }
    }

    /** Removes a previous suggestion when the user switches or clears the saved network. */
    public void removeSuggestion(NetworkProfile profile) {
        if (!isSupported() || wifiManager == null || profile == null) return;
        try {
            WifiNetworkSuggestion.Builder builder = new WifiNetworkSuggestion.Builder()
                    .setSsid(profile.ssid);
            if (profile.security == NetworkProfile.SECURITY_WPA2) {
                builder.setWpa2Passphrase(profile.passphrase);
            } else if (profile.security == NetworkProfile.SECURITY_WPA3) {
                builder.setWpa3Passphrase(profile.passphrase);
            }
            List<WifiNetworkSuggestion> list = Collections.singletonList(builder.build());
            wifiManager.removeNetworkSuggestions(list);
        } catch (RuntimeException ignored) {
            // Nothing to clean up; suggestions are also dropped when the app is uninstalled.
        }
    }

    private void release(ConnectivityManager.NetworkCallback callback) {
        if (activeCallback == callback) activeCallback = null;
        try { connectivity.unregisterNetworkCallback(callback); }
        catch (RuntimeException ignored) { }
    }
}
