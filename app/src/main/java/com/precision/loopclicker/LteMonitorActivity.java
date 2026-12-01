package com.precision.loopclicker;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellIdentityLte;
import android.telephony.CellSignalStrengthLte;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LteMonitorActivity extends Activity {
    private static final int PERMISSION_REQUEST = 731;
    private static final int WALK_PERMISSION_REQUEST = 732;
    private static final int TEST_DURATION_SECONDS = 120;
    private static final int MAX_POINTS = 20;
    private static final String PREFS = "lte_monitor";
    private static final String KEY_POINTS = "saved_points";
    private static final String KEY_WALK_POINTS = "walk_points";
    private static final long WALK_SEGMENT_MS = 30000L;
    private static final String PING_HOST = "1.1.1.1";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayList<Point> points = new ArrayList<>();
    private final ArrayList<Double> latencies = new ArrayList<>();
    private final ArrayList<Integer> rsrpValues = new ArrayList<>();
    private final ArrayList<Integer> rsrqValues = new ArrayList<>();
    private final ArrayList<Integer> sinrValues = new ArrayList<>();
    private final Set<String> cellIds = new HashSet<>();
    private final ArrayList<Point> walkPoints = new ArrayList<>();
    private final ArrayList<Double> walkLatencies = new ArrayList<>();
    private final ArrayList<Integer> walkRsrpValues = new ArrayList<>();
    private final ArrayList<Integer> walkRsrqValues = new ArrayList<>();
    private final ArrayList<Integer> walkSinrValues = new ArrayList<>();
    private final Set<String> walkCells = new HashSet<>();
    private ToneGenerator toneGenerator;
    private boolean walkMode;
    private int walkWindowSamples;
    private int walkWindowSuccesses;
    private int walkRecordNumber;
    private double lastWalkScore = -1;
    private long walkSegmentStartElapsed;
    private long nextBeepDelayMs = 900L;
    private boolean beepRunning;
    private Radio lastRadio = new Radio();
    private boolean icmpUnavailable;
    private String latencyMode = "ICMP Echo RTT";

    private EditText pointNameInput;
    private TextView statusView;
    private TextView liveView;
    private LinearLayout pointsContainer;
    private Button startButton;
    private Button stopButton;
    private Button walkButton;
    private TextView walkScoreView;
    private LinearLayout walkPointsContainer;
    private SharedPreferences preferences;

    private boolean testing;
    private boolean sampleInFlight;
    private long testStartElapsed;
    private int sampleCount;
    private int successfulPings;
    private long testGeneration;

    private final Runnable sampleRunnable = new Runnable() {
        @Override
        public void run() {
            if (!testing && !walkMode) return;
            if (testing && SystemClock.elapsedRealtime() - testStartElapsed >=
                    TEST_DURATION_SECONDS * 1000L) {
                finishTest();
                return;
            }
            if (!sampleInFlight) collectSample(testGeneration);
            if (testing) updateProgress();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        buildUi();
        loadPoints();
        renderPoints();
        loadWalkPoints();
        renderWalkPoints();
        updatePermissionStatus();
    }

    @Override
    protected void onDestroy() {
        testing = false;
        testGeneration++;
        handler.removeCallbacks(sampleRunnable);
        worker.shutdownNow();
        stopWalkMode();
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(16, 24, 32));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(24));
        scroll.addView(root);

        TextView title = text("سنجش کیفیت اتصال LTE", 23, 0xFF03DAC5, true);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView intro = text(
                "هر نقطه را ۲ دقیقه آزمایش کن. نتایج ذخیره می‌شوند و می‌توانی همان نقطه را دوباره آزمایش کنی تا اطلاعات قبلی آن به‌روزرسانی شود.",
                14, Color.LTGRAY, false);
        intro.setPadding(0, dp(10), 0, dp(16));
        root.addView(intro);

        pointNameInput = new EditText(this);
        pointNameInput.setSingleLine(true);
        pointNameInput.setHint("نام نقطه؛ مثلاً کنار پنجره اتاق");
        pointNameInput.setTextColor(Color.WHITE);
        pointNameInput.setHintTextColor(0xFFAAAAAA);
        pointNameInput.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0xFF03DAC5));
        root.addView(pointNameInput, matchWrap());

        startButton = button("شروع آزمایش ۲ دقیقه‌ای", 0xFF008577);
        startButton.setOnClickListener(v -> requestStart());
        root.addView(startButton, matchWrap());

        stopButton = button("توقف و ذخیره نتیجه فعلی", 0xFF8E3434);
        stopButton.setEnabled(false);
        stopButton.setOnClickListener(v -> finishTest());
        root.addView(stopButton, matchWrap());

        walkButton = button("شروع راهنمای صوتی بهترین نقطه", 0xFF1565C0);
        walkButton.setOnClickListener(v -> {
            if (walkMode) stopWalkMode();
            else requestWalkMode();
        });
        root.addView(walkButton, matchWrap());

        walkScoreView = text("راهنمای صوتی خاموش است.", 14, Color.WHITE, false);
        walkScoreView.setBackgroundColor(0xFF1B303A);
        walkScoreView.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.addView(walkScoreView, matchWrap());

        TextView walkListTitle = text("۲۰ مکان برتر ثبت‌شده در راهنمای صوتی", 18, 0xFFFF9800, true);
        walkListTitle.setPadding(0, dp(16), 0, dp(8));
        root.addView(walkListTitle);
        walkPointsContainer = new LinearLayout(this);
        walkPointsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(walkPointsContainer, matchWrap());

        statusView = text("وضعیت: آماده", 15, 0xFFFFCA28, true);
        statusView.setPadding(0, dp(14), 0, dp(8));
        root.addView(statusView);

        liveView = text("هنوز آزمایشی انجام نشده است.", 14, Color.WHITE, false);
        liveView.setBackgroundColor(0xFF1B303A);
        liveView.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.addView(liveView, matchWrap());

        TextView listTitle = text("نقاط ذخیره‌شده (حداکثر ۲۰ نقطه)", 19,
                0xFFFF9800, true);
        listTitle.setPadding(0, dp(22), 0, dp(10));
        root.addView(listTitle);

        pointsContainer = new LinearLayout(this);
        pointsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(pointsContainer, matchWrap());

        setContentView(scroll);
    }

    private void requestStart() {
        if (testing) return;
        if (!hasRequiredPermissions()) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.READ_PHONE_STATE
            }, PERMISSION_REQUEST);
            return;
        }

        LocationManager location = (LocationManager) getSystemService(
                Context.LOCATION_SERVICE);
        boolean locationEnabled = location != null &&
                (location.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                 location.isProviderEnabled(LocationManager.NETWORK_PROVIDER));
        if (!locationEnabled) {
            new AlertDialog.Builder(this)
                    .setTitle("موقعیت مکانی خاموش است")
                    .setMessage("برای دریافت اطلاعات دقیق سلول LTE، سرویس Location گوشی را روشن کن.")
                    .setPositiveButton("متوجه شدم", null)
                    .show();
            return;
        }

        String name = pointNameInput.getText().toString().trim();
        if (name.isEmpty()) {
            pointNameInput.setError("نام نقطه را وارد کن");
            return;
        }
        if (findPoint(name) < 0 && points.size() >= MAX_POINTS) {
            Toast.makeText(this, "ظرفیت ۲۰ نقطه تکمیل است؛ یک نقطه را حذف کن.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        latencies.clear();
        rsrpValues.clear();
        rsrqValues.clear();
        sinrValues.clear();
        cellIds.clear();
        lastRadio = new Radio();
        icmpUnavailable = false;
        latencyMode = "ICMP Echo RTT";
        sampleCount = 0;
        successfulPings = 0;
        sampleInFlight = false;
        testStartElapsed = SystemClock.elapsedRealtime();
        testing = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        testGeneration++;
        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        pointNameInput.setEnabled(false);
        statusView.setText("در حال آزمایش: " + name);
        liveView.setText("در حال جمع‌آوری داده‌های پینگ و سیگنال LTE...");
        handler.removeCallbacks(sampleRunnable);
        collectSample(testGeneration);
        handler.postDelayed(sampleRunnable, 1000L);
    }

    private void requestWalkMode() {
        if (testing || walkMode) return;
        if (!hasRequiredPermissions()) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.READ_PHONE_STATE
            }, WALK_PERMISSION_REQUEST);
            return;
        }
        LocationManager location = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        boolean enabled = location != null &&
                (location.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                 location.isProviderEnabled(LocationManager.NETWORK_PROVIDER));
        if (!enabled) {
            new AlertDialog.Builder(this).setTitle("موقعیت مکانی خاموش است")
                    .setMessage("برای خواندن اطلاعات LTE، سرویس Location را روشن کن.")
                    .setPositiveButton("متوجه شدم", null).show();
            return;
        }
        clearWalkSegment();
        icmpUnavailable = false;
        latencyMode = "ICMP Echo RTT";
        walkRecordNumber = 0;
        lastWalkScore = -1;
        sampleInFlight = false;
        walkMode = true;
        testGeneration++;
        walkSegmentStartElapsed = SystemClock.elapsedRealtime();
        try {
            toneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
        } catch (Exception ignored) {
            toneGenerator = null;
        }
        walkButton.setText("توقف راهنمای صوتی");
        statusView.setText("راهنمای صوتی فعال است؛ هر ۳۰ ثانیه نتیجه مکان فعلی ثبت می‌شود.");
        walkScoreView.setText("در حال اندازه‌گیری؛ صدای رسانه گوشی را برای شنیدن واضح تنظیم کن.");
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        handler.removeCallbacks(sampleRunnable);
        collectSample(testGeneration);
        handler.postDelayed(sampleRunnable, 1000L);
    }

    private void stopWalkMode() {
        if (!walkMode && toneGenerator == null) return;
        walkMode = false;
        beepRunning = false;
        handler.removeCallbacks(sampleRunnable);
        handler.removeCallbacks(beepRunnable);
        if (toneGenerator != null) {
            toneGenerator.stopTone();
            toneGenerator.release();
            toneGenerator = null;
        }
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (walkButton != null) walkButton.setText("شروع راهنمای صوتی بهترین نقطه");
        if (walkScoreView != null)
            walkScoreView.setText("راهنما متوقف شد. " + walkPoints.size() +
                    " مکان در فهرست ذخیره شده است.");
        if (statusView != null) statusView.setText("راهنمای صوتی متوقف شد.");
    }

    private void clearWalkSegment() {
        walkLatencies.clear();
        walkRsrpValues.clear();
        walkRsrqValues.clear();
        walkSinrValues.clear();
        walkCells.clear();
        walkWindowSamples = 0;
        walkWindowSuccesses = 0;
    }

    private Point buildWalkPoint() {
        Point p = new Point();
        p.name = "مکان " + (walkRecordNumber + 1);
        p.testedAt = System.currentTimeMillis();
        p.latencyMode = latencyMode;
        p.samples = walkWindowSamples;
        p.successes = walkWindowSuccesses;
        p.latencyAvg = avg(walkLatencies);
        p.latencyMin = min(walkLatencies);
        p.latencyMax = max(walkLatencies);
        p.latencyMedian = percentile(walkLatencies, 50);
        p.latencyP95 = percentile(walkLatencies, 95);
        p.jitter = jitter(walkLatencies);
        p.loss = walkWindowSamples == 0 ? 100 :
                100.0 * (walkWindowSamples - walkWindowSuccesses) / walkWindowSamples;
        p.rsrp = avgInt(walkRsrpValues);
        p.rsrq = avgInt(walkRsrqValues);
        p.sinr = avgInt(walkSinrValues);
        p.cellCount = walkCells.size();
        p.cellChanges = Math.max(0, walkCells.size() - 1);
        p.band = lastRadio.band;
        p.pci = lastRadio.pci;
        p.cellId = lastRadio.cellId;
        p.earfcn = lastRadio.earfcn;
        p.score = score(p);
        return p;
    }

    private void recordWalkSample(double ping, Radio radio) {
        walkWindowSamples++;
        if (ping >= 0) {
            walkWindowSuccesses++;
            walkLatencies.add(ping);
        }
        if (radio.rsrp != Integer.MIN_VALUE) walkRsrpValues.add(radio.rsrp);
        if (radio.rsrq != Integer.MIN_VALUE) walkRsrqValues.add(radio.rsrq);
        if (radio.sinr != Integer.MIN_VALUE) walkSinrValues.add(radio.sinr);
        if (!radio.cellId.isEmpty())
            walkCells.add(radio.cellId + ":" + radio.earfcn + ":" + radio.pci);
        lastRadio = radio;

        Point current = buildWalkPoint();
        lastWalkScore = current.score;
        updateDetectorSound(current.score);

        long elapsed = SystemClock.elapsedRealtime() - walkSegmentStartElapsed;
        long remaining = Math.max(0, (WALK_SEGMENT_MS - elapsed + 999) / 1000);
        walkScoreView.setText("امتیاز زنده: " + format(current.score) + " از ۱۰۰" +
                "\nثبت خودکار مکان بعدی تا: " + remaining + " ثانیه" +
                "\nنمونه‌های این بازه: " + walkWindowSamples +
                "\nمیانگین پینگ RTT: " + format(current.latencyAvg) + " ms | Jitter: " +
                format(current.jitter) + " ms | افت: " + format(current.loss) + "%" +
                "\nباند و فرکانس: " + bandFrequency(current.band) +
                "\nRSRP: " + formatInt(current.rsrp) + " dBm | RSRQ: " +
                formatInt(current.rsrq) + " dB | SINR: " + formatInt(current.sinr) + " dB" +
                "\nتعداد مکان‌های ثبت‌شده: " + walkPoints.size() + " از ۲۰");

        if (elapsed >= WALK_SEGMENT_MS) {
            saveWalkLocation(current);
            clearWalkSegment();
            walkSegmentStartElapsed = SystemClock.elapsedRealtime();
        }
    }

    private void saveWalkLocation(Point point) {
        if (point.samples < 5) {
            Toast.makeText(this, "برای ثبت مکان، نمونه کافی در ۳۰ ثانیه جمع‌آوری نشد.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        walkRecordNumber++;
        point.name = "مکان " + walkRecordNumber;
        for (Point saved : walkPoints) saved.newestWalkPoint = false;
        point.newestWalkPoint = true;
        walkPoints.add(point);
        Collections.sort(walkPoints, (a, b) -> Double.compare(b.score, a.score));
        while (walkPoints.size() > MAX_POINTS) walkPoints.remove(walkPoints.size() - 1);
        saveWalkPoints();
        renderWalkPoints();
        int position = walkPoints.indexOf(point);
        if (position < 0) {
            Toast.makeText(this, "این مکان ثبت شدنی نبود؛ امتیازش وارد ۲۰ مکان برتر نشد.",
                    Toast.LENGTH_SHORT).show();
        } else if (position == 0) {
            Toast.makeText(this, "رکورد جدید؛ این مکان رتبه اول شد!", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "مکان ثبت شد؛ رتبه " + (position + 1) + " از " +
                    walkPoints.size(), Toast.LENGTH_SHORT).show();
        }
    }

    private void updateDetectorSound(double score) {
        if (!walkMode || toneGenerator == null) return;
        nextBeepDelayMs = score >= 85 ? 105 : score >= 70 ? 180 :
                score >= 55 ? 300 : score >= 40 ? 500 : 900;
        if (!beepRunning) {
            beepRunning = true;
            handler.removeCallbacks(beepRunnable);
            handler.post(beepRunnable);
        }
    }

    private final Runnable beepRunnable = new Runnable() {
        @Override
        public void run() {
            if (!walkMode || toneGenerator == null) {
                beepRunning = false;
                return;
            }
            toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, 85);
            handler.postDelayed(this, nextBeepDelayMs);
        }
    };

    private void renderWalkPoints() {
        if (walkPointsContainer == null) return;
        walkPointsContainer.removeAllViews();
        if (walkPoints.isEmpty()) {
            walkPointsContainer.addView(text("هنوز مکانی ثبت نشده است.", 13, Color.LTGRAY, false));
            return;
        }
        ArrayList<Point> sorted = new ArrayList<>(walkPoints);
        Collections.sort(sorted, (a, b) -> Double.compare(b.score, a.score));
        for (int i = 0; i < sorted.size(); i++) {
            Point point = sorted.get(i);
            int rank = i + 1;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackgroundColor(rank == 1 ? 0xFF174D32 : 0xFF542B2B);
            LinearLayout.LayoutParams params = matchWrap();
            params.bottomMargin = dp(7);
            walkPointsContainer.addView(card, params);
            String pointLabel = (rank == 1 ? "رتبه ۱ - بهترین مکان" : "رتبه " + rank) +
                    " | " + point.name + (point.newestWalkPoint ? "  ★ جدیدترین ثبت" : "");
            TextView details = text(pointLabel +
                    "\nامتیاز کیفیت: " + format(point.score) +
                    " از ۱۰۰\nRSRP: " + formatInt(point.rsrp) + " dBm | RSRQ: " +
                    formatInt(point.rsrq) + " dB | SINR: " + formatInt(point.sinr) +
                    " dB\nمیانگین پینگ RTT: " + format(point.latencyAvg) +
                    " ms | Jitter: " + format(point.jitter) + " ms | افت: " +
                    format(point.loss) + "%\nزمان ثبت: " +
                    new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                            .format(new java.util.Date(point.testedAt)),
                    13, Color.WHITE, rank == 1);
            card.addView(details);
        }
    }

    private void loadWalkPoints() {
        try {
            JSONArray array = new JSONArray(preferences.getString(KEY_WALK_POINTS, "[]"));
            for (int i = 0; i < array.length() && i < MAX_POINTS; i++) {
                JSONObject o = array.getJSONObject(i);
                Point p = new Point();
                p.name = o.optString("name", "");
                p.testedAt = o.optLong("testedAt");
                p.latencyMode = o.optString("latencyMode", "ICMP Echo RTT");
                if ("TCP Connect".equals(p.latencyMode)) continue;
                p.samples = o.optInt("samples");
                p.successes = o.optInt("successes");
                p.latencyAvg = o.optDouble("latencyAvg", -1);
                p.latencyMin = o.optDouble("latencyMin", -1);
                p.latencyMax = o.optDouble("latencyMax", -1);
                p.latencyMedian = o.optDouble("latencyMedian", -1);
                p.latencyP95 = o.optDouble("latencyP95", -1);
                p.jitter = o.optDouble("jitter", -1);
                p.loss = o.optDouble("loss", 100);
                p.rsrp = o.optInt("rsrp", Integer.MIN_VALUE);
                p.rsrq = o.optInt("rsrq", Integer.MIN_VALUE);
                p.sinr = o.optInt("sinr", Integer.MIN_VALUE);
                p.cellChanges = o.optInt("cellChanges");
                p.cellCount = o.optInt("cellCount");
                p.band = o.optString("band", "نامشخص");
                p.pci = o.optInt("pci", -1);
                p.cellId = o.optString("cellId", "");
                p.earfcn = o.optInt("earfcn", -1);
                p.newestWalkPoint = o.optBoolean("newestWalkPoint", false);
                p.score = score(p);
                if (!p.name.isEmpty()) walkPoints.add(p);
            }
            Collections.sort(walkPoints, (a, b) -> Double.compare(b.score, a.score));
        } catch (Exception ignored) {
        }
    }

    private void saveWalkPoints() {
        JSONArray array = new JSONArray();
        for (Point p : walkPoints) {
            JSONObject o = new JSONObject();
            try {
                o.put("name", p.name);
                o.put("testedAt", p.testedAt);
                o.put("latencyMode", p.latencyMode);
                o.put("samples", p.samples);
                o.put("successes", p.successes);
                o.put("latencyAvg", p.latencyAvg);
                o.put("latencyMin", p.latencyMin);
                o.put("latencyMax", p.latencyMax);
                o.put("latencyMedian", p.latencyMedian);
                o.put("latencyP95", p.latencyP95);
                o.put("jitter", p.jitter);
                o.put("loss", p.loss);
                o.put("rsrp", p.rsrp);
                o.put("rsrq", p.rsrq);
                o.put("sinr", p.sinr);
                o.put("cellChanges", p.cellChanges);
                o.put("cellCount", p.cellCount);
                o.put("band", p.band);
                o.put("pci", p.pci);
                o.put("cellId", p.cellId);
                o.put("earfcn", p.earfcn);
                o.put("newestWalkPoint", p.newestWalkPoint);
                array.put(o);
            } catch (Exception ignored) {
            }
        }
        preferences.edit().putString(KEY_WALK_POINTS, array.toString()).apply();
    }

    private boolean hasRequiredPermissions() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == WALK_PERMISSION_REQUEST) {
            if (hasRequiredPermissions()) requestWalkMode();
            else Toast.makeText(this, "برای راهنمای صوتی، مجوز موقعیت مکانی و تلفن لازم است.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode != PERMISSION_REQUEST) return;
        if (hasRequiredPermissions()) {
            requestStart();
        } else {
            Toast.makeText(this,
                    "برای خواندن اطلاعات سلول LTE، مجوز موقعیت مکانی و تلفن لازم است.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void collectSample(long generation) {
        if ((!testing && !walkMode) || sampleInFlight) return;
        sampleInFlight = true;
        worker.execute(() -> {
            double ping = pingOnce();
            Radio radio = readRadio();
            handler.post(() -> {
                if ((!testing && !walkMode) || generation != testGeneration) return;
                sampleInFlight = false;
                if (walkMode) {
                    recordWalkSample(ping, radio);
                    return;
                }
                lastRadio = radio;
                sampleCount++;
                if (ping >= 0) {
                    successfulPings++;
                    latencies.add(ping);
                }
                if (radio.rsrp != Integer.MIN_VALUE) rsrpValues.add(radio.rsrp);
                if (radio.rsrq != Integer.MIN_VALUE) rsrqValues.add(radio.rsrq);
                if (radio.sinr != Integer.MIN_VALUE) sinrValues.add(radio.sinr);
                if (!radio.cellId.isEmpty())
                    cellIds.add(radio.cellId + ":" + radio.earfcn + ":" + radio.pci);
                updateProgress();
            });
        });
    }

    private double pingOnce() {
        if (icmpUnavailable) return -1;
        Process process = null;
        try {
            process = new ProcessBuilder(
                    "su", "-c",
                    "/system/bin/ping -n -c 1 -W 1 -s 32 " + PING_HOST)
                    .redirectErrorStream(true).start();
            if (!process.waitFor(1800L, TimeUnit.MILLISECONDS)) {
                icmpUnavailable = true;
                latencyMode = "ICMP unavailable";
                process.destroy();
                return -1;
            }

            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null)
                    output.append(line).append('\n');
            }

            String response = output.toString();
            String lower = response.toLowerCase(Locale.US);
            if (lower.contains("operation not permitted") ||
                    lower.contains("permission denied") ||
                    lower.contains("not found") ||
                    lower.contains("no such file") ||
                    lower.contains("su:")) {
                icmpUnavailable = true;
                latencyMode = "ICMP unavailable";
                return -1;
            }

            Matcher matcher = Pattern.compile(
                    "time([=<])([0-9]+(?:\\.[0-9]+)?)\\s*ms",
                    Pattern.CASE_INSENSITIVE).matcher(response);
            if (matcher.find()) {
                latencyMode = "ICMP Echo RTT";
                double value = Double.parseDouble(matcher.group(2));
                return "<".equals(matcher.group(1)) ? value / 2.0 : value;
            }
        } catch (java.io.IOException ignored) {
            icmpUnavailable = true;
            latencyMode = "ICMP unavailable";
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            if (process != null) process.destroy();
        }
        return -1;
    }

    private Radio readRadio() {
        Radio result = new Radio();
        try {
            TelephonyManager manager =
                    (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (manager == null) return result;
            java.util.List<CellInfo> cells = manager.getAllCellInfo();
            if (cells == null) return result;

            CellInfoLte best = null;
            for (CellInfo info : cells) {
                if (!(info instanceof CellInfoLte)) continue;
                CellInfoLte lte = (CellInfoLte) info;
                if (best == null || (lte.isRegistered() && !best.isRegistered()) ||
                        (lte.isRegistered() == best.isRegistered() &&
                         lte.getCellSignalStrength().getDbm() >
                         best.getCellSignalStrength().getDbm())) {
                    best = lte;
                }
            }
            if (best == null) return result;

            CellSignalStrengthLte signal = best.getCellSignalStrength();
            CellIdentityLte identity = best.getCellIdentity();
            result.rsrp = valid(signal.getRsrp());
            result.rsrq = valid(signal.getRsrq());
            result.sinr = valid(signal.getRssnr());
            int earfcn = identity.getEarfcn();
            result.earfcn = earfcn == Integer.MAX_VALUE ? -1 : earfcn;
            result.band = bandForEarfcn(result.earfcn);
            int pci = identity.getPci();
            result.pci = pci == Integer.MAX_VALUE ? -1 : pci;
            int ci = identity.getCi();
            result.cellId = ci == Integer.MAX_VALUE ? "" : String.valueOf(ci);
        } catch (SecurityException ignored) {
        } catch (Exception ignored) {
        }
        return result;
    }

    private int valid(int value) {
        return value == Integer.MAX_VALUE || value == Integer.MIN_VALUE
                ? Integer.MIN_VALUE : value;
    }

    private static String frequencyForBand(String band) {
        switch (band) {
            case "B1": return "2100 MHz";
            case "B2": return "1900 MHz";
            case "B3": return "1800 MHz";
            case "B4": return "1700 MHz";
            case "B5": return "850 MHz";
            case "B7": return "2600 MHz";
            case "B8": return "900 MHz";
            case "B12":
            case "B13":
            case "B17":
            case "B28": return "700 MHz";
            case "B18":
            case "B19":
            case "B26": return "850 MHz";
            case "B20": return "800 MHz";
            case "B25": return "1900 MHz";
            case "B30": return "2300 MHz";
            case "B38": return "2600 MHz";
            case "B40": return "2300 MHz";
            case "B41": return "2500 MHz";
            case "B42": return "3500 MHz";
            case "B43": return "3700 MHz";
            case "B48": return "3500 MHz";
            default: return "نامشخص";
        }
    }

    private static String bandFrequency(String band) {
        String frequency = frequencyForBand(band);
        return "نامشخص".equals(frequency) ? band + " — فرکانس نامشخص" :
                band + " — " + frequency;
    }

    private String bandForEarfcn(int n) {
        if (n < 0) return "نامشخص";
        if (n <= 599) return "B1";
        if (n <= 1199) return "B2";
        if (n <= 1949) return "B3";
        if (n <= 2399) return "B4";
        if (n <= 2649) return "B5";
        if (n >= 2750 && n <= 3449) return "B7";
        if (n >= 3450 && n <= 3799) return "B8";
        if (n >= 5010 && n <= 5179) return "B12";
        if (n >= 5180 && n <= 5279) return "B13";
        if (n >= 5730 && n <= 5849) return "B17";
        if (n >= 5850 && n <= 5999) return "B18";
        if (n >= 6000 && n <= 6149) return "B19";
        if (n >= 6150 && n <= 6449) return "B20";
        if (n >= 8040 && n <= 8689) return "B25";
        if (n >= 8690 && n <= 9039) return "B26";
        if (n >= 9210 && n <= 9659) return "B28";
        if (n >= 9770 && n <= 9869) return "B30";
        if (n >= 37750 && n <= 38249) return "B38";
        if (n >= 38650 && n <= 39649) return "B40";
        if (n >= 39650 && n <= 41589) return "B41";
        if (n >= 41590 && n <= 43589) return "B42";
        if (n >= 43590 && n <= 45589) return "B43";
        if (n >= 55240 && n <= 56739) return "B48";
        return "نامشخص";
    }

    private void updateProgress() {
        if (!testing) return;
        long seconds = Math.min(TEST_DURATION_SECONDS,
                (SystemClock.elapsedRealtime() - testStartElapsed) / 1000L);
        String latency = latencies.isEmpty() ? "--" :
                format(avg(latencies)) + " ms";
        statusView.setText(String.format(Locale.US,
                "آزمایش در حال انجام: %d از %d ثانیه | %d نمونه",
                seconds, TEST_DURATION_SECONDS, sampleCount));
        liveView.setText("روش سنجش پینگ: " + latencyMode +
                "\nمیانگین پینگ RTT: " + latency +
                "\n" + lossLabel(latencyMode) + " فعلی: " + lossPercent() + "%" +
                "\nRSRP: " + formatInt(avgInt(rsrpValues)) + " dBm" +
                "\nRSRQ: " + formatInt(avgInt(rsrqValues)) + " dB" +
                "\nSINR: " + formatInt(avgInt(sinrValues)) + " dB" +
                "\nباند و فرکانس: " + bandFrequency(lastRadio.band) +
                " | EARFCN: " + lastRadio.earfcn +
                "\nPCI: " + lastRadio.pci + " | Cell ID: " +
                (lastRadio.cellId.isEmpty() ? "--" : lastRadio.cellId) +
                "\nتغییر سلول: " + cellIds.size());
    }

    private static String lossLabel(String mode) {
        return "ICMP Echo RTT".equals(mode) ? "Packet loss (ICMP)" : "وضعیت ICMP";
    }

    private String lossPercent() {
        if (icmpUnavailable) return "--";
        if (sampleCount == 0) return "0.0";
        return format(100.0 * (sampleCount - successfulPings) / sampleCount);
    }

    private void finishTest() {
        if (!testing) return;
        testing = false;
        handler.removeCallbacks(sampleRunnable);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        pointNameInput.setEnabled(true);

        if (sampleCount == 0) {
            statusView.setText("آزمایش بدون نمونه پایان یافت.");
            return;
        }

        Point point = new Point();
        point.name = pointNameInput.getText().toString().trim();
        point.testedAt = System.currentTimeMillis();
        point.latencyMode = latencyMode;
        point.samples = sampleCount;
        point.successes = successfulPings;
        point.latencyAvg = avg(latencies);
        point.latencyMin = min(latencies);
        point.latencyMax = max(latencies);
        point.latencyMedian = percentile(latencies, 50);
        point.latencyP95 = percentile(latencies, 95);
        point.jitter = jitter(latencies);
        point.loss = 100.0 * (sampleCount - successfulPings) / sampleCount;
        point.rsrp = avgInt(rsrpValues);
        point.rsrq = avgInt(rsrqValues);
        point.sinr = avgInt(sinrValues);
        point.cellChanges = Math.max(0, cellIds.size() - 1);
        point.cellCount = cellIds.size();
        point.band = lastRadio.band;
        point.pci = lastRadio.pci;
        point.cellId = lastRadio.cellId;
        point.earfcn = lastRadio.earfcn;
        point.score = score(point);

        int existing = findPoint(point.name);
        if (existing >= 0) points.set(existing, point);
        else if (points.size() < MAX_POINTS) points.add(point);

        savePoints();
        renderPoints();
        statusView.setText("آزمایش تمام شد؛ نتیجه نقطه «" + point.name +
                "» ذخیره شد.");
        liveView.setText(point.summary());
    }

    private double score(Point p) {
        double latencyScore = p.successes == 0 || p.latencyAvg < 0 ? 0 :
                clamp(100.0 - p.latencyAvg * 1.25);
        double p95Score = p.successes == 0 || p.latencyP95 < 0 ? 0 :
                clamp(100.0 - p.latencyP95 * 1.25);
        double jitterScore = p.successes < 2 || p.jitter < 0 ? 0 :
                clamp(100.0 - p.jitter * 2.0);
        double lossScore = clamp(100.0 - p.loss * 2.0);
        double signalScore = p.rsrp == Integer.MIN_VALUE ? 50 :
                clamp((p.rsrp + 120.0) * 2.5);
        double cellStabilityScore = p.cellCount == 0 ? 50 :
                clamp(100.0 - p.cellChanges * 20.0);
        return latencyScore * 0.35 + p95Score * 0.20 +
                jitterScore * 0.25 + lossScore * 0.15 +
                signalScore * 0.03 + cellStabilityScore * 0.02;
    }

    private void renderPoints() {
        pointsContainer.removeAllViews();
        ArrayList<Point> sorted = new ArrayList<>(points);
        Collections.sort(sorted, (a, b) -> Double.compare(b.score, a.score));

        if (sorted.isEmpty()) {
            TextView empty = text("هنوز نقطه‌ای ثبت نشده است.", 14,
                    Color.LTGRAY, false);
            pointsContainer.addView(empty);
            return;
        }

        int rank = 1;
        for (Point point : sorted) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackgroundColor(0xFF1B303A);
            LinearLayout.LayoutParams cardParams = matchWrap();
            cardParams.bottomMargin = dp(10);
            pointsContainer.addView(card, cardParams);

            TextView details = text(rank + ". " + point.name +
                    "\nامتیاز کیفیت: " + format(point.score) + " از ۱۰۰" +
                    "\nروش تأخیر: " + point.latencyMode +
                    "\nپینگ کمینه/میانگین/بیشینه: " +
                    format(point.latencyMin) + " / " + format(point.latencyAvg) +
                    " / " + format(point.latencyMax) + " ms" +
                    "\nمیانه/P95: " +
                    format(point.latencyMedian) + " / " +
                    format(point.latencyP95) + " ms" +
                    "\nJitter: " + format(point.jitter) + " ms | " +
                    lossLabel(point.latencyMode) + ": " + format(point.loss) + "%" +
                    "\nRSRP: " + formatInt(point.rsrp) + " dBm | RSRQ: " +
                    formatInt(point.rsrq) + " dB | SINR: " +
                    formatInt(point.sinr) + " dB" +
                    "\nباند و فرکانس: " + bandFrequency(point.band) + " | EARFCN: " + point.earfcn +
                    " | PCI: " + point.pci + " | Cell ID: " +
                    (point.cellId.isEmpty() ? "--" : point.cellId) +
                    "\nتعداد نمونه: " + point.samples +
                    " | تغییر سلول: " + point.cellChanges +
                    "\nآخرین آزمایش: " + new java.text.SimpleDateFormat(
                    "yyyy/MM/dd HH:mm", Locale.getDefault())
                    .format(new java.util.Date(point.testedAt)),
                    13, Color.WHITE, false);
            card.addView(details);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            card.addView(actions);

            Button retest = smallButton("آزمایش مجدد");
            retest.setOnClickListener(v -> {
                pointNameInput.setText(point.name);
                pointNameInput.setSelection(pointNameInput.length());
                requestStart();
            });
            actions.addView(retest, new LinearLayout.LayoutParams(
                    0, dp(44), 1));

            Button rename = smallButton("تغییر نام");
            rename.setOnClickListener(v -> renamePoint(point));
            actions.addView(rename, new LinearLayout.LayoutParams(
                    0, dp(44), 1));

            Button delete = smallButton("حذف");
            delete.setOnClickListener(v -> deletePoint(point));
            actions.addView(delete, new LinearLayout.LayoutParams(
                    0, dp(44), 1));
            rank++;
        }
    }

    private void renamePoint(Point point) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(point.name);
        input.setSelection(input.length());
        new AlertDialog.Builder(this)
                .setTitle("تغییر نام نقطه")
                .setView(input)
                .setNegativeButton("انصراف", null)
                .setPositiveButton("ذخیره", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    int duplicate = findPoint(name);
                    if (duplicate >= 0 && points.get(duplicate) != point) {
                        Toast.makeText(this, "این نام قبلاً استفاده شده است.",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    point.name = name;
                    savePoints();
                    renderPoints();
                }).show();
    }

    private void deletePoint(Point point) {
        new AlertDialog.Builder(this)
                .setTitle("حذف نقطه")
                .setMessage("نتایج «" + point.name + "» حذف شود؟")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("حذف", (dialog, which) -> {
                    points.remove(point);
                    savePoints();
                    renderPoints();
                }).show();
    }

    private int findPoint(String name) {
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).name.equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    private void loadPoints() {
        try {
            JSONArray array = new JSONArray(
                    preferences.getString(KEY_POINTS, "[]"));
            for (int i = 0; i < array.length() && i < MAX_POINTS; i++) {
                JSONObject o = array.getJSONObject(i);
                Point p = new Point();
                p.name = o.optString("name", "");
                p.testedAt = o.optLong("testedAt");
                p.latencyMode = o.optString("latencyMode", "ICMP Echo RTT");
                if ("TCP Connect".equals(p.latencyMode)) continue;
                p.samples = o.optInt("samples");
                p.successes = o.optInt("successes");
                p.latencyAvg = o.optDouble("latencyAvg", -1);
                p.latencyMin = o.optDouble("latencyMin", -1);
                p.latencyMax = o.optDouble("latencyMax", -1);
                p.latencyMedian = o.optDouble("latencyMedian", -1);
                p.latencyP95 = o.optDouble("latencyP95", -1);
                p.jitter = o.optDouble("jitter", -1);
                p.loss = o.optDouble("loss", 100);
                p.rsrp = o.optInt("rsrp", Integer.MIN_VALUE);
                p.rsrq = o.optInt("rsrq", Integer.MIN_VALUE);
                p.sinr = o.optInt("sinr", Integer.MIN_VALUE);
                p.cellChanges = o.optInt("cellChanges");
                p.cellCount = o.optInt("cellCount");
                p.band = o.optString("band", "نامشخص");
                p.pci = o.optInt("pci", -1);
                p.cellId = o.optString("cellId", "");
                p.earfcn = o.optInt("earfcn", -1);
                p.score = score(p);
                if (!p.name.isEmpty()) points.add(p);
            }
        } catch (Exception ignored) {
        }
    }

    private void savePoints() {
        JSONArray array = new JSONArray();
        for (Point p : points) {
            JSONObject o = new JSONObject();
            try {
                o.put("name", p.name);
                o.put("testedAt", p.testedAt);
                o.put("latencyMode", p.latencyMode);
                o.put("samples", p.samples);
                o.put("successes", p.successes);
                o.put("latencyAvg", p.latencyAvg);
                o.put("latencyMin", p.latencyMin);
                o.put("latencyMax", p.latencyMax);
                o.put("latencyMedian", p.latencyMedian);
                o.put("latencyP95", p.latencyP95);
                o.put("jitter", p.jitter);
                o.put("loss", p.loss);
                o.put("rsrp", p.rsrp);
                o.put("rsrq", p.rsrq);
                o.put("sinr", p.sinr);
                o.put("cellChanges", p.cellChanges);
                o.put("cellCount", p.cellCount);
                o.put("band", p.band);
                o.put("pci", p.pci);
                o.put("cellId", p.cellId);
                o.put("earfcn", p.earfcn);
                array.put(o);
            } catch (Exception ignored) {
            }
        }
        preferences.edit().putString(KEY_POINTS, array.toString()).apply();
    }

    private void updatePermissionStatus() {
        if (!hasRequiredPermissions()) {
            statusView.setText("برای شروع، مجوز موقعیت مکانی و تلفن لازم است.");
        } else {
            statusView.setText("وضعیت: آماده");
        }
    }

    private double avg(ArrayList<Double> values) {
        if (values.isEmpty()) return -1;
        double total = 0;
        for (double value : values) total += value;
        return total / values.size();
    }

    private double min(ArrayList<Double> values) {
        if (values.isEmpty()) return -1;
        double result = Double.MAX_VALUE;
        for (double value : values) result = Math.min(result, value);
        return result;
    }

    private double max(ArrayList<Double> values) {
        if (values.isEmpty()) return -1;
        double result = -1;
        for (double value : values) result = Math.max(result, value);
        return result;
    }

    private double percentile(ArrayList<Double> values, int percentile) {
        if (values.isEmpty()) return -1;
        ArrayList<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private double jitter(ArrayList<Double> values) {
        if (values.size() < 2) return -1;
        double total = 0;
        for (int i = 1; i < values.size(); i++)
            total += Math.abs(values.get(i) - values.get(i - 1));
        return total / (values.size() - 1);
    }

    private int avgInt(ArrayList<Integer> values) {
        if (values.isEmpty()) return Integer.MIN_VALUE;
        long total = 0;
        for (int value : values) total += value;
        return (int) Math.round((double) total / values.size());
    }

    private double clamp(double value) {
        return Math.max(0, Math.min(100, value));
    }

    private String format(double value) {
        return value < 0 ? "--" : String.format(Locale.US, "%.1f", value);
    }

    private String formatInt(int value) {
        return value == Integer.MIN_VALUE ? "--" : String.valueOf(value);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(null, android.graphics.Typeface.BOLD);
        return view;
    }

    private Button button(String label, int color) {
        Button view = new Button(this);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(color));
        return view;
    }

    private Button smallButton(String label) {
        Button view = button(label, 0xFF31505E);
        view.setTextSize(11);
        view.setPadding(dp(2), 0, dp(2), 0);
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static class Radio {
        int rsrp = Integer.MIN_VALUE;
        int rsrq = Integer.MIN_VALUE;
        int sinr = Integer.MIN_VALUE;
        int earfcn = -1;
        int pci = -1;
        String cellId = "";
        String band = "نامشخص";
    }

    private static class Point {
        String name = "";
        long testedAt;
        String latencyMode = "ICMP Echo RTT";
        int samples;
        int successes;
        double latencyAvg = -1;
        double latencyMin = -1;
        double latencyMax = -1;
        double latencyMedian = -1;
        double latencyP95 = -1;
        double jitter = -1;
        double loss = 100;
        int rsrp = Integer.MIN_VALUE;
        int rsrq = Integer.MIN_VALUE;
        int sinr = Integer.MIN_VALUE;
        int cellChanges;
        int cellCount;
        String band = "نامشخص";
        int pci = -1;
        String cellId = "";
        int earfcn = -1;
        double score;
        boolean newestWalkPoint;

        String summary() {
            return "روش سنجش پینگ: " + latencyMode +
                    "\nمیانگین پینگ RTT: " + fmt(latencyAvg) + " ms" +
                    "\nکمینه/بیشینه پینگ: " + fmt(latencyMin) + " / " +
                    fmt(latencyMax) + " ms" +
                    "\nJitter: " + fmt(jitter) + " ms" +
                    "\n" + lossLabel(latencyMode) + ": " + fmt(loss) + "%" +
                    "\nباند و فرکانس: " + bandFrequency(band) + " | EARFCN: " + earfcn +
                    " | PCI: " + pci + " | Cell ID: " +
                    (cellId.isEmpty() ? "--" : cellId) +
                    "\nRSRP / RSRQ / SINR: " + val(rsrp) + " / " +
                    val(rsrq) + " / " + val(sinr) +
                    "\nامتیاز کیفیت: " + fmt(score) + " از ۱۰۰";
        }

        private static String fmt(double value) {
            return value < 0 ? "--" : String.format(Locale.US, "%.1f", value);
        }

        private static String val(int value) {
            return value == Integer.MIN_VALUE ? "--" : String.valueOf(value);
        }
    }
}
