package com.precision.pltouchoverlay;

import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;

public class OverlayService extends Service {
    private WindowManager wm;
    private TextView button;
    private WindowManager.LayoutParams params;
    private float downX, downY;
    private int startX, startY;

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
                .setContentText("دکمه شناور برای ارسال مختصات آماده است")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true).build();
            startForeground(501, notification);
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        button = new TextView(this);
        button.setText("PL\n270,480");
        button.setTextColor(Color.WHITE);
        button.setTextSize(12);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundColor(0xDD1565C0);
        params = new WindowManager.LayoutParams(72, 72,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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
                if (Math.abs(dx) + Math.abs(dy) < 12) sendCenterTap();
                else {
                    params.x = startX + (int) dx;
                    params.y = startY + (int) dy;
                    wm.updateViewLayout(button, params);
                }
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (Math.abs(dx) + Math.abs(dy) >= 12) {
                    params.x = startX + (int) dx;
                    params.y = startY + (int) dy;
                    wm.updateViewLayout(button, params);
                }
                return true;
            }
            return false;
        });
    }

    private void sendCenterTap() {
        button.setText("...");
        new Thread(() -> {
            boolean ok = false;
            Process p = null;
            try {
                String bin = "/data/data/com.termux/files/home/pl-touch/pl-touch/pl-touch";
                String cmd = "printf '270 480\\nquit\\n' | " + bin
                    + " --width 540 --height 960 --hold-ms 5";
                p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                ok = p.waitFor() == 0;
            } catch (Exception ignored) {
            } finally {
                if (p != null) {
                    try { p.getInputStream().close(); } catch (IOException ignored) {}
                    try { p.getErrorStream().close(); } catch (IOException ignored) {}
                }
            }
            final boolean result = ok;
            new android.os.Handler(getMainLooper()).post(() -> {
                if (button != null) button.setText("PL\n270,480");
                Toast.makeText(this, result ? "فرمان ارسال شد؛ لمس واقعی هنوز باید آزمایش شود"
                    : "خطا: ابزار Root/مسیر Termux را بررسی کنید", Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    @Override public void onDestroy() {
        if (wm != null && button != null) {
            try { wm.removeView(button); } catch (Exception ignored) {}
        }
        button = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
