package app.lop.pikpakbridge.core;

import android.content.Context;

import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.model.PFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class PikPakDirect {
    private static final String API_BASE = "https://api-drive.mypikpak.com";
    private static final String USER_BASE = "https://user.mypikpak.com";
    private static final String CLIENT_ID = "YNxT9w7GMdWvEOKa";
    private static final String VERSION = "1.47.1";
    private static final String PKG = "com.pikcloud.pikpak";
    private static final String ACTION = "POST:/drive/v1/share:batch_file_info";
    private static final String[] SALTS = {
            "Gez0T9ijiI9WCeTsKSg3SMlx", "zQdbalsolyb1R/", "ftOjr52zt51JD68C3s",
            "yeOBMH0JkbQdEFNNwQ0RI9T3wU/v", "BRJrQZiTQ65WtMvwO", "je8fqxKPdQVJiy1DM6Bc9Nb1",
            "niV", "9hFCW2R1", "sHKHpe2i96", "p7c5E6AcXQ/IJUuAEC9W6", "",
            "aRv9hjc9P+Pbn+u3krN6", "BzStcgE8qVdqjEH16l4", "SqgeZvL5j9zoHP95xWHt", "zVof5yaJkPe3VFpadPof"
    };
    private static final String[] RELAY_HOSTS = {"192.168.31.15", "100.98.35.74"};
    private static final int RELAY_PORT = 10888;
    private static final int BATCH_SIZE = 20;

    private static volatile Proxy cachedProxy = null;
    private static volatile String cachedCaptcha = "";
    private static volatile long captchaExpireAt = 0L;

    private PikPakDirect() {}

    public static List<Candidate> resolveVideos(Context ctx, PikPakParser.ShareRef ref, PikPakParser.ShareResult sr, int maxVideos) {
        List<Candidate> out = new ArrayList<>();
        if (ref == null || sr == null) return out;
        List<PFile> vids = new ArrayList<>();
        for (PFile f : sr.files) if (f.isVideo()) vids.add(f);
        vids.sort((a, b) -> Long.compare(b.size, a.size));
        int limit = Math.min(maxVideos, vids.size());
        UiEvents.get().log("直链模式：共 " + vids.size() + " 个视频，正在提取前 " + limit + " 个原画流地址…");
        long t0 = System.currentTimeMillis();
        int ok = 0;
        for (int start = 0; start < limit; start += BATCH_SIZE) {
            int end = Math.min(limit, start + BATCH_SIZE);
            List<PFile> slice = vids.subList(start, end);
            List<String> ids = new ArrayList<>();
            for (PFile f : slice) ids.add(f.id);
            JSONObject resp = batchFileInfo(ctx, ref.sid, ids, sr.passCodeToken);
            if (resp == null) {
                UiEvents.get().log("直链提取批次失败（" + start + "-" + end + "），跳过。");
                continue;
            }
            Map<String, JSONObject> byId = new HashMap<>();
            JSONArray arr = resp.optJSONArray("files");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject jo = arr.optJSONObject(i);
                    if (jo != null) byId.put(jo.optString("id", ""), jo);
                }
            }
            for (PFile f : slice) {
                JSONObject jo = byId.get(f.id);
                String u = pickStreamUrl(jo);
                if (!u.isEmpty()) {
                    out.add(new Candidate(u, "", f.name, f.name, f.size, true, true, 100, 0,
                            "pikpak_stream", "PikPak 原画直链 · 国内直连", f.name));
                    ok++;
                }
            }
        }
        UiEvents.get().log("直链提取完成 (" + (System.currentTimeMillis() - t0) + " ms): 成功 " + ok + " / " + limit + " 个视频。");
        return out;
    }

    public static String pickStreamUrl(JSONObject f) {
        if (f == null) return "";
        JSONArray medias = f.optJSONArray("medias");
        String firstMedia = "";
        if (medias != null) {
            for (int i = 0; i < medias.length(); i++) {
                JSONObject m = medias.optJSONObject(i);
                if (m == null) continue;
                JSONObject link = m.optJSONObject("link");
                String u = link != null ? link.optString("url", "") : "";
                if (u.isEmpty()) continue;
                if (i == 0) firstMedia = u;
                if ("Original".equals(m.optString("media_name", ""))) return toDirectHost(u);
            }
        }
        String web = f.optString("web_content_link", "");
        if (!web.isEmpty()) return toDirectHost(web);
        return firstMedia.isEmpty() ? "" : toDirectHost(firstMedia);
    }

    static String toDirectHost(String url) {
        if (url == null) return "";
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) return url;
        schemeEnd += 3;
        int slash = url.indexOf('/', schemeEnd);
        String host = slash < 0 ? url.substring(schemeEnd) : url.substring(schemeEnd, slash);
        if (host.endsWith(".mypikpak.com")) {
            host = host.substring(0, host.length() - ".mypikpak.com".length()) + ".pikpakdrive.com";
        }
        return url.substring(0, schemeEnd) + host + (slash < 0 ? "" : url.substring(slash));
    }

    private static String deviceId(Context ctx) {
        String id = Prefs.sp(ctx).getString("pp_api_device_id", "");
        if (id != null && id.length() == 32) return id;
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        id = hex(b);
        Prefs.sp(ctx).edit().putString("pp_api_device_id", id).apply();
        return id;
    }

    private static Proxy buildProxyObj(String host, int port) {
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(host, port));
    }

    private static String proxyKey(Proxy p) {
        return p == null ? "DIRECT" : p.toString();
    }

    private static JSONObject batchFileInfo(Context ctx, String sid, List<String> ids, String passCodeToken) {
        JSONObject body = new JSONObject();
        try {
            body.put("share_id", sid);
            body.put("pass_code_token", passCodeToken == null ? "" : passCodeToken);
            body.put("file_ids", new JSONArray(ids));
        } catch (Exception e) {
            return null;
        }

        List<Proxy> proxies = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        Proxy configured = Prefs.pikpakProxy(ctx);
        addProxy(proxies, keys, configured);
        addProxy(proxies, keys, cachedProxy);
        addProxy(proxies, keys, null);
        for (String h : RELAY_HOSTS) addProxy(proxies, keys, buildProxyObj(h, RELAY_PORT));

        for (Proxy p : proxies) {
            String cap = ensureCaptcha(ctx, p);
            if (cap.isEmpty()) continue;
            for (int attempt = 0; attempt < 2; attempt++) {
                Result r = postJson(API_BASE + "/drive/v1/share:batch_file_info", p, captchaHeaders(cap, deviceId(ctx), passCodeToken), body.toString(), 14000);
                if (r.text.contains("captcha_invalid") && attempt == 0) {
                    cachedCaptcha = "";
                    cap = ensureCaptcha(ctx, p);
                    if (cap.isEmpty()) break;
                    continue;
                }
                if (r.status == 200) {
                    try {
                        JSONObject jo = new JSONObject(r.text);
                        if (jo.optJSONArray("files") != null) {
                            cachedProxy = p;
                            return jo;
                        }
                    } catch (Exception ignored) {}
                }
                String snippet = r.text.length() > 120 ? r.text.substring(0, 120) : r.text;
                UiEvents.get().log("直链接口经出口 " + proxyKey(p) + " 返回异常: HTTP " + r.status + " " + snippet);
                break;
            }
        }
        return null;
    }

    private static void addProxy(List<Proxy> list, List<String> keys, Proxy p) {
        String k = proxyKey(p);
        if (!keys.contains(k)) { keys.add(k); list.add(p); }
    }

    private static Map<String, String> captchaHeaders(String cap, String deviceId, String pctl) {
        Map<String, String> h = new HashMap<>();
        h.put("X-Device-Id", deviceId);
        h.put("X-Client-Id", CLIENT_ID);
        h.put("X-Captcha-Token", cap);
        h.put("x-global-file-token", pctl == null ? "" : pctl);
        return h;
    }

    private static String ensureCaptcha(Context ctx, Proxy p) {
        if (!cachedCaptcha.isEmpty() && System.currentTimeMillis() < captchaExpireAt) return cachedCaptcha;
        String did = deviceId(ctx);
        String ts = String.valueOf(System.currentTimeMillis());
        try {
            String sign = captchaSign(did, ts);
            JSONObject body = new JSONObject();
            body.put("client_id", CLIENT_ID);
            body.put("action", ACTION);
            body.put("device_id", did);
            JSONObject meta = new JSONObject();
            meta.put("captcha_sign", sign);
            meta.put("client_version", VERSION);
            meta.put("package_name", PKG);
            meta.put("user_id", "");
            meta.put("timestamp", ts);
            body.put("meta", meta);
            Map<String, String> h = new HashMap<>();
            h.put("X-Device-Id", did);
            Result r = postJson(USER_BASE + "/v1/shield/captcha/init", p, h, body.toString(), 12000);
            if (r.status == 200) {
                JSONObject jo = new JSONObject(r.text);
                String token = jo.optString("captcha_token", "");
                if (!token.isEmpty()) {
                    cachedCaptcha = token;
                    long exp = jo.optLong("expires_in", 600);
                    captchaExpireAt = System.currentTimeMillis() + Math.max(60L, exp - 60L) * 1000L;
                    return token;
                }
            }
            UiEvents.get().log("获取 PikPak 验证码令牌失败（出口 " + proxyKey(p) + "）: HTTP " + r.status);
        } catch (Exception e) {
            UiEvents.get().log("获取 PikPak 验证码异常（出口 " + proxyKey(p) + "）: " + e.getMessage());
        }
        return "";
    }

    private static String captchaSign(String deviceId, String ts) throws Exception {
        String s = CLIENT_ID + VERSION + PKG + deviceId + ts;
        for (String salt : SALTS) s = md5Hex(s + salt);
        return "1." + s;
    }

    private static String buildUa(String did, String ts) throws Exception {
        String sha1 = shaHex(did + PKG + "1appkey");
        String ds = "div101." + did + md5Hex(sha1);
        return "ANDROID-" + PKG + "/" + VERSION + " protocolVersion/200 accesstype/ clientid/" + CLIENT_ID
                + " clientversion/" + VERSION + " action_type/ networktype/WIFI sessionid/ deviceid/" + did
                + " providername/NONE devicesign/" + ds + " refresh_token/ sdkversion/2.0.4.204000 datetime/" + ts
                + " usrno/ appname/" + PKG + " session_origin/ grant_type/ appid/ clientip/ devicename/Xiaomi_M2004j7ac"
                + " osversion/13 platformversion/10 accessmode/ devicemodel/M2004J7AC";
    }

    private static String md5Hex(String s) throws Exception {
        return hex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static String shaHex(String s) throws Exception {
        return hex(MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte v : b) {
            char c1 = Character.forDigit((v >> 4) & 0xF, 16);
            char c2 = Character.forDigit(v & 0xF, 16);
            sb.append(c1).append(c2);
        }
        return sb.toString();
    }

    private static final class Result {
        final int status;
        final String text;
        Result(int status, String text) { this.status = status; this.text = text; }
    }

    private static Result postJson(String url, Proxy proxy, Map<String, String> headers, String body, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) (proxy != null ? new URL(url).openConnection(proxy) : new URL(url).openConnection());
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            String did = "";
            String ua = headers.get("X-Device-Id");
            if (ua != null) did = ua;
            conn.setRequestProperty("User-Agent", buildUa(did, String.valueOf(System.currentTimeMillis())));
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(out.length);
            OutputStream os = conn.getOutputStream();
            os.write(out);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = readText(in);
            return new Result(code, text);
        } catch (Exception e) {
            return new Result(-1, String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readText(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
                if (bos.size() > 8 * 1024 * 1024) break;
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }
}
