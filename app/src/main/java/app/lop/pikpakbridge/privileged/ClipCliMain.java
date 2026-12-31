package app.lop.pikpakbridge.privileged;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class ClipCliMain {
    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            ClipboardManager cm = buildShellClipboardManager();
            String mode = args.length > 0 ? args[0] : "selftest";

            if ("selftest".equals(mode)) {
                String original = readClip(cm);
                boolean canRead = true;
                try { cm.getPrimaryClip(); } catch (Throwable t) { canRead = false; }
                String probe = "PikPakBridgeClipSelfTest";
                cm.setPrimaryClip(ClipData.newPlainText("probe", probe));
                String back = readClip(cm);
                boolean rt = probe.equals(back);
                writeFile(new File("/data/local/tmp/.pk_clip_guard"), original.getBytes(StandardCharsets.UTF_8));
                cm.setPrimaryClip(ClipData.newPlainText("restore", original));
                System.out.println("SELFTEST canRead=" + canRead + " roundtrip=" + rt + " restored=true");
            } else if ("backup".equals(mode)) {
                String original = readClip(cm);
                File f = new File(args[1]);
                writeFile(f, original.getBytes(StandardCharsets.UTF_8));
                f.setReadable(true, false);
                System.out.println("BACKUP_OK len=" + original.length());
            } else if ("restore".equals(mode)) {
                byte[] b = readFile(new File(args[1]));
                String original = new String(b, StandardCharsets.UTF_8);
                cm.setPrimaryClip(ClipData.newPlainText("clip", original));
                System.out.println("RESTORE_OK len=" + original.length());
            } else if ("set".equals(mode)) {
                String text = new String(Base64.getDecoder().decode(args[1]), StandardCharsets.UTF_8);
                cm.setPrimaryClip(ClipData.newPlainText("clip", text));
                System.out.println("SET_OK len=" + text.length());
            }
            System.out.flush();
            System.exit(0);
        } catch (Throwable t) {
            System.out.println("ERROR " + t);
            System.out.flush();
            System.exit(1);
        }
    }

    private static String readClip(ClipboardManager cm) {
        try {
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < cd.getItemCount(); i++) {
                CharSequence cs = cd.getItemAt(i).getText();
                if (cs != null) sb.append(cs);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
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


    private static void writeFile(File f, byte[] b) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(b); }
    }

    private static byte[] readFile(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = fis.read(b, off, b.length - off)) != -1) off += n;
            return b;
        }
    }
}
