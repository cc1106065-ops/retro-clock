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
 * Pure Canvas Sunflower Remote Screen for Android 2.3.5 (API 10 / 320x480) — v2.5.0:
 * - Quality selector: 240P (流畅) / 360P (均衡推荐) / 720P (高清看字)
 * - Full 2-finger pinch-to-zoom (1.0x ~ 4.0x) + simultaneous 2-finger pan
 * - When zoomed > 1.05x: 1-finger slide smoothly pans viewport, 1-finger tap still clicks exact zoomed PC coordinate,
 *   long-press (350ms) + slide still holds left mouse button to drag windows
 * - Tap zoom indicator button ("1.0x" / "2.4x") to instantly reset to 1.0x full screen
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
    private final Button btnZoomReset;
    private final TextView lblFps;

    private boolean directTouchMode = true; // true = tap where you touch, false = touchpad relative move
    private String currentMode = "360p";

    public SunflowerCanvasView(Context context, final PcRemoteHub hub, OrientationCallback orientationCb) {
        super(context);
        this.hub = hub;
        this.orientationCallback = orientationCb;
        setOrientation(VERTICAL);
        setBackgroundColor(0xFF000000);

        screenCanvas = new ScreenCanvas(context, hub, new ZoomListener() {
            @Override
            public void onZoomChanged(float scale) {
                if (btnZoomReset != null) {
                    int tenths = Math.round(scale * 10f);
                    btnZoomReset.setText((tenths / 10) + "." + (tenths % 10) + "x");
                    btnZoomReset.setBackgroundColor(scale > 1.05f ? 0xFFD97706 : 0xFF334155);
                }
            }
        });
        addView(screenCanvas, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        // Compact bottom toolbar for 3.5" screen
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(HORIZONTAL);
        bar.setBackgroundColor(0xFF0F172A);
        bar.setPadding(2, 3, 2, 3);

        lblFps = new TextView(context);
        lblFps.setText("0f");
        lblFps.setTextColor(0xFF34D399);
        lblFps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        lblFps.setPadding(3, 0, 3, 0);
        bar.addView(lblFps, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        Button btnRight = makeBarBtn(context, "右键", 0xFF7C3AED);
        btnRight.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendMouseBtn("right", "click");
            }
        });
        bar.addView(btnRight, weightLp());

        Button btnUp = makeBarBtn(context, "▲", 0xFF1E293B);
        btnUp.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendScroll(240, true);
            }
        });
        bar.addView(btnUp, weightLp());

        Button btnDn = makeBarBtn(context, "▼", 0xFF1E293B);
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

        btnQuality = makeBarBtn(context, "360P", 0xFF0F766E);
        btnQuality.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if ("240p".equals(currentMode)) {
                    currentMode = "360p";
                } else if ("360p".equals(currentMode)) {
                    currentMode = "720p";
                } else {
                    currentMode = "240p";
                }
                btnQuality.setText(currentMode.toUpperCase());
                if (hub.streamActive) {
                    hub.sendStreamCmd(true, currentMode);
                }
            }
        });
        bar.addView(btnQuality, weightLp());

        btnZoomReset = makeBarBtn(context, "1.0x", 0xFF334155);
        btnZoomReset.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                screenCanvas.resetZoom();
            }
        });
        bar.addView(btnZoomReset, weightLp());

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
                lblFps.setText(fps + "f");
                screenCanvas.updateFrame(bmp, curX, curY, curShape);
            }
        });
    }

    private LayoutParams weightLp() {
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = 1;
        lp.rightMargin = 1;
        return lp;
    }

    private Button makeBarBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        b.setPadding(1, 6, 1, 6);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private interface ZoomListener {
        void onZoomChanged(float scale);
    }

    private static final class ScreenCanvas extends View {
        private final PcRemoteHub hub;
        private final ZoomListener zoomListener;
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

        // Pinch-to-zoom & pan state
        private float zoomScale = 1.0f;
        private float panX = 0f;
        private float panY = 0f;
        private boolean pinching = false;
        private boolean gestureHadMultiTouch = false;
        private float pinchStartDist = 1f;
        private float pinchStartScale = 1f;
        private float pinchLastMidX = 0f;
        private float pinchLastMidY = 0f;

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
                if (!moved && !draggingLeft && !pinching && !gestureHadMultiTouch) {
                    draggingLeft = true;
                    if (directTouchMode) {
                        sendAbsForPoint(downX, downY);
                    }
                    hub.sendMouseBtn("left", "down");
                    invalidate();
                }
            }
        };

        ScreenCanvas(Context ctx, PcRemoteHub hub, ZoomListener zl) {
            super(ctx);
            this.hub = hub;
            this.zoomListener = zl;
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

        void resetZoom() {
            zoomScale = 1.0f;
            panX = 0f;
            panY = 0f;
            if (zoomListener != null) zoomListener.onZoomChanged(zoomScale);
            invalidate();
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

        private void clampPan(int bw, int bh) {
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) return;
            float baseScale = Math.min((float) vw / bw, (float) vh / bh);
            float dw = bw * baseScale * zoomScale;
            float dh = bh * baseScale * zoomScale;
            float maxPanX = Math.max(0f, (dw - vw) * 0.5f);
            float maxPanY = Math.max(0f, (dh - vh) * 0.5f);
            if (panX < -maxPanX) panX = -maxPanX;
            if (panX > maxPanX) panX = maxPanX;
            if (panY < -maxPanY) panY = -maxPanY;
            if (panY > maxPanY) panY = maxPanY;
        }

        private void computeDstRect(int bw, int bh) {
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) {
                dstRect.set(0, 0, vw, vh);
                return;
            }
            clampPan(bw, bh);
            float baseScale = Math.min((float) vw / bw, (float) vh / bh);
            float dw = bw * baseScale * zoomScale;
            float dh = bh * baseScale * zoomScale;
            float left = (vw - dw) * 0.5f + panX;
            float top = (vh - dh) * 0.5f + panY;
            dstRect.set(left, top, left + dw, top + dh);
        }

        private void sendAbsForPoint(float x, float y) {
            if (dstRect.width() <= 1f || dstRect.height() <= 1f) return;
            float nx = (x - dstRect.left) / dstRect.width();
            float ny = (y - dstRect.top) / dstRect.height();
            hub.queueMouseMoveAbs(nx, ny);
        }

        private static float spacing(MotionEvent e) {
            if (e.getPointerCount() < 2) return 1f;
            float dx = e.getX(0) - e.getX(1);
            float dy = e.getY(0) - e.getY(1);
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            return d < 10f ? 10f : d;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF000000);
            if (currentBmp == null || currentBmp.isRecycled()) {
                String msg = hub.isConnected()
                        ? "正在接收电脑画面 (端口 8100)..."
                        : "等待电脑 PocketHubInput v1.9.3 自动直连...";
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

            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                lastX = downX;
                lastY = downY;
                downTime = SystemClock.uptimeMillis();
                moved = false;
                draggingLeft = false;
                pinching = false;
                gestureHadMultiTouch = false;
                handler.removeCallbacks(longPressDrag);
                handler.postDelayed(longPressDrag, 350L);
                if (directTouchMode && zoomScale <= 1.05f) {
                    sendAbsForPoint(downX, downY);
                }
                return true;
            } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
                if (event.getPointerCount() >= 2) {
                    handler.removeCallbacks(longPressDrag);
                    if (draggingLeft) {
                        draggingLeft = false;
                        hub.sendMouseBtn("left", "up");
                    }
                    pinching = true;
                    gestureHadMultiTouch = true;
                    moved = true;
                    pinchStartDist = spacing(event);
                    pinchStartScale = zoomScale;
                    pinchLastMidX = (event.getX(0) + event.getX(1)) * 0.5f;
                    pinchLastMidY = (event.getY(0) + event.getY(1)) * 0.5f;
                }
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (pinching && event.getPointerCount() >= 2) {
                    float curDist = spacing(event);
                    float midX = (event.getX(0) + event.getX(1)) * 0.5f;
                    float midY = (event.getY(0) + event.getY(1)) * 0.5f;
                    float newScale = pinchStartScale * (curDist / Math.max(10f, pinchStartDist));
                    if (newScale < 1.0f) newScale = 1.0f;
                    if (newScale > 4.0f) newScale = 4.0f;

                    float ratio = newScale / Math.max(1.0f, zoomScale);
                    float cx = getWidth() * 0.5f;
                    float cy = getHeight() * 0.5f;
                    // Zoom around 2-finger midpoint + follow 2-finger pan simultaneously
                    panX = (panX - (midX - cx)) * ratio + (midX - cx) + (midX - pinchLastMidX);
                    panY = (panY - (midY - cy)) * ratio + (midY - cy) + (midY - pinchLastMidY);
                    zoomScale = newScale;
                    if (zoomScale <= 1.01f) {
                        zoomScale = 1.0f;
                        panX = 0f;
                        panY = 0f;
                    }
                    pinchLastMidX = midX;
                    pinchLastMidY = midY;
                    if (currentBmp != null && !currentBmp.isRecycled()) {
                        clampPan(currentBmp.getWidth(), currentBmp.getHeight());
                    }
                    if (zoomListener != null) zoomListener.onZoomChanged(zoomScale);
                    invalidate();
                    return true;
                }

                if (gestureHadMultiTouch) {
                    return true;
                }

                float x = event.getX();
                float y = event.getY();
                float dx = x - lastX;
                float dy = y - lastY;
                lastX = x;
                lastY = y;
                if (!moved && (Math.abs(x - downX) > 9f || Math.abs(y - downY) > 9f)) {
                    moved = true;
                    handler.removeCallbacks(longPressDrag);
                }

                if (draggingLeft) {
                    // Long-press window drag works at any zoom level
                    if (directTouchMode) {
                        sendAbsForPoint(x, y);
                    } else {
                        int mx = Math.round(dx * 1.8f);
                        int my = Math.round(dy * 1.8f);
                        if (mx != 0 || my != 0) hub.queueMouseMoveRel(mx, my);
                    }
                } else if (zoomScale > 1.05f && moved) {
                    // When zoomed in, 1-finger slide smoothly pans the enlarged PC screen
                    panX += dx;
                    panY += dy;
                    if (currentBmp != null && !currentBmp.isRecycled()) {
                        clampPan(currentBmp.getWidth(), currentBmp.getHeight());
                    }
                    invalidate();
                } else if (directTouchMode) {
                    sendAbsForPoint(x, y);
                } else {
                    int mx = Math.round(dx * 1.8f);
                    int my = Math.round(dy * 1.8f);
                    if (mx != 0 || my != 0) hub.queueMouseMoveRel(mx, my);
                }
                return true;
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                if (event.getPointerCount() <= 2) {
                    pinching = false;
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longPressDrag);
                pinching = false;
                if (draggingLeft) {
                    draggingLeft = false;
                    hub.sendMouseBtn("left", "up");
                    invalidate();
                } else if (action == MotionEvent.ACTION_UP && !gestureHadMultiTouch && !moved
                        && (SystemClock.uptimeMillis() - downTime) < 340L) {
                    if (directTouchMode) {
                        sendAbsForPoint(event.getX(), event.getY());
                    }
                    hub.sendMouseBtn("left", "click");
                }
                gestureHadMultiTouch = false;
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
