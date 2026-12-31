package app.lop.pikpakbridge.core;

import android.net.Uri;

import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.util.Http;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.Proxy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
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

public final class MagnetMatcher {
    private static final String[] TRACKERS = {
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.tracker.cl:1337/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce"
    };
    private static final Set<String> NOISE = new HashSet<>(Arrays.asList(
            "the", "and", "from", "with", "www", "net", "com", "org", "mp4", "mkv", "avi", "mov", "flv", "wmv",
            "1080p", "720p", "2160p", "4k", "8k", "x264", "x265", "h264", "h265", "hevc", "aac", "ac3", "flac",
            "bluray", "webrip", "web", "dl", "hdrip", "dvdrip", "repack", "proper", "tutsnode", "hd", "10bit", "60fps"));
    private static final Pattern CODE_PATTERN = Pattern.compile("\\b([A-Za-z]{2,8})[-_ ]?(\\d{3,5})\\b");
    private static final Pattern HTML_MAGNET = Pattern.compile("magnet:\\?xt=urn:btih:[A-Za-z0-9]+(?:&[^\\s\"'<>]*)?", Pattern.CASE_INSENSITIVE);

    public static class Options {
        public boolean useYts = true;
        public boolean useApibay = true;
        public boolean useDmhy = false;
        public boolean includeNonExact = false;
        public String proxyHost = "";
        public int proxyPort = 0;
        public boolean proxySocks = false;
        public String customSearchUrlTemplate = "";
    }

    private static Proxy proxyFor(Options o) {
        return Http.buildProxy(o.proxyHost, o.proxyPort, o.proxySocks);
    }

    public static class InnerFile {
        public String path;
        public long size;
        public InnerFile(String path, long size) { this.path = path; this.size = size; }
    }

    public static List<String> buildQueries(String fileName) {
        Set<String> out = new LinkedHashSet<>();
        String base = stripExt(fileName);
        Matcher cm = CODE_PATTERN.matcher(base);
        if (cm.find()) {
            String a = cm.group(1).toUpperCase(Locale.US);
            String b = cm.group(2);
            out.add(a + "-" + b);
            out.add(a + " " + b);
        }
        String cleaned = base.replaceAll("https?://\\S+", " ")
                .replaceAll("(?i)^[a-z0-9-]+\\.(?:com|net|org|xyz|cc|me)\\s*[-_ ]?", "")
                .replaceAll("\\[[^\\]]*\\.(?:com|net|org)[^\\]]*\\]", " ")
                .replaceAll("(?i)[\\u4e00-\\u9fa5]*(?:高清|超清|中字|字幕|完整版|视频课程|视频教程|教程视频)", " ")
                .trim();
        String wordsSrc = cleaned.replaceAll("\\[[^\\]]{0,20}\\]", " ");
        List<String> tokens = new ArrayList<>();
        Matcher wm = Pattern.compile("[A-Za-z0-9]{2,}").matcher(wordsSrc);
        while (wm.find()) {
            String w = wm.group();
            if (!NOISE.contains(w.toLowerCase(Locale.US))) tokens.add(w);
        }
        if (!tokens.isEmpty()) {
            List<String> top = tokens.subList(0, Math.min(4, tokens.size()));
            out.add(join(" ", top));
            if (tokens.size() > 2) {
                out.add(join(" ", tokens.subList(0, Math.min(3, tokens.size()))));
            }
        } else {
            String simpleCn = cleaned.replaceAll("\\s+", " ").trim();
            if (!simpleCn.isEmpty()) out.add(simpleCn.length() > 30 ? simpleCn.substring(0, 30) : simpleCn);
        }
        return new ArrayList<>(out);
    }

