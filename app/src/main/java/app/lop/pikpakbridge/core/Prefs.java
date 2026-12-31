package app.lop.pikpakbridge.core;

import android.content.Context;
import android.content.SharedPreferences;

import app.lop.pikpakbridge.util.Http;

import java.net.Proxy;

public final class Prefs {
    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("bridge_prefs", Context.MODE_PRIVATE);
    }

    public static MagnetMatcher.Options magnetOptions(Context c) {
        SharedPreferences s = sp(c);
        MagnetMatcher.Options o = new MagnetMatcher.Options();
        o.useApibay = s.getBoolean("use_apibay", true);
        o.useDmhy = s.getBoolean("use_dmhy", false);
        o.includeNonExact = s.getBoolean("include_non_exact", false);
        o.proxyHost = s.getString("proxy_host", "");
        o.proxyPort = s.getInt("proxy_port", 0);
        o.proxySocks = s.getBoolean("proxy_socks", false);
        o.customSearchUrlTemplate = s.getString("custom_url_tpl", "");
        return o;
    }

    public static Proxy pikpakProxy(Context c) {
        SharedPreferences s = sp(c);
        boolean useForPikpak = s.getBoolean("proxy_for_pikpak", false);
        if (!useForPikpak) return null;
        return Http.buildProxy(s.getString("proxy_host", ""), s.getInt("proxy_port", 0), s.getBoolean("proxy_socks", false));
    }

    public static String defaultPlayerPkg(Context c) {
        String k = sp(c).getString("default_player", "mankson");
        return Launchers.playerPkg(k);
    }
}
