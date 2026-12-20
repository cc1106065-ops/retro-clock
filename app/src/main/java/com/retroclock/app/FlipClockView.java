package com.retroclock.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class FlipClockView extends View {

    public static final int MODE_CLOCK = 0;
    public static final int MODE_TIMER = 1;

    public static final int THEME_DARK = 0;
    public static final int THEME_AMBER = 1;
    public static final int THEME_EINK = 2;
    public static final int THEME_MATRIX = 3;

    private int mode = MODE_CLOCK;
    private int theme = THEME_DARK;

    private String leftDigits = "00";
    private String rightDigits = "00";
    private String secDigits = "00";
    private String dateLine = "";
    private String batteryLine = "";
    private String lanTitle = "";
    private String lanSub = "";
    private String ipHint = "";

    private boolean timerRunning = false;
    private boolean timerFinished = false;
    private int timerPresetMin = 10;

    // Flip animation state (0.0f -> 1.0f)
    private String prevLeft = "";
    private String prevRight = "";
    private float flipProgress = 1.0f;
    private long flipStartMs = 0L;
    private static final long FLIP_DURATION_MS = 380L;

    // Subtle burn-in pixel shift
    private int shiftX = 0;
    private int shiftY = 0;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint splitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint digitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallDigitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rectCardL = new RectF();
    private final RectF rectCardR = new RectF();
    private final RectF rectSec = new RectF();
    private final RectF rectBar = new RectF();
    private final RectF rectBtnMode = new RectF();
    private final RectF rectBtnAction = new RectF();
    private final RectF rectBtnPreset = new RectF();
    private final RectF rectBtnSettings = new RectF();
    private final Rect textBounds = new Rect();

    private final SimpleDateFormat fmtDate = new SimpleDateFormat("yyyy-MM-dd EEEE", Locale.CHINA);
    private final SimpleDateFormat fmtHH = new SimpleDateFormat("HH", Locale.US);
    private final SimpleDateFormat fmtMM = new SimpleDateFormat("mm", Locale.US);
    private final SimpleDateFormat fmtSS = new SimpleDateFormat("ss", Locale.US);

    public FlipClockView(Context context) {
        super(context);
        digitPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        digitPaint.setTextAlign(Paint.Align.CENTER);
        smallDigitPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        smallDigitPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
        subTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        subTextPaint.setTextAlign(Paint.Align.CENTER);
        pillStrokePaint.setStyle(Paint.Style.STROKE);
        pillStrokePaint.setStrokeWidth(1.5f);
    }

    public void setTheme(int t) {
        this.theme = t % 4;
        invalidate();
    }

    public int getThemeId() {
        return this.theme;
    }

    public void setMode(int m) {
        this.mode = m;
        this.flipProgress = 1.0f;
        invalidate();
    }

    public int getMode() {
        return this.mode;
    }

    public void setBatteryLine(String b) {
        this.batteryLine = b == null ? "" : b;
        invalidate();
    }

    public void setIpHint(String ip) {
        this.ipHint = ip == null ? "" : ip;
        invalidate();
    }

    public void setLanStatus(String title, String sub) {
        this.lanTitle = title == null ? "" : title;
        this.lanSub = sub == null ? "" : sub;
        invalidate();
    }

    public void updateClockNow() {
        Date now = new Date();
        String hh = fmtHH.format(now);
        String mm = fmtMM.format(now);
        String ss = fmtSS.format(now);
        this.dateLine = fmtDate.format(now);
        this.secDigits = ss;

        if (mode == MODE_CLOCK) {
            if (!hh.equals(leftDigits) || !mm.equals(rightDigits)) {
                prevLeft = leftDigits;
                prevRight = rightDigits;
                leftDigits = hh;
                rightDigits = mm;
                flipStartMs = System.currentTimeMillis();
                flipProgress = 0.0f;
                int minInt = 0;
                try {
                    minInt = Integer.parseInt(mm);
                } catch (Exception ignored) {
                }
                shiftX = (minInt % 3) - 1;
                shiftY = ((minInt / 3) % 3) - 1;
            }
        }
        invalidate();
    }

    public void updateTimerDisplay(int remainSeconds, boolean running, boolean finished, int presetMin) {
        this.timerRunning = running;
        this.timerFinished = finished;
        this.timerPresetMin = presetMin;
        if (remainSeconds < 0) remainSeconds = 0;
        int m = remainSeconds / 60;
        int s = remainSeconds % 60;
        String mm = (m < 10 ? "0" : "") + m;
        String ss = (s < 10 ? "0" : "") + s;
        if (mode == MODE_TIMER) {
            if (!mm.equals(leftDigits) || !ss.equals(rightDigits)) {
                prevLeft = leftDigits;
                prevRight = rightDigits;
                leftDigits = mm;
                rightDigits = ss;
                flipStartMs = System.currentTimeMillis();
                flipProgress = 0.0f;
            }
        }
        invalidate();
    }

    public int hitTestButton(float x, float y) {
        if (rectBtnMode.contains(x, y)) return 1;
        if (rectBtnAction.contains(x, y)) return 2;
        if (rectBtnPreset.contains(x, y)) return 3;
        if (rectBtnSettings.contains(x, y)) return 4;
        return 0;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Theme palette
        int cBg, cCard, cCardBorder, cDigit, cSub, cAccent, cSplit, cPillBg;
        if (theme == THEME_AMBER) {
            cBg = Color.rgb(10, 8, 5);
            cCard = Color.rgb(26, 20, 12);
            cCardBorder = Color.rgb(74, 52, 24);
            cDigit = Color.rgb(255, 196, 102);
            cSub = Color.rgb(180, 134, 72);
            cAccent = Color.rgb(255, 174, 66);
            cSplit = Color.rgb(8, 6, 4);
            cPillBg = Color.rgb(34, 26, 15);
        } else if (theme == THEME_EINK) {
            cBg = Color.rgb(242, 242, 238);
            cCard = Color.rgb(255, 255, 255);
            cCardBorder = Color.rgb(198, 198, 192);
            cDigit = Color.rgb(24, 24, 28);
            cSub = Color.rgb(96, 96, 102);
            cAccent = Color.rgb(20, 20, 24);
            cSplit = Color.rgb(220, 220, 214);
            cPillBg = Color.rgb(230, 230, 224);
        } else if (theme == THEME_MATRIX) {
            cBg = Color.rgb(4, 10, 6);
            cCard = Color.rgb(12, 24, 16);
            cCardBorder = Color.rgb(28, 72, 42);
            cDigit = Color.rgb(92, 242, 136);
            cSub = Color.rgb(66, 160, 96);
            cAccent = Color.rgb(110, 255, 154);
            cSplit = Color.rgb(3, 8, 5);
            cPillBg = Color.rgb(16, 34, 22);
        } else {
            cBg = Color.rgb(8, 8, 10);
            cCard = Color.rgb(26, 27, 31);
            cCardBorder = Color.rgb(52, 54, 62);
            cDigit = Color.rgb(244, 245, 248);
            cSub = Color.rgb(142, 146, 158);
            cAccent = Color.rgb(255, 108, 78);
            cSplit = Color.rgb(6, 6, 8);
            cPillBg = Color.rgb(30, 32, 38);
        }

        bgPaint.setColor(cBg);
        canvas.drawRect(0, 0, w, h, bgPaint);

        // Animate flip progress
        if (flipProgress < 1.0f) {
            long elapsed = System.currentTimeMillis() - flipStartMs;
            flipProgress = Math.min(1.0f, (float) elapsed / (float) FLIP_DURATION_MS);
            postInvalidateDelayed(25);
        }

        boolean isLandscape = w > h;
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0f) density = 1.0f;

        canvas.save();
        canvas.translate(shiftX, shiftY);

        // 1. Top status bar (Date + Battery)
        float topY = isLandscape ? (h * 0.11f) : (h * 0.08f);
        subTextPaint.setColor(cSub);
        subTextPaint.setTextSize((isLandscape ? 13f : 14f) * density);
        String topStr = dateLine;
        if (batteryLine.length() > 0) {
            topStr = topStr + "  ·  " + batteryLine;
        }
        canvas.drawText(topStr, w * 0.5f, topY, subTextPaint);

        // 2. Flip cards geometry
        float cardTop, cardBottom, cardGap, cardMarginX;
        if (isLandscape) {
            cardMarginX = w * 0.06f;
            cardGap = w * 0.04f;
            cardTop = h * 0.16f;
            cardBottom = h * 0.67f;
        } else {
            cardMarginX = w * 0.05f;
            cardGap = w * 0.035f;
            cardTop = h * 0.15f;
            cardBottom = h * 0.52f;
        }
        float cardW = (w - cardMarginX * 2f - cardGap) / 2f;
        float cardH = cardBottom - cardTop;
        float cornerR = Math.min(cardW, cardH) * 0.10f;

        rectCardL.set(cardMarginX, cardTop, cardMarginX + cardW, cardBottom);
        rectCardR.set(cardMarginX + cardW + cardGap, cardTop, cardMarginX + cardW * 2f + cardGap, cardBottom);

        float digitSize = Math.min(cardW * 0.72f, cardH * 0.76f);
        digitPaint.setTextSize(digitSize);
        digitPaint.setColor(cDigit);

        drawFlipCard(canvas, rectCardL, leftDigits, prevLeft, cornerR, cCard, cCardBorder, cSplit, cDigit);
        drawFlipCard(canvas, rectCardR, rightDigits, prevRight, cornerR, cCard, cCardBorder, cSplit, cDigit);

        // Blinking colon / mode indicator between cards
        float midX = w * 0.5f;
        float midY = (cardTop + cardBottom) * 0.5f;
        pillPaint.setColor(mode == MODE_TIMER && timerRunning ? cAccent : cSub);
        float dotR = Math.max(2.5f, cardGap * 0.16f);
        canvas.drawCircle(midX, midY - cardH * 0.14f, dotR, pillPaint);
        canvas.drawCircle(midX, midY + cardH * 0.14f, dotR, pillPaint);

        // Small seconds badge in clock mode (bottom-right of right card)
        if (mode == MODE_CLOCK) {
            float secW = 36f * density;
            float secH = 22f * density;
            rectSec.set(rectCardR.right - secW - 6f * density, rectCardR.bottom - secH - 6f * density,
                    rectCardR.right - 6f * density, rectCardR.bottom - 6f * density);
            pillPaint.setColor(cBg);
            canvas.drawRoundRect(rectSec, 5f * density, 5f * density, pillPaint);
            smallDigitPaint.setColor(cSub);
            smallDigitPaint.setTextSize(13f * density);
            drawCenteredText(canvas, secDigits, rectSec.centerX(), rectSec.centerY(), smallDigitPaint);
        }

        // 3. LAN Sub-Screen / Status Banner (middle area below flip cards)
        float bannerTop = cardBottom + (isLandscape ? h * 0.04f : h * 0.045f);
        float bannerBottom = isLandscape ? (h * 0.82f) : (h * 0.77f);
        rectBar.set(cardMarginX, bannerTop, w - cardMarginX, bannerBottom);
        pillPaint.setColor(cPillBg);
        pillStrokePaint.setColor(cCardBorder);
        canvas.drawRoundRect(rectBar, 10f * density, 10f * density, pillPaint);
        canvas.drawRoundRect(rectBar, 10f * density, 10f * density, pillStrokePaint);

        String displayTitle;
        String displaySub;
        if (mode == MODE_TIMER) {
            if (timerFinished) {
                displayTitle = "冥想 / 计时已完成";
                displaySub = "轻放松 20 秒，再缓慢睁眼起身";
            } else if (timerRunning) {
                displayTitle = timerPresetMin + " 分钟专注计时进行中";
                displaySub = lanTitle.length() > 0 ? ("当前：" + lanTitle) : "保持呼吸自然，无弹窗零打扰";
            } else {
                displayTitle = "纯净 " + timerPresetMin + " 分钟冥想计时器";
                displaySub = "点下方「开始」计时 · 到点柔和提示音";
            }
        } else {
            if (lanTitle.length() > 0) {
                displayTitle = lanTitle;
                displaySub = lanSub.length() > 0 ? lanSub : ("局域网副屏已连接 · " + ipHint);
            } else {
                displayTitle = "桌面纯净模式 · 副屏待命中";
                displaySub = ipHint.length() > 0 ? ("局域网推送：" + ipHint) : "连接 Wi-Fi 后开启局域网状态副屏";
            }
        }

        textPaint.setColor(timerFinished ? cAccent : cDigit);
        textPaint.setTextSize((isLandscape ? 14f : 16f) * density);
        subTextPaint.setColor(cSub);
        subTextPaint.setTextSize((isLandscape ? 11.5f : 12.5f) * density);

        float line1Y = rectBar.top + rectBar.height() * 0.38f;
        float line2Y = rectBar.top + rectBar.height() * 0.74f;
        drawCenteredText(canvas, trimText(displayTitle, 26), rectBar.centerX(), line1Y, textPaint);
        drawCenteredText(canvas, trimText(displaySub, 34), rectBar.centerX(), line2Y, subTextPaint);

        // 4. Bottom minimalist control strip (4 clean touch pills)
        float btnTop = isLandscape ? (h * 0.855f) : (h * 0.83f);
        float btnBottom = isLandscape ? (h * 0.965f) : (h * 0.945f);
        float btnGap = 6f * density;
        float totalBtnW = w - cardMarginX * 2f;
        float oneW = (totalBtnW - btnGap * 3f) / 4f;

        rectBtnMode.set(cardMarginX, btnTop, cardMarginX + oneW, btnBottom);
        rectBtnAction.set(rectBtnMode.right + btnGap, btnTop, rectBtnMode.right + btnGap + oneW, btnBottom);
        rectBtnPreset.set(rectBtnAction.right + btnGap, btnTop, rectBtnAction.right + btnGap + oneW, btnBottom);
        rectBtnSettings.set(rectBtnPreset.right + btnGap, btnTop, rectBtnPreset.right + btnGap + oneW, btnBottom);

        drawPillButton(canvas, rectBtnMode, mode == MODE_CLOCK ? "切计时" : "切时钟", false, cPillBg, cCardBorder, cDigit, cAccent, density);
        if (mode == MODE_TIMER) {
            String actLabel = timerRunning ? "暂停" : (timerFinished ? "重置" : "开始");
            drawPillButton(canvas, rectBtnAction, actLabel, true, cPillBg, cCardBorder, cDigit, cAccent, density);
            drawPillButton(canvas, rectBtnPreset, timerPresetMin + "分", false, cPillBg, cCardBorder, cDigit, cAccent, density);
        } else {
            drawPillButton(canvas, rectBtnAction, "10分冥想", true, cPillBg, cCardBorder, cDigit, cAccent, density);
            drawPillButton(canvas, rectBtnPreset, "换主题", false, cPillBg, cCardBorder, cDigit, cAccent, density);
        }
        drawPillButton(canvas, rectBtnSettings, "副屏设置", false, cPillBg, cCardBorder, cDigit, cAccent, density);

        canvas.restore();
    }

    private void drawFlipCard(Canvas canvas, RectF rect, String currentText, String oldText,
                              float r, int cCard, int cBorder, int cSplit, int cDigit) {
        // Card body
        cardPaint.setColor(cCard);
        canvas.drawRoundRect(rect, r, r, cardPaint);

        // Subtle border
        pillStrokePaint.setColor(cBorder);
        canvas.drawRoundRect(rect, r, r, pillStrokePaint);

        // Digit with subtle flip scale when changing
        boolean changed = !currentText.equals(oldText) && flipProgress < 1.0f;
        canvas.save();
        if (changed) {
            float scaleY = 0.78f + 0.22f * flipProgress;
            canvas.scale(1.0f, scaleY, rect.centerX(), rect.centerY());
        }
        digitPaint.setColor(cDigit);
        drawCenteredText(canvas, currentText, rect.centerX(), rect.centerY(), digitPaint);
        canvas.restore();

        // Center mechanical hinge line
        splitPaint.setColor(cSplit);
        splitPaint.setStrokeWidth(Math.max(2f, rect.height() * 0.018f));
        canvas.drawLine(rect.left, rect.centerY(), rect.right, rect.centerY(), splitPaint);
    }

    private void drawPillButton(Canvas canvas, RectF r, String label, boolean highlight,
                                int cBg, int cBorder, int cText, int cAccent, float density) {
        pillPaint.setColor(highlight ? cAccent : cBg);
        canvas.drawRoundRect(r, 8f * density, 8f * density, pillPaint);
        if (!highlight) {
            pillStrokePaint.setColor(cBorder);
            canvas.drawRoundRect(r, 8f * density, 8f * density, pillStrokePaint);
        }
        textPaint.setColor(highlight ? Color.WHITE : cText);
        textPaint.setTextSize(12.5f * density);
        drawCenteredText(canvas, label, r.centerX(), r.centerY(), textPaint);
    }

    private void drawCenteredText(Canvas canvas, String text, float cx, float cy, Paint paint) {
        if (text == null || text.length() == 0) return;
        paint.getTextBounds(text, 0, text.length(), textBounds);
        float y = cy - textBounds.exactCenterY();
        canvas.drawText(text, cx, y, paint);
    }

    private String trimText(String s, int maxLen) {
        if (s == null) return "";
        if (s.length() <= maxLen) return s;
        return s.substring(0, maxLen - 1) + "…";
    }
}
