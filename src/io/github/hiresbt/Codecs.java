package io.github.hiresbt;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Codec-Wissen ohne Android-Abhaengigkeiten: wird von App und Engine benutzt. */
final class Codecs {

    static final int TYPE_SBC = 0;
    static final int TYPE_AAC = 1;
    static final int TYPE_APTX = 2;
    static final int TYPE_APTX_HD = 3;
    static final int TYPE_LDAC = 4;
    static final int TYPE_SSC = 8;

    static final long LDAC_HQ = 1000;
    static final long LDAC_SQ = 1001;
    static final long LDAC_MQ = 1002;
    static final long LDAC_ABR = 1003;
    static final long[] LDAC_QUALITIES = {LDAC_HQ, LDAC_SQ, LDAC_MQ, LDAC_ABR};

    /** Flag -> Hz, aufsteigend sortiert. */
    private static final int[][] RATES = {
            {0x200, 8000}, {0x40, 16000}, {0x80, 24000}, {0x100, 32000}, {0x1, 44100},
            {0x2, 48000}, {0x4, 88200}, {0x8, 96000}, {0x10, 176400}, {0x20, 192000}};
    /** Flag -> Bit, aufsteigend sortiert. */
    private static final int[][] BITS = {{0x1, 16}, {0x2, 24}, {0x4, 32}};

    private Codecs() {
    }

    // ------------------------------------------------------------------ Masken

    static List<Integer> rates(int mask) {
        List<Integer> l = new ArrayList<>();
        for (int[] r : RATES) if ((mask & r[0]) != 0) l.add(r[0]);
        return l;
    }

    static List<Integer> bits(int mask) {
        List<Integer> l = new ArrayList<>();
        int known = 0;
        for (int[] b : BITS) {
            known |= b[0];
            if ((mask & b[0]) != 0) l.add(b[0]);
        }
        for (int bit = 0x8; bit != 0 && bit <= 0x40000000; bit <<= 1) {
            if ((mask & bit) != 0 && (known & bit) == 0) l.add(bit);
        }
        return l;
    }

    static List<Integer> channels(int mask) {
        List<Integer> l = new ArrayList<>();
        if ((mask & 0x1) != 0) l.add(0x1);
        if ((mask & 0x2) != 0) l.add(0x2);
        return l;
    }

    static int highest(List<Integer> l) {
        return l.isEmpty() ? 0 : l.get(l.size() - 1);
    }

    // ------------------------------------------------------------------ Texte

    static int rateHz(int flag) {
        for (int[] r : RATES) if (r[0] == flag) return r[1];
        return 0;
    }

    static String rateLabel(int flag) {
        int hz = rateHz(flag);
        if (hz == 0) return L.t("Auto", "Automatisch");
        if (hz % 1000 == 0) return (hz / 1000) + " kHz";
        return String.format(L.numbers(), "%.1f kHz", hz / 1000.0);
    }

    static String bitsLabel(int flag) {
        for (int[] b : BITS) if (b[0] == flag) return L.t(b[1] + "-bit", b[1] + " Bit");
        if (flag == 0) return L.t("Auto", "Automatisch");
        if (flag == 0x8) return L.t("24-bit UHQ", "24 Bit UHQ");
        return "Format 0x" + Integer.toHexString(flag);
    }

    static String channelLabel(int flag) {
        if (flag == 0x1) return "Mono";
        if (flag == 0x2) return "Stereo";
        return L.t("Auto", "Automatisch");
    }

    static String ldacLabel(long q) {
        if (q == LDAC_HQ) return "990 kbps";
        if (q == LDAC_SQ) return "660 kbps";
        if (q == LDAC_MQ) return "330 kbps";
        return L.t("Adaptive", "Adaptiv");
    }

    static String ldacDetail(long q) {
        if (q == LDAC_HQ) return L.t("Best sound quality", "Beste Klangqualität");
        if (q == LDAC_SQ) return L.t("Balance of sound and connection", "Ausgewogen zwischen Klang und Verbindung");
        if (q == LDAC_MQ) return L.t("Most stable connection", "Stabilste Verbindung");
        return L.t("Adjusts the bitrate to the connection", "Passt die Bitrate laufend an die Verbindung an");
    }

    static String codecLabel(String name, int type) {
        if (name == null || name.isEmpty() || name.startsWith("UNKNOWN")) {
            switch (type) {
                case 0: return "SBC";
                case 1: return "AAC";
                case 2: return "aptX";
                case 3: return "aptX HD";
                case 4: return "LDAC";
                case 8: return "Samsung Seamless";
                default: return "Codec " + type;
            }
        }
        if (name.equalsIgnoreCase("SSC")) return "Samsung Seamless";
        return name;
    }

    static String codecDetail(int type, String name) {
        switch (type) {
            case TYPE_LDAC:
                return L.t("Hi-Res, up to 990 kbps", "Hi-Res, bis 990 kbps");
            case TYPE_APTX_HD:
                return L.t("24-bit, 576 kbps", "24 Bit, 576 kbps");
            case TYPE_APTX:
                return L.t("352 kbps, low latency", "352 kbps, geringe Verzögerung");
            case TYPE_AAC:
                return L.t("Up to about 256 kbps", "Bis etwa 256 kbps");
            case TYPE_SBC:
                return L.t("Basic codec, up to about 328 kbps", "Grundcodec, bis etwa 328 kbps");
            default:
                if (type == TYPE_SSC || "SSC".equalsIgnoreCase(name)) {
                    return L.t("Galaxy Buds only · UHQ: 24-bit / 96 kHz, up to 2304 kbps (adaptive)",
                            "Nur Galaxy Buds · UHQ: 24 Bit / 96 kHz, bis 2304 kbps (passt sich an)");
                }
                return L.t("Vendor-specific", "Herstellerspezifisch");
        }
    }

