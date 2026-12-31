package app.lop.pikpakbridge.core;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import app.lop.pikpakbridge.priv.ShellBridge;

public final class Launchers {
    public static final String FEINIAO = "com.feiniaobt";
    public static final String MANKSON = "com.mankson.reader";
    public static final String HIKER = "com.hiker.youtoo";
    public static final String CAT_SEARCH = "com.magnet.torrent.cat";
    public static final String[] AI_BROWSER_PKGS = {"com.lop.aivideobrowser.loplite", "com.lop.aivideobrowser"};
    private static final String AI_PLAYER_CLASS = "fulguris.player.AiVideoPlayerActivity";

    private Launchers() {}

    public static String playerPkg(String key) {
        if ("mankson".equals(key)) return MANKSON;
        if ("hiker".equals(key)) return HIKER;
        if ("chooser".equals(key)) return "";
        return FEINIAO;
    }

    public static void launchMagnetForeground(Context ctx, String magnet, String pkg) {
        String viaPriv = launchMagnetBackground(ctx, magnet, pkg);
        if (!viaPriv.isEmpty()) {
            UiEvents.get().log("免确认拉起播放器: " + viaPriv);
            return;
        }
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(magnet));
        if (pkg != null && !pkg.isEmpty()) view.setPackage(pkg);
        try {
            ctx.startActivity(view);
            return;
        } catch (ActivityNotFoundException e) {
            try {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, magnet);
                if (pkg != null && !pkg.isEmpty()) send.setPackage(pkg);
                ctx.startActivity(send);
                return;
            } catch (Exception ignored) {}
        } catch (Exception e) {
            // fall through to chooser
        }
        try {
            Intent chooser = Intent.createChooser(view, "选择磁力下载/播放器");
            ctx.startActivity(chooser);
        } catch (Exception ex) {
            Toast.makeText(ctx, "未找到可处理磁力的播放器", Toast.LENGTH_SHORT).show();
        }
    }

    public static void launchFeiniaoApp(Context ctx) {
        String[] cmd = {"am", "start", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                "-n", FEINIAO + "/.launcher_Activity"};
        ShellBridge.CmdResult sh = ShellBridge.execShizuku(cmd, 10000);
        if (sh.ok()) return;
        ShellBridge.CmdResult dz = ShellBridge.execDhizuku(ctx, cmd, 10000);
        if (dz.ok()) return;
        try {
            Intent it = ctx.getPackageManager().getLaunchIntentForPackage(FEINIAO);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
            }
        } catch (Exception e) {
            UiEvents.get().log("拉起飞鸟失败: " + e.getMessage());
        }
    }

    public static String launchMagnetBackground(Context ctx, String magnet, String pkg) {
        String target = (pkg == null || pkg.isEmpty()) ? FEINIAO : pkg;
        String[] cmd = {"am", "start", "-a", "android.intent.action.VIEW", "-c", "android.intent.category.BROWSABLE", "-d", magnet, "-p", target};
        ShellBridge.CmdResult sh = ShellBridge.execShizuku(cmd, 12000);
        if (sh.ok()) return "已通过 Shizuku(shell) 拉起 " + target;
        ShellBridge.CmdResult dz = ShellBridge.execDhizuku(ctx, cmd, 12000);
        if (dz.ok()) return "已通过 Dhizuku(Device Owner) 拉起 " + target;
        UiEvents.get().log("后台拉起失败，改发静默通知：sh=" + sh.message + " | dz=" + dz.message);
        return "";
    }

    public static void openCatSearch(Context ctx) {
        copyText(ctx, "请复制搜索词后打开磁力猫粘贴");
    }

    public static void openCatWithKeyword(Context ctx, String keyword) {
        copyText(ctx, keyword);
        Intent it = ctx.getPackageManager().getLaunchIntentForPackage(CAT_SEARCH);
        try {
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                Toast.makeText(ctx, "已复制关键词到剪贴板，在磁力猫搜索框长按粘贴即可", Toast.LENGTH_LONG).show();
                return;
            }
        } catch (Exception ignored) {}
        ShellBridge.execShizuku(new String[]{"am", "start", "-n", CAT_SEARCH + "/com.xkang.activity.ShareActivity"}, 8000);
        Toast.makeText(ctx, "已复制关键词，请切换到磁力猫粘贴搜索", Toast.LENGTH_LONG).show();
    }

    public static void playInAiBrowser(Context ctx, String url) {
        if (url == null || url.isEmpty()) return;
        for (String pkg : AI_BROWSER_PKGS) {
            String[] cmd = {"am", "start", "-a", "android.intent.action.VIEW", "-t", "video/*", "-d", url, "-n", pkg + "/" + AI_PLAYER_CLASS};
            ShellBridge.CmdResult sh = ShellBridge.execShizuku(cmd, 12000);
            if (sh.ok()) {
                UiEvents.get().log("已通过 Shizuku 拉起 AI 视频浏览器播放（" + pkg + "）");
                return;
            }
            ShellBridge.CmdResult dz = ShellBridge.execDhizuku(ctx, cmd, 12000);
            if (dz.ok()) {
                UiEvents.get().log("已通过 Dhizuku 拉起 AI 视频浏览器播放（" + pkg + "）");
                return;
            }
        }
        for (String pkg : AI_BROWSER_PKGS) {
            try {
                Intent it = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*");
                it.setClassName(pkg, AI_PLAYER_CLASS);
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                UiEvents.get().log("已直接拉起 AI 视频浏览器播放（" + pkg + "）");
                return;
            } catch (Exception e) {
                UiEvents.get().log("拉起 " + pkg + " 失败，尝试下一个: " + e.getMessage());
            }
        }
        try {
            Intent fallback = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*");
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(fallback);
        } catch (Exception e) {
            UiEvents.get().log("拉起 AI 视频浏览器失败: " + e.getMessage());
        }
    }

    public static void copyText(Context ctx, String text) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("PikPakBridge", text));
    }
}
