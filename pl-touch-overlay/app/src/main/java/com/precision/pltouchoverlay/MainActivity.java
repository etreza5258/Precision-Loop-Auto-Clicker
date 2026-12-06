package com.precision.pltouchoverlay;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQUEST_OVERLAY = 41;
    private static final String PREFS = "pl_touch_settings";
    private LinearLayout layout;
    private EditText timeInput, countInput, intervalInput;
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
        info.setText("دکمه شناور را روی محل دلخواه بگذارید. در شمارش معکوس هم می‌توانید آن را جابه‌جا کنید؛ محل لمس در لحظه شروع ثبت می‌شود. قالب زمان: HH:mm:ss.SSS");
        info.setTextSize(16);
        info.setPadding(0, 8, 0, 18);
        layout.addView(info);

        timeInput = addField("زمان هدف (HH:mm:ss.SSS)", "10:44:55.800", InputType.TYPE_CLASS_TEXT, 22);
        timeInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        timeInput.setGravity(Gravity.CENTER);
        timeInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        timeInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12)});
        timeInput.addTextChangedListener(new TextWatcher() {
            private boolean fixing;
            private int cursor;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                cursor = Math.max(0, Math.min(timeInput.getSelectionStart(), s.length()));
            }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable e) {
                if (fixing) return;
                String raw = e.toString();
                StringBuilder digits = new StringBuilder();
                for (int i = 0; i < raw.length(); i++) {
                    char ch = raw.charAt(i);
                    if (ch >= '0' && ch <= '9') digits.append(ch);
                }
                if (digits.length() > 9) digits.setLength(9);
                int digitsBefore = 0;
                for (int i = 0; i < Math.min(cursor, raw.length()); i++)
                    if (raw.charAt(i) >= '0' && raw.charAt(i) <= '9') digitsBefore++;
                while (digits.length() < 9) digits.append('0');
                String d = digits.toString();
                String formatted = d.substring(0,2) + ":" + d.substring(2,4) + ":" +
                    d.substring(4,6) + "." + d.substring(6,9);
                if (!formatted.equals(raw)) {
                    fixing = true;
                    timeInput.setText(formatted);
                    int pos = digitsBefore;
                    int[] slots = {0,1,3,4,6,7,9,10,11};
                    timeInput.setSelection(pos >= 9 ? 12 : slots[Math.max(0,pos)]);
                    fixing = false;
                }
                saveSettings();
            }
        });
        countInput = addField("تعداد لمس", "10", InputType.TYPE_CLASS_NUMBER, 20);
        intervalInput = addField("فاصله بین شروع لمس‌ها (میلی‌ثانیه)", "2", InputType.TYPE_CLASS_NUMBER, 20);

        restoring = true;
        timeInput.setText(prefs.getString("time", "10:44:55.800"));
        countInput.setText(prefs.getString("count", "10"));
        intervalInput.setText(prefs.getString("interval", "2"));
        restoring = false;
        TextWatcher saver = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { saveSettings(); }
            @Override public void afterTextChanged(Editable s) {}
        };
        timeInput.addTextChangedListener(saver);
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
    }

    private EditText addField(String label, String value, int inputType, float size) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(17);
        caption.setTypeface(Typeface.DEFAULT_BOLD);
        caption.setPadding(2, 12, 2, 2);
        layout.addView(caption);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint(label);
        e.setTextSize(size);
        e.setInputType(inputType);
        e.setPadding(12, 10, 12, 10);
        e.setMinHeight(58);
        layout.addView(e);
        return e;
    }

    private void saveSettings() {
        if (restoring || prefs == null || timeInput == null) return;
        prefs.edit().putString("time", timeInput.getText().toString())
            .putString("count", countInput.getText().toString())
            .putString("interval", intervalInput.getText().toString()).apply();
    }

    @Override protected void onPause() {
        saveSettings();
        super.onPause();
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
            String value = timeInput.getText().toString().trim();
            SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
            format.setLenient(false);
            ParsePosition pos = new ParsePosition(0);
            Date parsed = format.parse(value, pos);
            if (parsed == null || pos.getIndex() != value.length())
                throw new IllegalArgumentException("فرمت زمان نادرست است");
            Calendar parts = Calendar.getInstance();
            parts.setTime(parsed);
            Calendar target = Calendar.getInstance();
            target.set(Calendar.HOUR_OF_DAY, parts.get(Calendar.HOUR_OF_DAY));
            target.set(Calendar.MINUTE, parts.get(Calendar.MINUTE));
            target.set(Calendar.SECOND, parts.get(Calendar.SECOND));
            target.set(Calendar.MILLISECOND, parts.get(Calendar.MILLISECOND));
            if (target.getTimeInMillis() <= System.currentTimeMillis())
                target.add(Calendar.DAY_OF_YEAR, 1);
            int count = Integer.parseInt(countInput.getText().toString().trim());
            int interval = Integer.parseInt(intervalInput.getText().toString().trim());
            if (count < 1 || count > 10000 || interval < 1 || interval > 1000)
                throw new IllegalArgumentException("تعداد یا فاصله نامعتبر است");
            saveSettings();
            Intent intent = new Intent(this, OverlayService.class);
            intent.putExtra("target_ms", target.getTimeInMillis());
            intent.putExtra("count", count);
            intent.putExtra("interval_ms", interval);
            startOverlayService(intent);
            Toast.makeText(this, "زمان‌بندی ثبت شد", Toast.LENGTH_LONG).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "ورودی نامعتبر است؛ قالب زمان HH:mm:ss.SSS باشد", Toast.LENGTH_LONG).show();
        }
    }
}