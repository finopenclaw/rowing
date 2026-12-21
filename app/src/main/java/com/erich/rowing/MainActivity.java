package com.erich.rowing;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Rudern – native Android-App für HAMMER Pro Force SmartTurn (FTMS).
 * Layout im Apple/iOS-Stil, Regattastrecke mit Kanus.
 */
public class MainActivity extends Activity {

    static final UUID FTMS_SERVICE = UUID.fromString("00001826-0000-1000-8000-00805f9b34fb");
    static final UUID CHAR_ROWING_DATA = UUID.fromString("00002ad1-0000-1000-8000-00805f9b34fb");
    static final UUID CHAR_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    // iOS-ähnliche Farben
    static final int BG = 0xFFF2F2F7, CARD = 0xFFFFFFFF, LABEL = 0xFF8E8E93, TEXT = 0xFF1C1C1E;
    static final int BLUE = 0xFF007AFF, GREEN = 0xFF34C759, ORANGE = 0xFFFF9500, PURPLE = 0xFFAF52DE;
    static final int GRAY = 0xFFE5E5EA, RED = 0xFFFF3B30;

    // ---------- UI ----------
    TextView tvConn, tvTime, tvDist, tvSpeed, tvPace, tvRate, tvStrokes;
    TextView tvRaceInfo, tvRaceTime, tvBest, tvHist, tvLog, tvBestLine;
    ProgressBar pbBest;
    TextView[] tvGhostBest = new TextView[3];
    Button btnConnect, btnStart, btnStop;
    FrameLayout track;
    RingView ring;
    SparkView spark;
    TextView canoeYou;
    TextView[] canoe = new TextView[3];
    TextView[] seg = new TextView[7];
    int[] segDist = {200, 500, 1000, 2000, 5000, 6000, 10000};
    int selectedIndex = 3;
    int trackWidth = 0;

    // ---------- BLE ----------
    BluetoothAdapter adapter;
    BluetoothLeScanner scanner;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic rowChar;
    boolean connected = false;
    boolean scanning = false;
    boolean filteredScan = true;

    // ---------- data ----------
    double lastDist = 0, lastSpeed = 0, lastRate = 0, lastPace = 0;
    int lastStrokes = 0;
    long sessionStartMs = 0;

    // ---------- race ----------
    boolean raceActive = false;
    boolean counting = false;
    long countdownStartMs = 0;
    int lastGhostLogSec = -1;
    double raceDistTarget = 2000;
    double raceBaseline = 0;
    long raceStartMs = 0;

