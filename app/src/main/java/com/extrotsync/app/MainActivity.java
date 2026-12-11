package com.extrotsync.app;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int SHIZUKU_REQ_CODE = 1001;
    private static final String PREFS_NAME = "ext_rot_sync_prefs";
    private static final String KEY_PORTRAIT_ROT = "portrait_rot";
    private static final String KEY_LANDSCAPE_ROT = "landscape_rot";
    private static final String KEY_FORCE_ALL_APPS = "force_all_apps";
    private static final String KEY_AUTO_APPLY_RES = "auto_apply_res";
    private static final String KEY_RES_PRESET = "res_preset"; // "native", "1080p", "2k", "4k", "custom"
    private static final String KEY_RES_WIDTH = "res_width";
    private static final String KEY_RES_HEIGHT = "res_height";
    private static final String KEY_RES_DPI = "res_dpi";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private IShellService shellService;
    private boolean serviceBound = false;
    private boolean daemonRunning = false;
    private boolean busy = false;

    private int portraitRot = 3;
    private int landscapeRot = 0;
    private boolean forceAllApps = true;
    private boolean autoApplyRes = false;
    private String resPreset = "2k";
    private int resWidth = 1440;
    private int resHeight = 2560;
    private int resDpi = 420;

    private TextView tvShizukuStatus;
    private TextView tvDaemonStatus;
    private TextView tvResolutionInfo;
    private TextView tvDisplayInfo;
    private TextView tvLog;
    private Button btnPrimary;
    private Button btnCalibrate;
    private Button btnRefresh;
    private Button btnPort270;
    private Button btnPort90;
    private Button btnLand0;
    private Button btnLand180;
    private Button btnPresetNative;
    private Button btnPreset1080;
    private Button btnPreset2k;
    private Button btnPreset4k;
    private Button btnApplyRes;
    private Button btnResetRes;
    private EditText etWidth;
    private EditText etHeight;
    private EditText etDpi;
    private Switch swForceRotate;
    private Switch swAutoRes;

    private Shizuku.UserServiceArgs userServiceArgs;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> mainHandler.post(() -> {
        updateShizukuStateAndBind();
        updateUiState();
    });

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> mainHandler.post(() -> {
        shellService = null;
        serviceBound = false;
        daemonRunning = false;
        updateUiState();
    });

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> mainHandler.post(() -> {
                if (requestCode == SHIZUKU_REQ_CODE) {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        bindShellService();
                    } else {
                        Toast.makeText(this, "未授予 Shizuku 权限", Toast.LENGTH_SHORT).show();
                    }
                    updateUiState();
                }
            });

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            shellService = IShellService.Stub.asInterface(binder);
            serviceBound = true;
            mainHandler.post(() -> {
                updateUiState();
                refreshStatus();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            shellService = null;
            serviceBound = false;
            mainHandler.post(MainActivity.this::updateUiState);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        portraitRot = prefs.getInt(KEY_PORTRAIT_ROT, 3);
        landscapeRot = prefs.getInt(KEY_LANDSCAPE_ROT, 0);
        forceAllApps = prefs.getBoolean(KEY_FORCE_ALL_APPS, true);
        autoApplyRes = prefs.getBoolean(KEY_AUTO_APPLY_RES, false);
        resPreset = prefs.getString(KEY_RES_PRESET, "2k");
        resWidth = prefs.getInt(KEY_RES_WIDTH, 1440);
        resHeight = prefs.getInt(KEY_RES_HEIGHT, 2560);
        resDpi = prefs.getInt(KEY_RES_DPI, 420);

        userServiceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(this, ShellUserService.class))
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE);

        buildUi();

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addRequestPermissionResultListener(permissionResultListener);

        updateShizukuStateAndBind();
        updateUiState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateShizukuStateAndBind();
        if (shellService != null) {
            refreshStatus();
        } else {
            updateUiState();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        if (serviceBound) {
            try {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true);
            } catch (Throwable ignored) {
            }
            serviceBound = false;
        }
        executor.shutdownNow();
    }

    private void buildUi() {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(Color.parseColor("#0F131A"));
        scrollView.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        int pad = dp(20);
        root.setPadding(pad, dp(42), pad, dp(28));
        scrollView.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("外接屏旋转同步");
        title.setTextColor(Color.parseColor("#F4F7FB"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("外接便携屏自动旋转 + 分辨率控制（v" + BuildConfig.VERSION_NAME + "）");
        subtitle.setTextColor(Color.parseColor("#8D99AE"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitle.setPadding(0, dp(4), 0, dp(18));
        root.addView(subtitle);

        // Status Card
        LinearLayout statusCard = makeCard();
        root.addView(statusCard);

        tvShizukuStatus = makeInfoRow(statusCard, "Shizuku 状态", "检测中...");
        tvDaemonStatus = makeInfoRow(statusCard, "同步服务", "未检测");
        tvResolutionInfo = makeInfoRow(statusCard, "主屏分辨率", "未检测");
        tvDisplayInfo = makeInfoRow(statusCard, "屏幕状态", "等待连接 Shizuku");

        // Primary Button
        btnPrimary = makeButton("检测中...", "#2563EB", "#FFFFFF");
        btnPrimary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnPrimary.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams primaryLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        primaryLp.topMargin = dp(16);
        root.addView(btnPrimary, primaryLp);
        btnPrimary.setOnClickListener(v -> onPrimaryClick());

        // Secondary Row
        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = dp(10);
        root.addView(secRow, secLp);

        btnCalibrate = makeButton("立即校准画面", "#1E293B", "#E2E8F0");
        LinearLayout.LayoutParams halfLeft = new LinearLayout.LayoutParams(0, dp(46), 1f);
        halfLeft.rightMargin = dp(6);
        secRow.addView(btnCalibrate, halfLeft);
        btnCalibrate.setOnClickListener(v -> runCalibrate());

        btnRefresh = makeButton("刷新状态", "#1E293B", "#E2E8F0");
        LinearLayout.LayoutParams halfRight = new LinearLayout.LayoutParams(0, dp(46), 1f);
        halfRight.leftMargin = dp(6);
        secRow.addView(btnRefresh, halfRight);
        btnRefresh.setOnClickListener(v -> refreshStatus());

        // Force Rotate Card
        LinearLayout forceCard = makeCard();
        LinearLayout.LayoutParams forceCardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        forceCardLp.topMargin = dp(16);
        root.addView(forceCard, forceCardLp);

        LinearLayout forceRow = new LinearLayout(this);
        forceRow.setOrientation(LinearLayout.HORIZONTAL);
        forceRow.setGravity(Gravity.CENTER_VERTICAL);
        forceCard.addView(forceRow);

        LinearLayout forceTextCol = new LinearLayout(this);
        forceTextCol.setOrientation(LinearLayout.VERTICAL);
        forceRow.addView(forceTextCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView forceTitle = new TextView(this);
        forceTitle.setText("强制全应用自动旋转");
        forceTitle.setTextColor(Color.parseColor("#E2E8F0"));
        forceTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        forceTitle.setTypeface(Typeface.DEFAULT_BOLD);
        forceTextCol.addView(forceTitle);

        TextView forceDesc = new TextView(this);
        forceDesc.setText("让抖音等锁竖屏 App 也能横竖旋转");
        forceDesc.setTextColor(Color.parseColor("#94A3B8"));
        forceDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        forceDesc.setPadding(0, dp(3), dp(8), 0);
        forceTextCol.addView(forceDesc);

        swForceRotate = new Switch(this);
        swForceRotate.setChecked(forceAllApps);
        swForceRotate.setOnCheckedChangeListener((buttonView, isChecked) -> onForceRotateToggle(isChecked));
        forceRow.addView(swForceRotate);

        // Resolution & DPI Card (Replaces SecondScreen)
        LinearLayout resCard = makeCard();
        LinearLayout.LayoutParams resCardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        resCardLp.topMargin = dp(16);
        root.addView(resCard, resCardLp);

        TextView resTitle = new TextView(this);
        resTitle.setText("分辨率与 DPI 设置（可替代 SecondScreen）");
        resTitle.setTextColor(Color.parseColor("#E2E8F0"));
        resTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        resTitle.setTypeface(Typeface.DEFAULT_BOLD);
        resCard.addView(resTitle);

        TextView resSub = new TextView(this);
        resSub.setText("按竖屏短边 × 长边填写，如 2K 屏填 1440 × 2560，4K 填 2160 × 3840");
        resSub.setTextColor(Color.parseColor("#94A3B8"));
        resSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        resSub.setPadding(0, dp(3), 0, dp(10));
        resCard.addView(resSub);

        // Presets row
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        resCard.addView(presetRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        btnPresetNative = makeButton("原生", "#1E293B", "#E2E8F0");
        btnPreset1080 = makeButton("1080P", "#1E293B", "#E2E8F0");
        btnPreset2k = makeButton("2K 推荐", "#1E293B", "#E2E8F0");
        btnPreset4k = makeButton("4K", "#1E293B", "#E2E8F0");

        Button[] presetBtns = new Button[]{btnPresetNative, btnPreset1080, btnPreset2k, btnPreset4k};
        for (int i = 0; i < presetBtns.length; i++) {
            presetBtns[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (i > 0) plp.leftMargin = dp(6);
            presetRow.addView(presetBtns[i], plp);
        }

        btnPresetNative.setOnClickListener(v -> selectPreset("native", 1080, 1920, 420));
        btnPreset1080.setOnClickListener(v -> selectPreset("1080p", 1080, 1920, 420));
        btnPreset2k.setOnClickListener(v -> selectPreset("2k", 1440, 2560, 420));
        btnPreset4k.setOnClickListener(v -> selectPreset("4k", 2160, 3840, 480));

        // Custom inputs row
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams inRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inRowLp.topMargin = dp(10);
        resCard.addView(inputRow, inRowLp);

        etWidth = makeNumberInput("宽(短边)", String.valueOf(resWidth));
        etHeight = makeNumberInput("高(长边)", String.valueOf(resHeight));
        etDpi = makeNumberInput("DPI", String.valueOf(resDpi));

        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        wLp.rightMargin = dp(6);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        hLp.rightMargin = dp(6);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, dp(42), 0.85f);
        inputRow.addView(etWidth, wLp);
        inputRow.addView(etHeight, hLp);
        inputRow.addView(etDpi, dLp);

        // Apply / Reset buttons
        LinearLayout resActionRow = new LinearLayout(this);
        resActionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams resActLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        resActLp.topMargin = dp(10);
        resCard.addView(resActionRow, resActLp);

        btnApplyRes = makeButton("应用分辨率与 DPI", "#2563EB", "#FFFFFF");
        LinearLayout.LayoutParams applyLp = new LinearLayout.LayoutParams(0, dp(42), 1.3f);
        applyLp.rightMargin = dp(6);
        resActionRow.addView(btnApplyRes, applyLp);
        btnApplyRes.setOnClickListener(v -> applyResolutionFromInputs());

        btnResetRes = makeButton("恢复原生默认", "#334155", "#E2E8F0");
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        resetLp.leftMargin = dp(6);
        resActionRow.addView(btnResetRes, resetLp);
        btnResetRes.setOnClickListener(v -> resetResolution());

        // Auto apply/reset switch
        LinearLayout autoResRow = new LinearLayout(this);
        autoResRow.setOrientation(LinearLayout.HORIZONTAL);
        autoResRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams autoResLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        autoResLp.topMargin = dp(12);
        resCard.addView(autoResRow, autoResLp);

        TextView autoResText = new TextView(this);
        autoResText.setText("启停同步时自动应用 / 恢复分辨率");
        autoResText.setTextColor(Color.parseColor("#CBD5E1"));
        autoResText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        autoResRow.addView(autoResText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        swAutoRes = new Switch(this);
        swAutoRes.setChecked(autoApplyRes);
        swAutoRes.setOnCheckedChangeListener((buttonView, isChecked) -> {
            autoApplyRes = isChecked;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean(KEY_AUTO_APPLY_RES, isChecked).apply();
        });
        autoResRow.addView(swAutoRes);

        // Angle Settings Card
        LinearLayout angleCard = makeCard();
        LinearLayout.LayoutParams angleCardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        angleCardLp.topMargin = dp(16);
        root.addView(angleCard, angleCardLp);

        TextView angleTitle = new TextView(this);
        angleTitle.setText("方向校准（如果画面上下倒置可切换）");
        angleTitle.setTextColor(Color.parseColor("#E2E8F0"));
        angleTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        angleTitle.setTypeface(Typeface.DEFAULT_BOLD);
        angleTitle.setPadding(0, 0, 0, dp(10));
        angleCard.addView(angleTitle);

        TextView portLabel = new TextView(this);
        portLabel.setText("竖屏时外接屏角度");
        portLabel.setTextColor(Color.parseColor("#94A3B8"));
        portLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        angleCard.addView(portLabel);

        LinearLayout portRow = new LinearLayout(this);
        portRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(6);
        rowLp.bottomMargin = dp(12);
        angleCard.addView(portRow, rowLp);

        btnPort270 = makeButton("270°（默认）", "#1E293B", "#E2E8F0");
        btnPort90 = makeButton("90°（反向）", "#1E293B", "#E2E8F0");
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        b1.rightMargin = dp(6);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        b2.leftMargin = dp(6);
        portRow.addView(btnPort270, b1);
        portRow.addView(btnPort90, b2);
        btnPort270.setOnClickListener(v -> setPortraitRot(3));
        btnPort90.setOnClickListener(v -> setPortraitRot(1));

        TextView landLabel = new TextView(this);
        landLabel.setText("横屏时外接屏角度");
        landLabel.setTextColor(Color.parseColor("#94A3B8"));
        landLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        angleCard.addView(landLabel);

        LinearLayout landRow = new LinearLayout(this);
        landRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp2.topMargin = dp(6);
        angleCard.addView(landRow, rowLp2);

        btnLand0 = makeButton("0°（默认）", "#1E293B", "#E2E8F0");
        btnLand180 = makeButton("180°（倒置）", "#1E293B", "#E2E8F0");
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        b3.rightMargin = dp(6);
        LinearLayout.LayoutParams b4 = new LinearLayout.LayoutParams(0, dp(40), 1f);
        b4.leftMargin = dp(6);
        landRow.addView(btnLand0, b3);
        landRow.addView(btnLand180, b4);
        btnLand0.setOnClickListener(v -> setLandscapeRot(0));
        btnLand180.setOnClickListener(v -> setLandscapeRot(2));

        // Log Card
        LinearLayout logCard = makeCard();
        LinearLayout.LayoutParams logCardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        logCardLp.topMargin = dp(16);
        root.addView(logCard, logCardLp);

        TextView logTitle = new TextView(this);
        logTitle.setText("最近运行日志");
        logTitle.setTextColor(Color.parseColor("#E2E8F0"));
        logTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logTitle.setPadding(0, 0, 0, dp(8));
        logCard.addView(logTitle);

        tvLog = new TextView(this);
        tvLog.setText("暂无日志");
        tvLog.setTextColor(Color.parseColor("#94A3B8"));
        tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setLineSpacing(dp(2), 1.0f);
        logCard.addView(tvLog);

        setContentView(scrollView);
        updateAngleButtons();
        updatePresetButtons();
    }

    private EditText makeNumberInput(String hint, String value) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.parseColor("#F8FAFC"));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        et.setGravity(Gravity.CENTER);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setSingleLine(true);
        et.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0F172A"));
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.parseColor("#334155"));
        et.setBackground(bg);
        return et;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#18202C"));
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Color.parseColor("#263244"));
        card.setBackground(bg);
        return card;
    }

    private TextView makeInfoRow(LinearLayout parent, String label, String initialVal) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextColor(Color.parseColor("#94A3B8"));
        tvLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(tvLabel, new LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvVal = new TextView(this);
        tvVal.setText(initialVal);
        tvVal.setTextColor(Color.parseColor("#F1F5F9"));
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(tvVal, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        parent.addView(row);
        return tvVal;
    }

    private Button makeButton(String text, String bgHex, String textHex) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(Color.parseColor(textHex));
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        setButtonBg(btn, bgHex);
        return btn;
    }

    private void setButtonBg(View btn, String bgHex) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(12));
        btn.setBackground(bg);
    }

    private void updateAngleButtons() {
        setButtonBg(btnPort270, portraitRot == 3 ? "#2563EB" : "#1E293B");
        setButtonBg(btnPort90, portraitRot == 1 ? "#2563EB" : "#1E293B");
        setButtonBg(btnLand0, landscapeRot == 0 ? "#2563EB" : "#1E293B");
        setButtonBg(btnLand180, landscapeRot == 2 ? "#2563EB" : "#1E293B");
    }

    private void updatePresetButtons() {
        setButtonBg(btnPresetNative, "native".equals(resPreset) ? "#2563EB" : "#1E293B");
        setButtonBg(btnPreset1080, "1080p".equals(resPreset) ? "#2563EB" : "#1E293B");
        setButtonBg(btnPreset2k, "2k".equals(resPreset) ? "#2563EB" : "#1E293B");
        setButtonBg(btnPreset4k, "4k".equals(resPreset) ? "#2563EB" : "#1E293B");
    }

    private void selectPreset(String preset, int w, int h, int dpi) {
        resPreset = preset;
        resWidth = w;
        resHeight = h;
        resDpi = dpi;
        etWidth.setText(String.valueOf(w));
        etHeight.setText(String.valueOf(h));
        etDpi.setText(String.valueOf(dpi));
        saveResPrefs();
        updatePresetButtons();
    }

    private void saveResPrefs() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_RES_PRESET, resPreset)
                .putInt(KEY_RES_WIDTH, resWidth)
                .putInt(KEY_RES_HEIGHT, resHeight)
                .putInt(KEY_RES_DPI, resDpi)
                .apply();
    }

    private boolean readAndValidateResInputs() {
        try {
            int w = Integer.parseInt(etWidth.getText().toString().trim());
            int h = Integer.parseInt(etHeight.getText().toString().trim());
            int d = Integer.parseInt(etDpi.getText().toString().trim());
            if (w < 480 || w > 4320 || h < 800 || h > 7680 || d < 120 || d > 960) {
                Toast.makeText(this, "参数超出安全范围（宽 480~4320，高 800~7680，DPI 120~960）", Toast.LENGTH_LONG).show();
                return false;
            }
            if (w != resWidth || h != resHeight || d != resDpi) {
                resPreset = "custom";
            }
            resWidth = w;
            resHeight = h;
            resDpi = d;
            saveResPrefs();
            updatePresetButtons();
            return true;
        } catch (NumberFormatException e) {
            Toast.makeText(this, "请输入有效的数字分辨率和 DPI", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void applyResolutionFromInputs() {
        if (shellService == null || busy) return;
        if ("native".equals(resPreset)) {
            resetResolution();
            return;
        }
        if (!readAndValidateResInputs()) return;
        busy = true;
        updateUiState();
        final int w = resWidth;
        final int h = resHeight;
        final int d = resDpi;
        executor.execute(() -> {
            String msg;
            try {
                shellService.runCommand("wm size " + w + "x" + h + " && wm density " + d);
                shellService.runCommand("sleep 0.25 && [ -f " + ScriptTemplate.SCRIPT_PATH + " ] && sh " + ScriptTemplate.SCRIPT_PATH + " once");
                msg = "已应用分辨率 " + w + "×" + h + " @ " + d + "dpi";
            } catch (Exception e) {
                msg = "应用失败: " + e.getMessage();
            }
            final String toastMsg = msg;
            mainHandler.post(() -> {
                busy = false;
                Toast.makeText(MainActivity.this, toastMsg, Toast.LENGTH_SHORT).show();
                refreshStatus();
            });
        });
    }

    private void resetResolution() {
        if (shellService == null || busy) return;
        busy = true;
        updateUiState();
        executor.execute(() -> {
            String msg;
            try {
                shellService.runCommand("wm size reset && wm density reset");
                shellService.runCommand("sleep 0.25 && [ -f " + ScriptTemplate.SCRIPT_PATH + " ] && sh " + ScriptTemplate.SCRIPT_PATH + " once");
                msg = "已恢复原生默认分辨率与 DPI";
            } catch (Exception e) {
                msg = "恢复失败: " + e.getMessage();
            }
            final String toastMsg = msg;
            mainHandler.post(() -> {
                busy = false;
                Toast.makeText(MainActivity.this, toastMsg, Toast.LENGTH_SHORT).show();
                refreshStatus();
            });
        });
    }

    private void onForceRotateToggle(boolean enabled) {
        forceAllApps = enabled;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean(KEY_FORCE_ALL_APPS, enabled).apply();
        if (enabled) {
            if (daemonRunning) {
                ensureOverlayAndStartForceService();
            }
        } else {
            stopForceService();
        }
    }

    private void ensureOverlayAndStartForceService() {
        if (Settings.canDrawOverlays(this)) {
            startForceService();
            return;
        }
        if (shellService != null) {
            executor.execute(() -> {
                try {
                    shellService.runCommand("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow");
                } catch (Exception ignored) {
                }
                mainHandler.post(() -> {
                    if (Settings.canDrawOverlays(MainActivity.this)) {
                        startForceService();
                    } else {
                        Toast.makeText(MainActivity.this, "请授予悬浮窗权限以启用强制全应用旋转", Toast.LENGTH_LONG).show();
                        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    }
                });
            });
        } else {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        }
    }

    private void startForceService() {
        try {
            startForegroundService(new Intent(this, ForceRotateService.class));
        } catch (Throwable t) {
            Toast.makeText(this, "启动强制旋转服务失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void stopForceService() {
        try {
            stopService(new Intent(this, ForceRotateService.class));
        } catch (Throwable ignored) {
        }
    }

    private void setPortraitRot(int rot) {
        if (portraitRot == rot) return;
        portraitRot = rot;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(KEY_PORTRAIT_ROT, rot).apply();
        updateAngleButtons();
        if (daemonRunning && shellService != null) {
            startSyncDaemon();
        }
    }

    private void setLandscapeRot(int rot) {
        if (landscapeRot == rot) return;
        landscapeRot = rot;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(KEY_LANDSCAPE_ROT, rot).apply();
        updateAngleButtons();
        if (daemonRunning && shellService != null) {
            startSyncDaemon();
        }
    }

    private boolean isShizukuAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean hasShizukuPermission() {
        try {
            return isShizukuAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void updateShizukuStateAndBind() {
        if (isShizukuAlive() && hasShizukuPermission() && !serviceBound && shellService == null) {
            bindShellService();
        }
    }

    private void bindShellService() {
        try {
            Shizuku.bindUserService(userServiceArgs, serviceConnection);
        } catch (Throwable t) {
            Toast.makeText(this, "绑定 Shizuku 服务失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void updateUiState() {
        boolean alive = isShizukuAlive();
        boolean granted = hasShizukuPermission();

        if (!alive) {
            tvShizukuStatus.setText("未启动（请先在 Shizuku 中开启）");
            tvShizukuStatus.setTextColor(Color.parseColor("#F87171"));
            tvDaemonStatus.setText("需先启动 Shizuku");
            tvDaemonStatus.setTextColor(Color.parseColor("#94A3B8"));
            btnPrimary.setText("打开 Shizuku");
            setButtonBg(btnPrimary, "#D97706");
            btnPrimary.setEnabled(!busy);
            btnCalibrate.setEnabled(false);
            btnApplyRes.setEnabled(false);
            btnResetRes.setEnabled(false);
            btnRefresh.setEnabled(true);
            return;
        }

        if (!granted) {
            tvShizukuStatus.setText("已运行，等待授权");
            tvShizukuStatus.setTextColor(Color.parseColor("#FBBF24"));
            tvDaemonStatus.setText("需授权后读取");
            tvDaemonStatus.setTextColor(Color.parseColor("#94A3B8"));
            btnPrimary.setText("授权 Shizuku 权限");
            setButtonBg(btnPrimary, "#2563EB");
            btnPrimary.setEnabled(!busy);
            btnCalibrate.setEnabled(false);
            btnApplyRes.setEnabled(false);
            btnResetRes.setEnabled(false);
            btnRefresh.setEnabled(true);
            return;
        }

        if (shellService == null) {
            tvShizukuStatus.setText("已授权，正在连接服务...");
            tvShizukuStatus.setTextColor(Color.parseColor("#60A5FA"));
            btnPrimary.setText("正在连接 Shizuku...");
            setButtonBg(btnPrimary, "#334155");
            btnPrimary.setEnabled(false);
            btnCalibrate.setEnabled(false);
            btnApplyRes.setEnabled(false);
            btnResetRes.setEnabled(false);
            btnRefresh.setEnabled(true);
            return;
        }

        tvShizukuStatus.setText("已连接就绪");
        tvShizukuStatus.setTextColor(Color.parseColor("#4ADE80"));

        btnPrimary.setEnabled(!busy);
        btnCalibrate.setEnabled(!busy);
        btnApplyRes.setEnabled(!busy);
        btnResetRes.setEnabled(!busy);
        btnRefresh.setEnabled(!busy);

        if (busy) {
            btnPrimary.setText("正在执行...");
            setButtonBg(btnPrimary, "#475569");
        } else if (daemonRunning) {
            btnPrimary.setText("停止自动旋转同步");
            setButtonBg(btnPrimary, "#DC2626");
        } else {
            btnPrimary.setText("启用自动旋转同步");
            setButtonBg(btnPrimary, "#16A34A");
        }
    }

    private void onPrimaryClick() {
        if (!isShizukuAlive()) {
            Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) {
                startActivity(launch);
            } else {
                Toast.makeText(this, "未安装 Shizuku，请先安装 Shizuku", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (!hasShizukuPermission()) {
            try {
                Shizuku.requestPermission(SHIZUKU_REQ_CODE);
            } catch (Throwable t) {
                Toast.makeText(this, "请求权限失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (shellService == null) {
            bindShellService();
            return;
        }
        if (daemonRunning) {
            stopSyncDaemon();
        } else {
            startSyncDaemon();
        }
    }

    private void startSyncDaemon() {
        if (shellService == null || busy) return;
        if (autoApplyRes && !"native".equals(resPreset)) {
            if (!readAndValidateResInputs()) return;
        }
        busy = true;
        updateUiState();
        final int pRot = portraitRot;
        final int lRot = landscapeRot;
        final boolean needForce = forceAllApps;
        final boolean needRes = autoApplyRes;
        final String preset = resPreset;
        final int w = resWidth;
        final int h = resHeight;
        final int d = resDpi;
        executor.execute(() -> {
            String msg;
            boolean started = false;
            try {
                if (needForce) {
                    shellService.runCommand("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow");
                }
                if (needRes) {
                    if ("native".equals(preset)) {
                        shellService.runCommand("wm size reset && wm density reset");
                    } else {
                        shellService.runCommand("wm size " + w + "x" + h + " && wm density " + d);
                    }
                }
                String script = ScriptTemplate.build(pRot, lRot);
                boolean ok = shellService.writeScript(ScriptTemplate.SCRIPT_PATH, script);
                if (!ok) {
                    msg = "写入脚本失败";
                } else {
                    String out = shellService.runCommand("sh " + ScriptTemplate.SCRIPT_PATH + " start");
                    started = out.contains("Started");
                    msg = started ? "已启用自动旋转同步" : ("启动结果: " + out);
                }
            } catch (Exception e) {
                msg = "执行失败: " + e.getMessage();
            }
            final String toastMsg = msg;
            final boolean fStarted = started;
            mainHandler.post(() -> {
                busy = false;
                if (fStarted) {
                    if (needForce) {
                        ensureOverlayAndStartForceService();
                    } else {
                        stopForceService();
                    }
                }
                Toast.makeText(MainActivity.this, toastMsg, Toast.LENGTH_SHORT).show();
                refreshStatus();
            });
        });
    }

    private void stopSyncDaemon() {
        if (shellService == null || busy) return;
        busy = true;
        updateUiState();
        stopForceService();
        final boolean needResetRes = autoApplyRes;
        executor.execute(() -> {
            String msg;
            try {
                String out = shellService.runCommand("sh " + ScriptTemplate.SCRIPT_PATH + " stop");
                if (needResetRes) {
                    shellService.runCommand("wm size reset && wm density reset");
                }
                msg = out.contains("Stopped") ? "已停止同步服务" : out;
            } catch (Exception e) {
                msg = "停止失败: " + e.getMessage();
            }
            final String toastMsg = msg;
            mainHandler.post(() -> {
                busy = false;
                Toast.makeText(MainActivity.this, toastMsg, Toast.LENGTH_SHORT).show();
                refreshStatus();
            });
        });
    }

    private void runCalibrate() {
        if (shellService == null || busy) return;
        busy = true;
        updateUiState();
        final int pRot = portraitRot;
        final int lRot = landscapeRot;
        executor.execute(() -> {
            String msg;
            try {
                shellService.writeScript(ScriptTemplate.SCRIPT_PATH, ScriptTemplate.build(pRot, lRot));
                shellService.runCommand("sh " + ScriptTemplate.SCRIPT_PATH + " once");
                msg = "已完成画面方向与偏移校准";
            } catch (Exception e) {
                msg = "校准失败: " + e.getMessage();
            }
            final String toastMsg = msg;
            mainHandler.post(() -> {
                busy = false;
                Toast.makeText(MainActivity.this, toastMsg, Toast.LENGTH_SHORT).show();
                refreshStatus();
            });
        });
    }

    private void refreshStatus() {
        if (!isShizukuAlive() || !hasShizukuPermission()) {
            updateUiState();
            return;
        }
        if (shellService == null) {
            bindShellService();
            updateUiState();
            return;
        }
        executor.execute(() -> {
            try {
                String check = shellService.runCommand("[ -f " + ScriptTemplate.SCRIPT_PATH + " ] && echo OK || echo NO");
                if (!check.contains("OK")) {
                    shellService.writeScript(ScriptTemplate.SCRIPT_PATH, ScriptTemplate.build(portraitRot, landscapeRot));
                }
                String out = shellService.runCommand("sh " + ScriptTemplate.SCRIPT_PATH + " status");
                parseAndDisplayStatus(out);
            } catch (Exception e) {
                mainHandler.post(() -> {
                    tvDaemonStatus.setText("查询失败: " + e.getMessage());
                    updateUiState();
                });
            }
        });
    }

    private void parseAndDisplayStatus(String out) {
        boolean running = false;
        String pid = "";
        String stateLine = "";
        String mirrorLine = "";
        String wmSizeLine = "";
        String wmDensityLine = "";
        StringBuilder logBuilder = new StringBuilder();
        boolean inLog = false;

        for (String line : out.split("\n")) {
            if (inLog) {
                if (logBuilder.length() > 0) logBuilder.append('\n');
                logBuilder.append(line);
                continue;
            }
            if (line.startsWith("RUNNING:")) {
                running = true;
                pid = line.substring("RUNNING:".length()).trim();
            } else if (line.startsWith("Running (pid=")) {
                running = true;
                pid = line.replace("Running (pid=", "").replace(")", "").trim();
            } else if (line.startsWith("STATE:")) {
                stateLine = line.substring("STATE:".length()).trim();
            } else if (line.startsWith("MIRROR:")) {
                mirrorLine = line.substring("MIRROR:".length()).trim();
            } else if (line.startsWith("WMSIZE:")) {
                wmSizeLine = line.substring("WMSIZE:".length()).trim();
            } else if (line.startsWith("WMDENSITY:")) {
                wmDensityLine = line.substring("WMDENSITY:".length()).trim();
            } else if (line.equals("LOG_BEGIN") || line.startsWith("--- Recent log")) {
                inLog = true;
            }
        }

        final boolean fRunning = running;
        final String fPid = pid;
        final String fResSummary = formatResSummary(wmSizeLine, wmDensityLine);
        final String fDisplaySummary = formatDisplaySummary(stateLine, mirrorLine);
        final String fLog = logBuilder.length() > 0 ? logBuilder.toString() : "暂无日志";

        mainHandler.post(() -> {
            daemonRunning = fRunning;
            if (fRunning) {
                String forceTag = ForceRotateService.isRunning ? " + 强制全应用旋转" : "";
                tvDaemonStatus.setText("运行中（PID " + fPid + forceTag + "）");
                tvDaemonStatus.setTextColor(Color.parseColor("#4ADE80"));
            } else {
                tvDaemonStatus.setText("未运行");
                tvDaemonStatus.setTextColor(Color.parseColor("#F87171"));
            }
            tvResolutionInfo.setText(fResSummary);
            tvDisplayInfo.setText(fDisplaySummary);
            tvLog.setText(fLog);
            updateUiState();
        });
    }

    private String formatResSummary(String wmSizeLine, String wmDensityLine) {
        String size = extractLastValue(wmSizeLine, "Override size:", "Physical size:");
        String density = extractLastValue(wmDensityLine, "Override density:", "Physical density:");
        boolean overridden = wmSizeLine.contains("Override size:") || wmDensityLine.contains("Override density:");
        if (size.isEmpty() && density.isEmpty()) return "未获取";
        return (size.isEmpty() ? "?" : size) + " @ " + (density.isEmpty() ? "?" : density) + "dpi"
                + (overridden ? "（已修改）" : "（原生）");
    }

    private String extractLastValue(String raw, String preferredPrefix, String fallbackPrefix) {
        String prefVal = "";
        String fbVal = "";
        for (String part : raw.split(";")) {
            String t = part.trim();
            if (t.startsWith(preferredPrefix)) {
                prefVal = t.substring(preferredPrefix.length()).trim();
            } else if (t.startsWith(fallbackPrefix)) {
                fbVal = t.substring(fallbackPrefix.length()).trim();
            }
        }
        return !prefVal.isEmpty() ? prefVal : fbVal;
    }

    private String formatDisplaySummary(String stateLine, String mirrorLine) {
        String[] parts = stateLine.trim().split("\\s+");
        String base;
        if (parts.length >= 3) {
            String r0Text = rotName(parts[0]);
            String eid = parts[1];
            String rextText = rotName(parts[2]);
            base = "主屏 " + r0Text + " | 外接屏(#" + eid + ") " + rextText;
        } else if (parts.length >= 1 && !parts[0].isEmpty()) {
            base = "主屏 " + rotName(parts[0]) + " | 未检测到外接屏";
        } else {
            base = "未获取到屏幕信息";
        }

        String[] mp = mirrorLine.trim().split("\\s+");
        if (mp.length >= 3) {
            boolean ok = "0.0000".equals(mp[1]) && "0.0000".equals(mp[2]);
            base += ok ? "\n镜像状态：正常满屏（缩放 " + mp[0] + "）"
                    : "\n镜像状态：检测到偏移(" + mp[1] + ", " + mp[2] + ")，可点校准";
        }
        return base;
    }

    private String rotName(String r) {
        switch (r) {
            case "0": return "0°";
            case "1": return "90°";
            case "2": return "180°";
            case "3": return "270°";
            default: return r;
        }
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
