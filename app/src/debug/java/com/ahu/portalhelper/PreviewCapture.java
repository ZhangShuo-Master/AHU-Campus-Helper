package com.ahu.portalhelper;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Debug-only rendering of synthetic state in an isolated app, never a screen capture. */
public final class PreviewCapture extends Instrumentation {
    private String scenario;
    private boolean externalLaunch;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        scenario = arguments == null ? "ready" : arguments.getString("scenario", "ready");
        externalLaunch = arguments != null && "true".equals(arguments.getString("external_launch"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Activity activity = null;
        ActivityMonitor monitor = null;
        try {
            Context context = getTargetContext();
            if (!"com.ahu.portalhelper.preview".equals(context.getPackageName())) {
                throw new IllegalStateException("Preview requires isolated applicationId");
            }
            if (!scenario.matches("ready|success|error|empty")) {
                throw new IllegalArgumentException("Unknown preview scenario");
            }
            reportStage("preparing_fixture");
            // These are deliberately fake values. Android isolates this package's files and keys.
            LocalStore store = new LocalStore(context);
            store.clearAccount();
            store.clearHistory();
            if (!"empty".equals(scenario)) store.saveAccount("demo2026", "preview-only-not-a-real-password");
            Intent intent = new Intent(Intent.ACTION_MAIN)
                    .setComponent(new ComponentName(context.getPackageName(), MainActivity.class.getName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            monitor = new ActivityMonitor(MainActivity.class.getName(), null, false);
            addMonitor(monitor);
            // Some OEMs abort instrumentation's background launch without throwing. Unlike
            // startActivitySync, this wait is bounded, and the helper can explicitly launch
            // the isolated preview from adb shell without changing any device permissions.
            reportStage("waiting_for_activity");
            if (!externalLaunch) context.startActivity(intent);
            activity = waitForMonitorWithTimeout(monitor, 15000);
            if (activity == null) throw new IllegalStateException("Preview activity launch timed out");
            reportStage("rendering");
            waitForIdleSync();
            final Activity preview = activity;
            AtomicReference<Throwable> failure = new AtomicReference<>();
            runOnMainSync(() -> {
                try { setSyntheticState(preview); }
                catch (ReflectiveOperationException error) { failure.set(error); }
            });
            waitForIdleSync();
            SystemClock.sleep(600);
            File output = new File(context.getFilesDir(), "ui-preview-" + scenario + ".png");
            runOnMainSync(() -> {
                if (failure.get() != null) return;
                try {
                    View decor = preview.getWindow().getDecorView();
                    if (decor.getWidth() <= 0 || decor.getHeight() <= 0)
                        throw new IllegalStateException("Preview has no layout");
                    Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
                    try {
                        Canvas canvas = new Canvas(bitmap);
                        canvas.drawColor(Color.rgb(248, 249, 253));
                        decor.draw(canvas);
                        try (FileOutputStream stream = new FileOutputStream(output)) {
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                                throw new IllegalStateException("Preview encoding failed");
                        }
                    } finally { bitmap.recycle(); }
                } catch (Exception error) { failure.set(error); }
            });
            if (failure.get() != null) throw new IllegalStateException("Preview rendering failed");
            result.putString("capture", "ok");
            result.putString("scenario", scenario);
            result.putString("file", "files/" + output.getName());
        } catch (Exception error) {
            // Do not expose arbitrary exception content, even in this isolated preview helper.
            result.putString("capture", "failed");
            result.putString("error_type", error.getClass().getSimpleName());
        } finally {
            if (monitor != null) removeMonitor(monitor);
            if (activity != null) {
                final Activity preview = activity;
                runOnMainSync(preview::finish);
            }
            finish("ok".equals(result.getString("capture")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private void reportStage(String stage) {
        Bundle status = new Bundle();
        status.putString("stage", stage);
        sendStatus(0, status);
    }

    private void setSyntheticState(Activity activity) throws ReflectiveOperationException {
        Method setStatus = MainActivity.class.getDeclaredMethod("setStatus", String.class, String.class, boolean.class);
        setStatus.setAccessible(true);
        String title = "准备就绪";
        String body = "请确认当前连接的是 ahu.portal，然后点击下方按钮。";
        int signalState = 0;
        if ("success".equals(scenario)) {
            title = "当前设备已认证";
            body = PortalProtocol.alreadyOnline().message;
            signalState = 2;
        } else if ("error".equals(scenario)) {
            title = "本次认证未完成";
            body = "学校提示账号或密码有误，请核对本机保存的账密（学校错误码：1）";
            signalState = 3;
        } else if ("empty".equals(scenario)) {
            title = "先保存账号";
            body = "只需填写一次，下次连接校园 Wi-Fi 后直接点击认证。";
        }
        setStatus.invoke(activity, title, body, "success".equals(scenario) || "error".equals(scenario));
        Field network = MainActivity.class.getDeclaredField("networkBadge");
        network.setAccessible(true);
        ((TextView) network.get(activity)).setText("WI-FI 已连接");
        try {
            Field illustration = MainActivity.class.getDeclaredField("signalView");
            illustration.setAccessible(true);
            Object view = illustration.get(activity);
            if (view != null) view.getClass().getMethod("setState", int.class).invoke(view, signalState);
        } catch (NoSuchFieldException ignored) {
            // The capture helper also works before the optional artwork is integrated.
        }
    }
}