    // ---------- storage ----------
    static final String PREFS = "rowing";
    JSONObject bests = new JSONObject();

    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (connected) {
                if (sessionStartMs > 0) tvTime.setText(fmtTime((System.currentTimeMillis() - sessionStartMs) / 1000.0));
                if (counting) {
                    long left = 3000 - (System.currentTimeMillis() - countdownStartMs);
                    if (left <= 0) {
                        counting = false;
                        raceBaseline = lastDist;
                        raceStartMs = System.currentTimeMillis();
                        raceActive = true;
                        updateRace();
                    } else {
                        tvRaceTime.setText(String.valueOf((left + 999) / 1000));
                    }
                } else if (raceActive) updateRace();
            }
            handler.postDelayed(this, 100);
        }
    };

    final Runnable scanTimeout = new Runnable() {
        @Override public void run() {
            if (scanning && filteredScan) {
                filteredScan = false;
                try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
                log("Filter-Scan ohne Treffer – scanne ohne Filter …");
                scanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback);
            }
        }
    };

    // ------------------------------------------------------------------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        loadBests();
        buildUi();
        renderBestList();
        renderHistory();
        updateGhostLabels();
        handler.postDelayed(ticker, 100);
    }

    @Override protected void onStop() {
        super.onStop();
        handler.removeCallbacks(ticker);
        if (scanning) { try { scanner.stopScan(scanCallback); } catch (Exception ignored) {} scanning = false; }
        if (gatt != null) { try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {} gatt = null; }
        connected = false; raceActive = false; counting = false;
        setConn("getrennt");
    }

    @Override protected void onStart() {
        super.onStart();
        handler.postDelayed(ticker, 100);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(scanTimeout);
        try { if (gatt != null) gatt.close(); } catch (Exception ignored) {}
        try { if (scanner != null && scanning) scanner.stopScan(scanCallback); } catch (Exception ignored) {}
    }

    // ==================================================================
    // UI-Aufbau (Apple-Stil)
    // ==================================================================
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    GradientDrawable roundBg(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(roundBg(CARD, 18));
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        l.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        l.setLayoutParams(lp);
        return l;
    }

    Button pill(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(roundBg(color, 22));
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        b.setStateListAnimator(null);
        return b;
    }

    LinearLayout metricTile(String caption, TextView valueView) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(4), dp(6), dp(4), dp(6));
        TextView cap = tv(caption, 12, LABEL, false);
        cap.setAllCaps(true);
        l.addView(cap);
        valueView.setTextSize(24);
        valueView.setTypeface(null, Typeface.BOLD);
        valueView.setTextColor(TEXT);
        l.addView(valueView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        l.setLayoutParams(lp);
        return l;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(36));
        sv.addView(root);

        // Header
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tv("Rudern", 32, TEXT, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvConn = tv("nicht verbunden", 12, LABEL, false);
        tvConn.setPadding(dp(10), dp(5), dp(10), dp(5));
        tvConn.setBackground(roundBg(0xFFE9E9EE, 12));
        head.addView(tvConn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(head);

        // Hero-Karte mit Ring
        LinearLayout hero = card();
        FrameLayout ringWrap = new FrameLayout(this);
        LinearLayout.LayoutParams rwlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
        ringWrap.setLayoutParams(rwlp);

        ring = new RingView(this);
        FrameLayout.LayoutParams ringLp = new FrameLayout.LayoutParams(dp(236), dp(236), Gravity.CENTER);
        ringWrap.addView(ring, ringLp);

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        tvTime = tv("0:00", 46, TEXT, true);
        tvTime.setGravity(Gravity.CENTER);
        center.addView(tvTime);
        tvDist = tv("0 m", 20, LABEL, false);
        tvDist.setGravity(Gravity.CENTER);
        center.addView(tvDist);
        tvRaceInfo = tv("", 13, LABEL, false);
        tvRaceInfo.setGravity(Gravity.CENTER);
        center.addView(tvRaceInfo);
        ringWrap.addView(center, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        hero.addView(ringWrap);

        btnConnect = pill("Verbinden", BLUE);
        LinearLayout.LayoutParams bcp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bcp.setMargins(0, dp(6), 0, 0);
        btnConnect.setLayoutParams(bcp);
        btnConnect.setOnClickListener(v -> ensurePermissionsAndScan());
        hero.addView(btnConnect);
        root.addView(hero);

        // Messwerte + Tempo-Kurve
        LinearLayout live = card();
        LinearLayout r1 = new LinearLayout(this);
        tvSpeed = tv("–", 26, TEXT, true);
        tvPace = tv("–", 26, TEXT, true);
        r1.addView(metricTile("Speed (km/h)", tvSpeed));
        r1.addView(metricTile("Pace /500 m", tvPace));
        live.addView(r1);
        LinearLayout r2 = new LinearLayout(this);
        tvRate = tv("0", 26, TEXT, true);
        tvStrokes = tv("0", 26, TEXT, true);
        r2.addView(metricTile("Kadenz (spm)", tvRate));
        r2.addView(metricTile("Schläge", tvStrokes));
        live.addView(r2);

        live.addView(tv("TEMPO (2 MIN)", 11, LABEL, true));
        spark = new SparkView(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        slp.setMargins(0, dp(4), 0, dp(4));
        spark.setLayoutParams(slp);
        live.addView(spark);
        root.addView(live);

        // Renn-Karte
        LinearLayout race = card();
        race.addView(tv("RENNEN", 11, LABEL, true));

        LinearLayout segmented = new LinearLayout(this);
        segmented.setOrientation(LinearLayout.HORIZONTAL);
        segmented.setBackground(roundBg(GRAY, 10));
        segmented.setPadding(dp(2), dp(2), dp(2), dp(2));
        for (int i = 0; i < segDist.length; i++) {
            final int idx = i;
            TextView s = tv(segDist[i] >= 1000 ? (segDist[i] / 1000) + "k" : String.valueOf(segDist[i]), 13, LABEL, false);
            s.setGravity(Gravity.CENTER);
            s.setPadding(dp(4), dp(7), dp(4), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(1), 0, dp(1), 0);
            s.setLayoutParams(lp);
            s.setOnClickListener(v -> { selectedIndex = idx; renderSegments(); updateGhostLabels(); });
            seg[i] = s;
            segmented.addView(s);
        }
        race.addView(segmented);

        LinearLayout raceBtns = new LinearLayout(this);
        raceBtns.setOrientation(LinearLayout.HORIZONTAL);
        btnStart = pill("Start", GREEN);
        btnStop = pill("Stopp", RED);
        btnStop.setEnabled(false);
        btnStart.setOnClickListener(v -> startRace());
        btnStop.setOnClickListener(v -> stopRace(true));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.setMargins(0, dp(10), dp(6), 0);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(dp(6), dp(10), 0, 0);
        btnStart.setLayoutParams(lp1);
        btnStop.setLayoutParams(lp2);
        raceBtns.addView(btnStart);
        raceBtns.addView(btnStop);
        race.addView(raceBtns);

        tvRaceTime = tv("0:00,0", 34, TEXT, true);
        race.addView(tvRaceTime);

        // Regattastrecke
        track = new FrameLayout(this);
        track.setPadding(0, dp(16), 0, dp(6));
        View water = new View(this);
        water.setBackground(roundBg(0xFFD1E7F5, 2));
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.CENTER_VERTICAL);
        wlp.setMargins(dp(14), 0, dp(14), 0);
        track.addView(water, wlp);
        canoeYou = canoeView(30, 1.0f);
        track.addView(canoeYou, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
        track.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> trackWidth = r - l);
        race.addView(track);

        tvBestLine = tv("Bestzeit: –", 13, LABEL, false);
        race.addView(tvBestLine);
        pbBest = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbBest.setMax(100);
        pbBest.setProgressTintList(ColorStateList.valueOf(PURPLE));
        race.addView(pbBest);

        tvGhostBest[0] = tv("Linie: –", 13, LABEL, false);
        tvGhostBest[1] = tv("Soll: –", 18, TEXT, true);
        race.addView(tvGhostBest[0]);
        race.addView(tvGhostBest[1]);
        root.addView(race);

        // Bestzeiten
        LinearLayout bestCard = card();
        bestCard.addView(tv("BESTZEITEN", 11, LABEL, true));
        tvBest = tv("Noch keine Zeiten.", 15, TEXT, false);
        bestCard.addView(tvBest);
        Button btnClear = new Button(this);
        btnClear.setText("Bestzeiten löschen");
        btnClear.setAllCaps(false);
        btnClear.setTextSize(13);
        btnClear.setTextColor(RED);
        btnClear.setBackground(roundBg(0xFFFFF0F0, 12));
        btnClear.setOnClickListener(v -> { bests = new JSONObject(); saveBests(); renderBestList(); updateGhostLabels(); log("Bestzeiten gelöscht"); });
        bestCard.addView(btnClear);
        root.addView(bestCard);

        // Trainings
        LinearLayout histCard = card();
        histCard.addView(tv("TRAININGS", 11, LABEL, true));
        tvHist = tv("Noch keine Trainings.", 13, LABEL, false);
        histCard.addView(tvHist);
        root.addView(histCard);

        // Diagnose
        LinearLayout diagCard = card();
        diagCard.addView(tv("DIAGNOSE", 11, LABEL, true));
        tvLog = tv("", 10, LABEL, false);
        diagCard.addView(tvLog);
        Button btnShare = new Button(this);
        btnShare.setText("Diagnose-Log teilen");
        btnShare.setAllCaps(false);
        btnShare.setTextSize(13);
        btnShare.setTextColor(BLUE);
        btnShare.setBackground(roundBg(0xFFEAF3FF, 12));
        btnShare.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, tvLog.getText().toString());
            startActivity(Intent.createChooser(i, "Log teilen"));
        });
        diagCard.addView(btnShare);
        root.addView(diagCard);

        setContentView(sv);
        renderSegments();
    }

    TextView canoeView(int sizeSp, float alpha) {
        TextView t = new TextView(this);
        t.setText("🛶");
        t.setTextSize(sizeSp);
        t.setAlpha(alpha);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    void renderSegments() {
        for (int i = 0; i < seg.length; i++) {
            boolean sel = i == selectedIndex;
            seg[i].setBackground(sel ? roundBg(CARD, 8) : roundBg(0x00000000, 8));
            seg[i].setTextColor(sel ? TEXT : LABEL);
            seg[i].setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            if (sel) seg[i].setElevation(dp(1)); else seg[i].setElevation(0);
        }
    }

    double selectedDistance() { return segDist[selectedIndex]; }

    // ==================================================================
    // Log / Status (thread-sicher)
    // ==================================================================
    private void log(final String msg) {
        final String line = new SimpleDateFormat("HH:mm:ss", Locale.GERMAN).format(new Date()) + " " + msg;
        android.util.Log.i("rowing", msg);
        runOnUiThread(() -> tvLog.append(line + "\n"));
    }

    private void setConn(final String s) {
        runOnUiThread(() -> {
            tvConn.setText(s);
            boolean conn = s.startsWith("verbunden");
            tvConn.setBackground(roundBg(conn ? 0xFFE7F8EE : 0xFFE9E9EE, 12));
            tvConn.setTextColor(conn ? 0xFF1B8A4B : LABEL);
            boolean busy = s.startsWith("suche") || s.startsWith("verbinde");
            btnConnect.setText(conn ? "Verbunden ✓" : (busy ? "Verbinde …" : "Verbinden"));
            btnConnect.setEnabled(!conn && !busy);
            btnConnect.setAlpha(conn ? 0.6f : (busy ? 0.5f : 1f));
        });
    }

    // ==================================================================
    // Berechtigungen + Scan
    // ==================================================================
    void ensurePermissionsAndScan() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_SCAN") != PackageManager.PERMISSION_GRANTED) need.add("android.permission.BLUETOOTH_SCAN");
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) need.add("android.permission.BLUETOOTH_CONNECT");
            if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) need.add("android.permission.ACCESS_FINE_LOCATION");
        } else {
            if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) need.add("android.permission.ACCESS_FINE_LOCATION");
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
        else startScan();
    }

    @Override public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        super.onRequestPermissionsResult(rc, perms, res);
        boolean ok = true;
        for (int r : res) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (ok) startScan(); else setConn("Berechtigung fehlt");
    }

    boolean locationOn() {
        try {
            android.location.LocationManager lm = (android.location.LocationManager) getSystemService(Context.LOCATION_SERVICE);
            return lm != null && (lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER));
        } catch (Exception e) { return false; }
    }

    void startScan() {
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) { setConn("kein Bluetooth"); return; }
        if (!adapter.isEnabled()) { setConn("Bluetooth ist aus"); log("Bluetooth ist aus – bitte einschalten"); return; }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) { setConn("kein Scanner"); return; }
        if (scanning) return;
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(FTMS_SERVICE)).build();
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanning = true;
        filteredScan = true;
        setConn("suche Rudergerät …");
        log("Suche Rudergerät (FTMS) … (Bluetooth an: " + adapter.isEnabled() + ", Scanner: " + (scanner != null) + ", Standort-Dienst: " + locationOn() + ")");
        scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
        handler.postDelayed(scanTimeout, 10000);
        handler.postDelayed(() -> { if (scanning) log("Hinweis: immer noch kein Gerät – Display an? Standort an? nRF Connect geschlossen?"); }, 25000);
    }

    final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            BluetoothDevice dev = result.getDevice();
            String name = "";
            try { name = dev.getName(); } catch (Exception ignored) {}
            log("gefunden: " + (name != null ? name : "(kein Name)") + " " + dev.getAddress() + " rssi=" + result.getRssi());
            String nm = name == null ? "" : name;
            boolean looks = filteredScan || nm.contains("12013") || nm.toUpperCase().contains("HAMMER") || nm.toLowerCase().contains("smart");
            if (!looks) return;
            if (scanning) { scanning = false; try { scanner.stopScan(this); } catch (Exception ignored) {} }
            handler.removeCallbacks(scanTimeout);
            connectTo(dev);
        }
        @Override public void onScanFailed(int errorCode) {
            scanning = false;
            log("Scan fehlgeschlagen: " + errorCode);
            setConn("Scan-Fehler " + errorCode);
        }
    };

    void connectTo(BluetoothDevice dev) {
        rawLogCount = 0;
        log("verbinde …");
        gatt = dev.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
    }

    // ==================================================================
    // GATT
    // ==================================================================
    final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("onConnectionStateChange status=" + status + " state=" + newState);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected = true;
                setConn("verbunden – entdecke Services …");
                boolean ds = g.discoverServices();
                log("discoverServices gestartet: " + ds);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected = false;
                setConn("getrennt");
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            log("Services: status=" + status);
            BluetoothGattService svc = g.getService(FTMS_SERVICE);
            if (svc == null) { log("FTMS-Service 0x1826 nicht gefunden"); setConn("kein FTMS-Service"); return; }
            rowChar = svc.getCharacteristic(CHAR_ROWING_DATA);
            if (rowChar == null) { log("2AD1 nicht gefunden"); setConn("kein Rower-Data"); return; }
            log("2AD1 gefunden – aktiviere Benachrichtigungen");
            g.setCharacteristicNotification(rowChar, true);
            BluetoothGattDescriptor d = rowChar.getDescriptor(CHAR_CCCD);
            if (d == null) { log("kein CCCD (0x2902)"); return; }
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            boolean ok = g.writeDescriptor(d);
            log("CCCD writeDescriptor: " + ok);
            g.requestMtu(247);
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            log("onDescriptorWrite status=" + status);
            if (status == BluetoothGatt.GATT_SUCCESS) {
                setConn("verbunden – Benachrichtigungen aktiv");
                log("Benachrichtigungen aktiv");
            } else log("CCCD fehlgeschlagen: " + status);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            handleData(ch.getValue());
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value) {
            handleData(value);
        }
    };

    // ==================================================================
    // FTMS-Parsing
    // ==================================================================
    static class Row {
        double rate, dist, resistance, elapsed;
        int strokes, pace, power;
        boolean hasDist, hasStrokes, hasElapsed;
    }

    /** Layout dieses Geräts (ermittelt aus Rohbytes, 22 B = flags + 20 B):
     *  d[0] Rate (0.5/min) · d[1..2] Stroke Count · d[3..5] Total Distance (m)
     *  d[6..7] Split inst · d[8..9] Split avg · d[10..11] Resistance (0.1)
     *  d[12..16] Energy (total/h/min) · d[17] MET (0.1) · d[18..19] Elapsed (s)
     */
    static Row parse(byte[] b) {
        Row r = new Row();
        if (b.length < 22) return r;
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        bb.getShort();                       // flags
        r.rate = (bb.get() & 0xFF) * 0.5;    // d[0]
        r.strokes = bb.getShort() & 0xFFFF;  // d[1..2]
        r.hasStrokes = true;
        int d0 = bb.get() & 0xFF, d1 = bb.get() & 0xFF, d2 = bb.get() & 0xFF;
        r.dist = d0 | (d1 << 8) | (d2 << 16); r.hasDist = true;   // d[3..5]
        r.pace = bb.getShort() & 0xFFFF;     // d[6..7] Pace (s/500m)
        r.power = bb.getShort() & 0xFFFF;    // d[8..9] Power (W)
        r.resistance = bb.getShort() * 0.1;  // d[10..11]
        bb.getShort(); bb.getShort(); bb.get(); // d[12..16] energy
        bb.get();                            // d[17] MET
        r.elapsed = bb.getShort() & 0xFFFF;  // d[18..19]
        r.hasElapsed = true;
        return r;
    }

    int rawLogCount = 0;

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x ", x & 0xFF));
        return sb.toString().trim();
    }

    final java.util.ArrayList<double[]> hist = new java.util.ArrayList<>(); // [tMs, dist, strokes]
    double derivedRate = 0;

    void handleData(byte[] value) {
        if (value == null || value.length < 3) return;
        if (rawLogCount < 40) { rawLogCount++; log("raw(" + value.length + "): " + hex(value)); }
        Row r;
        try { r = parse(value); } catch (Exception e) { log("Parse-Fehler: " + e); return; }
        long now = System.currentTimeMillis();
        if (sessionStartMs == 0 && (r.dist > 0 || r.rate > 0)) sessionStartMs = now;
        if (r.hasDist) lastDist = r.dist;
        if (r.pace > 0) { lastPace = r.pace; lastSpeed = 1800.0 / r.pace; if (spark != null) spark.add((float) r.pace); }
        lastRate = r.rate;
        if (r.hasStrokes) lastStrokes = r.strokes;

        hist.add(new double[]{now, r.dist, r.strokes});
        while (hist.size() > 2 && now - (long) hist.get(0)[0] > 8000) hist.remove(0);

        double refT = -1, refD = 0, refS = 0;
        for (double[] h : hist) {
            if (now - (long) h[0] >= 2000) { refT = h[0]; refD = h[1]; refS = h[2]; }
            else break;
        }
        if (refT > 0) {
            double dt = (now - refT) / 1000.0;
            if (dt > 0.5) {
                if (r.dist >= refD) lastSpeed = Math.max(0, (r.dist - refD) / dt * 3.6);
                if (r.strokes >= refS) derivedRate = Math.max(0, (r.strokes - refS) / dt * 60.0);
            }
        }

        final double sp = lastSpeed;
        final double rateShow = lastRate > 0.05 ? lastRate : derivedRate;
        runOnUiThread(() -> {
            tvDist.setText(Math.round(lastDist) + " m");
            tvSpeed.setText(sp > 0.05 ? String.format(Locale.GERMAN, "%.1f", sp) : "–");
            tvPace.setText(lastPace > 0 ? fmtPace(lastPace) : (sp > 0.05 ? fmtPace(1800.0 / sp) : "–"));
            tvRate.setText(String.format(Locale.GERMAN, "%.1f", rateShow));
            tvStrokes.setText(String.valueOf(lastStrokes));
        });
    }

    // ==================================================================
    // Formatierung
    // ==================================================================
    static String fmtTime(double sec) {
        long s = Math.max(0, Math.round(sec));
        return String.format(Locale.GERMAN, "%d:%02d", s / 60, s % 60);
    }

    static String fmtTimeTenth(double sec) {
        long tenths = Math.max(0, Math.round(sec * 10));
        return String.format(Locale.GERMAN, "%d:%04.1f", tenths / 600, (tenths % 600) / 10.0);
    }

    static String fmtPace(double secPer500) {
        if (secPer500 <= 0) return "–";
        long s = Math.round(secPer500);
        return String.format(Locale.GERMAN, "%d:%02d", s / 60, s % 60);
    }

    // ==================================================================
    // Bestzeiten
    // ==================================================================
    void loadBests() {
        try {
            String s = getSharedPreferences(PREFS, MODE_PRIVATE).getString("bests", "{}");
            bests = new JSONObject(s);
        } catch (Exception e) { bests = new JSONObject(); }
    }

    void saveBests() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("bests", bests.toString()).apply();
    }

    List<Double> bestsFor(double dist) {
        List<Double> out = new ArrayList<>();
        try {
            JSONArray a = bests.optJSONArray(String.valueOf((int) dist));
            if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.getDouble(i));
        } catch (Exception ignored) {}
        Collections.sort(out);
        if (out.size() > 3) out = out.subList(0, 3);
        return out;
    }

    void addBest(double dist, double time) {
        String key = String.valueOf((int) dist);
        JSONArray a = bests.optJSONArray(key);
        List<Double> list = new ArrayList<>();
        try { if (a != null) for (int i = 0; i < a.length(); i++) list.add(a.getDouble(i)); } catch (Exception ignored) {}
        list.add(time);
        Collections.sort(list);
        while (list.size() > 10) list.remove(list.size() - 1);
        JSONArray na = new JSONArray();
        try { for (double d : list) na.put(d); } catch (Exception ignored) {}
        try { bests.put(key, na); } catch (Exception ignored) {}
        saveBests();
    }

    void renderBestList() {
        StringBuilder sb = new StringBuilder();
        try {
            List<String> keys = new ArrayList<>();
            Iterator<String> it = bests.keys();
            while (it.hasNext()) keys.add(it.next());
            Collections.sort(keys, (x, y) -> Integer.compare(Integer.parseInt(x), Integer.parseInt(y)));
            if (keys.isEmpty()) { tvBest.setText("Noch keine Zeiten."); return; }
            for (String k : keys) {
                List<Double> t = bestsFor(Double.parseDouble(k));
                sb.append(k).append(" m   ");
                for (int j = 0; j < 3; j++) {
                    sb.append(j < t.size() ? fmtTimeTenth(t.get(j)) : "–");
                    if (j < 2) sb.append("     ");
                }
                sb.append("\n");
            }
        } catch (Exception ignored) {}
        tvBest.setText(sb.toString());
    }

    void renderHistory() {
        try {
            String s = getSharedPreferences(PREFS, MODE_PRIVATE).getString("history", "[]");
            JSONArray a = new JSONArray(s);
            if (a.length() == 0) { tvHist.setText("Noch keine Trainings."); return; }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(a.length(), 20); i++) {
                JSONObject o = a.getJSONObject(i);
                sb.append(new SimpleDateFormat("dd.MM. HH:mm", Locale.GERMAN).format(new Date(o.getLong("ts"))))
                  .append(" · ").append(Math.round(o.getDouble("dist"))).append(" m · ")
                  .append(fmtTime(o.getDouble("time"))).append("\n");
            }
            tvHist.setText(sb.toString());
        } catch (Exception e) { tvHist.setText("–"); }
    }

    void addHistory(double dist, double time) {
        try {
            String s = getSharedPreferences(PREFS, MODE_PRIVATE).getString("history", "[]");
            JSONArray a = new JSONArray(s);
            JSONObject o = new JSONObject();
            o.put("ts", System.currentTimeMillis());
            o.put("dist", dist);
            o.put("time", time);
            JSONArray na = new JSONArray();
            na.put(o);
            for (int i = 0; i < Math.min(a.length(), 49); i++) na.put(a.get(i));
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("history", na.toString()).apply();
            renderHistory();
        } catch (Exception ignored) {}
    }

    void updateGhostLabels() {
        if (raceActive || counting) return;
        List<Double> t = bestsFor(selectedDistance());
        if (t.isEmpty() || t.get(0) <= 5) {
            tvGhostBest[0].setText("Tempo-Linie: keine Bestzeit");
            tvGhostBest[1].setText("Soll: –");
            tvBestLine.setText("Bestzeit: –");
            pbBest.setProgress(0);
        } else {
            double b = t.get(0);
            tvGhostBest[0].setText("Linie: ¼ " + fmtTimeTenth(b / 4) + " · ½ " + fmtTimeTenth(b / 2)
                    + " · ¾ " + fmtTimeTenth(b * 0.75) + " · " + fmtTimeTenth(b));
            tvGhostBest[1].setText("Soll: Bestzeit " + fmtTimeTenth(b));
            tvBestLine.setText("Bestzeit " + fmtTimeTenth(b));
            pbBest.setProgress(0);
        }
    }

    // ==================================================================
    // Rennen
    // ==================================================================
    void startRace() {
        if (raceActive || counting) return;
        raceDistTarget = selectedDistance();
        updateGhostLabels();
        log("Rennen " + (int) raceDistTarget + " m – Countdown; Bestzeiten: " + bestsFor(raceDistTarget));
        counting = true;
        countdownStartMs = System.currentTimeMillis();
        btnStart.setEnabled(false);
        btnStop.setEnabled(true);
        btnStart.setAlpha(0.4f);
        btnStop.setAlpha(1f);
        tvRaceTime.setText("3");
    }

    void stopRace(boolean abort) {
        if (ring != null) ring.setProgress(0f);
        if (counting) {
            counting = false;
            btnStart.setEnabled(true);
            btnStop.setEnabled(false);
            btnStart.setAlpha(1f);
            btnStop.setAlpha(0.4f);
            tvRaceTime.setText("0:00,0");
            return;
        }
        if (!raceActive) return;
        raceActive = false;
        btnStart.setEnabled(true);
        btnStop.setEnabled(false);
        btnStart.setAlpha(1f);
        btnStop.setAlpha(0.4f);
        if (!abort) {
            double t = (System.currentTimeMillis() - raceStartMs) / 1000.0;
            addBest(raceDistTarget, t);
            addHistory(raceDistTarget, t);
            renderBestList();
            updateGhostLabels();
            tvRaceTime.setText(fmtTimeTenth(t) + " 🎉");
        }
    }

    void moveCanoe(TextView c, double pct) {
        if (c == null) return;
        if (trackWidth <= 0) return;
        float w = c.getWidth() > 0 ? c.getWidth() : dp(34);
        float x = (float) (Math.max(0, Math.min(100, pct)) / 100.0 * (trackWidth - w));
        c.setTranslationX(x);
    }

    void updateRace() {
        double dist = Math.max(0, lastDist - raceBaseline);
        double elapsed = (System.currentTimeMillis() - raceStartMs) / 1000.0;
        double pct = Math.min(100, dist / raceDistTarget * 100);
        tvRaceInfo.setText(String.format(Locale.GERMAN, "%d / %d m (%.0f %%)", Math.round(dist), (int) raceDistTarget, pct));
        tvRaceTime.setText(fmtTimeTenth(elapsed));
        moveCanoe(canoeYou, pct);
        ring.setProgress((float) (pct / 100.0));
        List<Double> t = bestsFor(raceDistTarget);
        if (!t.isEmpty() && t.get(0) > 5) {
            double b = t.get(0);
            double target = b * pct / 100.0;   // lineare Sollzeit bei aktuellem Fortschritt
            double delta = elapsed - target;
            String sign = delta >= 0 ? "+" : "−";
            tvGhostBest[0].setText("Linie: ¼ " + fmtTimeTenth(b / 4) + " · ½ " + fmtTimeTenth(b / 2)
                    + " · ¾ " + fmtTimeTenth(b * 0.75) + " · " + fmtTimeTenth(b));
            tvGhostBest[1].setText("Soll " + fmtTimeTenth(target) + "  " + sign
                    + String.format(Locale.GERMAN, "%.1f", Math.abs(delta)) + " s");
            double bpct = Math.min(100, elapsed / b * 100);
            pbBest.setProgress((int) bpct);
            tvBestLine.setText("Bestzeit " + fmtTimeTenth(b) + " · " + String.format(Locale.GERMAN, "%.0f %%", bpct));
        } else {
            tvGhostBest[1].setText("Soll: –");
            pbBest.setProgress(0);
            tvBestLine.setText("Bestzeit: –");
        }

        int sec = (int) elapsed;
        if (sec != lastGhostLogSec && sec % 2 == 0) {
            lastGhostLogSec = sec;
            log("rennen t=" + sec + " dist=" + Math.round(dist) + " pct=" + Math.round(pct));
        }
        if (dist >= raceDistTarget) stopRace(false);
    }
}
