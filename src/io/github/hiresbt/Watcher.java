package io.github.hiresbt;

import android.bluetooth.BluetoothDevice;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

/**
 * Hintergrunddienst als Shell-Nutzer: setzt die gewuenschte Einstellung, sobald ein
 * Geraet verbunden ist, und wieder nach jedem Neuverbinden (Samsung setzt LDAC dann
 * auf adaptiv zurueck). Laeuft, bis die Kachel ausgeschaltet wird oder das Handy neu startet.
 */
final class Watcher {

    /**
     * Liest live mit, welchen LDAC-Modus der Sender wirklich nutzt ("setting quality mode to HIGH"),
     * und schreibt ihn fuer Status und Anzeige in eine Datei.
     */
    private static void startEncoderReader() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    String since = new java.text.SimpleDateFormat("MM-dd HH:mm:ss.000", java.util.Locale.US)
                            .format(new java.util.Date());
                    Process p = new ProcessBuilder("logcat", "-v", "brief", "-T", since, "-s", "bluetooth-a2dp:I")
                            .redirectErrorStream(true).start();
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(p.getInputStream()));
                    String line;
                    while ((line = r.readLine()) != null) {
                        int i = line.indexOf("setting quality mode to ");
                        if (i < 0) continue;
                        String mode = line.substring(i + 24).trim();
                        if (mode.startsWith("default ")) mode = mode.substring(8).trim();
                        BluetoothDevice dev = Engine.activeDevice();
                        JSONObject o = new JSONObject().put("mode", mode)
                                .put("addr", dev == null ? "" : dev.getAddress())
                                .put("at", System.currentTimeMillis());
                        Engine.writeJsonFile(Engine.ENCODER_FILE, o);
                    }
                } catch (Throwable e) {
                    Log.w(TAG, "Sender-Protokoll nicht lesbar: " + e);
                }
                SystemClock.sleep(2000);
            }
        }, "encoder");
        t.setDaemon(true);
        t.start();
    }

    private static final String TAG = "HiResBT";
    private static final long POLL_MS = 3000;
    private static final long SETTLE_MS = 2500;
    private static final int MAX_TRIES = 3;

    private Watcher() {
    }

    static void run(JSONObject cfg) throws InterruptedException {
        JSONObject devices = cfg.optJSONObject("devices");
        if (devices == null) devices = new JSONObject();
        Log.i(TAG, "Watcher gestartet, Geraete mit eigener Einstellung: " + devices.length());
        new java.io.File(Engine.ENCODER_FILE).delete();
        startEncoderReader();

        String lastAddr = null;
        long seenAt = 0;
        int tries = 0;
        boolean first = true;
        int errors = 0;

        while (true) {
            try {
                BluetoothDevice dev = Engine.activeDevice();
                if (dev == null) {
                    lastAddr = null;
                    first = false;
                    Thread.sleep(POLL_MS);
                    continue;
                }
                String addr = dev.getAddress();
                if (!addr.equals(lastAddr)) {
                    lastAddr = addr;
                    seenAt = SystemClock.uptimeMillis();
                    tries = 0;
                }
                // Nach dem Verbinden kurz warten, bis Samsung seine gespeicherte Auswahl gesetzt hat.
                if (!first && SystemClock.uptimeMillis() - seenAt < SETTLE_MS) {
                    Thread.sleep(500);
                    continue;
                }
                first = false;

                JSONObject status = Engine.status();
                JSONObject want = devices.optJSONObject(addr);
                // Eigene Auswahl nur, wenn das Geraet diesen Codec gerade anbietet, sonst das Beste.
                if (want == null || Codecs.capability(status, want.optInt("type")) == null) {
                    want = Codecs.best(status);
                }
                JSONObject cur = status.optJSONObject("current");

                boolean ok = want == null || Codecs.matches(cur, want);
                // Bei LDAC zaehlt nur der echte Sender-Modus; Samsungs Anzeige ist dort unzuverlaessig.
                if (ok && want.optInt("type") == Codecs.TYPE_LDAC && !cur.optBoolean("verified")) ok = false;
                if (ok) {
                    tries = 0;
                } else if (tries < MAX_TRIES) {
                    tries++;
                    Log.i(TAG, "Setze " + Codecs.summary(want) + " (war " + Codecs.summary(cur) + ")");
                    Engine.applyForced(dev, want.optInt("type"), Engine.PRIO_HIGHEST,
                            want.optInt("sampleRate"), want.optInt("bits"), want.optInt("channel"),
                            want.optLong("spec1"));
                    Thread.sleep(1500);
                    continue;
                }
                errors = 0;
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                throw e;
            } catch (Throwable t) {
                errors++;
                Log.w(TAG, "Fehler im Watcher: " + t);
                Thread.sleep(Math.min(30000, 3000L * errors));
                try {
                    Engine.reconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
