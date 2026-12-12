package io.github.hiresbt;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/** Fuehrt Befehle ueber Shizuku als Shell-Nutzer aus und startet die Engine. */
final class Shell {

    static final String WATCH_NAME = "hiresbt.watch";
    private static final String ENGINE = "io.github.hiresbt.Engine";

    static final class Result {
        int code;
        String out;
        String err;
    }

    private Shell() {
    }

    static boolean binder() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean waitForBinder(long ms) {
        long end = SystemClock.uptimeMillis() + ms;
        while (!binder() && SystemClock.uptimeMillis() < end) SystemClock.sleep(50);
        return binder();
    }

    static boolean permitted() {
        try {
            return binder() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static Result run(String cmd, long timeoutMs) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        final ShizukuRemoteProcess p = (ShizukuRemoteProcess) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t1 = pump(p.getInputStream(), out);
        Thread t2 = pump(p.getErrorStream(), err);
        // Process.waitFor(long, TimeUnit) geht hier nicht: exitValue() wirft bei Shizuku eine andere Ausnahme.
        if (!p.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS)) {
            p.destroy();
            throw new TimeoutException(L.t("Timed out", "Zeitüberschreitung"));
        }
        t1.join(1000);
        t2.join(1000);
        Result r = new Result();
        r.code = p.exitValue();
        r.out = out.toString("UTF-8");
        r.err = err.toString("UTF-8");
        return r;
    }

    private static Thread pump(final InputStream in, final ByteArrayOutputStream to) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[4096];
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    synchronized (to) {
                        to.write(buf, 0, n);
                    }
                }
            } catch (IOException ignored) {
            }
        });
        t.start();
        return t;
    }

    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String classpath(Context c) {
        return "CLASSPATH=" + q(c.getApplicationInfo().sourceDir);
    }

    /** Engine-Befehl ausfuehren und die JSON-Antwort zurueckgeben. */
    static JSONObject engine(Context c, String args, long timeoutMs) throws Exception {
        Result r = run(classpath(c) + " app_process /system/bin " + ENGINE + " " + args, timeoutMs);
        String[] lines = r.out.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (l.startsWith("{")) {
                JSONObject o = new JSONObject(l);
                if (!o.optBoolean("ok")) throw new IOException(o.optString("error", "Unbekannter Fehler"));
                return o;
            }
        }
        String msg = r.err.trim();
        throw new IOException(msg.isEmpty() ? L.t("No response (code ", "Keine Antwort (Code ") + r.code + ")" : msg);
    }

    static void startWatcher(Context c, JSONObject cfg) throws Exception {
        stopWatcher();
        String b64 = Base64.encodeToString(cfg.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        run(classpath(c) + " setsid app_process /system/bin --nice-name=" + WATCH_NAME + " " + ENGINE
                + " watch " + b64 + " </dev/null >/dev/null 2>&1 &", 5000);
        // Warten, bis der Prozess sichtbar ist, damit niemand ihn gleich ein zweites Mal startet.
        long end = SystemClock.uptimeMillis() + 3000;
        while (!watcherAlive() && SystemClock.uptimeMillis() < end) SystemClock.sleep(150);
    }

    static void stopWatcher() throws Exception {
        run("for p in $(pidof " + WATCH_NAME + "); do kill $p; done; rm -f " + Engine.ENCODER_FILE + "; true", 5000);
    }

    static boolean watcherAlive() {
        try {
            return run("pidof " + WATCH_NAME, 4000).code == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
