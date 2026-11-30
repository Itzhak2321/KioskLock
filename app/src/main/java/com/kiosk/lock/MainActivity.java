package com.kiosk.lock;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.widget.Button;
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
    private LinearLayout appsContainer;
    private TextView statusText;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        adminComponent = new ComponentName(this, MyDeviceAdminReceiver.class);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 60, 40, 60);

        statusText = new TextView(this);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(18f);
        statusText.setText("מתחבר ל-Firebase...");
        root.addView(statusText);

        appsContainer = new LinearLayout(this);
        appsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(appsContainer);

        scroll.addView(root);
        setContentView(scroll);

        handler.post(new Runnable() {
            @Override
            public void run() {
                checkFirebase();
                handler.postDelayed(this, 5000);
            }
        });
    }

    private void checkFirebase() {
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                URL url = new URL(FIREBASE_URL);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                int responseCode = conn.getResponseCode();

                if (responseCode != 200) {
                    handler.post(() -> statusText.setText("שגיאת שרת Firebase (קוד " + responseCode + ") - בדוק Rules"));
                    return;
                }

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                String response = sb.toString().trim();
                if (response.equals("null") || response.isEmpty()) {
                    handler.post(() -> statusText.setText("מחובר! אך מסד הנתונים ריק (הוסף is_locked ו-allowed_apps)"));
                    return;
                }

                JSONObject data = new JSONObject(response);
                boolean isLocked = data.optBoolean("is_locked", true);
                String allowedStr = data.optString("allowed_apps", "");
                List<String> allowedList = allowedStr.isEmpty()
                        ? new ArrayList<>()
                        : Arrays.asList(allowedStr.split(","));

                handler.post(() -> updateLockState(isLocked, allowedList));
            } catch (Exception e) {
                handler.post(() -> statusText.setText("שגיאה: " + e.getMessage()));
            }
        });
    }

    private void updateLockState(boolean isLocked, List<String> allowedApps) {
        boolean isOwner = dpm.isDeviceOwnerApp(getPackageName());
        statusText.setText((isOwner ? "מוגן (Device Owner)" : "לא מוגדר כ-Owner")
                + (isLocked ? " | נעול" : " | פתוח"));

        if (isOwner) {
            dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT);
            dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_FACTORY_RESET);

            PackageManager pm = getPackageManager();
            for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
                String pkg = app.packageName;
                if (pkg.equals(getPackageName()) || pkg.startsWith("com.android.systemui")) continue;

                boolean canHide = (app.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                        || pkg.equals("com.android.vending")
                        || pkg.equals("com.google.android.googlequicksearchbox")
                        || pkg.equals("com.android.chrome");

                if (canHide) {
                    boolean hide = isLocked && !allowedApps.contains(pkg.trim());
                    dpm.setApplicationHidden(adminComponent, pkg, hide);
                }
            }

            List<String> lockPackages = new ArrayList<>();
            lockPackages.add(getPackageName());
            for (String p : allowedApps) {
                if (!p.trim().isEmpty()) lockPackages.add(p.trim());
            }
            dpm.setLockTaskPackages(adminComponent, lockPackages.toArray(new String[0]));

            if (isLocked) {
                startLockTask();
            } else {
                try { stopLockTask(); } catch (Exception ignored) {}
            }
        }

        appsContainer.removeAllViews();
        PackageManager pm = getPackageManager();
        for (String rawPkg : allowedApps) {
            String pkg = rawPkg.trim();
            if (pkg.isEmpty()) continue;

            Button btn = new Button(this);
            try {
                btn.setText(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
            } catch (Exception e) {
                btn.setText(pkg);
            }
            btn.setOnClickListener(v -> {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) startActivity(launch);
            });
            appsContainer.addView(btn);
        }
    }

    @Override
    public void onBackPressed() { }
}
