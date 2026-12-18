package fr.guilhem.testwifi;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.DhcpInfo;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Test Wi-Fi Pro by C. Guilhem
 * Teste la qualité du Wi-Fi de la maison : signal en direct, mesure pièce par pièce,
 * point d'accès utilisé (box ou répéteur), latence et débit.
 */
public class MainActivity extends Activity {

    static final String REPO = "Estawa/test-wifi-pro";
    static final String APK_URL = "https://github.com/" + REPO + "/releases/latest/download/test-wifi-pro.apk";
    static final String PDF_URL = "https://github.com/" + REPO + "/releases/latest/download/notice-test-wifi-pro.pdf";
    static final String DOWN_URL = "https://speed.cloudflare.com/__down?bytes=50000000";
    static final String UP_URL = "https://speed.cloudflare.com/__up";
    static final String NET_HOST = "1.1.1.1";

    static final String[] DEFAULT_ROOMS = {
            "Entrée / salle à manger", "Cuisine", "Salon", "Chambre de Lohan",
            "Palier", "Chambre des parents", "Chambre de Maëly", "Chambre d'Elea",
            "Véranda", "Terrasse / jardin", "Cour"
    };

    static final String[] AP_PRESETS = {
            "Box 2,4 GHz", "Box 5 GHz", "Box 6 GHz",
            "Répéteur 2,4 GHz", "Répéteur 5 GHz", "Répéteur 6 GHz"
    };

    static final String[] LEVELS = {"Excellent", "Bon", "Correct", "Faible", "Très faible"};
    static final String[] LEVEL_COLORS = {"#2E7D32", "#558B2F", "#F9A825", "#EF6C00", "#C62828"};

    WifiManager wm;
    SharedPreferences prefs;
    final Handler handler = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newCachedThreadPool();
    String versionName = "1.0";
    int versionCode = 1;

    LinearLayout content;
    Button[] tabs;
    int currentTab = 0;
    boolean resumed = false;

    // Onglet Direct
    final ArrayList<Integer> history = new ArrayList<>();
    TextView liveBig, liveQuality, liveAp, liveDetails, liveBanner;
    SignalGraph graph;
    Button beepButton;
    boolean beepOn = false;
    ToneGenerator tone;
    boolean beepScheduled = false;
    int lastRssi = -127;

    // Mesures en cours
    volatile boolean busy = false;
    volatile boolean cancel = false;
    TextView pStep, pDetail;
    ProgressBar pBar;

    // Points d'accès
    BroadcastReceiver scanReceiver;
    LinearLayout apList;
    TextView apStatus;

