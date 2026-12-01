package com.kiosk.lock;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public class MainActivity extends Activity {

    private SharedPreferences prefs;
    private LinearLayout registerLayout;
    private LinearLayout statusLayout;

    private TextView shieldIcon;
    private TextView statusTitle;
    private TextView userSubtitle;
    private TextView restrictionsBadge;
    private LinearLayout blockedListContainer;
    private Button overlayPermBtn;

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("kiosk_prefs", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0B1120"));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 70, 48, 70);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        buildRegisterUI(root);
        buildDashboardUI(root);

        scroll.addView(root);
        setContentView(scroll);

        if (prefs.contains("device_id")) {
            startProtectionMode();
        } else {
            registerLayout.setVisibility(View.VISIBLE);
            statusLayout.setVisibility(View.GONE);
        }
    }

    private GradientDrawable createCardBackground(String hexColor, int radiusDp, String strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(hexColor));
        gd.setCornerRadius(radiusDp * getResources().getDisplayMetrics().density);
        if (strokeColor != null) {
            gd.setStroke(2, Color.parseColor(strokeColor));
        }
        return gd;
    }

    private void buildRegisterUI(LinearLayout root) {
        registerLayout = new LinearLayout(this);
        registerLayout.setOrientation(LinearLayout.VERTICAL);
        registerLayout.setBackground(createCardBackground("#1E293B", 20, "#334155"));
        registerLayout.setPadding(48, 60, 48, 60);
        registerLayout.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView icon = new TextView(this);
        icon.setText("🛡️");
        icon.setTextSize(46f);
        icon.setPadding(0, 0, 0, 16);
        registerLayout.addView(icon);

        TextView title = new TextView(this);
        title.setText("הפעלת הגנת מכשיר");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22f);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        registerLayout.addView(title);

        TextView desc = new TextView(this);
        desc.setText("הזן את פרטי המשתמש כדי לשייך את המכשיר למערכת הניהול");
        desc.setTextColor(Color.parseColor("#94A3B8"));
        desc.setTextSize(14f);
        desc.setGravity(Gravity.CENTER);
        desc.setPadding(0, 12, 0, 40);
        registerLayout.addView(desc);

        EditText nameInput = createStyledInput("שם מלא", InputType.TYPE_CLASS_TEXT);
        registerLayout.addView(nameInput);

        View spacer1 = new View(this);
        spacer1.setLayoutParams(new LinearLayout.LayoutParams(1, 24));
        registerLayout.addView(spacer1);

        EditText phoneInput = createStyledInput("מספר טלפון", InputType.TYPE_CLASS_PHONE);
        registerLayout.addView(phoneInput);

        View spacer2 = new View(this);
        spacer2.setLayoutParams(new LinearLayout.LayoutParams(1, 40));
        registerLayout.addView(spacer2);

        Button saveBtn = new Button(this);
        saveBtn.setText("הפעל והמשך");
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setTextSize(16f);
        saveBtn.setTypeface(null, Typeface.BOLD);
        saveBtn.setBackground(createCardBackground("#0284C7", 14, null));
        saveBtn.setPadding(0, 28, 0, 28);
        saveBtn.setOnClickListener(v -> {
            String name = nameInput.getText().toString().trim();
            String phone = phoneInput.getText().toString().trim();
            if (name.isEmpty() || phone.isEmpty()) {
                Toast.makeText(this, "נא למלא שם מלא ומספר טלפון", Toast.LENGTH_SHORT).show();
                return;
            }
            String cleanId = phone.replaceAll("[^0-9]", "");
            prefs.edit()
                    .putString("user_name", name)
                    .putString("user_phone", phone)
                    .putString("device_id", cleanId)
                    .apply();

            startProtectionMode();
        });
        registerLayout.addView(saveBtn);

        root.addView(registerLayout);
    }

    private EditText createStyledInput(String hint, int inputType) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setInputType(inputType);
        input.setHintTextColor(Color.parseColor("#64748B"));
        input.setTextColor(Color.WHITE);
        input.setTextSize(16f);
        input.setPadding(36, 30, 36, 30);
        input.setBackground(createCardBackground("#0F172A", 12, "#334155"));
        return input;
    }

    private void buildDashboardUI(LinearLayout root) {
        statusLayout = new LinearLayout(this);
        statusLayout.setOrientation(LinearLayout.VERTICAL);
        statusLayout.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // כרטיס סטטוס ראשי
        LinearLayout topCard = new LinearLayout(this);
        topCard.setOrientation(LinearLayout.VERTICAL);
        topCard.setBackground(createCardBackground("#1E293B", 20, "#334155"));
        topCard.setPadding(44, 48, 44, 48);
        topCard.setGravity(Gravity.CENTER_HORIZONTAL);

        shieldIcon = new TextView(this);
        shieldIcon.setText("🛡️");
        shieldIcon.setTextSize(48f);
        topCard.addView(shieldIcon);

        statusTitle = new TextView(this);
        statusTitle.setTextSize(21f);
        statusTitle.setTypeface(null, Typeface.BOLD);
        statusTitle.setTextColor(Color.WHITE);
        statusTitle.setPadding(0, 12, 0, 6);
        topCard.addView(statusTitle);

        userSubtitle = new TextView(this);
        userSubtitle.setTextSize(14f);
        userSubtitle.setTextColor(Color.parseColor("#94A3B8"));
        topCard.addView(userSubtitle);

        restrictionsBadge = new TextView(this);
        restrictionsBadge.setTextSize(13f);
        restrictionsBadge.setTextColor(Color.parseColor("#38BDF8"));
        restrictionsBadge.setBackground(createCardBackground("#0F172A", 20, "#1E3A8A"));
        restrictionsBadge.setPadding(32, 12, 32, 12);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeParams.setMargins(0, 28, 0, 0);
        restrictionsBadge.setLayoutParams(badgeParams);
        topCard.addView(restrictionsBadge);

        // כפתור לאישור סמל צף במקרה שחסרה הרשאה ידנית
        overlayPermBtn = new Button(this);
        overlayPermBtn.setText("הפעל סמל הגנה צף על המסך");
        overlayPermBtn.setTextColor(Color.WHITE);
        overlayPermBtn.setTextSize(13f);
        overlayPermBtn.setBackground(createCardBackground("#0284C7", 12, null));
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnParams.setMargins(0, 28, 0, 0);
        overlayPermBtn.setLayoutParams(btnParams);
        overlayPermBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });
        topCard.addView(overlayPermBtn);

        statusLayout.addView(topCard);

        // כרטיס רשימת אפליקציות חסומות
        LinearLayout appsCard = new LinearLayout(this);
        appsCard.setOrientation(LinearLayout.VERTICAL);
        appsCard.setBackground(createCardBackground("#1E293B", 20, "#334155"));
        appsCard.setPadding(44, 40, 44, 40);
        LinearLayout.LayoutParams appsCardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        appsCardParams.setMargins(0, 32, 0, 0);
        appsCard.setLayoutParams(appsCardParams);

        TextView listHeader = new TextView(this);
        listHeader.setText("אפליקציות חסומות במכשיר");
        listHeader.setTextColor(Color.WHITE);
        listHeader.setTextSize(17f);
        listHeader.setTypeface(null, Typeface.BOLD);
        listHeader.setPadding(0, 0, 0, 20);
        appsCard.addView(listHeader);

        blockedListContainer = new LinearLayout(this);
        blockedListContainer.setOrientation(LinearLayout.VERTICAL);
        appsCard.addView(blockedListContainer);

        statusLayout.addView(appsCard);
        root.addView(statusLayout);
    }

    private void startProtectionMode() {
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
                refreshUI();
                handler.postDelayed(this, 2000);
            }
        });
    }

    private void refreshUI() {
        String name = prefs.getString("user_name", "");
        String phone = prefs.getString("user_phone", "");
        userSubtitle.setText(name + " • " + phone);

        statusTitle.setText(BlockerService.statusMessage);
        if (BlockerService.isOwnerActive) {
            statusTitle.setTextColor(Color.parseColor("#4ADE80")); // ירוק
            shieldIcon.setText("🛡️");
        } else {
            statusTitle.setTextColor(Color.parseColor("#FBBF24")); // צהוב/כתום
            shieldIcon.setText("⚠️");
        }

        restrictionsBadge.setText("הגבלות מערכת פעילות: " + BlockerService.activeRestrictionsCount);

        // הצגת כפתור הרשאת סמל צף רק אם ההרשאה עדיין לא ניתנה
        overlayPermBtn.setVisibility(Settings.canDrawOverlays(this) ? View.GONE : View.VISIBLE);

        blockedListContainer.removeAllViews();
        List<String> labels = BlockerService.blockedAppLabels;

        if (labels.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("אין אפליקציות חסומות כרגע");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setTextSize(14f);
            blockedListContainer.addView(empty);
        } else {
            for (String appName : labels) {
                TextView item = new TextView(this);
                item.setText("🔒  " + appName);
                item.setTextColor(Color.parseColor("#F8FAFC"));
                item.setTextSize(15f);
                item.setPadding(28, 22, 28, 22);
                item.setBackground(createCardBackground("#0F172A", 12, "#334155"));

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, 0, 14);
                item.setLayoutParams(lp);

                blockedListContainer.addView(item);
            }
        }
    }
}
