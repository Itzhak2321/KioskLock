package com.kiosk.lock;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {

    private TextView statusText;
    private TextView detailsText;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // הפעלת השירות ברקע
        Intent serviceIntent = new Intent(this, BlockerService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121212"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 60, 40, 60);

        statusText = new TextView(this);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(20f);
        root.addView(statusText);

        detailsText = new TextView(this);
        detailsText.setTextColor(Color.LTGRAY);
        detailsText.setTextSize(15f);
        detailsText.setPadding(0, 30, 0, 0);
        root.addView(detailsText);

        scroll.addView(root);
        setContentView(scroll);

        handler.post(new Runnable() {
            @Override
            public void run() {
                statusText.setText(BlockerService.lastStatus);
                detailsText.setText(BlockerService.lastDetails);
                handler.postDelayed(this, 2000);
            }
        });
    }
}
