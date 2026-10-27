package com.ahu.portalhelper;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSuggestion;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.Collections;

/** Requests one user-selected Wi-Fi through the Android 10+ system network dialog. */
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
        Context application = context.getApplicationContext();
        connectivity = (ConnectivityManager) application.getSystemService(Context.CONNECTIVITY_SERVICE);
        wifiManager = (WifiManager) application.getSystemService(Context.WIFI_SERVICE);
    }

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= 29;
    }

    /** Keeps the successful request registered until close(), so the system does not tear it down early. */
    public void connect(NetworkProfile profile, Callback callback) {
        if (!isSupported()) {
            callback.onFailure("此系统版本不支持应用内自动连接，请先手动连接 Wi-Fi。");
            return;
        }
        close();
        final ConnectivityManager.NetworkCallback requestCallback = new ConnectivityManager.NetworkCallback() {
            private boolean available;

            @Override public void onAvailable(Network network) {
                // Ignore callbacks from a request that close() or a newer connect() already replaced.
                if (activeCallback != this || available) return;
                available = true;
                // A suggestion lets the system keep using this network for internet after portal
                // login; the specifier is only the immediate, app-scoped connection request.
                callback.onAvailable(network, registerSuggestion(profile));
            }

            @Override public void onUnavailable() {
                if (activeCallback != this || available) return;
                release(this);
                callback.onFailure("未能连接目标 Wi-Fi。请确认网络在范围内、名称和密码正确，"
                        + "并在系统弹窗中允许连接；Android 10–12 还需开启系统定位。");
            }
        };
        try {
            WifiNetworkSpecifier.Builder specifier = new WifiNetworkSpecifier.Builder()
                    .setSsid(profile.ssid);
            if (profile.security == NetworkProfile.SECURITY_WPA2) {
                specifier.setWpa2Passphrase(profile.passphrase);
            } else if (profile.security == NetworkProfile.SECURITY_WPA3) {
                specifier.setWpa3Passphrase(profile.passphrase);
            }
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    // The portal is reachable before Android validates internet access.
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(specifier.build())
                    .build();
            activeCallback = requestCallback;
            connectivity.requestNetwork(request, requestCallback, mainHandler, CONNECT_TIMEOUT_MS);
        } catch (SecurityException error) {
            activeCallback = null;
            callback.onFailure("系统未允许应用连接 Wi-Fi。请授予附近设备或定位权限后重试，"
                    + "也可以在系统 Wi-Fi 设置中手动连接。");
        } catch (IllegalArgumentException error) {
            activeCallback = null;
            callback.onFailure("网络名称、加密方式或密码不符合系统要求，请检查认证网络设置。");
        } catch (RuntimeException error) {
            activeCallback = null;
            callback.onFailure("系统无法发起 Wi-Fi 连接。请打开系统 Wi-Fi 设置手动连接后重试。");
        }
    }

    /** Adds the network as a system suggestion so other apps can use it after authentication. */
    @android.annotation.TargetApi(29)
    private boolean registerSuggestion(NetworkProfile profile) {
        if (wifiManager == null) return false;
        try {
            int status = wifiManager.addNetworkSuggestions(
                    Collections.singletonList(buildSuggestion(profile)));
            return status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS
                    || status == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE;
        } catch (SecurityException error) {
            // Adds are optional for the current request; the specifier can still authenticate.
            return false;
        } catch (RuntimeException error) {
            return false;
        }
    }

    /** Removes the previous suggestion when the user changes or clears the saved network. */
    @android.annotation.TargetApi(29)
    public void removeSuggestion(NetworkProfile profile) {
        if (profile == null || wifiManager == null || !isSupported()) return;
        try {
            wifiManager.removeNetworkSuggestions(Collections.singletonList(buildSuggestion(profile)));
        } catch (RuntimeException ignored) {
            // The suggestion may never have been added or may already have been removed by the user.
        }
    }

    @android.annotation.TargetApi(29)
    private WifiNetworkSuggestion buildSuggestion(NetworkProfile profile) {
        WifiNetworkSuggestion.Builder builder = new WifiNetworkSuggestion.Builder()
                .setSsid(profile.ssid);
        if (profile.security == NetworkProfile.SECURITY_WPA2) {
            builder.setWpa2Passphrase(profile.passphrase);
        } else if (profile.security == NetworkProfile.SECURITY_WPA3) {
            builder.setWpa3Passphrase(profile.passphrase);
        }
        return builder.build();
    }

    private void release(ConnectivityManager.NetworkCallback callback) {
        if (activeCallback == callback) activeCallback = null;
        try { connectivity.unregisterNetworkCallback(callback); }
        catch (RuntimeException ignored) { /* Request may already have been released by the system. */ }
    }

    public void close() {
        ConnectivityManager.NetworkCallback callback = activeCallback;
        activeCallback = null;
        if (callback != null) {
            try { connectivity.unregisterNetworkCallback(callback); }
            catch (RuntimeException ignored) { /* Closing must not crash the activity. */ }
        }
    }
}
