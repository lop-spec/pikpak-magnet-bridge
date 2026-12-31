package app.lop.pikpakbridge.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;

import app.lop.pikpakbridge.R;
import app.lop.pikpakbridge.core.Engine;
import app.lop.pikpakbridge.core.Launchers;
import app.lop.pikpakbridge.core.PikPakParser;
import app.lop.pikpakbridge.core.Prefs;
import app.lop.pikpakbridge.core.UiEvents;
import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.priv.ShellBridge;
import app.lop.pikpakbridge.ui.MainActivity;
import app.lop.pikpakbridge.ui.TrampolineActivity;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;

import rikka.shizuku.Shizuku;

public class MonitorService extends Service {
    public static final String ACTION_STOP = "app.lop.pikpakbridge.action.STOP_MONITOR";
    public static final String ACTION_LAUNCH_TEST = "app.lop.pikpakbridge.action.LAUNCH_TEST";
    private static final String FG_CHANNEL = "bridge_fg_min";
    private static final String RESULT_CHANNEL = "bridge_result_silent";
    private static volatile boolean runningFlag = false;
    private static volatile MonitorService sInstance;
    private final java.util.Map<String, Long> selfWrites = Collections.synchronizedMap(new LinkedHashMap<String, Long>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Long> eldest) { return size() > 32; }
    });

    private volatile boolean running = false;
    private Thread worker;
    private volatile Process activeProc;
    private volatile BufferedWriter writer;
    private String lastHandledHash = "";
    private long lastHandledAt = 0L;

    public static boolean isRunning() { return runningFlag; }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        createChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_LAUNCH_TEST.equals(intent.getAction())) {
            final String mg = intent.getStringExtra("magnet");
            final String pkg = intent.getStringExtra("pkg");
            new Thread(() -> {
                String msg = Launchers.launchMagnetBackground(this, mg, pkg);
                UiEvents.get().log("ACTION_LAUNCH_TEST 结果: " + (msg.isEmpty() ? "特权后台拉起未成功，需通知点击" : msg));
            }, "launch-test").start();
            if (!running) {
                running = true;
                runningFlag = true;
                startForeground(1, fgNotification("已就绪（剪贴板监听未开启）"));
            }
            return START_STICKY;
        }
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            shutdownMonitor();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        running = true;
        runningFlag = true;
        Prefs.sp(this).edit().putBoolean("monitor_enabled", true).apply();
        startForeground(1, fgNotification("正在连接特权剪贴板服务…"));
        worker = new Thread(this::monitorLoop, "monitor-loop");
        worker.start();
        UiEvents.get().log("剪贴板接管服务已启动（通知渠道为最低静默级，无铃声无振动）。");
        return START_STICKY;
    }

    private void shutdownMonitor() {
        running = false;
        runningFlag = false;
        Prefs.sp(this).edit().putBoolean("monitor_enabled", false).apply();
        closePipe();
        if (worker != null) worker.interrupt();
        stopForeground(true);
        stopSelf();
        UiEvents.get().log("剪贴板接管服务已停止。");
    }

    @Override
    public void onDestroy() {
        sInstance = null;
        running = false;
        runningFlag = false;
        closePipe();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void monitorLoop() {
        long lastAuthNotice = 0L;
        while (running) {
            try {
                boolean attached = ShellBridge.connectShizuku(this);
                boolean perm = false;
                String permDetail = "not-attached";
                try {
                    perm = attached && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
                    permDetail = attached ? String.valueOf(Shizuku.checkSelfPermission()) : "binder-null";
                } catch (Throwable t) {
                    permDetail = "err:" + t.getMessage();
                }
                UiEvents.get().log("监听轮询: binderAttached=" + attached + " permGranted=" + perm + " (" + permDetail + ")");
                if (!perm) {
                    Notification n = fgNotification("点击打开应用，授予 Shevery/Shizuku 剪贴板特权");
                    NotificationManager nm = getSystemService(NotificationManager.class);
                    if (nm != null) nm.notify(1, n);
                    if (System.currentTimeMillis() - lastAuthNotice > 30000) {
                        lastAuthNotice = System.currentTimeMillis();
                    }
                    Thread.sleep(4000);
                    continue;
                }
                spawnAndRead();
                if (running) {
                    Thread.sleep(2500L);
                }
            } catch (InterruptedException ie) {
                if (!running) break;
            } catch (Throwable t) {
                UiEvents.get().log("监听循环异常: " + t);
                try { Thread.sleep(3500L); } catch (InterruptedException ignored) { if (!running) break; }
            }
        }
    }

    private void spawnAndRead() throws Exception {
        String cp = getApplicationInfo().sourceDir;
        String[] cmd = {"app_process", "-Djava.class.path=" + cp, "/system/bin", "--nice-name=pikpak_bridge_clip",
                "app.lop.pikpakbridge.privileged.PrivilegedClipMain"};
        UiEvents.get().log("正在启动 shell 级剪贴板桥接进程…");
        Process p = ShellBridge.newShizukuProcess(cmd, new String[]{"CLASSPATH=" + cp});
        activeProc = p;
        writer = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8));
        StringBuilder stderrTail = new StringBuilder();
        Thread errThread = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = br.readLine()) != null) {
                    synchronized (stderrTail) {
                        stderrTail.append(l).append('\n');
                        if (stderrTail.length() > 3000) stderrTail.delete(0, stderrTail.length() - 1500);
                    }
                }
            } catch (Throwable ignored) {}
        }, "clip-stderr");
        errThread.setDaemon(true);
        errThread.start();

        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (running && (line = br.readLine()) != null) {
                handleLine(line);
            }
        } finally {
            int code = -999;
            try { p.waitFor(); code = p.exitValue(); } catch (Exception ignored) {}
            closePipe();
            synchronized (stderrTail) {
                String tail = stderrTail.toString().trim();
                if (!tail.isEmpty()) UiEvents.get().log("桥接进程 stderr: " + tail.substring(Math.max(0, tail.length() - 800)));
            }
            if (running) UiEvents.get().log("剪贴板桥接进程退出 (exit=" + code + ")，稍后自动重连。");
        }
    }

    private void handleLine(String line) {
        if (line.startsWith("READY\t")) {
            String uid = line.substring(6).trim();
            UiEvents.get().log("剪贴板特权桥接进程就绪！运行 UID=" + uid + (uid.equals("2000") ? " (shell，后台可读剪贴板)" : ""));
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(1, fgNotification("剪贴板监听中 (UID " + uid + ")，复制 PikPak 链接即可自动识别"));
        } else if (line.startsWith("CLIP\t")) {
            try {
                String text = new String(Base64.getDecoder().decode(line.substring(5)), StandardCharsets.UTF_8);
                onClipboardText(text);
            } catch (Exception e) {
                UiEvents.get().log("剪贴板解码失败: " + e.getMessage());
            }
        } else if (line.startsWith("ERR\t") || line.startsWith("FATAL\t")) {
            try {
                String msg = new String(Base64.getDecoder().decode(line.substring(line.indexOf('\t') + 1)), StandardCharsets.UTF_8);
                UiEvents.get().log("剪贴板桥接报错: " + msg);
            } catch (Exception ignored) {}
        } else if (line.startsWith("ACK\t")) {
            // write ack, no spam log needed
        }
    }

    public static void writeClipboardStatic(String text) {
        MonitorService s = sInstance;
        if (s != null) s.writeClipboardPrivileged(text);
    }

    private void onClipboardText(String text) {
        if (text == null || text.trim().isEmpty()) return;
        String h = sha(text.trim());
        Long selfAt = selfWrites.get(h);
        if (selfAt != null && System.currentTimeMillis() - selfAt < 60000L) return;
        boolean relevant = !PikPakParser.extractShareLinks(text).isEmpty() || !PikPakParser.extractDirectMagnets(text).isEmpty()
                || !PikPakParser.extractHttpDirectLinks(text).isEmpty();
        if (!relevant) return;
        long now = System.currentTimeMillis();
        if (h.equals(lastHandledHash) && now - lastHandledAt < 20000L) return;
        lastHandledHash = h;
        lastHandledAt = now;

        new Thread(() -> {
            Engine.get().runSync(this, text, "剪贴板自动捕获", true, 5, (best, matches) -> {
                List<Candidate> actionable = new ArrayList<>();
                List<Candidate> httpDirect = new ArrayList<>();
                List<Candidate> streamDirect = new ArrayList<>();
                int directCnt = 0;
                for (Candidate c : best) {
                    if ("pikpak_stream".equals(c.source)) { streamDirect.add(c); continue; }
                    if ("http".equals(c.source)) { httpDirect.add(c); continue; }
                    if ("direct".equals(c.source)) { actionable.add(c); directCnt++; }
                    else if (c.exactSize && c.nameScore >= 20) actionable.add(c);
                }
                boolean autoWrite = Prefs.sp(this).getBoolean("auto_write_clip", true);
                boolean autoLaunch = Prefs.sp(this).getBoolean("auto_launch_player", true);
                if (!streamDirect.isEmpty()) {
                    String url = streamDirect.get(0).magnet;
                    if (autoWrite) writeClipboardPrivileged(url);
                    UiEvents.get().log("捕获到 PikPak 分享，已解析 " + streamDirect.size() + " 个原画直链，拉起到 AI 视频浏览器播放…");
                    if (autoLaunch) Launchers.playInAiBrowser(this, url);
                    postStreamNotification(streamDirect.size());
                    return;
                }
                String magnetText = null;
                if (!httpDirect.isEmpty() && actionable.isEmpty()) {
                    String url = httpDirect.get(0).magnet;
                    if (autoWrite) writeClipboardPrivileged(url);
                    UiEvents.get().log("捕获到 HTTP 直链，已写入剪贴板，拉起飞鸟自动识别播放…");
                    if (autoLaunch) Launchers.launchFeiniaoApp(this);
                    postHttpNotification(url);
                    return;
                }
                if (!actionable.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (Candidate c : actionable) { if (sb.length() > 0) sb.append('\n'); sb.append(c.magnet); }
                    magnetText = sb.toString();
                    if (autoWrite) {
                        writeClipboardPrivileged(magnetText);
                        UiEvents.get().log("已自动把 " + actionable.size() + " 条磁力写回剪贴板（直接磁力 " + directCnt + " 条，精确字节匹配 " + (actionable.size() - directCnt) + " 条）。");
                    }
                    if (autoLaunch) {
                        String msg = Launchers.launchMagnetBackground(this, actionable.get(0).magnet, Prefs.defaultPlayerPkg(this));
                        UiEvents.get().log("自动拉起飞鸟/默认播放器: " + (msg.isEmpty() ? "未成功，改由通知按钮拉起" : msg));
                    }
                } else {
                    UiEvents.get().log("剪贴板链接解析完成，暂未找到精确字节匹配的磁力（可打开应用手动点选相近候选）。");
                }
                postResultNotification(actionable, magnetText);
            });
        }, "clip-pipeline").start();
    }

    private void postStreamNotification(int count) {
        PendingIntent piMain = PendingIntent.getActivity(this, 104,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, RESULT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("PikPak 原画直链已就绪")
                .setContentText("已解析 " + count + " 个视频直链，正在拉起 AI 视频浏览器播放（点开可选集）")
                .setContentIntent(piMain)
                .setAutoCancel(true)
                .setSound(null)
                .setVibrate(new long[]{0});
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(1003, b.build());
    }

    private void postHttpNotification(String url) {
        PendingIntent piMain = PendingIntent.getActivity(this, 103,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, RESULT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("HTTP 直链已就绪")
                .setContentText("已复制到剪贴板并拉起飞鸟；也可点下方按钮直接拉起")
                .setContentIntent(piMain)
                .setAutoCancel(true)
                .setSound(null)
                .setVibrate(new long[]{0});
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(1002, b.build());
    }

    private void writeClipboardPrivileged(String text) {
        selfWrites.put(sha(text.trim()), System.currentTimeMillis());
        BufferedWriter w = writer;
        if (w != null) {
            try {
                synchronized (w) {
                    w.write("SET\t" + Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)) + "\n");
                    w.flush();
                    return;
                }
            } catch (Exception ignored) {}
        }
        Launchers.copyText(getApplicationContext(), text);
    }

    private void postResultNotification(List<Candidate> exacts, String magnetText) {
        String text = exacts.isEmpty() ? "未找到精确匹配磁力，点击查看解析详情或手动候选"
                : "找到 " + exacts.size() + " 条精确字节匹配磁力（点击查看）";
        PendingIntent piMain = PendingIntent.getActivity(this, 100,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, RESULT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("PikPak 磁力桥解析结果")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text + (magnetText != null ? "\n点下方按钮直接送入下载器：剪贴板也" + (magnetText != null ? "可粘贴" : "") + "" : "")))
                .setContentIntent(piMain)
                .setAutoCancel(true)
                .setSound(null)
                .setVibrate(new long[]{0});
        if (magnetText != null) {
            String first = magnetText.split("\n")[0];
            b.addAction(0, "磁力猫播", actionPi("mankson", first, 102));
            b.addAction(0, "飞鸟下载器", actionPi("feiniao", first, 101));
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(1001, b.build());
    }

    private PendingIntent actionPi(String tag, String magnet, int req) {
        Intent i = new Intent(this, TrampolineActivity.class);
        i.putExtra("mode", "launch_magnet");
        i.putExtra("magnet", magnet);
        i.putExtra("pkg", Launchers.playerPkg(tag));
        return PendingIntent.getActivity(this, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel fg = new NotificationChannel(FG_CHANNEL, "后台剪贴板监听(静默)", NotificationManager.IMPORTANCE_MIN);
        fg.setSound(null, null);
        fg.enableVibration(false);
        fg.setShowBadge(false);
        nm.createNotificationChannel(fg);

        NotificationChannel rc = new NotificationChannel(RESULT_CHANNEL, "解析结果通知(静默)", NotificationManager.IMPORTANCE_LOW);
        rc.setSound(null, null);
        rc.enableVibration(false);
        nm.createNotificationChannel(rc);
    }

    private Notification fgNotification(String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, MonitorService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, FG_CHANNEL) : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("PikPak 磁力桥剪贴板监听")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setSound(null)
                .setVibrate(new long[]{0})
                .addAction(0, "停止监听", stop)
                .build();
    }

    private void closePipe() {
        try { if (writer != null) { writer.close(); writer = null; } } catch (Exception ignored) {}
        try { if (activeProc != null) { activeProc.destroy(); activeProc = null; } } catch (Exception ignored) {}
    }

    private static String sha(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) { return String.valueOf(s.hashCode()); }
    }
}
