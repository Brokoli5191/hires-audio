package io.github.hiresbt;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * Einstellungen. Erreichbar ueber App-Info (Zahnrad) und durch langes Druecken auf die Kachel.
 * Die Auswahl zeigt nur, was die verbundenen Kopfhoerer wirklich koennen.
 */
public class SettingsActivity extends Activity {

    private static final int REQ_SHIZUKU = 7;
    private static final long POLL_MS = 2000;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private LinearLayout sections;
    private TextView subtitleView;
    private TextView errorView;
    private LinearLayout shizukuCard;
    private TextView shizukuText;
    private Button shizukuButton;

    /** Angezeigtes Geraet. */
    private JSONObject status;
    private String addr;
    private boolean live;
    /** Gerade per A2DP verbundenes Geraet. */
    private JSONObject liveStatus;
    private String liveAddr;
    /** Alle per A2DP verbundenen Geraete und ob Samsung Dual Audio laeuft. */
    private org.json.JSONArray connected;
    private boolean dual;
    /** Aktives LE-Audio-Geraet, falls keines per A2DP laeuft. */
    private JSONObject leInfo;
    /** In der Geraeteliste gewaehlt (null = dem verbundenen Geraet folgen). */
    private String selected;
    private boolean loading;
    /** Letzter gelesener Status, damit nur bei echten Aenderungen neu gezeichnet wird. */
    private String lastSig;