    // ======================================================================
    // Cycle de vie
    // ======================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("testwifi", MODE_PRIVATE);
        wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            versionName = pi.versionName;
            versionCode = pi.versionCode;
        } catch (Exception ignored) {
        }
        if (!prefs.contains("rooms")) {
            JSONArray rooms = new JSONArray();
            for (String r : DEFAULT_ROOMS) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("name", r);
                    o.put("results", new JSONArray());
                    rooms.put(o);
                } catch (Exception ignored) {
                }
            }
            prefs.edit().putString("rooms", rooms.toString()).apply();
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#121212"));

        TextView title = new TextView(this);
        title.setText("Test Wi-Fi Pro");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(16), dp(16), dp(16), 0);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("by C. Guilhem — v" + versionName);
        sub.setTextColor(Color.parseColor("#9E9E9E"));
        sub.setTextSize(13);
        sub.setPadding(dp(16), 0, dp(16), dp(8));
        root.addView(sub);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(6), dp(4), dp(6), dp(4));
        String[] names = {"Direct", "Pièces", "Box / Rép.", "Débit", "Notice"};
        tabs = new Button[names.length];
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            tabs[i] = tabButton(names[i]);
            tabs[i].setOnClickListener(v -> showTab(idx));
            tabRow.addView(tabs[i]);
        }
        root.addView(tabRow);

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(8), dp(12), dp(24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        scanReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (currentTab == 2 && !busy) fillApList(true);
            }
        };
        registerReceiver(scanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));

        askPermissions();
        showTab(0);
        checkUpdate(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.removeCallbacks(liveTick);
        handler.post(liveTick);
        if (currentTab == 0 && !busy) showTab(0);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancel = true;
        try {
            unregisterReceiver(scanReceiver);
        } catch (Exception ignored) {
        }
        if (tone != null) tone.release();
        worker.shutdownNow();
    }

    void askPermissions() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.NEARBY_WIFI_DEVICES");
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (!busy) showTab(currentTab);
    }

    boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    boolean locationEnabled() {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return true;
            if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            return true;
        }
    }

    // ======================================================================
    // Lecture du Wi-Fi
    // ======================================================================

    static class Snap {
        boolean connected;
        String ssid, bssid;
        int rssi = -127, freq, link, tx = -1, rx = -1, std = -1;
    }

    Snap snap() {
        Snap s = new Snap();
        try {
            if (wm == null || !wm.isWifiEnabled()) return s;
            WifiInfo info = wm.getConnectionInfo();
            if (info == null) return s;
            s.connected = info.getSupplicantState() == SupplicantState.COMPLETED && info.getRssi() > -127;
            s.rssi = info.getRssi();
            s.freq = info.getFrequency();
            s.link = info.getLinkSpeed();
            String ssid = info.getSSID();
            if (ssid != null && !ssid.contains("unknown ssid")) s.ssid = ssid.replace("\"", "");
            String b = info.getBSSID();
            if (b != null && !b.equals("02:00:00:00:00:00")) s.bssid = b.toLowerCase(Locale.ROOT);
            if (Build.VERSION.SDK_INT >= 29) {
                s.tx = info.getTxLinkSpeedMbps();
                s.rx = info.getRxLinkSpeedMbps();
            }
            if (Build.VERSION.SDK_INT >= 30) s.std = info.getWifiStandard();
        } catch (Exception ignored) {
        }
        return s;
    }

    String gatewayIp() {
        try {
            DhcpInfo d = wm.getDhcpInfo();
            int g = d.gateway;
            if (g != 0) {
                return (g & 0xff) + "." + ((g >> 8) & 0xff) + "." + ((g >> 16) & 0xff) + "." + ((g >> 24) & 0xff);
            }
        } catch (Exception ignored) {
        }
        return "192.168.1.254"; // adresse habituelle d'une Freebox
    }

    static String band(int freq) {
        if (freq <= 0) return "?";
        if (freq < 3000) return "2,4 GHz";
        if (freq < 5925) return "5 GHz";
        return "6 GHz";
    }

    static int channel(int f) {
        if (f == 2484) return 14;
        if (f >= 2412 && f < 2484) return (f - 2407) / 5;
        if (f >= 5925) return (f - 5950) / 5;
        if (f >= 5000) return (f - 5000) / 5;
        return 0;
    }

    static String standard(int std) {
        switch (std) {
            case 1: return "ancienne norme (a/b/g)";
            case 4: return "Wi-Fi 4 (802.11n)";
            case 5: return "Wi-Fi 5 (802.11ac)";
            case 6: return "Wi-Fi 6 (802.11ax)";
            case 8: return "Wi-Fi 7 (802.11be)";
            default: return "non indiquée";
        }
    }

    static int level(int rssi) {
        if (rssi >= -55) return 0;
        if (rssi >= -67) return 1;
        if (rssi >= -72) return 2;
        if (rssi >= -80) return 3;
        return 4;
    }

    /** Niveau d'une pièce : signal moyen, dégradé si des paquets se perdent vers la box. */
    static int roomLevel(double rssi, double loss) {
        int l = level((int) Math.round(rssi));
        if (loss > 10) l += 2;
        else if (loss > 2) l += 1;
        return Math.min(l, 4);
    }

    static boolean echoOk(int lvl, double loss) {
        return lvl <= 2 && loss <= 2;
    }

    JSONObject apNames() {
        try {
            return new JSONObject(prefs.getString("apnames", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    String apName(String bssid) {
        if (bssid == null) return "inconnu (autorise la localisation)";
        String n = apNames().optString(bssid, "");
        if (!n.isEmpty()) return n;
        return "Point d'accès …" + bssid.substring(Math.max(0, bssid.length() - 5));
    }

    void setApName(String bssid, String name) {
        try {
            JSONObject o = apNames();
            if (name == null || name.trim().isEmpty()) o.remove(bssid);
            else o.put(bssid, name.trim());
            prefs.edit().putString("apnames", o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    void renameApDialog(final String bssid, final Runnable after) {
        if (bssid == null) {
            toast("Adresse du point d'accès inconnue : autorise la localisation");
            return;
        }
        final String[] items = new String[AP_PRESETS.length + 2];
        System.arraycopy(AP_PRESETS, 0, items, 0, AP_PRESETS.length);
        items[AP_PRESETS.length] = "Autre nom…";
        items[AP_PRESETS.length + 1] = "Effacer le nom";
        new AlertDialog.Builder(this)
                .setTitle("Nommer " + bssid)
                .setItems(items, (d, which) -> {
                    if (which < AP_PRESETS.length) {
                        setApName(bssid, AP_PRESETS[which]);
                        after.run();
                    } else if (which == AP_PRESETS.length) {
                        final EditText e = new EditText(this);
                        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                        e.setText(apNames().optString(bssid, ""));
                        new AlertDialog.Builder(this).setTitle("Nom du point d'accès").setView(e)
                                .setPositiveButton("Enregistrer", (d2, w2) -> {
                                    setApName(bssid, e.getText().toString());
                                    after.run();
                                })
                                .setNegativeButton("Annuler", null).show();
                    } else {
                        setApName(bssid, null);
                        after.run();
                    }
                }).show();
    }

    List<ScanResult> sameNetwork(String ssid) {
        List<ScanResult> out = new ArrayList<>();
        try {
            List<ScanResult> all = wm.getScanResults();
            if (all != null) {
                for (ScanResult r : all) {
                    if (ssid == null || ssid.equals(r.SSID)) out.add(r);
                }
            }
        } catch (Exception ignored) {
        }
        Collections.sort(out, (a, b) -> b.level - a.level);
        return out;
    }

    // ======================================================================
    // Onglets
    // ======================================================================

    void showTab(int i) {
        if (busy) return;
        currentTab = i;
        for (int k = 0; k < tabs.length; k++) {
            boolean on = k == i;
            tabs[k].setBackground(round(Color.parseColor(on ? "#FFB300" : "#2A2A2A")));
            tabs[k].setTextColor(on ? Color.BLACK : Color.WHITE);
        }
        content.removeAllViews();
        liveBig = null;
        apList = null;
        switch (i) {
            case 0: showDirect(); break;
            case 1: showRooms(); break;
            case 2: showAps(); break;
            case 3: showSpeed(); break;
            default: showNotice();
        }
    }

    void setTabsEnabled(boolean on) {
        for (Button b : tabs) {
            b.setEnabled(on);
            b.setAlpha(on ? 1f : 0.4f);
        }
    }

    // ----------------------------------------------------------- Direct

    void showDirect() {
        liveBanner = info("");
        liveBanner.setVisibility(View.GONE);
        liveBanner.setOnClickListener(v -> {
            if (!hasLocationPermission()) askPermissions();
            else startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        });
        content.addView(liveBanner);

        liveBig = new TextView(this);
        liveBig.setTextColor(Color.WHITE);
        liveBig.setTextSize(52);
        liveBig.setTypeface(Typeface.DEFAULT_BOLD);
        liveBig.setGravity(Gravity.CENTER);
        content.addView(liveBig);

        liveQuality = new TextView(this);
        liveQuality.setTextSize(20);
        liveQuality.setTypeface(Typeface.DEFAULT_BOLD);
        liveQuality.setGravity(Gravity.CENTER);
        liveQuality.setPadding(0, 0, 0, dp(8));
        content.addView(liveQuality);

        liveAp = info("");
        liveAp.setGravity(Gravity.CENTER);
        liveAp.setOnClickListener(v -> renameApDialog(snap().bssid, () -> showTab(0)));
        content.addView(liveAp);

        graph = new SignalGraph(this);
        content.addView(graph, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));

        TextView legend = new TextView(this);
        legend.setText("2 dernières minutes — lignes : −67 dBm (bon) et −75 dBm (faible)");
        legend.setTextColor(Color.parseColor("#9E9E9E"));
        legend.setTextSize(12);
        legend.setPadding(0, dp(4), 0, dp(10));
        content.addView(legend);

        liveDetails = info("");
        content.addView(liveDetails);

        beepButton = bigButton("", "#37474F");
        beepButton.setOnClickListener(v -> {
            beepOn = !beepOn;
            updateBeepButton();
        });
        updateBeepButton();
        content.addView(beepButton);
        exportButtons();

        content.addView(label("Comment lire le signal"));
        content.addView(info(
                "−30 à −55 dBm : excellent\n"
                        + "−55 à −67 dBm : bon (vidéo, appels, tout fonctionne)\n"
                        + "−67 à −72 dBm : correct (une enceinte Echo fonctionne encore bien)\n"
                        + "−72 à −80 dBm : faible (coupures possibles)\n"
                        + "en dessous de −80 dBm : très faible\n\n"
                        + "Plus le chiffre est proche de 0, meilleur est le signal. "
                        + "Active le bip et promène-toi : plus les bips sont rapprochés, plus le signal est fort."));
        refreshLive();
    }

    void updateBeepButton() {
        if (beepButton == null) return;
        beepButton.setText(beepOn ? "🔊 Bip selon le signal : activé" : "🔈 Bip selon le signal : désactivé");
        beepButton.setBackground(round(Color.parseColor(beepOn ? "#1565C0" : "#37474F")));
    }

    final Runnable liveTick = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            Snap s = snap();
            lastRssi = s.connected ? s.rssi : -127;
            if (s.connected) {
                history.add(s.rssi);
                while (history.size() > 120) history.remove(0);
            }
            if (currentTab == 0 && liveBig != null && !busy) refreshLive(s);
            handler.postDelayed(this, 1000);
        }
    };

    final Runnable beepTick = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(this);
            if (!beepOn || !resumed || currentTab != 0) {
                beepScheduled = false;
                return;
            }
            try {
                if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
                if (lastRssi > -127) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 80);
            } catch (Exception ignored) {
            }
            handler.postDelayed(this, beepInterval(lastRssi));
        }
    };

    static int beepInterval(int rssi) {
        if (rssi <= -127) return 1500;
        int r = Math.max(-90, Math.min(-40, rssi));
        // −40 dBm → 150 ms, −90 dBm → 1500 ms
        return 150 + (int) ((-40 - r) * 27);
    }

    void refreshLive() {
        refreshLive(snap());
    }

    void refreshLive(Snap s) {
        if (liveBig == null) return;
        if (!hasLocationPermission()) {
            liveBanner.setText("⚠ Autorisation de localisation refusée : Android cache alors le nom du réseau "
                    + "et le point d'accès. Touche ici pour l'autoriser.");
            liveBanner.setBackground(round(Color.parseColor("#B71C1C")));
            liveBanner.setVisibility(View.VISIBLE);
        } else if (!locationEnabled()) {
            liveBanner.setText("⚠ La localisation du téléphone est coupée : Android cache alors le point d'accès "
                    + "(box ou répéteur). Touche ici pour l'activer.");
            liveBanner.setBackground(round(Color.parseColor("#B71C1C")));
            liveBanner.setVisibility(View.VISIBLE);
        } else {
            liveBanner.setVisibility(View.GONE);
        }

        if (!s.connected) {
            liveBig.setText("—");
            liveQuality.setText("Pas connecté au Wi-Fi");
            liveQuality.setTextColor(Color.parseColor("#9E9E9E"));
            liveAp.setText("Active le Wi-Fi et connecte-toi au réseau de la maison.");
            liveDetails.setText("");
        } else {
            int lv = level(s.rssi);
            liveBig.setText(s.rssi + " dBm");
            liveQuality.setText(LEVELS[lv]);
            liveQuality.setTextColor(Color.parseColor(LEVEL_COLORS[lv]));
            liveAp.setText("Connecté à : " + apName(s.bssid) + "\n(touche pour nommer ce point d'accès)");
            StringBuilder b = new StringBuilder();
            b.append("Réseau : ").append(s.ssid == null ? "nom caché (localisation)" : s.ssid).append('\n');
            b.append("Bande : ").append(band(s.freq)).append(" — canal ").append(channel(s.freq)).append('\n');
            b.append("Vitesse de liaison : ").append(s.link).append(" Mbit/s");
            if (s.tx > 0 || s.rx > 0) b.append(" (envoi ").append(s.tx).append(", réception ").append(s.rx).append(")");
            b.append('\n');
            if (s.std >= 0) b.append("Norme : ").append(standard(s.std)).append('\n');
            if (s.bssid != null) b.append("Adresse du point d'accès : ").append(s.bssid).append('\n');
            b.append("Adresse de la box : ").append(gatewayIp());
            liveDetails.setText(b.toString());
        }
        graph.invalidate();
        if (beepOn && !beepScheduled) {
            beepScheduled = true;
            handler.post(beepTick);
        }
    }

    /** Petit graphique du signal des 2 dernières minutes. */
    class SignalGraph extends View {
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

        SignalGraph(Context c) {
            super(c);
            line.setColor(Color.parseColor("#FFB300"));
            line.setStrokeWidth(dp(3));
            line.setStyle(Paint.Style.STROKE);
            grid.setColor(Color.parseColor("#616161"));
            grid.setStrokeWidth(dp(1));
            grid.setStyle(Paint.Style.STROKE);
            grid.setPathEffect(new DashPathEffect(new float[]{dp(6), dp(6)}, 0));
            text.setColor(Color.parseColor("#9E9E9E"));
            text.setTextSize(dp(11));
            setBackground(round(Color.parseColor("#1E1E1E")));
        }

        float y(int rssi, float h) {
            int r = Math.max(-95, Math.min(-30, rssi));
            return dp(8) + (h - dp(16)) * (-30 - r) / 65f;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            for (int t : new int[]{-67, -75}) {
                float yy = y(t, h);
                c.drawLine(0, yy, w, yy, grid);
                c.drawText(t + " dBm", dp(6), yy - dp(3), text);
            }
            int n = history.size();
            if (n < 2) return;
            Path p = new Path();
            float step = w / 119f;
            float x0 = w - (n - 1) * step;
            for (int i = 0; i < n; i++) {
                float x = x0 + i * step, yy = y(history.get(i), h);
                if (i == 0) p.moveTo(x, yy);
                else p.lineTo(x, yy);
            }
            c.drawPath(p, line);
        }
    }

    // ----------------------------------------------------------- Pièces

    JSONArray rooms() {
        try {
            return new JSONArray(prefs.getString("rooms", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    void saveRooms(JSONArray a) {
        prefs.edit().putString("rooms", a.toString()).apply();
    }

    static JSONObject lastResult(JSONObject room) {
        JSONArray r = room.optJSONArray("results");
        if (r == null || r.length() == 0) return null;
        return r.optJSONObject(r.length() - 1);
    }

    void showRooms() {
        final JSONArray rooms = rooms();
        content.addView(label("Bilan de la maison"));
        content.addView(info(summary(rooms)));
        exportButtons();

        final CheckBox full = new CheckBox(this);
        full.setText("Inclure le débit internet (≈ 1 min par pièce au lieu de 30 s)");
        full.setTextColor(Color.WHITE);
        full.setChecked(prefs.getBoolean("fullTest", false));
        full.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean("fullTest", c).apply());
        content.addView(full);

        content.addView(label("Pièces"));
        TextView hint = new TextView(this);
        hint.setText("Va dans la pièce, pose-toi là où l'appareil sera (enceinte Echo, télé…) et touche « Mesurer ici ». "
                + "Appui long sur une pièce : renommer, déplacer, supprimer.");
        hint.setTextColor(Color.parseColor("#BDBDBD"));
        hint.setTextSize(13);
        hint.setPadding(0, 0, 0, dp(6));
        content.addView(hint);

        for (int i = 0; i < rooms.length(); i++) {
            final int idx = i;
            JSONObject room = rooms.optJSONObject(i);
            if (room == null) continue;
            LinearLayout card = card();
            TextView name = new TextView(this);
            name.setText(room.optString("name"));
            name.setTextColor(Color.WHITE);
            name.setTextSize(17);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(name);

            JSONObject last = lastResult(room);
            TextView res = new TextView(this);
            res.setTextSize(14);
            res.setPadding(0, dp(4), 0, 0);
            if (last == null) {
                res.setText("Pas encore mesurée");
                res.setTextColor(Color.parseColor("#9E9E9E"));
            } else {
                int lv = last.optInt("level", 4);
                res.setText(LEVELS[lv] + " — " + shortLine(last));
                res.setTextColor(Color.parseColor(LEVEL_COLORS[lv]));
            }
            card.addView(res);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button go = smallButton("📶 Mesurer ici");
            go.setBackground(round(Color.parseColor("#1565C0")));
            go.setLayoutParams(weight());
            go.setOnClickListener(v -> runTest(idx, full.isChecked()));
            row.addView(go);
            Button det = smallButton("Détails");
            det.setLayoutParams(weight());
            det.setEnabled(last != null);
            det.setAlpha(last != null ? 1f : 0.4f);
            det.setOnClickListener(v -> showRoomDetails(idx));
            row.addView(det);
            card.addView(row);
            card.setOnLongClickListener(v -> {
                roomMenu(idx);
                return true;
            });
            content.addView(card);
        }

        Button add = bigButton("＋ Ajouter une pièce", "#37474F");
        add.setOnClickListener(v -> editRoomName(-1));
        content.addView(add);

    }

    String shortLine(JSONObject r) {
        StringBuilder b = new StringBuilder();
        b.append(Math.round(r.optDouble("rssi"))).append(" dBm · ").append(r.optString("apn"));
        double pb = r.optDouble("pingBox", -1);
        if (pb >= 0) b.append(" · box ").append(fmt1(pb)).append(" ms");
        double loss = r.optDouble("lossBox", 0);
        if (loss > 0) b.append(" (").append(fmt0(loss)).append(" % perdus)");
        double down = r.optDouble("down", -1);
        if (down >= 0) b.append(" · ↓ ").append(fmt0(down)).append(" Mbit/s");
        b.append(echoOk(r.optInt("level", 4), loss) ? " · Echo ✓" : " · Echo ✗");
        b.append("\n").append(date(r.optLong("t")));
        return b.toString();
    }

    String summary(JSONArray rooms) {
        int measured = 0, weak = 0;
        List<String> weakNames = new ArrayList<>();
        List<String> echoBad = new ArrayList<>();
        List<String> stuck = new ArrayList<>();
        java.util.Map<String, Integer> apCount = new java.util.LinkedHashMap<>();
        String worst = null;
        double worstRssi = 0;
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject room = rooms.optJSONObject(i);
            JSONObject r = room == null ? null : lastResult(room);
            if (r == null) continue;
            measured++;
            String n = room.optString("name");
            int lv = r.optInt("level", 4);
            if (lv >= 3) {
                weak++;
                weakNames.add(n);
            }
            if (!echoOk(lv, r.optDouble("lossBox", 0))) echoBad.add(n);
            String ap = r.optString("apn");
            Integer c = apCount.get(ap);
            apCount.put(ap, c == null ? 1 : c + 1);
            double rssi = r.optDouble("rssi");
            if (worst == null || rssi < worstRssi) {
                worst = n;
                worstRssi = rssi;
            }
            String best = r.optString("best", "");
            int bestRssi = r.optInt("bestRssi", -127);
            if (!best.isEmpty() && !best.equals(r.optString("ap")) && bestRssi >= rssi + 8) {
                stuck.add(n + " (" + apName(best) + " capté à " + bestRssi + " dBm)");
            }
        }
        if (measured == 0) {
            return "Aucune pièce mesurée pour l'instant.\nCommence par la pièce la plus proche de la box, "
                    + "puis fais le tour de la maison, sans oublier l'étage.";
        }
        StringBuilder b = new StringBuilder();
        b.append(measured).append(" pièce(s) mesurée(s) sur ").append(rooms.length()).append(".\n");
        if (weak == 0) b.append("✓ Aucune pièce faible.\n");
        else b.append("⚠ Pièces faibles : ").append(join(weakNames)).append(".\n");
        b.append("Pièce la plus faible : ").append(worst).append(" (").append(Math.round(worstRssi)).append(" dBm).\n");
        if (echoBad.isEmpty()) b.append("✓ Signal suffisant pour une enceinte Echo partout où tu as mesuré.\n");
        else b.append("⚠ Echo risque de décrocher : ").append(join(echoBad)).append(".\n");
        b.append("\nPoints d'accès utilisés :\n");
        for (java.util.Map.Entry<String, Integer> e : apCount.entrySet()) {
            b.append("• ").append(e.getKey()).append(" : ").append(e.getValue()).append(" pièce(s)\n");
        }
        if (!stuck.isEmpty()) {
            b.append("\n💡 Le téléphone est resté accroché à un point d'accès plus faible que celui qu'il captait : ")
                    .append(join(stuck))
                    .append(". Les appareils de ces pièces gagneraient à se connecter à l'autre point d'accès.");
        }
        return b.toString().trim();
    }

    void roomMenu(final int idx) {
        String[] items = {"Renommer", "Monter", "Descendre", "Effacer ses mesures", "Supprimer la pièce"};
        new AlertDialog.Builder(this).setTitle(rooms().optJSONObject(idx).optString("name"))
                .setItems(items, (d, w) -> {
                    JSONArray a = rooms();
                    try {
                        if (w == 0) {
                            editRoomName(idx);
                            return;
                        } else if (w == 1 && idx > 0) {
                            swap(a, idx, idx - 1);
                        } else if (w == 2 && idx < a.length() - 1) {
                            swap(a, idx, idx + 1);
                        } else if (w == 3) {
                            a.optJSONObject(idx).put("results", new JSONArray());
                        } else if (w == 4) {
                            confirm("Supprimer cette pièce et toutes ses mesures ?", () -> {
                                JSONArray b = rooms();
                                b.remove(idx);
                                saveRooms(b);
                                showTab(1);
                            });
                            return;
                        }
                    } catch (Exception ignored) {
                    }
                    saveRooms(a);
                    showTab(1);
                }).show();
    }

    static void swap(JSONArray a, int i, int j) throws Exception {
        Object t = a.get(i);
        a.put(i, a.get(j));
        a.put(j, t);
    }

    void editRoomName(final int idx) {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        if (idx >= 0) e.setText(rooms().optJSONObject(idx).optString("name"));
        new AlertDialog.Builder(this).setTitle(idx < 0 ? "Nouvelle pièce" : "Renommer la pièce").setView(e)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    JSONArray a = rooms();
                    try {
                        if (idx < 0) {
                            JSONObject o = new JSONObject();
                            o.put("name", n);
                            o.put("results", new JSONArray());
                            a.put(o);
                        } else {
                            a.optJSONObject(idx).put("name", n);
                        }
                    } catch (Exception ignored) {
                    }
                    saveRooms(a);
                    showTab(1);
                })
                .setNegativeButton("Annuler", null).show();
    }

    void showRoomDetails(int idx) {
        JSONObject room = rooms().optJSONObject(idx);
        JSONArray res = room.optJSONArray("results");
        StringBuilder b = new StringBuilder();
        for (int i = res.length() - 1; i >= 0; i--) {
            b.append(resultText(res.optJSONObject(i))).append("\n\n");
        }
        TextView t = new TextView(this);
        t.setText(b.toString().trim());
        t.setPadding(dp(20), dp(12), dp(20), dp(12));
        t.setTextSize(14);
        ScrollView s = new ScrollView(this);
        s.addView(t);
        new AlertDialog.Builder(this).setTitle(room.optString("name") + " — " + res.length() + " mesure(s)")
                .setView(s).setPositiveButton("Fermer", null).show();
    }

    String resultText(JSONObject r) {
        StringBuilder b = new StringBuilder();
        int lv = r.optInt("level", 4);
        b.append("▶ ").append(date(r.optLong("t"))).append(" — ").append(LEVELS[lv]).append('\n');
        b.append("Signal moyen : ").append(Math.round(r.optDouble("rssi"))).append(" dBm (de ")
                .append(r.optInt("rmin")).append(" à ").append(r.optInt("rmax")).append(")\n");
        b.append("Point d'accès : ").append(r.optString("apn")).append(" — ").append(r.optString("band"))
                .append(", canal ").append(r.optInt("ch")).append('\n');
        String best = r.optString("best", "");
        if (!best.isEmpty() && !best.equals(r.optString("ap"))) {
            b.append("Meilleur point d'accès capté ici : ").append(apName(best)).append(" (")
                    .append(r.optInt("bestRssi")).append(" dBm)\n");
        }
        b.append("Vitesse de liaison : ").append(r.optInt("link")).append(" Mbit/s\n");
        b.append("Latence box : ").append(pingText(r.optDouble("pingBox", -1), r.optDouble("lossBox", 0),
                r.optDouble("jitBox", -1))).append('\n');
        if (r.has("pingNet")) {
            b.append("Latence internet : ").append(pingText(r.optDouble("pingNet", -1), r.optDouble("lossNet", 0),
                    -1)).append('\n');
        }
        if (r.has("down")) {
            b.append("Débit : ↓ ").append(speedText(r.optDouble("down", -1))).append(" · ↑ ")
                    .append(speedText(r.optDouble("up", -1))).append('\n');
        }
        b.append(echoOk(lv, r.optDouble("lossBox", 0)) ? "Enceinte Echo : ✓ signal suffisant"
                : "Enceinte Echo : ✗ risque de décrochage");
        return b.toString();
    }

    static String pingText(double avg, double loss, double jit) {
        if (avg < 0) return "pas de réponse";
        String s = fmt1(avg) + " ms";
        if (jit >= 0) s += ", variation " + fmt1(jit) + " ms";
        s += ", " + fmt0(loss) + " % perdus";
        return s;
    }

    static String speedText(double v) {
        return v < 0 ? "échec" : fmt0(v) + " Mbit/s";
    }

    /** Tous les résultats en texte, à coller dans une discussion avec Claude pour analyse. */
    String fullReport() {
        StringBuilder b = new StringBuilder();
        b.append("RÉSULTATS TEST WI-FI PRO — ").append(date(System.currentTimeMillis()))
                .append(" (v").append(versionName).append(")\n");
        b.append("Téléphone : ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append("\n\n");

        Snap s = snap();
        b.append("=== CONNEXION ACTUELLE ===\n");
        if (!s.connected) b.append("Pas connecté au Wi-Fi\n");
        else {
            b.append("Réseau : ").append(s.ssid == null ? "?" : s.ssid).append('\n')
                    .append("Point d'accès : ").append(apName(s.bssid)).append(" (").append(s.bssid).append(")\n")
                    .append("Signal : ").append(s.rssi).append(" dBm — ").append(LEVELS[level(s.rssi)]).append('\n')
                    .append("Bande : ").append(band(s.freq)).append(", canal ").append(channel(s.freq))
                    .append(", ").append(s.freq).append(" MHz\n")
                    .append("Liaison : ").append(s.link).append(" Mbit/s");
            if (s.tx > 0 || s.rx > 0) b.append(" (envoi ").append(s.tx).append(", réception ").append(s.rx).append(")");
            b.append('\n');
            if (s.std >= 0) b.append("Norme : ").append(standard(s.std)).append('\n');
            b.append("Box : ").append(gatewayIp()).append('\n');
        }

        JSONArray rooms = rooms();
        b.append("\n=== BILAN ===\n").append(summary(rooms)).append('\n');

        b.append("\n=== MESURES PAR PIÈCE (toutes) ===\n");
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject room = rooms.optJSONObject(i);
            JSONArray res = room.optJSONArray("results");
            b.append("\n■ ").append(room.optString("name"));
            if (res == null || res.length() == 0) {
                b.append(" : pas mesurée\n");
                continue;
            }
            b.append(" (").append(res.length()).append(" mesure(s))\n");
            for (int k = res.length() - 1; k >= 0; k--) b.append(resultText(res.optJSONObject(k))).append('\n');
        }

        b.append("\n=== POINTS D'ACCÈS NOMMÉS ===\n");
        JSONObject names = apNames();
        if (names.length() == 0) b.append("aucun\n");
        java.util.Iterator<String> it = names.keys();
        while (it.hasNext()) {
            String k = it.next();
            b.append("• ").append(names.optString(k)).append(" = ").append(k).append('\n');
        }

        b.append("\n=== POINTS D'ACCÈS CAPTÉS ICI (dernière recherche) ===\n");
        List<ScanResult> seen = sameNetwork(s.ssid);
        if (seen.isEmpty()) b.append("aucun (faire une recherche dans l'onglet Box / Rép.)\n");
        for (ScanResult r : seen) {
            String bs = r.BSSID.toLowerCase(Locale.ROOT);
            b.append("• ").append(apName(bs)).append(" — ").append(r.level).append(" dBm, ")
                    .append(band(r.frequency)).append(" canal ").append(channel(r.frequency))
                    .append(" — ").append(bs).append(bs.equals(s.bssid) ? " (connecté)" : "").append('\n');
        }

        b.append("\n=== TESTS DE DÉBIT (onglet Débit) ===\n");
        JSONArray f;
        try {
            f = new JSONArray(prefs.getString("free", "[]"));
        } catch (Exception e) {
            f = new JSONArray();
        }
        if (f.length() == 0) b.append("aucun\n");
        for (int i = f.length() - 1; i >= 0; i--) {
            JSONObject r = f.optJSONObject(i);
            b.append("• ").append(date(r.optLong("t"))).append(" — ").append(r.optInt("rssi")).append(" dBm, ")
                    .append(r.optString("apn"))
                    .append(" | box ").append(pingText(r.optDouble("pingBox", -1), r.optDouble("lossBox", 0), r.optDouble("jitBox", -1)))
                    .append(" | internet ").append(pingText(r.optDouble("pingNet", -1), r.optDouble("lossNet", 0), -1))
                    .append(" | ↓ ").append(speedText(r.optDouble("down", -1)))
                    .append(" ↑ ").append(speedText(r.optDouble("up", -1))).append('\n');
        }
        return b.toString().trim();
    }

    /** Boutons « Copier pour Claude » et « Envoyer », présents dans chaque onglet. */
    void exportButtons() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button copy = smallButton("📋 Copier pour Claude");
        copy.setBackground(round(Color.parseColor("#6A1B9A")));
        copy.setLayoutParams(weight());
        copy.setOnClickListener(v -> copyReport());
        row.addView(copy);
        Button send = smallButton("📤 Envoyer");
        send.setBackground(round(Color.parseColor("#6A1B9A")));
        send.setLayoutParams(weight());
        send.setOnClickListener(v -> shareReport());
        row.addView(send);
        content.addView(row);
    }

    void copyReport() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Résultats Wi-Fi", fullReport()));
            new AlertDialog.Builder(this).setTitle("Résultats copiés")
                    .setMessage("Tous tes résultats sont copiés.\n\nOuvre ta discussion avec Claude, fais un appui long "
                            + "dans la zone de message, choisis « Coller », puis envoie.")
                    .setPositiveButton("OK", null).show();
        } catch (Exception e) {
            toast("Copie impossible : utilise « Envoyer »");
        }
    }

    void shareReport() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Résultats Wi-Fi de la maison");
        i.putExtra(Intent.EXTRA_TEXT, fullReport());
        startActivity(Intent.createChooser(i, "Envoyer les résultats"));
    }

    // ----------------------------------------------------------- Mesure

    interface Progress {
        void on(String detail, int pct);
    }

    void progressPanel(String title) {
        content.removeAllViews();
        content.addView(label(title));
        pStep = new TextView(this);
        pStep.setTextColor(Color.WHITE);
        pStep.setTextSize(18);
        pStep.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(pStep);
        pBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pBar.setMax(100);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24));
        lp.setMargins(0, dp(10), 0, dp(10));
        content.addView(pBar, lp);
        pDetail = info("");
        content.addView(pDetail);
        TextView tip = new TextView(this);
        tip.setText("Reste immobile pendant la mesure, le téléphone tenu normalement.");
        tip.setTextColor(Color.parseColor("#9E9E9E"));
        content.addView(tip);
        Button stop = bigButton("Arrêter", "#B71C1C");
        stop.setOnClickListener(v -> {
            cancel = true;
            stop.setText("Arrêt en cours…");
        });
        content.addView(stop);
    }

    void step(final int n, final int total, final String name) {
        handler.post(() -> {
            if (pStep != null) pStep.setText("Étape " + n + " sur " + total + " : " + name);
        });
    }

    void detail(final String d, final int pct) {
        handler.post(() -> {
            if (pDetail != null) pDetail.setText(d);
            if (pBar != null) pBar.setProgress(pct);
        });
    }

    void begin(String title) {
        busy = true;
        cancel = false;
        setTabsEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        progressPanel(title);
    }

    void end() {
        busy = false;
        setTabsEnabled(true);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pStep = null;
        pDetail = null;
        pBar = null;
    }

    /** Mesure complète d'une pièce (idx ≥ 0) ou test libre de l'onglet Débit (idx = −1). */
    void runTest(final int idx, final boolean full) {
        Snap s0 = snap();
        if (!s0.connected) {
            toast("Pas connecté au Wi-Fi");
            return;
        }
        final String title = idx >= 0 ? "Mesure : " + rooms().optJSONObject(idx).optString("name") : "Test complet";
        begin(title);
        worker.execute(() -> {
            final JSONObject r = new JSONObject();
            boolean ok = false;
            try {
                int total = full ? 5 : 2;
                if (idx < 0) total = 4;
                int st = 0;
                String gw = gatewayIp();
                try {
                    wm.startScan();
                } catch (Exception ignored) {
                }

                // 1. Signal
                if (idx >= 0) {
                    step(++st, total, "signal Wi-Fi");
                    int n = 10, sum = 0, min = 0, max = -127, got = 0;
                    Snap last = s0;
                    for (int i = 1; i <= n && !cancel; i++) {
                        Snap s = snap();
                        if (s.connected) {
                            last = s;
                            sum += s.rssi;
                            got++;
                            min = got == 1 ? s.rssi : Math.min(min, s.rssi);
                            max = Math.max(max, s.rssi);
                        }
                        detail("Relevé " + i + " sur " + n + " : " + (s.connected ? s.rssi + " dBm" : "déconnecté")
                                + "\nPoint d'accès : " + apName(s.bssid), i * 100 / n);
                        Thread.sleep(1000);
                    }
                    if (cancel) throw new InterruptedException();
                    if (got == 0) throw new Exception("Wi-Fi perdu pendant la mesure");
                    double avg = sum / (double) got;
                    r.put("rssi", avg);
                    r.put("rmin", min);
                    r.put("rmax", max);
                    r.put("ap", last.bssid == null ? "" : last.bssid);
                    r.put("apn", apName(last.bssid));
                    r.put("band", band(last.freq));
                    r.put("ch", channel(last.freq));
                    r.put("link", last.link);
                    List<ScanResult> seen = sameNetwork(last.ssid);
                    if (!seen.isEmpty()) {
                        r.put("best", seen.get(0).BSSID.toLowerCase(Locale.ROOT));
                        r.put("bestRssi", seen.get(0).level);
                    }
                }

                // 2. Latence box
                step(++st, total, "latence vers la box");
                double[] pb = pingSeries(gw, 80, 20, "Ping box (" + gw + ")");
                if (cancel) throw new InterruptedException();
                r.put("pingBox", pb[0]);
                r.put("lossBox", pb[1]);
                r.put("jitBox", pb[2]);

                if (full || idx < 0) {
                    // 3. Latence internet
                    step(++st, total, "latence vers internet");
                    double[] pn = pingSeries(NET_HOST, 443, 10, "Ping internet (" + NET_HOST + ")");
                    if (cancel) throw new InterruptedException();
                    r.put("pingNet", pn[0]);
                    r.put("lossNet", pn[1]);

                    // 4. Débit descendant
                    step(++st, total, "débit en réception");
                    r.put("down", transfer(true, 8));
                    if (cancel) throw new InterruptedException();

                    // 5. Débit montant
                    step(++st, total, "débit en envoi");
                    r.put("up", transfer(false, 6));
                    if (cancel) throw new InterruptedException();
                }
                r.put("t", System.currentTimeMillis());
                if (idx >= 0) {
                    r.put("level", roomLevel(r.optDouble("rssi"), r.optDouble("lossBox", 0)));
                    JSONArray a = rooms();
                    JSONObject room = a.optJSONObject(idx);
                    JSONArray res = room.optJSONArray("results");
                    if (res == null) res = new JSONArray();
                    res.put(r);
                    while (res.length() > 10) res.remove(0);
                    room.put("results", res);
                    saveRooms(a);
                } else {
                    Snap s = snap();
                    r.put("rssi", s.rssi);
                    r.put("apn", apName(s.bssid));
                    JSONArray f;
                    try {
                        f = new JSONArray(prefs.getString("free", "[]"));
                    } catch (Exception e) {
                        f = new JSONArray();
                    }
                    f.put(r);
                    while (f.length() > 10) f.remove(0);
                    prefs.edit().putString("free", f.toString()).apply();
                }
                ok = true;
            } catch (InterruptedException e) {
                // arrêt demandé
            } catch (Exception e) {
                final String msg = e.getMessage();
                handler.post(() -> toast("Erreur : " + msg));
            }
            final boolean done = ok;
            handler.post(() -> {
                end();
                if (!done) {
                    toast("Mesure arrêtée");
                    showTab(idx >= 0 ? 1 : 3);
                    return;
                }
                if (idx >= 0) showRoomResult(idx, r);
                else showTab(3);
            });
        });
    }

    void showRoomResult(int idx, JSONObject r) {
        currentTab = 1;
        content.removeAllViews();
        content.addView(label("Résultat : " + rooms().optJSONObject(idx).optString("name")));
        int lv = r.optInt("level", 4);
        TextView big = new TextView(this);
        big.setText(LEVELS[lv]);
        big.setTextSize(34);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        big.setGravity(Gravity.CENTER);
        big.setTextColor(Color.parseColor(LEVEL_COLORS[lv]));
        content.addView(big);
        content.addView(info(resultText(r)));
        Button next = bigButton("Mesurer la pièce suivante", "#1565C0");
        final boolean full = prefs.getBoolean("fullTest", false);
        final int nextIdx = idx + 1;
        next.setEnabled(nextIdx < rooms().length());
        next.setAlpha(next.isEnabled() ? 1f : 0.4f);
        if (next.isEnabled()) next.setText("Pièce suivante : " + rooms().optJSONObject(nextIdx).optString("name"));
        next.setOnClickListener(v -> runTest(nextIdx, full));
        content.addView(next);
        Button back = bigButton("Retour aux pièces", "#37474F");
        back.setOnClickListener(v -> showTab(1));
        content.addView(back);
    }

    /** Série de pings : renvoie {moyenne ms, % perdus, variation ms}. */
    double[] pingSeries(String host, int port, int n, String what) throws InterruptedException {
        List<Double> ok = new ArrayList<>();
        Boolean icmp = null;
        for (int i = 1; i <= n && !cancel; i++) {
            double t = -1;
            if (icmp == null || icmp) {
                double[] res = icmpPing(host);
                if (icmp == null) icmp = res[1] != 2; // 2 = ping indisponible sur ce téléphone
                if (icmp) t = res[0];
            }
            if (icmp != null && !icmp) t = tcpPing(host, port);
            if (t >= 0) ok.add(t);
            int lost = i - ok.size();
            detail(what + " — " + i + " sur " + n + " : " + (t >= 0 ? fmt1(t) + " ms" : "pas de réponse")
                    + "\nRéponses : " + ok.size() + " · perdus : " + lost
                    + (icmp != null && !icmp ? "\n(mesure par connexion, le ping n'est pas disponible)" : ""),
                    i * 100 / n);
            Thread.sleep(300);
        }
        double avg = -1, jit = -1;
        if (!ok.isEmpty()) {
            double s = 0;
            for (double d : ok) s += d;
            avg = s / ok.size();
            if (ok.size() > 1) {
                double j = 0;
                for (int i = 1; i < ok.size(); i++) j += Math.abs(ok.get(i) - ok.get(i - 1));
                jit = j / (ok.size() - 1);
            }
        }
        return new double[]{avg, 100.0 * (n - ok.size()) / n, jit};
    }

    /** {temps ms ou −1, code : 0 réponse, 1 pas de réponse, 2 ping indisponible}. */
    static double[] icmpPing(String host) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/ping", "-c", "1", "-W", "1", host});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            double t = -1;
            while ((line = r.readLine()) != null) {
                int i = line.indexOf("time=");
                if (i >= 0) {
                    String v = line.substring(i + 5).trim().split(" ")[0].replace("ms", "");
                    try {
                        t = Double.parseDouble(v);
                    } catch (Exception ignored) {
                    }
                }
            }
            int code = p.waitFor();
            if (t >= 0) return new double[]{t, 0};
            return new double[]{-1, code == 1 ? 1 : 2};
        } catch (Exception e) {
            return new double[]{-1, 2};
        }
    }

    static double tcpPing(String host, int port) {
        Socket s = new Socket();
        try {
            long t0 = System.nanoTime();
            s.connect(new InetSocketAddress(host, port), 1500);
            return (System.nanoTime() - t0) / 1e6;
        } catch (Exception e) {
            return -1;
        } finally {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Test de débit (Mbit/s) en réception ou en envoi, plusieurs connexions en parallèle. */
    double transfer(final boolean down, final int seconds) throws InterruptedException {
        final AtomicLong bytes = new AtomicLong();
        final long start = System.currentTimeMillis();
        final long stopAt = start + seconds * 1000L;
        final int streams = down ? 3 : 2;
        final String[] error = {null};
        List<Thread> threads = new ArrayList<>();
        for (int k = 0; k < streams; k++) {
            Thread th = new Thread(() -> {
                byte[] buf = new byte[65536];
                if (!down) new Random().nextBytes(buf);
                while (System.currentTimeMillis() < stopAt && !cancel) {
                    HttpURLConnection c = null;
                    try {
                        c = (HttpURLConnection) new URL(down ? DOWN_URL : UP_URL).openConnection();
                        c.setConnectTimeout(5000);
                        c.setReadTimeout(5000);
                        c.setUseCaches(false);
                        if (down) {
                            InputStream in = c.getInputStream();
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                bytes.addAndGet(n);
                                if (System.currentTimeMillis() >= stopAt || cancel) break;
                            }
                            in.close();
                        } else {
                            c.setDoOutput(true);
                            c.setRequestMethod("POST");
                            c.setRequestProperty("Content-Type", "application/octet-stream");
                            c.setChunkedStreamingMode(65536);
                            OutputStream os = c.getOutputStream();
                            long sent = 0;
                            while (sent < 25_000_000L && System.currentTimeMillis() < stopAt && !cancel) {
                                os.write(buf);
                                sent += buf.length;
                                bytes.addAndGet(buf.length);
                            }
                            os.close();
                            c.getResponseCode();
                        }
                    } catch (Exception e) {
                        error[0] = e.getMessage();
                        try {
                            Thread.sleep(300);
                        } catch (InterruptedException ie) {
                            return;
                        }
                    } finally {
                        if (c != null) c.disconnect();
                    }
                }
            });
            th.start();
            threads.add(th);
        }
        // On ignore la première seconde (montée en vitesse de la connexion)
        long b1 = -1, t1 = 0;
        double rate = -1;
        while (System.currentTimeMillis() < stopAt && !cancel) {
            Thread.sleep(250);
            long now = System.currentTimeMillis();
            long b = bytes.get();
            if (b1 < 0 && now - start >= 1000) {
                b1 = b;
                t1 = now;
            }
            if (b1 >= 0 && now - t1 >= 250) rate = (b - b1) * 8 / ((now - t1) / 1000.0) / 1e6;
            double el = (now - start) / 1000.0;
            detail((down ? "Réception" : "Envoi") + " : " + fmt1(Math.min(el, seconds)) + " s sur " + seconds
                    + "\n" + fmt1(b / 1e6) + " Mo " + (down ? "reçus" : "envoyés")
                    + (rate >= 0 ? " — " + fmt0(rate) + " Mbit/s" : " — démarrage…"),
                    (int) Math.min(100, el * 100 / seconds));
        }
        for (Thread th : threads) th.join(6000);
        if (bytes.get() == 0) return -1;
        return rate < 0 ? -1 : rate;
    }

    // ----------------------------------------------------------- Points d'accès

    void showAps() {
        content.addView(label("Points d'accès de ton réseau"));
        content.addView(info("La box et le répéteur émettent chacun leur propre signal (souvent un par bande : "
                + "2,4 GHz, 5 GHz, 6 GHz), sous le même nom de réseau. Chacun a une adresse différente.\n\n"
                + "Pour les reconnaître : colle-toi à la box et touche « Rechercher » : les plus forts sont ceux de la box. "
                + "Fais pareil à côté du répéteur. Touche une ligne pour la nommer (« Box 5 GHz », « Répéteur 2,4 GHz »…). "
                + "Ces noms apparaissent ensuite partout dans l'appli."));
        Button scan = bigButton("🔍 Rechercher les points d'accès", "#1565C0");
        scan.setOnClickListener(v -> {
            boolean started = false;
            try {
                started = wm.startScan();
            } catch (Exception ignored) {
            }
            if (apStatus != null) {
                apStatus.setText(started ? "Recherche en cours… (quelques secondes)"
                        : "Android limite les recherches (4 toutes les 2 minutes) : résultats de la dernière recherche affichés.");
            }
            fillApList(!started);
        });
        content.addView(scan);
        apStatus = new TextView(this);
        apStatus.setTextColor(Color.parseColor("#BDBDBD"));
        apStatus.setTextSize(13);
        apStatus.setPadding(0, dp(8), 0, dp(4));
        content.addView(apStatus);
        apList = new LinearLayout(this);
        apList.setOrientation(LinearLayout.VERTICAL);
        content.addView(apList);
        exportButtons();
        fillApList(false);
    }

    void fillApList(boolean fresh) {
        if (apList == null) return;
        apList.removeAllViews();
        Snap s = snap();
        if (!hasLocationPermission() || !locationEnabled()) {
            apList.addView(info("⚠ Android ne donne la liste des points d'accès que si la localisation est autorisée "
                    + "et activée sur le téléphone."));
        }
        List<ScanResult> list = sameNetwork(s.ssid);
        if (fresh && apStatus != null) {
            apStatus.setText("Dernière recherche : " + new SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(new Date())
                    + " — " + list.size() + " point(s) d'accès sur « " + (s.ssid == null ? "?" : s.ssid) + " »");
        }
        if (list.isEmpty()) {
            apList.addView(info("Aucun résultat pour l'instant : touche « Rechercher les points d'accès »."));
            return;
        }
        for (final ScanResult r : list) {
            final String b = r.BSSID.toLowerCase(Locale.ROOT);
            boolean me = b.equals(s.bssid);
            LinearLayout card = card();
            if (me) card.setBackground(round(Color.parseColor("#263238")));
            TextView t1 = new TextView(this);
            t1.setText((me ? "★ " : "") + apName(b) + (me ? "  (connecté)" : ""));
            t1.setTextColor(Color.WHITE);
            t1.setTextSize(16);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t1);
            int lv = level(r.level);
            TextView t2 = new TextView(this);
            t2.setText(r.level + " dBm — " + LEVELS[lv]);
            t2.setTextColor(Color.parseColor(LEVEL_COLORS[lv]));
            t2.setTextSize(15);
            card.addView(t2);
            TextView t3 = new TextView(this);
            t3.setText(band(r.frequency) + " · canal " + channel(r.frequency) + " · " + b
                    + (s.ssid == null ? " · réseau « " + r.SSID + " »" : ""));
            t3.setTextColor(Color.parseColor("#BDBDBD"));
            t3.setTextSize(13);
            card.addView(t3);
            card.setOnClickListener(v -> renameApDialog(b, () -> fillApList(false)));
            apList.addView(card);
        }
    }

    // ----------------------------------------------------------- Débit

    void showSpeed() {
        content.addView(label("Débit et latence, là où tu es"));
        content.addView(info("Le test mesure la latence vers la box (20 pings), vers internet (10 pings), "
                + "puis le débit en réception (8 s) et en envoi (6 s). Il dure environ 30 secondes.\n"
                + "Avec la fibre, c'est en général le Wi-Fi qui limite le débit : plus tu t'éloignes, plus il baisse."));
        Button go = bigButton("▶ Lancer le test complet", "#1565C0");
        go.setOnClickListener(v -> runTest(-1, true));
        content.addView(go);
        Button quick = bigButton("⏱ Latence vers la box seulement", "#37474F");
        quick.setOnClickListener(v -> runQuickPing());
        content.addView(quick);
        exportButtons();

        content.addView(label("Derniers tests"));
        JSONArray f;
        try {
            f = new JSONArray(prefs.getString("free", "[]"));
        } catch (Exception e) {
            f = new JSONArray();
        }
        if (f.length() == 0) {
            content.addView(info("Aucun test pour l'instant."));
            return;
        }
        for (int i = f.length() - 1; i >= 0; i--) {
            JSONObject r = f.optJSONObject(i);
            content.addView(info("▶ " + date(r.optLong("t")) + " — " + r.optInt("rssi") + " dBm · " + r.optString("apn")
                    + "\nBox : " + pingText(r.optDouble("pingBox", -1), r.optDouble("lossBox", 0), r.optDouble("jitBox", -1))
                    + "\nInternet : " + pingText(r.optDouble("pingNet", -1), r.optDouble("lossNet", 0), -1)
                    + "\nDébit : ↓ " + speedText(r.optDouble("down", -1)) + " · ↑ " + speedText(r.optDouble("up", -1))));
        }
        Button clear = smallButton("Effacer l'historique des tests");
        clear.setOnClickListener(v -> confirm("Effacer les derniers tests ?", () -> {
            prefs.edit().remove("free").apply();
            showTab(3);
        }));
        content.addView(clear);
    }

    void runQuickPing() {
        if (!snap().connected) {
            toast("Pas connecté au Wi-Fi");
            return;
        }
        begin("Latence vers la box");
        worker.execute(() -> {
            double[] r = null;
            try {
                step(1, 1, "50 pings vers la box");
                r = pingSeries(gatewayIp(), 80, 50, "Ping box (" + gatewayIp() + ")");
            } catch (InterruptedException ignored) {
            }
            final double[] res = r;
            handler.post(() -> {
                end();
                showTab(3);
                if (res != null && !cancel) {
                    new AlertDialog.Builder(this).setTitle("Latence vers la box")
                            .setMessage(pingText(res[0], res[1], res[2])
                                    + "\n\nRepères : moins de 5 ms et 0 % perdu = parfait ; plus de 20 ms "
                                    + "ou des paquets perdus = Wi-Fi fragile à cet endroit.")
                            .setPositiveButton("OK", null).show();
                }
            });
        });
    }

    // ----------------------------------------------------------- Notice

    void showNotice() {
        Button upd = bigButton("🔄 Vérifier les mises à jour", "#1565C0");
        upd.setOnClickListener(v -> checkUpdate(false));
        content.addView(upd);
        Button pdf = bigButton("📄 Ouvrir la notice PDF", "#37474F");
        pdf.setOnClickListener(v -> open(PDF_URL));
        content.addView(pdf);
        TextView t = info(NOTICE);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) t.getLayoutParams();
        lp.topMargin = dp(12);
        content.addView(t);
    }

    /** silent = vérification automatique à l'ouverture : ne dit rien s'il n'y a rien de nouveau. */
    void checkUpdate(final boolean silent) {
        if (!silent) toast("Recherche de mise à jour…");
        worker.execute(() -> {
            String tag = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                StringBuilder b = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null) b.append(line);
                r.close();
                tag = new JSONObject(b.toString()).optString("tag_name", null);
            } catch (Exception ignored) {
            }
            final String ftag = tag;
            handler.post(() -> {
                if (isFinishing()) return;
                if (ftag == null) {
                    if (!silent) toast("Impossible de vérifier (pas d'internet ?)");
                    return;
                }
                int remote = -1;
                try {
                    remote = Integer.parseInt(ftag.substring(ftag.lastIndexOf('.') + 1));
                } catch (Exception ignored) {
                }
                if (remote > versionCode) {
                    new AlertDialog.Builder(this).setTitle("Nouvelle version disponible")
                            .setMessage("Version installée : " + versionName + "\nNouvelle version : "
                                    + ftag.replace("v", "") + "\n\nTélécharge l'APK puis ouvre-le pour l'installer "
                                    + "par-dessus (tes pièces et mesures sont conservées).")
                            .setPositiveButton("Télécharger", (d, w) -> open(APK_URL))
                            .setNegativeButton("Plus tard", null).show();
                } else if (!silent) {
                    toast("Tu as déjà la dernière version (" + versionName + ")");
                }
            });
        });
    }

    static final String NOTICE =
            "TEST WI-FI PRO — NOTICE\n\n"
                    + "À QUOI SERT L'APPLI\n"
                    + "Tester la qualité du Wi-Fi de la maison : force du signal en direct, mesure pièce par pièce, "
                    + "point d'accès utilisé (box ou répéteur), latence et débit.\n\n"
                    + "AU PREMIER LANCEMENT\n"
                    + "Accepte l'autorisation de localisation (et « Appareils à proximité » sur Android 13+). "
                    + "Android l'exige pour donner le nom du réseau et du point d'accès ; l'appli n'utilise pas ta position. "
                    + "La localisation du téléphone doit aussi être activée.\n\n"
                    + "ONGLET DIRECT\n"
                    + "• Grand chiffre : force du signal en dBm, mise à jour chaque seconde.\n"
                    + "• Appréciation : Excellent, Bon, Correct, Faible, Très faible.\n"
                    + "• Point d'accès connecté : touche-le pour le nommer.\n"
                    + "• Graphique des 2 dernières minutes.\n"
                    + "• Détails : réseau, bande, canal, vitesse de liaison, norme, adresse de la box.\n"
                    + "• Bip selon le signal : promène-toi, les bips se rapprochent quand le signal est fort.\n\n"
                    + "ONGLET PIÈCES\n"
                    + "• Liste des pièces de la maison, modifiable (ajouter, appui long pour renommer, "
                    + "déplacer, effacer les mesures, supprimer).\n"
                    + "• « Mesurer ici » : 10 relevés du signal (10 s) puis 20 pings vers la box. "
                    + "Coche « Inclure le débit internet » pour ajouter latence internet et débit (≈ 1 min).\n"
                    + "• Chaque étape affiche son avancement (« Relevé 4 sur 10 », « Ping 12 sur 20 »…). "
                    + "Bouton Arrêter à tout moment.\n"
                    + "• Résultat : appréciation, détails, enceinte Echo ✓ ou ✗, bouton « Pièce suivante ».\n"
                    + "• Bilan : pièces faibles, pièce la plus faible, pièces où une Echo risque de décrocher, "
                    + "points d'accès utilisés, et pièces où le téléphone reste sur un point d'accès plus faible "
                    + "que celui qu'il capte.\n"
                    + "• Détails : les 10 dernières mesures de la pièce.\n"
                    + "\n"
                    + "ONGLET BOX / RÉP.\n"
                    + "• « Rechercher » liste les points d'accès de ton réseau, du plus fort au plus faible.\n"
                    + "• Touche une ligne pour la nommer (Box 5 GHz, Répéteur 2,4 GHz…).\n"
                    + "• Astuce : colle-toi à la box, recherche, nomme les plus forts ; idem près du répéteur.\n"
                    + "• Android limite à 4 recherches toutes les 2 minutes.\n\n"
                    + "ONGLET DÉBIT\n"
                    + "• Test complet (≈ 30 s) : latence box, latence internet, débit en réception et en envoi.\n"
                    + "• Latence vers la box seulement : 50 pings.\n"
                    + "• Les 10 derniers tests sont gardés.\n\n"
                    + "REPÈRES\n"
                    + "Signal : −55 dBm ou mieux excellent ; jusqu'à −67 bon ; jusqu'à −72 correct ; "
                    + "jusqu'à −80 faible ; au-delà très faible.\n"
                    + "Enceinte Echo : il faut au moins « Correct » et presque aucun ping perdu.\n"
                    + "Latence box : moins de 5 ms parfait ; plus de 20 ms ou des pertes = Wi-Fi fragile.\n\n"
                    + "ENVOYER SES RÉSULTATS À CLAUDE\n"
                    + "Dans chaque onglet : « 📋 Copier pour Claude » copie TOUS les résultats (connexion actuelle, bilan, "
                    + "toutes les mesures de chaque pièce, points d'accès nommés et captés, tests de débit). "
                    + "Ouvre la discussion avec Claude, appui long dans la zone de message, « Coller », envoyer. "
                    + "« 📤 Envoyer » fait la même chose par WhatsApp, e-mail ou directement vers l'appli Claude.\n\n"
                    + "MISE À JOUR\n"
                    + "À chaque ouverture, l'appli vérifie seule s'il existe une nouvelle version et propose de la télécharger. "
                    + "On peut aussi vérifier à la main : onglet Notice → « Vérifier les mises à jour » → Télécharger, puis ouvrir l'APK. "
                    + "Pièces, noms et mesures sont conservés.\n\n"
                    + "VERSIONS\n"
                    + "1.2 (18/12/2026) : recherche automatique des mises à jour à chaque ouverture.\n"
                    + "1.1 (18/12/2026) : boutons « Copier pour Claude » et « Envoyer » dans chaque onglet, "
                    + "avec tous les résultats détaillés.\n"
                    + "1.0 (18/12/2026) : première version — direct, pièces, box/répéteur, débit, bilan, notice.\n";

    // ======================================================================
    // Outils d'affichage
    // ======================================================================

    void confirm(String msg, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(msg)
                .setPositiveButton("Oui", (d, w) -> yes.run())
                .setNegativeButton("Non", null).show();
    }

    void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("Impossible d'ouvrir le lien");
        }
    }

    static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) b.append(", ");
            b.append(l.get(i));
        }
        return b.toString();
    }

    static String fmt0(double v) {
        return String.format(Locale.FRANCE, "%.0f", v);
    }

    static String fmt1(double v) {
        return String.format(Locale.FRANCE, "%.1f", v);
    }

    static String date(long t) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(new Date(t));
    }

    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(Color.parseColor("#1E1E1E")));
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        c.setLayoutParams(lp);
        return c;
    }

    Button tabButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setPadding(dp(2), 0, dp(2), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    Button bigButton(String text, String color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setTextColor(Color.WHITE);
        b.setMinHeight(dp(56));
        b.setBackground(round(Color.parseColor(color)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackground(round(Color.parseColor("#37474F")));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(3), dp(8), dp(3), 0);
        b.setLayoutParams(lp);
        return b;
    }

    LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(8), dp(3), 0);
        return lp;
    }

    TextView info(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.parseColor("#E0E0E0"));
        t.setTextSize(14);
        t.setBackground(round(Color.parseColor("#1E1E1E")));
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        t.setLayoutParams(lp);
        return t;
    }

    TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.parseColor("#FFB300"));
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(12));
        return g;
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
