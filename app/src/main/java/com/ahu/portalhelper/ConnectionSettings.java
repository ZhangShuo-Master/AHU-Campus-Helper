package com.ahu.portalhelper;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;

/** Non-secret preferences also stay outside Android backup and device transfer. */
public final class ConnectionSettings {
    public static final int DEFAULT_PORT = PortalProtocol.DEFAULT_PORT;
    public static final int DEFAULT_TIMEOUT_SECONDS = 12;

    public final int port;
    public final int timeoutSeconds;

    public ConnectionSettings(int port, int timeoutSeconds) {
        if (port < 1 || port > 65535 || timeoutSeconds < 5 || timeoutSeconds > 60) {
            throw new IllegalArgumentException("设置超出范围");
        }
        this.port = port;
        this.timeoutSeconds = timeoutSeconds;
    }

    private static AtomicFile file(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "connection.properties"));
    }

    public static ConnectionSettings load(Context context) throws IOException {
        AtomicFile file = file(context);
        if (!file.getBaseFile().exists()
                && !new File(file.getBaseFile().getPath() + ".bak").exists()) {
            return new ConnectionSettings(DEFAULT_PORT, DEFAULT_TIMEOUT_SECONDS);
        }
        Properties values = new Properties();
        try (FileInputStream in = file.openRead()) {
            values.load(in);
            return new ConnectionSettings(Integer.parseInt(values.getProperty("port")),
                    Integer.parseInt(values.getProperty("timeoutSeconds")));
        } catch (RuntimeException error) {
            throw new IOException("连接设置损坏，请重新保存。", error);
        }
    }

    public void save(Context context) throws IOException {
        Properties values = new Properties();
        values.setProperty("port", Integer.toString(port));
        values.setProperty("timeoutSeconds", Integer.toString(timeoutSeconds));
        AtomicFile file = file(context);
        FileOutputStream out = file.startWrite();
        try {
            values.store(out, "Campus connection settings");
            file.finishWrite(out);
        } catch (IOException | RuntimeException error) {
            file.failWrite(out);
            throw new IOException("无法保存连接设置。", error);
        }
    }
}
