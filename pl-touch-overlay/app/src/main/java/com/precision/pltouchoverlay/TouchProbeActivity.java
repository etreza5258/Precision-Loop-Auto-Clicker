package com.precision.pltouchoverlay;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class TouchProbeActivity extends Activity {
    private final StringBuilder log = new StringBuilder();
    private TextView status, target;
    private int downs, ups;
    private long previousEventDown, previousCallbackDown, previousCallbackNs;
    private long gapEventSum, gapCallbackSum, gapEventMin = Long.MAX_VALUE, gapEventMax;
    private long gapCallbackMin = Long.MAX_VALUE, gapCallbackMax;
    private long gapCallbackNsSum, gapCallbackNsMin = Long.MAX_VALUE, gapCallbackNsMax, gapCallbackErrorNsMax;
    private long latencySum, latencyMin = Long.MAX_VALUE, latencyMax;
    private long holdSum, holdMin = Long.MAX_VALUE, holdMax, activeDownCallback;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(18, 12, 18, 12);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("آزمون دریافت لمس در برنامه اندروید");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        status = new TextView(this);
        status.setText("ابتدا دکمه شناور PL را روی محدوده‌ی بزرگ پایین قرار بده؛ سپس زمان‌بندی را تنظیم و اجرا کن.");
        status.setTextSize(15);
        status.setTextColor(Color.DKGRAY);
        status.setPadding(4, 12, 4, 12);
        root.addView(status);

        LinearLayout actions = new LinearLayout(this);
        Button schedule = new Button(this);
        schedule.setText("تنظیم زمان و اجرای تست");
        actions.addView(schedule, new LinearLayout.LayoutParams(0, -2, 1));
        schedule.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));

        Button save = new Button(this);
        save.setText("ذخیره نتیجه");
        actions.addView(save, new LinearLayout.LayoutParams(0, -2, 1));
        save.setOnClickListener(v -> saveReport());
        root.addView(actions);

        target = new TextView(this);
        target.setText("محدوده دریافت لمس\n\nدکمه شناور PL را اینجا قرار بده\n\nپس از اجرای تست، لمس‌های دریافت‌شده اینجا ثبت می‌شوند.");
        target.setTextSize(19);
        target.setTextColor(Color.WHITE);
        target.setGravity(Gravity.CENTER);
        target.setBackgroundColor(0xFF245A78);
        target.setOnTouchListener((v, event) -> {
            record(event);
            return true;
        });
        root.addView(target, new LinearLayout.LayoutParams(-1, 0, 1));

        Button reset = new Button(this);
        reset.setText("پاک کردن نتایج");
        reset.setOnClickListener(v -> resetResults());
        root.addView(reset);
        setContentView(root);
    }

    private void record(MotionEvent event) {
        long callbackNs = System.nanoTime();
        long callbackMs = SystemClock.uptimeMillis();
        long eventMs = event.getEventTime();
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downs++;
            long latency = callbackMs - eventMs;
            latencySum += latency;
            latencyMin = Math.min(latencyMin, latency);
            latencyMax = Math.max(latencyMax, latency);
            long eventGap = previousEventDown == 0 ? 0 : eventMs - previousEventDown;
            long callbackGap = previousCallbackDown == 0 ? 0 : callbackMs - previousCallbackDown;
            long callbackGapNs = previousCallbackNs == 0 ? 0 : callbackNs - previousCallbackNs;
            if (previousEventDown != 0) {
                gapEventSum += eventGap;
                gapEventMin = Math.min(gapEventMin, eventGap);
                gapEventMax = Math.max(gapEventMax, eventGap);
                gapCallbackSum += callbackGap;
                gapCallbackMin = Math.min(gapCallbackMin, callbackGap);
                gapCallbackMax = Math.max(gapCallbackMax, callbackGap);
                gapCallbackNsSum += callbackGapNs;
                gapCallbackNsMin = Math.min(gapCallbackNsMin, callbackGapNs);
                gapCallbackNsMax = Math.max(gapCallbackNsMax, callbackGapNs);
                gapCallbackErrorNsMax = Math.max(gapCallbackErrorNsMax, Math.abs(callbackGapNs - 200000000L));
            }
            previousEventDown = eventMs;
            previousCallbackDown = callbackMs;
            previousCallbackNs = callbackNs;
            activeDownCallback = callbackMs;
            log.append("DOWN ").append(downs)
                .append(" EVENT_MS=").append(eventMs)
                .append(" CALLBACK_MS=").append(callbackMs)
                .append(" DISPATCH_DELAY_MS=").append(latency)
                .append(" EVENT_GAP_MS=").append(eventGap)
                .append(" CALLBACK_GAP_MS=").append(callbackGap)
                .append(" CALLBACK_GAP_NS=").append(callbackGapNs).append('\n');
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            ups++;
            long hold = activeDownCallback == 0 ? 0 : callbackMs - activeDownCallback;
            if (activeDownCallback != 0) {
                holdSum += hold;
                holdMin = Math.min(holdMin, hold);
                holdMax = Math.max(holdMax, hold);
            }
            log.append("UP ").append(ups).append(" CALLBACK_MS=").append(callbackMs)
                .append(" APP_HOLD_MS=").append(hold).append('\n');
            activeDownCallback = 0;
        }
        status.setText(summary());
        target.setText("لمس‌های دریافت‌شده: " + downs + "\nUP: " + ups
            + "\n\n" + summary() + "\n\nبرای پایان، «ذخیره نتیجه» را بزن.");
    }

    private String summary() {
        return "DOWN=" + downs + " UP=" + ups
            + "\nEVENT_GAP_AVG_MS=" + avg(gapEventSum, downs - 1)
            + " MIN=" + val(gapEventMin) + " MAX=" + gapEventMax
            + "\nCALLBACK_GAP_AVG_MS=" + avg(gapCallbackSum, downs - 1)
            + " MIN=" + val(gapCallbackMin) + " MAX=" + gapCallbackMax
            + "\nCALLBACK_GAP_AVG_US=" + (downs > 1 ? gapCallbackNsSum / (downs - 1) / 1000 : 0)
            + " MIN=" + (gapCallbackNsMin == Long.MAX_VALUE ? 0 : gapCallbackNsMin / 1000)
            + " MAX=" + gapCallbackNsMax / 1000
            + " MAX_ERROR_FROM_200MS_US=" + gapCallbackErrorNsMax / 1000
            + "\nDISPATCH_DELAY_AVG_MS=" + avg(latencySum, downs)
            + " MIN=" + val(latencyMin) + " MAX=" + latencyMax
            + "\nAPP_HOLD_AVG_MS=" + avg(holdSum, ups)
            + " MIN=" + val(holdMin) + " MAX=" + holdMax;
    }

    private long avg(long sum, int count) { return count > 0 ? sum / count : 0; }
    private long val(long value) { return value == Long.MAX_VALUE ? 0 : value; }

    private void saveReport() {
        String report = "PL TOUCH ANDROID INPUT PROBE\n" + summary() + "\n\n" + log;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "cat > /sdcard/Download/PL-Touch-InputProbe.txt"});
            try (OutputStream out = p.getOutputStream()) {
                out.write(report.getBytes(StandardCharsets.UTF_8));
            }
            int result = p.waitFor();
            if (result != 0) throw new Exception("su exit " + result);
            Toast.makeText(this, "ذخیره شد: Download/PL-Touch-InputProbe.txt", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "خطا در ذخیره: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void resetResults() {
        log.setLength(0);
        downs = ups = 0;
        previousEventDown = previousCallbackDown = previousCallbackNs = 0;
        gapEventSum = gapCallbackSum = latencySum = holdSum = gapCallbackNsSum = gapCallbackErrorNsMax = 0;
        gapCallbackNsMin = Long.MAX_VALUE;
        gapEventMin = gapCallbackMin = latencyMin = holdMin = Long.MAX_VALUE;
        gapEventMax = gapCallbackMax = latencyMax = holdMax = activeDownCallback = 0;
        status.setText("نتایج پاک شد. آماده دریافت لمس هستیم.");
        target.setText("محدوده دریافت لمس\n\nدکمه شناور PL را اینجا قرار بده.");
    }
}
