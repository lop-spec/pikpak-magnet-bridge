package app.lop.pikpakbridge.util;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Devalue {
    private static final Set<String> WRAPPERS = new HashSet<>(Arrays.asList(
            "ShallowReactive", "Reactive", "Ref", "ShallowRef", "Readonly", "ShallowReadonly"));
    private final JSONArray arr;
    private final Map<Integer, Object> memo = new LinkedHashMap<>();

    public Devalue(JSONArray arr) {
        this.arr = arr;
    }

    public Object resolveRoot() {
        return resolve(0, 0);
    }

    private Object resolve(int idx, int depth) {
        if (idx < 0 || idx >= arr.length() || depth > 300) return null;
        if (memo.containsKey(idx)) return memo.get(idx);
        Object v;
        try {
            v = arr.get(idx);
        } catch (Exception e) {
            return null;
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            if (a.length() == 2 && a.opt(0) instanceof String && WRAPPERS.contains(a.optString(0))) {
                Object inner = resolve(a.optInt(1, -1), depth + 1);
                memo.put(idx, inner);
                return inner;
            }
            List<Object> list = new ArrayList<>();
            memo.put(idx, list);
            for (int i = 0; i < a.length(); i++) {
                Object item = a.opt(i);
                if (item instanceof Number) {
                    list.add(resolve(((Number) item).intValue(), depth + 1));
                } else if (item == JSONObject.NULL) {
                    list.add(null);
                } else {
                    list.add(item);
                }
            }
            return list;
        }
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            Map<String, Object> map = new LinkedHashMap<>();
            memo.put(idx, map);
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object item = o.opt(k);
                if (item instanceof Number) {
                    map.put(k, resolve(((Number) item).intValue(), depth + 1));
                } else if (item == JSONObject.NULL) {
                    map.put(k, null);
                } else {
                    map.put(k, item);
                }
            }
            return map;
        }
        Object out = v == JSONObject.NULL ? null : v;
        memo.put(idx, out);
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    public static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public static long longVal(Object o, long def) {
        if (o instanceof Number) return ((Number) o).longValue();
        if (o instanceof String) {
            try { return Long.parseLong(((String) o).trim()); } catch (Exception ignored) {}
        }
        return def;
    }
}