    private static String join(String sep, List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static String stripExt(String name) {
        int i = name.lastIndexOf('.');
        if (i > 0 && name.length() - i <= 6) return name.substring(0, i);
        return name;
    }

    public static List<Candidate> match(String targetName, long targetSize, String customQuery, Options options, List<String> logs) {
        List<Candidate> pool = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        if (customQuery != null && !customQuery.trim().isEmpty()) {
            queries.add(customQuery.trim());
        } else {
            queries.addAll(buildQueries(targetName));
        }
        logs.add("目标文件: " + targetName + " (" + targetSize + " B / " + PFileFmt(targetSize) + ")");
        if (queries.isEmpty()) {
            logs.add("无法从文件名提取有效搜索词。");
            return pool;
        }
        logs.add("尝试搜索词: " + join(" | ", queries.subList(0, Math.min(3, queries.size()))));

        if (options.useYts && isVideoFileName(targetName)) {
            Proxy ytsProxy = proxyFor(options);
            int tried = 0;
            for (int qi = 0; qi < queries.size() && tried < 2; qi++) {
                String q = queries.get(qi);
                if (!isUsefulApibayQuery(q)) continue;
                tried++;
                try {
                    List<Candidate> ys = ytsSearch(q, targetName, targetSize, ytsProxy);
                    long exactN = ys.stream().filter(c -> c.exactSize).count();
                    logs.add("YTS [" + q + "] 返回候选 " + ys.size() + " 条（精确字节 " + exactN + " 条）");
                    pool.addAll(ys);
                    if (exactN > 0) break;
                } catch (Exception e) {
                    logs.add("YTS 搜索失败(" + q + "): " + e.getMessage());
                }
            }
        }

        if (options.useApibay && !hasExactMatch(pool, targetName)) {
            Proxy directProxy = null;
            boolean anyValidQuery = false;
            for (int qi = 0; qi < Math.min(2, queries.size()); qi++) {
                String q = queries.get(qi);
                if (!isUsefulApibayQuery(q)) continue;
                anyValidQuery = true;
                List<ApItem> items;
                try {
                    items = apibaySearch(q, directProxy);
                } catch (Exception e) {
                    logs.add("Apibay 搜索失败(" + q + "): " + e.getMessage());
                    continue;
                }
                List<ApItem> relevant = new ArrayList<>();
                for (ApItem it : items) {
                    if (similarity(targetName, stripExt(it.name)) >= 15 || (targetSize > 0 && it.size == targetSize)) relevant.add(it);
                }
                logs.add("Apibay [" + q + "] 原始 " + items.size() + " 条，相关候选 " + relevant.size() + " 条");
                List<ApItem> check = selectTorrentsToInspect(relevant, 10);
                pool.addAll(inspectApibay(check, targetName, targetSize, directProxy, logs));
                if (hasExactMatch(pool, targetName)) break;
            }
            if (!anyValidQuery) logs.add("Apibay 已跳过纯中文无英文词查询（避免返回无关热门榜）。");
        }

        if (options.useDmhy) {
            Proxy dmhyProxy = proxyFor(options);
            for (int qi = 0; qi < Math.min(2, queries.size()); qi++) {
                String q = queries.get(qi);
                try {
                    List<Candidate> d = dmhySearch(q, targetName, targetSize, dmhyProxy, options);
                    logs.add("DMHY [" + q + "] 解析候选 " + d.size() + " 条(代理=" + (dmhyProxy != null) + ")");
                    pool.addAll(d);
                } catch (Exception e) {
                    logs.add("DMHY 搜索失败(" + q + "): " + e.getMessage() + (dmhyProxy == null ? " (国内直连常超时，可配置HTTP代理)" : ""));
                }
            }
        }

        if (options.customSearchUrlTemplate != null && options.customSearchUrlTemplate.contains("{q}")) {
            Proxy px = proxyFor(options);
            String q = queries.get(0);
            String url = options.customSearchUrlTemplate.replace("{q}", urlEnc(q));
            try {
                String html = Http.getString(url, px, Http.DEFAULT_UA, null, 12000);
                List<Candidate> c = parseHtmlMagnets(html, targetName, targetSize, options);
                logs.add("自定义搜索源返回磁力 " + c.size() + " 条");
                pool.addAll(c);
            } catch (Exception e) {
                logs.add("自定义搜索源失败: " + e.getMessage());
            }
        }

        Map<String, Candidate> dedup = new LinkedHashMap<>();
        for (Candidate c : pool) {
            Candidate prev = dedup.get(c.magnet);
            if (prev == null || c.score > prev.score) dedup.put(c.magnet, c);
        }
        List<Candidate> out = new ArrayList<>(dedup.values());
        out.sort((a, b) -> {
            if (a.exactSize != b.exactSize) return a.exactSize ? -1 : 1;
            int ns = Integer.compare(b.nameScore, a.nameScore);
            if (a.exactSize && ns != 0) return ns;
            if (b.score != a.score) return Integer.compare(b.score, a.score);
            return Long.compare(b.seeders, a.seeders);
        });
        List<Candidate> exacts = new ArrayList<>();
        List<Candidate> others = new ArrayList<>();
        for (Candidate c : out) {
            if (c.exactSize) exacts.add(c); else others.add(c);
        }
        List<Candidate> trimmed = new ArrayList<>();
        int limExact = Math.min(5, exacts.size());
        for (int i = 0; i < limExact; i++) trimmed.add(exacts.get(i));
        int room = 3;
        if (trimmed.isEmpty()) {
            for (Candidate c : others) {
                if (room <= 0) break;
                if (c.nameScore >= 35) { trimmed.add(c); room--; }
            }
        }
        out = trimmed;
        long exactCount = out.stream().filter(c -> c.exactSize).count();
        logs.add("匹配结果: 精确字节匹配 " + exactCount + " 个，展示候选共 " + out.size() + " 个（按精确度与做种数排序）。");
        return out;
    }

    private static boolean isVideoFileName(String name) {
        if (name == null) return false;
        int i = name.lastIndexOf('.');
        String ext = i >= 0 ? name.substring(i + 1).toLowerCase(Locale.US) : "";
        return Arrays.asList("mp4", "mkv", "avi", "mov", "ts", "m4v", "webm", "flv", "wmv", "mpg", "mpeg", "rmvb", "m2ts").contains(ext);
    }

    static boolean isUsefulApibayQuery(String q) {
        if (q == null) return false;
        int letters = 0, digits = 0;
        for (int i = 0; i < q.length(); i++) {
            char c = q.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) letters++;
            else if (c >= '0' && c <= '9') digits++;
        }
        return letters >= 2 || digits >= 4;
    }

