package com.retroclock.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;

/**
 * Full-Screen PC Touchpad View (Android 2.3.5 / API 9+ compatible, pure integer/pre-allocated Paint):
 * - Entire screen acts as a smooth PC mouse touchpad
 * - Draws a clear PC screen mouse pointer icon + live touch cursor arrow
 * - Top-right Back button ("← 返回") to return to the main remote interface
 * - Top-left independent Settings shortcut ("⚙ 设置") & gesture hints
 * - Supports independently configured single-tap, double-tap, long-press, and pointer speed
 */
public final class FullTouchpadView extends View {

    public interface Callback {
        void onExitTouchpad();
        void onOpenTouchpadSettings();
    }

    private final Context ctx;
    private final PcRemoteHub hub;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointerFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointerStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint watermarkFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint watermarkStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF outerBox = new RectF();
    private final RectF backBtnRect = new RectF();
    private final RectF settingsBtnRect = new RectF();
    private final RectF popupRect = new RectF();
    private final Path pointerPath = new Path();
    private final Path watermarkPath = new Path();

    // Independent settings (injected from RemoteControlView)
    private String singleTapAction = "MOUSE_LEFT";
    private String doubleTapAction = "MOUSE_RIGHT";
    private String longPressAction = "MOUSE_RIGHT";
    private float pointerSpeed = 2.0f;
    private String speedHintText = "滑动移动电脑指针 · 速度 2.0x";
    private String legendText = "单:左键 双:双击 长:右键";
    private boolean shakeEnabled = true;
    private long lastMoveDrawMs = 0L;

    // Touch tracking
    private float downX = 0f;
    private float downY = 0f;
    private float lastX = 0f;
    private float lastY = 0f;
    private float cursorVisualX = -1f;
    private float cursorVisualY = -1f;
    private boolean fingerDown = false;
    private boolean moved = false;
    private boolean longTriggered = false;
    private boolean hitBackBtn = false;
    private boolean hitSettingsBtn = false;
    private long lastTapTime = 0L;
    private boolean secondTapArmed = false;
    private boolean dragHeld = false;
    private boolean twoFingerMode = false;
    private boolean twoFingerMoved = false;
    private float lastTwoY = 0f;
    private float scrollAccum = 0f;

    private String popupText = "";
    private final Runnable hidePopupRunnable = new Runnable() {
        @Override
        public void run() {
            popupText = "";
            invalidate();
        }
    };

    private final Runnable pendingSingleTap = new Runnable() {
        @Override
        public void run() {
            executeTouchpadAction(singleTapAction, false);
        }
    };

