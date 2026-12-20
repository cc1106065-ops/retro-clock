package com.retroclock.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Pure Canvas flip clock for Android 2.3.5 (API 10):
 * - 4 themes (Classic Black, Warm Amber, Paper White, Geek Green)
 * - Vertical drag brightness callback
 * - Slight burn-in shift every minute
 * - Built-in meditation countdown overlay + LAN status banner
 */
public final class FlipClockView extends View {
    public interface BrightnessCallback {
        void onAdjustBrightness(float delta);
    }

    private static final int[] BG_COLORS = { 0xFF000000, 0xFF140D06, 0xFFF4F1EA, 0xFF06130C };
    private static final int[] CARD_COLORS = { 0xFF1A1D24, 0xFF261A0E, 0xFFFFFFFF, 0xFF0D2418 };
    private static final int[] TEXT_COLORS = { 0xFFF1F5F9, 0xFFFFB74D, 0xFF1E293B, 0xFF34D399 };
    private static final int[] SUB_COLORS = { 0xFF94A3B8, 0xFFC28E4E, 0xFF64748B, 0xFF6EE7B7 };
    private static final String[] THEME_NAMES = { "经典黑", "暖琥珀", "墨水白", "极客绿" };

    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint digitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint infoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bannerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF leftCard = new RectF();
    private final RectF rightCard = new RectF();

    private final SimpleDateFormat fmtHour = new SimpleDateFormat("HH", Locale.US);
    private final SimpleDateFormat fmtMin = new SimpleDateFormat("mm", Locale.US);
    private final SimpleDateFormat fmtSec = new SimpleDateFormat("ss", Locale.US);
    private final SimpleDateFormat fmtDate = new SimpleDateFormat("yyyy-MM-dd E", Locale.CHINA);

    private int themeIndex = 0;
    private int batteryPct = -1;
    private float batteryTemp = 0f;
    private String bannerText = "";
    private String ipHint = "";
    private long meditationEndMs = 0L;

    private float lastTouchY = 0f;
    private BrightnessCallback brightnessCallback;

