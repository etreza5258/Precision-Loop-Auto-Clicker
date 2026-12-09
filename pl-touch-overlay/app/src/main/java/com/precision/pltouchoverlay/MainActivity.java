package com.precision.pltouchoverlay;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.text.SimpleDateFormat;

public class MainActivity extends Activity {
    private static final int REQUEST_OVERLAY = 41;
    private static final String PREFS = "pl_touch_settings";
    private LinearLayout layout;
    private EditText hourInput, minuteInput, secondInput, milliInput, countInput, intervalInput;
    private TextView liveClock;
    private final Handler clockHandler = new Handler();
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private final Runnable clockTask = new Runnable() {
        @Override public void run() {
            if (liveClock != null) liveClock.setText(clockFormat.format(new Date(System.currentTimeMillis())));
            clockHandler.postDelayed(this, 50);
        }
    };
    private SharedPreferences prefs;
    private boolean pendingSchedule, pendingOverlay, restoring;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28, 24, 28, 28);
        scroll.addView(layout);

        TextView title = new TextView(this);
        title.setText("PL Touch — زمان‌بندی لمس");
        title.setTextSize(25);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 8, 0, 18);
        layout.addView(title);

        TextView info = new TextView(this);
        info.setText("زمان هدف را با دقت میلی‌ثانیه وارد کنید. ساعت شناور روی صفحه هم قابل جابه‌جایی است.");
        info.setTextSize(17);
        info.setPadding(0, 8, 0, 18);
        layout.addView(info);

        TextView clockLabel = new TextView(this);
        clockLabel.setText("ساعت فعلی گوشی — نمایش میلی‌ثانیه");
        clockLabel.setTextSize(16);
        clockLabel.setTypeface(Typeface.DEFAULT_BOLD);
        clockLabel.setGravity(Gravity.CENTER);
        layout.addView(clockLabel);
        liveClock = new TextView(this);
        liveClock.setTextSize(27);
        liveClock.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        liveClock.setGravity(Gravity.CENTER);
        liveClock.setPadding(8, 12, 8, 12);
        liveClock.setTextColor(0xFF1565C0);
        layout.addView(liveClock);

        Button probe = new Button(this);
        probe.setText("آزمون دریافت لمس در اندروید");
        probe.setTextSize(17);
        layout.addView(probe);
        probe.setOnClickListener(v -> startActivity(new Intent(this, TouchProbeActivity.class)));

        TextView timeLabel = new TextView(this);
        timeLabel.setText("زمان هدف");
        timeLabel.setTextSize(18);
        timeLabel.setTypeface(Typeface.DEFAULT_BOLD);
        timeLabel.setPadding(2, 12, 2, 6);
        layout.addView(timeLabel);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER);
        hourInput = timePart(timeRow, "HH", 2, 1);
        addSeparator(timeRow, ":");
        minuteInput = timePart(timeRow, "MM", 2, 1);
        addSeparator(timeRow, ":");
        secondInput = timePart(timeRow, "SS", 2, 1);
        addSeparator(timeRow, ".");
        milliInput = timePart(timeRow, "mmm", 3, 1.4f);
        layout.addView(timeRow);

        countInput = addField("تعداد لمس", "20", 20);
        intervalInput = addField("فاصله بین لمس‌ها (میلی‌ثانیه)", "200", 20);

        restoring = true;
        String saved = prefs.getString("time", "10:44:55.800");
        String[] parts = saved.split("[:.]", -1);
        if (parts.length == 4) {
            hourInput.setText(parts[0]);
            minuteInput.setText(parts[1]);
            secondInput.setText(parts[2]);
            milliInput.setText(parts[3]);
        } else {
            hourInput.setText("10");
            minuteInput.setText("44");
            secondInput.setText("55");
            milliInput.setText("800");
        }
        countInput.setText(prefs.getString("count", "20"));
        intervalInput.setText(prefs.getString("interval", "200"));
        if (!prefs.getBoolean("defaults_migrated_200ms", false) &&
            "10".equals(prefs.getString("count", null)) &&
            "2".equals(prefs.getString("interval", null))) {
            countInput.setText("20");
            intervalInput.setText("200");
            prefs.edit().putString("count", "20").putString("interval", "200").apply();
        }
        prefs.edit().putBoolean("defaults_migrated_200ms", true).apply();
        restoring = false;

        TextWatcher saver = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { saveSettings(); }
            @Override public void afterTextChanged(Editable s) {}
        };
        hourInput.addTextChangedListener(saver);
        minuteInput.addTextChangedListener(saver);
        secondInput.addTextChangedListener(saver);
        milliInput.addTextChangedListener(saver);
        countInput.addTextChangedListener(saver);
        intervalInput.addTextChangedListener(saver);

        Button schedule = new Button(this);
        schedule.setText("ثبت و اجرای زمان‌بندی");
        schedule.setTextSize(18);
        layout.addView(schedule);
        schedule.setOnClickListener(v -> schedule());

        Button now = new Button(this);
        now.setText("نمایش دکمه شناور");
        now.setTextSize(18);
        layout.addView(now);
        now.setOnClickListener(v -> {
            if (!ensureOverlayPermission(false)) return;
            startOverlayService(null);
            finish();
        });
        setContentView(scroll);
        clockTask.run();
    }

    private EditText timePart(LinearLayout row, String hint, int max, float weight) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextSize(21);
        e.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        e.setGravity(Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setPadding(2, 8, 2, 8);
        e.setMinHeight(58);
        row.addView(e, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight));
        return e;
    }

    private void addSeparator(LinearLayout row, String value) {
        TextView separator = new TextView(this);
        separator.setText(value);
        separator.setTextSize(23);
        separator.setTypeface(Typeface.DEFAULT_BOLD);
        separator.setGravity(Gravity.CENTER);
        row.addView(separator, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private EditText addField(String label, String value, float size) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(18);
        caption.setTypeface(Typeface.DEFAULT_BOLD);
        caption.setPadding(2, 12, 2, 2);
        layout.addView(caption);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint(label);
        e.setTextSize(size);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setPadding(12, 10, 12, 10);
        e.setMinHeight(58);
        layout.addView(e);
        return e;
    }

    private String timeValue() {
        return hourInput.getText().toString() + ":" +
            minuteInput.getText().toString() + ":" +
            secondInput.getText().toString() + "." +
            milliInput.getText().toString();
    }

    private void saveSettings() {
        if (restoring || prefs == null || hourInput == null || countInput == null) return;
        prefs.edit().putString("time", timeValue())
            .putString("count", countInput.getText().toString())
            .putString("interval", intervalInput.getText().toString()).apply();
    }

    @Override protected void onResume() {
        super.onResume();
        clockHandler.removeCallbacks(clockTask);
        clockTask.run();
    }

    @Override protected void onPause() {
        saveSettings();
        clockHandler.removeCallbacks(clockTask);
        super.onPause();
    }

    @Override protected void onDestroy() {
        clockHandler.removeCallbacks(clockTask);
        liveClock = null;
        super.onDestroy();
    }

    private boolean ensureOverlayPermission(boolean forSchedule) {
        if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) return true;
        pendingSchedule = forSchedule;
        pendingOverlay = !forSchedule;
        Toast.makeText(this, "لطفاً مجوز نمایش روی برنامه‌ها را فعال کنید و بازگردید", Toast.LENGTH_LONG).show();
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + getPackageName()));
        startActivityForResult(intent, REQUEST_OVERLAY);
        return false;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_OVERLAY) return;
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "مجوز نمایش شناور فعال نشد", Toast.LENGTH_LONG).show();
            pendingSchedule = pendingOverlay = false;
            return;
        }
        if (pendingSchedule) schedule();
        else if (pendingOverlay) {
            startOverlayService(null);
            finish();
        }
        pendingSchedule = pendingOverlay = false;
    }

    private void startOverlayService(Intent intent) {
        Intent service = intent == null ? new Intent(this, OverlayService.class) : intent;
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service);
        else startService(service);
    }

    private void schedule() {
        if (!ensureOverlayPermission(true)) return;
        try {
            int hour = Integer.parseInt(hourInput.getText().toString());
            int minute = Integer.parseInt(minuteInput.getText().toString());
            int second = Integer.parseInt(secondInput.getText().toString());
            int milli = Integer.parseInt(milliInput.getText().toString());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59 ||
                second < 0 || second > 59 || milli < 0 || milli > 999)
                throw new IllegalArgumentException();
            Calendar target = Calendar.getInstance();
            target.set(Calendar.HOUR_OF_DAY, hour);
            target.set(Calendar.MINUTE, minute);
            target.set(Calendar.SECOND, second);
            target.set(Calendar.MILLISECOND, milli);
            if (target.getTimeInMillis() <= System.currentTimeMillis())
                target.add(Calendar.DAY_OF_YEAR, 1);
            int count = Integer.parseInt(countInput.getText().toString().trim());
            int interval = Integer.parseInt(intervalInput.getText().toString().trim());
            if (count < 1 || count > 10000 || interval < 1 || interval > 1000)
                throw new IllegalArgumentException();
            saveSettings();
            Intent intent = new Intent(this, OverlayService.class);
            intent.putExtra("target_ms", target.getTimeInMillis());
            intent.putExtra("count", count);
            intent.putExtra("interval_ms", interval);
            startOverlayService(intent);
            Toast.makeText(this, "زمان‌بندی ثبت شد", Toast.LENGTH_LONG).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "ساعت را کامل وارد کنید؛ ساعت ۰۰ تا ۲۳، دقیقه و ثانیه ۰۰ تا ۵۹، میلی‌ثانیه ۰۰۰ تا ۹۹۹", Toast.LENGTH_LONG).show();
        }
    }
}