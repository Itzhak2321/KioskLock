package com.kiosk.lock;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.admin.DevicePolicyManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.UserManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Executors;

public class BlockerService extends Service {

    public static class BlockedAppInfo {
        public final String label;
        public final Drawable icon;

        public BlockedAppInfo(String label, Drawable icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    public static final String FIREBASE_BASE = "https://project-432dd1d4-a508-4c5d-82c-default-rtdb.europe-west1.firebasedatabase.app";
    public static boolean isOwnerActive = false;
    public static String statusMessage = "מתחבר לשרת...";
    public static int activeRestrictionsCount = 0;
    public static List<BlockedAppInfo> blockedAppsInfo = new ArrayList<>();

    private DevicePolicyManager dpm;
    private ComponentName adminComponent;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean appsUploaded = false;
    private boolean isUpdating = false;
    private boolean isCameraBlocked = false;
    private long lastCameraWarnTime = 0;

    private WindowManager windowManager;
    private TextView floatingBadge;
    private View messageOverlay;

    private static final String[] ALL_RESTRICTIONS = new String[]{
            UserManager.DISALLOW_INSTALL_APPS,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_USB_FILE_TRANSFER,
            UserManager.DISALLOW_MODIFY_ACCOUNTS,
            UserManager.DISALLOW_CONFIG_WIFI,
            UserManager.DISALLOW_CONFIG_TETHERING,
            UserManager.DISALLOW_BLUETOOTH,
            UserManager.DISALLOW_SHARE_LOCATION
    };

    @Override
    public void onCreate() {
        super.onCreate();
        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        adminComponent = new ComponentName(this, MyDeviceAdminReceiver.class);
        prefs = getSharedPreferences("kiosk_prefs", MODE_PRIVATE);

        startForegroundNotification();
        setupFloatingWatermark();

        // סנכרון מול השרת כל 5 שניות
        handler.post(new Runnable() {
            @Override
            public void run() {
                syncDevice();
                updateFloatingWatermark();
                handler.postDelayed(this, 5000);
            }
        });

        // שמירה מהירה כל 400ms לחסימת כניסה למצלמה
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (isCameraBlocked) {
                    enforceCameraAppBlock();
                }
                handler.postDelayed(this, 400);
            }
        });
    }

    private void enforceCameraAppBlock() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;

            long end = System.currentTimeMillis();
            long begin = end - 3000;
            UsageEvents events = usm.queryEvents(begin, end);
            UsageEvents.Event event = new UsageEvents.Event();
            String currentTopPkg = "";

            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) {
                    currentTopPkg = event.getPackageName();
                }
            }

            if (!currentTopPkg.isEmpty() && !currentTopPkg.equals(getPackageName())) {
                String lower = currentTopPkg.toLowerCase();
                if (lower.contains("camera") || lower.contains("cam")) {
                    Intent homeIntent = new Intent(Intent.ACTION_MAIN);
                    homeIntent.addCategory(Intent.CATEGORY_HOME);
                    homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(homeIntent);

                    if (System.currentTimeMillis() - lastCameraWarnTime > 2000) {
                        lastCameraWarnTime = System.currentTimeMillis();
                        Toast.makeText(this, "🚫 לא ניתן להיכנס למצלמה - חסום על ידי מנהל המערכת", Toast.LENGTH_LONG).show();
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void setupFloatingWatermark() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        floatingBadge = new TextView(this);
        floatingBadge.setText("🛡️ מוגן");
        floatingBadge.setTextColor(Color.argb(140, 255, 255, 255));
        floatingBadge.setTextSize(11f);
        floatingBadge.setPadding(18, 8, 18, 8);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(75, 15, 23, 42));
        bg.setCornerRadius(30f);
        bg.setStroke(1, Color.argb(90, 56, 189, 248));
        floatingBadge.setBackground(bg);
    }

    private void updateFloatingWatermark() {
        if (windowManager == null || floatingBadge == null) return;

        if (dpm.isDeviceOwnerApp(getPackageName())) {
            try {
                dpm.setPermissionGrantState(
                        adminComponent,
                        getPackageName(),
                        android.Manifest.permission.SYSTEM_ALERT_WINDOW,
                        DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                );
            } catch (Exception ignored) {}
        }

        if (Settings.canDrawOverlays(this) && floatingBadge.getWindowToken() == null) {
            int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    layoutFlag,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = 24;
            params.y = 90;

            try {
                windowManager.addView(floatingBadge, params);
            } catch (Exception ignored) {}
        }
    }

    private void releaseDeviceOwnership(String deviceId) {
        try {
            isCameraBlocked = false;
            if (dpm.isDeviceOwnerApp(getPackageName())) {
                dpm.setUninstallBlocked(adminComponent, getPackageName(), false);
                dpm.setCameraDisabled(adminComponent, false);
                for (String key : ALL_RESTRICTIONS) {
                    try {
                        dpm.clearUserRestriction(adminComponent, key);
                    } catch (Exception ignored) {}
                }
                PackageManager pm = getPackageManager();
                for (ApplicationInfo app : pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
                    try {
                        dpm.setApplicationHidden(adminComponent, app.packageName, false);
                    } catch (Exception ignored) {}
                }
                dpm.clearDeviceOwnerApp(getPackageName());
            }

            JSONObject statusUpdate = new JSONObject();
            statusUpdate.put("last_seen", System.currentTimeMillis());
            statusUpdate.put("device_info", collectDeviceTelemetry());
            sendPatch(FIREBASE_BASE + "/devices/" + deviceId + ".json", statusUpdate.toString());

            handler.post(() -> {
                if (windowManager != null && floatingBadge != null && floatingBadge.getWindowToken() != null) {
                    try {
                        windowManager.removeView(floatingBadge);
                    } catch (Exception ignored) {}
                }
                Toast.makeText(this, "המכשיר שוחרר מניהול. כעת ניתן להסיר את האפליקציה.", Toast.LENGTH_LONG).show();
            });
        } catch (Exception e) {
            handler.post(() -> Toast.makeText(this, "שגיאה בשחרור: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    private void showRemoteMessageOverlay(String msgText) {
        handler.post(() -> {
            if (windowManager == null || !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "הודעה מהמנהל: " + msgText, Toast.LENGTH_LONG).show();
                return;
            }

            if (messageOverlay != null && messageOverlay.getWindowToken() != null) {
                try {
                    windowManager.removeView(messageOverlay);
                } catch (Exception ignored) {}
            }

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(48, 44, 48, 44);
            box.setGravity(Gravity.CENTER_HORIZONTAL);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#0F172A"));
            bg.setCornerRadius(32f);
            bg.setStroke(4, Color.parseColor("#38BDF8"));
            box.setBackground(bg);

            TextView title = new TextView(this);
            title.setText("📢 הודעה ממנהל המערכת");
            title.setTextColor(Color.parseColor("#38BDF8"));
            title.setTextSize(18f);
            title.setTypeface(null, Typeface.BOLD);
            title.setGravity(Gravity.CENTER);
            box.addView(title);

            TextView body = new TextView(this);
            body.setText(msgText);
            body.setTextColor(Color.WHITE);
            body.setTextSize(17f);
            body.setGravity(Gravity.CENTER);
            body.setPadding(0, 28, 0, 36);
            box.addView(body);

            Button closeBtn = new Button(this);
            closeBtn.setText("אישור וסגירה");
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setTextSize(15f);
            closeBtn.setTypeface(null, Typeface.BOLD);
            GradientDrawable btnBg = new GradientDrawable();
            btnBg.setColor(Color.parseColor("#0284C7"));
            btnBg.setCornerRadius(20f);
            closeBtn.setBackground(btnBg);
            closeBtn.setPadding(48, 20, 48, 20);

            closeBtn.setOnClickListener(v -> {
                try {
                    windowManager.removeView(box);
                    messageOverlay = null;
                } catch (Exception ignored) {}
            });
            box.addView(closeBtn);

            int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.88),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    layoutFlag,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.CENTER;

            try {
                windowManager.addView(box, params);
                messageOverlay = box;
            } catch (Exception ignored) {}
        });
    }

    private void installSilentUpdate(String apkUrl) {
        if (isUpdating) return;
        isUpdating = true;

        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                URL url = new URL(apkUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.connect();

                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    isUpdating = false;
                    return;
                }

                PackageInstaller packageInstaller = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = packageInstaller.createSession(params);
                PackageInstaller.Session session = packageInstaller.openSession(sessionId);

                try (InputStream in = conn.getInputStream();
                     OutputStream out = session.openWrite("update_pkg", 0, -1)) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = in.read(buffer)) != -1) {
                        out.write(buffer, 0, len);
                    }
                    session.fsync(out);
                }

                Intent intent = new Intent(this, MainActivity.class);
                int flags = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                        ? PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                        : PendingIntent.FLAG_UPDATE_CURRENT;
                PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, flags);

                session.commit(pendingIntent.getIntentSender());
                session.close();
            } catch (Exception e) {
                handler.post(() -> Toast.makeText(this, "שגיאה בעדכון: " + e.getMessage(), Toast.LENGTH_LONG).show());
            } finally {
                isUpdating = false;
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
                .setContentText("המכשיר מנוהל ומוגן")
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setOngoing(true)
                .build();

        startForeground(1, notification);
    }

    private JSONObject collectDeviceTelemetry() {
        JSONObject info = new JSONObject();
        try {
            info.put("model", Build.MANUFACTURER + " " + Build.MODEL);
            info.put("android_ver", "Android " + Build.VERSION.RELEASE);
            info.put("is_owner", dpm.isDeviceOwnerApp(getPackageName()));

            Intent batteryIntent = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batteryIntent != null) {
                int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                int status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int pct = (level >= 0 && scale > 0) ? (int) ((level * 100f) / scale) : -1;
                boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                info.put("battery", pct);
                info.put("charging", charging);
            }

            String netType = "לא מחובר";
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network activeNet = cm.getActiveNetwork();
                NetworkCapabilities caps = cm.getNetworkCapabilities(activeNet);
                if (caps != null) {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) netType = "Wi-Fi";
                    else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) netType = "סלולרי";
                }
            }
            info.put("network", netType);
        } catch (Exception ignored) {}
        return info;
    }

    private void syncDevice() {
        String deviceId = prefs.getString("device_id", "");
        if (deviceId.isEmpty()) {
            statusMessage = "ממתין לרישום משתמש...";
            return;
        }

        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                JSONObject heartbeat = new JSONObject();
                heartbeat.put("last_seen", System.currentTimeMillis());
                heartbeat.put("device_info", collectDeviceTelemetry());
                sendPatch(FIREBASE_BASE + "/devices/" + deviceId + ".json", heartbeat.toString());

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

                    if (deviceData.has("commands") && !deviceData.isNull("commands")) {
                        JSONObject cmds = deviceData.getJSONObject("commands");

                        if (cmds.optBoolean("unenroll_device", false)) {
                            sendPatch(FIREBASE_BASE + "/devices/" + deviceId + "/commands.json", "{\"unenroll_device\":false}");
                            releaseDeviceOwnership(deviceId);
                            return;
                        }

                        if (cmds.optBoolean("lock_now", false)) {
                            if (dpm.isDeviceOwnerApp(getPackageName()) || dpm.isAdminActive(adminComponent)) {
                                dpm.lockNow();
                            }
                            sendPatch(FIREBASE_BASE + "/devices/" + deviceId + "/commands.json", "{\"lock_now\":false}");
                        }

                        if (cmds.optBoolean("refresh_apps", false)) {
                            appsUploaded = false;
                            sendPatch(FIREBASE_BASE + "/devices/" + deviceId + "/commands.json", "{\"refresh_apps\":false}");
                        }

                        String popupMsg = cmds.optString("popup_message", "");
                        if (!popupMsg.isEmpty() && !popupMsg.equals("null")) {
                            showRemoteMessageOverlay(popupMsg);
                            sendPatch(FIREBASE_BASE + "/devices/" + deviceId + "/commands.json", "{\"popup_message\":\"\"}");
                        }

                        String updateUrl = cmds.optString("update_apk_url", "");
                        if (!updateUrl.isEmpty() && !updateUrl.equals("null")) {
                            sendPatch(FIREBASE_BASE + "/devices/" + deviceId + "/commands.json", "{\"update_apk_url\":\"\"}");
                            installSilentUpdate(updateUrl);
                        }
                    }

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

                if (!appsUploaded) {
                    uploadDeviceInventory(deviceId);
                    appsUploaded = true;
                }

                applyPolicies(blockedList, restrictionsObj);
            } catch (Exception e) {
                statusMessage = "שגיאת סנכרון: " + e.getMessage();
            }
        });
    }

    private void sendPatch(String targetUrl, String jsonBody) throws Exception {
        URL url = new URL(targetUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
        }
        conn.getResponseCode();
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

        sendPatch(FIREBASE_BASE + "/devices/" + deviceId + ".json", payload.toString());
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
        isOwnerActive = dpm.isDeviceOwnerApp(getPackageName());
        statusMessage = isOwnerActive ? "המכשיר מוגן ומנוהל" : "ממתין להפעלת הרשאת מנהל";

        int activeCount = 0;
        if (isOwnerActive) {
            dpm.setUninstallBlocked(adminComponent, getPackageName(), true);

            boolean disableCamera = restrictions.optBoolean("disable_camera", false);
            isCameraBlocked = disableCamera;
            try {
                dpm.setCameraDisabled(adminComponent, disableCamera);
                if (disableCamera) activeCount++;
            } catch (Exception ignored) {}

            for (String key : ALL_RESTRICTIONS) {
                boolean shouldBlock = restrictions.optBoolean(key, false);
                setRestrictionState(key, shouldBlock);
                if (shouldBlock) activeCount++;
            }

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
        activeRestrictionsCount = activeCount;

        PackageManager pm = getPackageManager();
        List<BlockedAppInfo> infoList = new ArrayList<>();
        for (String pkg : blockedApps) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES);
                String label = pm.getApplicationLabel(info).toString();
                Drawable icon = pm.getApplicationIcon(info);
                infoList.add(new BlockedAppInfo(label, icon));
            } catch (Exception e) {
                infoList.add(new BlockedAppInfo(pkg, pm.getDefaultActivityIcon()));
            }
        }
        infoList.sort(Comparator.comparing(a -> a.label));
        blockedAppsInfo = infoList;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (windowManager != null && floatingBadge != null && floatingBadge.getWindowToken() != null) {
            windowManager.removeView(floatingBadge);
        }
        if (windowManager != null && messageOverlay != null && messageOverlay.getWindowToken() != null) {
            windowManager.removeView(messageOverlay);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
