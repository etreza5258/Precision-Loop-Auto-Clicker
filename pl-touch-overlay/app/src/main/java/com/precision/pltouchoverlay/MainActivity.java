package com.precision.pltouchoverlay;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final int REQUEST_OVERLAY = 21;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28, 36, 28, 24);

        TextView info = new TextView(this);
        info.setText("PL Touch Overlay\n\nدکمه شناور فقط فرمان مختصات را می‌فرستد. تولید رویداد از ابزار Root و uinput انجام می‌شود.\n\nپیش‌نیاز: ابزار قبلی باید در Termux ساخته شده باشد.");
        info.setTextSize(17);
        layout.addView(info);

        Button start = new Button(this);
        start.setText("فعال‌کردن دکمه شناور");
        layout.addView(start);
        start.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
                startActivityForResult(i, REQUEST_OVERLAY);
            } else {
                startOverlay();
            }
        });

        Button stop = new Button(this);
        stop.setText("خاموش‌کردن دکمه شناور");
        layout.addView(stop);
        stop.setOnClickListener(v -> stopService(new Intent(this, OverlayService.class)));
        setContentView(layout);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OVERLAY && Settings.canDrawOverlays(this)) startOverlay();
    }

    private void startOverlay() {
        startService(new Intent(this, OverlayService.class));
        finish();
    }
}
