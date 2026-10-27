package com.ahu.portalhelper;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.location.LocationManager;
import android.net.Network;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int REQUEST_WIFI_CONNECT = 41;
    private static final int REQUEST_WIFI_SCAN = 42;
    private static final int INK = Color.rgb(32, 36, 60);
    private static final int GREEN = Color.rgb(79, 70, 229);
    private static final int MUTED = Color.rgb(106, 113, 134);
    private static final int BG = Color.rgb(246, 247, 251);
    private static final int PALE = Color.rgb(239, 238, 255);
    private static final int SUCCESS = Color.rgb(22, 125, 101);
    private static final int WARNING = Color.rgb(167, 96, 29);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private LocalStore store;
    private PortalClient client;
    private WifiConnector wifiConnector;
    private WifiScanner wifiScanner;
    private TextView statusTitle, statusBody, accountSummary, networkSummary, networkBadge, networkTarget;
    private Button loginButton;
    private View accountButton, networkButton, settingsButton, historyButton, wifiButton;
    private SignalView signalView;
    private NetworkProfile networkProfile;
    private boolean networkProfileSaved;
    private boolean networkProfileUnreadable;
    private boolean busy;
    private boolean accountSaved;
    private boolean resultShown;
    private boolean pendingShowNetwork;
    private String busyText = "正在认证…";
    private LocalStore.Account pendingAccount;
    private ConnectionSettings pendingSettings;
    private NetworkProfile pendingProfile;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        store = new LocalStore(this);
        client = new PortalClient(this);
        wifiConnector = new WifiConnector(this);
        wifiScanner = new WifiScanner(this);
        buildScreen();
        refreshNetworkProfile();
        refreshAccount();
    }

    private void buildScreen() {
        boolean roomyText = getResources().getConfiguration().fontScale > 1.3f
                || getResources().getConfiguration().screenWidthDp < 360;
        LinearLayout shell = column();
        shell.setBackgroundColor(BG);
        shell.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = column();
        page.setPadding(dp(22), dp(20), dp(22), dp(20));
        scroll.addView(page);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        setContentView(shell);
        shell.requestApplyInsets();

        LinearLayout brand = row();
        UiIcon brandIcon = new UiIcon(this, "wifi", Color.WHITE);
        brandIcon.setPadding(dp(10), dp(10), dp(10), dp(10));
        brandIcon.setBackground(gradient());
        brand.addView(brandIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout brandText = column();
        add(brandText, label("校园网助手", 20, INK, true), 0);
        TextView subtitle = label("AHU  ·  让连接更简单", 11, MUTED, false);
        subtitle.setLetterSpacing(0.04f);
        add(brandText, subtitle, 3);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(0, -2, 1);
        brandParams.setMarginStart(dp(12));
        brand.addView(brandText, brandParams);
        TextView localTag = label("本地版", 11, GREEN, true);
        localTag.setPadding(dp(10), dp(6), dp(10), dp(6));
        localTag.setBackground(shape(PALE, 20));
        brand.addView(localTag);
        add(page, brand, 0);

        add(page, label("回到校园，轻点即连", 24, INK, true), 28);
        add(page, label("连接校园 Wi-Fi，剩下的交给我们。", 13, MUTED, false), 6);

        LinearLayout connection = card(Color.WHITE);
        LinearLayout connectionTop = row();
        if (roomyText) {
            connectionTop.setOrientation(LinearLayout.VERTICAL);
            connectionTop.setGravity(Gravity.START);
        }
        networkBadge = label("●  等待 Wi-Fi", 11, MUTED, true);
        networkBadge.setPadding(dp(10), dp(6), dp(10), dp(6));
        networkBadge.setBackground(shape(BG, 20));
        connectionTop.addView(networkBadge);
        networkTarget = label("ahu.portal", 12, MUTED, false);
        networkTarget.setGravity(roomyText ? Gravity.START : Gravity.END);
        networkTarget.setSingleLine(true);
        networkTarget.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams targetParams = new LinearLayout.LayoutParams(roomyText ? -1 : 0,
                -2, roomyText ? 0 : 1);
        if (roomyText) targetParams.topMargin = dp(8);
        connectionTop.addView(networkTarget, targetParams);
        add(connection, connectionTop, 0);
        signalView = new SignalView(this);
        LinearLayout.LayoutParams signalParams = new LinearLayout.LayoutParams(-1, dp(116));
        signalParams.topMargin = dp(10);
        connection.addView(signalView, signalParams);
        statusTitle = label("准备连接", 23, INK, true);
        statusTitle.setGravity(Gravity.CENTER);
        statusTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(connection, statusTitle, 0);
        statusBody = label("首次使用，请先保存你的校园网账号。", 13, MUTED, false);
        statusBody.setGravity(Gravity.CENTER);
        statusBody.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusBody.setMinHeight(dp(42));
        add(connection, statusBody, 9);
        loginButton = button("一键认证", true);
        loginButton.setTextSize(16);
        loginButton.setMinHeight(dp(56));
        loginButton.setOnClickListener(view -> startLogin());
        add(connection, loginButton, 18);
        Button wifiAction = button("系统 Wi-Fi 设置  ›", false);
        wifiAction.setTextSize(12);
        wifiAction.setTextColor(MUTED);
        wifiAction.setBackground(ripple(Color.TRANSPARENT, 14));
        wifiAction.setMinHeight(dp(48));
        wifiButton = wifiAction;
        wifiButton.setOnClickListener(view -> openWifi());
        add(connection, wifiButton, 2);
        add(page, connection, 20);

        LinearLayout accountCard = row();
        accountCard.setPadding(dp(16), dp(17), dp(16), dp(17));
        accountCard.setBackground(ripple(Color.WHITE, 22));
        accountCard.addView(iconTile("account"), new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout accountText = column();
        add(accountText, label("校园网账号", 14, INK, true), 0);
        accountSummary = label("添加账号，开启一键认证", 12, MUTED, false);
        add(accountText, accountSummary, 5);
        LinearLayout.LayoutParams accountParams = new LinearLayout.LayoutParams(0, -2, 1);
        accountParams.setMarginStart(dp(12));
        accountCard.addView(accountText, accountParams);
        accountCard.addView(new UiIcon(this, "arrow", MUTED), new LinearLayout.LayoutParams(dp(18), dp(18)));
        accountButton = accountCard;
        accountButton.setFocusable(true);
        accountButton.setOnClickListener(view -> showAccount());
        add(page, accountCard, 14);

        LinearLayout networkCard = row();
        networkCard.setPadding(dp(16), dp(17), dp(16), dp(17));
        networkCard.setBackground(ripple(Color.WHITE, 22));
        networkCard.addView(iconTile("wifi"), new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout networkText = column();
        add(networkText, label("认证网络", 14, INK, true), 0);
        networkSummary = label("ahu.portal  ·  开放网络", 12, MUTED, false);
        add(networkText, networkSummary, 5);
        LinearLayout.LayoutParams networkParams = new LinearLayout.LayoutParams(0, -2, 1);
        networkParams.setMarginStart(dp(12));
        networkCard.addView(networkText, networkParams);
        networkCard.addView(new UiIcon(this, "arrow", MUTED), new LinearLayout.LayoutParams(dp(18), dp(18)));
        networkButton = networkCard;
        networkButton.setFocusable(true);
        networkButton.setOnClickListener(view -> showNetwork());
        add(page, networkCard, 12);

        LinearLayout actions = row();
        if (roomyText) actions.setOrientation(LinearLayout.VERTICAL);
        actions.setBaselineAligned(false);
        historyButton = actionCard("history", "连接记录", "每次连接，都有迹可循");
        historyButton.setOnClickListener(view -> showHistory());
        settingsButton = actionCard("settings", "连接设置", "端口与请求超时");
        settingsButton.setOnClickListener(view -> showSettings());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(roomyText ? -1 : 0,
                roomyText ? -2 : -1, roomyText ? 0 : 1);
        actions.addView(historyButton, half);
        LinearLayout.LayoutParams halfRight = new LinearLayout.LayoutParams(roomyText ? -1 : 0,
                roomyText ? -2 : -1, roomyText ? 0 : 1);
        if (roomyText) halfRight.topMargin = dp(12);
        else halfRight.setMarginStart(dp(12));
        actions.addView(settingsButton, halfRight);
        add(page, actions, 12);

        TextView privacy = label("本机加密保存  ·  仅向学校认证", 11, MUTED, false);
        privacy.setGravity(Gravity.CENTER);
        add(page, privacy, 22);
        Button about = button("隐私与使用说明   ·   v0.3.1", false);
        about.setTextSize(11);
        about.setTextColor(MUTED);
        about.setBackground(ripple(Color.TRANSPARENT, 12));
        about.setMinHeight(dp(48));
        about.setOnClickListener(view -> showPrivacy());
        add(page, about, 0);
    }

    @Override protected void onResume() {
        super.onResume();
        if (client != null && !busy) updateNetwork();
    }

    private void refreshAccount() {
        try {
            LocalStore.Account account = store.loadAccount();
            accountSaved = account != null;
            accountSummary.setText(accountSaved ? mask(account.username) + "  ·  已加密保存" : "添加账号，开启一键认证");
            accountButton.setContentDescription(accountSaved ? "校园网账号，修改或删除已保存账号" : "校园网账号，添加账号");
        } catch (IOException error) {
            accountSaved = false;
            accountSummary.setText("账号数据无法解密，请在账号设置中处理");
            setStatus("账号需要处理", "原数据已保留。可在账号设置中清除后重新填写。", true);
        }
        updateNetwork();
    }

    private void updateNetwork() {
        boolean wifi = client.findWifi() != null;
        boolean autoConnect = WifiConnector.isSupported();
        networkBadge.setText(wifi ? "●  Wi-Fi 已连接" : autoConnect ? "○  将自动连接" : "○  等待 Wi-Fi");
        networkBadge.setTextColor(wifi ? SUCCESS : MUTED);
        networkBadge.setBackground(shape(wifi ? Color.rgb(233, 247, 241) : BG, 20));
        if (!resultShown && !busy) {
            if (networkProfileUnreadable) {
                setStatus("网络配置需要处理", "原配置已保留。请在认证网络中清除后重新设置。", true);
            } else if (!accountSaved) {
                setStatus("先保存账号", "只需填写一次，之后点击一键认证即可连接网络并登录。", false);
            } else if (!networkProfileSaved) {
                setStatus("先选择认证网络", "点击“认证网络”，从手机当前搜索到的附近 Wi-Fi 中选择。", false);
            } else if (!autoConnect) {
                setStatus(wifi ? "准备就绪" : "等待校园 Wi-Fi",
                        wifi ? "已连接 Wi-Fi，点击下方按钮完成认证；如需换网请用系统设置。"
                                : "此系统版本不支持应用内自动连接，请先连接 "
                                        + networkProfile.ssid + "，再点击一键认证。", false);
            } else {
                setStatus("准备就绪", "将自动连接 " + networkProfile.ssid
                        + " 并完成认证；首次连接需允许系统弹窗。", false);
            }
        }
        loginButton.setText(accountSaved ? "一键认证" : "填写账号，开始使用");
    }

    private void startLogin() {
        if (busy) return;
        if (!accountSaved) { showAccount(); return; }
        if (networkProfileUnreadable) { showNetwork(); return; }
        if (!networkProfileSaved) {
            setStatus("先选择认证网络", "点击“认证网络”，从手机当前搜索到的附近 Wi-Fi 中选择。", true);
            showNetwork();
            return;
        }
        final LocalStore.Account account;
        final ConnectionSettings settings;
        try {
            account = store.loadAccount();
            settings = ConnectionSettings.load(this);
        } catch (IOException error) {
            setStatus("设置读取失败", "请检查账号和连接设置；原数据已保留。", true);
            return;
        }
        if (account == null) { showAccount(); return; }
        if (!WifiConnector.isSupported()) {
            Network wifi = client.findWifi();
            if (wifi == null) {
                setStatus("还没有连接 Wi-Fi", "此系统版本不支持应用内自动连接。请先连接 "
                        + networkProfile.ssid + "，再进行认证。", true);
                openWifi();
                return;
            }
            busyText = "正在认证…";
            setBusy(true);
            runLogin(account, settings, wifi, null, false, true);
            return;
        }
        busyText = "正在连接…";
        setBusy(true);
        continueLogin(account, settings, networkProfile);
    }

    private void continueLogin(LocalStore.Account account, ConnectionSettings settings, NetworkProfile profile) {
        String[] missingPermissions = requiredWifiPermissions();
        if (missingPermissions != null) {
            pendingAccount = account;
            pendingSettings = settings;
            pendingProfile = profile;
            setStatus("正在准备网络", "请允许系统弹出的 Wi-Fi 连接权限，用于连接 " + profile.ssid + "。", false);
            requestPermissions(missingPermissions, REQUEST_WIFI_CONNECT);
            return;
        }
        setStatus("正在连接 Wi-Fi…", "目标：" + profile.ssid
                + "。如系统弹出连接确认，请选择该网络。", false);
        wifiConnector.connect(profile, new WifiConnector.Callback() {
            @Override public void onAvailable(Network network, boolean suggestionReady) {
                if (isDestroyed() || isFinishing()) return;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || !busy) return;
                    busyText = "正在认证…";
                    loginButton.setText(busyText);
                    runLogin(account, settings, network, profile, true, suggestionReady);
                });
            }

            @Override public void onFailure(String message) {
                if (isDestroyed() || isFinishing()) return;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || !busy) return;
                    finishConnectionFailure(message);
                });
            }
        });
    }

    /** Returns the runtime permissions still missing for a system Wi-Fi request, or null. */
    private String[] requiredWifiPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
                    == PackageManager.PERMISSION_GRANTED
                    ? null : new String[] {Manifest.permission.NEARBY_WIFI_DEVICES};
        }
        if (Build.VERSION.SDK_INT >= 29) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED) return null;
            // Android 12 offers an approximate-only choice; the system Wi-Fi request needs precise.
            return new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION};
        }
        return null;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_WIFI_SCAN) {
            boolean show = pendingShowNetwork;
            pendingShowNetwork = false;
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED) {
                if (show) openNetworkPicker();
            } else {
                showScanPermissionDenied();
            }
            return;
        }
        if (requestCode != REQUEST_WIFI_CONNECT) return;
        final LocalStore.Account account = pendingAccount;
        final ConnectionSettings settings = pendingSettings;
        final NetworkProfile profile = pendingProfile;
        pendingAccount = null;
        pendingSettings = null;
        pendingProfile = null;
        if (account == null || settings == null || profile == null) return;
        String required = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.NEARBY_WIFI_DEVICES : Manifest.permission.ACCESS_FINE_LOCATION;
        if (permissionGranted(permissions, results, required)) {
            continueLogin(account, settings, profile);
            return;
        }
        // Keep the original manual flow usable when the user declines auto connect.
        Network wifi = client.findWifi();
        if (wifi != null) {
            toast("未授予自动连接权限，将使用当前已连接的 Wi-Fi 认证。");
            busyText = "正在认证…";
            loginButton.setText(busyText);
            runLogin(account, settings, wifi, null, false, true);
            return;
        }
        setBusy(false);
        setStatus("无法自动连接", "未获得系统 Wi-Fi 连接权限。请手动连接 " + profile.ssid
                + " 后重试，或在系统设置中授予权限。", true);
    }

    private boolean permissionGranted(String[] permissions, int[] results, String name) {
        for (int index = 0; index < permissions.length && index < results.length; index++) {
            if (name.equals(permissions[index])) return results[index] == PackageManager.PERMISSION_GRANTED;
        }
        return false;
    }

    private void finishConnectionFailure(String message) {
        executor.execute(() -> {
            boolean historySaved = true;
            try { store.addHistory(message); }
            catch (IOException error) { historySaved = false; }
            final String resultMessage = message + (historySaved ? "" : "\n本地记录保存失败，原记录未覆盖。");
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                setBusy(false);
                setStatus("Wi-Fi 连接未完成", resultMessage, true);
            });
        });
    }

    private void runLogin(LocalStore.Account account, ConnectionSettings settings, Network wifi,
                          NetworkProfile profile, boolean rememberNetwork, boolean suggestionReady) {
        if (profile != null) {
            setStatus("正在认证…", "已连接 " + profile.ssid + "，正在通过 Wi-Fi 联系学校服务器，请稍候。", false);
        } else {
            setStatus("正在认证…", "正在通过 Wi-Fi 联系学校服务器，请稍候。", false);
        }
        executor.execute(() -> {
            boolean success = false;
            boolean alreadyOnline = false;
            boolean networkSaved = true;
            String message;
            if (rememberNetwork && profile != null) {
                // Record the connected network as the default for the next one-tap login.
                try { store.saveNetwork(profile); }
                catch (IOException error) { networkSaved = false; }
            }
            try {
                PortalProtocol.Result result = client.login(account, settings, wifi);
                message = result.message;
                alreadyOnline = result.alreadyOnline;
                success = true;
            } catch (PortalClient.UserFacingException error) {
                message = error.getMessage();
            } catch (Exception error) {
                // Never display/log raw networking exceptions: a GET URL may contain a password.
                message = "连接未完成。请确认已连接 " + (profile != null ? profile.ssid : "校园 Wi-Fi")
                        + "，或稍后使用网页登录。";
            }
            boolean historySaved = true;
            try { store.addHistory(message); }
            catch (IOException error) { historySaved = false; }
            StringBuilder builder = new StringBuilder(message);
            if (!suggestionReady) builder.append("\n系统未允许保存此 Wi-Fi 供其他应用使用，"
                    + "认证可能只对本应用生效；可在系统 Wi-Fi 设置中连接一次。");
            if (!networkSaved) builder.append("\n上次网络保存失败，下次可能无法自动连接。");
            if (!historySaved) builder.append("\n本地记录保存失败，原记录未覆盖。");
            final String resultMessage = builder.toString();
            final boolean resultSuccess = success;
            final boolean resultAlreadyOnline = alreadyOnline;
            final NetworkProfile usedProfile = profile;
            final boolean profileSaved = networkSaved;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (usedProfile != null && profileSaved) {
                    networkProfile = usedProfile;
                    networkProfileUnreadable = false;
                    updateNetworkProfileViews();
                }
                setBusy(false);
                setStatus(resultSuccess ? (resultAlreadyOnline ? "当前设备已认证" : "学校认证已通过")
                        : "本次认证未完成", resultMessage, true);
            });
        });
    }

    private void setBusy(boolean value) {
        busy = value;
        loginButton.setEnabled(!value);
        accountButton.setEnabled(!value);
        networkButton.setEnabled(!value);
        settingsButton.setEnabled(!value);
        historyButton.setEnabled(!value);
        wifiButton.setEnabled(!value);
        loginButton.setAlpha(value ? 0.65f : 1f);
        for (View action : new View[] {accountButton, networkButton, settingsButton, historyButton, wifiButton}) {
            action.setAlpha(value ? 0.45f : 1f);
        }
        if (value) loginButton.setText(busyText);
        else loginButton.setText(accountSaved ? "一键认证" : "填写账号，开始使用");
    }

    private void setStatus(String title, String body, boolean remember) {
        statusTitle.setText(title);
        statusBody.setText(body);
        resultShown = remember;
        boolean success = "当前设备已认证".equals(title) || "学校认证已通过".equals(title);
        int visualState = busy ? 1 : success ? 2 : remember ? 3 : 0;
        signalView.setState(visualState);
        statusTitle.setTextColor(success ? SUCCESS : visualState == 3 ? WARNING : INK);
    }

    private void refreshNetworkProfile() {
        try {
            NetworkProfile saved = store.loadNetwork();
            networkProfileSaved = saved != null;
            networkProfile = saved != null ? saved : NetworkProfile.defaultCampus();
            networkProfileUnreadable = false;
        } catch (IOException error) {
            networkProfileSaved = false;
            networkProfile = NetworkProfile.defaultCampus();
            networkProfileUnreadable = true;
        }
        updateNetworkProfileViews();
        updateNetwork();
    }

    private void updateNetworkProfileViews() {
        if (networkTarget != null) {
            networkTarget.setText(networkProfileSaved ? networkProfile.ssid : "未选择网络");
        }
        if (networkSummary != null) {
            networkSummary.setText(networkProfileUnreadable ? "配置无法解密，请清除后重设"
                    : networkProfileSaved
                            ? networkProfile.ssid + "  ·  " + networkProfile.securityLabel()
                            : "从附近搜索到的 Wi-Fi 中选择");
            networkSummary.setTextColor(networkProfileUnreadable ? WARNING : MUTED);
        }
        if (networkButton != null) networkButton.setContentDescription(
                networkProfileUnreadable ? "认证网络，原配置无法读取，点按清除后重新设置"
                        : networkProfileSaved
                                ? "认证网络，当前目标 " + networkProfile.ssid + "，点按切换"
                                : "认证网络，尚未选择，点按打开附近网络列表");
    }

    @android.annotation.SuppressLint("SetTextI18n")
    private void showNetwork() {
        if (networkProfileUnreadable) {
            promptClearNetwork();
            return;
        }
        String[] missing = requiredScanPermissions();
        if (missing != null) {
            pendingShowNetwork = true;
            requestPermissions(missing, REQUEST_WIFI_SCAN);
            return;
        }
        openNetworkPicker();
    }

    /** Opens the picker without asking again; used after a permission result or a refresh. */
    private void openNetworkPicker() {
        if (!locationEnabled()) {
            promptLocation();
            return;
        }
        searchNetworks();
    }

    /** Location is required for Wi-Fi scanning even on Android 13+; Nearby is needed to connect. */
    private String[] requiredScanPermissions() {
        List<String> missing = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        }
        return missing.isEmpty() ? null : missing.toArray(new String[0]);
    }

    private boolean locationEnabled() {
        if (Build.VERSION.SDK_INT >= 28) {
            LocationManager manager = (LocationManager) getSystemService(LOCATION_SERVICE);
            return manager != null && manager.isLocationEnabled();
        }
        try {
            return Settings.Secure.getInt(getContentResolver(), "location_mode") != 0;
        } catch (Exception error) {
            return true;
        }
    }

    private void promptLocation() {
        new AlertDialog.Builder(this).setTitle("需要开启系统定位")
                .setMessage("Android 使用系统定位开关来控制 Wi-Fi 搜索。应用只读取本次扫描到的网络名称，"
                        + "不保存或上传位置。请开启定位后重试。")
                .setNegativeButton("取消", null)
                .setPositiveButton("打开设置", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    } catch (RuntimeException error) { toast("请手动打开系统定位设置。"); }
                }).show();
    }

    private void promptClearNetwork() {
        new AlertDialog.Builder(this).setTitle("网络配置需要处理")
                .setMessage("原网络配置无法解密。清除后才能从附近真实 Wi-Fi 中重新选择。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除并选择", (dialog, which) -> {
                    try {
                        wifiConnector.removeSuggestion(networkProfile);
                        store.clearNetwork();
                        networkProfile = NetworkProfile.defaultCampus();
                        networkProfileSaved = false;
                        networkProfileUnreadable = false;
                        resultShown = false;
                        refreshNetworkProfile();
                        showNetwork();
                    } catch (IOException error) { toast("清除失败，请重试。"); }
                }).show();
    }

    private void searchNetworks() {
        final boolean started = wifiScanner.startScan();
        final AlertDialog searching = new AlertDialog.Builder(this).setTitle("选择认证网络")
                .setMessage("正在搜索附近真实存在的 Wi-Fi…")
                .setNegativeButton("取消", null).create();
        searching.setCanceledOnTouchOutside(false);
        searching.setOnShowListener(ignored -> secureDialog(searching));
        searching.show();
        mainHandler.postDelayed(() -> {
            if (isDestroyed() || isFinishing() || !searching.isShowing()) return;
            searching.dismiss();
            List<WifiScanner.Nearby> networks = wifiScanner.results();
            if (networks.isEmpty()) showNoNetworks();
            else showNetworkList(networks, started);
        }, started ? 2200 : 300);
    }

    private void showNoNetworks() {
        new AlertDialog.Builder(this).setTitle("未发现 Wi-Fi")
                .setMessage("只显示手机当前扫描到的真实网络。请确认 Wi-Fi 已打开、系统定位已开启，"
                        + "并靠近校园网络后重试。")
                .setNegativeButton("取消", null)
                .setNeutralButton("系统 Wi-Fi 设置", (dialog, which) -> openWifi())
                .setPositiveButton("重新搜索", (dialog, which) -> openNetworkPicker()).show();
    }

    private void showNetworkList(List<WifiScanner.Nearby> networks, boolean scanStarted) {
        String[] labels = new String[networks.size()];
        for (int index = 0; index < networks.size(); index++) {
            WifiScanner.Nearby network = networks.get(index);
            boolean saved = networkProfileSaved && network.ssid.equals(networkProfile.ssid)
                    && network.security == networkProfile.security;
            if (network.supported()) {
                labels[index] = network.ssid + "  ·  " + WifiScanner.securityLabel(network.security)
                        + "  ·  " + WifiScanner.signalLabel(network.level)
                        + (saved ? "  ·  已保存" : "");
            } else {
                labels[index] = network.ssid + "  ·  " + network.unsupportedReason;
            }
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选择认证网络")
                .setMessage(scanStarted ? "仅显示手机当前能搜索到的 Wi-Fi。加密方式由扫描结果自动识别。"
                        : "系统限制了本次扫描频率，显示最近一次结果。")
                .setItems(labels, (list, which) -> {
                    WifiScanner.Nearby network = networks.get(which);
                    if (!network.supported()) {
                        toast(network.unsupportedReason);
                        return;
                    }
                    if (network.security == NetworkProfile.SECURITY_OPEN) {
                        try {
                            saveNetworkProfile(new NetworkProfile(network.ssid,
                                    NetworkProfile.SECURITY_OPEN, ""));
                        } catch (IllegalArgumentException error) {
                            toast("该网络名称无法保存，请换一个网络。");
                        }
                    } else {
                        showPasswordFor(network);
                    }
                })
                .setNegativeButton("重新搜索", (list, which) -> openNetworkPicker())
                .setPositiveButton("取消", null).create();
        dialog.setOnShowListener(ignored -> { secureDialog(dialog); styleDialog(dialog); });
        dialog.show();
    }

    @android.annotation.SuppressLint("SetTextI18n")
    private void showPasswordFor(WifiScanner.Nearby network) {
        LinearLayout fields = dialogContent();
        add(fields, label(network.ssid + "  ·  " + WifiScanner.securityLabel(network.security),
                14, INK, true), 0);
        final EditText passphrase = input("Wi-Fi 密码", true);
        if (networkProfileSaved && network.ssid.equals(networkProfile.ssid)
                && network.security == networkProfile.security) {
            passphrase.setText(networkProfile.passphrase);
        }
        add(fields, passphrase, 14);
        final Switch show = new Switch(this);
        show.setText("显示 Wi-Fi 密码");
        show.setTextColor(MUTED);
        show.setTextSize(13);
        show.setPadding(0, dp(6), 0, dp(6));
        show.setMinHeight(dp(48));
        show.setOnCheckedChangeListener((button, checked) -> {
            passphrase.setTransformationMethod(checked ? null : PasswordTransformationMethod.getInstance());
            passphrase.setSelection(passphrase.length());
        });
        add(fields, show, 10);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("输入 Wi-Fi 密码")
                .setView(scrollable(fields))
                .setPositiveButton("保存", null).setNegativeButton("取消", null).create();
        dialog.setOnShowListener(ignored -> {
            secureDialog(dialog);
            styleDialog(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                try {
                    NetworkProfile profile = new NetworkProfile(network.ssid,
                            network.security, passphrase.getText().toString());
                    saveNetworkProfile(profile);
                    dialog.dismiss();
                } catch (IllegalArgumentException error) {
                    toast(error.getMessage());
                }
            });
        });
        dialog.setOnDismissListener(ignored -> {
            passphrase.setText("");
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(passphrase.getWindowToken(), 0);
        });
        dialog.show();
    }

    private void saveNetworkProfile(NetworkProfile profile) {
        try {
            NetworkProfile previous = networkProfile;
            store.saveNetwork(profile);
            if (!profile.sameAs(previous)) wifiConnector.removeSuggestion(previous);
            networkProfile = profile;
            networkProfileSaved = true;
            networkProfileUnreadable = false;
            resultShown = false;
            refreshNetworkProfile();
            toast("已选择 " + profile.ssid + "，点击一键认证即可连接");
        } catch (IOException error) {
            toast("保存失败。原网络配置未覆盖；若原数据损坏，请先清除配置。");
        }
    }

    private void showScanPermissionDenied() {
        new AlertDialog.Builder(this).setTitle("无法搜索 Wi-Fi")
                .setMessage("需要定位权限才能读取附近 Wi-Fi 列表。应用不保存或上传位置，"
                        + "只把扫描到的网络名称显示在本次选择框中。")
                .setNegativeButton("取消", null)
                .setPositiveButton("打开应用设置", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:" + getPackageName())));
                    } catch (RuntimeException error) { toast("请手动打开系统应用设置。"); }
                }).show();
    }

    private void showAccount() {
        LocalStore.Account saved = null;
        boolean unreadable = false;
        try { saved = store.loadAccount(); }
        catch (IOException error) { unreadable = true; }
        LinearLayout fields = dialogContent();
        add(fields, label(unreadable ? "已有账号无法解密，请先清除再重新填写。" :
                "填写平时网页登录使用的账号密码，无需选择运营商。", 14, MUTED, false), 0);
        EditText username = input("校园网账号", false);
        EditText password = input("校园网密码", true);
        if (saved != null) {
            username.setText(saved.username);
            password.setText(saved.password);
        }
        add(fields, label("账号", 12, MUTED, false), 18);
        add(fields, username, 4);
        add(fields, label("密码", 12, MUTED, false), 14);
        add(fields, password, 4);
        Switch show = new Switch(this);
        show.setText("显示密码");
        show.setTextColor(MUTED);
        show.setTextSize(13);
        show.setPadding(0, dp(6), 0, dp(6));
        show.setMinHeight(dp(48));
        show.setOnCheckedChangeListener((button, checked) -> {
            password.setTransformationMethod(checked ? null : PasswordTransformationMethod.getInstance());
            password.setSelection(password.length());
        });
        add(fields, show, 14);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("校园网账号").setView(scrollable(fields))
                .setPositiveButton("保存", null).setNegativeButton("取消", null)
                .setNeutralButton("清除账号", null).create();
        dialog.setOnShowListener(ignored -> {
            secureDialog(dialog);
            styleDialog(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                String user = username.getText().toString().trim();
                String pass = password.getText().toString();
                if (user.isEmpty()) { username.setError("请输入账号"); return; }
                if (pass.isEmpty()) { password.setError("请输入密码"); return; }
                if (user.length() > 256 || pass.length() > 256) {
                    toast("账号或密码过长，请检查输入。"); return;
                }
                try {
                    store.saveAccount(user, pass);
                    resultShown = false;
                    refreshAccount();
                    toast("账号已在本机加密保存");
                    dialog.dismiss();
                } catch (IOException | IllegalArgumentException error) {
                    toast("保存失败。原账号未覆盖；若原数据损坏，请先清除账号。");
                }
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
                    new AlertDialog.Builder(this).setTitle("清除本机账号？")
                            .setMessage("下次使用需要重新输入。此操作不修改学校的账号密码。")
                            .setNegativeButton("取消", null).setPositiveButton("清除", (confirm, which) -> {
                                try {
                                    store.clearAccount();
                                    resultShown = false;
                                    refreshAccount();
                                    dialog.dismiss();
                                    toast("本机账号已清除");
                                } catch (IOException error) { toast("清除失败，请重试。"); }
                            }).show());
        });
        dialog.setOnDismissListener(ignored -> {
            username.setText("");
            password.setText("");
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(password.getWindowToken(), 0);
        });
        dialog.show();
    }

    private void showHistory() {
        LinearLayout content = dialogContent();
        add(content, label("仅保存最近 50 次认证结果，不记录账号和密码。", 13, MUTED, false), 0);
        try {
            List<LocalStore.Entry> entries = store.loadHistory();
            if (entries.isEmpty()) {
                TextView empty = label("还没有连接记录\n下一次认证后，结果会显示在这里。", 14, MUTED, false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(8), dp(32), dp(8), dp(32));
                add(content, empty, 10);
            }
            SimpleDateFormat date = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);
            for (int i = entries.size() - 1; i >= 0; i--) {
                LocalStore.Entry entry = entries.get(i);
                LinearLayout entryCard = column();
                entryCard.setPadding(dp(15), dp(14), dp(15), dp(14));
                entryCard.setBackground(shape(BG, 16));
                add(entryCard, label(date.format(new Date(entry.timestamp)), 11, MUTED, true), 0);
                add(entryCard, label(entry.message, 13, INK, false), 7);
                add(content, entryCard, 10);
            }
        } catch (IOException error) {
            add(content, label("记录无法读取，原文件已保留。可以清除后重新记录。", 14, INK, false), 20);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog history = new AlertDialog.Builder(this).setTitle("连接记录").setView(scroll)
                .setPositiveButton("关闭", null).setNeutralButton("清空记录", (dialog, which) ->
                    new AlertDialog.Builder(this).setTitle("清空全部连接记录？")
                            .setNegativeButton("取消", null).setPositiveButton("清空", (confirm, button) -> {
                                try { store.clearHistory(); toast("记录已清空"); }
                                catch (IOException error) { toast("清空失败，请重试。"); }
                            }).show()).create();
        history.setOnShowListener(ignored -> { secureDialog(history); styleDialog(history); });
        history.show();
    }

    // Port and timeout fields intentionally use ASCII digits for Integer.parseInt.
    @android.annotation.SuppressLint("SetTextI18n")
    private void showSettings() {
        ConnectionSettings current;
        try { current = ConnectionSettings.load(this); }
        catch (IOException error) { current = new ConnectionSettings(801, 12); toast("连接设置无法读取，可重新保存。"); }
        LinearLayout fields = dialogContent();
        add(fields, label("认证 Wi-Fi：" + (networkProfileSaved ? networkProfile.ssid : "未选择")
                + "\n认证服务器：172.16.253.3\n仅适用于当前学校的 Dr.COM 门户。", 14, INK, false), 0);
        add(fields, label("认证端口（默认 801）", 12, MUTED, false), 20);
        EditText port = input("801", false);
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        port.setText(Integer.toString(current.port));
        add(fields, port, 4);
        add(fields, label("每次请求超时秒数（5–60）", 12, MUTED, false), 16);
        EditText timeout = input("12", false);
        timeout.setInputType(InputType.TYPE_CLASS_NUMBER);
        timeout.setText(Integer.toString(current.timeoutSeconds));
        add(fields, timeout, 4);
        add(fields, label("通常无需修改。应用不会在后台自动尝试登录。", 12, MUTED, false), 16);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("连接设置").setView(scrollable(fields))
                .setPositiveButton("保存", null).setNegativeButton("取消", null)
                .setNeutralButton("恢复默认", null).create();
        dialog.setOnShowListener(ignored -> {
            styleDialog(dialog);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
                port.setText("801"); timeout.setText("12");
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                try {
                    new ConnectionSettings(Integer.parseInt(port.getText().toString()),
                            Integer.parseInt(timeout.getText().toString())).save(this);
                    toast("连接设置已保存"); dialog.dismiss();
                } catch (IllegalArgumentException error) { toast("端口应为 1–65535，超时应为 5–60 秒。"); }
                catch (IOException error) { toast("设置保存失败，请重试。"); }
            });
        });
        dialog.show();
    }

    private void showPrivacy() {
        AlertDialog privacyDialog = new AlertDialog.Builder(this).setTitle("隐私与使用说明")
                .setMessage("这是面向 ahu.portal 的非官方校园网工具。\n\n"
                        + "账号、密码、Wi-Fi 配置和最多 50 条连接记录仅在手机私有目录加密保存，排除系统云备份及换机迁移。卸载或清除应用数据后需重新填写。\n\n"
                        + "点击“认证网络”时，应用会请求定位/附近设备权限并调用系统 Wi-Fi 扫描，只显示手机当前能搜索到的网络名称、信号和自动识别的加密方式。扫描结果不保存、不上传，也不用于推导位置；关闭选择框即丢弃。\n\n"
                        + "点击一键认证时，应用通过系统连接你选中的 Wi-Fi（Android 10 及以上；首次或换网时系统会请求确认），再向 172.16.253.3 提交认证。\n\n"
                        + "应用不含广告、统计、云服务或自动更新；应用自身不会在后台发起连接或认证。\n\n"
                        + "学校当前认证接口使用 HTTP，密码随学校协议发送；本地加密不能保护这段 HTTP 传输。请只在可信的校园 Wi-Fi 使用。\n\n"
                        + "定位权限用于 Wi-Fi 扫描（Android 系统要求）；Android 13 及以上连接指定 Wi-Fi 还使用“附近的设备”权限。应用不读取通讯录、照片或存储。\n\n"
                        + "首次安装的连接效果仍需在你的手机上验证。学校返回认证成功不代表任何网站都必然可达。")
                .setPositiveButton("知道了", null).create();
        privacyDialog.setOnShowListener(ignored -> styleDialog(privacyDialog));
        privacyDialog.show();
    }

    private void openWifi() {
        try {
            startActivity(new Intent(Build.VERSION.SDK_INT >= 29
                    ? Settings.Panel.ACTION_WIFI : Settings.ACTION_WIFI_SETTINGS));
        } catch (Exception error) { toast("请手动打开系统 Wi-Fi 设置。"); }
    }

    private EditText input(String hint, boolean secret) {
        EditText field = new EditText(this);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setPadding(dp(16), dp(16), dp(16), dp(16));
        field.setMinHeight(dp(54));
        android.graphics.drawable.StateListDrawable fieldBackground = new android.graphics.drawable.StateListDrawable();
        GradientDrawable focused = shape(Color.WHITE, 14);
        focused.setStroke(dp(2), GREEN);
        fieldBackground.addState(new int[] {android.R.attr.state_focused}, focused);
        fieldBackground.addState(new int[] {}, shape(BG, 14));
        field.setBackground(fieldBackground);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        field.setFreezesText(false);
        if (secret) field.setTransformationMethod(PasswordTransformationMethod.getInstance());
        return field;
    }

    private void secureDialog(AlertDialog dialog) {
        if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void styleDialog(AlertDialog dialog) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(shape(Color.WHITE, 26));
        }
        for (int which : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE,
                AlertDialog.BUTTON_NEUTRAL}) {
            Button action = dialog.getButton(which);
            if (action == null) continue;
            action.setTextColor(which == AlertDialog.BUTTON_POSITIVE ? GREEN : MUTED);
            action.setAllCaps(false);
            action.setMinHeight(dp(48));
        }
    }

    private ScrollView scrollable(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);
        return scroll;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private UiIcon iconTile(String kind) {
        UiIcon icon = new UiIcon(this, kind, GREEN);
        icon.setPadding(dp(10), dp(10), dp(10), dp(10));
        icon.setBackground(shape(PALE, 14));
        return icon;
    }

    private View actionCard(String kind, String title, String subtitle) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(16), dp(12), dp(16));
        card.setBackground(ripple(Color.WHITE, 22));
        card.setFocusable(true);
        card.setContentDescription(title + "，" + subtitle);
        LinearLayout heading = row();
        heading.addView(new UiIcon(this, kind, GREEN), new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView name = label(title, 14, INK, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.setMarginStart(dp(9));
        heading.addView(name, titleParams);
        add(card, heading, 0);
        add(card, label(subtitle, 10, MUTED, false), 10);
        return card;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(int color) {
        LinearLayout layout = column();
        layout.setPadding(dp(20), dp(18), dp(20), dp(6));
        GradientDrawable surface = shape(color, 28);
        surface.setStroke(dp(1), Color.rgb(236, 237, 245));
        layout.setBackground(surface);
        layout.setElevation(dp(2));
        return layout;
    }

    private LinearLayout dialogContent() {
        LinearLayout content = column();
        content.setPadding(dp(24), dp(12), dp(24), dp(16));
        return content;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(3), 1);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private Button button(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTextColor(primary ? Color.WHITE : GREEN);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackgroundTintList(null);
        button.setBackground(primary ? new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                gradient(), shape(Color.WHITE, 16)) : ripple(PALE, 14));
        button.setStateListAnimator(null);
        button.setMinHeight(dp(52));
        button.setPadding(dp(12), dp(10), dp(12), dp(10));
        return button;
    }

    private GradientDrawable gradient() {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {Color.rgb(103, 91, 241), GREEN});
        drawable.setCornerRadius(dp(16));
        return drawable;
    }

    private Drawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x164F46E5), shape(color, radius),
                shape(Color.WHITE, radius));
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    private String mask(String username) {
        if (username.length() < 5) return "••••";
        return username.substring(0, 2) + "••••" + username.substring(username.length() - 2);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    @Override protected void onDestroy() {
        pendingAccount = null;
        pendingSettings = null;
        pendingProfile = null;
        if (wifiConnector != null) wifiConnector.close();
        client.cancel();
        executor.shutdownNow();
        super.onDestroy();
    }
}
