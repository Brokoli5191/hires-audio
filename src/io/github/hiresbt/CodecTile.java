package io.github.hiresbt;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Schnellkachel: an = gewaehlte Einstellung halten, aus = Automatik. */
public class CodecTile extends TileService {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean busy;

    static void refresh(Context c) {
        try {
            TileService.requestListeningState(c, new ComponentName(c, CodecTile.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onStartListening() {
        render();
        EXEC.execute(() -> {
            if (Shell.waitForBinder(1500) && Shell.permitted()) {
                // Verbundenes Geraet merken, damit Kachel und Geraeteliste es kennen.
                try {
                    Store.remember(this, Shell.engine(this, "status", 6000));
                } catch (Exception e) {
                    Log.w("HiResBT", "Status nicht lesbar", e);
                }
                // Nach einem Neustart den Hintergrunddienst wieder starten.
                if (Store.enabled(this) && !Shell.watcherAlive()) {
                    try {
                        Shell.startWatcher(this, Store.watcherConfig(this));
                    } catch (Exception e) {
                        Log.w("HiResBT", "Watcher-Start fehlgeschlagen", e);
                    }
                }
            }
            main.post(this::render);
        });
    }

    @Override
    public void onClick() {
        if (busy) return;
        busy = true;
        final boolean on = !Store.enabled(this);
        EXEC.execute(() -> {
            // Direkt nach dem Start der Kachel kann der Shizuku-Binder noch unterwegs sein.
            if (!Shell.waitForBinder(1500) || !Shell.permitted()) {
                busy = false;
                main.post(this::openSettings);
                return;
            }
            Store.setEnabled(this, on);
            main.post(this::render);
            try {
                if (on) {
                    Shell.startWatcher(this, Store.watcherConfig(this));
                } else {
                    Shell.stopWatcher();
                    Shell.engine(this, "auto", 10000);
                }
            } catch (Exception e) {
                Log.w("HiResBT", "Umschalten fehlgeschlagen", e);
            }
            busy = false;
            main.post(this::render);
        });
    }

    private void render() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = Store.enabled(this);
        t.setLabel(getString(R.string.tile_label));
        if (!Shell.binder() || !Shell.permitted()) {
            t.setState(Tile.STATE_INACTIVE);
            t.setSubtitle(Shell.binder() ? L.t("Allow access", "Zugriff erlauben") : L.t("Start Shizuku", "Shizuku starten"));
        } else {
            t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.setSubtitle(!on ? L.t("Automatic", "Automatisch")
                    : Store.dual(this) ? "Dual Audio · SBC" : Codecs.tileSummary(Store.currentTarget(this)));
        }
        t.updateTile();
    }

    @SuppressWarnings("deprecation")
    private void openSettings() {
        Intent i = new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } else {
            startActivityAndCollapse(i);
        }
    }
}
