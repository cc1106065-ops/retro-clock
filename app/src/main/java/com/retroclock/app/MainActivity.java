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
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * RetroClock + PC Remote Control v2.7.0 for Android 2.3.5 (API 10 / Lenovo A278t)
 * - Full-screen content with collapsible Floating Mini-Menu Dot (tap to open top menu, tap again or wait 10s to auto-collapse!)
 * - Floating dot can also be dragged vertically so it never blocks any control on a small 3.5" screen.
 */
public final class MainActivity extends Activity implements PcRemoteHub.StatusListener {
    private static final int TAB_CLOCK = 0;
    private static final int TAB_TOUCHPAD = 1;
    private static final int TAB_SUNFLOWER = 2;
    private static final int TAB_TOOLBOX = 3;

    private static final long MENU_AUTO_HIDE_MS = 10000L;
    private static final int[] MEDITATION_PRESETS = { 5, 10, 15, 25, 45 };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private PcRemoteHub remoteHub;
    private LanStatusServer lanServer;

    private FlipClockView clockView;
    private LinearLayout clockContainer;
    private RemoteControlView remoteView;
    private SunflowerCanvasView sunflowerView;
    private ToolboxView toolboxView;
    private FrameLayout contentFrame;

    private LinearLayout topBar;
    private FloatingMenuDotView floatingDot;
    private FrameLayout.LayoutParams dotLp;
    private boolean menuExpanded = false;

    private Button btnTabClock;
    private Button btnTabTouchpad;
    private Button btnTabSunflower;
    private Button btnTabToolbox;
    private TextView lblConnDot;
    private Button btnMeditate;

    private int activeTab = TAB_CLOCK;
    private int meditationPresetIdx = 1; // 10 min default
    private long meditationEndMs = 0L;
    private boolean landscapeMode = false;
    private float currentBrightness = 0.6f;

    private final Runnable autoHideMenuRunnable = new Runnable() {
        @Override
        public void run() {
            setMenuExpanded(false);
        }
    };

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
            uiHandler.postDelayed(this, 1000L);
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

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

        // 2. Remote Control view
        remoteView = new RemoteControlView(this, remoteHub);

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

        // Collapsible Floating Top Menu Bar (auto-hides after 10s or when tapped again)
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xEE111827);
        topBar.setPadding(4, 4, 4, 4);

        lblConnDot = new TextView(this);
        lblConnDot.setText("○");
        lblConnDot.setTextColor(0xFFFBBF24);
        lblConnDot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        lblConnDot.setPadding(3, 0, 4, 0);
        topBar.addView(lblConnDot);

        btnTabClock = makeTabBtn("时钟");
        btnTabClock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_CLOCK);
                setMenuExpanded(false);
            }
        });
        topBar.addView(btnTabClock, tabLp());

        btnTabTouchpad = makeTabBtn("远控");
        btnTabTouchpad.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_TOUCHPAD);
                setMenuExpanded(false);
            }
        });
        topBar.addView(btnTabTouchpad, tabLp());

        btnTabSunflower = makeTabBtn("控屏");
        btnTabSunflower.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_SUNFLOWER);
                setMenuExpanded(false);
            }
        });
        topBar.addView(btnTabSunflower, tabLp());

        btnTabToolbox = makeTabBtn("工具");
        btnTabToolbox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_TOOLBOX);
                setMenuExpanded(false);
            }
        });
        topBar.addView(btnTabToolbox, tabLp());

        Button btnCloseMenu = makeTabBtn("×");
        btnCloseMenu.setBackgroundColor(0xFF334155);
        btnCloseMenu.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setMenuExpanded(false);
            }
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(34, LinearLayout.LayoutParams.WRAP_CONTENT);
        closeLp.leftMargin = 2;
        topBar.addView(btnCloseMenu, closeLp);

        FrameLayout.LayoutParams topBarLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(topBar, topBarLp);

        // Draggable Floating Round Menu Dot (tap to toggle menu; drag vertically to reposition)
        floatingDot = new FloatingMenuDotView(this);
        dotLp = new FrameLayout.LayoutParams(34, 34, Gravity.TOP | Gravity.RIGHT);
        dotLp.topMargin = 54;
        dotLp.rightMargin = 6;
        root.addView(floatingDot, dotLp);

        setContentView(root);
        switchTab(TAB_TOUCHPAD);
        onRemoteStatusChanged();

        // Start expanded for 10 seconds on launch so user sees all tabs, then auto-collapse to the floating dot
        setMenuExpanded(true);

        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        uiHandler.post(tickRunnable);
    }

    private void setMenuExpanded(boolean expand) {
        menuExpanded = expand;
        uiHandler.removeCallbacks(autoHideMenuRunnable);
        topBar.setVisibility(expand ? View.VISIBLE : View.GONE);
        if (floatingDot != null) {
            floatingDot.invalidate();
        }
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

        btnTabClock.setBackgroundColor(tab == TAB_CLOCK ? 0xFF0284C7 : 0xFF1E293B);
        btnTabTouchpad.setBackgroundColor(tab == TAB_TOUCHPAD ? 0xFF0284C7 : 0xFF1E293B);
        btnTabSunflower.setBackgroundColor(tab == TAB_SUNFLOWER ? 0xFF0284C7 : 0xFF1E293B);
        btnTabToolbox.setBackgroundColor(tab == TAB_TOOLBOX ? 0xFF0284C7 : 0xFF1E293B);

        if (tab == TAB_SUNFLOWER) {
            sunflowerView.startStreaming();
        }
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
        if (remoteHub.isConnected()) {
            lblConnDot.setText("●");
            lblConnDot.setTextColor(0xFF34D399);
        } else {
            lblConnDot.setText("○");
            lblConnDot.setTextColor(0xFFFBBF24);
        }
        if (floatingDot != null) {
            floatingDot.invalidate();
        }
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
        uiHandler.removeCallbacks(tickRunnable);
        uiHandler.removeCallbacks(autoHideMenuRunnable);
        try { unregisterReceiver(batteryReceiver); } catch (Throwable ignored) {}
        if (sunflowerView != null) sunflowerView.stopStreaming();
        if (remoteHub != null) remoteHub.stop();
        if (lanServer != null) lanServer.stop();
    }

    /**
     * Compact semi-transparent floating circular menu dot:
     * - Tap to expand/collapse top menu (auto-collapses after 10s)
     * - Drag vertically along right edge to move out of the way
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
            linePaint.setStrokeWidth(2f);
            linePaint.setColor(0xFFF8FAFC);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - 2f;
            bgPaint.setColor(menuExpanded ? 0xDD0284C7 : 0xAA0F172A);
            canvas.drawCircle(cx, cy, r, bgPaint);

            ringPaint.setColor(remoteHub.isConnected() ? 0xFF34D399 : 0xFFFBBF24);
            canvas.drawCircle(cx, cy, r, ringPaint);

            if (menuExpanded) {
                // Draw tiny "×"
                canvas.drawLine(cx - 5f, cy - 5f, cx + 5f, cy + 5f, linePaint);
                canvas.drawLine(cx + 5f, cy - 5f, cx - 5f, cy + 5f, linePaint);
            } else {
                // Draw 3 compact menu bars "≡"
                canvas.drawLine(cx - 6f, cy - 4.5f, cx + 6f, cy - 4.5f, linePaint);
                canvas.drawLine(cx - 6f, cy, cx + 6f, cy, linePaint);
                canvas.drawLine(cx - 6f, cy + 4.5f, cx + 6f, cy + 4.5f, linePaint);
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
                    if (parentH > 60 && nextTop > parentH - 42) nextTop = parentH - 42;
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
}
