package app.lop.pikpakbridge.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import app.lop.pikpakbridge.core.Engine;
import app.lop.pikpakbridge.core.Launchers;
import app.lop.pikpakbridge.core.MagnetMatcher;
import app.lop.pikpakbridge.core.PikPakParser;
import app.lop.pikpakbridge.core.Prefs;
import app.lop.pikpakbridge.core.UiEvents;
import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.model.PFile;
import app.lop.pikpakbridge.priv.ShellBridge;
import app.lop.pikpakbridge.service.MonitorService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity implements UiEvents.Listener {
    private LinearLayout root;
    private EditText inputEdit;
    private CheckBox showAllCb, nonExactCb, autoWriteCb, autoLaunchCb, useApibayCb, useDmhyCb, proxyForPikpakCb, proxySocksCb;
    private EditText proxyHostEdit, proxyPortEdit, customUrlEdit;
    private Spinner playerSpinner;
    private TextView privStatusTv, logTv, shareSummaryTv;
    private Button monitorBtn;
    private LinearLayout filesContainer, candidatesDirectContainer;
    private final Map<String, LinearLayout> fileCardContainers = new HashMap<>();
    private final Map<String, EditText> fileQueryInputs = new HashMap<>();
    private final Map<String, PFile> knownFiles = new HashMap<>();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable statusRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshStatusViews();
            mainHandler.postDelayed(this, 3000);
        }
    };

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable cardBg(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), Color.parseColor("#DCE3EC"));
        return g;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ShellBridge.ensureListeners();
        requestNotificationPermissionIfNeeded();

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#F3F5F8"));
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, dp(48));
        sv.addView(root);
        setContentView(sv);

        buildHeader();
        buildInputSection();
        buildPrivilegeSection();
        buildMonitorSection();
        buildSourcesSection();
        buildResultsSection();
        buildLogSection();

        UiEvents.get().addListener(this);
        loadSettingsToViews();
        logTv.setText(UiEvents.get().recentLogsText());

        if (Engine.get().lastShare != null) {
            renderShareResult(Engine.get().lastShare, Engine.get().lastShareOrigin);
            for (UiEvents.FileMatch fm : Engine.get().cachedMatches.values()) renderMatchIntoCard(fm);
        }

        handleIntent(getIntent(), true);
        mainHandler.postDelayed(statusRefreshRunnable, 500);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatusViews();
    }

    @Override
    protected void onDestroy() {
        UiEvents.get().removeListener(this);
        mainHandler.removeCallbacks(statusRefreshRunnable);
        super.onDestroy();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5); } catch (Exception ignored) {}
        }
    }

    private void handleIntent(Intent it, boolean fromCreate) {
        if (it == null) return;
        if (it.getBooleanExtra("run_grant_shizuku", false)) {
            it.removeExtra("run_grant_shizuku");
            ShellBridge.connectShizuku(this);
            mainHandler.postDelayed(() -> ShellBridge.requestShizukuPermission(this), 600L);
        }
        if (it.getBooleanExtra("run_grant_dhizuku", false)) {
            it.removeExtra("run_grant_dhizuku");
            mainHandler.postDelayed(() -> ShellBridge.requestDhizukuPermission(this), 600L);
        }
        String testMagnet = it.getStringExtra("test_launch_magnet");
        if (testMagnet != null && !testMagnet.isEmpty()) {
            it.removeExtra("test_launch_magnet");
            final String pkg = it.getStringExtra("test_launch_pkg");
            Launchers.launchMagnetForeground(this, testMagnet, pkg);
        }
        String setDefPlayer = it.getStringExtra("set_default_player");
        if (setDefPlayer != null) {
            it.removeExtra("set_default_player");
            Prefs.sp(this).edit().putString("default_player", setDefPlayer).apply();
            playerSpinner.setSelection("mankson".equals(setDefPlayer) ? 1 : "hiker".equals(setDefPlayer) ? 2 : "chooser".equals(setDefPlayer) ? 3 : 0);
            UiEvents.get().log("默认播放器已设为: " + setDefPlayer);
        }
        String parseOnlyUrl = it.getStringExtra("parse_only_url");
        if (parseOnlyUrl != null && !parseOnlyUrl.trim().isEmpty()) {
            it.removeExtra("parse_only_url");
            Engine.get().runAsync(this, parseOnlyUrl.trim(), "自动测试", false, 0, null);
        }
        if (it.getBooleanExtra("run_selftest", false)) {
            it.removeExtra("run_selftest");
            runPrivilegeSelfTest();
        }
        String action = it.getAction();
        String text = null;
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_PROCESS_TEXT.equals(action)) {
            Object ex = it.getExtras() != null ? it.getExtras().get(Intent.EXTRA_TEXT) : null;
            if (ex == null) ex = it.getStringExtra(Intent.EXTRA_PROCESS_TEXT);
            if (ex == null) ex = it.getStringExtra(Intent.EXTRA_TEXT);
            if (ex != null) text = ex.toString();
        }
        String tileClip = it.getStringExtra("clipboard_text");
        boolean tileAuto = it.getBooleanExtra("auto_run", false);
        if (tileClip != null && !tileClip.trim().isEmpty()) {
            inputEdit.setText(tileClip);
            inputEdit.setSelection(inputEdit.length());
            if (tileAuto) runInput(true);
        } else if (text != null && !text.trim().isEmpty()) {
            inputEdit.setText(text);
            inputEdit.setSelection(inputEdit.length());
            UiEvents.get().log("收到系统分享文本，自动开始解析并匹配。");
            runInput(true);
        }
    }

    private TextView tv(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private Button btn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setMinHeight(dp(38));
        b.setMinimumHeight(dp(38));
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        return b;
    }

    private LinearLayout card(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(cardBg(Color.WHITE, 10));
        box.setPadding(dp(12), dp(10), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        box.setLayoutParams(lp);
        if (title != null) box.addView(tv(title, 15, Color.parseColor("#1A237E"), true));
        return box;
    }

    private LinearLayout row(View... views) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(4);
        r.setLayoutParams(rp);
        for (View v : views) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            r.addView(v, lp);
        }
        return r;
    }

    private EditText edit(String hint, String val, boolean multiline) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(val);
        e.setTextSize(13);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        if (multiline) e.setMinLines(3);
        e.setBackgroundColor(Color.parseColor("#F7F9FC"));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        return e;
    }

    private void buildHeader() {
        TextView h = tv("PikPak 磁力桥", 20, Color.parseColor("#0D47A1"), true);
        root.addView(h);
        root.addView(tv("支持：1) 直接提取链接里的磁力；2) 抓取 PikPak 公开分享的文件与精确字节大小（国内直连、免登录），在磁力索引里按同字节大小匹配磁力；3) 一键发送飞鸟/磁力猫播放器；4) 通过 Shevery/Shizuku 或 Dhizuku 后台接管剪贴板。", 12, Color.parseColor("#455A64"), false));
        root.addView(tv("说明：PikPak 文件本身不含 BT 哈希，无法凭空逆向出磁力；本应用用精确字节大小+文件名匹配出真实存在的磁力，绝不伪造磁力。", 12, Color.parseColor("#8D6E63"), false));
    }

    private void buildInputSection() {
        LinearLayout c = card("输入或分享 PikPak 链接");
        inputEdit = edit("粘贴 https://mypikpak.com/s/... 分享链接或 magnet 链接", "", true);
        c.addView(inputEdit);
        Button b1 = withOnClick(btn("粘贴剪贴板"), v -> pasteFromClipboard());
        Button b2 = withOnClick(btn("解析链接"), v -> runInput(false));
        Button b3 = withOnClick(btn("解析并匹配前5视频"), v -> runInput(true));
        c.addView(row(b1, b2, b3));

        showAllCb = new CheckBox(this);
        showAllCb.setText("显示非视频文件（默认只自动匹配视频）");
        showAllCb.setTextSize(13);
        c.addView(showAllCb);
        nonExactCb = new CheckBox(this);
        nonExactCb.setText("显示大小不同的同名候选（用于手动挑选，不作为自动匹配依据）");
        nonExactCb.setTextSize(13);
        c.addView(nonExactCb);
        root.addView(c);
    }

    private Button withOnClick(Button b, View.OnClickListener l) { b.setOnClickListener(l); return b; }
    private Button withOnClick(Button b) { return b; }

    private Button btn(String text, View.OnClickListener l) { Button b = btn(text); b.setOnClickListener(l); return b; }

    private void buildPrivilegeSection() {
        LinearLayout c = card("特权后端（Shevery/Shizuku + Dhizuku 兼容）");
        privStatusTv = tv("状态读取中…", 12, Color.parseColor("#37474F"), false);
        privStatusTv.setTextIsSelectable(true);
        c.addView(privStatusTv);
        c.addView(row(
                withOnClick(btn("授权 Shevery/Shizuku", v -> {
                    saveSettingsFromViews();
                    ShellBridge.connectShizuku(this);
                    ShellBridge.requestShizukuPermission(this);
                    mainHandler.postDelayed(this::refreshStatusViews, 2000);
                })),
                withOnClick(btn("授权 Dhizuku", v -> {
                    ShellBridge.requestDhizukuPermission(this);
                    mainHandler.postDelayed(this::refreshStatusViews, 2000);
                })),
                withOnClick(btn("特权自检", v -> runPrivilegeSelfTest()))
        ));
        root.addView(c);
    }

    private void buildMonitorSection() {
        LinearLayout c = card("剪贴板自动接管（后台复制 PikPak 链接即转换）");
        autoWriteCb = new CheckBox(this);
        autoWriteCb.setText("自动把“精确字节匹配”的磁力写回剪贴板（默认开）");
        autoWriteCb.setTextSize(13);
        c.addView(autoWriteCb);

        autoLaunchCb = new CheckBox(this);
        autoLaunchCb.setText("自动拉起默认磁力播放器（默认关；开启后优先用特权后台静默拉起）");
        autoLaunchCb.setTextSize(13);
        c.addView(autoLaunchCb);

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        TextView lab = tv("默认播放器:", 13, Color.DKGRAY, false);
        r.addView(lab, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        playerSpinner = new Spinner(this);
        String[] items = {"飞鸟下载器", "磁力猫播放器(mankson)", "海阔视界", "系统选择器"};
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items);
        playerSpinner.setAdapter(ad);
        r.addView(playerSpinner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(r);

        monitorBtn = btn("开启剪贴板自动接管");
        monitorBtn.setOnClickListener(v -> toggleMonitor());
        c.addView(monitorBtn);

        LinearLayout quickRow = row(
                withOnClick(btn("用剪贴板调飞鸟", v -> launchFromClipboardTo(Launchers.FEINIAO))),
                withOnClick(btn("用剪贴板调磁力猫播", v -> launchFromClipboardTo(Launchers.MANKSON))),
                withOnClick(btn("打开磁力猫搜索", v -> Launchers.openCatWithKeyword(this, inputEdit.getText().toString().trim())))
        );
        c.addView(quickRow);
        root.addView(c);
    }

    private void buildSourcesSection() {
        LinearLayout c = card("磁力搜索源与代理设置（保存后立即生效）");
        useApibayCb = new CheckBox(this);
        useApibayCb.setText("启用 Apibay 直连源（支持英文/型号关键词，按文件精确字节大小核验）");
        useApibayCb.setTextSize(13);
        c.addView(useApibayCb);

        useDmhyCb = new CheckBox(this);
        useDmhyCb.setText("启用 DMHY 中文 RSS 源（中文标题友好，通常需要下方代理）");
        useDmhyCb.setTextSize(13);
        c.addView(useDmhyCb);

        LinearLayout ph = new LinearLayout(this);
        ph.setOrientation(LinearLayout.HORIZONTAL);
        proxyHostEdit = edit("代理主机(如 127.0.0.1)", "", false);
        proxyPortEdit = edit("端口(如 7890)", "", false);
        proxyPortEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams hp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f);
        LinearLayout.LayoutParams hp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ph.addView(proxyHostEdit, hp1);
        ph.addView(proxyPortEdit, hp2);
        c.addView(ph);

        proxySocksCb = new CheckBox(this);
        proxySocksCb.setText("使用 SOCKS5 代理（不勾则 HTTP 代理）");
        proxySocksCb.setTextSize(12);
        c.addView(proxySocksCb);

        proxyForPikpakCb = new CheckBox(this);
        proxyForPikpakCb.setText("PikPak 网页解析也走上方代理（默认关，国内直连可抓文件名与大小）");
        proxyForPikpakCb.setTextSize(12);
        c.addView(proxyForPikpakCb);

        customUrlEdit = edit("自定义磁力搜索网址模板（可选），用 {q} 代表搜索词", "", false);
        c.addView(customUrlEdit);

        c.addView(withOnClick(btn("保存源与代理设置"), v -> {
            saveSettingsFromViews();
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show();
            refreshStatusViews();
        }));
        root.addView(c);
    }

    private void buildResultsSection() {
        LinearLayout c = card("解析与匹配结果");
        shareSummaryTv = tv("尚未解析链接。可直接在上方粘贴，或在浏览器复制链接后开启剪贴板接管。", 13, Color.parseColor("#546E7A"), false);
        c.addView(shareSummaryTv);

        LinearLayout actionRow = row(
                withOnClick(btn("匹配当前前5视频", v -> matchTopCurrent(5, false))),
                withOnClick(btn("匹配更多(最多15)", v -> matchTopCurrent(15, false)))
        );
        c.addView(actionRow);

        candidatesDirectContainer = new LinearLayout(this);
        candidatesDirectContainer.setOrientation(LinearLayout.VERTICAL);
        c.addView(candidatesDirectContainer);

        filesContainer = new LinearLayout(this);
        filesContainer.setOrientation(LinearLayout.VERTICAL);
        c.addView(filesContainer);
        root.addView(c);
    }

    private void buildLogSection() {
        LinearLayout c = card("运行日志（不记录你的无关剪贴板内容）");
        c.addView(row(
                withOnClick(btn("刷新特权状态", v -> refreshStatusViews())),
                withOnClick(btn("复制日志", v -> {
                    Launchers.copyText(this, logTv.getText().toString());
                    Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
                })),
                withOnClick(btn("清空日志", v -> logTv.setText("")))
        ));
        logTv = tv("", 11, Color.parseColor("#263238"), false);
        logTv.setTypeface(android.graphics.Typeface.MONOSPACE);
        logTv.setTextIsSelectable(true);
        logTv.setBackgroundColor(Color.parseColor("#F5F7FA"));
        logTv.setPadding(dp(8), dp(8), dp(8), dp(8));
        c.addView(logTv);
        root.addView(c);
    }

    private void loadSettingsToViews() {
        SharedPreferences s = Prefs.sp(this);
        showAllCb.setChecked(s.getBoolean("show_all_files", false));
        nonExactCb.setChecked(s.getBoolean("include_non_exact", false));
        autoWriteCb.setChecked(s.getBoolean("auto_write_clip", true));
        autoLaunchCb.setChecked(s.getBoolean("auto_launch_player", false));
        useApibayCb.setChecked(s.getBoolean("use_apibay", true));
        useDmhyCb.setChecked(s.getBoolean("use_dmhy", false));
        proxyForPikpakCb.setChecked(s.getBoolean("proxy_for_pikpak", false));
        proxySocksCb.setChecked(s.getBoolean("proxy_socks", false));
        proxyHostEdit.setText(s.getString("proxy_host", ""));
        proxyPortEdit.setText(String.valueOf(s.getInt("proxy_port", 7890)));
        customUrlEdit.setText(s.getString("custom_url_tpl", ""));
        String dpKey = s.getString("default_player", "mankson");
        int idx = "mankson".equals(dpKey) ? 1 : "hiker".equals(dpKey) ? 2 : "chooser".equals(dpKey) ? 3 : 0;
        playerSpinner.setSelection(idx);
        refreshStatusViews();
    }

    private void saveSettingsFromViews() {
        String[] keys = {"feiniao", "mankson", "hiker", "chooser"};
        String pk = keys[Math.max(0, Math.min(3, playerSpinner.getSelectedItemPosition()))];
        int port = 0;
        try { port = Integer.parseInt(proxyPortEdit.getText().toString().trim()); } catch (Exception ignored) {}
        Prefs.sp(this).edit()
                .putBoolean("show_all_files", showAllCb.isChecked())
                .putBoolean("include_non_exact", nonExactCb.isChecked())
                .putBoolean("auto_write_clip", autoWriteCb.isChecked())
                .putBoolean("auto_launch_player", autoLaunchCb.isChecked())
                .putBoolean("use_apibay", useApibayCb.isChecked())
                .putBoolean("use_dmhy", useDmhyCb.isChecked())
                .putBoolean("proxy_for_pikpak", proxyForPikpakCb.isChecked())
                .putBoolean("proxy_socks", proxySocksCb.isChecked())
                .putString("proxy_host", proxyHostEdit.getText().toString().trim())
                .putInt("proxy_port", port)
                .putString("custom_url_tpl", customUrlEdit.getText().toString().trim())
                .putString("default_player", pk)
                .apply();
    }

    private void refreshStatusViews() {
        if (privStatusTv == null) return;
        new Thread(() -> {
            String txt = ShellBridge.shizukuStatusText(getApplicationContext());
            mainHandler.post(() -> {
                privStatusTv.setText(txt);
                if (monitorBtn != null) {
                    monitorBtn.setText(MonitorService.isRunning() ? "停止剪贴板自动接管（当前：运行中）" : "开启剪贴板自动接管（当前：已停止）");
                }
            });
        }, "status-refresh").start();
    }

    private void runPrivilegeSelfTest() {
        saveSettingsFromViews();
        UiEvents.get().log("开始特权自检…");
        new Thread(() -> {
            ShellBridge.connectShizuku(this);
            boolean sp = false;
            try { sp = ShizukuSelfCheck.hasPerm(); } catch (Throwable ignored) {}
            if (sp) {
                ShellBridge.CmdResult r = ShellBridge.execShizuku(new String[]{"id"}, 8000);
                UiEvents.get().log("Shizuku id exit=" + r.code + " -> " + r.out.trim() + " " + r.err.trim());
            } else {
                UiEvents.get().log("Shizuku 未授权，跳过 shell id 自检。");
            }
            ShellBridge.CmdResult dz = ShellBridge.execDhizuku(this, new String[]{"id"}, 8000);
            UiEvents.get().log("Dhizuku id exit=" + dz.code + " -> " + dz.out.trim() + " " + dz.err.trim());
            mainHandler.post(this::refreshStatusViews);
        }, "selftest").start();
    }

    private static final class ShizukuSelfCheck {
        static boolean hasPerm() {
            return rikka.shizuku.Shizuku.pingBinder()
                    && rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        }
    }

    private void toggleMonitor() {
        saveSettingsFromViews();
        if (MonitorService.isRunning()) {
            Intent it = new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP);
            startService(it);
        } else {
            ShellBridge.connectShizuku(this);
            Intent it = new Intent(this, MonitorService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(it); else startService(it);
        }
        mainHandler.postDelayed(this::refreshStatusViews, 500);
    }

    private void launchFromClipboardTo(String pkg) {
        String text = readClipboardText();
        List<String> mags = PikPakParser.extractDirectMagnets(text);
        if (!mags.isEmpty()) {
            Launchers.launchMagnetForeground(this, mags.get(0), pkg);
        } else {
            Toast.makeText(this, "剪贴板没有直接磁力链接，请先点「解析并自动匹配」", Toast.LENGTH_SHORT).show();
            inputEdit.setText(text);
        }
    }

    private void pasteFromClipboard() {
        String t = readClipboardText();
        inputEdit.setText(t);
        inputEdit.setSelection(inputEdit.length());
        Toast.makeText(this, "已粘贴剪贴板内容到输入框", Toast.LENGTH_SHORT).show();
    }

    private String readClipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                return cs == null ? "" : cs.toString();
            }
        } catch (Exception ignored) {}
        return "";
    }

    private void runInput(boolean autoMatch) {
        saveSettingsFromViews();
        String text = inputEdit.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, "请先粘贴链接或文本", Toast.LENGTH_SHORT).show();
            return;
        }
        Engine.get().runAsync(this, text, "手动输入", autoMatch, 5, null);
    }

    private void matchTopCurrent(int max, boolean unused) {
        saveSettingsFromViews();
        List<PFile> targets = new ArrayList<>();
        for (PFile f : knownFiles.values()) {
            if (!showAllCb.isChecked() && !f.isVideo()) continue;
            targets.add(f);
        }
        if (targets.isEmpty()) {
            Toast.makeText(this, "当前没有可匹配的文件列表，请先解析链接", Toast.LENGTH_SHORT).show();
            return;
        }
        targets.sort((a, b) -> Long.compare(b.size, a.size));
        int limit = Math.min(max, targets.size());
        for (int i = 0; i < limit; i++) {
            PFile f = targets.get(i);
            new Thread(() -> Engine.get().matchSingle(this, f, queryForFile(f)), "match-batch").start();
        }
    }

    private String queryForFile(PFile f) {
        EditText qe = fileQueryInputs.get(f.id);
        return qe == null ? null : qe.getText().toString().trim();
    }

    private void renderShareResult(PikPakParser.ShareResult sr, String origin) {
        shareSummaryTv.setText("分享标题: " + (sr.title.isEmpty() ? "(未命名)" : sr.title) + "\n来源: " + origin
                + " | 状态: " + sr.shareStatus + " | 目录扫描: " + sr.foldersScanned + " 个 | 文件: " + sr.files.size() + " 个"
                + (sr.truncated ? "\n注意: 部分目录超出网页预加载条数，已显示前段文件" : ""));
        filesContainer.removeAllViews();
        fileCardContainers.clear();
        fileQueryInputs.clear();
        knownFiles.clear();
        candidatesDirectContainer.removeAllViews();

        List<PFile> sorted = new ArrayList<>(sr.files);
        sorted.sort((a, b) -> {
            if (a.isVideo() != b.isVideo()) return a.isVideo() ? -1 : 1;
            return Long.compare(b.size, a.size);
        });
        int shown = 0;
        for (PFile f : sorted) {
            if (!showAllCb.isChecked() && !f.isVideo() && sorted.size() > 20) continue;
            if (shown++ >= 150) break;
            addFileCard(f);
        }
        if (sr.files.isEmpty()) {
            TextView empty = tv("未抓到公开文件列表（可能需要提取码、分享已失效或文件夹权限受限）。请查看日志里的 share_status。", 13, Color.parseColor("#C62828"), false);
            filesContainer.addView(empty);
        }
    }

    private void addFileCard(PFile f) {
        knownFiles.put(f.id, f);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(cardBg(Color.parseColor("#FAFCFF"), 8));
        box.setPadding(dp(10), dp(8), dp(10), dp(10));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(6), 0, dp(6));
        box.setLayoutParams(blp);

        TextView title = tv(f.name + "\n" + PFile.formatSize(f.size) + " (" + f.size + " B)" + (f.hash.isEmpty() ? "" : " | SHA1: " + f.hash.substring(0, Math.min(12, f.hash.length())) + "…"), 13, Color.parseColor("#102027"), true);
        box.addView(title);

        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText qe = edit("自定义搜索关键词（留空自动提取）", "", false);
        qe.setTextSize(12);
        qRow.addView(qe, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button mBtn = btn("搜此词");
        qRow.addView(mBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mBtn.setOnClickListener(v -> {
            saveSettingsFromViews();
            new Thread(() -> Engine.get().matchSingle(this, f, qe.getText().toString().trim()), "match-one").start();
        });
        box.addView(qRow);
        fileQueryInputs.put(f.id, qe);

        box.addView(row(
                withOnClick(btn("匹配磁力"), v -> {
                    saveSettingsFromViews();
                    new Thread(() -> Engine.get().matchSingle(this, f, qe.getText().toString().trim()), "match-one").start();
                }),
                withOnClick(btn("去磁力猫App搜"), v -> Launchers.openCatWithKeyword(this, buildManualKeyword(f))),
                withOnClick(btn("复制文件名"), v -> {
                    Launchers.copyText(this, f.name);
                    Toast.makeText(this, "文件名已复制", Toast.LENGTH_SHORT).show();
                })
        ));

        LinearLayout candBox = new LinearLayout(this);
        candBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(candBox);
        fileCardContainers.put(f.id, candBox);
        filesContainer.addView(box);
    }

    private String buildManualKeyword(PFile f) {
        List<String> q = MagnetMatcher.buildQueries(f.name);
        return q.isEmpty() ? f.name : q.get(0);
    }

    private void renderMatchIntoCard(UiEvents.FileMatch fm) {
        LinearLayout box = fileCardContainers.get(fm.file.id);
        if (box == null) return;
        box.removeAllViews();
        if (fm.candidates.isEmpty()) {
            TextView none = tv("未找到精确字节匹配的磁力。\n· 原因：该文件可能是上传者本地直传、未进入公开磁力索引，或公开索引里关键词不同。\n· 可修改上方「自定义搜索关键词」重搜，或点「去磁力猫App搜」手动确认。", 12, Color.parseColor("#6D4C41"), false);
            box.addView(none);
            return;
        }
        for (Candidate c : fm.candidates) {
            box.addView(candidateView(c));
        }
    }

    private View candidateView(Candidate c) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = cardBg(c.exactSize ? Color.parseColor("#F1F8E9") : Color.parseColor("#FFF8E1"), 6);
        v.setBackground(gd);
        v.setPadding(dp(8), dp(6), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, 0);
        v.setLayoutParams(lp);

        TextView h = tv("【" + c.matchLabel + "】", 13, c.exactSize ? Color.parseColor("#1B5E20") : Color.parseColor("#E65100"), true);
        v.addView(h);
        TextView info = tv(c.title + "\n来源: " + c.source + " | 匹配大小: " + (c.sizeBytes > 0 ? PFile.formatSize(c.sizeBytes) : "未知")
                + " | 相似度: " + c.nameScore + (c.seeders > 0 ? " | 做种: " + c.seeders : ""), 12, Color.parseColor("#37474F"), false);
        info.setTextIsSelectable(true);
        v.addView(info);
        if (c.innerPath != null && !c.innerPath.equals(c.title) && !c.innerPath.isEmpty()) {
            TextView inner = tv("包内文件: " + c.innerPath, 11, Color.parseColor("#546E7A"), false);
            v.addView(inner);
        }
        TextView mt = tv(c.magnet, 11, Color.parseColor("#455A64"), false);
        mt.setTextIsSelectable(true);
        mt.setMaxLines(3);
        mt.setEllipsize(TextUtils.TruncateAt.END);
        v.addView(mt);

        v.addView(row(
                withOnClick(btn("复制磁力"), x -> {
                    Launchers.copyText(this, c.magnet);
                    Toast.makeText(this, "已复制磁力链接", Toast.LENGTH_SHORT).show();
                }),
                withOnClick(btn("飞鸟下载", x -> Launchers.launchMagnetForeground(this, c.magnet, Launchers.FEINIAO))),
                withOnClick(btn("磁力猫播", x -> Launchers.launchMagnetForeground(this, c.magnet, Launchers.MANKSON)))
        ));
        v.addView(row(
                withOnClick(btn("海阔视界", x -> Launchers.launchMagnetForeground(this, c.magnet, Launchers.HIKER))),
                withOnClick(btn("系统选择", x -> Launchers.launchMagnetForeground(this, c.magnet, ""))),
                withOnClick(btn("复制磁力dn", x -> {
                    Launchers.copyText(this, c.title);
                    Toast.makeText(this, "已复制标题", Toast.LENGTH_SHORT).show();
                }))
        ));
        return v;
    }

    @Override
    public void onLog(String line) {
        if (logTv == null) return;
        logTv.append(line + "\n");
    }

    @Override
    public void onShareParsed(String originLabel, PikPakParser.ShareResult result) {
        renderShareResult(result, originLabel);
    }

    @Override
    public void onFileMatch(UiEvents.FileMatch match) {
        renderMatchIntoCard(match);
    }

    @Override
    public void onDirectMagnets(List<Candidate> candidates) {
        candidatesDirectContainer.removeAllViews();
        if (candidates == null || candidates.isEmpty()) return;
        candidatesDirectContainer.addView(tv("从文本直接提取的磁力链接：", 14, Color.parseColor("#0D47A1"), true));
        for (Candidate c : candidates) {
            candidatesDirectContainer.addView(candidateView(c));
        }
    }
}
