package io.github.hiresbt;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothCodecStatus;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Looper;
import android.os.Process;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Laeuft als Shell-Nutzer (uid 2000) ueber app_process, gestartet von Shizuku.
 * Die Shell hat BLUETOOTH_PRIVILEGED und darf damit die Codec-Einstellung setzen.
 *
 * Befehle:
 *   status                         aktives Geraet, aktueller Codec, Faehigkeiten (JSON)
 *   apply TYPE RATE BITS CH SPEC1  Codec fest einstellen (hoechste Prioritaet)
 *   auto                           zurueck auf Automatik
 *   watch BASE64JSON               Dienst: haelt die gewuenschte Einstellung bei jedem Verbinden
 */
public final class Engine {

    static final int PRIO_DEFAULT = 0;
    static final int PRIO_HIGHEST = 1000000;
    static final int TYPE_LDAC = 4;
    static final long LDAC_ABR = 1003;

    private static Context ctx;
    private static BluetoothAdapter adapter;
    private static BluetoothA2dp a2dp;

    public static void main(final String[] args) {
        Looper.prepareMainLooper();
        try {
            // ActivityThread legt Handler an und muss deshalb im Haupt-Thread entstehen.
            ctx = new ShellContext(systemContext());
        } catch (Throwable t) {
            out(error(t));
            System.exit(2);
        }
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                int code;
                try {
                    code = Engine.run(args);
                } catch (Throwable t) {
                    out(error(t));
                    code = 2;
                }
                System.out.flush();
                System.exit(code);
            }
        }, "engine");
        worker.start();
        Looper.loop();
    }

    static int run(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("Missing command");
        String cmd = args[0];
        init();
        switch (cmd) {
            case "status":
                out(status().put("known", readKnown()));
                return 0;
            case "apply": {
                int type = Integer.parseInt(args[1]);
                int rate = Integer.parseInt(args[2]);
                int bits = Integer.parseInt(args[3]);
                int ch = Integer.parseInt(args[4]);
                long spec1 = Long.parseLong(args[5]);
                BluetoothDevice dev = activeDevice();
                if (dev == null) throw new IllegalStateException(L.t("No Bluetooth audio device connected", "Kein Bluetooth-Audiogerät verbunden"));
                applyForced(dev, type, PRIO_HIGHEST, rate, bits, ch, spec1);
                waitFor(dev, type, spec1);
                out(status());
                return 0;
            }
            case "raw": {
                BluetoothDevice dev = activeDevice();
                if (dev == null) throw new IllegalStateException(L.t("No Bluetooth audio device connected", "Kein Bluetooth-Audiogerät verbunden"));
                set(dev, build(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]),
                        Integer.parseInt(args[4]), Integer.parseInt(args[5]), Long.parseLong(args[6])));
                Thread.sleep(1500);
                out(status());
                return 0;
            }
            case "auto": {
                BluetoothDevice dev = activeDevice();
                if (dev == null) {
                    out(new JSONObject().put("ok", true).put("device", JSONObject.NULL));
                    return 0;
                }
                resetToAuto(dev);
                Thread.sleep(1200);
                out(status());
                return 0;
            }
            case "watch":
                Watcher.run(new JSONObject(new String(Base64.decode(args[1], Base64.DEFAULT), "UTF-8")));
                return 0;
            default:
                throw new IllegalArgumentException("Unknown command: " + cmd);
        }
    }

    // ------------------------------------------------------------------ Setup

    static void init() throws Exception {
        adapter = makeAdapter(ctx);
        if (adapter == null) throw new IllegalStateException(L.t("No Bluetooth adapter", "Kein Bluetooth-Adapter"));
        a2dp = connectA2dp();
    }

    /** Systemkontext ohne App, wie ihn auch scrcpy benutzt. */
    private static Context systemContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        try {
            // Registriert u. a. den Bluetooth-Dienstmanager (macht eine App beim Start automatisch).
            Method init = at.getDeclaredMethod("initializeMainlineModules");
            init.setAccessible(true);
            init.invoke(null);
        } catch (Throwable t) {
            System.err.println("initializeMainlineModules: " + t);
        }
        Constructor<?> c = at.getDeclaredConstructor();
        c.setAccessible(true);
        Object thread = c.newInstance();
        Field cur = at.getDeclaredField("sCurrentActivityThread");
        cur.setAccessible(true);
        cur.set(null, thread);
        Field sys = at.getDeclaredField("mSystemThread");
        sys.setAccessible(true);
        sys.setBoolean(thread, true);
        try {
            // Neuere Android-Versionen brauchen einen ConfigurationController.
            Class<?> ccClass = Class.forName("android.app.ConfigurationController");
            Class<?> internal = Class.forName("android.app.ActivityThreadInternal");
            Constructor<?> ccCtor = ccClass.getDeclaredConstructor(internal);
            ccCtor.setAccessible(true);
            Field ccField = at.getDeclaredField("mConfigurationController");
            ccField.setAccessible(true);
            ccField.set(thread, ccCtor.newInstance(thread));
        } catch (Throwable ignored) {
        }
        try {
            // App-Infos fuer com.android.shell hinterlegen.
            Class<?> bindClass = Class.forName("android.app.ActivityThread$AppBindData");
            Constructor<?> bindCtor = bindClass.getDeclaredConstructor();
            bindCtor.setAccessible(true);
            Object bind = bindCtor.newInstance();
            android.content.pm.ApplicationInfo ai = new android.content.pm.ApplicationInfo();
            ai.packageName = "com.android.shell";
            Field aiField = bindClass.getDeclaredField("appInfo");
            aiField.setAccessible(true);
            aiField.set(bind, ai);
            Field bound = at.getDeclaredField("mBoundApplication");
            bound.setAccessible(true);
            bound.set(thread, bind);
        } catch (Throwable ignored) {
        }
        Method gsc = at.getDeclaredMethod("getSystemContext");
        gsc.setAccessible(true);
        return (Context) gsc.invoke(thread);
    }

    /** Gibt sich als com.android.shell aus, damit die Berechtigungspruefung zur uid passt. */
    static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) {
            super(base);
        }

        @Override
        public String getPackageName() {
            return "com.android.shell";
        }

        @Override
        public String getOpPackageName() {
            return "com.android.shell";
        }

        @Override
        public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build();
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }
    }

    private static BluetoothAdapter makeAdapter(Context c) {
        try {
            Constructor<BluetoothManager> k = BluetoothManager.class.getDeclaredConstructor(Context.class);
            k.setAccessible(true);
            BluetoothAdapter a = k.newInstance(c).getAdapter();
            if (a != null) return a;
            System.err.println("BluetoothManager: null");
        } catch (Throwable t) {
            System.err.println("BluetoothManager: " + t);
        }
        return BluetoothAdapter.getDefaultAdapter();
    }

    /** Neu verbinden, z. B. nachdem Bluetooth aus- und wieder eingeschaltet wurde. */
    static void reconnect() throws Exception {
        a2dp = connectA2dp();
    }

    private static BluetoothA2dp connectA2dp() throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final BluetoothProfile[] holder = new BluetoothProfile[1];
        boolean ok = adapter.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                holder[0] = proxy;
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(int profile) {
            }
        }, BluetoothProfile.A2DP);
        if (!ok) throw new IllegalStateException(L.t("A2DP profile not available", "A2DP-Profil nicht erreichbar"));
        if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException(L.t("A2DP profile not responding", "A2DP-Profil antwortet nicht"));
        return (BluetoothA2dp) holder[0];
    }

    // ------------------------------------------------------------------ Bluetooth

    static BluetoothDevice activeDevice() {
        try {
            Object d = call(a2dp, "getActiveDevice");
            if (d != null) return (BluetoothDevice) d;
        } catch (Throwable ignored) {
        }
        List<BluetoothDevice> list = a2dp.getConnectedDevices();
        return list.isEmpty() ? null : list.get(0);
    }

    /** Aktives LE-Audio-Geraet (LC3), dort gelten die A2DP-Codec-Einstellungen nicht. */
    static BluetoothDevice activeLeAudio() {
        try {
            Object l = call(adapter, "getActiveDevices", 22 /* BluetoothProfile.LE_AUDIO */);
            if (l instanceof List && !((List<?>) l).isEmpty()) {
                for (Object d : (List<?>) l) if (d != null) return (BluetoothDevice) d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static BluetoothCodecStatus codecStatus(BluetoothDevice dev) throws Exception {
        return (BluetoothCodecStatus) call(a2dp, "getCodecStatus", dev);
    }

    static void set(BluetoothDevice dev, BluetoothCodecConfig cfg) throws Exception {
        call(a2dp, "setCodecConfigPreference", dev, cfg);
    }

    static BluetoothCodecConfig build(int type, int prio, int rate, int bits, int ch, long spec1) {
        return new BluetoothCodecConfig.Builder()
                .setCodecType(type)
                .setCodecPriority(prio)
                .setSampleRate(rate)
                .setBitsPerSample(bits)
                .setChannelMode(ch)
                .setCodecSpecific1(spec1)
                .build();
    }

    /** Zurueck auf das, was das System selbst waehlt: normale Prioritaet, LDAC adaptiv. */
    static void resetToAuto(BluetoothDevice dev) throws Exception {
        BluetoothCodecStatus st = codecStatus(dev);
        BluetoothCodecConfig cur = st == null ? null : st.getCodecConfig();
        if (cur == null) return;
        int type = cur.getCodecType();
        long spec1 = type == TYPE_LDAC ? LDAC_ABR : 0;
        // Abtastrate und Bittiefe bleiben, nur die Bitrate wird wieder adaptiv.
        applyForced(dev, type, PRIO_DEFAULT, cur.getSampleRate(), cur.getBitsPerSample(), cur.getChannelMode(), spec1);
    }

    /**
     * Samsung beantwortet reine Qualitaetsaenderungen mit "codec not changed": die Anzeige zeigt den
     * neuen Wert, der Sender bleibt aber adaptiv. Ein kurzer Umweg ueber eine andere Abtastrate
     * zwingt das System, die Einstellung wirklich an den Sender zu geben.
     */
    static void applyForced(BluetoothDevice dev, int type, int prio, int rate, int bits, int ch, long spec1)
            throws Exception {
        BluetoothCodecStatus st = codecStatus(dev);
        BluetoothCodecConfig cur = st == null ? null : st.getCodecConfig();
        int curRate = cur != null && cur.getCodecType() == type ? cur.getSampleRate() : 0;
        if (rate == 0) rate = curRate;
        int alt = alternativeRate(st, type, rate, curRate);
        if (alt != 0) {
            set(dev, build(type, prio, alt, bits, ch, spec1));
            for (int i = 0; i < 15; i++) {
                Thread.sleep(100);
                BluetoothCodecStatus s = codecStatus(dev);
                if (s != null && s.getCodecConfig() != null && s.getCodecConfig().getSampleRate() == alt) break;
            }
        }
        set(dev, build(type, prio, rate, bits, ch, spec1));
    }

    private static int alternativeRate(BluetoothCodecStatus st, int type, int rate, int curRate) {
        if (st == null) return 0;
        int[] order = {0x2, 0x1, 0x8, 0x4, 0x10, 0x20};
        for (BluetoothCodecConfig c : st.getCodecsSelectableCapabilities()) {
            if (c.getCodecType() != type) continue;
            int mask = c.getSampleRate();
            for (int f : order) if ((mask & f) != 0 && f != rate && f != curRate) return f;
            for (int f : order) if ((mask & f) != 0 && f != rate) return f;
        }
        return 0;
    }

    static void waitFor(BluetoothDevice dev, int type, long spec1) throws Exception {
        for (int i = 0; i < 20; i++) {
            Thread.sleep(150);
            BluetoothCodecStatus st = codecStatus(dev);
            if (st != null && st.getCodecConfig() != null
                    && st.getCodecConfig().getCodecType() == type
                    && (type != TYPE_LDAC || st.getCodecConfig().getCodecSpecific1() == spec1)) {
                return;
            }
        }
    }

    static String deviceName(BluetoothDevice dev) {
        try {
            String alias = dev.getAlias();
            if (alias != null && !alias.isEmpty()) return alias;
        } catch (Throwable ignored) {
        }
        try {
            String n = dev.getName();
            if (n != null) return n;
        } catch (Throwable ignored) {
        }
        return dev.getAddress();
    }

    static String codecName(BluetoothCodecConfig c) {
        String s = String.valueOf(c);
        int i = s.indexOf("codecName:");
        if (i >= 0) {
            int j = s.indexOf(',', i);
            if (j > i) return s.substring(i + 10, j);
        }
        return "Codec " + c.getCodecType();
    }

    // ------------------------------------------------------------------ JSON

    static JSONObject status() throws Exception {
        JSONObject o = new JSONObject().put("ok", true);
        BluetoothDevice dev = activeDevice();
        if (dev == null) {
            o.put("device", JSONObject.NULL);
            BluetoothDevice le = activeLeAudio();
            if (le != null) o.put("le", new JSONObject().put("name", deviceName(le)).put("address", le.getAddress()));
            return o;
        }
        o.put("device", new JSONObject().put("name", deviceName(dev)).put("address", dev.getAddress()));
        BluetoothCodecStatus st = codecStatus(dev);
        if (st == null) return o;
        if (st.getCodecConfig() != null) o.put("current", json(st.getCodecConfig()));
        // Samsung meldet bei LDAC immer die zuletzt gewuenschte Stufe, nicht die echte.
        // Die echte schreibt der Dienst aus dem Sender-Protokoll mit.
        JSONObject cur = o.optJSONObject("current");
        if (cur != null && cur.optInt("type") == TYPE_LDAC) {
            JSONObject enc = readJsonFile(ENCODER_FILE);
            long spec = enc == null ? 0 : Codecs.ldacSpecForMode(enc.optString("mode"));
            if (spec != 0 && dev.getAddress().equals(enc.optString("addr"))) {
                cur.put("spec1", spec).put("verified", true);
            }
        }
        JSONArray sel = new JSONArray();
        for (BluetoothCodecConfig c : st.getCodecsSelectableCapabilities()) sel.put(json(c));
        o.put("selectable", sel);
        JSONArray loc = new JSONArray();
        for (BluetoothCodecConfig c : st.getCodecsLocalCapabilities()) loc.put(json(c));
        o.put("local", loc);
        remember(dev.getAddress(), o);

        // Alle verbundenen Geraete (Mehrfachverbindung / Samsung Dual Audio).
        JSONArray con = new JSONArray();
        boolean allSbcOnly = true;
        for (BluetoothDevice d : a2dp.getConnectedDevices()) {
            JSONObject e = new JSONObject().put("name", deviceName(d)).put("address", d.getAddress());
            try {
                BluetoothCodecStatus cs = d.equals(dev) ? st : codecStatus(d);
                if (cs != null && cs.getCodecConfig() != null) e.put("current", json(cs.getCodecConfig()));
                if (cs == null || !sbcOnly(cs)) allSbcOnly = false;
            } catch (Throwable t) {
                allSbcOnly = false;
            }
            con.put(e);
        }
        o.put("connected", con);
        // Samsung Dual Audio: zwei Geraete spielen gleichzeitig, das System erlaubt dann nur SBC.
        o.put("dual", con.length() >= 2 && allSbcOnly);
        return o;
    }

    private static boolean sbcOnly(BluetoothCodecStatus cs) {
        for (BluetoothCodecConfig c : cs.getCodecsSelectableCapabilities()) {
            if (c.getCodecType() != BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ Geraete-Gedaechtnis

    /** Jedes Geraet, das je verbunden war, mit seinen Faehigkeiten (der Dienst sieht alle, die App nicht). */
    static final String KNOWN_FILE = "/data/local/tmp/hiresbt-devices.json";
    /** Echter LDAC-Modus des Senders, vom Dienst aus dem Protokoll mitgeschrieben. */
    static final String ENCODER_FILE = "/data/local/tmp/hiresbt-encoder.json";

    static JSONObject readKnown() {
        JSONObject o = readJsonFile(KNOWN_FILE);
        return o == null ? new JSONObject() : o;
    }

    static JSONObject readJsonFile(String path) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path));
            return new JSONObject(new String(b, java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    static void writeJsonFile(String path, JSONObject o) {
        try {
            java.io.File tmp = new java.io.File(path + ".tmp");
            try (java.io.FileOutputStream f = new java.io.FileOutputStream(tmp)) {
                f.write(o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(new java.io.File(path))) tmp.delete();
        } catch (Throwable ignored) {
        }
    }

    private static void remember(String addr, JSONObject status) {
        try {
            JSONObject entry = new JSONObject()
                    .put("device", status.get("device"))
                    .put("current", status.opt("current"))
                    .put("selectable", status.get("selectable"))
                    .put("local", status.get("local"));
            JSONObject known = readKnown();
            JSONObject old = known.optJSONObject(addr);
            // Waehrend Dual Audio oder beim Verbindungsaufbau meldet das System nur SBC: nicht merken.
            if (old != null && Codecs.poorer(entry, old)) return;
            // Nur schreiben, wenn das Geraet neu ist oder sich Name/Faehigkeiten geaendert haben.
            if (old != null && String.valueOf(old.opt("device")).equals(String.valueOf(entry.opt("device")))
                    && String.valueOf(old.opt("selectable")).equals(String.valueOf(entry.opt("selectable")))) {
                return;
            }
            known.put(addr, entry);
            writeJsonFile(KNOWN_FILE, known);
        } catch (Throwable ignored) {
        }
    }

    static JSONObject json(BluetoothCodecConfig c) throws Exception {
        return new JSONObject()
                .put("name", codecName(c))
                .put("type", c.getCodecType())
                .put("priority", c.getCodecPriority())
                .put("sampleRate", c.getSampleRate())
                .put("bits", c.getBitsPerSample())
                .put("channel", c.getChannelMode())
                .put("spec1", c.getCodecSpecific1());
    }

    static JSONObject error(Throwable t) {
        while (t instanceof InvocationTargetException && t.getCause() != null) t = t.getCause();
        try {
            return new JSONObject().put("ok", false).put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static synchronized void out(JSONObject o) {
        System.out.println(o.toString());
        System.out.flush();
    }

    // ------------------------------------------------------------------ Reflection

    static Object call(Object target, String name, Object... args) throws Exception {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name)) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != args.length) continue;
                boolean fits = true;
                for (int i = 0; i < p.length; i++) {
                    if (args[i] != null && !p[i].isPrimitive() && !p[i].isInstance(args[i])) {
                        fits = false;
                        break;
                    }
                }
                if (!fits) continue;
                m.setAccessible(true);
                try {
                    return m.invoke(target, args);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception) throw (Exception) cause;
                    throw e;
                }
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }
}
