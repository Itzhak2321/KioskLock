package com.kiosk.lock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.UserManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Executors;

public class BlockerService extends Service {

    public static final String FIREBASE_BASE = "https://project-432dd1d4-a508-4c5d-82c-default-rtdb.europe-west1.firebasedatabase.app";
    public static String lastStatus = "מתחבר לשרת...";
    public static String lastDetails = "";

    private DevicePolicyManager dpm;
    private ComponentName adminComponent;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean appsUploaded = false;

    @Override
    public void onCreate() {
        super.onCreate();
        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        adminComponent = new ComponentName(this, MyDeviceAdminReceiver.class);
        prefs = getSharedPreferences("kiosk_prefs", MODE_PRIVATE);

        startForegroundNotification();

        handler.post(new Runnable() {
            @Override
            public void run() {
                syncDevice();
                handler.postDelayed(this, 5000);
            }
        });
    }

    private void startForegroundNotification() {
        String channelId = "blocker_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId, "שירות הגנת מערכת", NotificationManager.IMPORTANCE_MIN);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);

        Notification notification = builder
                .setContentTitle("הגנת מערכת פעילה")
                .setContentText("מסונכרן בזמן אמת")
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setOngoing(true)
                .build();

        startForeground(1, notification);
    }

    private void syncDevice() {
        String deviceId = prefs.getString("device_id", "");
        if (deviceId.isEmpty()) {
            lastStatus = "ממתין לרישום משתמש...";
            return;
        }

        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                if (!appsUploaded) {
                    uploadDeviceInventory(deviceId);
                    appsUploaded = true;
                }

                // משיכת כל נתוני המכשיר (blocked + restrictions)
                URL url = new URL(FIREBASE_BASE + "/devices/" + deviceId + ".json");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                String response = sb.toString().trim();
                List<String> blockedList = new ArrayList<>();
                JSONObject restrictionsObj = new JSONObject();

                if (!response.equals("null") && !response.isEmpty()) {
                    JSONObject deviceData = new JSONObject(response);

                    if (deviceData.has("blocked") && !deviceData.isNull("blocked")) {
                        JSONObject blockedObj = deviceData.getJSONObject("blocked");
                        Iterator<String> keys = blockedObj.keys();
                        while (keys.hasNext()) {
                            String encodedPkg = keys.next();
                            if (blockedObj.optBoolean(encodedPkg, false)) {
                                blockedList.add(encodedPkg.replace("_", "."));
                            }
                        }
                    }

                    if (deviceData.has("restrictions") && !deviceData.isNull("restrictions")) {
                        restrictionsObj = deviceData.getJSONObject("restrictions");
                    }
                }

                applyPolicies(blockedList, restrictionsObj);
            } catch (Exception e) {
                lastStatus = "שגיאת חיבור: " + e.getMessage();
            }
        });
    }

    private void uploadDeviceInventory(String deviceId) throws Exception {
        PackageManager pm = getPackageManager();
        JSONObject payload = new JSONObject();
        payload.put("name", prefs.getString("user_name", ""));
        payload.put("phone", prefs.getString("user_phone", ""));
        payload.put("last_seen", System.currentTimeMillis());

        JSONObject appsMap = new JSONObject();
        for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
            String pkg = app.packageName;
            if (pkg.equals(getPackageName())) continue;

            boolean isRelevant = (app.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                    || pkg.equals("com.android.vending")
                    || pkg.equals("com.android.chrome")
                    || pkg.equals("com.google.android.googlequicksearchbox")
                    || pkg.equals("com.google.android.youtube");

            if (isRelevant) {
                String label = pm.getApplicationLabel(app).toString();
                appsMap.put(pkg.replace(".", "_"), label);
            }
        }
        payload.put("installed_apps", appsMap);

        URL url = new URL(FIREBASE_BASE + "/devices/" + deviceId + ".json");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setDoOutput(true);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
        }
        conn.getResponseCode();
    }

    private void setRestrictionState(String restrictionKey, boolean block) {
        try {
            if (block) {
                dpm.addUserRestriction(adminComponent, restrictionKey);
            } else {
                dpm.clearUserRestriction(adminComponent, restrictionKey);
            }
        } catch (Exception ignored) {}
    }

    private void applyPolicies(List<String> blockedApps, JSONObject restrictions) {
        boolean isOwner = dpm.isDeviceOwnerApp(getPackageName());
        String userName = prefs.getString("user_name", "");
        lastStatus = (isOwner ? "מוגן (Device Owner)" : "חסר Device Owner") + " | " + userName;

        int activeRestrictions = 0;
        if (isOwner) {
            dpm.setUninstallBlocked(adminComponent, getPackageName(), true);

            // 1. החלת הגבלות מערכת לפי המתגים ב-Firebase
            String[] supportedRestrictions = new String[]{
                    UserManager.DISALLOW_INSTALL_APPS,
                    UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                    UserManager.DISALLOW_UNINSTALL_APPS,
                    UserManager.DISALLOW_DEBUGGING_FEATURES,
                    UserManager.DISALLOW_FACTORY_RESET,
                    UserManager.DISALLOW_SAFE_BOOT,
                    UserManager.DISALLOW_USB_FILE_TRANSFER,
                    UserManager.DISALLOW_MODIFY_ACCOUNTS,
                    UserManager.DISALLOW_CONFIG_WIFI
            };

            for (String key : supportedRestrictions) {
                boolean shouldBlock = restrictions.optBoolean(key, false);
                setRestrictionState(key, shouldBlock);
                if (shouldBlock) activeRestrictions++;
            }

            // 2. הסתרת אפליקציות חסומות
            PackageManager pm = getPackageManager();
            for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
                String pkg = app.packageName;
                if (pkg.equals(getPackageName())) continue;

                boolean shouldHide = blockedApps.contains(pkg);
                try {
                    dpm.setApplicationHidden(adminComponent, pkg, shouldHide);
                } catch (Exception ignored) {}
            }
        }

        lastDetails = "הגבלות מערכת פעילות: " + activeRestrictions + "\n"
                + (blockedApps.isEmpty()
                ? "אין אפליקציות חסומות."
                : "אפליקציות חסומות:\n" + String.join("\n", blockedApps));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
