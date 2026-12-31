package app.lop.pikpakbridge.core;

import android.net.Uri;

import app.lop.pikpakbridge.model.PFile;
import app.lop.pikpakbridge.util.Devalue;
import app.lop.pikpakbridge.util.Http;

import org.json.JSONArray;

import java.net.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PikPakParser {
    public static final Pattern MAGNET_PATTERN = Pattern.compile("magnet:\\?xt=urn:btih:[A-Za-z0-9]+[^\\s\"'<>）)\\]]*", Pattern.CASE_INSENSITIVE);
    public static final Pattern BTIH_HEX_PATTERN = Pattern.compile("(?<![A-Fa-f0-9])([A-Fa-f0-9]{40})(?![A-Fa-f0-9])");
    private static final Pattern SHARE_URL_PATTERN = Pattern.compile("https?://(?:[a-zA-Z0-9-]+\\.)?(?:mypikpak\\.com|pikpakdrive\\.com)/s/([A-Za-z0-9_-]{12,})(?:/([A-Za-z0-9_-]{12,}))?[^\\s\"'<>）)\\]]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern PASS_PATTERN = Pattern.compile("(?:提取码|pwd|pass_code)[=:：\\s]+([A-Za-z0-9]{4,10})", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_PATTERN = Pattern.compile("(?s)<script[^>]*>(.*?)</script>");
    private static final Pattern HTTP_URL_PATTERN = Pattern.compile("https?://[^\\s\"'<>（）()\\[\\]]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP_FILE_EXT_PATTERN = Pattern.compile("(?i)\\.(?:mp4|mkv|avi|mov|flv|wmv|ts|m2ts|webm|m4v|mpg|mpeg|rmvb|mp3|flac|wav|m4a|aac|ogg|zip|rar|7z|iso|dmg|apk|pdf)$");

    public static List<String> extractHttpDirectLinks(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String cleaned = MAGNET_PATTERN.matcher(text).replaceAll(" ");
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = HTTP_URL_PATTERN.matcher(cleaned);
        while (m.find() && out.size() < 20) {
            String u = m.group().replaceAll("[.,;，。；！!]+$", "");
            if (SHARE_URL_PATTERN.matcher(u).find()) continue;
            int schemeEnd = u.indexOf("://") + 3;
            int slash = u.indexOf('/', schemeEnd);
            String host = (slash < 0 ? u.substring(schemeEnd) : u.substring(schemeEnd, slash)).toLowerCase(Locale.US);
            String path = (slash < 0 ? "" : u.substring(slash));
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            boolean pikpakFile = (host.contains("mypikpak.com") || host.contains("pikpakdrive.com")) && !path.startsWith("/s/");
            if ((pikpakFile || HTTP_FILE_EXT_PATTERN.matcher(path).find()) && seen.add(u)) out.add(u);
        }
        return out;
    }

    private PikPakParser() {}

    public static class ShareRef {
        public String sid;
        public String fid;
        public String passCode;
        public String originalUrl;
        public String normalizedUrl() {
            return "https://mypikpak.com/s/" + sid + (fid != null ? "/" + fid : "");
        }
    }

    public static List<ShareRef> extractShareLinks(String text) {
        List<ShareRef> out = new ArrayList<>();
        if (text == null) return out;
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = SHARE_URL_PATTERN.matcher(text);
        while (m.find()) {
            String sid = m.group(1);
            String fid = m.group(2);
            ShareRef ref = new ShareRef();
            ref.sid = sid;
            ref.fid = fid;
            ref.originalUrl = m.group();
            String pass = null;
            try {
                Uri u = Uri.parse(ref.originalUrl);
                if (u.getQueryParameter("pwd") != null) pass = u.getQueryParameter("pwd");
                if (pass == null && u.getQueryParameter("pass_code") != null) pass = u.getQueryParameter("pass_code");
            } catch (Exception ignored) {}
            if (pass == null) {
                Matcher pm = PASS_PATTERN.matcher(text);
                if (pm.find()) pass = pm.group(1);
            }
            ref.passCode = pass;
            String key = sid + "/" + fid;
            if (seen.add(key)) out.add(ref);
        }
        return out;
    }

    public static List<String> extractDirectMagnets(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = MAGNET_PATTERN.matcher(text);
        while (m.find()) {
            String s = m.group().replaceAll("[.,;，。；]+$", "");
            if (seen.add(s)) out.add(s);
        }
        if (out.isEmpty()) {
            Matcher hm = BTIH_HEX_PATTERN.matcher(text);
            while (hm.find()) {
                String h = hm.group(1).toLowerCase(Locale.US);
                String mag = "magnet:?xt=urn:btih:" + h;
                if (seen.add(mag)) out.add(mag);
            }
        }
        return out;
    }

    public static class LevelResult {
        public List<PFile> children = new ArrayList<>();
        public Map<String, Object> meta = new HashMap<>();
        public boolean truncated;
    }

    public static class ShareResult {
        public String title = "";
        public String shareStatus = "";
        public String shareStatusText = "";
        public String passCodeToken = "";
        public boolean truncated;
        public int foldersScanned;
        public List<PFile> files = new ArrayList<>();
        public List<String> notes = new ArrayList<>();
    }

    public static ShareResult parseShare(ShareRef ref, Proxy proxy, int maxFolders, int maxDepth) throws Exception {
        ShareResult res = new ShareResult();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            ArrayDeque<FolderNode> queue = new ArrayDeque<>();
            queue.add(new FolderNode(ref.fid, 0));
            Set<String> visited = new HashSet<>();
            Map<String, PFile> allFiles = new LinkedHashMap<>();
            int firstErrors = 0;
            while (!queue.isEmpty() && visited.size() < maxFolders) {
                List<FolderNode> batch = new ArrayList<>();
                while (!queue.isEmpty() && batch.size() < 4 && visited.size() + batch.size() < maxFolders) {
                    FolderNode n = queue.poll();
                    String key = n.fid == null ? "ROOT" : n.fid;
                    if (visited.add(key)) batch.add(n);
                }
                List<Future<LevelResult>> futures = new ArrayList<>();
                List<FolderNode> validBatch = new ArrayList<>();
                for (FolderNode n : batch) {
                    final FolderNode fn = n;
                    try {
                        futures.add(pool.submit(() -> fetchLevel(ref.sid, fn.fid, proxy)));
                        validBatch.add(fn);
                    } catch (Exception ignored) {}
                }
                for (int i = 0; i < futures.size(); i++) {
                    FolderNode n = validBatch.get(i);
                    LevelResult lr;
                    try {
                        lr = futures.get(i).get();
                    } catch (Exception e) {
                        firstErrors++;
                        res.notes.add("目录读取失败(" + (n.fid == null ? "根" : n.fid.substring(0, Math.min(6, n.fid.length())) + ")") + "): " + rootMsg(e));
                        continue;
                    }
                    res.foldersScanned++;
                    if (n.fid == null || lr.meta.get("title") != null) {
                        String t = Devalue.str(lr.meta.get("title"));
                        if (t != null && !t.isEmpty() && (res.title.isEmpty() || n.fid == null)) res.title = t;
                    }
                    String st = Devalue.str(lr.meta.get("share_status"));
                    if (st != null && !st.isEmpty()) res.shareStatus = st;
                    String stText = Devalue.str(lr.meta.get("share_status_text"));
                    if (stText != null && !stText.isEmpty()) res.shareStatusText = stText;
                    String pct = Devalue.str(lr.meta.get("pass_code_token"));
                    if (pct != null && !pct.isEmpty() && res.passCodeToken.isEmpty()) res.passCodeToken = pct;
                    if (lr.truncated) res.truncated = true;
                    for (PFile f : lr.children) {
                        if (f.isFolder()) {
                            if (!visited.contains(f.id) && n.depth < maxDepth) {
                                queue.add(new FolderNode(f.id, n.depth + 1));
                            }
                        } else {
                            allFiles.put(f.id, f);
                        }
                    }
                }
            }
            res.files = new ArrayList<>(allFiles.values());
            if (res.files.isEmpty() && res.shareStatus != null && !res.shareStatus.isEmpty() && !"OK".equalsIgnoreCase(res.shareStatus)) {
                res.notes.add("PikPak 分享状态: " + res.shareStatus + (res.shareStatusText != null && !res.shareStatusText.isEmpty() ? " (" + res.shareStatusText + ")" : ""));
            }
            if (res.files.isEmpty() && ref.passCode != null && !ref.passCode.isEmpty()) {
                res.notes.add("链接带有提取码 " + ref.passCode + "；网页预加载不展示加密分享文件，需在登录态下转存后读取。");
            }
            if (firstErrors > 0 && res.files.isEmpty()) {
                res.notes.add("部分目录网络读取失败，请检查网络后重试。");
            }
            if (res.truncated) {
                res.notes.add("有目录条目超过网页预加载上限，仅抓取了每页前约100项。");
            }
            res.notes.add("遍历了 " + res.foldersScanned + " 个目录，找到 " + res.files.size() + " 个文件。");
            return res;
        } finally {
            pool.shutdownNow();
        }
    }

    private static class FolderNode {
        final String fid;
        final int depth;
        FolderNode(String fid, int depth) { this.fid = fid; this.depth = depth; }
    }

    private static String rootMsg(Throwable t) {
        Throwable x = t;
        while (x != null) {
            if (x instanceof Http.HttpException) return x.getMessage();
            if (x.getMessage() != null && !x.getMessage().isEmpty()) return x.getMessage();
            x = x.getCause();
        }
        return String.valueOf(t);
    }

    static LevelResult parseLevelHtml(String html, String targetFid) {
        String jsonText = null;
        Matcher m = SCRIPT_PATTERN.matcher(html);
        while (m.find()) {
            String s = m.group(1).trim();
            if (s.startsWith("[{\"data\":") && s.endsWith("]")) {
                jsonText = s;
                break;
            }
        }
        LevelResult out = new LevelResult();
        if (jsonText == null) return out;
        Map<String, Object> root;
        try {
            Object r = new Devalue(new JSONArray(jsonText)).resolveRoot();
            root = Devalue.asMap(r);
        } catch (Exception e) {
            return out;
        }
        if (root == null) return out;
        Map<String, Object> data = Devalue.asMap(root.get("data"));
        if (data == null) return out;

        Map<String, PFile> allItems = new LinkedHashMap<>();
        List<List<PFile>> lists = new ArrayList<>();
        for (Object v : data.values()) {
            Map<String, Object> vm = Devalue.asMap(v);
            if (vm == null) continue;
            String st = Devalue.str(vm.get("share_status"));
            if (st != null && out.meta.get("share_status") == null) {
                out.meta.put("share_status", st);
                out.meta.put("share_status_text", Devalue.str(vm.get("share_status_text")));
            }
            String title = Devalue.str(vm.get("title"));
            if (title != null && !title.isEmpty() && out.meta.get("title") == null) {
                out.meta.put("title", title);
            }
            String pct = Devalue.str(vm.get("pass_code_token"));
            if (pct != null && !pct.isEmpty() && out.meta.get("pass_code_token") == null) {
                out.meta.put("pass_code_token", pct);
            }
            List<Object> filesRaw = Devalue.asList(vm.get("files"));
            if (filesRaw == null || filesRaw.isEmpty()) continue;
            List<PFile> good = new ArrayList<>();
            for (Object fo : filesRaw) {
                Map<String, Object> fm = Devalue.asMap(fo);
                if (fm == null) continue;
                String kind = Devalue.str(fm.get("kind"));
                String id = Devalue.str(fm.get("id"));
                String name = Devalue.str(fm.get("name"));
                if (id == null || name == null || kind == null) continue;
                if (!"drive#file".equals(kind) && !"drive#folder".equals(kind)) continue;
                long size = Devalue.longVal(fm.get("size"), 0L);
                PFile pf = new PFile(id, name, size, kind, Devalue.str(fm.get("file_extension")), Devalue.str(fm.get("hash")), Devalue.str(fm.get("parent_id")));
                good.add(pf);
                allItems.put(id, pf);
            }
            if (!good.isEmpty()) {
                lists.add(good);
                Object npt = vm.get("next_page_token");
                String token = Devalue.str(npt);
                if (token != null && !token.isEmpty()) out.truncated = true;
            }
        }

        List<PFile> children = new ArrayList<>();
        if (targetFid != null) {
            for (PFile pf : allItems.values()) {
                if (targetFid.equals(pf.parentId)) children.add(pf);
            }
        } else {
            Set<String> ids = allItems.keySet();
            for (PFile pf : allItems.values()) {
                if (!pf.parentId.isEmpty() && ids.contains(pf.parentId)) children.add(pf);
            }
            if (children.isEmpty()) {
                Map<String, List<PFile>> groups = new HashMap<>();
                for (PFile pf : allItems.values()) {
                    groups.computeIfAbsent(pf.parentId, k -> new ArrayList<>()).add(pf);
                }
                List<PFile> best = new ArrayList<>();
                for (List<PFile> g : groups.values()) if (g.size() > best.size()) best = g;
                children = best;
            }
        }
        out.children = children;
        return out;
    }

    private static LevelResult fetchLevel(String sid, String fid, Proxy proxy) throws Exception {
        String suffix = "/s/" + sid + (fid != null ? "/" + fid : "");
        Exception last = null;
        try {
            String html = Http.getString("https://pikpakdrive.com" + suffix, null, Http.DEFAULT_UA, null, 12000);
            return parseLevelHtml(html, fid);
        } catch (Exception e) {
            last = e;
        }
        try {
            String html = Http.getString("https://mypikpak.com" + suffix, proxy, Http.DEFAULT_UA, null, 12000);
            return parseLevelHtml(html, fid);
        } catch (Exception e) {
            last = e;
        }
        throw last != null ? last : new Exception("fetchLevel failed");
    }
}