    public FlipClockView(Context context) {
        super(context);
        digitPaint.setTypeface(Typeface.DEFAULT_BOLD);
        digitPaint.setTextAlign(Paint.Align.CENTER);
        infoPaint.setTextAlign(Paint.Align.CENTER);
        bannerPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setBrightnessCallback(BrightnessCallback cb) {
        this.brightnessCallback = cb;
    }

    public void cycleTheme() {
        themeIndex = (themeIndex + 1) % BG_COLORS.length;
        invalidate();
    }

    public String getThemeName() {
        return THEME_NAMES[themeIndex];
    }

    public void setBatteryInfo(int pct, float tempC) {
        this.batteryPct = pct;
        this.batteryTemp = tempC;
        invalidate();
    }

    public void setBannerText(String text) {
        this.bannerText = text == null ? "" : text;
        invalidate();
    }

    public void setIpHint(String hint) {
        this.ipHint = hint == null ? "" : hint;
        invalidate();
    }

    public void setMeditationEndMs(long endMs) {
        this.meditationEndMs = endMs;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getAction();
        if (action == MotionEvent.ACTION_DOWN) {
            lastTouchY = event.getY();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dy = lastTouchY - event.getY();
            if (Math.abs(dy) > 6f) {
                lastTouchY = event.getY();
                if (brightnessCallback != null) {
                    brightnessCallback.onAdjustBrightness(dy / Math.max(200f, getHeight()));
                }
            }
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawColor(BG_COLORS[themeIndex]);

        Date now = new Date();
        long nowMs = now.getTime();
        int minuteSeed = (int) ((nowMs / 60000L) % 5L) - 2;
        float shiftX = minuteSeed * 1.5f;
        float shiftY = ((minuteSeed + 2) % 3 - 1) * 1.5f;

        String hh = fmtHour.format(now);
        String mm = fmtMin.format(now);
        String ss = fmtSec.format(now);
        String dateLine = fmtDate.format(now);
        if (batteryPct >= 0) {
            dateLine = dateLine + "  " + batteryPct + "%";
            if (batteryTemp > 0f) {
                dateLine = dateLine + " " + String.format(Locale.US, "%.1fC", batteryTemp);
            }
        }

        infoPaint.setColor(SUB_COLORS[themeIndex]);
        infoPaint.setTextSize(Math.max(13f, Math.min(w, h) * 0.055f));
        canvas.drawText(dateLine, w * 0.5f + shiftX, h * 0.12f + shiftY, infoPaint);

        // Cards layout (landscape side-by-side or portrait stacked)
        boolean landscape = w > h;
        cardPaint.setColor(CARD_COLORS[themeIndex]);
        linePaint.setColor(BG_COLORS[themeIndex]);
        linePaint.setStrokeWidth(2.5f);
        digitPaint.setColor(TEXT_COLORS[themeIndex]);

        if (landscape) {
            float padX = w * 0.06f;
            float gap = w * 0.04f;
            float cardW = (w - padX * 2f - gap) * 0.5f;
            float cardH = h * 0.58f;
            float top = h * 0.18f + shiftY;
            leftCard.set(padX + shiftX, top, padX + cardW + shiftX, top + cardH);
            rightCard.set(padX + cardW + gap + shiftX, top, padX + cardW * 2f + gap + shiftX, top + cardH);
            drawFlipCard(canvas, leftCard, hh, cardH * 0.66f);
            drawFlipCard(canvas, rightCard, mm, cardH * 0.66f);
            infoPaint.setTextSize(Math.max(12f, cardH * 0.11f));
            canvas.drawText(ss, rightCard.right - 18f, rightCard.bottom - 10f, infoPaint);
        } else {
            float cardW = w * 0.78f;
            float cardH = h * 0.28f;
            float left = (w - cardW) * 0.5f + shiftX;
            float top1 = h * 0.17f + shiftY;
            float top2 = top1 + cardH + h * 0.04f;
            leftCard.set(left, top1, left + cardW, top1 + cardH);
            rightCard.set(left, top2, left + cardW, top2 + cardH);
            drawFlipCard(canvas, leftCard, hh, cardH * 0.72f);
            drawFlipCard(canvas, rightCard, mm, cardH * 0.72f);
            infoPaint.setTextSize(Math.max(12f, cardH * 0.13f));
            canvas.drawText(ss, rightCard.right - 20f, rightCard.bottom - 10f, infoPaint);
        }

        // Bottom banner (meditation timer OR pushed LAN text OR IP hint)
        float bottomY = h * 0.88f;
        bannerPaint.setTextSize(Math.max(14f, Math.min(w, h) * 0.058f));
        if (meditationEndMs > nowMs) {
            long remSec = (meditationEndMs - nowMs + 999L) / 1000L;
            long m = remSec / 60L;
            long s = remSec % 60L;
            bannerPaint.setColor(0xFF34D399);
            canvas.drawText(String.format(Locale.US, "冥想倒计时 %02d:%02d", m, s), w * 0.5f, bottomY, bannerPaint);
        } else if (bannerText.length() > 0) {
            bannerPaint.setColor(TEXT_COLORS[themeIndex]);
            canvas.drawText(bannerText, w * 0.5f, bottomY, bannerPaint);
        } else if (ipHint.length() > 0) {
            bannerPaint.setColor(SUB_COLORS[themeIndex]);
            bannerPaint.setTextSize(Math.max(12f, Math.min(w, h) * 0.045f));
            canvas.drawText(ipHint, w * 0.5f, bottomY, bannerPaint);
        }
    }

    private void drawFlipCard(Canvas canvas, RectF rect, String text, float textSize) {
        canvas.drawRoundRect(rect, 14f, 14f, cardPaint);
        digitPaint.setTextSize(textSize);
        Paint.FontMetrics fm = digitPaint.getFontMetrics();
        float baseline = rect.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(text, rect.centerX(), baseline, digitPaint);
        canvas.drawLine(rect.left + 4f, rect.centerY(), rect.right - 4f, rect.centerY(), linePaint);
    }
}
