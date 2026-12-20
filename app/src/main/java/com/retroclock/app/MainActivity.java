package com.retroclock.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.AudioManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.os.Vibrator;
import java.io.ByteArrayOutputStream;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;

/**
 * RetroClock + PC Remote Control v2.9.1 for Android 2.3.5 (API 10 / Lenovo A278t)
 * - Ultra-clean full-screen UI:
 *   * Top-left big Traffic-Light Status LED (Bright Green = PC Connected, Bright Red = Disconnected)
 *   * Right-edge draggable round menu dot ("≡") opens 2-row floating menu (Tabs + 滚轮/光标 + 设置 + 查更新), auto-collapses in 10s
 * - Dual Keep-Awake Lock: FLAG_KEEP_SCREEN_ON + PowerManager.SCREEN_BRIGHT_WAKE_LOCK so Android 2.3.5 NEVER sleeps/locks
 */
public final class MainActivity extends Activity implements PcRemoteHub.StatusListener {
    private static final int TAB_CLOCK = 0;
    private static final int TAB_TOUCHPAD = 1;
    private static final int TAB_SUNFLOWER = 2;
    private static final int TAB_TOOLBOX = 3;

    private static final long MENU_AUTO_HIDE_MS = 10000L;
    private static final long IDLE_DIM_DELAY_MS = 15000L;
    private static final float ACTIVE_BRIGHTNESS = 0.42f;
    private static final float IDLE_DIM_BRIGHTNESS = 0.06f;
    private static final int[] MEDITATION_PRESETS = { 5, 10, 15, 25, 45 };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private PcRemoteHub remoteHub;
    private LanStatusServer lanServer;
    private PowerManager.WakeLock screenWakeLock;

    private FlipClockView clockView;
    private LinearLayout clockContainer;
    private RemoteControlView remoteView;
    private SunflowerCanvasView sunflowerView;
    private ToolboxView toolboxView;
    private FrameLayout contentFrame;

    private LinearLayout floatingMenuPanel;
    private FloatingMenuDotView floatingDot;
    private TrafficLightDotView trafficLightDot;
    private VoiceMicDotView voiceMicDot;
    private FrameLayout.LayoutParams dotLp;
    private boolean menuExpanded = false;

    private Button btnTabClock;
    private Button btnTabTouchpad;
    private Button btnTabSunflower;
    private Button btnTabToolbox;
    private Button btnMenuPadMode;
    private Button btnMenuSettings;
    private Button btnMenuOta;
    private Button btnMeditate;

    private int activeTab = TAB_CLOCK;
    private int meditationPresetIdx = 1; // 10 min default
    private long meditationEndMs = 0L;
    private boolean landscapeMode = false;
    private float currentBrightness = ACTIVE_BRIGHTNESS;
    private boolean screenDimmed = false;

    private final Runnable autoHideMenuRunnable = new Runnable() {
        @Override
        public void run() {
            setMenuExpanded(false);
        }
    };

    private final Runnable idleDimRunnable = new Runnable() {
        @Override
        public void run() {
            if (activeTab == TAB_TOUCHPAD && remoteView != null && remoteView.isPowerSaveEnabled()) {
                screenDimmed = true;
                applyWindowBrightness(IDLE_DIM_BRIGHTNESS);
            }
        }
    };

    private void applyWindowBrightness(float b) {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = b;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }

