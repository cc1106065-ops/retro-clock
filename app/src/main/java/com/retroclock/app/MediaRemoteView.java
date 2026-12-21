package com.retroclock.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Vibrator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dual-Mode TV/Media Remote View for Lenovo A278t (Android 2.3.5 / API 10):
 * - Mode 1 (Button Mode): Clean flat full-screen color-block buttons
 * - Mode 2 (Gesture Pad Mode):
 *   * Tap = Play/Pause
 *   * Double-Tap = Fullscreen / Exit Fullscreen (F)
 *   * Swipe Left / Right = Rewind / Forward (hold to repeat + vibrate each step)
 *   * Swipe Up / Down = Volume +1 / -1 (hold to repeat + vibrate each step)
 * - Settings: Vibration intensity, Seek step (5/10/15s), Hold-repeat speed (2/3/4/5 times/sec)
 */
public final class MediaRemoteView extends LinearLayout {

    private static final int[] VIBE_VALS = { 0, 8, 16, 28, 45 };
    private static final String[] VIBE_NAMES = { "关闭 (0ms)", "极轻 (8ms)", "轻柔 (16ms·默认)", "中等 (28ms)", "强震 (45ms)" };
    private static final int[] STEP_VALS = { 5, 10, 15 };
    private static final String[] STEP_NAMES = { "5秒", "10秒 (默认)", "15秒" };
    private static final int[] HZ_VALS = { 1, 2, 3, 4, 5 };
    private static final String[] HZ_NAMES = { "每秒 1 次", "每秒 2 次", "每秒 3 次 (默认)", "每秒 4 次", "每秒 5 次" };

    private final Context ctx;
    private final PcRemoteHub hub;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView batteryTimeText;
    private final Button modeToggleBtn;
    private final TextView flashBanner;
    private final LinearLayout buttonModeContainer;
    private final MediaGesturePadView gesturePadView;
    private final Button rewindBtn;
    private final Button forwardBtn;

    private boolean gestureMode = false;
    private int seekStepSec = 10;
    private int vibeMs = 16;
    private int repeatHz = 3;
    private int btnRepeatHz = 3;
    private VolumeSlideBarView volumeSlideBar;
    private int batStartPct = -1;
    private long batStartMs = 0L;

    private String lastTapCode = "";
    private long lastTapAtMs = 0L;
    private int tapCount = 0;