    static String name(JSONObject c) {
        return codecLabel(c.optString("name"), c.optInt("type"));
    }

    /** "LDAC · 96 kHz · 32 Bit · 990 kbps" */
    static String summary(JSONObject c) {
        if (c == null) return L.t("Unknown", "Unbekannt");
        StringBuilder sb = new StringBuilder(name(c));
        int rate = c.optInt("sampleRate");
        int bits = c.optInt("bits");
        if (rate != 0) sb.append(" · ").append(rateLabel(rate));
        if (bits != 0) sb.append(" · ").append(bitsLabel(bits));
        if (c.optInt("type") == TYPE_LDAC) sb.append(" · ").append(ldacLabel(c.optLong("spec1")));
        if (isUhq(c)) sb.append(bits != 0x8 ? " · UHQ" : "").append(L.t(" · up to 2304 kbps", " · bis 2304 kbps"));
        return sb.toString();
    }

    /** Was gerade wirklich laeuft: LDAC-Stufe nur, wenn sie aus dem Sender-Protokoll bestaetigt ist. */
    static String nowSummary(JSONObject c) {
        if (c == null || c.optInt("type") != TYPE_LDAC || c.optBoolean("verified")) return summary(c);
        JSONObject x = copy(c);
        x.remove("spec1");
        String s = summary(x);
        return s.substring(0, s.lastIndexOf(" · "));
    }

    /** Kurzform fuer die Kachel. */
    static String tileSummary(JSONObject c) {
        if (c == null) return L.t("Best quality", "Beste Qualität");
        if (c.optInt("type") == TYPE_LDAC) return "LDAC · " + ldacLabel(c.optLong("spec1"));
        if (isUhq(c)) return L.t("SSC UHQ · up to 2304 kbps", "SSC UHQ · bis 2304 kbps");
        int rate = c.optInt("sampleRate");
        return rate == 0 ? name(c) : name(c) + " · " + rateLabel(rate);
    }

    /** LDAC-Modus aus dem Sender-Protokoll -> codecSpecific1 (0 = unbekannt). */
    static long ldacSpecForMode(String mode) {
        if ("HIGH".equals(mode)) return LDAC_HQ;
        if ("MID".equals(mode)) return LDAC_SQ;
        if ("LOW".equals(mode)) return LDAC_MQ;
        if ("ABR".equals(mode)) return LDAC_ABR;
        return 0;
    }

    /** Neuer Status meldet weniger Codecs als der gemerkte (nur SBC: Dual Audio oder Verbindungsaufbau). */
    static boolean poorer(JSONObject now, JSONObject before) {
        JSONArray a = now == null ? null : now.optJSONArray("selectable");
        JSONArray b = before == null ? null : before.optJSONArray("selectable");
        int na = a == null ? 0 : a.length();
        int nb = b == null ? 0 : b.length();
        return na <= 1 && nb > na;
    }

    /** Samsung Seamless im UHQ-Modus (24 Bit / 96 kHz). */
    static boolean isUhq(JSONObject c) {
        return c != null && c.optInt("type") == TYPE_SSC && c.optInt("sampleRate") >= 0x8;
    }

    // ------------------------------------------------------------------ Auswahl

    static List<JSONObject> selectable(JSONObject status) {
        List<JSONObject> l = new ArrayList<>();
        JSONArray a = status == null ? null : status.optJSONArray("selectable");
        if (a != null) for (int i = 0; i < a.length(); i++) l.add(a.optJSONObject(i));
        Collections.sort(l, (x, y) -> Integer.compare(y.optInt("priority"), x.optInt("priority")));
        return l;
    }

    static JSONObject capability(JSONObject status, int type) {
        for (JSONObject c : selectable(status)) if (c.optInt("type") == type) return c;
        return null;
    }

    /** Hoechste Einstellung, die dieser Codec auf diesem Geraet kann. */
    static JSONObject bestFor(JSONObject cap) {
        int type = cap.optInt("type");
        List<Integer> ch = channels(cap.optInt("channel"));
        JSONObject o = new JSONObject();
        put(o, "type", type);
        put(o, "name", cap.optString("name"));
        put(o, "sampleRate", highest(rates(cap.optInt("sampleRate"))));
        put(o, "bits", highest(bits(cap.optInt("bits"))));
        put(o, "channel", ch.contains(0x2) ? 0x2 : highest(ch));
        put(o, "spec1", type == TYPE_LDAC ? LDAC_HQ : cap.optLong("spec1"));
        return o;
    }

    /** Bester Codec (hoechste System-Prioritaet) in bester Einstellung. */
    static JSONObject best(JSONObject status) {
        List<JSONObject> sel = selectable(status);
        return sel.isEmpty() ? null : bestFor(sel.get(0));
    }

    static boolean matches(JSONObject cur, JSONObject want) {
        if (cur == null || want == null) return false;
        int type = want.optInt("type");
        if (cur.optInt("type") != type) return false;
        int rate = want.optInt("sampleRate");
        if (rate != 0 && cur.optInt("sampleRate") != rate) return false;
        int bits = want.optInt("bits");
        if (bits != 0 && cur.optInt("bits") != bits) return false;
        int ch = want.optInt("channel");
        if (ch != 0 && cur.optInt("channel") != ch) return false;
        if (type == TYPE_LDAC) {
            long w = want.optLong("spec1");
            long c = cur.optLong("spec1");
            if (w == LDAC_ABR) return c == LDAC_ABR || c == 0;
            return c == w;
        }
        return true;
    }

    static JSONObject copy(JSONObject o) {
        try {
            return new JSONObject(o.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
