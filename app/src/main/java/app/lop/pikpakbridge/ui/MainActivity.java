package app.lop.pikpakbridge.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity implements UiEvents.Listener {
    private static final int BG = Color.parseColor("#F4F6FB");
    private static final int CARD = Color.WHITE;
    private static final int INK = Color.parseColor("#111827");
    private static final int MUTED = Color.parseColor("#6B7280");
    private static final int PRIMARY = Color.parseColor("#4F46E5");
    private static final int PRIMARY_SOFT = Color.parseColor("#EEF2FF");

    private TextView monitorPill, statusLine;
    private LinearLayout inputEditHolder;
    private android.widget.EditText inputEdit;
    private LinearLayout resultsBox;
    private final Map<String, LinearLayout> fileStateBoxes = new LinkedHashMap<>();
    private final List<PFile> currentFiles = new ArrayList<>();
    private int visibleCount = 6;
    private String currentShareTitle = "";
    private String currentOrigin = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable monitorTick = new Runnable() {
        @Override public void run() {
            updateMonitorPill();
            mainHandler.postDelayed(this, 3000L);
        }
    };

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable outlined(int fill, int stroke, int radiusDp) {
        GradientDrawable g = round(fill, radiusDp);
        g.setStroke(dp(1), stroke);
        return g;
    }

    private LinearLayout cardBox() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackground(round(CARD, 20));
        b.setElevation(dp(3));
        b.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        b.setLayoutParams(lp);
        return b;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1.08f);
        return t;
    }

    private TextView pill(String label, int bgColor, int fgColor, View.OnClickListener l) {
        TextView t = text(label, 13, fgColor, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(14), dp(9), dp(14), dp(9));
        GradientDrawable bg = round(bgColor, 100);
        RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(Color.argb(40, fgColor >> 16 & 255, fgColor >> 8 & 255, fgColor & 255)), bg, round(Color.WHITE, 100));
        t.setBackground(bg);
        if (Build.VERSION.SDK_INT >= 23) t.setForeground(ripple);
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView flexPill(String label, int bgColor, int fgColor, float weight, View.OnClickListener l) {
        TextView t = pill(label, bgColor, fgColor, l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(0, 0, weight > 0 ? dp(8) : 0, 0);
        if (weight == 1 && l != null) lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private LinearLayout hRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        r.setLayoutParams(lp);
        return r;
    }

    private TextView badge(String label, int bg, int fg) {
        TextView b = text(label, 11, fg, true);
        b.setBackground(round(bg, 100));
        b.setPadding(dp(9), dp(3), dp(9), dp(3));
        b.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(6), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ShellBridge.ensureListeners();
        requestNotifPerm();

        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setClipToPadding(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(36));
        sv.addView(root);
        setContentView(sv);

        // Header: title + monitor pill + menu
        LinearLayout header = hRow();
        header.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("磁力桥", 26, INK, true);
        titleCol.addView(title);
        TextView sub = text("PikPak 分享直链秒播，磁力一键起飞鸟", 13, MUTED, false);
        sub.setPadding(0, dp(2), 0, 0);
        titleCol.addView(sub);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        monitorPill = pill("● 监听中", Color.parseColor("#DCFCE7"), Color.parseColor("#15803D"), v -> toggleMonitor());
        monitorPill.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        header.addView(monitorPill);

        TextView more = text("⋯", 24, INK, true);
        more.setGravity(Gravity.CENTER);
        more.setPadding(dp(10), 0, dp(2), 0);
        more.setOnClickListener(this::showOverflowMenu);
        header.addView(more);
        root.addView(header);

        TextView hint = text("PikPak 分享链接直接提取原画直链交给 AI 视频浏览器播放（无需磁力与会员）；磁力链直接拉起飞鸟；HTTP 直链复制给飞鸟识别。", 12, MUTED, false);
        hint.setPadding(dp(2), dp(8), dp(2), dp(14));
        root.addView(hint);

        // Input card
        LinearLayout inputCard = cardBox();
        inputEdit = new android.widget.EditText(this);
        inputEdit.setHint("粘贴 PikPak 链接、磁力或 HTTP 直链…");
        inputEdit.setHintTextColor(Color.parseColor("#9CA3AF"));
        inputEdit.setTextColor(INK);
        inputEdit.setTextSize(14);
        inputEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        inputEdit.setMinLines(2);
        inputEdit.setMaxLines(4);
        inputEdit.setGravity(Gravity.TOP);
        inputEdit.setBackground(round(Color.parseColor("#F3F4F6"), 14));
        inputEdit.setPadding(dp(14), dp(12), dp(14), dp(12));
        inputCard.addView(inputEdit);

        LinearLayout btnRow = hRow();
        TextView pasteRun = flexPill("粘贴并转换", PRIMARY, Color.WHITE, 1.3f, v -> {
            String clip = readClip();
            if (!clip.trim().isEmpty()) {
                inputEdit.setText(clip);
                inputEdit.setSelection(inputEdit.length());
                runConvert(clip);
            } else {
                Toast.makeText(this, "剪贴板为空，请先复制链接", Toast.LENGTH_SHORT).show();
            }
        });
        TextView convertBtn = flexPill("转换", PRIMARY_SOFT, PRIMARY, 1f, v -> {
            savePrefsHidden();
            runConvert(inputEdit.getText().toString());
        });
        LinearLayout.LayoutParams r1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f);
        r1.setMargins(0, 0, dp(8), 0);
        pasteRun.setLayoutParams(r1);
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r2.setMargins(dp(4), 0, 0, 0);
        convertBtn.setLayoutParams(r2);
        btnRow.addView(pasteRun);
        btnRow.addView(convertBtn);
        inputCard.addView(btnRow);
        root.addView(inputCard);

        statusLine = text("", 13, PRIMARY, true);
        statusLine.setPadding(dp(4), 0, dp(4), dp(8));
        statusLine.setVisibility(View.GONE);
        root.addView(statusLine);

        // Results container
        resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(resultsBox);
        renderEmptyState();

        UiEvents.get().addListener(this);
        Prefs.sp(this).edit().putBoolean("auto_write_clip", true).putBoolean("include_non_exact", true).apply();

        if (Engine.get().lastShare != null) {
            showShareResult(Engine.get().lastShareOrigin, Engine.get().lastShare, true);
            for (PFile f : currentFiles) {
                UiEvents.FileMatch fm = Engine.get().cachedMatches.get(f.id);
                if (fm != null) updateFileCard(fm);
            }
        }
        handleIntent(getIntent());
        updateMonitorPill();
        mainHandler.postDelayed(monitorTick, 2500L);
    }

    private void requestNotifPerm() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5); } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateMonitorPill();
    }

    @Override
    protected void onDestroy() {
        UiEvents.get().removeListener(this);
        mainHandler.removeCallbacks(monitorTick);
        super.onDestroy();
    }

    private void handleIntent(Intent it) {
        if (it == null) return;
        if (it.getBooleanExtra("run_grant_shizuku", false)) {
            it.removeExtra("run_grant_shizuku");
            ShellBridge.connectShizuku(this);
            mainHandler.postDelayed(() -> ShellBridge.requestShizukuPermission(this), 500L);
        }
        if (it.getBooleanExtra("run_grant_dhizuku", false)) {
            it.removeExtra("run_grant_dhizuku");
            mainHandler.postDelayed(() -> ShellBridge.requestDhizukuPermission(this), 500L);
        }
        String testMagnet = it.getStringExtra("test_launch_magnet");
        if (testMagnet != null && !testMagnet.isEmpty()) {
            it.removeExtra("test_launch_magnet");
            Launchers.launchMagnetForeground(this, testMagnet, it.getStringExtra("test_launch_pkg"));
        }
        String setDef = it.getStringExtra("set_default_player");
        if (setDef != null) {
            it.removeExtra("set_default_player");
            Prefs.sp(this).edit().putString("default_player", setDef).apply();
            UiEvents.get().log("默认播放器已设为: " + setDef);
        }
        String parseOnly = it.getStringExtra("parse_only_url");
        if (parseOnly != null && !parseOnly.trim().isEmpty()) {
            it.removeExtra("parse_only_url");
            runConvert(parseOnly.trim(), false);
        }
        if (it.getBooleanExtra("run_selftest", false)) {
            it.removeExtra("run_selftest");
            runSelftest();
        }

        String text = null;
        String act = it.getAction();
        if (Intent.ACTION_SEND.equals(act) || Intent.ACTION_PROCESS_TEXT.equals(act)) {
            if (it.getStringExtra(Intent.EXTRA_TEXT) != null) text = it.getStringExtra(Intent.EXTRA_TEXT);
            if (text == null) text = it.getStringExtra(Intent.EXTRA_PROCESS_TEXT);
        }
        String clipExtra = it.getStringExtra("clipboard_text");
        if (clipExtra != null && !clipExtra.trim().isEmpty()) {
            text = clipExtra;
        }
        if (text != null && !text.trim().isEmpty()) {
            inputEdit.setText(text);
            inputEdit.setSelection(inputEdit.length());
            runConvert(text);
        }
    }

    private void savePrefsHidden() {
        // Clean fixed defaults; no user-facing option clutter.
        Prefs.sp(this).edit().putBoolean("auto_write_clip", true).putBoolean("include_non_exact", true).apply();
    }

    private void runConvert(String text) {
        runConvert(text, true);
    }

    private volatile boolean autoPlayStreamOnResult = false;

    private void runConvert(String text, boolean autoMatch) {
        autoPlayStreamOnResult = autoMatch;
        if (text == null || text.trim().isEmpty()) {
            Toast.makeText(this, "先粘贴一个链接吧", Toast.LENGTH_SHORT).show();
            return;
        }
        savePrefsHidden();
        text = text.trim();
        inputEdit.setText(text);
        statusLine.setVisibility(View.VISIBLE);
        statusLine.setText("正在解析并匹配磁力…");
        // Clear stale file cards immediately so user sees fresh progress
        resultsBox.removeAllViews();
        fileStateBoxes.clear();
        currentFiles.clear();
        visibleCount = 6;
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(PRIMARY));
        LinearLayout box = cardBox();
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(pb, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView t = text("正在读取分享目录并匹配磁力，请稍候…", 14, MUTED, false);
        t.setPadding(dp(12), 0, 0, 0);
        r.addView(t);
        box.addView(r);
        resultsBox.addView(box);

        Engine.get().runAsync(this, text, "手动转换", autoMatch, 6, null);
    }

    private void renderEmptyState() {
        LinearLayout box = cardBox();
        TextView t = text("还没有结果\n\n点上方「粘贴并转换」马上开始；开启右上角「监听中」后，在浏览器或其他 App 里复制 PikPak 分享链接，就会自动转换并写回磁力。", 14, MUTED, false);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(t);
        resultsBox.addView(box);
    }

    private void showShareResult(String origin, PikPakParser.ShareResult sr) {
        showShareResult(origin, sr, false);
    }

    private void showShareResult(String origin, PikPakParser.ShareResult sr, boolean keepProgress) {
        resultsBox.removeAllViews();
        fileStateBoxes.clear();
        currentFiles.clear();
        currentShareTitle = sr.title;
        currentOrigin = origin;

        if (sr.files.isEmpty()) {
            statusLine.setVisibility(View.VISIBLE);
            statusLine.setText("解析完成，但没有拿到公开文件列表");
            LinearLayout box = cardBox();
            box.addView(text(sr.title.isEmpty() ? "分享不可公开读取" : sr.title, 15, INK, true));
            TextView msg = text("PikPak 状态：" + (sr.shareStatus.isEmpty() ? "无公开文件" : sr.shareStatus + " " + sr.shareStatusText) +
                    "\n可能是需要提取码、分享已失效或已被锁区限制。\n可以直接在 PikPak 里转存，或把里面的磁力链接复制过来。", 13, MUTED, false);
            msg.setPadding(0, dp(8), 0, dp(8));
            box.addView(msg);
            resultsBox.addView(box);
            return;
        }

        List<PFile> videos = new ArrayList<>();
        List<PFile> others = new ArrayList<>();
        for (PFile f : sr.files) { if (f.isVideo()) videos.add(f); else others.add(f); }
        videos.sort((a, b) -> Long.compare(b.size, a.size));
        others.sort((a, b) -> Long.compare(b.size, a.size));
        currentFiles.addAll(videos);
        currentFiles.addAll(others);

        statusLine.setVisibility(View.VISIBLE);
        statusLine.setText(videos.size() + " 个视频已就绪，正在为你匹配磁力…");
        renderFileCardsUpTo(Math.min(6, currentFiles.size()));
    }

    private void renderFileCardsUpTo(int count) {
        // Rebuild cards from currentFiles[0..count) plus preserve cached states
        resultsBox.removeAllViews();
        fileStateBoxes.clear();

        LinearLayout sumCard = cardBox();
        sumCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView st = text(currentShareTitle.isEmpty() ? "解析结果" : currentShareTitle, 15, INK, true);
        st.setMaxLines(2);
        st.setEllipsize(TextUtils.TruncateAt.END);
        sumCard.addView(st);
        int videosN = 0;
        for (PFile f : currentFiles) if (f.isVideo()) videosN++;
        TextView sub = text("共 " + currentFiles.size() + " 个文件（视频 " + videosN + " 个）· 优先展示体积最大的文件", 12, MUTED, false);
        sub.setPadding(0, dp(4), 0, 0);
        sumCard.addView(sub);
        resultsBox.addView(sumCard);

        int limit = Math.min(count, currentFiles.size());
        for (int i = 0; i < limit; i++) {
            PFile f = currentFiles.get(i);
            resultsBox.addView(buildFileCard(f));
            UiEvents.FileMatch cached = Engine.get().cachedMatches.get(f.id);
            if (cached != null) updateFileCard(cached);
        }
        if (limit < currentFiles.size()) {
            LinearLayout wrap = new LinearLayout(this);
            wrap.setGravity(Gravity.CENTER);
            wrap.setPadding(0, dp(4), 0, dp(8));
            TextView moreBtn = pill("展开更多文件（还有 " + (currentFiles.size() - limit) + " 个）", PRIMARY_SOFT, PRIMARY, v -> {
                int next = Math.min(visibleCount + 12, currentFiles.size());
                visibleCount = next;
                renderFileCardsUpTo(next);
                // Trigger match for newly revealed videos that don't have cache yet
                int matched = 0;
                for (int i = 0; i < next && matched < 6; i++) {
                    PFile f = currentFiles.get(i);
                    if (!Engine.get().cachedMatches.containsKey(f.id)) {
                        matched++;
                        matchOneAsync(f);
                    }
                }
            });
            wrap.addView(moreBtn);
            resultsBox.addView(wrap);
        }
    }

    private LinearLayout buildFileCard(PFile f) {
        LinearLayout card = cardBox();
        card.setBackground(outlined(CARD, Color.parseColor("#E5E7EB"), 18));
        card.setElevation(dp(1));

        TextView name = text(f.name, 14, INK, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);

        TextView size = text(PFile.formatSize(f.size) + " (" + String.format(Locale.US, "%,d", f.size) + " B)", 12, MUTED, false);
        size.setPadding(0, dp(4), 0, dp(8));
        card.addView(size);

        LinearLayout state = new LinearLayout(this);
        state.setOrientation(LinearLayout.VERTICAL);
        LinearLayout loading = new LinearLayout(this);
        loading.setOrientation(LinearLayout.HORIZONTAL);
        loading.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminateTintList(ColorStateList.valueOf(PRIMARY));
        loading.addView(pb, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView wait = text("  等待匹配磁力…", 12, MUTED, false);
        loading.addView(wait);
        state.addView(loading);

        LinearLayout btnLine = hRow();
        btnLine.addView(flexPill("立即找磁力", PRIMARY, Color.WHITE, 1f, v -> matchOneAsync(f)));
        state.addView(btnLine);

        card.addView(state);
        fileStateBoxes.put(f.id, state);
        return card;
    }

    private void matchOneAsync(PFile f) {
        LinearLayout box = fileStateBoxes.get(f.id);
        if (box != null) {
            box.removeAllViews();
            TextView t = text("正在匹配 " + f.name + " …", 12, MUTED, false);
            box.addView(t);
        }
        new Thread(() -> Engine.get().matchSingle(this, f, null), "match-ui").start();
    }

    private void updateFileCard(UiEvents.FileMatch fm) {
        LinearLayout box = fileStateBoxes.get(fm.file.id);
        if (box == null) return;
        box.removeAllViews();

        if (fm.candidates.isEmpty()) {
            LinearLayout r = hRow();
            r.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView no = text("未找到同大小磁力 ", 12, Color.parseColor("#92400E"), false);
            r.addView(no);
            TextView go = pill("去磁力猫搜片名", Color.parseColor("#FEF3C7"), Color.parseColor("#92400E"), v -> {
                List<String> qs = MagnetMatcher.buildQueries(fm.file.name);
                String kw = qs.isEmpty() ? fm.file.name : qs.get(0);
                Launchers.openCatWithKeyword(this, kw);
            });
            go.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            r.addView(go);
            box.addView(r);
            return;
        }

        boolean hasExact = false;
        for (Candidate c : fm.candidates) if (c.exactSize || "direct".equals(c.source)) hasExact = true;
        for (int i = 0; i < fm.candidates.size(); i++) {
            Candidate c = fm.candidates.get(i);
            box.addView(buildCandidateBlock(c, hasExact && !c.exactSize && i >= 1));
        }
    }

    private View buildCandidateBlock(Candidate c, boolean hideSecondaryStyle) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(0, dp(6), 0, dp(8));

        boolean isStream = "pikpak_stream".equals(c.source);
        if (isStream && c.title != null && !c.title.isEmpty()) {
            TextView titleTv = text(c.title, 14, INK, true);
            titleTv.setMaxLines(2);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            titleTv.setPadding(0, 0, 0, dp(4));
            v.addView(titleTv);
        }

        LinearLayout bRow = new LinearLayout(this);
        bRow.setOrientation(LinearLayout.HORIZONTAL);
        bRow.setGravity(Gravity.CENTER_VERTICAL);
        boolean isHttp = "http".equals(c.source) || c.magnet.startsWith("http");
        if (isStream) {
            bRow.addView(badge("原画直链", Color.parseColor("#DCFCE7"), Color.parseColor("#15803D")));
        } else if (isHttp) {
            bRow.addView(badge("HTTP 直链", Color.parseColor("#DBEAFE"), Color.parseColor("#1D4ED8")));
        } else if ("direct".equals(c.source)) {
            bRow.addView(badge("磁力链接", Color.parseColor("#DBEAFE"), Color.parseColor("#1D4ED8")));
        } else if (c.exactSize) {
            bRow.addView(badge("精确匹配", Color.parseColor("#DCFCE7"), Color.parseColor("#15803D")));
        } else {
            bRow.addView(badge("大小不同 · 相近", Color.parseColor("#FEF3C7"), Color.parseColor("#B45309")));
        }
        TextView metaTv = text(isStream ? PFile.formatSize(c.sizeBytes) + " · 国内直连免会员播放"
                : (isHttp ? "HTTP 直链 · 复制给飞鸟自动识别" : (c.sizeBytes > 0 ? PFile.formatSize(c.sizeBytes) + (c.seeders > 0 ? " · 做种 " + c.seeders : "") : "来自链接")), 11, MUTED, false);
        metaTv.setSingleLine(true);
        metaTv.setEllipsize(TextUtils.TruncateAt.END);
        bRow.addView(metaTv);
        v.addView(bRow);

        TextView mt = text(c.magnet, 11, Color.parseColor("#6B7280"), false);
        mt.setTypeface(Typeface.MONOSPACE);
        mt.setSingleLine(true);
        mt.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        mt.setBackground(round(Color.parseColor("#F8FAFC"), 8));
        mt.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, dp(4), 0, dp(8));
        v.addView(mt, mlp);
        mt.setOnClickListener(x -> {
            copyText(c.magnet);
            Toast.makeText(this, isHttp ? "链接已复制" : "磁力已复制", Toast.LENGTH_SHORT).show();
        });

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        v.addView(actions, ap);

        TextView bFeiniao = pill(isStream ? "AI浏览器播" : "飞鸟播", PRIMARY, Color.WHITE,
                x -> { if (isStream) openInAiBrowser(c); else openInFeiniao(c); });
        LinearLayout.LayoutParams wf = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f);
        wf.setMargins(0, 0, dp(8), 0);
        bFeiniao.setLayoutParams(wf);
        bFeiniao.setPadding(dp(6), dp(9), dp(6), dp(9));
        actions.addView(bFeiniao);
        if (!isHttp && !isStream) {
            TextView bMankson = pill("磁力猫", PRIMARY_SOFT, PRIMARY, x -> Launchers.launchMagnetForeground(this, c.magnet, Launchers.MANKSON));
            LinearLayout.LayoutParams wm = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            wm.setMargins(0, 0, dp(8), 0);
            bMankson.setLayoutParams(wm);
            bMankson.setPadding(dp(6), dp(9), dp(6), dp(9));
            actions.addView(bMankson);
        }
        TextView bCopy = pill(isHttp ? "复制链接" : "复制", Color.parseColor("#F3F4F6"), INK, x -> {
            copyText(c.magnet);
            Toast.makeText(this, isHttp ? "链接已复制到剪贴板" : "磁力已复制到剪贴板", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams wc = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bCopy.setLayoutParams(wc);
        bCopy.setPadding(dp(6), dp(9), dp(6), dp(9));
        actions.addView(bCopy);
        return v;
    }

    private void openInAiBrowser(Candidate c) {
        copyText(c.magnet);
        new Thread(() -> Launchers.playInAiBrowser(this, c.magnet), "open-aibrowser").start();
        Toast.makeText(this, "已交给 AI 视频浏览器播放（直链也已复制）", Toast.LENGTH_SHORT).show();
    }

    private void openInFeiniao(Candidate c) {
        if ("http".equals(c.source) || c.magnet.startsWith("http")) {
            copyText(c.magnet);
            new Thread(() -> Launchers.launchFeiniaoApp(this), "open-feiniao").start();
            Toast.makeText(this, "直链已复制并拉起飞鸟（自动识别剪贴板）", Toast.LENGTH_SHORT).show();
        } else {
            Launchers.launchMagnetForeground(this, c.magnet, Launchers.FEINIAO);
        }
    }

    private void toggleMonitor() {
        if (MonitorService.isRunning()) {
            Intent it = new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP);
            startService(it);
            UiEvents.get().log("用户点击关闭剪贴板监听");
        } else {
            ShellBridge.connectShizuku(this);
            Intent it = new Intent(this, MonitorService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(it); else startService(it);
        }
        mainHandler.postDelayed(this::updateMonitorPill, 400);
    }

    private void updateMonitorPill() {
        if (monitorPill == null) return;
        boolean on = MonitorService.isRunning();
        monitorPill.setText(on ? "● 监听中" : "○ 开启监听");
        monitorPill.setTextColor(on ? Color.parseColor("#15803D") : MUTED);
        monitorPill.setBackground(round(on ? Color.parseColor("#DCFCE7") : Color.parseColor("#E5E7EB"), 100));
    }

    private void showOverflowMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "查看运行日志");
        pm.getMenu().add(0, 2, 1, "特权状态自检");
        pm.getMenu().add(0, 3, 2, "授权引导 (Shevery / Dhizuku)");
        pm.getMenu().add(0, 4, 3, "切换默认播放器");
        pm.getMenu().add(0, 5, 4, "使用说明");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: showLogsDialog(); break;
                case 2: runSelftest(); Toast.makeText(this, "自检结果已写入日志", Toast.LENGTH_SHORT).show(); break;
                case 3: showAuthDialog(); break;
                case 4: showPlayerDialog(); break;
                case 5: showAboutDialog(); break;
            }
            return true;
        });
        pm.show();
    }

    private void showLogsDialog() {
        String log = UiEvents.get().recentLogsText();
        if (log.trim().isEmpty()) log = "暂无日志。";
        TextView tv = text(log, 11, INK, false);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("运行日志")
                .setView(sv)
                .setPositiveButton("复制日志", (d, w) -> { copyText(UiEvents.get().recentLogsText()); Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show(); })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void runSelftest() {
        UiEvents.get().log("开始特权自检…");
        new Thread(() -> {
            ShellBridge.connectShizuku(this);
            ShellBridge.CmdResult sh = ShellBridge.execShizuku(new String[]{"id"}, 8000);
            UiEvents.get().log("Shizuku id exit=" + sh.code + " -> " + sh.out.trim() + " " + sh.err.trim());
            ShellBridge.CmdResult dz = ShellBridge.execDhizuku(this, new String[]{"id"}, 8000);
            UiEvents.get().log("Dhizuku id exit=" + dz.code + " -> " + dz.out.trim() + " " + dz.err.trim());
        }, "priv-selftest").start();
    }

    private void showAuthDialog() {
        String status = ShellBridge.shizukuStatusText(this);
        new AlertDialog.Builder(this)
                .setTitle("特权授权")
                .setMessage(status + "\n\n本应用已适配你手机上的 Shevery/Shizuku 与 Dhizuku。")
                .setPositiveButton("授权 Shizuku", (d, w) -> {
                    ShellBridge.connectShizuku(this);
                    ShellBridge.requestShizukuPermission(this);
                })
                .setNeutralButton("授权 Dhizuku", (d, w) -> ShellBridge.requestDhizukuPermission(this))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showPlayerDialog() {
        String cur = Prefs.sp(this).getString("default_player", "feiniao");
        String msg = "当前自动拉起默认播放器：" + ("mankson".equals(cur) ? "磁力猫播放器" : "飞鸟下载器") +
                "\n\n注：飞鸟需本人登录一次飞鸟账号才能在线解析磁力；HTTP 直链不经过磁力解析，直接由飞鸟识别剪贴板。";
        new AlertDialog.Builder(this)
                .setTitle("自动拉起用哪个播放器？")
                .setItems(new String[]{"飞鸟下载器", "磁力猫播放器"}, (d, which) -> {
                    String k = which == 0 ? "feiniao" : "mankson";
                    Prefs.sp(this).edit().putString("default_player", k).apply();
                    Toast.makeText(this, which == 0 ? "已选飞鸟下载器" : "已选磁力猫播放器", Toast.LENGTH_SHORT).show();
                })
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .show();
    }

    private void showAboutDialog() {
        new AlertDialog.Builder(this)
                .setTitle("使用说明")
                .setMessage("1. 支持三种链接：PikPak 分享链接（自动按精确字节匹配磁力）、magnet 磁力、HTTP 直链（复制给飞鸟自动识别）。\n\n" +
                        "2. 默认目标为飞鸟下载器：开启右上角「监听中」后复制链接，后台自动转换、写回剪贴板并直接拉起飞鸟播放（飞鸟需本人已登录账号）。\n\n" +
                        "3. 绿色「精确匹配」表示字节大小完全一致；「大小不同·相近」来自高做种候选（如 YTS），适合直接在线看同名影片，请核对清晰度与版本。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private String readClip() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                if (cs != null) return cs.toString();
            }
        } catch (Exception ignored) {}
        return "";
    }

    private void copyText(String t) {
        Launchers.copyText(this, t);
    }

    @Override
    public void onLog(String line) {
        if (line != null && (line.startsWith("解析完成") || line.startsWith("匹配结果") || line.contains("未找到") || line.contains("写回"))) {
            // Keep status line lightweight & relevant
        }
    }

    @Override
    public void onShareParsed(String originLabel, PikPakParser.ShareResult result) {
        autoPlayStreamOnResult = false;
        showShareResult(originLabel, result);
    }

    @Override
    public void onFileMatch(UiEvents.FileMatch match) {
        updateFileCard(match);
        if (statusLine != null) {
            statusLine.setText("已匹配 · 绿色「精确匹配」为同字节大小磁力");
            statusLine.setTextColor(Color.parseColor("#374151"));
        }
    }

    @Override
    public void onDirectMagnets(List<Candidate> candidates) {
        boolean isStream = candidates != null && !candidates.isEmpty() && "pikpak_stream".equals(candidates.get(0).source);
        boolean doAutoPlay = isStream && autoPlayStreamOnResult;
        autoPlayStreamOnResult = false;
        statusLine.setVisibility(View.VISIBLE);
        statusLine.setText(isStream ? (candidates.size() + " 个视频原画直链已就绪 · 点「AI浏览器播」直接看：")
                : "已提取链接，点击下方按钮在飞鸟播放：");
        resultsBox.removeAllViews();
        fileStateBoxes.clear();
        currentFiles.clear();
        LinearLayout box = cardBox();
        if (candidates != null) {
            for (Candidate c : candidates) box.addView(buildCandidateBlock(c, false));
        }
        resultsBox.addView(box);
        if (doAutoPlay) {
            String firstUrl = candidates.get(0).magnet;
            Toast.makeText(this, "正在交给 AI 视频浏览器播放第一集，其余点列表选集", Toast.LENGTH_LONG).show();
            new Thread(() -> Launchers.playInAiBrowser(this, firstUrl), "auto-aibrowser").start();
        }
    }
}
