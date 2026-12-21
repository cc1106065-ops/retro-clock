package com.retroclock.app;

import android.content.Context;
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
 * Clean PC Media Remote Control View for Lenovo A278t (Android 2.3.5 / API 10):
 * - No clutter title; top strip shows ONLY Battery % + Estimated Remaining Time
 * - 0.5s dynamic tap-counter flash banner (e.g. "倒退10秒 ×3", "音量 +1 ×5")
 * - Rapid-tap Rewind 10s / Play-Pause / Forward 10s
 * - Space / Fullscreen (F) / Exit Fullscreen (ESC) / Mute
 * - Exact +/-1 (0-100) PC Master Volume with tap + hold repeat
 */
public final class MediaRemoteView extends LinearLayout {

    private final Context ctx;
    private final PcRemoteHub hub;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView batteryTimeText;
    private final TextView flashBanner;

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

        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(8, 8, 8, 8);

        // Top bar: ONLY Battery % + Estimated Remaining Time (leave margin for LED & menu dot)
        batteryTimeText = new TextView(context);
        batteryTimeText.setText("电量读取中");
        batteryTimeText.setTextColor(0xFFCBD5E1);
        batteryTimeText.setTextSize(13f);
        batteryTimeText.setTypeface(Typeface.DEFAULT_BOLD);
        batteryTimeText.setGravity(Gravity.CENTER);
        batteryTimeText.setPadding(36, 4, 42, 4);
        addView(batteryTimeText, new LayoutParams(LayoutParams.FILL_PARENT, LayoutParams.WRAP_CONTENT));

        // 0.5s dynamic tap-counter flash banner
        flashBanner = new TextView(context);
        flashBanner.setText("");
        flashBanner.setTextColor(0xFFF8FAFC);
        flashBanner.setTextSize(13.5f);
        flashBanner.setTypeface(Typeface.DEFAULT_BOLD);
        flashBanner.setGravity(Gravity.CENTER);
        flashBanner.setBackgroundColor(0x00000000);
        LayoutParams flp = new LayoutParams(LayoutParams.FILL_PARENT, 28);
        flp.setMargins(24, 2, 24, 6);
        addView(flashBanner, flp);

        // Row 1: Rewind 10s | Play/Pause | Forward 10s
        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(HORIZONTAL);
        LayoutParams r1Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 1.3f);
        r1Lp.setMargins(0, 0, 0, 8);

        row1.addView(makeActionBtn("<<\n倒退10秒", 0xFF1E293B, "VIDEO_REWIND_10", "倒退10秒"), cellLp(1f));
        row1.addView(makeActionBtn("播放/暂停", 0xFF0284C7, "MEDIA_PLAY_PAUSE", "播放/暂停"), cellLp(1.12f));
        row1.addView(makeActionBtn(">>\n快进10秒", 0xFF1E293B, "VIDEO_FORWARD_10", "快进10秒"), cellLp(1f));
        addView(row1, r1Lp);

        // Row 2: Space | Fullscreen F | Exit ESC | Mute
        LinearLayout row2 = new LinearLayout(context);
        row2.setOrientation(HORIZONTAL);
        LayoutParams r2Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 0.78f);
        r2Lp.setMargins(0, 0, 0, 8);

        row2.addView(makeActionBtn("空格", 0xFF1E293B, "SPACE", "空格"), cellLp(1f));
        row2.addView(makeActionBtn("全屏", 0xFF1E293B, "KEY_F", "全屏"), cellLp(1f));
        row2.addView(makeActionBtn("退出", 0xFF1E293B, "ESC", "退出全屏"), cellLp(1f));
        row2.addView(makeActionBtn("静音", 0xFF334155, "VOL_MUTE", "静音"), cellLp(1f));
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

    private Button makeActionBtn(String label, int bgColor, final String code, final String tip) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(bgColor);
        b.setGravity(Gravity.CENTER);
        b.setPadding(2, 2, 2, 2);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                fireKey(code, tip);
            }
        });
        return b;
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

    private void fireKey(String code, String tip) {
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(16L);
        } catch (Throwable ignored) {}
        if (hub != null) {
            hub.sendSpecialKey(code);
        }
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
}