    private void pokeActiveBrightness() {
        uiHandler.removeCallbacks(idleDimRunnable);
        if (screenDimmed) {
            screenDimmed = false;
            applyWindowBrightness(currentBrightness);
        }
        if (activeTab == TAB_TOUCHPAD && remoteView != null && remoteView.isPowerSaveEnabled()) {
            uiHandler.postDelayed(idleDimRunnable, IDLE_DIM_DELAY_MS);
        }
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (meditationEndMs > 0L && System.currentTimeMillis() >= meditationEndMs) {
                meditationEndMs = 0L;
                clockView.setMeditationEndMs(0L);
                updateMeditateBtnLabel();
                playGentleBell();
            }
            if (activeTab == TAB_CLOCK) {
                clockView.invalidate();
            }
            if (activeTab == TAB_CLOCK || meditationEndMs > 0L) {
                uiHandler.postDelayed(this, 1000L);
            }
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int pct = (level >= 0 && scale > 0) ? (level * 100 / scale) : -1;
            boolean charging = (status == BatteryManager.BATTERY_STATUS_CHARGING);
            boolean full = (status == BatteryManager.BATTERY_STATUS_FULL);
            clockView.setBatteryInfo(pct, temp / 10f);
            if (remoteView != null) {
                remoteView.updateBatteryStatus(pct, charging, full, temp / 10f);
            }
        }
    };

    @SuppressWarnings("deprecation")
    private void acquireKeepAwakeLock() {
        try {
            if (screenWakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    screenWakeLock = pm.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                            "RetroClock:AlwaysAwake");
                    screenWakeLock.setReferenceCounted(false);
                }
            }
            if (screenWakeLock != null && !screenWakeLock.isHeld()) {
                screenWakeLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private void releaseKeepAwakeLock() {
        try {
            if (screenWakeLock != null && screenWakeLock.isHeld()) {
                screenWakeLock.release();
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);

        remoteHub = new PcRemoteHub(this);
        remoteHub.addStatusListener(this);
        remoteHub.start();

        lanServer = new LanStatusServer(this, new LanStatusServer.Callback() {
            @Override
            public void onStatusTextPushed(final String text) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        clockView.setBannerText(text);
                    }
                });
            }

            @Override
            public void onThemeCycleRequested() {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        clockView.cycleTheme();
                    }
                });
            }

            @Override
            public void onMeditationToggleRequested(final int minutes) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        toggleMeditation(minutes > 0 ? minutes : 10);
                    }
                });
            }

            @Override
            public void onOtaApkReceived(final File apkFile) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this, "已收到新版本安装包，正在打开安装...", Toast.LENGTH_LONG).show();
                        try {
                            Intent intent = new Intent(Intent.ACTION_VIEW);
                            intent.setDataAndType(Uri.fromFile(apkFile), "application/vnd.android.package-archive");
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(intent);
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "调起安装失败: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }

            @Override
            public String getCurrentStatusSummary() {
                String pc = remoteHub.isConnected() ? ("电脑已连: " + remoteHub.getConnectedPcIp()) : "电脑未连接";
                return "本机 IP: " + PcRemoteHub.getLocalIpAddress() + " | 主题: " + clockView.getThemeName() + " | " + pc;
            }
        });
        lanServer.start();

        // Full-screen FrameLayout root so content gets 100% height when menu is collapsed
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF090E1A);

        contentFrame = new FrameLayout(this);
        root.addView(contentFrame, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 1. Flip Clock container
        clockContainer = new LinearLayout(this);
        clockContainer.setOrientation(LinearLayout.VERTICAL);

        clockView = new FlipClockView(this);
        clockView.setIpHint("副屏 http://" + PcRemoteHub.getLocalIpAddress() + ":" + LanStatusServer.HTTP_PORT);
        clockView.setBrightnessCallback(new FlipClockView.BrightnessCallback() {
            @Override
            public void onAdjustBrightness(float delta) {
                currentBrightness += delta;
                if (currentBrightness < 0.05f) currentBrightness = 0.05f;
                if (currentBrightness > 1.0f) currentBrightness = 1.0f;
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = currentBrightness;
                getWindow().setAttributes(lp);
            }
        });
        clockContainer.addView(clockView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout clockBar = new LinearLayout(this);
        clockBar.setOrientation(LinearLayout.HORIZONTAL);
        clockBar.setBackgroundColor(0xFF0F172A);
        clockBar.setPadding(4, 3, 4, 3);

        btnMeditate = makeClockBtn("10分冥想");
        btnMeditate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (meditationEndMs > System.currentTimeMillis()) {
                    meditationEndMs = 0L;
                    clockView.setMeditationEndMs(0L);
                    updateMeditateBtnLabel();
                } else {
                    toggleMeditation(MEDITATION_PRESETS[meditationPresetIdx]);
                }
            }
        });
        btnMeditate.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                meditationPresetIdx = (meditationPresetIdx + 1) % MEDITATION_PRESETS.length;
                updateMeditateBtnLabel();
                Toast.makeText(MainActivity.this, "已切换为 " + MEDITATION_PRESETS[meditationPresetIdx] + " 分钟冥想", Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        clockBar.addView(btnMeditate, tabLp());

        Button btnTheme = makeClockBtn("换主题");
        btnTheme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clockView.cycleTheme();
            }
        });
        clockBar.addView(btnTheme, tabLp());

        Button btnRot = makeClockBtn("横/竖屏");
        btnRot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleOrientation();
            }
        });
        clockBar.addView(btnRot, tabLp());

        clockContainer.addView(clockBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 2. Clean full-height Remote Control view
        remoteView = new RemoteControlView(this, remoteHub);
        remoteView.setOtaButtonCallback(new RemoteControlView.OtaButtonCallback() {
            @Override
            public void onOtaLabelChanged(String label, int bgColor) {
                if (btnMenuOta != null) {
                    btnMenuOta.setText(label);
                    btnMenuOta.setBackgroundColor(bgColor);
                }
            }
        });

        // 3. Sunflower Screen Control view
        sunflowerView = new SunflowerCanvasView(this, remoteHub, new SunflowerCanvasView.OrientationCallback() {
            @Override
            public void onToggleOrientation() {
                toggleOrientation();
            }
        });

        // 4. Toolbox view
        toolboxView = new ToolboxView(this, remoteHub);
        remoteHub.setToolboxListener(new PcRemoteHub.ToolboxListener() {
            @Override
            public void onPcStats(int cpuPct, int ramPct) {
                toolboxView.updatePcStats(cpuPct, ramPct);
            }
            @Override
            public void onClipPushed(String text) {
                toolboxView.addClipboardEntry(text);
            }
        });

        contentFrame.addView(clockContainer);
        contentFrame.addView(remoteView);
        contentFrame.addView(sunflowerView);
        contentFrame.addView(toolboxView);

        // Collapsible 2-Row Floating Menu Panel (Tabs + 滚轮/设置/查更新) — auto-hides after 10s
        floatingMenuPanel = new LinearLayout(this);
        floatingMenuPanel.setOrientation(LinearLayout.VERTICAL);
        floatingMenuPanel.setBackgroundColor(0xF00F172A);
        floatingMenuPanel.setPadding(5, 5, 5, 5);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        btnTabClock = makeTabBtn("时钟");
        btnTabClock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchTab(TAB_CLOCK); setMenuExpanded(false); }
        });
        row1.addView(btnTabClock, tabLp());

        btnTabTouchpad = makeTabBtn("远控");
        btnTabTouchpad.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchTab(TAB_TOUCHPAD); setMenuExpanded(false); }
        });
        row1.addView(btnTabTouchpad, tabLp());

        btnTabSunflower = makeTabBtn("控屏");
        btnTabSunflower.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchTab(TAB_SUNFLOWER); setMenuExpanded(false); }
        });
        row1.addView(btnTabSunflower, tabLp());

        btnTabToolbox = makeTabBtn("工具");
        btnTabToolbox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { switchTab(TAB_TOOLBOX); setMenuExpanded(false); }
        });
        row1.addView(btnTabToolbox, tabLp());

        Button btnCloseMenu = makeTabBtn("×");
        btnCloseMenu.setBackgroundColor(0xFF334155);
        btnCloseMenu.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { setMenuExpanded(false); }
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(34, LinearLayout.LayoutParams.WRAP_CONTENT);
        closeLp.leftMargin = 2;
        row1.addView(btnCloseMenu, closeLp);

        floatingMenuPanel.addView(row1, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Row 2: 滚轮/光标 + 设置 + 查更新
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = 4;

        btnMenuPadMode = makeTabBtn("模式:滚轮");
        btnMenuPadMode.setBackgroundColor(0xFF0369A1);
        btnMenuPadMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean isScroll = remoteView.togglePadMode();
                btnMenuPadMode.setText(isScroll ? "模式:滚轮" : "模式:光标");
                setMenuExpanded(false);
            }
        });
        row2.addView(btnMenuPadMode, tabLp());

        btnMenuSettings = makeTabBtn("设置");
        btnMenuSettings.setBackgroundColor(0xFF334155);
        btnMenuSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setMenuExpanded(false);
                remoteView.openSettingsDialog();
            }
        });
        row2.addView(btnMenuSettings, tabLp());

        btnMenuOta = makeTabBtn("查更新");
        btnMenuOta.setBackgroundColor(0xFF065F46);
        btnMenuOta.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                remoteView.triggerOtaCheck();
                resetMenuAutoHide();
            }
        });
        row2.addView(btnMenuOta, tabLp());

        floatingMenuPanel.addView(row2, row2Lp);

        FrameLayout.LayoutParams menuPanelLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(floatingMenuPanel, menuPanelLp);

        // Top-Left Big Traffic-Light Status LED (Bright Green = Connected, Bright Red = Disconnected)
        trafficLightDot = new TrafficLightDotView(this);
        FrameLayout.LayoutParams ledLp = new FrameLayout.LayoutParams(24, 24, Gravity.TOP | Gravity.LEFT);
        ledLp.leftMargin = 6;
        ledLp.topMargin = 6;
        root.addView(trafficLightDot, ledLp);

        // Right-Edge Draggable Floating Round Menu Dot ("≡")
        floatingDot = new FloatingMenuDotView(this);
        dotLp = new FrameLayout.LayoutParams(38, 38, Gravity.TOP | Gravity.RIGHT);
        dotLp.topMargin = 8;
        dotLp.rightMargin = 6;
        root.addView(floatingDot, dotLp);

        // Bottom-Right Floating Round Voice Mic Button ("语": hold to speak close to mic, release to type on PC, slide up to cancel)
        voiceMicDot = new VoiceMicDotView(this);
        FrameLayout.LayoutParams micLp = new FrameLayout.LayoutParams(44, 44, Gravity.BOTTOM | Gravity.RIGHT);
        micLp.bottomMargin = 10;
        micLp.rightMargin = 8;
        root.addView(voiceMicDot, micLp);

        remoteHub.setVoiceResultListener(new PcRemoteHub.VoiceResultListener() {
            @Override
            public void onVoiceResult(boolean ok, String text) {
                if (voiceMicDot != null) voiceMicDot.setRecognizing(false);
                if (ok && text != null && text.length() > 0) {
                    Toast.makeText(MainActivity.this, "语音上屏: " + text, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(MainActivity.this, (text != null && text.length() > 0) ? text : "未识别到文字", Toast.LENGTH_SHORT).show();
                }
            }
        });

        setContentView(root);
        switchTab(TAB_TOUCHPAD);
        onRemoteStatusChanged();
        setMenuExpanded(false);

        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        uiHandler.post(tickRunnable);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null && (ev.getAction() & MotionEvent.ACTION_MASK) == MotionEvent.ACTION_DOWN) {
            pokeActiveBrightness();
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onResume() {
        super.onResume();
        acquireKeepAwakeLock();
        applyWindowBrightness(currentBrightness);
        pokeActiveBrightness();
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(idleDimRunnable);
        releaseKeepAwakeLock();
    }

    private void resetMenuAutoHide() {
        uiHandler.removeCallbacks(autoHideMenuRunnable);
        uiHandler.removeCallbacks(idleDimRunnable);
        if (menuExpanded) {
            uiHandler.postDelayed(autoHideMenuRunnable, MENU_AUTO_HIDE_MS);
        }
    }

    private void setMenuExpanded(boolean expand) {
        menuExpanded = expand;
        uiHandler.removeCallbacks(autoHideMenuRunnable);
        uiHandler.removeCallbacks(idleDimRunnable);
        floatingMenuPanel.setVisibility(expand ? View.VISIBLE : View.GONE);
        if (floatingDot != null) floatingDot.invalidate();
        if (expand) {
            uiHandler.postDelayed(autoHideMenuRunnable, MENU_AUTO_HIDE_MS);
        }
    }

    private void switchTab(int tab) {
        if (activeTab == TAB_SUNFLOWER && tab != TAB_SUNFLOWER) {
            sunflowerView.stopStreaming();
        }
        activeTab = tab;
        clockContainer.setVisibility(tab == TAB_CLOCK ? View.VISIBLE : View.GONE);
        remoteView.setVisibility(tab == TAB_TOUCHPAD ? View.VISIBLE : View.GONE);
        sunflowerView.setVisibility(tab == TAB_SUNFLOWER ? View.VISIBLE : View.GONE);
        toolboxView.setVisibility(tab == TAB_TOOLBOX ? View.VISIBLE : View.GONE);
        if (voiceMicDot != null) voiceMicDot.setVisibility(tab == TAB_TOUCHPAD ? View.VISIBLE : View.GONE);

        btnTabClock.setBackgroundColor(tab == TAB_CLOCK ? 0xFF0284C7 : 0xFF1E293B);
        btnTabTouchpad.setBackgroundColor(tab == TAB_TOUCHPAD ? 0xFF0284C7 : 0xFF1E293B);
        btnTabSunflower.setBackgroundColor(tab == TAB_SUNFLOWER ? 0xFF0284C7 : 0xFF1E293B);
        btnTabToolbox.setBackgroundColor(tab == TAB_TOOLBOX ? 0xFF0284C7 : 0xFF1E293B);

        if (tab == TAB_SUNFLOWER) {
            sunflowerView.startStreaming();
        }
        uiHandler.removeCallbacks(tickRunnable);
        if (tab == TAB_CLOCK || meditationEndMs > 0L) {
            uiHandler.post(tickRunnable);
        }
        pokeActiveBrightness();
    }

    private void toggleOrientation() {
        landscapeMode = !landscapeMode;
        setRequestedOrientation(landscapeMode
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    private void toggleMeditation(int minutes) {
        meditationEndMs = System.currentTimeMillis() + minutes * 60000L;
        clockView.setMeditationEndMs(meditationEndMs);
        updateMeditateBtnLabel();
    }

    private void updateMeditateBtnLabel() {
        if (meditationEndMs > System.currentTimeMillis()) {
            btnMeditate.setText("停止冥想");
        } else {
            btnMeditate.setText(MEDITATION_PRESETS[meditationPresetIdx] + "分冥想");
        }
    }

    private void playGentleBell() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 350);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onRemoteStatusChanged() {
        if (trafficLightDot != null) trafficLightDot.invalidate();
        if (floatingDot != null) floatingDot.invalidate();
        remoteView.refreshStatus();
    }

    private LinearLayout.LayoutParams tabLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = 2;
        lp.rightMargin = 2;
        return lp;
    }

    private Button makeTabBtn(String title) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(0xFF1E293B);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(2, 7, 2, 7);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private Button makeClockBtn(String title) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextColor(0xFFE2E8F0);
        b.setBackgroundColor(0xFF1E293B);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(2, 7, 2, 7);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releaseKeepAwakeLock();
        uiHandler.removeCallbacks(tickRunnable);
        uiHandler.removeCallbacks(autoHideMenuRunnable);
        uiHandler.removeCallbacks(idleDimRunnable);
        try { unregisterReceiver(batteryReceiver); } catch (Throwable ignored) {}
        if (sunflowerView != null) sunflowerView.stopStreaming();
        if (remoteHub != null) remoteHub.stop();
        if (lanServer != null) lanServer.stop();
    }

    /**
     * Big Top-Left Traffic-Light LED (Green = PC connected, Red = disconnected; non-blocking)
     */
    private final class TrafficLightDotView extends View {
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TrafficLightDotView(Context ctx) {
            super(ctx);
            glowPaint.setStyle(Paint.Style.FILL);
            corePaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(1.5f);
            rimPaint.setColor(0x88FFFFFF);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean connected = remoteHub != null && remoteHub.isConnected();
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 1.5f;
            glowPaint.setColor(connected ? 0x5522C55E : 0x55EF4444);
            canvas.drawCircle(cx, cy, r, glowPaint);
            corePaint.setColor(connected ? 0xFF22C55E : 0xFFEF4444);
            canvas.drawCircle(cx, cy, r * 0.68f, corePaint);
            canvas.drawCircle(cx, cy, r * 0.68f, rimPaint);
        }
    }

    /**
     * Right-Edge Draggable Round Menu Dot ("≡"):
     * - Tap to expand/collapse the 2-row floating menu (Tabs + 滚轮/光标 + 设置 + 查更新)
     * - Auto-collapses after 10s
     * - Drag vertically to reposition
     */
    private final class FloatingMenuDotView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downRawY = 0f;
        private int startTopMargin = 0;
        private boolean dragging = false;

        FloatingMenuDotView(Context ctx) {
            super(ctx);
            bgPaint.setStyle(Paint.Style.FILL);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(2f);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(2.2f);
            linePaint.setColor(0xFFF8FAFC);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2f;
            bgPaint.setColor(menuExpanded ? 0xEE0284C7 : 0xCC0F172A);
            canvas.drawCircle(cx, cy, r, bgPaint);

            ringPaint.setColor(remoteHub != null && remoteHub.isConnected() ? 0xFF22C55E : 0xFFEF4444);
            canvas.drawCircle(cx, cy, r, ringPaint);

            if (menuExpanded) {
                canvas.drawLine(cx - 5.5f, cy - 5.5f, cx + 5.5f, cy + 5.5f, linePaint);
                canvas.drawLine(cx + 5.5f, cy - 5.5f, cx - 5.5f, cy + 5.5f, linePaint);
            } else {
                canvas.drawLine(cx - 6.5f, cy - 5f, cx + 6.5f, cy - 5f, linePaint);
                canvas.drawLine(cx - 6.5f, cy, cx + 6.5f, cy, linePaint);
                canvas.drawLine(cx - 6.5f, cy + 5f, cx + 6.5f, cy + 5f, linePaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getAction() & MotionEvent.ACTION_MASK;
            if (action == MotionEvent.ACTION_DOWN) {
                downRawY = event.getRawY();
                startTopMargin = dotLp.topMargin;
                dragging = false;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dy = event.getRawY() - downRawY;
                if (!dragging && Math.abs(dy) > 10f) {
                    dragging = true;
                }
                if (dragging) {
                    int parentH = ((View) getParent()).getHeight();
                    int nextTop = startTopMargin + Math.round(dy);
                    if (nextTop < 4) nextTop = 4;
                    if (parentH > 60 && nextTop > parentH - 44) nextTop = parentH - 44;
                    dotLp.topMargin = nextTop;
                    setLayoutParams(dotLp);
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP) {
                if (!dragging) {
                    setMenuExpanded(!menuExpanded);
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }

    /**
     * Bottom-Right Floating Round Voice Input Button ("语"):
     * - Press & hold to record from phone mic (with 3.5x software gain boost for weak A278t mic)
     * - Release to send WAV to PC PocketHubInput v1.9.5 for offline Windows speech-to-text typing
     * - Slide finger up (> 48px) while holding to cancel without sending
     */
    private final class VoiceMicDotView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private volatile boolean recording = false;
        private volatile boolean cancelSlide = false;
        private volatile boolean recognizing = false;
        private float downY = 0f;
        private Thread recThread;

        VoiceMicDotView(Context ctx) {
            super(ctx);
            bgPaint.setStyle(Paint.Style.FILL);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(2.4f);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(15f);
            textPaint.setFakeBoldText(true);
            textPaint.setColor(0xFFFFFFFF);
        }

        void setRecognizing(boolean busy) {
            this.recognizing = busy;
            invalidate();
        }

        private void buzz(long ms) {
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null) v.vibrate(ms);
            } catch (Throwable ignored) {}
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2f;
            if (recording) {
                bgPaint.setColor(cancelSlide ? 0xDD475569 : 0xEEEF4444);
                ringPaint.setColor(cancelSlide ? 0xFFFCA5A5 : 0xFFFDE047);
            } else if (recognizing) {
                bgPaint.setColor(0xDDD97706);
                ringPaint.setColor(0xFFFEF08A);
            } else {
                bgPaint.setColor(0xCC065F46);
                ringPaint.setColor(0xFF34D399);
            }
            canvas.drawCircle(cx, cy, r, bgPaint);
            canvas.drawCircle(cx, cy, r, ringPaint);
            String lbl = recording ? (cancelSlide ? "取消" : "录") : (recognizing ? "..." : "语");
            canvas.drawText(lbl, cx, cy + 5.5f, textPaint);
        }

        private void startRecording() {
            if (recording) return;
            if (!remoteHub.isConnected()) {
                Toast.makeText(MainActivity.this, "请先连上电脑端 PocketHubInput v1.9.5+", Toast.LENGTH_SHORT).show();
                return;
            }
            recording = true;
            cancelSlide = false;
            recognizing = false;
            buzz(28L);
            invalidate();

            recThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    AudioRecord ar = null;
                    int sampleRate = 16000;
                    ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(65536);
                    try {
                        int minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                        if (minBuf <= 0) {
                            sampleRate = 8000;
                            minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                        }
                        int bufSize = Math.max(minBuf * 2, 4096);
                        ar = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                        if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                            try { ar.release(); } catch (Throwable ignored) {}
                            sampleRate = 8000;
                            minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                            bufSize = Math.max(minBuf * 2, 2048);
                            ar = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                        }
                        if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    recording = false;
                                    invalidate();
                                    Toast.makeText(MainActivity.this, "麦克风初始化失败", Toast.LENGTH_SHORT).show();
                                }
                            });
                            return;
                        }
                        ar.startRecording();
                        short[] sbuf = new short[1024];
                        byte[] bbuf = new byte[2048];
                        int maxBytes = sampleRate * 2 * 15;
                        while (recording && pcmOut.size() < maxBytes) {
                            int n = ar.read(sbuf, 0, sbuf.length);
                            if (n > 0) {
                                for (int i = 0; i < n; i++) {
                                    bbuf[i * 2] = (byte) (sbuf[i] & 0xFF);
                                    bbuf[i * 2 + 1] = (byte) ((sbuf[i] >> 8) & 0xFF);
                                }
                                pcmOut.write(bbuf, 0, n * 2);
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (ar != null) {
                            try { ar.stop(); } catch (Throwable ignored) {}
                            try { ar.release(); } catch (Throwable ignored) {}
                        }
                    }

                    final boolean canceled = cancelSlide;
                    final byte[] pcm = pcmOut.toByteArray();
                    final int sr = sampleRate;
                    recording = false;
                    if (!canceled && pcm.length > sr / 2) {
                        normalizePcmInPlace(pcm);
                        byte[] wav = buildWav(pcm, sr);
                        recognizing = true;
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() { invalidate(); }
                        });
                        remoteHub.sendVoiceWav(wav);
                    } else {
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                invalidate();
                                if (canceled) {
                                    Toast.makeText(MainActivity.this, "已取消语音", Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(MainActivity.this, "按住说话时间太短", Toast.LENGTH_SHORT).show();
                                }
                            }
                        });
                    }
                }
            }, "RetroVoiceRec");
            recThread.start();
        }

        // Smart Peak Auto-Gain Normalization (zero clipping distortion!)
        private void normalizePcmInPlace(byte[] pcm) {
            int peak = 0;
            for (int i = 0; i + 1 < pcm.length; i += 2) {
                int s = (pcm[i] & 0xFF) | (pcm[i + 1] << 8);
                int a = s < 0 ? -s : s;
                if (a > peak) peak = a;
            }
            if (peak < 200 || peak > 24000) return;
            float gain = 24000f / (float) peak;
            if (gain > 2.2f) gain = 2.2f;
            for (int i = 0; i + 1 < pcm.length; i += 2) {
                int s = (pcm[i] & 0xFF) | (pcm[i + 1] << 8);
                int v = Math.round(s * gain);
                if (v > 32767) v = 32767;
                if (v < -32768) v = -32768;
                pcm[i] = (byte) (v & 0xFF);
                pcm[i + 1] = (byte) ((v >> 8) & 0xFF);
            }
        }

        private byte[] buildWav(byte[] pcm, int sampleRate) {
            int dataLen = pcm.length;
            int totalLen = dataLen + 36;
            int byteRate = sampleRate * 2;
            byte[] wav = new byte[44 + dataLen];
            wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
            wav[4] = (byte) (totalLen & 0xFF); wav[5] = (byte) ((totalLen >> 8) & 0xFF);
            wav[6] = (byte) ((totalLen >> 16) & 0xFF); wav[7] = (byte) ((totalLen >> 24) & 0xFF);
            wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
            wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
            wav[16] = 16; wav[17] = 0; wav[18] = 0; wav[19] = 0;
            wav[20] = 1; wav[21] = 0;
            wav[22] = 1; wav[23] = 0;
            wav[24] = (byte) (sampleRate & 0xFF); wav[25] = (byte) ((sampleRate >> 8) & 0xFF);
            wav[26] = (byte) ((sampleRate >> 16) & 0xFF); wav[27] = (byte) ((sampleRate >> 24) & 0xFF);
            wav[28] = (byte) (byteRate & 0xFF); wav[29] = (byte) ((byteRate >> 8) & 0xFF);
            wav[30] = (byte) ((byteRate >> 16) & 0xFF); wav[31] = (byte) ((byteRate >> 24) & 0xFF);
            wav[32] = 2; wav[33] = 0;
            wav[34] = 16; wav[35] = 0;
            wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
            wav[40] = (byte) (dataLen & 0xFF); wav[41] = (byte) ((dataLen >> 8) & 0xFF);
            wav[42] = (byte) ((dataLen >> 16) & 0xFF); wav[43] = (byte) ((dataLen >> 24) & 0xFF);
            System.arraycopy(pcm, 0, wav, 44, dataLen);
            return wav;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getAction() & MotionEvent.ACTION_MASK;
            if (action == MotionEvent.ACTION_DOWN) {
                downY = event.getRawY();
                startRecording();
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (recording) {
                    boolean nextCancel = (downY - event.getRawY()) > 48f;
                    if (nextCancel != cancelSlide) {
                        cancelSlide = nextCancel;
                        buzz(15L);
                        invalidate();
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (action == MotionEvent.ACTION_CANCEL) cancelSlide = true;
                if (recording) {
                    recording = false;
                    buzz(22L);
                    invalidate();
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
