package app.lop.pikpakbridge.core;

import android.content.Context;
import android.net.Uri;

import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.model.PFile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Engine {
    private static final Engine INSTANCE = new Engine();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    public final Map<String, UiEvents.FileMatch> cachedMatches = Collections.synchronizedMap(new LinkedHashMap<>());
    public volatile PikPakParser.ShareResult lastShare = null;
    public volatile String lastShareOrigin = "";

    private Engine() {}

    public static Engine get() { return INSTANCE; }

    public interface DoneCallback {
        void onDone(List<Candidate> bestCandidates, List<UiEvents.FileMatch> matches);
    }

    public void runAsync(Context ctx, String text, String origin, boolean autoMatch, int maxFiles, DoneCallback cb) {
        final Context app = ctx.getApplicationContext();
        pool.submit(() -> runSync(app, text, origin, autoMatch, maxFiles, cb));
    }

    public List<UiEvents.FileMatch> runSync(Context ctx, String text, String origin, boolean autoMatch, int maxFiles, DoneCallback cb) {
        List<Candidate> bestList = new ArrayList<>();
        List<UiEvents.FileMatch> matches = new ArrayList<>();
        try {
            List<String> direct = PikPakParser.extractDirectMagnets(text);
            List<String> httpLinks = PikPakParser.extractHttpDirectLinks(text);
            List<PikPakParser.ShareRef> refs = PikPakParser.extractShareLinks(text);
            if (!direct.isEmpty() || !httpLinks.isEmpty()) {
                UiEvents.get().log("文本中直接提取到 " + direct.size() + " 条磁力链接、" + httpLinks.size() + " 条 HTTP 直链。");
                List<Candidate> cands = directMagnetsToCandidates(direct);
                for (String u : httpLinks) cands.add(httpLinkToCandidate(u));
                UiEvents.get().directMagnets(cands);
                bestList.addAll(cands);
                if (refs.isEmpty()) return matches;
            }
            if (refs.isEmpty()) {
                if (direct.isEmpty() && httpLinks.isEmpty()) {
                    UiEvents.get().log("未识别到 PikPak 分享链接 (/s/...)、magnet 或 HTTP 直链（视频/压缩包/镜像文件直链）。");
                }
                return matches;
            }
            int count = Math.min(3, refs.size());
            for (int i = 0; i < count; i++) {
                PikPakParser.ShareRef ref = refs.get(i);
                UiEvents.get().log("[" + origin + "] 正在解析 PikPak 分享: " + ref.normalizedUrl());
                long t0 = System.currentTimeMillis();
                PikPakParser.ShareResult sr;
                try {
                    sr = PikPakParser.parseShare(ref, Prefs.pikpakProxy(ctx), 24, 3);
                } catch (Exception e) {
                    UiEvents.get().log("解析 PikPak 分享失败: " + e.getMessage());
                    continue;
                }
                lastShare = sr;
                lastShareOrigin = origin;
                int vids = 0;
                for (PFile f : sr.files) if (f.isVideo()) vids++;
                UiEvents.get().log("解析完成 (" + (System.currentTimeMillis() - t0) + " ms): 标题=" + sr.title
                        + "，文件=" + sr.files.size() + "，其中视频=" + vids + "，状态=" + sr.shareStatus + "。 " + String.join("；", sr.notes));
                for (String n : sr.notes) UiEvents.get().log("  · " + n);

                List<Candidate> streams = PikPakDirect.resolveVideos(ctx, ref, sr, 50);
                if (!streams.isEmpty()) {
                    UiEvents.get().directMagnets(streams);
                    bestList.addAll(streams);
                    continue;
                }
                UiEvents.get().log("直链提取无结果，展示文件列表并可手动找磁力。");
                UiEvents.get().shareParsed(origin, sr);

                if (autoMatch) {
                    boolean showAll = Prefs.sp(ctx).getBoolean("show_all_files", false);
                    List<PFile> targets = new ArrayList<>();
                    for (PFile f : sr.files) if (!showAll && !f.isVideo()) continue; else targets.add(f);
                    targets.sort((a, b) -> Long.compare(b.size, a.size));
                    if (targets.isEmpty()) {
                        UiEvents.get().log("没有可自动匹配的目标文件（可勾选“显示全部文件”后手动点匹配）。");
                    }
                    int limit = Math.min(maxFiles, targets.size());
                    for (int k = 0; k < limit; k++) {
                        PFile f = targets.get(k);
                        UiEvents.FileMatch fm = matchSingle(ctx, f, null);
                        matches.add(fm);
                        Candidate best = pickAutoBest(fm.candidates, Prefs.sp(ctx).getBoolean("include_non_exact", false));
                        if (best != null) bestList.add(best);
                    }
                }
            }
        } catch (Exception e) {
            UiEvents.get().log("处理异常: " + e.getMessage());
        } finally {
            if (cb != null) {
                try { cb.onDone(bestList, matches); } catch (Exception ignored) {}
            }
        }
        return matches;
    }

    public Candidate pickAutoBest(List<Candidate> cands, boolean allowNonExact) {
        if (cands == null || cands.isEmpty()) return null;
        for (Candidate c : cands) {
            if (c.exactSize && c.nameScore >= 20) return c;
        }
        if (allowNonExact) {
            for (Candidate c : cands) if (c.exactSize || c.totalSizeMatch) return c;
        }
        return null;
    }

    public UiEvents.FileMatch matchSingle(Context ctx, PFile f, String customQuery) {
        MagnetMatcher.Options o = Prefs.magnetOptions(ctx);
        List<String> logs = Collections.synchronizedList(new ArrayList<>());
        UiEvents.get().log("开始匹配磁力: " + f.name + " (" + PFile.formatSize(f.size) + ")");
        List<Candidate> cands;
        try {
            cands = MagnetMatcher.match(f.name, f.size, customQuery, o, logs);
        } catch (Exception e) {
            logs.add("匹配异常: " + e.getMessage());
            cands = new ArrayList<>();
        }
        StringBuilder sb = new StringBuilder();
        for (String s : logs) { sb.append(s).append('\n'); }
        UiEvents.get().log("  ↳ " + f.name + ": " + logs.get(logs.size() - 1));
        UiEvents.FileMatch fm = new UiEvents.FileMatch(f, cands, sb.toString(), f.name);
        cachedMatches.put(f.id, fm);
        UiEvents.get().fileMatch(fm);
        return fm;
    }

    private static Candidate httpLinkToCandidate(String url) {
        String name = url;
        int slash = url.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < url.length()) {
            name = url.substring(slash + 1);
            int q = name.indexOf('?');
            if (q > 0) name = name.substring(0, q);
        }
        return new Candidate(url, "", name, name, 0, false, false, 100, 0, "http", "HTTP 直链（可复制给飞鸟自动识别）", name);
    }

    private static List<Candidate> directMagnetsToCandidates(List<String> mags) {
        List<Candidate> out = new ArrayList<>();
        for (String m : mags) {
            String hash = "", dn = "直接提取磁力";
            try {
                Uri u = Uri.parse(m);
                String xt = u.getQueryParameter("xt");
                if (xt != null && xt.startsWith("urn:btih:")) hash = xt.substring(9);
                String d = u.getQueryParameter("dn");
                if (d != null && !d.isEmpty()) dn = d;
            } catch (Exception ignored) {}
            out.add(new Candidate(m, hash, dn, dn, 0, false, false, 100, 0, "direct", "链接内直接包含磁力", dn));
        }
        return out;
    }
}