    private String repeatCode = null;
    private String repeatTip = null;
    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (repeatCode != null) {
                fireKey(repeatCode, repeatTip);
                handler.postDelayed(this, 125L);
            }
        }
    };

    private final Runnable hideFlashRunnable = new Runnable() {
        @Override
        public void run() {
            flashBanner.setText("");
            flashBanner.setBackgroundColor(0x00000000);
        }
    };

    public MediaRemoteView(Context context, PcRemoteHub hub) {
        super(context);
        this.ctx = context;
        this.hub = hub;
        this.prefs = context.getSharedPreferences("retro_media_prefs", Context.MODE_PRIVATE);
        this.gestureMode = prefs.getBoolean("media_gesture_mode", false);
        int savedStep = prefs.getInt("media_seek_step_sec", 10);
        this.seekStepSec = (savedStep == 5 || savedStep == 15) ? savedStep : 10;
        this.vibeMs = prefs.getInt("media_vibe_ms", 16);
        if (this.vibeMs < 0) this.vibeMs = 0;
        if (this.vibeMs > 60) this.vibeMs = 45;
        this.repeatHz = prefs.getInt("media_repeat_hz", 3);
        if (this.repeatHz < 1 || this.repeatHz > 5) this.repeatHz = 3;
        this.btnRepeatHz = prefs.getInt("media_btn_repeat_hz", 3);
        if (this.btnRepeatHz < 1 || this.btnRepeatHz > 5) this.btnRepeatHz = 3;

        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(8, 8, 8, 8);

        // Top bar: Battery + ETA + Mode toggle (手势板/按键) + Settings
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(30, 2, 42, 2);

        batteryTimeText = new TextView(context);
        batteryTimeText.setText("电量读取中");
        batteryTimeText.setTextColor(0xFFCBD5E1);
        batteryTimeText.setTextSize(12f);
        batteryTimeText.setTypeface(Typeface.DEFAULT_BOLD);
        batteryTimeText.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        topBar.addView(batteryTimeText, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        modeToggleBtn = new Button(context);
        modeToggleBtn.setText(gestureMode ? "按键" : "手势板");
        modeToggleBtn.setTextColor(0xFFF8FAFC);
        modeToggleBtn.setTextSize(11f);
        modeToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        modeToggleBtn.setBackgroundColor(gestureMode ? 0xFF0284C7 : 0xFF1E293B);
        modeToggleBtn.setPadding(7, 3, 7, 3);
        modeToggleBtn.setMinHeight(0);
        modeToggleBtn.setMinimumHeight(0);
        modeToggleBtn.setMinWidth(0);
        modeToggleBtn.setMinimumWidth(0);
        modeToggleBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                gestureMode = !gestureMode;
                savePrefBoolAsync("media_gesture_mode", gestureMode);
                vibrateNow(vibeMs);
                applyModeVisibility();
            }
        });
        LayoutParams mtLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        mtLp.rightMargin = 4;
        topBar.addView(modeToggleBtn, mtLp);

        Button setBtn = new Button(context);
        setBtn.setText("设置");
        setBtn.setTextColor(0xFF38BDF8);
        setBtn.setTextSize(11f);
        setBtn.setTypeface(Typeface.DEFAULT_BOLD);
        setBtn.setBackgroundColor(0xFF1E293B);
        setBtn.setPadding(7, 3, 7, 3);
        setBtn.setMinHeight(0);
        setBtn.setMinimumHeight(0);
        setBtn.setMinWidth(0);
        setBtn.setMinimumWidth(0);
        setBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                openMediaSettingsDialog();
            }
        });
        topBar.addView(setBtn, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        addView(topBar, new LayoutParams(LayoutParams.FILL_PARENT, LayoutParams.WRAP_CONTENT));

        // 0.5s dynamic tap-counter flash banner
        flashBanner = new TextView(context);
        flashBanner.setText("");
        flashBanner.setTextColor(0xFFF8FAFC);
        flashBanner.setTextSize(13.5f);
        flashBanner.setTypeface(Typeface.DEFAULT_BOLD);
        flashBanner.setGravity(Gravity.CENTER);
        flashBanner.setBackgroundColor(0x00000000);
        LayoutParams flp = new LayoutParams(LayoutParams.FILL_PARENT, 26);
        flp.setMargins(24, 2, 24, 6);
        addView(flashBanner, flp);

        // Main content frame holding Button Mode & Gesture Pad Mode
        FrameLayout modeHost = new FrameLayout(context);
        addView(modeHost, new LayoutParams(LayoutParams.FILL_PARENT, 0, 1f));

        // === Mode 1: Button Mode ===
        buttonModeContainer = new LinearLayout(context);
        buttonModeContainer.setOrientation(VERTICAL);

        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(HORIZONTAL);
        LayoutParams r1Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 1.3f);
        r1Lp.setMargins(0, 0, 0, 8);

        rewindBtn = makeDynamicBtn("<<\n倒退" + seekStepSec + "秒", 0xFF1E293B, new OnClickListener() {
            @Override
            public void onClick(View v) {
                fireKey("VIDEO_REWIND_" + seekStepSec, "倒退" + seekStepSec + "秒");
            }
        });
        row1.addView(rewindBtn, cellLp(1f));
        row1.addView(makeInstantDownBtn("播放/暂停", 0xFF0284C7, "MEDIA_PLAY_PAUSE", "播放/暂停"), cellLp(1.12f));
        forwardBtn = makeDynamicBtn(">>\n快进" + seekStepSec + "秒", 0xFF1E293B, new OnClickListener() {
            @Override
            public void onClick(View v) {
                fireKey("VIDEO_FORWARD_" + seekStepSec, "快进" + seekStepSec + "秒");
            }
        });
        row1.addView(forwardBtn, cellLp(1f));
        buttonModeContainer.addView(row1, r1Lp);

        LinearLayout row2 = new LinearLayout(context);
        row2.setOrientation(HORIZONTAL);
        LayoutParams r2Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 0.78f);
        r2Lp.setMargins(0, 0, 0, 8);

        row2.addView(makeActionBtn("上一集", 0xFF1E293B, "MEDIA_PREV", "上一集"), cellLp(1f));
        Button fullBtn = makeActionBtn("全屏/退出", 0xFF1E293B, "KEY_F", "全屏/退出");
        fullBtn.setOnLongClickListener(new OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                fireKey("ESC", "退出全屏");
                return true;
            }
        });
        row2.addView(fullBtn, cellLp(1.18f));
        row2.addView(makeActionBtn("静音", 0xFF334155, "VOL_MUTE", "静音"), cellLp(0.92f));
        row2.addView(makeActionBtn("下一集", 0xFF1E293B, "MEDIA_NEXT", "下一集"), cellLp(1f));
        buttonModeContainer.addView(row2, r2Lp);

        volumeSlideBar = new VolumeSlideBarView(context);
        LayoutParams r3Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 1.3f);
        r3Lp.setMargins(3, 0, 3, 2);
        buttonModeContainer.addView(volumeSlideBar, r3Lp);

        modeHost.addView(buttonModeContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.FILL_PARENT, FrameLayout.LayoutParams.FILL_PARENT));

        // === Mode 2: Gesture Pad Mode ===
        gesturePadView = new MediaGesturePadView(context);
        modeHost.addView(gesturePadView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.FILL_PARENT, FrameLayout.LayoutParams.FILL_PARENT));

        applyModeVisibility();
    }

    private void applyModeVisibility() {
        modeToggleBtn.setText(gestureMode ? "按键" : "手势板");
        modeToggleBtn.setBackgroundColor(gestureMode ? 0xFF0284C7 : 0xFF1E293B);
        buttonModeContainer.setVisibility(gestureMode ? View.GONE : View.VISIBLE);
        gesturePadView.setVisibility(gestureMode ? View.VISIBLE : View.GONE);
        gesturePadView.invalidate();
    }

    private String vibeLabel(int ms) {
        for (int i = 0; i < VIBE_VALS.length; i++) {
            if (VIBE_VALS[i] == ms) return VIBE_NAMES[i];
        }
        return ms + "ms";
    }

    private void openMediaSettingsDialog() {
        final boolean isGesture = gestureMode;
        String speedRow = isGesture
                ? ("手势滑停连发速度 (当前: 每秒" + repeatHz + "次)")
                : ("按键音量滑块连发速度 (当前: 每秒" + btnRepeatHz + "次)");
        String[] items = new String[] {
            "震动强度 (当前: " + vibeLabel(vibeMs) + ")",
            "快进/倒退步长 (当前: " + seekStepSec + "秒)",
            speedRow
        };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(isGesture ? "手势板设置" : "按键模式设置");
        b.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    AlertDialog.Builder vb = new AlertDialog.Builder(ctx);
                    vb.setTitle("震动强度");
                    vb.setItems(VIBE_NAMES, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d2, int idx) {
                            vibeMs = VIBE_VALS[idx];
                            savePrefIntAsync("media_vibe_ms", vibeMs);
                            vibrateNow(vibeMs);
                            showFlash("VIBE_" + vibeMs, "震动: " + VIBE_NAMES[idx]);
                        }
                    });
                    vb.show();
                } else if (which == 1) {
                    AlertDialog.Builder sb = new AlertDialog.Builder(ctx);
                    sb.setTitle("快进 / 倒退步长");
                    sb.setItems(STEP_NAMES, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d2, int idx) {
                            seekStepSec = STEP_VALS[idx];
                            savePrefIntAsync("media_seek_step_sec", seekStepSec);
                            rewindBtn.setText("<<\n倒退" + seekStepSec + "秒");
                            forwardBtn.setText(">>\n快进" + seekStepSec + "秒");
                            gesturePadView.invalidate();
                            vibrateNow(vibeMs);
                            showFlash("STEP_" + seekStepSec, "步长: " + seekStepSec + "秒");
                        }
                    });
                    sb.show();
                } else if (which == 2) {
                    AlertDialog.Builder hb = new AlertDialog.Builder(ctx);
                    hb.setTitle(isGesture ? "手势滑停连发速度" : "按键音量连发速度");
                    hb.setItems(HZ_NAMES, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d2, int idx) {
                            if (isGesture) {
                                repeatHz = HZ_VALS[idx];
                                savePrefIntAsync("media_repeat_hz", repeatHz);
                                gesturePadView.invalidate();
                                showFlash("HZ_" + repeatHz, "手势连发: 每秒" + repeatHz + "次");
                            } else {
                                btnRepeatHz = HZ_VALS[idx];
                                savePrefIntAsync("media_btn_repeat_hz", btnRepeatHz);
                                if (volumeSlideBar != null) volumeSlideBar.invalidate();
                                showFlash("BHZ_" + btnRepeatHz, "音量连发: 每秒" + btnRepeatHz + "次");
                            }
                            vibrateNow(vibeMs);
                        }
                    });
                    hb.show();
                }
            }
        });
        b.setNegativeButton("关闭", null);
        b.show();
    }

    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();
    private Vibrator cachedVibrator = null;

    private void savePrefBoolAsync(final String key, final boolean val) {
        bgExec.execute(new Runnable() {
            @Override
            public void run() {
                try { prefs.edit().putBoolean(key, val).commit(); } catch (Throwable ignored) {}
            }
        });
    }

    private void savePrefIntAsync(final String key, final int val) {
        bgExec.execute(new Runnable() {
            @Override
            public void run() {
                try { prefs.edit().putInt(key, val).commit(); } catch (Throwable ignored) {}
            }
        });
    }

    private void vibrateNow(final int ms) {
        if (ms <= 0) return;
        bgExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (cachedVibrator == null) {
                        cachedVibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                    }
                    if (cachedVibrator != null) cachedVibrator.vibrate((long) ms);
                } catch (Throwable ignored) {}
            }
        });
    }

    public void updateLivePower(LiveBatteryPower.Snapshot snap) {
        if (snap != null && batteryTimeText != null) {
            batteryTimeText.setText(snap.mediaText);
            batteryTimeText.setTextColor(snap.color);
        }
    }

    public void updateBatteryStatus(int pct, boolean charging, boolean full) {
        if (pct < 0) return;
        long now = SystemClock.uptimeMillis();
        String text;
        int color;
        if (full || (charging && pct >= 100)) {
            batStartPct = -1;
            batStartMs = 0L;
            text = "100% · 已充满";
            color = 0xFF34D399;
        } else if (charging) {
            batStartPct = -1;
            batStartMs = 0L;
            int remMins = Math.max(5, Math.round((100 - pct) * 1.4f));
            text = "充电 " + pct + "% · 约" + formatDuration(remMins);
            color = 0xFF34D399;
        } else {
            if (batStartPct < 0 || pct > batStartPct) {
                batStartPct = pct;
                batStartMs = now;
            }
            float minsPerPct = 2.7f;
            int dropped = batStartPct - pct;
            long elapsedMs = now - batStartMs;
            if (dropped >= 2 && elapsedMs >= 180000L) {
                float observed = (elapsedMs / 60000f) / (float) dropped;
                if (observed < 0.6f) observed = 0.6f;
                if (observed > 12.0f) observed = 12.0f;
                minsPerPct = observed * 0.7f + minsPerPct * 0.3f;
            }
            int estMins = Math.max(1, Math.round(pct * minsPerPct));
            text = pct + "% · 预计 " + formatDuration(estMins);
            color = pct <= 15 ? 0xFFF87171 : (pct <= 30 ? 0xFFFBBF24 : 0xFFCBD5E1);
        }
        batteryTimeText.setText(text);
        batteryTimeText.setTextColor(color);
    }

    private static String formatDuration(int totalMins) {
        if (totalMins < 60) return totalMins + "分钟";
        int h = totalMins / 60;
        int m = totalMins % 60;
        if (m == 0) return h + "小时";
        return h + "小时" + m + "分";
    }

    private LayoutParams cellLp(float weight) {
        LayoutParams lp = new LayoutParams(0, LayoutParams.FILL_PARENT, weight);
        lp.setMargins(3, 0, 3, 0);
        return lp;
    }

    private Button makeDynamicBtn(String label, int bgColor, OnClickListener listener) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(bgColor);
        b.setGravity(Gravity.CENTER);
        b.setPadding(2, 2, 2, 2);
        b.setOnClickListener(listener);
        return b;
    }

    private Button makeActionBtn(String label, int bgColor, final String code, final String tip) {
        return makeDynamicBtn(label, bgColor, new OnClickListener() {
            @Override
            public void onClick(View v) {
                fireKey(code, tip);
            }
        });
    }

    private Button makeRepeatBtn(String label, int bgColor, final String code, final String tip) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setTextSize(16f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(bgColor);
        b.setGravity(Gravity.CENTER);
        b.setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int act = event.getAction() & MotionEvent.ACTION_MASK;
                if (act == MotionEvent.ACTION_DOWN) {
                    fireKey(code, tip);
                    repeatCode = code;
                    repeatTip = tip;
                    handler.removeCallbacks(repeatRunnable);
                    handler.postDelayed(repeatRunnable, 340L);
                    return true;
                } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    repeatCode = null;
                    handler.removeCallbacks(repeatRunnable);
                    return true;
                }
                return false;
            }
        });
        return b;
    }

    private void showFlash(String code, String tip) {
        long now = SystemClock.uptimeMillis();
        if (code.equals(lastTapCode) && (now - lastTapAtMs) <= 1400L) {
            tapCount += 1;
        } else {
            lastTapCode = code;
            tapCount = 1;
        }
        lastTapAtMs = now;
        flashBanner.setText(tapCount > 1 ? (tip + " ×" + tapCount) : tip);
        flashBanner.setBackgroundColor(0xFF0369A1);
        handler.removeCallbacks(hideFlashRunnable);
        handler.postDelayed(hideFlashRunnable, 500L);
    }

    private void fireKey(String code, String tip) {
        vibrateNow(vibeMs);
        if (hub != null) {
            hub.sendSpecialKey(code);
        }
        showFlash(code, tip);
    }

    /**
     * Full-screen Media Gesture Touchpad for Lenovo A278t:
     * - Tap: Play/Pause
     * - Double-Tap: Fullscreen / Exit Fullscreen (F)
     * - Swipe Left/Right (+ hold): Rewind / Forward continuously with vibration per step
     * - Swipe Up/Down (+ hold): Volume +1 / -1 continuously with vibration per step
     */
    private final class MediaGesturePadView extends View {
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private float downX = 0f;
        private float downY = 0f;
        private float anchorX = 0f;
        private float anchorY = 0f;
        private int lockedDir = 0; // 0=none, 1=LEFT, 2=RIGHT, 3=UP, 4=DOWN

        private void startDir(int dir) {
            lockedDir = dir;
            if (dir == 1) {
                holdCode = "VIDEO_REWIND_" + seekStepSec;
                holdTip = "倒退" + seekStepSec + "秒";
            } else if (dir == 2) {
                holdCode = "VIDEO_FORWARD_" + seekStepSec;
                holdTip = "快进" + seekStepSec + "秒";
            } else if (dir == 3) {
                holdCode = "VOL_UP_1";
                holdTip = "音量 +1";
            } else {
                holdCode = "VOL_DOWN_1";
                holdTip = "音量 -1";
            }
            fireKey(holdCode, holdTip);
            handler.removeCallbacks(holdRepeatTask);
            handler.postDelayed(holdRepeatTask, 330L);
        }
        private boolean moved = false;
        private long lastTapUpMs = 0L;
        private String holdCode = null;
        private String holdTip = null;

        private final Runnable pendingSingleTap = new Runnable() {
            @Override
            public void run() {
                fireKey("MEDIA_PLAY_PAUSE", "播放/暂停");
            }
        };

        private final Runnable holdRepeatTask = new Runnable() {
            @Override
            public void run() {
                if (holdCode != null) {
                    fireKey(holdCode, holdTip);
                    long interval = Math.max(180L, 1000L / Math.max(1, repeatHz));
                    handler.postDelayed(this, interval);
                }
            }
        };

        MediaGesturePadView(Context context) {
            super(context);
            setBackgroundColor(0xFF111827);
            linePaint.setColor(0xFF1E293B);
            linePaint.setStrokeWidth(1.5f);
            textPaint.setColor(0xFF94A3B8);
            textPaint.setTextSize(14f);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setColor(0xFF64748B);
            subPaint.setTextSize(12f);
            subPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            c.drawLine(18f, h * 0.5f, w - 18f, h * 0.5f, linePaint);
            c.drawLine(w * 0.5f, 18f, w * 0.5f, h - 18f, linePaint);

            c.drawText("↑ 音量 +1 (滑停连加)", w * 0.5f, 28f, subPaint);
            c.drawText("↓ 音量 -1 (滑停连减)", w * 0.5f, h - 14f, subPaint);
            c.drawText("← 倒退" + seekStepSec + "s", 46f, h * 0.5f - 8f, subPaint);
            c.drawText("快进" + seekStepSec + "s →", w - 46f, h * 0.5f - 8f, subPaint);

            c.drawText("单击 播放/暂停", w * 0.5f, h * 0.5f - 12f, textPaint);
            c.drawText("双击 全屏/退出", w * 0.5f, h * 0.5f + 12f, textPaint);
            c.drawText("滑停连发: " + repeatHz + "次/秒", w * 0.5f, h * 0.5f + 34f, subPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int act = ev.getAction() & MotionEvent.ACTION_MASK;
            float x = ev.getX();
            float y = ev.getY();
            if (act == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                anchorX = x;
                anchorY = y;
                lockedDir = 0;
                moved = false;
                holdCode = null;
                handler.removeCallbacks(holdRepeatTask);
                return true;
            } else if (act == MotionEvent.ACTION_MOVE) {
                if (lockedDir == 0) {
                    float dx = x - downX;
                    float dy = y - downY;
                    if (Math.abs(dx) > 26f || Math.abs(dy) > 26f) {
                        moved = true;
                        handler.removeCallbacks(pendingSingleTap);
                        lastTapUpMs = 0L;
                        anchorX = x;
                        anchorY = y;
                        int dir;
                        if (Math.abs(dx) >= Math.abs(dy)) {
                            dir = (dx < 0f) ? 1 : 2;
                        } else {
                            dir = (dy < 0f) ? 3 : 4;
                        }
                        startDir(dir);
                    }
                } else if (lockedDir == 3) {
                    if (y < anchorY) anchorY = y;
                    else if (y - anchorY > 24f) {
                        anchorY = y;
                        startDir(4);
                    }
                } else if (lockedDir == 4) {
                    if (y > anchorY) anchorY = y;
                    else if (anchorY - y > 24f) {
                        anchorY = y;
                        startDir(3);
                    }
                } else if (lockedDir == 1) {
                    if (x < anchorX) anchorX = x;
                    else if (x - anchorX > 24f) {
                        anchorX = x;
                        startDir(2);
                    }
                } else if (lockedDir == 2) {
                    if (x > anchorX) anchorX = x;
                    else if (anchorX - x > 24f) {
                        anchorX = x;
                        startDir(1);
                    }
                }
                return true;
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                holdCode = null;
                handler.removeCallbacks(holdRepeatTask);
                if (act == MotionEvent.ACTION_UP && !moved && lockedDir == 0) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastTapUpMs <= 260L) {
                        handler.removeCallbacks(pendingSingleTap);
                        lastTapUpMs = 0L;
                        fireKey("KEY_F", "全屏/退出");
                    } else {
                        lastTapUpMs = now;
                        handler.removeCallbacks(pendingSingleTap);
                        handler.postDelayed(pendingSingleTap, 240L);
                    }
                }
                lockedDir = 0;
                moved = false;
                return true;
            }
            return true;
        }
    }

    private Button makeInstantDownBtn(String label, final int bgColor, final String code, final String tip) {
        final Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setTextSize(15f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(bgColor);
        b.setPadding(2, 4, 2, 4);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int act = event.getAction() & MotionEvent.ACTION_MASK;
                if (act == MotionEvent.ACTION_DOWN) {
                    b.setBackgroundColor(0xFF0369A1);
                    fireKey(code, tip);
                    return true;
                } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                    b.setBackgroundColor(bgColor);
                    return true;
                }
                return true;
            }
        });
        return b;
    }

    /**
     * Unified slideable + hold-to-repeat Volume Bar for Button Mode:
     * - Left half = 音量 -1, Right half = 音量 +1
     * - Press & hold repeats at btnRepeatHz (1..5/sec, default 3/sec)
     * - Slide horizontally across center without lifting finger -> switches direction immediately!
     */
    private final class VolumeSlideBarView extends View {
        private final Paint leftPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int activeSide = 0; // 0=idle, -1=left(down), +1=right(up)

        private final Runnable volRepeat = new Runnable() {
            @Override
            public void run() {
                if (activeSide == 0) return;
                if (activeSide < 0) fireKey("VOL_DOWN_1", "音量 -1");
                else fireKey("VOL_UP_1", "音量 +1");
                long interval = 1000L / Math.max(1, Math.min(5, btnRepeatHz));
                if (interval < 180L) interval = 180L;
                handler.postDelayed(this, interval);
            }
        };

        VolumeSlideBarView(Context c) {
            super(c);
            titlePaint.setColor(0xFFF8FAFC);
            titlePaint.setTextSize(17f);
            titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
            titlePaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTextSize(10.5f);
            subPaint.setTextAlign(Paint.Align.CENTER);
        }

        private void setSide(int side) {
            if (side == activeSide) return;
            activeSide = side;
            handler.removeCallbacks(volRepeat);
            if (side != 0) {
                if (side < 0) fireKey("VOL_DOWN_1", "音量 -1");
                else fireKey("VOL_UP_1", "音量 +1");
                handler.postDelayed(volRepeat, 280L);
            }
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int act = event.getAction() & MotionEvent.ACTION_MASK;
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                int target = (event.getX() < getWidth() * 0.5f) ? -1 : 1;
                setSide(target);
                return true;
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                setSide(0);
                return true;
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            int gap = 6;
            int half = (w - gap) / 2;

            leftPaint.setColor(activeSide == -1 ? 0xFFB45309 : 0xFF92400E);
            rightPaint.setColor(activeSide == 1 ? 0xFF047857 : 0xFF065F46);

            canvas.drawRect(0, 0, half, h, leftPaint);
            canvas.drawRect(half + gap, 0, w, h, rightPaint);

            float cy = h * 0.5f;
            canvas.drawText("音量 -1", half * 0.5f, cy, titlePaint);
            subPaint.setColor(0xFFFDE68A);
            canvas.drawText("滑动/按住 " + btnRepeatHz + "次/秒", half * 0.5f, cy + 16f, subPaint);

            float rx = half + gap + (w - half - gap) * 0.5f;
            canvas.drawText("音量 +1", rx, cy, titlePaint);
            subPaint.setColor(0xFFA7F3D0);
            canvas.drawText("滑动/按住 " + btnRepeatHz + "次/秒", rx, cy + 16f, subPaint);
        }
    }
}
