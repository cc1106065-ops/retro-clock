package com.retroclock.app;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dedicated PC Media Remote Control View for Lenovo A278t (Android 2.3.5 / API 10 compatible):
 * - Rapid-tap Rewind 10s / Play-Pause / Forward 10s
 * - Space / Fullscreen (F) / Mute shortcuts
 * - Exact +/-1 (out of 100) PC Master Volume with both rapid-tap and hold-to-repeat
 */
public final class MediaRemoteView extends LinearLayout {

    private final Context ctx;
    private final PcRemoteHub hub;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView statusText;

    private String repeatCode = null;
    private String repeatTip = null;
    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (repeatCode != null) {
                fireKey(repeatCode, repeatTip);
                handler.postDelayed(this, 130L);
            }
        }
    };

    private final Runnable resetTipRunnable = new Runnable() {
        @Override
        public void run() {
            statusText.setText("随时可连续点击 · 音量逐格 ±1");
        }
    };

    public MediaRemoteView(Context context, PcRemoteHub hub) {
        super(context);
        this.ctx = context;
        this.hub = hub;

        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(10, 12, 10, 12);

        TextView title = new TextView(context);
        title.setText("电脑影音遥控");
        title.setTextColor(0xFFF8FAFC);
        title.setTextSize(17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        addView(title, new LayoutParams(LayoutParams.FILL_PARENT, LayoutParams.WRAP_CONTENT));

        statusText = new TextView(context);
        statusText.setText("随时可连续点击 · 音量逐格 ±1");
        statusText.setTextColor(0xFF38BDF8);
        statusText.setTextSize(12f);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, 4, 0, 12);
        addView(statusText, new LayoutParams(LayoutParams.FILL_PARENT, LayoutParams.WRAP_CONTENT));

        // Row 1: Rewind 10s | Play/Pause | Forward 10s
        LinearLayout row1 = new LinearLayout(context);
        row1.setOrientation(HORIZONTAL);
        LayoutParams r1Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 1.25f);
        r1Lp.setMargins(0, 0, 0, 10);

        row1.addView(makeActionBtn("<<\n倒退10秒", 0xFF1E293B, "VIDEO_REWIND_10", "已倒退 10 秒"), cellLp(1f));
        row1.addView(makeActionBtn("播放/暂停", 0xFF0284C7, "MEDIA_PLAY_PAUSE", "已切换播放/暂停"), cellLp(1.15f));
        row1.addView(makeActionBtn(">>\n快进10秒", 0xFF1E293B, "VIDEO_FORWARD_10", "已快进 10 秒"), cellLp(1f));
        addView(row1, r1Lp);

        // Row 2: Space | Fullscreen F | Mute
        LinearLayout row2 = new LinearLayout(context);
        row2.setOrientation(HORIZONTAL);
        LayoutParams r2Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 0.72f);
        r2Lp.setMargins(0, 0, 0, 10);

        row2.addView(makeActionBtn("空格暂停", 0xFF1E293B, "SPACE", "已发送空格"), cellLp(1f));
        row2.addView(makeActionBtn("全屏 (F)", 0xFF1E293B, "KEY_F", "已切换全屏 (F)"), cellLp(1f));
        row2.addView(makeActionBtn("静音", 0xFF334155, "VOL_MUTE", "已切换静音"), cellLp(1f));
        addView(row2, r2Lp);

        // Row 3: Volume -1 | Volume +1 (tap + hold repeat)
        LinearLayout row3 = new LinearLayout(context);
        row3.setOrientation(HORIZONTAL);
        LayoutParams r3Lp = new LayoutParams(LayoutParams.FILL_PARENT, 0, 1.25f);
        r3Lp.setMargins(0, 0, 0, 4);

        row3.addView(makeRepeatBtn("音量 -1\n(减一格)", 0xFF92400E, "VOL_DOWN_1", "电脑音量 -1"), cellLp(1f));
        row3.addView(makeRepeatBtn("音量 +1\n(加一格)", 0xFF065F46, "VOL_UP_1", "电脑音量 +1"), cellLp(1f));
        addView(row3, r3Lp);
    }

    private LayoutParams cellLp(float weight) {
        LayoutParams lp = new LayoutParams(0, LayoutParams.FILL_PARENT, weight);
        lp.setMargins(4, 0, 4, 0);
        return lp;
    }

    private Button makeActionBtn(String label, int bgColor, final String code, final String tip) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setTextSize(14f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackgroundColor(bgColor);
        b.setGravity(Gravity.CENTER);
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
        b.setTextSize(15f);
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
                    handler.postDelayed(repeatRunnable, 360L);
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
            if (v != null) v.vibrate(18L);
        } catch (Throwable ignored) {}
        if (hub != null) {
            hub.sendSpecialKey(code);
        }
        statusText.setText(tip);
        handler.removeCallbacks(resetTipRunnable);
        handler.postDelayed(resetTipRunnable, 1200L);
    }
}
