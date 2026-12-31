package app.lop.pikpakbridge.priv;

import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.rosan.dhizuku.api.Dhizuku;
import com.rosan.dhizuku.api.DhizukuRemoteProcess;
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener;

import app.lop.pikpakbridge.core.UiEvents;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import moe.shizuku.api.BinderContainer;
import rikka.shizuku.Shizuku;

public final class ShellBridge {
    private static final AtomicBoolean listenerRegistered = new AtomicBoolean(false);

    private ShellBridge() {}

    public static void ensureListeners() {
        if (listenerRegistered.compareAndSet(false, true)) {
            Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
                UiEvents.get().log("Shizuku/Shevery 权限结果: grantResult=" + grantResult
                        + (grantResult == PackageManager.PERMISSION_GRANTED ? " (已授权)" : " (未授权)"));
            });
            Shizuku.addBinderReceivedListenerSticky(() -> UiEvents.get().log("Shizuku/Shevery Binder 已连接"));
            Shizuku.addBinderDeadListener(() -> UiEvents.get().log("Shizuku/Shevery Binder 已断开"));
        }
    }

    public static boolean connectShizuku(Context ctx) {
        ensureListeners();
        if (Shizuku.pingBinder()) return true;
        String[][] providers = {
                {"content://com.hamondev.shevery.shizuku", "com.hamondev.shevery.intent.extra.BINDER"},
                {"content://com.hamondev.shevery.shizuku", "moe.shizuku.privileged.api.intent.extra.BINDER"},
                {"content://com.rosan.dhizuku.shizuku", "moe.shizuku.privileged.api.intent.extra.BINDER"},
                {"content://moe.shizuku.privileged.api.shizuku", "moe.shizuku.privileged.api.intent.extra.BINDER"}
        };
        for (String[] p : providers) {
            try {
                Uri uri = Uri.parse(p[0]);
                ContentResolver cr = ctx.getContentResolver();
                ContentProviderClient client = cr.acquireUnstableContentProviderClient(uri);
                if (client == null) continue;
                Bundle reply = null;
                try {
                    reply = client.call("requestBinder", null, new Bundle());
                } finally {
                    try { client.release(); } catch (Exception ignored) {}
                }
                if (reply == null) continue;
                reply.setClassLoader(BinderContainer.class.getClassLoader());
                BinderContainer bc = reply.getParcelable(p[1]);
                if (bc == null) bc = reply.getParcelable("moe.shizuku.privileged.api.intent.extra.BINDER");
                if (bc == null) bc = reply.getParcelable("com.hamondev.shevery.intent.extra.BINDER");
                IBinder binder = bc != null ? bc.binder : null;
                if (binder != null && binder.pingBinder()) {
                    Shizuku.onBinderReceived(binder, ctx.getPackageName());
                    if (Shizuku.pingBinder()) return true;
                }
            } catch (Throwable t) {
                UiEvents.get().log("尝试连接 Shizuku Provider 异常: " + t.getClass().getSimpleName() + " " + String.valueOf(t.getMessage()).substring(0, Math.min(80, String.valueOf(t.getMessage()).length())));
            }
        }
        return Shizuku.pingBinder();
    }

    public static String shizukuStatusText(Context ctx) {
        boolean attached = Shizuku.pingBinder();
        StringBuilder sb = new StringBuilder();
        sb.append("Shizuku/Shevery Binder: ").append(attached ? "已连接" : "未连接");
        if (attached) {
            try { sb.append(" | 服务端UID=").append(Shizuku.getUid()).append(" | API=").append(Shizuku.getVersion()); } catch (Throwable ignored) {}
            try { sb.append(" | 本App权限=").append(Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ? "已授权" : "未授权"); } catch (Throwable t) { sb.append(" | 权限查询异常"); }
        }
        boolean dzInit = false, dzPerm = false;
        try {
            dzInit = Dhizuku.init(ctx);
            dzPerm = dzInit && Dhizuku.isPermissionGranted();
        } catch (Throwable ignored) {}
        sb.append("\nDhizuku(Device Owner): ").append(dzInit ? "服务可达" : "不可达/未初始化")
                .append(" | 授权=").append(dzPerm ? "已授权" : "未授权");
        if (dzInit) {
            try { sb.append(" | API版本=").append(Dhizuku.getVersionNameOr("?")); } catch (Throwable ignored) {}
        }
        return sb.toString();
    }

    public static void requestShizukuPermission(Context ctx) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                connectShizuku(ctx);
                if (!Shizuku.pingBinder()) {
                    UiEvents.get().log("未获取到 Shizuku Binder，无法发起授权请求");
                    return;
                }
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    UiEvents.get().log("Shizuku/Shevery 已处于授权状态");
                    return;
                }
                Shizuku.requestPermission(1001);
                UiEvents.get().log("已向 Shevery/Shizuku 发送权限请求（若弹出授权框请点击允许）");
            } catch (Throwable t) {
                UiEvents.get().log("请求 Shizuku 权限异常: " + t.getMessage());
            }
        });
    }

    public static void requestDhizukuPermission(Context ctx) {
        new Thread(() -> {
            try {
                boolean ok = Dhizuku.init(ctx);
                if (!ok) {
                    UiEvents.get().log("Dhizuku 初始化失败（服务未运行？）");
                    return;
                }
                if (Dhizuku.isPermissionGranted()) {
                    UiEvents.get().log("Dhizuku 已授权");
                    return;
                }
                Dhizuku.requestPermission(new DhizukuRequestPermissionListener() {
                    @Override
                    public void onRequestPermission(int grantResult) {
                        UiEvents.get().log("Dhizuku 授权回调 grantResult=" + grantResult);
                    }
                });
            } catch (Throwable t) {
                UiEvents.get().log("请求 Dhizuku 权限异常: " + t.getMessage());
            }
        }).start();
    }

    public static Process newShizukuProcess(String[] cmd, String[] env) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, cmd, env, null);
    }

    public static CmdResult execShizuku(String[] cmd, int timeoutMs) {
        try {
            Process p = newShizukuProcess(cmd, null);
            return readProcess(p, timeoutMs);
        } catch (Throwable t) {
            return new CmdResult(-1, "", String.valueOf(t.getMessage()));
        }
    }

    public static CmdResult execDhizuku(Context ctx, String[] cmd, int timeoutMs) {
        DhizukuRemoteProcess p = null;
        try {
            if (!Dhizuku.init(ctx) || !Dhizuku.isPermissionGranted()) {
                return new CmdResult(-1, "", "Dhizuku未授权");
            }
            p = Dhizuku.newProcess(cmd, null, null);
            final DhizukuRemoteProcess fp = p;
            java.util.concurrent.FutureTask<byte[]> outTask = new java.util.concurrent.FutureTask<>(() -> readAll(fp.getInputStream()));
            java.util.concurrent.FutureTask<byte[]> errTask = new java.util.concurrent.FutureTask<>(() -> readAll(fp.getErrorStream()));
            Thread t1 = new Thread(outTask), t2 = new Thread(errTask);
            t1.start(); t2.start();
            boolean fin = fp.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!fin) {
                fp.destroy();
                return new CmdResult(-1, "", "执行超时");
            }
            int code = fp.exitValue();
            byte[] out = outTask.get(3, TimeUnit.SECONDS);
            byte[] err = errTask.get(3, TimeUnit.SECONDS);
            return new CmdResult(code, new String(out, StandardCharsets.UTF_8), new String(err, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            if (p != null) try { p.destroy(); } catch (Exception ignored) {}
            return new CmdResult(-1, "", String.valueOf(t.getMessage()));
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while (in != null && (n = in.read(b)) != -1) {
            bos.write(b, 0, n);
            if (bos.size() > 2 * 1024 * 1024) break;
        }
        return bos.toByteArray();
    }

    private static CmdResult readProcess(Process p, int timeoutMs) {
        java.util.concurrent.FutureTask<byte[]> outTask = new java.util.concurrent.FutureTask<>(() -> readAll(p.getInputStream()));
        java.util.concurrent.FutureTask<byte[]> errTask = new java.util.concurrent.FutureTask<>(() -> readAll(p.getErrorStream()));
        Thread t1 = new Thread(outTask, "proc-out"), t2 = new Thread(errTask, "proc-err");
        t1.setDaemon(true); t2.setDaemon(true);
        t1.start(); t2.start();
        String out = "", err = "", note = "";
        try {
            boolean fin = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!fin) {
                note = "执行超时(" + timeoutMs + "ms) ";
            }
        } catch (Throwable t) {
            note = "waitFor异常:" + t.getMessage() + " ";
        }
        try { byte[] b = outTask.get(2, TimeUnit.SECONDS); out = new String(b, StandardCharsets.UTF_8); }
        catch (Throwable t) { outTask.cancel(true); err += "[out read timeout] "; }
        try { byte[] b = errTask.get(2, TimeUnit.SECONDS); err += new String(b, StandardCharsets.UTF_8); }
        catch (Throwable t) { errTask.cancel(true); }
        int code = 0;
        try { code = p.exitValue(); }
        catch (Throwable t) {
            try { p.waitFor(1500L, TimeUnit.MILLISECONDS); code = p.exitValue(); }
            catch (Throwable ignored) {
                if (note.isEmpty()) note = "进程流已EOF但exitValue未就绪 ";
            }
        }
        if (code != 0 || note.contains("超时")) {
            try { p.destroy(); } catch (Throwable ignored) {}
        } else {
            try { p.destroy(); } catch (Throwable ignored) {}
        }
        return new CmdResult(code, out, (note + err).trim());
    }

    public static class CmdResult {
        public final int code;
        public final String out;
        public final String err;
        public final String message;
        public CmdResult(int code, String out, String err) {
            this.code = code; this.out = out; this.err = err;
            String m = (err != null && !err.trim().isEmpty() ? err.trim() : out != null ? out.trim() : "");
            this.message = m.length() > 300 ? m.substring(0, 300) : m;
        }
        public boolean ok() { return code == 0; }
    }
}
