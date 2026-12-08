package com.ahu.portalhelper;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Device-local, authenticated encrypted storage. No plaintext data is written to disk. */
public final class LocalStore {
    private static final Object LOCK = new Object();
    private static final String KEY_ALIAS = "com.ahu.portalhelper.local-store.v1";
    private static final byte[] MAGIC = new byte[] {'C', 'P', 'H', 1};
    private static final int IV_LENGTH = 12;
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final int HISTORY_LIMIT = 50;

    private final AtomicFile accountFile;
    private final AtomicFile historyFile;
    private final AtomicFile networkFile;

    public static final class Account {
        public final String username;
        public final String password;

        public Account(String username, String password) {
            this.username = username;
            this.password = password;
        }
    }

    public static final class Entry {
        public final long timestamp;
        public final String message;

        public Entry(long timestamp, String message) {
            this.timestamp = timestamp;
            this.message = message;
        }
    }

    public LocalStore(Context context) {
        File directory = context.getApplicationContext().getNoBackupFilesDir();
        accountFile = new AtomicFile(new File(directory, "account.v1.enc"));
        historyFile = new AtomicFile(new File(directory, "history.v1.enc"));
        networkFile = new AtomicFile(new File(directory, "network.v1.enc"));
    }

    /** Returns null only when no saved account exists; corrupted data always throws. */
    public Account loadAccount() throws IOException {
        synchronized (LOCK) {
            return readAccount();
        }
    }

    public void saveAccount(String username, String password) throws IOException {
        if (username == null || username.trim().isEmpty() || password == null
                || password.isEmpty()) {
            throw new IllegalArgumentException("账号和密码不能为空");
        }
        synchronized (LOCK) {
            // Require an explicit clearAccount() before replacing unreadable credentials.
            readAccount();
            try {
                JSONObject object = new JSONObject();
                object.put("version", 1);
                object.put("username", username);
                object.put("password", password);
                writeEncrypted(accountFile, "account", object.toString());
            } catch (JSONException error) {
                throw new IOException("无法编码本地账号", error);
            }
        }
    }

    public void clearAccount() throws IOException {
        synchronized (LOCK) {
            deleteFile(accountFile);
        }
    }

    /** Oldest first; callers may reverse the returned copy for display. */
    public List<Entry> loadHistory() throws IOException {
        synchronized (LOCK) {
            return readHistory();
        }
    }

    /** Only pass fixed status messages: never account data, server bodies, or request URLs. */
    public void addHistory(String message) throws IOException {
        if (message == null || message.length() > 1024) {
            throw new IllegalArgumentException("记录内容无效");
        }
        synchronized (LOCK) {
            List<Entry> entries = readHistory();
            entries.add(new Entry(System.currentTimeMillis(), message));
            while (entries.size() > HISTORY_LIMIT) {
                entries.remove(0);
            }
            try {
                JSONArray values = new JSONArray();
                for (Entry entry : entries) {
                    JSONObject value = new JSONObject();
                    value.put("timestamp", entry.timestamp);
                    value.put("message", entry.message);
                    values.put(value);
                }
                JSONObject object = new JSONObject();
                object.put("version", 1);
                object.put("entries", values);
                writeEncrypted(historyFile, "history", object.toString());
            } catch (JSONException error) {
                throw new IOException("无法编码本地记录", error);
            }
        }
    }

    public void clearHistory() throws IOException {
        synchronized (LOCK) {
            deleteFile(historyFile);
        }
    }

    /** Returns null only when no network was saved; corrupted data always throws. */
    public NetworkProfile loadNetwork() throws IOException {
        synchronized (LOCK) {
            return readNetwork();
        }
    }

    public void saveNetwork(NetworkProfile profile) throws IOException {
        if (profile == null) throw new IllegalArgumentException("网络配置不能为空");
        synchronized (LOCK) {
            // Do not silently overwrite an unreadable profile; offer an explicit clear in the UI.
            readNetwork();
            try {
                JSONObject object = new JSONObject();
                object.put("version", 1);
                object.put("ssid", profile.ssid);
                object.put("security", profile.security);
                object.put("passphrase", profile.passphrase);
                writeEncrypted(networkFile, "network", object.toString());
            } catch (JSONException error) {
                throw new IOException("无法编码本地网络配置", error);
            }
        }
    }

    public void clearNetwork() throws IOException {
        synchronized (LOCK) {
            deleteFile(networkFile);
        }
    }

    private Account readAccount() throws IOException {
        String text = readEncrypted(accountFile, "account");
        if (text == null) {
            return null;
        }
        try {
            JSONObject object = new JSONObject(text);
            requireVersion(object);
            Object username = object.get("username");
            Object password = object.get("password");
            if (!(username instanceof String) || !(password instanceof String)
                    || ((String) username).trim().isEmpty() || ((String) password).isEmpty()) {
                throw new JSONException("Invalid account fields");
            }
            return new Account((String) username, (String) password);
        } catch (JSONException error) {
            throw new IOException("本地账号数据损坏，请明确清除后重新保存", error);
        }
    }

