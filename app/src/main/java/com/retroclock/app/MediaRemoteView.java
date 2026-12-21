package com.retroclock.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Clean TV/Media Remote Control View for Lenovo A278t (Android 2.3.5 / API 10):
 * - Top strip: ONLY Battery % + Estimated Remaining Time + Settings button (vibration + step)
 * - 0.5s dynamic tap-counter flash banner
 * - Row 1: Rewind (5/10/15s) | Play/Pause | Forward (5/10/15s)
 * - Row 2: Prev | Fullscreen/Exit (Tap=F, LongPress=ESC) | Mute | Next
 * - Row 3: Volume -1 | Volume +1 (tap + hold repeat)
 */
public final class MediaRemoteView extends LinearLayout {

    private static final int[] VIBE_VALS = { 0, 8, 16, 28, 45 };
    private static final String[] VIBE_NAMES = { "关闭 (0ms)", "极轻 (8ms)", "轻柔 (16ms·默认)", "中等 (28ms)", "强震 (45ms)" };
    private static final int[] STEP_VALS = { 5, 10, 15 };
    private static final String[] STEP_NAMES = { "5秒", "10秒 (默认)", "15秒" };

    private final Context ctx;
    private final PcRemoteHub hub;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView batteryTimeText;
    private final TextView flashBanner;
    private final Button rewindBtn;
    private final Button forwardBtn;

    private int seekStepSec = 10;
    private int vibeMs = 16;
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
        int savedStep = prefs.getInt("media_seek_step_sec", 10);
        this.seekStepSec = (savedStep == 5 || savedStep == 15) ? savedStep : 10;
        this.vibeMs = prefs.getInt("media_vibe_ms", 16);
        if (this.vibeMs < 0) this.vibeMs = 0;
        if (this.vibeMs > 60) this.vibeMs = 45;

        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(8, 8, 8, 8);

        // Top bar: ONLY Battery % + Estimated Remaining Time + Settings button (leave room for LED & menu dot)
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(32, 2, 42, 2);

        batteryTimeText = new TextView(context);
        batteryTimeText.setText("电量读取中");
        batteryTimeText.setTextColor(0xFFCBD5E1);
        batteryTimeText.setTextSize(12.5f);
        batteryTimeText.setTypeface(Typeface.DEFAULT_BOLD);
        batteryTimeText.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        topBar.addView(batteryTimeText, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        Button setBtn = new Button(context);
        setBtn.setText("设置");
        setBtn.setTextColor(0xFF38BDF8);
        setBtn.setTextSize(11.5f);
        setBtn.setTypeface(Typeface.DEFAULT_BOLD);
        setBtn.setBackgroundColor(0xFF1E293B);
        setBtn.setPadding(8, 3, 8, 3);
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

        // Row 1: Rewind (5/10/15s) | Play/Pause | Forward (5/10/15s)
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
        row1.addView(makeActionBtn("播放/暂停", 0xFF0284C7, "MEDIA_PLAY_PAUSE", "播放/暂停"), cellLp(1.12f));
        forwardBtn = makeDynamicBtn(">>\n快进" + seekStepSec + "秒", 0xFF1E293B, new OnClickListener() {
            @Override
            public void onClick(View v) {
                fireKey("VIDEO_FORWARD_" + seekStepSec, "快进" + seekStepSec + "秒");
            }
        });
        row1.addView(forwardBtn, cellLp(1f));
        addView(row1, r1Lp);

        // Row 2: Prev | Fullscreen/Exit (tap F, long-press ESC) | Mute | Next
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
        addView(row2, r2Lp);

        // Row 3: Volume -1 | Volume +1 (tap + hold repeat)
        LinearLayout row3 = new LinearLayout(context);
        row3.setOrientation(HORIZONTAL);
        LayoutParams r3Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 1.3f);
        r3Lp.setMargins(0, 0, 0, 2);

        row3.addView(makeRepeatBtn("音量 -1", 0xFF92400E, "VOL_DOWN_1", "音量 -1"), cellLp(1f));
        row3.addView(makeRepeatBtn("音量 +1", 0xFF065F46, "VOL_UP_1", "音量 +1"), cellLp(1f));
        addView(row3, r3Lp);
    }

    private String vibeLabel(int ms) {
        for (int i = 0; i < VIBE_VALS.length; i++) {
            if (VIBE_VALS[i] == ms) return VIBE_NAMES[i];
        }
        return ms + "ms";
    }

    private void openMediaSettingsDialog() {
        String[] items = new String[] {
            "按键震动强度 (当前: " + vibeLabel(vibeMs) + ")",
            "快进/倒退步长 (当前: " + seekStepSec + "秒)"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("影音遥控设置");
        b.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    AlertDialog.Builder vb = new AlertDialog.Builder(ctx);
                    vb.setTitle("按键震动强度");
                    vb.setItems(VIBE_NAMES, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d2, int idx) {
                            vibeMs = VIBE_VALS[idx];
                            prefs.edit().putInt("media_vibe_ms", vibeMs).commit();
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
                            prefs.edit().putInt("media_seek_step_sec", seekStepSec).commit();
                            rewindBtn.setText("<<\n倒退" + seekStepSec + "秒");
                            forwardBtn.setText(">>\n快进" + seekStepSec + "秒");
                            vibrateNow(vibeMs);
                            showFlash("STEP_" + seekStepSec, "步长: " + seekStepSec + "秒");
                        }
                    });
                    sb.show();
                }
            }
        });
        b.setNegativeButton("关闭", null);
        b.show();
    }

    private void vibrateNow(int ms) {
        if (ms <= 0) return;
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate((long) ms);
        } catch (Throwable ignored) {}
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
}
