package com.retroclock.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Pure Android 2.3.5 (API 10) Touchpad + Real-time IME Input + Macro Deck:
 * Connects directly to PocketHubInput v1.9.0 alongside modern phones.
 */
public final class RemoteControlView extends LinearLayout {
    private final PcRemoteHub hub;
    private final EditText imeInput;
    private final Button btnSmartCopyEnter;
    private final TextView lblLockHint;
    private final TouchpadCanvas touchpad;

    private String lastSyncedText = "";
    private boolean suppressWatcher = false;

    public RemoteControlView(Context context, final PcRemoteHub hub) {
        super(context);
        this.hub = hub;
        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(6, 4, 6, 6);

        // Row 1: Real-time IME input bar + Clear + Send Enter
        LinearLayout imeRow = new LinearLayout(context);
        imeRow.setOrientation(HORIZONTAL);
        imeRow.setGravity(Gravity.CENTER_VERTICAL);

        imeInput = new EditText(context);
        imeInput.setHint("点此打字/语音实时同步到电脑...");
        imeInput.setTextColor(0xFFF8FAFC);
        imeInput.setHintTextColor(0xFF64748B);
        imeInput.setBackgroundColor(0xFF1E293B);
        imeInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        imeInput.setSingleLine(true);
        imeInput.setPadding(8, 6, 8, 6);
        imeRow.addView(imeInput, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        Button btnClear = makeMiniBtn(context, "清空", 0xFF334155);
        btnClear.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                suppressWatcher = true;
                imeInput.setText("");
                lastSyncedText = "";
                suppressWatcher = false;
            }
        });
        LayoutParams clearLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        clearLp.leftMargin = 4;
        imeRow.addView(btnClear, clearLp);

        Button btnEnter = makeMiniBtn(context, "回车", 0xFF0284C7);
        btnEnter.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendSpecialKey("ENTER");
                suppressWatcher = true;
                imeInput.setText("");
                lastSyncedText = "";
                suppressWatcher = false;
            }
        });
        LayoutParams entLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        entLp.leftMargin = 4;
        imeRow.addView(btnEnter, entLp);

        addView(imeRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        imeInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (suppressWatcher) return;
                String now = s == null ? "" : s.toString();
                syncDiffToPc(now);
            }
        });

        // Lock status thin line
        lblLockHint = new TextView(context);
        lblLockHint.setTextColor(0xFF38BDF8);
        lblLockHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lblLockHint.setSingleLine(true);
        lblLockHint.setPadding(2, 2, 2, 2);
        lblLockHint.setText("等待电脑直连 (PocketHubInput v1.9.0)...");
        addView(lblLockHint, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Row 2: Quick Macro Buttons (with 0.1s live Smart Copy/Enter)
        LinearLayout macroRow1 = new LinearLayout(context);
        macroRow1.setOrientation(HORIZONTAL);
        btnSmartCopyEnter = makeGridBtn(context, "单:回车", 0xFF059669);
        btnSmartCopyEnter.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendSpecialKey("SMART_COPY_ENTER");
            }
        });
        macroRow1.addView(btnSmartCopyEnter, weightLp());

        macroRow1.addView(makeKeyBtn(context, "粘贴", "PASTE", 0xFF1E293B), weightLp());
        macroRow1.addView(makeKeyBtn(context, "全选", "SELECT_ALL", 0xFF1E293B), weightLp());
        macroRow1.addView(makeKeyBtn(context, "撤回", "UNDO", 0xFF1E293B), weightLp());
        macroRow1.addView(makeKeyBtn(context, "退格", "BACKSPACE", 0xFF334155), weightLp());
        addView(macroRow1, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Row 3: Window & System Shortcuts
        LinearLayout macroRow2 = new LinearLayout(context);
        macroRow2.setOrientation(HORIZONTAL);
        macroRow2.addView(makeKeyBtn(context, "切窗", "ALT_TAB", 0xFF1E293B), weightLp());
        macroRow2.addView(makeKeyBtn(context, "关页", "CLOSE_TAB", 0xFF1E293B), weightLp());
        macroRow2.addView(makeKeyBtn(context, "刷新", "REFRESH", 0xFF1E293B), weightLp());
        macroRow2.addView(makeKeyBtn(context, "ESC", "ESC", 0xFF1E293B), weightLp());
        Button btnDesktop = makeGridBtn(context, "桌面", 0xFF475569);
        btnDesktop.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendSysCmd("SHOW_DESKTOP");
            }
        });
        macroRow2.addView(btnDesktop, weightLp());
        LayoutParams r2Lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = 3;
        addView(macroRow2, r2Lp);

        // Middle: Touchpad Canvas + Right-side Scroll Strip
        LinearLayout padRow = new LinearLayout(context);
        padRow.setOrientation(HORIZONTAL);
        LayoutParams padRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        padRowLp.topMargin = 4;

        touchpad = new TouchpadCanvas(context, hub);
        padRow.addView(touchpad, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        LinearLayout scrollCol = new LinearLayout(context);
        scrollCol.setOrientation(VERTICAL);
        LayoutParams scLp = new LayoutParams(56, LayoutParams.MATCH_PARENT);
        scLp.leftMargin = 4;

        Button btnScrollUp = makeGridBtn(context, "上滑\n▲", 0xFF1E293B);
        btnScrollUp.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendScroll(240, true);
            }
        });
        scrollCol.addView(btnScrollUp, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        Button btnScrollDn = makeGridBtn(context, "下滑\n▼", 0xFF1E293B);
        btnScrollDn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendScroll(-240, true);
            }
        });
        LayoutParams sdLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        sdLp.topMargin = 4;
        scrollCol.addView(btnScrollDn, sdLp);

        padRow.addView(scrollCol, scLp);
        addView(padRow, padRowLp);

        // Bottom: Mouse Left / Double / Right buttons
        LinearLayout mouseRow = new LinearLayout(context);
        mouseRow.setOrientation(HORIZONTAL);
        LayoutParams mrLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = 4;

        Button btnLeft = makeGridBtn(context, "左键", 0xFF0F766E);
        btnLeft.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendMouseBtn("left", "click");
            }
        });
        mouseRow.addView(btnLeft, weightLp());

        Button btnDbl = makeGridBtn(context, "双击", 0xFF1E293B);
        btnDbl.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendMouseBtn("left", "double");
            }
        });
        mouseRow.addView(btnDbl, weightLp());

        Button btnRight = makeGridBtn(context, "右键", 0xFF7C3AED);
        btnRight.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendMouseBtn("right", "click");
            }
        });
        mouseRow.addView(btnRight, weightLp());

        addView(mouseRow, mrLp);
    }

    public void refreshStatus() {
        if (hub.isConnected()) {
            String lockTxt = hub.pcLockEnabled
                    ? (hub.pcLockedTitle.length() > 0 ? "锁定:" + hub.pcLockedTitle : "输入锁定:自动")
                    : "跟随当前窗口";
            lblLockHint.setText("● 已连 " + hub.getConnectedPcIp() + " · " + lockTxt);
            lblLockHint.setTextColor(0xFF34D399);
        } else {
            lblLockHint.setText("○ 等待电脑直连 (本机 " + PcRemoteHub.getLocalIpAddress() + ":8099)");
            lblLockHint.setTextColor(0xFFFBBF24);
        }
        if (hub.pcHasSelection) {
            btnSmartCopyEnter.setText("单:复制");
            btnSmartCopyEnter.setBackgroundColor(0xFFD97706);
        } else {
            btnSmartCopyEnter.setText("单:回车");
            btnSmartCopyEnter.setBackgroundColor(0xFF059669);
        }
    }

    private void syncDiffToPc(String now) {
        int common = 0;
        int minLen = Math.min(lastSyncedText.length(), now.length());
        while (common < minLen && lastSyncedText.charAt(common) == now.charAt(common)) {
            common++;
        }
        int del = lastSyncedText.length() - common;
        String ins = now.substring(common);
        lastSyncedText = now;
        if (del > 0 || ins.length() > 0) {
            hub.sendDiff(del, ins);
        }
    }

    private LayoutParams weightLp() {
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = 2;
        lp.rightMargin = 2;
        return lp;
    }

    private Button makeKeyBtn(Context ctx, String label, final String code, int bgColor) {
        Button b = makeGridBtn(ctx, label, bgColor);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.sendSpecialKey(code);
            }
        });
        return b;
    }

    private Button makeGridBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(2, 8, 2, 8);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    private Button makeMiniBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(8, 6, 8, 6);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    /**
     * Touchpad area:
     * - Drag: move PC cursor (1.8x gain) + activate window under cursor
     * - Tap: left click
     * - Long press (350ms) + drag: hold left mouse button & drag window
     */
    private static final class TouchpadCanvas extends View {
        private final PcRemoteHub hub;
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Handler handler = new Handler(Looper.getMainLooper());

        private float downX = 0f;
        private float downY = 0f;
        private float lastX = 0f;
        private float lastY = 0f;
        private long downTime = 0L;
        private boolean moved = false;
        private boolean draggingLeft = false;
        private boolean padTouchSent = false;

        private final Runnable longPressRunnable = new Runnable() {
            @Override
            public void run() {
                if (!moved && !draggingLeft) {
                    draggingLeft = true;
                    hub.sendMouseBtn("left", "down");
                    invalidate();
                }
            }
        };

        TouchpadCanvas(Context ctx, PcRemoteHub hub) {
            super(ctx);
            this.hub = hub;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2f);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(13f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(draggingLeft ? 0xFF1E3A5F : 0xFF111827);
            box.set(2f, 2f, getWidth() - 2f, getHeight() - 2f);
            borderPaint.setColor(draggingLeft ? 0xFF38BDF8 : 0xFF334155);
            canvas.drawRoundRect(box, 10f, 10f, borderPaint);

            textPaint.setColor(draggingLeft ? 0xFF38BDF8 : 0xFF64748B);
            String tip = draggingLeft ? "按住左键拖拽中..." : "触摸板 · 滑动移光标 / 点按左键 / 长按拖窗";
            canvas.drawText(tip, getWidth() * 0.5f, getHeight() * 0.5f, textPaint);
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
                padTouchSent = false;
                handler.removeCallbacks(longPressRunnable);
                handler.postDelayed(longPressRunnable, 350L);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = x - lastX;
                float dy = y - lastY;
                lastX = x;
                lastY = y;
                if (!moved && (Math.abs(x - downX) > 6f || Math.abs(y - downY) > 6f)) {
                    moved = true;
                    handler.removeCallbacks(longPressRunnable);
                    if (!padTouchSent && !draggingLeft) {
                        padTouchSent = true;
                        hub.sendPadTouch(true);
                    }
                }
                int mx = Math.round(dx * 1.9f);
                int my = Math.round(dy * 1.9f);
                if (mx != 0 || my != 0) {
                    hub.queueMouseMoveRel(mx, my);
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longPressRunnable);
                if (padTouchSent) {
                    padTouchSent = false;
                    hub.sendPadTouch(false);
                }
                if (draggingLeft) {
                    draggingLeft = false;
                    hub.sendMouseBtn("left", "up");
                    invalidate();
                } else if (action == MotionEvent.ACTION_UP && !moved && (SystemClock.uptimeMillis() - downTime) < 320L) {
                    hub.sendMouseBtn("left", "click");
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
