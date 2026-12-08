package com.ahu.portalhelper;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** All requests use the same Wi-Fi Network, even while cellular is the default. */
public final class PortalClient {
    /** Only fixed, locally authored text may cross this UI boundary. */
    public static final class UserFacingException extends IOException {
        public UserFacingException(String message) { super(message); }
    }
    private final ConnectivityManager connectivity;
    private volatile HttpURLConnection active;
    private volatile boolean cancelled;

    public PortalClient(Context context) {
        connectivity = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    public Network findWifi() {
        Network primary = connectivity.getActiveNetwork();
        if (isWifi(primary)) return primary;
        for (Network network : connectivity.getAllNetworks()) {
            if (isWifi(network)) return network;
        }
        return null;
    }

    private boolean isWifi(Network network) {
        if (network == null) return false;
        NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }

    public PortalProtocol.Result login(LocalStore.Account account, ConnectionSettings settings) throws IOException {
        return login(account, settings, findWifi());
    }

    /** The connection coordinator supplies the exact selected Wi-Fi; never fall back to another network. */
    public PortalProtocol.Result login(LocalStore.Account account, ConnectionSettings settings, Network wifi) throws IOException {
        if (!isWifi(wifi)) throw new UserFacingException("所选 Wi-Fi 已断开，请重新点击一键认证。");
        String phase = "访问认证首页";
        try {
            String home = get(wifi, PortalProtocol.HOME_URL, settings);
            if (PortalProtocol.parseHomepageAlreadyOnline(home)) {
                notifyConnected(wifi);
                return PortalProtocol.alreadyOnline();
            }
            phase = "检查在线状态";
            PortalProtocol.Status status = PortalProtocol.parseStatus(
                    get(wifi, PortalProtocol.statusUrl(), settings));
            if (!status.known) {
                throw new UserFacingException("学校在线状态接口响应无法识别，尚未提交账号密码。");
            }
            if (status.online) {
                notifyConnected(wifi);
                return PortalProtocol.alreadyOnline();
            }
            phase = "读取认证脚本";
            String script = get(wifi, PortalProtocol.SCRIPT_URL, settings);
            String versionScript = "";
            if (PortalProtocol.needsVersionScript(script)) {
                try {
                    versionScript = get(wifi, PortalProtocol.VERSION_SCRIPT_URL, settings);
                } catch (UserFacingException error) {
                    if (cancelled) throw error;
                    versionScript = get(wifi, PortalProtocol.BUNDLE_SCRIPT_URL, settings);
                }
            }
            phase = "读取认证配置";
            int apiPort = PortalProtocol.resolveApiPort(script, settings.port);
            String config = get(wifi, PortalProtocol.loadConfigUrl(home, script, apiPort), settings);
            PortalProtocol.Session session = PortalProtocol.applyStatus(
                    PortalProtocol.parseSession(home, script, versionScript, config), status);
            // No application retry loop; the platform HTTP stack manages its own transport.
            phase = "提交认证";
            String response = get(wifi, PortalProtocol.loginUrl(session, account.username,
                    account.password, apiPort), settings);
            PortalProtocol.Result result = PortalProtocol.parseLoginResponse(response);
            if (!result.success) throw new UserFacingException(result.message);
            // Let Android re-check its captive-portal state after the school's success response.
            notifyConnected(wifi);
            return result;
        } catch (SocketTimeoutException error) {
            throw new UserFacingException(phase + "超时，认证结果未确认。请查看 Wi-Fi 状态后再试。");
        } catch (UserFacingException error) {
            throw error;
        } catch (IOException error) {
            throw new UserFacingException(phase + "失败。请确认已连接 ahu.portal，认证结果未确认。");
        } catch (PortalProtocol.ProtocolException error) {
            // This type contains only locally authored messages, never server or URL text.
            throw new UserFacingException(error.getMessage());
        } catch (IllegalArgumentException error) {
            // Do not propagate exception text: it might include a URL or credential.
            throw new UserFacingException("学校认证页面或配置无法识别，请使用网页登录并反馈问题。");
        }
    }

    private void notifyConnected(Network wifi) {
        if (cancelled) return;
        try { connectivity.reportNetworkConnectivity(wifi, true); }
        catch (RuntimeException ignored) {
            // OS connectivity notification must not override a confirmed school login result.
        }
    }

    private String get(Network wifi, String address, ConnectionSettings settings) throws IOException {
        checkCancelled();
        URL url = new URL(address);
        if (!"http".equals(url.getProtocol()) || !"172.16.253.3".equals(url.getHost())
                || url.getUserInfo() != null || url.getRef() != null) {
            throw new UserFacingException("已阻止向非学校认证地址发送请求。");
        }
        HttpURLConnection connection = (HttpURLConnection) wifi.openConnection(url, Proxy.NO_PROXY);
        active = connection;
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(settings.timeoutSeconds * 1000);
            connection.setReadTimeout(settings.timeoutSeconds * 1000);
            connection.setUseCaches(false);
            connection.setRequestProperty("Cache-Control", "no-store");
            connection.setRequestProperty("User-Agent", PortalProtocol.USER_AGENT);
            connection.setRequestProperty("Referer", PortalProtocol.HOME_URL);
            checkCancelled();
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) {
                throw new UserFacingException("认证地址发生跳转，已停止发送。请先检查校园 Wi-Fi。");
            }
            if (status != 200) throw new UserFacingException("学校认证服务暂时不可用，请稍后重试。");
            String contentType = connection.getContentType();
            Charset charset = Charset.forName("UTF-8");
            if (contentType != null) {
                Matcher match = Pattern.compile("charset\\s*=\\s*[\"']?([\\w-]+)",
                        Pattern.CASE_INSENSITIVE).matcher(contentType);
                if (match.find()) {
                    try { charset = Charset.forName(match.group(1)); }
                    catch (IllegalArgumentException ignored) { /* Keep UTF-8 fallback. */ }
                }
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                long deadline = android.os.SystemClock.elapsedRealtime()
                        + settings.timeoutSeconds * 1000L;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    checkCancelled();
                    if (android.os.SystemClock.elapsedRealtime() > deadline) {
                        throw new SocketTimeoutException();
                    }
                    if (output.size() + count > 1024 * 1024) {
                        throw new UserFacingException("认证响应异常，已停止处理。");
                    }
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), charset);
            }
        } finally {
            active = null;
            connection.disconnect();
        }
    }

    private void checkCancelled() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new UserFacingException("操作已取消。");
    }

    public void cancel() {
        cancelled = true;
        HttpURLConnection connection = active;
        if (connection != null) connection.disconnect();
    }
}
