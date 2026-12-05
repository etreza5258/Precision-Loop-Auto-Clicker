package com.precision.pltouchoverlay;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private LinearLayout layout;
    private EditText timeInput, countInput, intervalInput;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28, 28, 28, 24);

        TextView title = new TextView(this);
        title.setText("PL Touch — زمان‌بندی لمس");
        title.setTextSize(21);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        TextView info = new TextView(this);
        info.setText("زمان گوشی مبناست. قالب زمان: ساعت:دقیقه:ثانیه.میلی‌ثانیه\nاگر زمان واردشده گذشته باشد، برای فردا تنظیم می‌شود. دکمه شناور را بکشید و روی محل دلخواه قرار دهید؛ لمس و زمان‌بندی در مرکز دکمه انجام می‌شود.");
        info.setTextSize(14);
        info.setPadding(0, 18, 0, 18);
        layout.addView(info);

        timeInput = addField("زمان هدف", "10:44:55.800", InputType.TYPE_CLASS_TEXT);
        countInput = addField("تعداد لمس", "10", InputType.TYPE_CLASS_NUMBER);
        intervalInput = addField("فاصله بین شروع لمس‌ها (ms)", "2", InputType.TYPE_CLASS_NUMBER);

        Button schedule = new Button(this);
        schedule.setText("ثبت و اجرای زمان‌بندی");
        layout.addView(schedule);
        schedule.setOnClickListener(v -> schedule());

        Button now = new Button(this);
        now.setText("نمایش دکمه شناور (لمس فوری)");
        layout.addView(now);
        now.setOnClickListener(v -> {
            startService(new Intent(this, OverlayService.class));
            finish();
        });
        setContentView(layout);
    }

    private EditText addField(String hint, String value, int inputType) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint(hint);
        e.setTextSize(16);
        e.setInputType(inputType);
        e.setPadding(8, 8, 8, 8);
        layout.addView(e);
        return e;
    }

    private void schedule() {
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

            Intent intent = new Intent(this, OverlayService.class);
            intent.putExtra("target_ms", target.getTimeInMillis());
            intent.putExtra("count", count);
            intent.putExtra("interval_ms", interval);
            startService(intent);
            Toast.makeText(this, "زمان‌بندی ثبت شد", Toast.LENGTH_LONG).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "ورودی نامعتبر است؛ قالب زمان HH:mm:ss.SSS باشد", Toast.LENGTH_LONG).show();
        }
    }
}