    private static int extractYear(String name) {
        if (name == null) return 0;
        Matcher m = Pattern.compile("(?<!\\d)((?:19|20)\\d{2})(?!\\d)").matcher(name);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static List<Candidate> ytsSearch(String q, String targetName, long targetSize, Proxy proxy) throws Exception {
        String path = "list_movies.json?limit=15&query_term=" + urlEnc(q);
        String[] bases = {"https://movies-api.accel.li/api/v2/", "https://yts.lt/api/v2/"};
        Exception last = null;
        for (String base : bases) {
            try {
                String body = Http.getString(base + path, proxy, Http.DEFAULT_UA, null, 12000);
                return parseYtsJson(body, targetName, targetSize);
            } catch (Exception e) { last = e; }
        }
        throw last != null ? last : new Exception("YTS unavailable");
    }

    static List<Candidate> parseYtsJson(String json, String targetName, long targetSize) throws Exception {
        List<Candidate> out = new ArrayList<>();
        JSONObject root = new JSONObject(json);
        JSONObject data = root.optJSONObject("data");
        if (data == null) return out;
        JSONArray movies = data.optJSONArray("movies");
        if (movies == null) return out;
        int targetYear = extractYear(targetName);
        for (int i = 0; i < movies.length(); i++) {
            JSONObject m = movies.optJSONObject(i);
            if (m == null) continue;
            String title = m.optString("title", m.optString("title_long", ""));
            String titleLong = m.optString("title_long", title);
            int year = m.optInt("year", 0);
            JSONArray ts = m.optJSONArray("torrents");
            if (ts == null) continue;
            for (int j = 0; j < ts.length(); j++) {
                JSONObject t = ts.optJSONObject(j);
                if (t == null) continue;
                String hash = t.optString("hash", "").trim();
                long sz = t.optLong("size_bytes", 0);
                long seeds = t.optLong("seeds", 0);
                String quality = t.optString("quality", "");
                if (hash.length() < 32 || sz <= 0) continue;
                boolean exact = targetSize > 0 && sz == targetSize;
                if (!exact && targetYear > 0 && year > 0 && targetYear != year) continue;
                int ns = similarity(stripExt(targetName), title);
                if (!exact && ns < 40) continue;
                String label = exact ? "YTS精确字节匹配" : ("YTS候选(" + quality + "·大小不同)");
                String dn = titleLong.replace(' ', '.') + (quality.isEmpty() ? "" : "." + quality);
                out.add(new Candidate(buildMagnet(hash, dn), hash, titleLong + " " + quality,
                        titleLong, sz, exact, exact, Math.max(ns, exact ? 80 : ns), seeds,
                        "yts", label, targetName));
            }
        }
        return out;
    }

    private static String PFileFmt(long size) {
        return app.lop.pikpakbridge.model.PFile.formatSize(size);
    }

    private static boolean hasExactMatch(List<Candidate> pool, String targetName) {
        for (Candidate c : pool) {
            if (c.exactSize && c.nameScore >= 35) return true;
        }
        return false;
    }

    private static String urlEnc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    public static String buildMagnet(String infoHash, String displayName) {
        StringBuilder sb = new StringBuilder("magnet:?xt=urn:btih:").append(infoHash.trim().toLowerCase(Locale.US));
        if (displayName != null && !displayName.trim().isEmpty()) {
            sb.append("&dn=").append(urlEnc(displayName.trim()).replace("+", "%20"));
        }
        for (String t : TRACKERS) {
            sb.append("&tr=").append(urlEnc(t));
        }
        return sb.toString();
    }

    private static class ApItem {
        String id, name, hash;
        long size, seeders, numFiles;
    }

    private static List<ApItem> apibaySearch(String q, Proxy proxy) throws Exception {
        String body = Http.getString("https://apibay.org/q.php?q=" + urlEnc(q), proxy, Http.DEFAULT_UA, null, 10000);
        JSONArray arr = new JSONArray(body);
        List<ApItem> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || "0".equals(o.optString("id"))) continue;
            ApItem it = new ApItem();
            it.id = o.optString("id");
            it.name = o.optString("name");
            it.hash = o.optString("info_hash");
            it.size = o.optLong("size", 0);
            it.seeders = o.optLong("seeders", 0);
            it.numFiles = o.optLong("num_files", 0);
            if (!it.hash.isEmpty() && it.hash.length() >= 32) out.add(it);
        }
        return out;
    }

    private static List<ApItem> selectTorrentsToInspect(List<ApItem> items, int max) {
        List<ApItem> first = new ArrayList<>(items.subList(0, Math.min(items.size(), 7)));
        List<ApItem> bySeed = new ArrayList<>(items);
        bySeed.sort((a, b) -> Long.compare(b.seeders, a.seeders));
        Set<String> seen = new HashSet<>();
        List<ApItem> out = new ArrayList<>();
        for (ApItem a : first) if (seen.add(a.id)) out.add(a);
        for (ApItem a : bySeed) {
            if (out.size() >= max) break;
            if (seen.add(a.id)) out.add(a);
        }
        return out;
    }

    private static List<InnerFile> apibayFiles(String id, Proxy proxy) throws Exception {
        String body = Http.getString("https://apibay.org/f.php?id=" + urlEnc(id), proxy, Http.DEFAULT_UA, null, 10000);
        return parseApibayFilesJson(body);
    }

    static List<InnerFile> parseApibayFilesJson(String body) throws Exception {
        JSONArray arr = new JSONArray(body);
        List<InnerFile> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            JSONArray names = o.optJSONArray("name");
            JSONArray sizes = o.optJSONArray("size");
            if (names == null || sizes == null) continue;
            for (int j = 0; j < Math.min(names.length(), sizes.length()); j++) {
                out.add(new InnerFile(names.optString(j).replace("\\", "/"), sizes.optLong(j)));
            }
        }
        return out;
    }

    private static List<Candidate> inspectApibay(List<ApItem> torrents, String targetName, long targetSize, Proxy proxy, List<String> logs) {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<List<Candidate>>> futs = new ArrayList<>();
        for (ApItem t : torrents) {
            futs.add(pool.submit(() -> {
                List<Candidate> local = new ArrayList<>();
                try {
                    List<InnerFile> files = apibayFiles(t.id, proxy);
                    InnerFile bestExact = null;
                    int bestNameScore = -1;
                    for (InnerFile f : files) {
                        if (f.size == targetSize && f.size > 0) {
                            String innerBase = stripExt(lastSegment(f.path));
                            int ns = similarity(targetName, innerBase);
                            if (ns > bestNameScore) { bestNameScore = ns; bestExact = f; }
                        }
                    }
                    if (bestExact != null) {
                        String label = "精确匹配 · 字节大小完全一致";
                        local.add(new Candidate(
                                buildMagnet(t.hash, bestExact.path.isEmpty() ? t.name : lastSegment(bestExact.path)),
                                t.hash, t.name, bestExact.path, bestExact.size,
                                true, true, Math.max(bestNameScore, 30), t.seeders,
                                "apibay", label, targetName));
                    } else if (t.size == targetSize && targetSize > 0) {
                        local.add(new Candidate(
                                buildMagnet(t.hash, t.name), t.hash, t.name, t.name, t.size,
                                false, true, similarity(targetName, stripExt(t.name)), t.seeders,
                                "apibay", "总包大小相等", targetName));
                    } else {
                        int ns = similarity(targetName, stripExt(t.name));
                        if (ns >= 40) {
                            local.add(new Candidate(
                                    buildMagnet(t.hash, t.name), t.hash, t.name, t.name, t.size,
                                    false, false, ns, t.seeders, "apibay", "同名近似(大小不同)", targetName));
                        }
                    }
                } catch (Exception ignored) {}
                return local;
            }));
        }
        List<Candidate> out = new ArrayList<>();
        for (Future<List<Candidate>> f : futs) {
            try { out.addAll(f.get()); } catch (Exception ignored) {}
        }
        pool.shutdownNow();
        return out;
    }

    private static String lastSegment(String p) {
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }

    private static List<Candidate> dmhySearch(String q, String targetName, long targetSize, Proxy proxy, Options opt) throws Exception {
        String xml = Http.getString("https://share.dmhy.org/topics/rss/rss.xml?keyword=" + urlEnc(q), proxy, Http.DEFAULT_UA, null, 14000);
        return parseDmhyXml(xml, targetName, targetSize, opt);
    }

    private static final Pattern ITEM_BLOCK = Pattern.compile("(?s)<item\\b[^>]*>(.*?)</item>");
    private static final Pattern TITLE_TAG = Pattern.compile("(?s)<title[^>]*>(.*?)</title>");
    private static final Pattern ENCLOSURE_TAG = Pattern.compile("(?s)<enclosure\\b([^>]*?)/?>");
    private static final Pattern ATTR_RE = Pattern.compile("([a-zA-Z0-9_:-]+)=\"([^\"]*)\"");

    static List<Candidate> parseDmhyXml(String xml, String targetName, long targetSize, Options opt) {
        List<Candidate> out = new ArrayList<>();
        Matcher im = ITEM_BLOCK.matcher(xml);
        while (im.find()) {
            String block = im.group(1);
            String title = "";
            Matcher tm = TITLE_TAG.matcher(block);
            if (tm.find()) title = cleanXmlText(tm.group(1));
            String magnet = null, lengthAttr = null;
            Matcher em = ENCLOSURE_TAG.matcher(block);
            if (em.find()) {
                String attrs = em.group(1);
                Matcher am = ATTR_RE.matcher(attrs);
                while (am.find()) {
                    String k = am.group(1), v = cleanXmlText(am.group(2));
                    if ("url".equals(k) && v.startsWith("magnet:")) magnet = v;
                    if ("length".equals(k)) lengthAttr = v;
                }
            }
            if (magnet == null) {
                Matcher mm = HTML_MAGNET.matcher(block);
                if (mm.find()) magnet = mm.group().replace("&amp;", "&");
            }
            if (magnet != null) {
                String btih = extractBtih(magnet);
                long len = parseLongSafe(lengthAttr, 0);
                boolean exact = len > 0 && len == targetSize;
                if (exact || opt.includeNonExact) {
                    int ns = similarity(targetName, stripExt(title));
                    out.add(new Candidate(magnet, btih, title, title, len, exact, false, ns, 0, "dmhy",
                            exact ? "RSS长度精确匹配" : "中文RSS候选(未核字节大小)", targetName));
                }
            }
        }
        return out;
    }

    private static String cleanXmlText(String s) {
        if (s == null) return "";
        String t = s.replace("<![CDATA[", "").replace("]]>", "").trim();
        return t.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"");
    }

    private static long parseLongSafe(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }

    private static String extractBtih(String magnet) {
        Matcher m = Pattern.compile("xt=urn:btih:([A-Za-z0-9]+)", Pattern.CASE_INSENSITIVE).matcher(magnet);
        return m.find() ? m.group(1) : "";
    }

    static List<Candidate> parseHtmlMagnets(String html, String targetName, long targetSize, Options opt) {
        List<Candidate> out = new ArrayList<>();
        Matcher m = HTML_MAGNET.matcher(html);
        Set<String> seen = new HashSet<>();
        while (m.find()) {
            String mag = m.group(1) != null && !m.group(1).isEmpty() ? m.group() : m.group();
            mag = mag.replace("&amp;", "&");
            String btih = extractBtih(mag);
            if (btih.isEmpty() || !seen.add(btih.toLowerCase(Locale.US))) continue;
            int end = Math.min(html.length(), m.end() + 600);
            String ctx = stripTags(html.substring(Math.max(0, m.start() - 200), end));
            long approx = parseApproxSize(ctx);
            boolean exact = approx > 0 && approx == targetSize;
            int ns = similarity(targetName, ctx);
            if (exact || opt.includeNonExact || ns >= 45) {
                out.add(new Candidate(mag, btih, ctx.substring(0, Math.min(100, ctx.length())), ctx, approx,
                        exact, false, ns, 0, "custom-html", exact ? "网页大小吻合" : "网页磁力候选", targetName));
            }
        }
        return out;
    }

    private static String stripTags(String s) {
        return s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static long parseApproxSize(String ctx) {
        Matcher m = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(GB|GiB|MB|MiB)\\b").matcher(ctx);
        if (m.find()) {
            double v = Double.parseDouble(m.group(1));
            String u = m.group(2).toUpperCase(Locale.US);
            long mult = u.startsWith("G") ? 1024L * 1024 * 1024 : 1024L * 1024;
            return (long) (v * mult);
        }
        return 0;
    }

    static int similarity(String a, String b) {
        String x = normalize(a), y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 100;
        Map<String, Integer> grams = new HashMap<>();
        for (int i = 0; i < x.length() - 1; i++) grams.put(x.substring(i, i + 2), 1);
        int hit = 0;
        Set<String> yg = new HashSet<>();
        for (int i = 0; i < y.length() - 1; i++) yg.add(y.substring(i, i + 2));
        for (String k : yg) if (grams.containsKey(k)) hit++;
        int denom = Math.max(1, (Math.max(0, x.length() - 1) + yg.size()));
        int score = Math.min(99, (int) Math.round(200.0 * hit / denom));
        if (x.contains(y) || y.contains(x)) score = Math.max(score, 85);
        return score;
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return stripExt(s).toLowerCase(Locale.US).replaceAll("[^a-z0-9\\u4e00-\\u9fa5]", "");
    }
}
