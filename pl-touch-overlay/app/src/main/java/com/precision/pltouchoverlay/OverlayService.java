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

public class OverlayService extends Service {
    private WindowManager wm;
    private TextView button;
    private WindowManager.LayoutParams params;
    private float downX, downY;
    private int startX, startY;
    private volatile boolean busy;
    private final Handler ui = new Handler();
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
                .setContentTitle("PL Touch فعال است")
                .setContentText("زمان‌بندی لمس و دکمه شناور آماده است")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true).build();
            startForeground(501, notification);
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        button = new TextView(this);
        button.setText("PL\nانتخاب محل");
        button.setTextColor(Color.WHITE);
        button.setTextSize(12);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundColor(0xDD1565C0);
        params = new WindowManager.LayoutParams(72, 72,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = 24;
        params.y = 220;
        wm.addView(button, params);

        button.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                downX = e.getRawX(); downY = e.getRawY();
                startX = params.x; startY = params.y;
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (Math.abs(dx) + Math.abs(dy) < 12) sendImmediateTap();
                else moveButton(dx, dy);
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

    private void moveButton(float dx, float dy) {
        params.x = startX + (int) dx;
        params.y = startY + (int) dy;
        wm.updateViewLayout(button, params);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("target_ms") && !busy) {
            long targetMs = intent.getLongExtra("target_ms", 0);
            int count = intent.getIntExtra("count", 1);
            int intervalMs = intent.getIntExtra("interval_ms", 2);
            int x = params == null ? 270 : Math.max(0, Math.min(539, params.x + 36));
            int y = params == null ? 480 : Math.max(0, Math.min(959, params.y + 36));
            busy = true;
            showCountdown(targetMs);
            new Thread(() -> runSchedule(targetMs, count, intervalMs, x, y), "PLTouchSchedule").start();
        }
        return START_STICKY;
    }

    private void showCountdown(long targetMs) {
        if (countdownTask != null) ui.removeCallbacks(countdownTask);
        countdownTask = new Runnable() {
            @Override public void run() {
                if (button == null || !busy) return;
                long left = targetMs - System.currentTimeMillis();
                if (left > 0) {
                    long tenths = (left + 99) / 100;
                    long totalSeconds = tenths / 10;
                    String time = String.format(java.util.Locale.US, "%02d:%02d.%d",
                        totalSeconds / 60, totalSeconds % 60, tenths % 10);
                    button.setText("شروع تا\n" + time);
                    button.setTextSize(10);
                    ui.postDelayed(this, 100);
                } else {
                    button.setText("در حال\nاجرا");
                    button.setTextSize(11);
                    ui.postDelayed(this, 250);
                }
            }
        };
        ui.post(countdownTask);
    }

    private void runSchedule(long targetMs, int count, int intervalMs, int x, int y) {
        PowerManager.WakeLock lock = null;
        Process process = null;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PLTouch:Schedule");
            lock.acquire(Math.max(60000L, targetMs - System.currentTimeMillis() + 30000L));

            long remainingMs = Math.max(0L, targetMs - System.currentTimeMillis());
            long monotonicTarget = System.nanoTime() + remainingMs * 1000000L;
            String bin = "/data/local/tmp/pl-touch";
            String cmd = bin + " --width 540 --height 960 --hold-us 1000 --interval-us --start-at-ns "
                + monotonicTarget;
            process = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});

            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String ready = reader.readLine();
            if (!"READY".equals(ready)) throw new IOException("ابزار uinput آماده نشد");

            OutputStreamWriter writer = new OutputStreamWriter(process.getOutputStream());
            writer.write(x + " " + y + " " + count + " " + (intervalMs * 1000) + "\nquit\n");
            writer.flush();
            if (process.waitFor() != 0) throw new IOException("اجرای ابزار با خطا متوقف شد");
            notifyResult("اجرای " + count + " لمس تمام شد");
        } catch (Exception e) {
            notifyResult("خطا در زمان‌بندی لمس: " + e.getMessage());
            if (process != null) process.destroy();
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
            busy = false;
            ui.post(() -> {
                if (countdownTask != null) ui.removeCallbacks(countdownTask);
                countdownTask = null;
                if (button != null) {
                    button.setText("PL\n" + x + "," + y);
                    button.setTextSize(12);
                }
            });
        }
    }

    private void sendImmediateTap() {
        if (busy) return;
        final int x = Math.max(0, Math.min(539, params.x + 36));
        final int y = Math.max(0, Math.min(959, params.y + 36));
        busy = true;
        new Thread(() -> {
            Process p = null;
            try {
                String bin = "/data/local/tmp/pl-touch";
                String cmd = "printf '" + x + " " + y + "\\nquit\\n' | " + bin
                    + " --width 540 --height 960 --hold-ms 5";
                p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                if (p.waitFor() != 0) throw new IOException("فرمان لمس اجرا نشد");
                notifyResult("فرمان لمس ارسال شد");
            } catch (Exception e) {
                notifyResult("خطا: ابزار Root/مسیر Termux را بررسی کنید");
            } finally { busy = false; }
        }, "PLTouchImmediate").start();
    }

    private void notifyResult(String message) {
        new android.os.Handler(getMainLooper()).post(() -> {
            if (button != null && !busy) button.setText("PL\n" +
                Math.max(0, Math.min(539, params.x + 36)) + "," +
                Math.max(0, Math.min(959, params.y + 36)));
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    @Override public void onDestroy() {
        if (countdownTask != null) ui.removeCallbacks(countdownTask);
        if (wm != null && button != null) {
            try { wm.removeView(button); } catch (Exception ignored) {}
        }
        button = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
