package com.retroclock.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Pure Canvas Sunflower Remote Screen for Android 2.3.5 (API 10 / 320x480):
 * - Streams RGB_565 frames from PocketHubInput v1.9.0 (default 240p for smooth single-core decoding, toggleable to 360p)
 * - Draws live Windows cursor shape
 * - Supports Touchpad-style relative mode OR Direct absolute tap mode
 * - Single tap = Left click; Long press (350ms) + slide = Hold left button & drag window
 */
public final class SunflowerCanvasView extends LinearLayout implements PcRemoteHub.FrameListener {
    public interface OrientationCallback {
        void onToggleOrientation();
    }

    private final PcRemoteHub hub;
    private final OrientationCallback orientationCallback;
    private final ScreenCanvas screenCanvas;
    private final Button btnQuality;
    private final Button btnPointerMode;
    private final TextView lblFps;

    private boolean directTouchMode = true; // true = tap where you touch, false = touchpad relative move
    private String currentMode = "240p";

    public SunflowerCanvasView(Context context, final PcRemoteHub hub, OrientationCallback orientationCb) {
        super(context);
        this.hub = hub;
        this.orientationCallback = orientationCb;
        setOrientation(VERTICAL);
        setBackgroundColor(0xFF000000);

        screenCanvas = new ScreenCanvas(context, hub);
        addView(screenCanvas, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        // Compact bottom toolbar for 3.5" screen
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(HORIZONTAL);
        bar.setBackgroundColor(0xFF0F172A);
        bar.setPadding(3, 3, 3, 3);

        lblFps = new TextView(context);
        lblFps.setText("0fps");
        lblFps.setTextColor(0xFF34D399);
        lblFps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lblFps.setPadding(4, 0, 4, 0);
        bar.addView(lblFps, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        Button btnRight = makeBarBtn(context, "右键", 0xFF7C3AED);
        btnRight.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendMouseBtn("right", "click");
            }
        });
        bar.addView(btnRight, weightLp());

