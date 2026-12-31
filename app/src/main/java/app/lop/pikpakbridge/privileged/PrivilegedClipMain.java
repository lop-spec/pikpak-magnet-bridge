package app.lop.pikpakbridge.privileged;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

public final class PrivilegedClipMain {
    private static PrintStream out;
    private static Handler handler;
    private static ClipboardManager cm;
    private static String lastSig = null;
    private static ClipboardManager.OnPrimaryClipChangedListener listener;

    public static void main(String[] args) {
        try {
            out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            Looper.prepareMainLooper();
            handler = new Handler(Looper.getMainLooper());

            cm = buildShellClipboardManager();
            if (cm == null) throw new IllegalStateException("ClipboardManager is null");

            out.println("READY\t" + android.os.Process.myUid());
            out.flush();
            emitCurrent(true);

            listener = () -> emitCurrent(false);
            cm.addPrimaryClipChangedListener(listener);

            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    emitCurrent(false);
                    handler.postDelayed(this, 1500L);
                }
            }, 1500L);

            Thread stdinThread = new Thread(() -> {
                try {
                    BufferedReader br = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.startsWith("SET\t")) {
                            String payload = line.substring(4);
                            handler.post(() -> {
                                try {
                                    String text = new String(Base64.getDecoder().decode(payload), StandardCharsets.UTF_8);
                                    lastSig = sig(text);
                                    cm.setPrimaryClip(ClipData.newPlainText("link", text));
                                    emitLine("ACK\tSET");
                                } catch (Throwable t) {
                                    emitLine("ERR\t" + b64("SET failed: " + t.getMessage()));
                                }
                            });
                        } else if (line.equals("GET")) {
                            handler.post(() -> emitCurrent(true));
                        } else if (line.equals("QUIT")) {
                            handler.post(() -> {
                                try { if (listener != null) cm.removePrimaryClipChangedListener(listener); } catch (Throwable ignored) {}
                                emitLine("ACK\tQUIT");
                                handler.postDelayed(() -> System.exit(0), 100L);
                            });
                        }
                    }
                } catch (Throwable ignored) {}
            }, "clip-stdin");
            stdinThread.setDaemon(true);
            stdinThread.start();

            Looper.loop();
            System.exit(0);
        } catch (Throwable t) {
            try {
                emitLine("FATAL\t" + b64(String.valueOf(t)));
            } catch (Throwable ignored) {}
            System.exit(1);
        }
    }


    private static ClipboardManager buildShellClipboardManager() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object obj = at.getMethod("systemMain").invoke(null);
        final Context sysCtx = (Context) at.getMethod("getSystemContext").invoke(obj);
        Context wrapped = new android.content.ContextWrapper(sysCtx) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
            @Override public String getBasePackageName() { return "com.android.shell"; }
        };
        ClipboardManager cm = null;
        try {
            java.lang.reflect.Constructor<ClipboardManager> c = ClipboardManager.class.getDeclaredConstructor(Context.class, android.os.Handler.class);
            c.setAccessible(true);
            cm = c.newInstance(wrapped, new android.os.Handler(android.os.Looper.getMainLooper()));
        } catch (Throwable ignored) {}
        if (cm == null) {
            cm = (ClipboardManager) wrapped.getSystemService(Context.CLIPBOARD_SERVICE);
        }
        if (cm != null) {
            try {
                java.lang.reflect.Field f = ClipboardManager.class.getDeclaredField("mContext");
                f.setAccessible(true);
                f.set(cm, wrapped);
            } catch (Throwable ignored) {}
        }
        return cm;
    }


    private static synchronized void emitCurrent(boolean force) {
        try {
            ClipData cd = cm.getPrimaryClip();
            String text = readText(cd);
            String s = sig(text);
            if (!force && s.equals(lastSig)) return;
            lastSig = s;
            emitLine("CLIP\t" + Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable t) {
            emitLine("ERR\t" + b64("read clipboard failed: " + t));
        }
    }

    private static String readText(ClipData cd) {
        if (cd == null || cd.getItemCount() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cd.getItemCount(); i++) {
            ClipData.Item item = cd.getItemAt(i);
            CharSequence cs = item.getText();
            if (cs != null) {
                sb.append(cs);
            } else if (item.getUri() != null) {
                sb.append(item.getUri().toString());
            }
            if (i < cd.getItemCount() - 1) sb.append('\n');
        }
        return sb.toString();
    }

    private static String sig(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static synchronized void emitLine(String s) {
        out.println(s);
        out.flush();
    }
}
