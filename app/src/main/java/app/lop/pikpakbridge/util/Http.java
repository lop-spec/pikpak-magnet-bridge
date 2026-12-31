package app.lop.pikpakbridge.util;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class Http {
    public static final String DEFAULT_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private Http() {}

    public static Proxy buildProxy(String host, int port, boolean socks) {
        if (host == null || host.trim().isEmpty() || port <= 0 || port > 65535) return null;
        return new Proxy(socks ? Proxy.Type.SOCKS : Proxy.Type.HTTP, new InetSocketAddress(host.trim(), port));
    }

    public static String getString(String url, Proxy proxy, String ua, Map<String, String> headers, int timeoutMs) throws Exception {
        byte[] b = getBytes(url, proxy, ua, headers, timeoutMs);
        return new String(b, StandardCharsets.UTF_8);
    }

    public static byte[] getBytes(String url, Proxy proxy, String ua, Map<String, String> headers, int timeoutMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) (proxy != null ? new URL(url).openConnection(proxy) : new URL(url).openConnection());
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", ua == null ? DEFAULT_UA : ua);
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                    total += n;
                    if (total > 8 * 1024 * 1024) break;
                }
                try { in.close(); } catch (Exception ignored) {}
            }
            byte[] body = bos.toByteArray();
            if (code >= 400) {
                throw new HttpException(code, new String(body, StandardCharsets.UTF_8));
            }
            return body;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static class HttpException extends Exception {
        public final int code;
        public final String body;
        public HttpException(int code, String body) {
            super("HTTP " + code + ": " + body.substring(0, Math.min(body.length(), 200)));
            this.code = code;
            this.body = body;
        }
    }
}
