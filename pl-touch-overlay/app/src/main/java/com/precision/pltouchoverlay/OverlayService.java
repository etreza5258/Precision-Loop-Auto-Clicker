package com.precision.pltouchoverlay;

import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.IBinder;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class OverlayService extends Service {
    private WindowManager wm;
    private TextView button, stopButton, clockView;
    private WindowManager.LayoutParams params, stopParams, clockParams;
    private float downX, downY, clockDownX, clockDownY;
    private int startX, startY, clockStartX, clockStartY;
    private volatile boolean busy, cancelled, nativeReady, commandSent;
    private volatile Process activeProcess;
    private volatile OutputStreamWriter scheduleWriter;
    private long scheduledTargetMs, scheduledDeadlineNs;
    private int scheduledCount, scheduledIntervalMs;
    private final Handler ui = new Handler();
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private final Runnable clockTask = new Runnable() {
        @Override public void run() {
            if (clockView != null) clockView.setText(clockFormat.format(new Date(System.currentTimeMillis())));
            ui.postDelayed(this, 50);
        }
    };
    private Runnable countdownTask;

    @Override public void onCreate() {
        super.onCreate();
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            android.app.NotificationChannel channel = new android.app.NotificationChannel(
                "pl_touch_overlay", "PL Touch Overlay", android.app.NotificationManager.IMPORTANCE_MIN);
            ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .createNotificationChannel(channel);
            android.app.Notification notification = new android.app.Notification.Builder(this, "pl_touch_overlay")
                .setContentTitle("PL Touch فعال است").setContentText("ورودی لمسی مجازی آماده است")
                .setSmallIcon(android.R.drawable.ic_menu_compass).setOngoing(true).build();
            startForeground(501, notification);
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        button = makeButton("PL\nانتخاب محل", 0xDD1565C0);
        params = new WindowManager.LayoutParams(72, 72,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = 24; params.y = 220;
        wm.addView(button, params);

        clockView = makeButton("00:00:00.000", 0xDD263238);
        clockView.setTextSize(17);
        clockView.setSingleLine(true);
        clockView.setIncludeFontPadding(false);
        clockView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        clockParams = new WindowManager.LayoutParams(250, 52,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        clockParams.gravity = Gravity.TOP | Gravity.LEFT;
        clockParams.x = 12; clockParams.y = 120;
        wm.addView(clockView, clockParams);
        clockView.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                clockDownX = e.getRawX(); clockDownY = e.getRawY();
                clockStartX = clockParams.x; clockStartY = clockParams.y;
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                clockParams.x = Math.max(0, Math.min(dm.widthPixels - 250, clockStartX + (int)(e.getRawX() - clockDownX)));
                clockParams.y = Math.max(0, Math.min(dm.heightPixels - 48, clockStartY + (int)(e.getRawY() - clockDownY)));
                try { wm.updateViewLayout(clockView, clockParams); } catch (Exception ignored) {}
                return true;
            }
            return e.getAction() == MotionEvent.ACTION_UP;
        });
        clockTask.run();

        stopButton = makeButton("توقف", 0xEEB71C1C);
        stopParams = new WindowManager.LayoutParams(76, 52,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        stopParams.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        stopParams.x = 18; stopParams.y = 70;
        wm.addView(stopButton, stopParams);
        stopButton.setOnClickListener(v -> stopNow());

        button.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                downX = e.getRawX(); downY = e.getRawY();
                startX = params.x; startY = params.y;
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (Math.abs(dx) + Math.abs(dy) < 12 && !busy) sendImmediateTap();
                else if (Math.abs(dx) + Math.abs(dy) >= 12) moveButton(dx, dy);
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (Math.abs(dx) + Math.abs(dy) >= 12) moveButton(dx, dy);
                return true;
            }
            return false;
        });
    }

    private TextView makeButton(String text, int color) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextColor(Color.WHITE); view.setTextSize(12);
        view.setTypeface(Typeface.DEFAULT_BOLD); view.setGravity(Gravity.CENTER);
        view.setBackgroundColor(color);
        return view;
    }

    private void moveButton(float dx, float dy) {
        params.x = Math.max(0, Math.min(468, startX + (int) dx));
        params.y = Math.max(0, Math.min(888, startY + (int) dy));
        try { wm.updateViewLayout(button, params); } catch (Exception ignored) {}
    }

    private int[] targetPoint() {
        int[] location = new int[2];
        button.getLocationOnScreen(location);
        return new int[]{Math.max(0, Math.min(539, location[0] + button.getWidth() / 2)),
            Math.max(0, Math.min(959, location[1] + button.getHeight() / 2))};
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("target_ms") && !busy) {
            scheduledTargetMs = intent.getLongExtra("target_ms", 0);
            scheduledCount = intent.getIntExtra("count", 1);
            scheduledIntervalMs = intent.getIntExtra("interval_ms", 200);
            busy = true; cancelled = false; nativeReady = false; commandSent = false;
            showCountdown(scheduledTargetMs);
            new Thread(this::prepareSchedule, "PLTouchPrepare").start();
        }
        return START_STICKY;
    }

    private void showCountdown(long targetMs) {
        if (countdownTask != null) ui.removeCallbacks(countdownTask);
        countdownTask = new Runnable() {
            @Override public void run() {
                if (button == null || !busy || cancelled || commandSent) return;
                long left = targetMs - System.currentTimeMillis();
                if (nativeReady && left <= 500) {
                    button.setText("در حال\\nارسال لمس");
                    sendScheduledCommand();
                } else if (left > 0) {
                    long tenths = (left + 99) / 100;
                    String countdown = String.format(java.util.Locale.US, "%02d:%02d.%d\\\\nجابجایی آزاد",
                        (tenths / 10) / 60, (tenths / 10) % 60, tenths % 10);
                    if (!countdown.contentEquals(button.getText())) button.setText(countdown);
                    ui.postDelayed(this, 100);
                } else if (nativeReady) {
                    button.setText("در حال\\nارسال لمس");
                    sendScheduledCommand();
                } else {
                    if (!"آماده‌سازی روت...".contentEquals(button.getText()))
                        button.setText("آماده‌سازی روت...");
                    ui.postDelayed(this, 100);
                }
            }
        };
        ui.post(countdownTask);
    }

    private void prepareSchedule() {
        PowerManager.WakeLock lock = null;
        Process process = null;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PLTouch:Schedule");
            lock.acquire(Math.max(60000L, scheduledTargetMs - System.currentTimeMillis() + 30000L));
            String localBinary = ensureNativeBinary();
            String cmd = "exec 2>&1; cp '" + localBinary + "' /data/local/tmp/pl-touch.new && chmod 755 /data/local/tmp/pl-touch.new && mv -f /data/local/tmp/pl-touch.new /data/local/tmp/pl-touch && exec /data/local/tmp/pl-touch --width 540 --height 960 --hold-us 0 --interval-us";
            process = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            activeProcess = process;
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String ready = reader.readLine();
            if (!"READY".equals(ready)) {
                int exitCode = process.waitFor();
                throw new IOException((ready == null ? "خروجی خالی" : ready) + " (کد خروج: " + exitCode + ")");
            }
            if (cancelled) throw new IOException("STOPPED");
            StringBuilder nativeOutput = new StringBuilder();
            Thread outputReader = new Thread(() -> {
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        synchronized (nativeOutput) {
                            if (nativeOutput.length() < 1200) nativeOutput.append(line).append(" | ");
                        }
                    }
                } catch (IOException ignored) {}
            }, "PLTouchOutput");
            outputReader.start();
            scheduleWriter = new OutputStreamWriter(process.getOutputStream());
            long remainingMs = scheduledTargetMs - System.currentTimeMillis();
            scheduledDeadlineNs = System.nanoTime() + Math.max(0L, remainingMs) * 1000000L;
            nativeReady = true;
            ui.post(() -> {
                if (busy && !cancelled && scheduledTargetMs <= System.currentTimeMillis()) sendScheduledCommand();
            });
            int result = process.waitFor();
            outputReader.join(1000);
            if (cancelled) return;
            if (result != 0) {
                String detail;
                synchronized (nativeOutput) { detail = nativeOutput.toString().trim(); }
                throw new IOException("کد خروج " + result + (detail.isEmpty() ? "" : "؛ " + detail));
            }
            String detail;
            synchronized (nativeOutput) { detail = nativeOutput.toString().trim(); }
            String report = scheduledCount + " لمس مجازی انجام شد" +
                (detail.isEmpty() ? "" : "\n" + detail.replace(" | ", "\n"));
            String savedPath = saveResultFile(report);
            notifyResult(report + "\n\nفایل خروجی: " + savedPath);
        } catch (Exception e) {
            if (!cancelled) notifyResult("خطا: " + e.getMessage());
        } finally {
            scheduleWriter = null; activeProcess = null; nativeReady = false;
            if (lock != null && lock.isHeld()) lock.release();
            busy = false; cancelled = false;
            ui.post(() -> {
                setTargetPassThrough(false);
                if (countdownTask != null) ui.removeCallbacks(countdownTask);
                countdownTask = null; commandSent = false;
                if (button != null) {
                    int[] p = targetPoint();
                    button.setText("PL\n" + p[0] + "," + p[1]);
                }
            });
        }
    }

    private String ensureNativeBinary() throws IOException {
        File target = new File(getFilesDir(), "pl-touch");
        try (InputStream in = getAssets().open("pl-touch");
             FileOutputStream out = new FileOutputStream(target, false)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            out.getFD().sync();
        }
        target.setExecutable(true, false);
        return target.getAbsolutePath();
    }

    private String saveResultFile(String report) throws IOException, InterruptedException {
        String path = "/sdcard/Download/PL-Touch-result.txt";
        Process writer = Runtime.getRuntime().exec(new String[]{
            "su", "-c", "mkdir -p /sdcard/Download && cat > " + path
        });
        try (OutputStreamWriter out = new OutputStreamWriter(writer.getOutputStream(), "UTF-8")) {
            out.write(report);
            out.write("\n");
        }
        int result = writer.waitFor();
        if (result != 0) throw new IOException("ذخیره فایل خروجی ناموفق بود");
        return path;
    }

    private void sendScheduledCommand() {
        if (!busy || cancelled || commandSent || !nativeReady || scheduleWriter == null) return;
        commandSent = true;
        int[] p = targetPoint();
        setTargetPassThrough(true);
        try {
            scheduleWriter.write("AT " + scheduledDeadlineNs + " " + p[0] + " " + p[1] + " "
                + scheduledCount + " " + (scheduledIntervalMs * 1000) + "\n");
            scheduleWriter.flush();
        } catch (IOException e) {
            notifyResult("ارسال فرمان زمان‌بندی ناموفق بود");
            Process p0 = activeProcess;
            if (p0 != null) p0.destroy();
        }
    }

    private void setTargetPassThrough(boolean enabled) {
        if (button == null || wm == null) return;
        if (enabled) params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(button, params); } catch (Exception ignored) {}
        if (clockView != null && clockParams != null) {
            if (enabled) clockParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else clockParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(clockView, clockParams); } catch (Exception ignored) {}
        }
        if (stopButton != null && stopParams != null) {
            boolean stopCoversTarget = false;
            if (enabled) {
                int[] point = targetPoint();
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                int left = dm.widthPixels - stopParams.x - 76;
                int top = dm.heightPixels - stopParams.y - 52;
                stopCoversTarget = point[0] >= left && point[0] < left + 76 &&
                    point[1] >= top && point[1] < top + 52;
            }
            if (stopCoversTarget) stopParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else stopParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(stopButton, stopParams); } catch (Exception ignored) {}
        }
    }

    private void sendImmediateTap() {
        if (busy) return;
        int[] point = targetPoint();
        int x = point[0], y = point[1];
        busy = true; cancelled = false;
        setTargetPassThrough(true);
        new Thread(() -> {
            Process p = null;
            try {
                String localBinary = ensureNativeBinary();
                String cmd = "cp '" + localBinary + "' /data/local/tmp/pl-touch.new && chmod 755 /data/local/tmp/pl-touch.new && mv -f /data/local/tmp/pl-touch.new /data/local/tmp/pl-touch && printf '" + x + " " + y + "\\nquit\\n' | /data/local/tmp/pl-touch --width 540 --height 960 --hold-us 0 2>&1";
                p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                activeProcess = p;
                if (p.waitFor() != 0) throw new IOException("فرمان لمس اجرا نشد");
                if (!cancelled) notifyResult("لمس مجازی ارسال شد");
            } catch (Exception e) {
                if (!cancelled) notifyResult("خطا در اجرای لمس مجازی");
            } finally {
                activeProcess = null; busy = false; cancelled = false;
                ui.post(() -> setTargetPassThrough(false));
            }
        }, "PLTouchImmediate").start();
    }

    private void stopNow() {
        cancelled = true; busy = false; nativeReady = false;
        if (countdownTask != null) ui.removeCallbacks(countdownTask);
        countdownTask = null;
        Process p = activeProcess;
        if (p != null) {
            try { p.destroy(); } catch (Exception ignored) {}
            if (android.os.Build.VERSION.SDK_INT >= 26) try { p.destroyForcibly(); } catch (Exception ignored) {}
        }
        setTargetPassThrough(false);
        if (button != null) button.setText("PL\nمتوقف");
        Toast.makeText(this, "لمس‌ها متوقف شدند", Toast.LENGTH_SHORT).show();
    }

    private void notifyResult(String message) {
        new Handler(getMainLooper()).post(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    @Override public void onDestroy() {
        stopNow();
        ui.removeCallbacks(clockTask);
        if (wm != null) {
            if (clockView != null) try { wm.removeView(clockView); } catch (Exception ignored) {}
            if (button != null) try { wm.removeView(button); } catch (Exception ignored) {}
            if (stopButton != null) try { wm.removeView(stopButton); } catch (Exception ignored) {}
        }
        button = null; stopButton = null; clockView = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}