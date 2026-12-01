package com.kiosk.lock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

public class BlockerService extends Service {

    public static final String FIREBASE_URL = "https://project-432dd1d4-a508-4c5d-82c-default-rtdb.europe-west1.firebasedatabase.app/.json";
    public static String lastStatus = "מתחבר לשרת...";
    public static String lastDetails = "";

    private DevicePolicyManager dpm;
    private ComponentName adminComponent;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        adminComponent = new ComponentName(this, MyDeviceAdminReceiver.class);

        startForegroundNotification();

        handler.post(new Runnable() {
            @Override
            public void run() {
                syncWithFirebase();
                handler.postDelayed(this, 5000);
            }
        });
    }

    private void startForegroundNotification() {
        String channelId = "blocker_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId,
                    "שירות הגנת מערכת",
                    NotificationManager.IMPORTANCE_MIN
            );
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
                    lastStatus = "מחובר - אין הגדרות חסימה";
                    lastDetails = "";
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

                applyBlocking(blockedList);
            } catch (Exception e) {
                lastStatus = "שגיאת חיבור: " + e.getMessage();
            }
        });
    }

    private void applyBlocking(List<String> blockedApps) {
        boolean isOwner = dpm.isDeviceOwnerApp(getPackageName());
        lastStatus = isOwner ? "מצב חסימה פעיל ברקע (Device Owner)" : "חסרה הרשאת Device Owner";

        if (isOwner) {
            dpm.setUninstallBlocked(adminComponent, getPackageName(), true);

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

        lastDetails = blockedApps.isEmpty()
                ? "אין אפליקציות חסומות כרגע."
                : "אפליקציות חסומות כרגע:\n" + String.join("\n", blockedApps);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY; // מפעיל את השירות מחדש אוטומטית אם המערכת ניסתה לסגור אותו
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
