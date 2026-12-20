package com.retroclock.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Full-Screen Pure Touchpad for Controlling Rooted Xiaomi Pad Cursor (Android 2.3.5 API 10).
 * - 100% screen is touchpad (no back button; exit ONLY by shaking phone)
 * - Decimal cursor speed: 0.5 ~ 5.0 (step 0.1)
 * - Exact gestures:
 *   * Single finger slide: move cursor
 *   * Single tap: Left Click
 *   * Long press (0.5s): Right Click
 *   * Double-tap (<=0.5s) & hold-drag up/down: Scroll wheel
 */
public final class TabletCursorView extends FrameLayout {
    private static final String PREFS_NAME = "retro_pad_mouse";
    private static final String KEY_SPEED = "pad_cursor_speed";

    private static final long LONG_PRESS_MS = 500L;
    private static final long DOUBLE_TAP_WINDOW_MS = 500L;
    private static final float MOVE_SLOP_PX = 12f;
    private static final float SCROLL_STEP_PX = 18f;

    private final Context ctx;
    private final TabletMouseClient client;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private float cursorSpeed = 2.0f;
    private boolean isConnected = false;
    private String statusText = "正在搜索小米平板...";
    private String badgeText = "";

    private final TouchpadSurfaceView surfaceView;
    private final TextView tvStatus;
    private final TextView tvSpeed;

    private final Runnable clearBadgeRunnable = new Runnable() {
        @Override
        public void run() {
            badgeText = "";
            if (surfaceView != null) surfaceView.invalidate();
        }
    };