    private List<Entry> readHistory() throws IOException {
        String text = readEncrypted(historyFile, "history");
        List<Entry> entries = new ArrayList<>();
        if (text == null) {
            return entries;
        }
        try {
            JSONObject object = new JSONObject(text);
            requireVersion(object);
            JSONArray values = object.getJSONArray("entries");
            if (values.length() > HISTORY_LIMIT) {
                throw new JSONException("Too many history entries");
            }
            for (int index = 0; index < values.length(); index++) {
                JSONObject value = values.getJSONObject(index);
                Object timestamp = value.get("timestamp");
                Object message = value.get("message");
                if (!(timestamp instanceof Number) || !(message instanceof String)
                        || ((Number) timestamp).longValue() < 0
                        || ((String) message).length() > 1024) {
                    throw new JSONException("Invalid history fields");
                }
                entries.add(new Entry(((Number) timestamp).longValue(), (String) message));
            }
            return entries;
        } catch (JSONException error) {
            throw new IOException("本地记录数据损坏，请明确清除后重试", error);
        }
    }

    private NetworkProfile readNetwork() throws IOException {
        String text = readEncrypted(networkFile, "network");
        if (text == null) return null;
        try {
            JSONObject object = new JSONObject(text);
            requireVersion(object);
            Object ssid = object.get("ssid");
            if (!(ssid instanceof String)) {
                throw new JSONException("Invalid network fields");
            }
            // Profiles written before 0.4.0 only stored the SSID of an open network.
            Object security = object.opt("security");
            Object passphrase = object.opt("passphrase");
            if ((security != null || passphrase != null)
                    && (!(security instanceof Integer) || !(passphrase instanceof String))) {
                throw new JSONException("Invalid security fields");
            }
            int securityType = security == null ? NetworkProfile.SECURITY_OPEN : (Integer) security;
            String secret = passphrase == null ? "" : (String) passphrase;
            return new NetworkProfile((String) ssid, securityType, secret);
        } catch (JSONException | IllegalArgumentException error) {
            throw new IOException("本地网络配置损坏，请明确清除后重新设置", error);
        }
    }

    private static void requireVersion(JSONObject object) throws JSONException {
        Object version = object.get("version");
        if (!(version instanceof Integer) || ((Integer) version) != 1) {
            throw new JSONException("Unsupported local data version");
        }
    }

    private String readEncrypted(AtomicFile file, String purpose) throws IOException {
        if (!exists(file)) {
            return null;
        }
        byte[] encoded;
        try (FileInputStream input = file.openRead();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > MAX_FILE_BYTES) {
                    throw new IOException("本地密文文件超过允许大小");
                }
                output.write(buffer, 0, count);
            }
            encoded = output.toByteArray();
        }
        if (encoded.length < MAGIC.length + IV_LENGTH + 16
                || !Arrays.equals(MAGIC, Arrays.copyOfRange(encoded, 0, MAGIC.length))) {
            throw new IOException("本地密文格式损坏，请明确清除对应数据后重试");
        }
        byte[] plaintext = null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] iv = Arrays.copyOfRange(encoded, MAGIC.length, MAGIC.length + IV_LENGTH);
            cipher.init(Cipher.DECRYPT_MODE, getKey(false), new GCMParameterSpec(128, iv));
            cipher.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
            plaintext = cipher.doFinal(encoded, MAGIC.length + IV_LENGTH,
                    encoded.length - MAGIC.length - IV_LENGTH);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | java.security.ProviderException error) {
            throw new IOException("无法解密本地数据，请明确清除对应数据后重新设置", error);
        } finally {
            if (plaintext != null) {
                Arrays.fill(plaintext, (byte) 0);
            }
        }
    }

    private void writeEncrypted(AtomicFile file, String purpose, String value) throws IOException {
        byte[] plaintext = value.getBytes(StandardCharsets.UTF_8);
        byte[] encoded;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey(true));
            cipher.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            if (iv.length != IV_LENGTH) {
                throw new IOException("系统生成了不支持的加密参数");
            }
            byte[] ciphertext = cipher.doFinal(plaintext);
            encoded = new byte[MAGIC.length + iv.length + ciphertext.length];
            System.arraycopy(MAGIC, 0, encoded, 0, MAGIC.length);
            System.arraycopy(iv, 0, encoded, MAGIC.length, iv.length);
            System.arraycopy(ciphertext, 0, encoded, MAGIC.length + iv.length, ciphertext.length);
            if (encoded.length > MAX_FILE_BYTES) {
                throw new IOException("本地数据超过允许大小");
            }
        } catch (GeneralSecurityException | java.security.ProviderException error) {
            throw new IOException("无法安全保存本地数据", error);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }

        FileOutputStream output = null;
        try {
            output = file.startWrite();
            output.write(encoded);
            file.finishWrite(output);
        } catch (IOException | RuntimeException error) {
            if (output != null) {
                file.failWrite(output);
            }
            throw new IOException("写入本地加密文件失败，原数据未被主动清除", error);
        }
    }

    private SecretKey getKey(boolean mayCreate) throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            Key key = keyStore.getKey(KEY_ALIAS, null);
            if (!(key instanceof SecretKey)) {
                throw new GeneralSecurityException("Local encryption key unavailable");
            }
            return (SecretKey) key;
        }
        if (!mayCreate || exists(accountFile) || exists(historyFile) || exists(networkFile)) {
            throw new GeneralSecurityException("Existing encrypted data has no matching key");
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build());
        return generator.generateKey();
    }

    private static boolean exists(AtomicFile file) {
        return file.getBaseFile().exists()
                || new File(file.getBaseFile().getPath() + ".bak").exists();
    }

    private static void deleteFile(AtomicFile file) throws IOException {
        file.delete();
        if (exists(file) || new File(file.getBaseFile().getPath() + ".new").exists()) {
            throw new IOException("无法清除本地数据，请重试");
        }
    }
}
