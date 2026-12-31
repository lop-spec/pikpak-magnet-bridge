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
        o.useApibay = true;
        o.useDmhy = s.getBoolean("opt_use_dmhy", false);
        o.includeNonExact = true;
        o.proxyHost = "";
        o.proxyPort = 0;
        o.proxySocks = false;
        o.customSearchUrlTemplate = s.getString("opt_custom_tpl", "");
        return o;
    }

    public static Proxy pikpakProxy(Context c) {
        SharedPreferences s = sp(c);
        boolean useForPikpak = s.getBoolean("proxy_for_pikpak", false);
        if (!useForPikpak) return null;
        return Http.buildProxy(s.getString("proxy_host", ""), s.getInt("proxy_port", 0), s.getBoolean("proxy_socks", false));
    }

    public static String defaultPlayerPkg(Context c) {
        SharedPreferences s = sp(c);
        if (!s.getBoolean("migrated_feiniao_v1", false)) {
            s.edit().putString("default_player", "feiniao").putBoolean("migrated_feiniao_v1", true).apply();
        }
        String k = s.getString("default_player", "feiniao");
        return Launchers.playerPkg(k);
    }
}