    private final Runnable longPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (!moved && fingerDown && !twoFingerMode && !dragHeld) {
                longTriggered = true;
                dragHeld = true;
                lastTapTime = 0L;
                secondTapArmed = false;
                handler.removeCallbacks(pendingSingleTap);
                vibrateQuick(32L);
                hub.sendMouseBtn("left", "down");
                showPopup("左键按住 · 滑动选字/拖拽");
            }
        }
    };

    public FullTouchpadView(Context context, PcRemoteHub hub, Callback cb) {
        super(context);
        this.ctx = context;
        this.hub = hub;
        this.callback = cb;

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(0xFF0B1120);

        gridPaint.setStyle(Paint.Style.FILL);
        gridPaint.setColor(0xFF1E293B);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2.4f);
        borderPaint.setColor(0xFF0EA5E9);

        hintPaint.setTextAlign(Paint.Align.LEFT);
        hintPaint.setTextSize(11.5f);
        hintPaint.setColor(0xFF94A3B8);

        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setTextSize(13f);
        titlePaint.setFakeBoldText(true);
        titlePaint.setColor(0xFF38BDF8);

        btnBgPaint.setStyle(Paint.Style.FILL);
        btnBorderPaint.setStyle(Paint.Style.STROKE);
        btnBorderPaint.setStrokeWidth(1.8f);
        btnTextPaint.setTextAlign(Paint.Align.CENTER);
        btnTextPaint.setTextSize(12.5f);
        btnTextPaint.setFakeBoldText(true);
        btnTextPaint.setColor(0xFFF8FAFC);

        pointerFillPaint.setStyle(Paint.Style.FILL);
        pointerFillPaint.setColor(0xFFF8FAFC);

        pointerStrokePaint.setStyle(Paint.Style.STROKE);
        pointerStrokePaint.setStrokeWidth(2.0f);
        pointerStrokePaint.setColor(0xFF0284C7);

        watermarkFillPaint.setStyle(Paint.Style.FILL);
        watermarkFillPaint.setColor(0x2838BDF8);

        watermarkStrokePaint.setStyle(Paint.Style.STROKE);
        watermarkStrokePaint.setStrokeWidth(2.4f);
        watermarkStrokePaint.setColor(0x6638BDF8);

        ripplePaint.setStyle(Paint.Style.STROKE);
        ripplePaint.setStrokeWidth(2.0f);
        ripplePaint.setColor(0xAA38BDF8);

        popupBgPaint.setStyle(Paint.Style.FILL);
        popupBgPaint.setColor(0xE80F172A);
        popupBorderPaint.setStyle(Paint.Style.STROKE);
        popupBorderPaint.setStrokeWidth(2.2f);
        popupBorderPaint.setColor(0xFF38BDF8);
        popupTextPaint.setTextAlign(Paint.Align.CENTER);
        popupTextPaint.setTextSize(17f);
        popupTextPaint.setFakeBoldText(true);
        popupTextPaint.setColor(0xFFF8FAFC);
    }

    public void applyConfig(String singleAct, String doubleAct, String longAct, float speed, boolean shakeOn) {
        this.singleTapAction = (singleAct != null && singleAct.length() > 0) ? singleAct : "MOUSE_LEFT";
        this.doubleTapAction = (doubleAct != null && doubleAct.length() > 0) ? doubleAct : "MOUSE_RIGHT";
        this.longPressAction = (longAct != null && longAct.length() > 0) ? longAct : "MOUSE_RIGHT";
        this.pointerSpeed = speed > 0.4f ? speed : 2.0f;
        int sp10 = Math.round(this.pointerSpeed * 10f);
        this.speedHintText = "滑动移动电脑指针 · 速度 " + (sp10 / 10) + "." + (sp10 % 10) + "x";
        this.legendText = "单:" + shortLabelForAction(this.singleTapAction)
                + " 双:" + shortLabelForAction(this.doubleTapAction)
                + " 长:" + shortLabelForAction(this.longPressAction);
        this.shakeEnabled = shakeOn;
        invalidate();
    }

    public static String shortLabelForAction(String code) {
        if ("MOUSE_LEFT".equals(code)) return "左键";
        if ("MOUSE_DBL".equals(code)) return "双击";
        if ("MOUSE_RIGHT".equals(code)) return "右键";
        if ("ENTER".equals(code)) return "回车";
        if ("BACKSPACE".equals(code)) return "退格";
        if ("COPY".equals(code)) return "复制";
        if ("PASTE".equals(code)) return "粘贴";
        if ("ESC".equals(code)) return "ESC";
        if ("NONE".equals(code)) return "无";
        return code != null ? code : "左键";
    }

    private void showPopup(String label) {
        if (label == null || label.length() == 0) return;
        popupText = "✓ " + label;
        handler.removeCallbacks(hidePopupRunnable);
        handler.postDelayed(hidePopupRunnable, 950L);
        invalidate();
    }

    private void vibrateQuick(long ms) {
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(ms);
        } catch (Throwable ignored) {}
    }

    private void executeTouchpadAction(String code, boolean isLong) {
        if (code == null || "NONE".equals(code)) return;
        vibrateQuick(isLong ? 38L : 18L);
        showPopup(shortLabelForAction(code));
        if ("MOUSE_LEFT".equals(code)) {
            hub.sendMouseBtn("left", "click");
        } else if ("MOUSE_DBL".equals(code)) {
            hub.sendMouseBtn("left", "dblclick");
        } else if ("MOUSE_RIGHT".equals(code)) {
            hub.sendMouseBtn("right", "click");
        } else {
            hub.sendSpecialKey(code);
        }
    }

    private void buildCursorPath(Path p, float tipX, float tipY, float scale) {
        p.reset();
        p.moveTo(tipX, tipY);
        p.lineTo(tipX, tipY + 26f * scale);
        p.lineTo(tipX + 6.5f * scale, tipY + 20.5f * scale);
        p.lineTo(tipX + 11.5f * scale, tipY + 30f * scale);
        p.lineTo(tipX + 15.8f * scale, tipY + 28f * scale);
        p.lineTo(tipX + 10.8f * scale, tipY + 18.5f * scale);
        p.lineTo(tipX + 18.5f * scale, tipY + 18.5f * scale);
        p.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        try {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            canvas.drawRect(0, 0, w, h, bgPaint);

            // Lightweight crosshair guide lines (zero loop allocations for Android 2.3.5 Dalvik stability)
            canvas.drawLine(14f, h * 0.52f, w - 14f, h * 0.52f, gridPaint);
            canvas.drawLine(w * 0.5f, 64f, w * 0.5f, h - 16f, gridPaint);

            // Outer touchpad frame
            outerBox.set(3f, 3f, w - 3f, h - 3f);
            canvas.drawRoundRect(outerBox, 12f, 12f, borderPaint);

            // Top-right Back button ("← 返回")
            float btnH = 34f;
            float backW = 76f;
            backBtnRect.set(w - backW - 10f, 10f, w - 10f, 10f + btnH);
            btnBgPaint.setColor(hitBackBtn ? 0xFFDC2626 : 0xFF1E293B);
            btnBorderPaint.setColor(0xFFF87171);
            canvas.drawRoundRect(backBtnRect, 10f, 10f, btnBgPaint);
            canvas.drawRoundRect(backBtnRect, 10f, 10f, btnBorderPaint);
            canvas.drawText("← 返回", backBtnRect.centerX(), backBtnRect.centerY() + 4.5f, btnTextPaint);

            // Top-right secondary Settings button ("设置")
            float setW = 52f;
            settingsBtnRect.set(backBtnRect.left - setW - 8f, 10f, backBtnRect.left - 8f, 10f + btnH);
            btnBgPaint.setColor(hitSettingsBtn ? 0xFF0284C7 : 0xFF1E293B);
            btnBorderPaint.setColor(0xFF38BDF8);
            canvas.drawRoundRect(settingsBtnRect, 10f, 10f, btnBgPaint);
            canvas.drawRoundRect(settingsBtnRect, 10f, 10f, btnBorderPaint);
            canvas.drawText("设置", settingsBtnRect.centerX(), settingsBtnRect.centerY() + 4.5f, btnTextPaint);

            // Top-left gesture legend (pre-formatted string, zero allocation in onDraw)
            hintPaint.setColor(0xFFCBD5E1);
            canvas.drawText("全屏触摸板", 12f, 22f, hintPaint);
            hintPaint.setColor(0xFF94A3B8);
            canvas.drawText(legendText, 12f, 39f, hintPaint);

            // Center watermark PC screen mouse pointer icon
            float cx = w * 0.5f;
            float cy = h * 0.52f;
            buildCursorPath(watermarkPath, cx - 14f, cy - 34f, 1.9f);
            canvas.drawPath(watermarkPath, watermarkFillPaint);
            canvas.drawPath(watermarkPath, watermarkStrokePaint);

            titlePaint.setColor(0x8838BDF8);
            canvas.drawText(speedHintText, cx, cy + 44f, titlePaint);
            if (shakeEnabled) {
                titlePaint.setColor(0x6694A3B8);
                canvas.drawText("点两下第二下滑动=选字 · 摇晃切向日葵", cx, cy + 64f, titlePaint);
            }

            // Live cursor arrow following finger while touching
            if (fingerDown && cursorVisualX >= 0f && cursorVisualY >= 0f) {
                canvas.drawCircle(cursorVisualX, cursorVisualY, 16f, ripplePaint);
                buildCursorPath(pointerPath, cursorVisualX, cursorVisualY, 1.0f);
                canvas.drawPath(pointerPath, pointerFillPaint);
                canvas.drawPath(pointerPath, pointerStrokePaint);
            }

            // Action popup
            if (popupText != null && popupText.length() > 0) {
                float tw = popupTextPaint.measureText(popupText);
                float pw = Math.max(88f, tw + 30f);
                float ph = 38f;
                float py = 86f;
                popupRect.set(cx - pw * 0.5f, py - ph * 0.5f, cx + pw * 0.5f, py + ph * 0.5f);
                canvas.drawRoundRect(popupRect, 12f, 12f, popupBgPaint);
                canvas.drawRoundRect(popupRect, 12f, 12f, popupBorderPaint);
                canvas.drawText(popupText, cx, py + 6f, popupTextPaint);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getAction() & MotionEvent.ACTION_MASK;
        int ptrCount = event.getPointerCount();
        float x = event.getX();
        float y = event.getY();

        if (action == MotionEvent.ACTION_POINTER_DOWN && ptrCount >= 2) {
            twoFingerMode = true;
            twoFingerMoved = false;
            lastTwoY = (event.getY(0) + event.getY(1)) * 0.5f;
            scrollAccum = 0f;
            handler.removeCallbacks(longPressRunnable);
            handler.removeCallbacks(pendingSingleTap);
            if (dragHeld) {
                dragHeld = false;
                hub.sendMouseBtn("left", "up");
            }
            return true;
        } else if (action == MotionEvent.ACTION_DOWN) {
            hitBackBtn = backBtnRect.contains(x, y);
            hitSettingsBtn = !hitBackBtn && settingsBtnRect.contains(x, y);
            if (hitBackBtn || hitSettingsBtn) {
                invalidate();
                return true;
            }
            fingerDown = true;
            downX = x;
            downY = y;
            lastX = x;
            lastY = y;
            cursorVisualX = x;
            cursorVisualY = y;
            moved = false;
            longTriggered = false;
            twoFingerMode = false;
            twoFingerMoved = false;

            long now = SystemClock.uptimeMillis();
            if (now - lastTapTime <= 270L) {
                handler.removeCallbacks(pendingSingleTap);
                secondTapArmed = true;
            } else {
                secondTapArmed = false;
            }

            handler.removeCallbacks(longPressRunnable);
            handler.postDelayed(longPressRunnable, 440L);
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (hitBackBtn || hitSettingsBtn) return true;
            if (ptrCount >= 2 || twoFingerMode) {
                if (ptrCount >= 2) {
                    twoFingerMode = true;
                    float midY = (event.getY(0) + event.getY(1)) * 0.5f;
                    float dy2 = midY - lastTwoY;
                    lastTwoY = midY;
                    if (Math.abs(dy2) > 2f) {
                        twoFingerMoved = true;
                        scrollAccum += dy2;
                        int steps = (int) (scrollAccum / 14f);
                        if (steps != 0) {
                            scrollAccum -= steps * 14f;
                            hub.sendScroll(steps * 40, false);
                        }
                    }
                }
                return true;
            }

            float dx = x - lastX;
            float dy = y - lastY;
            lastX = x;
            lastY = y;
            cursorVisualX = x;
            cursorVisualY = y;

            if (!moved && (Math.abs(x - downX) > 9f || Math.abs(y - downY) > 9f)) {
                moved = true;
                handler.removeCallbacks(longPressRunnable);
                handler.removeCallbacks(pendingSingleTap);
                // 向日葵逻辑：点两下且第二下不松手立刻滑动 -> 自动按住左键拖拽/框选文字
                if (secondTapArmed && !dragHeld) {
                    dragHeld = true;
                    secondTapArmed = false;
                    lastTapTime = 0L;
                    vibrateQuick(24L);
                    hub.sendMouseBtn("left", "down");
                    showPopup("左键按住 · 选字/拖拽中");
                }
            }
            if (moved) {
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                float accel = dist > 14f ? 1.45f : (dist > 6f ? 1.18f : 1.0f);
                int mx = Math.round(dx * pointerSpeed * accel);
                int my = Math.round(dy * pointerSpeed * accel);
                if (mx != 0 || my != 0) {
                    hub.queueMouseMoveRel(mx, my);
                }
            }
            long nowMs = SystemClock.uptimeMillis();
            if (nowMs - lastMoveDrawMs >= 16L) {
                lastMoveDrawMs = nowMs;
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (hitBackBtn) {
                boolean inside = (action == MotionEvent.ACTION_UP) && backBtnRect.contains(x, y);
                hitBackBtn = false;
                invalidate();
                if (inside && callback != null) {
                    vibrateQuick(20L);
                    callback.onExitTouchpad();
                }
                return true;
            }
            if (hitSettingsBtn) {
                boolean inside = (action == MotionEvent.ACTION_UP) && settingsBtnRect.contains(x, y);
                hitSettingsBtn = false;
                invalidate();
                if (inside && callback != null) {
                    vibrateQuick(20L);
                    callback.onOpenTouchpadSettings();
                }
                return true;
            }
            fingerDown = false;
            handler.removeCallbacks(longPressRunnable);
            if (dragHeld) {
                dragHeld = false;
                hub.sendMouseBtn("left", "up");
                if (longTriggered && !moved && action == MotionEvent.ACTION_UP) {
                    executeTouchpadAction(longPressAction, true);
                } else {
                    vibrateQuick(14L);
                    showPopup("已松开左键");
                }
            } else if (twoFingerMode) {
                if (!twoFingerMoved && action == MotionEvent.ACTION_UP) {
                    executeTouchpadAction("MOUSE_RIGHT", false);
                }
            } else if (action == MotionEvent.ACTION_UP && !moved && !longTriggered) {
                if (secondTapArmed) {
                    secondTapArmed = false;
                    lastTapTime = 0L;
                    handler.removeCallbacks(pendingSingleTap);
                    executeTouchpadAction(doubleTapAction, false);
                } else {
                    lastTapTime = SystemClock.uptimeMillis();
                    handler.removeCallbacks(pendingSingleTap);
                    handler.postDelayed(pendingSingleTap, 220L);
                }
            }
            secondTapArmed = false;
            twoFingerMode = false;
            invalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }
}