    /** Solange die Seite sichtbar ist, alle 2 s nachsehen: Geraetewechsel erscheinen so sofort. */
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (Shell.permitted()) load();
            main.postDelayed(this, POLL_MS);
        }
    };

    private final Shizuku.OnBinderReceivedListener onBinder = () -> main.post(this::reload);
    private final Shizuku.OnRequestPermissionResultListener onPermission = (code, result) -> main.post(this::reload);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(buildUi());
        try {
            Shizuku.addBinderReceivedListenerSticky(onBinder);
            Shizuku.addRequestPermissionResultListener(onPermission);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
        main.removeCallbacks(poll);
        main.postDelayed(poll, POLL_MS);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Die Schnelleinstellungen pausieren die Seite nicht: nach dem Zuklappen neu einlesen.
        if (hasFocus) reload();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(onBinder);
            Shizuku.removeRequestPermissionResultListener(onPermission);
        } catch (Throwable ignored) {
        }
        exec.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ Daten

    private void reload() {
        if (isDestroyed()) return;
        if (!Shell.binder()) {
            showShizuku(L.t("Shizuku isn't running. Start Shizuku so Hi-Res Audio can change the codec.",
                            "Shizuku läuft gerade nicht. Starte Shizuku, damit Hi-Res Audio den Codec einstellen kann."),
                    L.t("Open Shizuku", "Shizuku öffnen"), v -> openShizuku());
        } else if (!Shell.permitted()) {
            showShizuku(L.t("Hi-Res Audio needs access to Shizuku once.",
                            "Hi-Res Audio braucht einmalig Zugriff auf Shizuku."),
                    L.t("Allow access", "Zugriff erlauben"), v -> requestShizuku());
        } else {
            shizukuCard.setVisibility(View.GONE);
        }

        resolveDisplay();
        render();
        if (Shell.permitted()) load();
    }

    private void resolveDisplay() {
        String a = selected != null ? selected : (liveAddr != null ? liveAddr : Store.lastAddr(this));
        addr = a;
        live = a != null && a.equals(liveAddr);
        status = live ? liveStatus : Store.cached(this, a);
        // Waehrend Dual Audio meldet das System nur SBC: Auswahl mit den echten Faehigkeiten zeigen.
        JSONObject cached = Store.cached(this, a);
        if (live && liveStatus != null && Codecs.poorer(liveStatus, cached)) {
            status = Codecs.copy(cached);
            Codecs.put(status, "current", liveStatus.optJSONObject("current"));
        }
    }

    /** Nach Dual Audio laesst Samsung manchmal auch am Handy nur SBC zu, obwohl das Geraet mehr kann. */
    private boolean stuckOnSbc() {
        if (liveStatus == null || dual) return false;
        org.json.JSONArray local = liveStatus.optJSONArray("local");
        return local != null && local.length() <= 1 && Codecs.poorer(liveStatus, Store.cached(this, liveAddr));
    }

    private boolean isConnected(String a) {
        if (connected == null || a == null) return false;
        for (int i = 0; i < connected.length(); i++) {
            JSONObject d = connected.optJSONObject(i);
            if (d != null && a.equals(d.optString("address"))) return true;
        }
        return false;
    }

    private void load() {
        if (loading) return;
        loading = true;
        exec.execute(() -> {
            JSONObject st = null;
            String err = null;
            try {
                st = Shell.engine(this, "status", 10000);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final JSONObject result = st;
            final String error = err;
            main.post(() -> {
                loading = false;
                onStatus(result, error);
            });
        });
    }

    private void onStatus(JSONObject st, String err) {
        if (isDestroyed()) return;
        if (st == null) {
            showError(L.t("Couldn't read the codec: ", "Codec konnte nicht gelesen werden: ") + err);
            return;
        }
        errorView.setVisibility(View.GONE);
        String sig = st.toString();
        if (sig.equals(lastSig)) return;
        lastSig = sig;
        JSONObject dev = st.optJSONObject("device");
        leInfo = st.optJSONObject("le");
        connected = st.optJSONArray("connected");
        dual = st.optBoolean("dual");
        Store.remember(this, st);
        if (dev == null) {
            liveAddr = null;
            liveStatus = null;
        } else {
            liveAddr = dev.optString("address");
            liveStatus = st;
        }
        resolveDisplay();
        render();
        CodecTile.refresh(this);
    }

    private JSONObject target() {
        JSONObject t = Store.target(this, addr);
        return t != null ? t : new JSONObject();
    }

    private void change(JSONObject want, String key, Object value) {
        JSONObject w = Codecs.copy(want);
        Codecs.put(w, key, value);
        save(w);
    }

    private void save(JSONObject want) {
        if (addr == null) return;
        Store.setWanted(this, addr, want);
        applyChange();
    }

    private void applyChange() {
        render();
        CodecTile.refresh(this);
        if (!Store.enabled(this) || !Shell.permitted()) return;
        exec.execute(() -> {
            try {
                Shell.startWatcher(this, Store.watcherConfig(this));
                SystemClock.sleep(2200);
            } catch (Exception e) {
                main.post(() -> showError(L.t("Couldn't apply: ", "Einstellen fehlgeschlagen: ") + e.getMessage()));
            }
            main.post(this::load);
        });
    }

    private void openShizuku() {
        Intent i = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (i != null) startActivity(i);
        else Toast.makeText(this, L.t("Shizuku isn't installed.", "Shizuku ist nicht installiert."), Toast.LENGTH_SHORT).show();
    }

    private void requestShizuku() {
        try {
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            showError(L.t("Shizuku request failed: ", "Shizuku-Anfrage fehlgeschlagen: ") + t.getMessage());
        }
    }

    // ------------------------------------------------------------------ Anzeige

    private void render() {
        updateSubtitle();
        sections.removeAllViews();
        renderDevices();
        if (status == null) return;

        final JSONObject want = target();
        List<JSONObject> sel = Codecs.selectable(status);
        if (sel.isEmpty()) return;

        LinearLayout card = section("Codec");
        for (final JSONObject c : sel) {
            addRow(card, Codecs.name(c), Codecs.codecDetail(c.optInt("type"), c.optString("name")),
                    want.optInt("type") == c.optInt("type"), v -> save(Codecs.bestFor(c)));
        }

        JSONObject cap = Codecs.capability(status, want.optInt("type"));
        if (cap == null) return;

        List<Integer> rates = Codecs.rates(cap.optInt("sampleRate"));
        if (!rates.isEmpty()) {
            card = section(L.t("Sample rate", "Abtastrate"));
            for (int i = rates.size() - 1; i >= 0; i--) {
                final int f = rates.get(i);
                addRow(card, Codecs.rateLabel(f), i == rates.size() - 1 ? L.t("Highest", "Höchste") : null,
                        want.optInt("sampleRate") == f, v -> change(want, "sampleRate", f));
            }
        }

        List<Integer> bits = Codecs.bits(cap.optInt("bits"));
        if (!bits.isEmpty()) {
            card = section(L.t("Bit depth", "Bittiefe"));
            for (int i = bits.size() - 1; i >= 0; i--) {
                final int f = bits.get(i);
                addRow(card, Codecs.bitsLabel(f), i == bits.size() - 1 ? L.t("Highest", "Höchste") : null,
                        want.optInt("bits") == f, v -> change(want, "bits", f));
            }
        }

        if (want.optInt("type") == Codecs.TYPE_LDAC) {
            card = section(L.t("Playback quality", "Wiedergabequalität"));
            for (final long q : Codecs.LDAC_QUALITIES) {
                addRow(card, Codecs.ldacLabel(q), Codecs.ldacDetail(q),
                        want.optLong("spec1") == q, v -> change(want, "spec1", q));
            }
        }

        List<Integer> chs = Codecs.channels(cap.optInt("channel"));
        if (chs.size() > 1) {
            card = section(L.t("Channel mode", "Kanalmodus"));
            for (int i = chs.size() - 1; i >= 0; i--) {
                final int f = chs.get(i);
                addRow(card, Codecs.channelLabel(f), null, want.optInt("channel") == f,
                        v -> change(want, "channel", f));
            }
        }

        if (Store.wanted(this, addr) != null) {
            TextView reset = text(L.t("Reset to best quality", "Auf beste Qualität zurücksetzen"), 15, getColor(R.color.accent));
            reset.setTypeface(Typeface.DEFAULT_BOLD);
            reset.setGravity(Gravity.CENTER);
            reset.setPadding(dp(24), dp(16), dp(24), dp(16));
            reset.setBackgroundResource(attrRes(android.R.attr.selectableItemBackground));
            reset.setOnClickListener(v -> {
                Store.clearWanted(this, addr);
                applyChange();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = dp(12);
            sections.addView(reset, lp);
        }
    }

    /** Alle bekannten Geraete; jedes hat seine eigene Einstellung. Antippen zeigt dessen Einstellungen. */
    private void renderDevices() {
        java.util.Map<String, JSONObject> known = Store.knownDevices(this);
        String leAddr = leInfo == null ? null : leInfo.optString("address");
        if (leInfo != null && !known.containsKey(leAddr)) {
            note(leInfo.optString("name", L.t("Headphones", "Kopfhörer")) + " · "
                    + L.t("LE Audio (LC3) · can't be changed here", "LE Audio (LC3) · hier nicht einstellbar"));
        }
        if (known.isEmpty()) {
            if (leInfo == null) note(L.t("Connect headphones to set them up", "Verbinde Kopfhörer, um sie einzustellen"));
            return;
        }
        LinearLayout card = section(L.t("Devices", "Geräte"));
        for (java.util.Map.Entry<String, JSONObject> e : known.entrySet()) {
            final String a = e.getKey();
            JSONObject dev = e.getValue().optJSONObject("device");
            String name = dev != null ? dev.optString("name", a) : a;
            String custom = Store.wanted(this, a) != null ? L.t(" · custom", " · eigene Auswahl") : "";
            String target = Codecs.tileSummary(Store.target(this, a));
            String detail;
            if (dual && isConnected(a)) {
                detail = L.t("Dual Audio · playing with SBC", "Dual Audio · spielt mit SBC");
            } else if (a.equals(liveAddr) && stuckOnSbc()) {
                detail = L.t("Only SBC available · turn Bluetooth off and on",
                        "Nur SBC frei · Bluetooth kurz aus und an");
            } else if (a.equals(liveAddr) && liveStatus != null) {
                detail = L.t("Playing · ", "Spielt · ") + Codecs.nowSummary(liveStatus.optJSONObject("current"));
            } else if (isConnected(a)) {
                detail = L.t("Connected · ", "Verbunden · ") + target + custom;
            } else if (a.equals(leAddr)) {
                detail = "LE Audio · " + target + custom;
            } else {
                detail = target + custom;
            }
            // Bei Dual Audio spielen alle verbundenen Geraete: alle markieren.
            boolean on = a.equals(addr) || (dual && isConnected(a));
            addRow(card, name, detail, on, v -> {
                selected = a.equals(liveAddr) ? null : a;
                resolveDisplay();
                render();
            });
        }
    }

    private void updateSubtitle() {
        subtitleView.setText(L.t("Bluetooth audio quality", "Bluetooth-Klangqualität") + " · "
                + (Store.enabled(this) ? L.t("On", "An") : L.t("Off", "Aus")));
    }

    private void note(String msg) {
        TextView t = text(msg, 14, attrColor(android.R.attr.textColorSecondary));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(24), dp(20), dp(24), dp(4));
        sections.addView(t);
    }

    private void showShizuku(String msg, String button, View.OnClickListener click) {
        shizukuText.setText(msg);
        shizukuButton.setText(button);
        shizukuButton.setOnClickListener(click);
        shizukuCard.setVisibility(View.VISIBLE);
    }

    private void showError(String msg) {
        errorView.setText(msg);
        errorView.setVisibility(View.VISIBLE);
    }

    private View buildUi() {
        int primary = attrColor(android.R.attr.textColorPrimary);
        int secondary = attrColor(android.R.attr.textColorSecondary);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(getColor(R.color.bg));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(14), dp(28));
        scroll.addView(col, new ScrollView.LayoutParams(MATCH, WRAP));

        // Kopfbereich im One-UI-Stil: grosser Titel im oberen Drittel
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER);
        header.setMinimumHeight((int) (getResources().getDisplayMetrics().heightPixels * 0.30f));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(68), dp(68));
        ilp.bottomMargin = dp(16);
        header.addView(icon, ilp);
        TextView title = text(getString(R.string.app_name), 34, primary);
        title.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        header.addView(title);
        subtitleView = text("", 15, secondary);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setPadding(0, dp(4), 0, 0);
        header.addView(subtitleView);
        col.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Hinweis, falls Shizuku fehlt
        shizukuCard = card();
        shizukuCard.setPadding(dp(24), dp(20), dp(24), dp(12));
        shizukuText = text("", 15, primary);
        shizukuCard.addView(shizukuText);
        shizukuButton = new Button(this, null, android.R.attr.borderlessButtonStyle);
        shizukuButton.setTextColor(getColor(R.color.accent));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(WRAP, WRAP);
        blp.gravity = Gravity.END;
        shizukuCard.addView(shizukuButton, blp);
        shizukuCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = dp(12);
        col.addView(shizukuCard, slp);

        errorView = text("", 13, getColor(R.color.error));
        errorView.setPadding(dp(24), dp(12), dp(24), 0);
        errorView.setVisibility(View.GONE);
        col.addView(errorView);

        sections = new LinearLayout(this);
        sections.setOrientation(LinearLayout.VERTICAL);
        col.addView(sections, new LinearLayout.LayoutParams(MATCH, WRAP));

        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        return scroll;
    }

    private LinearLayout section(String title) {
        TextView h = text(title, 14, getColor(R.color.accent));
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(dp(24), dp(24), dp(24), dp(8));
        sections.addView(h);
        LinearLayout c = card();
        sections.addView(c, new LinearLayout.LayoutParams(MATCH, WRAP));
        return c;
    }

    private void addRow(LinearLayout card, String title, String detail, boolean checked, View.OnClickListener click) {
        if (card.getChildCount() > 0) {
            View d = new View(this);
            d.setBackgroundColor(getColor(R.color.divider));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(0.7f)));
            lp.setMarginStart(dp(66));
            lp.setMarginEnd(dp(22));
            card.addView(d, lp);
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(62));
        row.setPadding(dp(18), dp(12), dp(22), dp(12));
        row.setBackgroundResource(attrRes(android.R.attr.selectableItemBackground));
        row.setOnClickListener(click);

        RadioButton rb = new RadioButton(this);
        rb.setChecked(checked);
        rb.setClickable(false);
        rb.setFocusable(false);
        rb.setButtonTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{getColor(R.color.accent), getColor(R.color.radio_off)}));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        rlp.setMarginEnd(dp(10));
        row.addView(rb, rlp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 16.5f, attrColor(android.R.attr.textColorPrimary));
        if (checked) t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        if (detail != null) {
            TextView s = text(detail, 13, attrColor(android.R.attr.textColorSecondary));
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1f));
        card.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(getColor(R.color.card));
        g.setCornerRadius(dp(26));
        l.setBackground(g);
        l.setClipToOutline(true);
        return l;
    }

    private TextView text(CharSequence s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int attrRes(int attr) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.resourceId;
    }

    private int attrColor(int attr) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        if (tv.resourceId != 0) return getColorStateList(tv.resourceId).getDefaultColor();
        return tv.data;
    }
}