        Button btnUp = makeBarBtn(context, "滚▲", 0xFF1E293B);
        btnUp.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendScroll(240, true);
            }
        });
        bar.addView(btnUp, weightLp());

        Button btnDn = makeBarBtn(context, "滚▼", 0xFF1E293B);
        btnDn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendScroll(-240, true);
            }
        });
        bar.addView(btnDn, weightLp());

        btnPointerMode = makeBarBtn(context, "直点", 0xFF0369A1);
        btnPointerMode.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                directTouchMode = !directTouchMode;
                screenCanvas.setDirectTouchMode(directTouchMode);
                btnPointerMode.setText(directTouchMode ? "直点" : "触控");
            }
        });
        bar.addView(btnPointerMode, weightLp());

        btnQuality = makeBarBtn(context, "240P", 0xFF334155);
        btnQuality.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                currentMode = "240p".equals(currentMode) ? "360p" : "240p";
                btnQuality.setText(currentMode.toUpperCase());
                if (hub.streamActive) {
                    hub.sendStreamCmd(true, currentMode);
                }
            }
        });
        bar.addView(btnQuality, weightLp());

        Button btnRot = makeBarBtn(context, "横竖", 0xFF475569);
        btnRot.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (orientationCallback != null) orientationCallback.onToggleOrientation();
            }
        });
        bar.addView(btnRot, weightLp());

        addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void startStreaming() {
        hub.setFrameListener(this);
        hub.sendStreamCmd(true, currentMode);
    }

    public void stopStreaming() {
        hub.sendStreamCmd(false, currentMode);
        hub.setFrameListener(null);
        screenCanvas.clearFrame();
    }

    @Override
    public void onNewFrame(final Bitmap bmp, final int curX, final int curY, final int curShape, final int fps) {
        post(new Runnable() {
            @Override
            public void run() {
                lblFps.setText(fps + "fps");
                screenCanvas.updateFrame(bmp, curX, curY, curShape);
            }
        });
    }

    private LayoutParams weightLp() {
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = 2;
        lp.rightMargin = 2;
        return lp;
    }

    private Button makeBarBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setPadding(2, 6, 2, 6);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private static final class ScreenCanvas extends View {
        private final PcRemoteHub hub;
        private final Paint bmpPaint = new Paint();
        private final Paint cursorFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cursorStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint infoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect srcRect = new Rect();
        private final RectF dstRect = new RectF();
        private final Path arrowPath = new Path();
        private final Handler handler = new Handler(Looper.getMainLooper());

        private Bitmap currentBmp = null;
        private int curX = 5000;
        private int curY = 5000;
        private int curShape = 0;
        private boolean directTouchMode = true;

        private float downX = 0f;
        private float downY = 0f;
        private float lastX = 0f;
        private float lastY = 0f;
        private long downTime = 0L;
        private boolean moved = false;
        private boolean draggingLeft = false;

        private final Runnable longPressDrag = new Runnable() {
            @Override
            public void run() {
                if (!moved && !draggingLeft) {
                    draggingLeft = true;
                    if (directTouchMode) {
                        sendAbsForPoint(downX, downY);
                    }
                    hub.sendMouseBtn("left", "down");
                    invalidate();
                }
            }
        };

        ScreenCanvas(Context ctx, PcRemoteHub hub) {
            super(ctx);
            this.hub = hub;
            bmpPaint.setFilterBitmap(true);
            cursorFill.setStyle(Paint.Style.FILL);
            cursorFill.setColor(0xFFFFFFFF);
            cursorStroke.setStyle(Paint.Style.STROKE);
            cursorStroke.setColor(0xFF000000);
            cursorStroke.setStrokeWidth(1.5f);
            infoPaint.setColor(0xFF94A3B8);
            infoPaint.setTextAlign(Paint.Align.CENTER);
            infoPaint.setTextSize(13f);
        }

        void setDirectTouchMode(boolean direct) {
            this.directTouchMode = direct;
        }

        void updateFrame(Bitmap bmp, int cx, int cy, int shape) {
            Bitmap old = currentBmp;
            currentBmp = bmp;
            curX = cx;
            curY = cy;
            curShape = shape;
            if (old != null && old != bmp && !old.isRecycled()) {
                old.recycle();
            }
            invalidate();
        }

        void clearFrame() {
            Bitmap old = currentBmp;
            currentBmp = null;
            if (old != null && !old.isRecycled()) {
                old.recycle();
            }
            invalidate();
        }

        private void computeDstRect(int bw, int bh) {
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) {
                dstRect.set(0, 0, vw, vh);
                return;
            }
            float scale = Math.min((float) vw / bw, (float) vh / bh);
            float dw = bw * scale;
            float dh = bh * scale;
            float left = (vw - dw) * 0.5f;
            float top = (vh - dh) * 0.5f;
            dstRect.set(left, top, left + dw, top + dh);
        }

        private void sendAbsForPoint(float x, float y) {
            if (dstRect.width() <= 1f || dstRect.height() <= 1f) return;
            float nx = (x - dstRect.left) / dstRect.width();
            float ny = (y - dstRect.top) / dstRect.height();
            hub.queueMouseMoveAbs(nx, ny);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF000000);
            if (currentBmp == null || currentBmp.isRecycled()) {
                String msg = hub.isConnected()
                        ? "正在接收电脑画面 (端口 8100)..."
                        : "等待电脑 PocketHubInput v1.9.0 自动直连...";
                canvas.drawText(msg, getWidth() * 0.5f, getHeight() * 0.5f, infoPaint);
                return;
            }
            int bw = currentBmp.getWidth();
            int bh = currentBmp.getHeight();
            srcRect.set(0, 0, bw, bh);
            computeDstRect(bw, bh);
            canvas.drawBitmap(currentBmp, srcRect, dstRect, bmpPaint);

            // Draw live Windows cursor
            float px = dstRect.left + (curX / 10000f) * dstRect.width();
            float py = dstRect.top + (curY / 10000f) * dstRect.height();
            if (curShape == 1) {
                // I-Beam text cursor
                cursorStroke.setColor(0xFFFFFFFF);
                canvas.drawLine(px, py - 7f, px, py + 7f, cursorStroke);
                canvas.drawLine(px - 3f, py - 7f, px + 3f, py - 7f, cursorStroke);
                canvas.drawLine(px - 3f, py + 7f, px + 3f, py + 7f, cursorStroke);
                cursorStroke.setColor(0xFF000000);
            } else {
                arrowPath.reset();
                arrowPath.moveTo(px, py);
                arrowPath.lineTo(px, py + 13f);
                arrowPath.lineTo(px + 3.5f, py + 9.5f);
                arrowPath.lineTo(px + 9.5f, py + 9.5f);
                arrowPath.close();
                cursorFill.setColor(draggingLeft ? 0xFF38BDF8 : 0xFFFFFFFF);
                canvas.drawPath(arrowPath, cursorFill);
                canvas.drawPath(arrowPath, cursorStroke);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getAction() & MotionEvent.ACTION_MASK;
            float x = event.getX();
            float y = event.getY();

            if (action == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                lastX = x;
                lastY = y;
                downTime = SystemClock.uptimeMillis();
                moved = false;
                draggingLeft = false;
                handler.removeCallbacks(longPressDrag);
                handler.postDelayed(longPressDrag, 350L);
                if (directTouchMode) {
                    sendAbsForPoint(x, y);
                }
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = x - lastX;
                float dy = y - lastY;
                lastX = x;
                lastY = y;
                if (!moved && (Math.abs(x - downX) > 7f || Math.abs(y - downY) > 7f)) {
                    moved = true;
                    handler.removeCallbacks(longPressDrag);
                }
                if (directTouchMode) {
                    sendAbsForPoint(x, y);
                } else {
                    int mx = Math.round(dx * 1.8f);
                    int my = Math.round(dy * 1.8f);
                    if (mx != 0 || my != 0) hub.queueMouseMoveRel(mx, my);
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longPressDrag);
                if (draggingLeft) {
                    draggingLeft = false;
                    hub.sendMouseBtn("left", "up");
                    invalidate();
                } else if (action == MotionEvent.ACTION_UP && !moved && (SystemClock.uptimeMillis() - downTime) < 340L) {
                    if (directTouchMode) {
                        sendAbsForPoint(x, y);
                    }
                    hub.sendMouseBtn("left", "click");
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