    public TabletCursorView(Context context) {
        super(context);
        this.ctx = context;
        this.client = new TabletMouseClient(context);
        setBackgroundColor(0xFF050811);

        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        cursorSpeed = clampSpeed(prefs.getFloat(KEY_SPEED, 2.0f));

        // 1. Full-screen touchpad canvas
        surfaceView = new TouchpadSurfaceView(context);
        addView(surfaceView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 2. Ultra-thin non-intrusive top status strip (IP tap + Speed tap; NO exit button!)
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xAA0F172A);
        topBar.setPadding(8, 4, 8, 4);

        tvStatus = new TextView(context);
        tvStatus.setTextColor(0xFFFCA5A5);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvStatus.setText("● 搜索平板中 (点此填IP)");
        tvStatus.setSingleLine(true);
        tvStatus.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                openIpDialog();
            }
        });
        topBar.addView(tvStatus, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvSpeed = new TextView(context);
        tvSpeed.setTextColor(0xFF38BDF8);
        tvSpeed.setBackgroundColor(0xFF1E293B);
        tvSpeed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvSpeed.setPadding(8, 3, 8, 3);
        updateSpeedLabel();
        tvSpeed.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                openSpeedDialog();
            }
        });
        topBar.addView(tvSpeed, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        addView(topBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        client.setStatusListener(new TabletMouseClient.StatusListener() {
            @Override
            public void onStatusChanged(boolean connected, String ip, String text) {
                isConnected = connected;
                statusText = text;
                tvStatus.setText((connected ? "● 已连 " + ip : "● " + text));
                tvStatus.setTextColor(connected ? 0xFF4ADE80 : 0xFFFCA5A5);
                surfaceView.invalidate();
            }
        });
    }

    public void startSession() {
        client.start();
    }

    public void stopSession() {
        client.stop();
        uiHandler.removeCallbacks(clearBadgeRunnable);
    }

    private float clampSpeed(float v) {
        float rounded = Math.round(v * 10f) / 10f;
        if (rounded < 0.5f) rounded = 0.5f;
        if (rounded > 5.0f) rounded = 5.0f;
        return rounded;
    }

    private void saveSpeed(float v) {
        cursorSpeed = clampSpeed(v);
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putFloat(KEY_SPEED, cursorSpeed).commit();
        updateSpeedLabel();
    }

    private void updateSpeedLabel() {
        tvSpeed.setText(String.format(Locale.US, "速度 %.1fx", cursorSpeed));
    }

    private void showBadge(String msg) {
        badgeText = msg;
        surfaceView.invalidate();
        uiHandler.removeCallbacks(clearBadgeRunnable);
        uiHandler.postDelayed(clearBadgeRunnable, 600L);
    }

    private void vibrateShort(long ms) {
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(ms);
        } catch (Throwable ignored) {}
    }

    private void openSpeedDialog() {
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(16, 12, 16, 12);

        final TextView tvVal = new TextView(ctx);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        tvVal.setTextColor(0xFF38BDF8);
        tvVal.setGravity(Gravity.CENTER);
        tvVal.setText(String.format(Locale.US, "当前光标速度: %.1fx", cursorSpeed));
        panel.addView(tvVal);

        // Row 1: Fine/Coarse decimal step buttons (-0.5, -0.1, +0.1, +0.5)
        LinearLayout rowStep = new LinearLayout(ctx);
        rowStep.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = 10;

        final float[] deltas = new float[] { -0.5f, -0.1f, 0.1f, 0.5f };
        final String[] labels = new String[] { "-0.5", "-0.1", "+0.1", "+0.5" };
        for (int i = 0; i < deltas.length; i++) {
            final float d = deltas[i];
            Button b = new Button(ctx);
            b.setText(labels[i]);
            b.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    saveSpeed(cursorSpeed + d);
                    tvVal.setText(String.format(Locale.US, "当前光标速度: %.1fx", cursorSpeed));
                }
            });
            rowStep.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        panel.addView(rowStep, rLp);

        // Row 2: Quick presets (1.0, 2.0, 3.0, 4.0, 5.0)
        LinearLayout rowPreset = new LinearLayout(ctx);
        rowPreset.setOrientation(LinearLayout.HORIZONTAL);
        final float[] presets = new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        for (int i = 0; i < presets.length; i++) {
            final float p = presets[i];
            Button b = new Button(ctx);
            b.setText(String.format(Locale.US, "%.0f", p));
            b.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    saveSpeed(p);
                    tvVal.setText(String.format(Locale.US, "当前光标速度: %.1fx", cursorSpeed));
                }
            });
            rowPreset.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        panel.addView(rowPreset, rLp);

        new AlertDialog.Builder(ctx)
                .setTitle("平板光标速度 (0.5 ~ 5.0)")
                .setView(panel)
                .setPositiveButton("确定", null)
                .show();
    }

    private void openIpDialog() {
        final EditText input = new EditText(ctx);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("例如 192.168.1.108");
        input.setText(client.getSavedIp());

        new AlertDialog.Builder(ctx)
                .setTitle("手动填写小米平板局域网 IP")
                .setView(input)
                .setPositiveButton("连接", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String ip = input.getText().toString().trim();
                        if (ip.length() > 0) {
                            client.setManualIp(ip);
                            Toast.makeText(ctx, "正在连接 " + ip, Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private final class TouchpadSurfaceView extends View {
        private final Paint paintText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint paintSub = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint paintBadge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint paintRing = new Paint(Paint.ANTI_ALIAS_FLAG);

        private float downX, downY, lastX, lastY;
        private float accumX = 0f, accumY = 0f;
        private float scrollAccumY = 0f;
        private boolean moved = false;
        private boolean longPressed = false;
        private boolean isSecondTap = false;
        private boolean scrollActive = false;

        private long lastTapUpMs = 0L;
        private float lastTapUpX = 0f, lastTapUpY = 0f;

        private float touchX = -1f, touchY = -1f;

        private final Runnable longPressRunnable = new Runnable() {
            @Override
            public void run() {
                if (!moved && !isSecondTap) {
                    longPressed = true;
                    vibrateShort(38L);
                    client.sendRightClick();
                    showBadge("右键点击");
                }
            }
        };

        TouchpadSurfaceView(Context context) {
            super(context);
            paintText.setColor(0xFF334155);
            paintText.setTextAlign(Paint.Align.CENTER);
            paintText.setTextSize(15f);

            paintSub.setColor(0xFF1E293B);
            paintSub.setTextAlign(Paint.Align.CENTER);
            paintSub.setTextSize(12f);

            paintBadge.setColor(0xFF38BDF8);
            paintBadge.setTextAlign(Paint.Align.CENTER);
            paintBadge.setTextSize(18f);
            paintBadge.setFakeBoldText(true);

            paintRing.setColor(0x4438BDF8);
            paintRing.setStyle(Paint.Style.STROKE);
            paintRing.setStrokeWidth(2f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            float cx = w * 0.5f;
            float cy = h * 0.5f;

            canvas.drawText(isConnected ? "小米平板 · 全屏光标触摸板" : statusText, cx, cy - 24f, paintText);
            canvas.drawText("单指滑动=光标 | 单击=左键 | 长按0.5秒=右键", cx, cy + 4f, paintSub);
            canvas.drawText("双击按住上下滑=滚轮 | 甩一下手机=退出", cx, cy + 24f, paintSub);

            if (badgeText != null && badgeText.length() > 0) {
                canvas.drawText(badgeText, cx, cy - 56f, paintBadge);
            }
            if (touchX >= 0f && touchY >= 0f) {
                canvas.drawCircle(touchX, touchY, scrollActive ? 28f : 18f, paintRing);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int action = ev.getAction() & MotionEvent.ACTION_MASK;
            float x = ev.getX();
            float y = ev.getY();
            long now = System.currentTimeMillis();

            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    lastX = x;
                    lastY = y;
                    touchX = x;
                    touchY = y;
                    accumX = 0f;
                    accumY = 0f;
                    scrollAccumY = 0f;
                    moved = false;
                    longPressed = false;
                    scrollActive = false;

                    float distLast = (float) Math.hypot(x - lastTapUpX, y - lastTapUpY);
                    if ((now - lastTapUpMs) <= DOUBLE_TAP_WINDOW_MS && distLast < 90f) {
                        isSecondTap = true;
                    } else {
                        isSecondTap = false;
                        uiHandler.removeCallbacks(longPressRunnable);
                        uiHandler.postDelayed(longPressRunnable, LONG_PRESS_MS);
                    }
                    invalidate();
                    return true;

                case MotionEvent.ACTION_MOVE:
                    touchX = x;
                    touchY = y;
                    float dx = x - lastX;
                    float dy = y - lastY;
                    lastX = x;
                    lastY = y;

                    if (!moved && Math.hypot(x - downX, y - downY) > MOVE_SLOP_PX) {
                        moved = true;
                        uiHandler.removeCallbacks(longPressRunnable);
                        if (isSecondTap) {
                            scrollActive = true;
                            showBadge("滚轮滑动中");
                        }
                    }

                    if (longPressed) {
                        invalidate();
                        return true;
                    }

                    if (scrollActive) {
                        scrollAccumY += dy;
                        int steps = (int) (scrollAccumY / SCROLL_STEP_PX);
                        if (steps != 0) {
                            scrollAccumY -= steps * SCROLL_STEP_PX;
                            // Finger down -> scroll down (+1), finger up -> scroll up (-1)
                            client.sendWheel(steps > 0 ? 1 : -1);
                        }
                    } else if (moved) {
                        accumX += dx * cursorSpeed;
                        accumY += dy * cursorSpeed;
                        int mx = (int) accumX;
                        int my = (int) accumY;
                        if (mx != 0 || my != 0) {
                            accumX -= mx;
                            accumY -= my;
                            client.sendMove(mx, my);
                        }
                    }
                    invalidate();
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    uiHandler.removeCallbacks(longPressRunnable);
                    touchX = -1f;
                    touchY = -1f;

                    if (action == MotionEvent.ACTION_UP && !longPressed && !moved) {
                        if (isSecondTap) {
                            client.sendLeftClick();
                            lastTapUpMs = 0L;
                            showBadge("左键双击");
                        } else {
                            client.sendLeftClick();
                            lastTapUpMs = now;
                            lastTapUpX = x;
                            lastTapUpY = y;
                            showBadge("左键");
                        }
                    } else if (scrollActive) {
                        lastTapUpMs = 0L;
                    }
                    isSecondTap = false;
                    scrollActive = false;
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(ev);
        }
    }
}
