package com.kiosk.lock;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private SharedPreferences prefs;
    private LinearLayout registerLayout;
    private LinearLayout statusLayout;
    private TextView statusText;
    private TextView detailsText;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("kiosk_prefs", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121212"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(50, 80, 50, 80);

        // --- מסך רישום ראשוני ---
        registerLayout = new LinearLayout(this);
        registerLayout.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("הגדרת מכשיר ראשונית");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22f);
        title.setPadding(0, 0, 0, 30);
        registerLayout.addView(title);

        EditText nameInput = new EditText(this);
        nameInput.setHint("שם מלא");
        nameInput.setHintTextColor(Color.GRAY);
        nameInput.setTextColor(Color.WHITE);
        registerLayout.addView(nameInput);

        EditText phoneInput = new EditText(this);
        phoneInput.setHint("מספר טלפון");
        phoneInput.setInputType(InputType.TYPE_CLASS_PHONE);
        phoneInput.setHintTextColor(Color.GRAY);
        phoneInput.setTextColor(Color.WHITE);
        registerLayout.addView(phoneInput);

        Button saveBtn = new Button(this);
        saveBtn.setText("הפעל מערכת");
        saveBtn.setOnClickListener(v -> {
            String name = nameInput.getText().toString().trim();
            String phone = phoneInput.getText().toString().trim();
            if (name.isEmpty() || phone.isEmpty()) {
                Toast.makeText(this, "נא למלא שם וטלפון", Toast.LENGTH_SHORT).show();
                return;
            }
            // ניקוי מספר הטלפון מתווים מיוחדים כדי שישמש כמזהה נקי ב-Firebase
            String cleanId = phone.replaceAll("[^0-9]", "");
            prefs.edit()
                    .putString("user_name", name)
                    .putString("user_phone", phone)
                    .putString("device_id", cleanId)
                    .apply();

            showStatusAndStartService();
        });
        registerLayout.addView(saveBtn);
        root.addView(registerLayout);

        // --- מסך סטטוס לאחר רישום ---
        statusLayout = new LinearLayout(this);
        statusLayout.setOrientation(LinearLayout.VERTICAL);

        statusText = new TextView(this);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(20f);
        statusLayout.addView(statusText);

        detailsText = new TextView(this);
        detailsText.setTextColor(Color.LTGRAY);
        detailsText.setTextSize(15f);
        detailsText.setPadding(0, 30, 0, 0);
        statusLayout.addView(detailsText);

        root.addView(statusLayout);
        scroll.addView(root);
        setContentView(scroll);

        if (prefs.contains("device_id")) {
            showStatusAndStartService();
        } else {
            registerLayout.setVisibility(View.VISIBLE);
            statusLayout.setVisibility(View.GONE);
        }
    }

    private void showStatusAndStartService() {
        registerLayout.setVisibility(View.GONE);
        statusLayout.setVisibility(View.VISIBLE);

        Intent serviceIntent = new Intent(this, BlockerService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }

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
