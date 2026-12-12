package io.github.hiresbt;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Map;

/** Gespeicherte Einstellungen der App. */
final class Store {

    private static final String ENABLED = "enabled";
    private static final String LAST = "last_addr";
    private static final String WANT = "want.";
    private static final String CACHE = "cache.";
    private static final String DUAL = "dual";

    private Store() {
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("hiresbt", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return p(c).getBoolean(ENABLED, false);
    }

    static void setEnabled(Context c, boolean on) {
        p(c).edit().putBoolean(ENABLED, on).apply();
    }

    static String lastAddr(Context c) {
        return p(c).getString(LAST, null);
    }

    static void setLastAddr(Context c, String addr) {
        p(c).edit().putString(LAST, addr).apply();
    }

    static JSONObject wanted(Context c, String addr) {
        return addr == null ? null : read(p(c).getString(WANT + addr, null));
    }

    static void setWanted(Context c, String addr, JSONObject want) {
        p(c).edit().putString(WANT + addr, want.toString()).apply();
    }

    static void clearWanted(Context c, String addr) {
        p(c).edit().remove(WANT + addr).apply();
    }

    static JSONObject cached(Context c, String addr) {
        return addr == null ? null : read(p(c).getString(CACHE + addr, null));
    }

    static void setCached(Context c, String addr, JSONObject status) {
        p(c).edit().putString(CACHE + addr, status.toString()).apply();
    }

    /** Was der Hintergrunddienst halten soll: eigene Auswahl pro Geraet, sonst beste Qualitaet. */
    static JSONObject watcherConfig(Context c) {
        JSONObject devices = new JSONObject();
        for (Map.Entry<String, ?> e : p(c).getAll().entrySet()) {
            if (!e.getKey().startsWith(WANT) || !(e.getValue() instanceof String)) continue;
            JSONObject w = read((String) e.getValue());
            if (w != null) Codecs.put(devices, e.getKey().substring(WANT.length()), w);
        }
        JSONObject cfg = new JSONObject();
        Codecs.put(cfg, "devices", devices);
        return cfg;
    }

    /** Ergebnis von "engine status" uebernehmen: verbundenes Geraet und alle, die der Dienst kennt. */
    static void remember(Context c, JSONObject st) {
        JSONObject dev = st.optJSONObject("device");
        String live = dev == null ? null : dev.optString("address");
        JSONObject known = st.optJSONObject("known");
        if (known != null) {
            java.util.Iterator<String> it = known.keys();
            while (it.hasNext()) {
                String a = it.next();
                JSONObject entry = known.optJSONObject(a);
                if (entry != null && !a.equals(live) && !Codecs.poorer(entry, cached(c, a))) setCached(c, a, entry);
            }
        }
        if (live != null) {
            JSONObject copy = Codecs.copy(st);
            copy.remove("known");
            // Waehrend Dual Audio meldet das System nur SBC: die echten Faehigkeiten behalten.
            if (!Codecs.poorer(copy, cached(c, live))) setCached(c, live, copy);
            setLastAddr(c, live);
        }
        p(c).edit().putBoolean(DUAL, st.optBoolean("dual")).apply();
    }

    static boolean dual(Context c) {
        return p(c).getBoolean(DUAL, false);
    }

    /** Alle Geraete, die die App schon einmal verbunden gesehen hat (Adresse -> letzter Status). */
    static Map<String, JSONObject> knownDevices(Context c) {
        Map<String, JSONObject> m = new java.util.TreeMap<>();
        for (Map.Entry<String, ?> e : p(c).getAll().entrySet()) {
            if (!e.getKey().startsWith(CACHE) || !(e.getValue() instanceof String)) continue;
            JSONObject st = read((String) e.getValue());
            if (st != null && st.optJSONObject("device") != null) m.put(e.getKey().substring(CACHE.length()), st);
        }
        return m;
    }

    /** Was fuer dieses Geraet gilt: eigene Auswahl, sonst das Beste, was es kann. */
    static JSONObject target(Context c, String addr) {
        JSONObject st = cached(c, addr);
        JSONObject w = wanted(c, addr);
        if (w != null && (st == null || Codecs.capability(st, w.optInt("type")) != null)) return w;
        return st == null ? null : Codecs.best(st);
    }

    /** Zielwert fuer das zuletzt benutzte Geraet, fuer die Anzeige in der Kachel. */
    static JSONObject currentTarget(Context c) {
        return target(c, lastAddr(c));
    }

    private static JSONObject read(String s) {
        if (s == null) return null;
        try {
            return new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }
}
