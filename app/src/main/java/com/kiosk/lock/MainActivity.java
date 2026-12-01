package com.kiosk.lock;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String FIREBASE_URL = "https://project-432dd1d4-a508-4c5d-82c-default-rtdb.europe-west1.firebasedatabase.app/.json";

    private DevicePolicyManager dpm;
    private ComponentName adminComponent;
    private TextView statusText;
    private TextView detailsText;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        adminComponent = new ComponentName(this, MyDeviceAdminReceiver.class);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121212"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 60, 40, 60);

        statusText = new TextView(this);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(20f);
        statusText.setText("מתחבר לשרת...");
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
                syncWithFirebase();
                handler.postDelayed(this, 5000);
            }
        });
    }

    private void syncWithFirebase() {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                URL url = new URL(FIREBASE_URL);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                String response = sb.toString().trim();
                if (response.equals("null") || response.isEmpty()) {
                    handler.post(() -> statusText.setText("מחובר - אין הגדרות חסימה"));
                    return;
                }

                JSONObject data = new JSONObject(response);
                String blockedStr = data.optString("blocked_apps", "");
                List<String> blockedList = new ArrayList<>();
                if (!blockedStr.isEmpty()) {
                    for (String s : blockedStr.split(",")) {
                        if (!s.trim().isEmpty()) blockedList.add(s.trim());
                    }
                }

                handler.post(() -> applyBlocking(blockedList));
            } catch (Exception e) {
                handler.post(() -> statusText.setText("שגיאת חיבור: " + e.getMessage()));
            }
        });
    }

    private void applyBlocking(List<String> blockedApps) {
        boolean isOwner = dpm.isDeviceOwnerApp(getPackageName());
        statusText.setText(isOwner ? "מצב חסימה פעיל (Device Owner)" : "חסרה הרשאת Device Owner");

        if (isOwner) {
            // מניעת הסרה של אפליקציית החסימה עצמה
            dpm.setUninstallBlocked(adminComponent, getPackageName(), true);

            PackageManager pm = getPackageManager();
            for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
                String pkg = app.packageName;
                if (pkg.equals(getPackageName())) continue;

                // מסתיר רק אפליקציות שמופיעות ברשימת החסומות, ומחזיר את כל השאר
                boolean shouldHide = blockedApps.contains(pkg);
                try {
                    dpm.setApplicationHidden(adminComponent, pkg, shouldHide);
                } catch (Exception ignored) {}
            }
        }

        if (blockedApps.isEmpty()) {
            detailsText.setText("אין אפליקציות חסומות כרגע.");
        } else {
            detailsText.setText("אפליקציות חסומות כרגע:\n" + String.join("\n", blockedApps));
        }
    }
}
