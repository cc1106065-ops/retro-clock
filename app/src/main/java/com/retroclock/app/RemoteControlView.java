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
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Exact 极速远控 layout replica for Android 2.3.5 (320x480):
 * - Top status + live 0.1s gesture hints: 单:复制/回车 · 双:粘贴 · 长:解除
 * - Main split:
 *     Left column: 3 big buttons (default: 复制 / 截屏 / 全选; auto-synced from PC profile_data!)
 *     Right big area: Control Pad (scroll wheel / cursor toggle, tap = SMART_COPY_ENTER, double-tap = PASTE, long-press = clear lock, slide = scroll/move + window focus!)
 * - Bottom slim IME input bar + Enter
 */
public final class RemoteControlView extends LinearLayout {
    private final PcRemoteHub hub;
    private final Context ctx;
    private final EditText imeInput;
    private final TextView lblStatusLine;
    private final TextView lblGestureLine;
    private final LinearLayout leftBtnColumn;
    private final Button btnPadMode;
    private final ControlPadCanvas controlPad;

    private String lastSyncedText = "";
    private boolean suppressWatcher = false;
    private boolean scrollPadMode = true; // true = vertical scroll + focus (like 极速远控), false = mouse cursor pad

    private String singleTapCode = "SMART_COPY_ENTER";
    private String doubleTapCode = "PASTE";

    public RemoteControlView(final Context context, final PcRemoteHub hub) {
        super(context);
        this.ctx = context;
        this.hub = hub;
        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(5, 3, 5, 5);

        // Top compact status + gesture bar (same as 极速远控)
        LinearLayout infoRow = new LinearLayout(context);
        infoRow.setOrientation(HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);

        lblStatusLine = new TextView(context);
        lblStatusLine.setTextColor(0xFFFBBF24);
        lblStatusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lblStatusLine.setSingleLine(true);
        lblStatusLine.setText("○ 等待电脑 v1.9.0 直连");
        infoRow.addView(lblStatusLine, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        btnPadMode = makeTinyBtn(context, "滚轮板", 0xFF0369A1);
        btnPadMode.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                scrollPadMode = !scrollPadMode;
                btnPadMode.setText(scrollPadMode ? "滚轮板" : "光标板");
                controlPad.setScrollMode(scrollPadMode);
            }
        });
        infoRow.addView(btnPadMode, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        Button btnSync = makeTinyBtn(context, "同步", 0xFF334155);
        btnSync.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                hub.requestProfileSync();
                Toast.makeText(context, "正在从电脑拉取云端配置...", Toast.LENGTH_SHORT).show();
            }
        });
        LayoutParams syncLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        syncLp.leftMargin = 3;
        infoRow.addView(btnSync, syncLp);

        addView(infoRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        lblGestureLine = new TextView(context);
        lblGestureLine.setTextColor(0xFF38BDF8);
        lblGestureLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lblGestureLine.setSingleLine(true);
        lblGestureLine.setPadding(2, 1, 2, 3);
        lblGestureLine.setText("单:回车  ·  双:粘贴  ·  长:解除");
        addView(lblGestureLine, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Main Split Area: Left 3 Big Buttons + Right Big Control Pad
        LinearLayout splitRow = new LinearLayout(context);
        splitRow.setOrientation(HORIZONTAL);
        LayoutParams splitLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);

        leftBtnColumn = new LinearLayout(context);
        leftBtnColumn.setOrientation(VERTICAL);
        LayoutParams leftLp = new LayoutParams(78, LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = 5;
        splitRow.addView(leftBtnColumn, leftLp);

        // Default exact 3 buttons requested: 复制 / 截屏 / 全选
        rebuildLeftButtons(defaultLeftButtons());

        controlPad = new ControlPadCanvas(context, hub);
        controlPad.setScrollMode(scrollPadMode);
        splitRow.addView(controlPad, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        addView(splitRow, splitLp);

        // Bottom slim real-time IME input bar
        LinearLayout imeRow = new LinearLayout(context);
        imeRow.setOrientation(HORIZONTAL);
        imeRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams imeRowLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        imeRowLp.topMargin = 5;

        imeInput = new EditText(context);
        imeInput.setHint("点此打字实时上屏...");
        imeInput.setTextColor(0xFFF8FAFC);
        imeInput.setHintTextColor(0xFF64748B);
        imeInput.setBackgroundColor(0xFF1E293B);
        imeInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        imeInput.setSingleLine(true);
        imeInput.setPadding(8, 5, 8, 5);
        imeRow.addView(imeInput, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        Button btnEnter = makeTinyBtn(context, "回车", 0xFF059669);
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

        addView(imeRow, imeRowLp);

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

        hub.setProfileListener(new PcRemoteHub.ProfileListener() {
            @Override
            public void onProfileSynced(String decodedJson) {
                applySyncedProfile(decodedJson);
            }
        });
    }

    private static final class LeftBtnSpec {
        final String label;
        final String code;
        final int bgColor;
        LeftBtnSpec(String label, String code, int bgColor) {
            this.label = label;
            this.code = code;
            this.bgColor = bgColor;
        }
    }

    private List<LeftBtnSpec> defaultLeftButtons() {
        List<LeftBtnSpec> list = new ArrayList<LeftBtnSpec>();
        list.add(new LeftBtnSpec("复制", "COPY", 0xFF0E7490));
        list.add(new LeftBtnSpec("截屏", "SCREENSHOT_WINDOW", 0xFFB45309));
        list.add(new LeftBtnSpec("全选", "SELECT_ALL", 0xFF6D28D9));
        return list;
    }

    private void rebuildLeftButtons(List<LeftBtnSpec> specs) {
        leftBtnColumn.removeAllViews();
        for (int i = 0; i < specs.size(); i++) {
            final LeftBtnSpec sp = specs.get(i);
            Button b = new Button(ctx);
            b.setText(sp.label);
            b.setTextColor(0xFFF8FAFC);
            b.setBackgroundColor(sp.bgColor);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            b.setPadding(2, 4, 2, 4);
            b.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    hub.sendSpecialKey(sp.code);
                }
            });
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            if (i > 0) lp.topMargin = 5;
            leftBtnColumn.addView(b, lp);
        }
    }

    private void applySyncedProfile(String decodedJson) {
        try {
            JSONObject root = new JSONObject(decodedJson);
            JSONObject prefs = root.optJSONObject("pc_input_prefs");
            if (prefs == null) prefs = root;
            String st = prefs.optString("pad_single_tap", "");
            String dt = prefs.optString("pad_double_tap", "");
            if (st.length() > 0) singleTapCode = st;
            if (dt.length() > 0) doubleTapCode = dt;

            String rawBtns = prefs.optString("pad_buttons_v2", "");
            if (rawBtns.length() > 0) {
                String[] lines = rawBtns.split("\n");
                List<LeftBtnSpec> parsed = new ArrayList<LeftBtnSpec>();
                for (int i = 0; i < lines.length && parsed.size() < 5; i++) {
                    String[] parts = lines[i].trim().split("\\|");
                    if (parts.length >= 2 && parts[1].length() > 0) {
                        String code = parts[1];
                        parsed.add(new LeftBtnSpec(labelForCode(code), code, colorForCode(code)));
                    }
                }
                if (!parsed.isEmpty()) {
                    rebuildLeftButtons(parsed);
                }
            }
            refreshStatus();
        } catch (Throwable ignored) {}
    }

    private String labelForCode(String code) {
        if ("COPY".equals(code)) return "复制";
        if ("PASTE".equals(code)) return "粘贴";
        if ("SELECT_ALL".equals(code)) return "全选";
        if ("SCREENSHOT_WINDOW".equals(code)) return "截屏";
        if ("SCREENSHOT_FULL".equals(code)) return "全屏截";
        if ("SNIP_TOOL".equals(code)) return "框选截";
        if ("ENTER".equals(code)) return "回车";
        if ("SMART_COPY_ENTER".equals(code)) return "复/回";
        if ("UNDO".equals(code)) return "撤回";
        if ("BACKSPACE".equals(code)) return "退格";
        if ("DELETE".equals(code)) return "删除";
        if ("ESC".equals(code)) return "ESC";
        if ("ZOOM_IN".equals(code)) return "放大";
        if ("ZOOM_OUT".equals(code)) return "缩小";
        if ("ALT_TAB".equals(code)) return "切窗";
        if ("CLOSE_TAB".equals(code)) return "关页";
        if ("SHOW_DESKTOP".equals(code)) return "桌面";
        return code;
    }

    private int colorForCode(String code) {
        if ("COPY".equals(code) || "SMART_COPY_ENTER".equals(code)) return 0xFF0E7490;
        if ("SCREENSHOT_WINDOW".equals(code) || "SCREENSHOT_FULL".equals(code) || "SNIP_TOOL".equals(code)) return 0xFFB45309;
        if ("SELECT_ALL".equals(code) || "UNDO".equals(code)) return 0xFF6D28D9;
        if ("PASTE".equals(code) || "ENTER".equals(code)) return 0xFF047857;
        return 0xFF1E293B;
    }

    public void refreshStatus() {
        if (hub.isConnected()) {
            String lockTxt = hub.pcLockEnabled && hub.pcLockedTitle.length() > 0
                    ? (" · " + hub.pcLockedTitle) : "";
            lblStatusLine.setText("● 已直连 " + hub.getConnectedPcIp() + lockTxt);
            lblStatusLine.setTextColor(0xFF34D399);
        } else {
            lblStatusLine.setText("○ 等待电脑 v1.9.0 直连 (" + PcRemoteHub.getLocalIpAddress() + ")");
            lblStatusLine.setTextColor(0xFFFBBF24);
        }
        String singleLabel = "SMART_COPY_ENTER".equals(singleTapCode)
                ? (hub.pcHasSelection ? "复制" : "回车")
                : labelForCode(singleTapCode);
        lblGestureLine.setText("单:" + singleLabel + "  ·  双:" + labelForCode(doubleTapCode) + "  ·  长:解除");
        lblGestureLine.setTextColor(hub.pcHasSelection ? 0xFFFBBF24 : 0xFF38BDF8);
        controlPad.setSelectionHint(hub.pcHasSelection);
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

    private Button makeTinyBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setPadding(7, 4, 7, 4);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    /**
     * Right big control pad matching 极速远控:
     * - Scroll mode (default): slide up/down scrolls window under cursor + keeps window focused
     * - Cursor mode: slide moves cursor + keeps window focused
     * - Single tap: SMART_COPY_ENTER (0.1s live Copy / Enter)
     * - Double tap: PASTE
     * - Long press (450ms): Clear input window lock (长:解除)
     */
    private final class ControlPadCanvas extends View {
        private final PcRemoteHub hub;
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Handler handler = new Handler(Looper.getMainLooper());

        private boolean scrollMode = true;
        private boolean hasSelection = false;
        private float downX = 0f;
        private float downY = 0f;
        private float lastX = 0f;
        private float lastY = 0f;
        private float scrollAccum = 0f;
        private boolean moved = false;
        private boolean longTriggered = false;
        private boolean padTouchSent = false;
        private long lastTapTime = 0L;

        private final Runnable pendingSingleTap = new Runnable() {
            @Override
            public void run() {
                hub.sendSpecialKey(singleTapCode);
            }
        };

        private final Runnable longPressClear = new Runnable() {
            @Override
            public void run() {
                if (!moved) {
                    longTriggered = true;
                    hub.sendLockCmd("clear");
                    Toast.makeText(ctx, "已解除窗口锁定", Toast.LENGTH_SHORT).show();
                }
            }
        };

        ControlPadCanvas(Context context, PcRemoteHub hub) {
            super(context);
            this.hub = hub;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2f);
            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setTextSize(15f);
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTextSize(11.5f);
        }

        void setScrollMode(boolean scroll) {
            this.scrollMode = scroll;
            invalidate();
        }

        void setSelectionHint(boolean hasSel) {
            this.hasSelection = hasSel;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF111827);
            box.set(2f, 2f, getWidth() - 2f, getHeight() - 2f);
            borderPaint.setColor(hasSelection ? 0xFFF59E0B : 0xFF334155);
            canvas.drawRoundRect(box, 10f, 10f, borderPaint);

            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.45f;
            titlePaint.setColor(hasSelection ? 0xFFFBBF24 : 0xFF38BDF8);
            titlePaint.setTextSize(14.5f);
            canvas.drawText(scrollMode ? "右侧滑屏控制区 (滚轮)" : "右侧滑屏控制区 (光标)", cx, cy, titlePaint);

            subPaint.setColor(0xFF94A3B8);
            String tip = hasSelection ? "已选中文字 · 单击=复制 / 双击=粘贴" : "单击=回车 · 双击=粘贴 · 长按=解除";
            canvas.drawText(tip, cx, cy + 24f, subPaint);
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
                scrollAccum = 0f;
                moved = false;
                longTriggered = false;
                padTouchSent = false;
                handler.removeCallbacks(longPressClear);
                handler.postDelayed(longPressClear, 450L);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = x - lastX;
                float dy = y - lastY;
                lastX = x;
                lastY = y;
                if (!moved && (Math.abs(x - downX) > 6f || Math.abs(y - downY) > 6f)) {
                    moved = true;
                    handler.removeCallbacks(longPressClear);
                    handler.removeCallbacks(pendingSingleTap);
                    if (!padTouchSent) {
                        padTouchSent = true;
                        hub.sendPadTouch(true);
                    }
                }
                if (moved) {
                    if (scrollMode) {
                        scrollAccum += dy;
                        if (Math.abs(scrollAccum) >= 12f) {
                            int wheel = Math.round(scrollAccum * 6f);
                            scrollAccum = 0f;
                            if (wheel != 0) {
                                hub.sendScroll(wheel, true);
                            }
                        }
                    } else {
                        int mx = Math.round(dx * 1.9f);
                        int my = Math.round(dy * 1.9f);
                        if (mx != 0 || my != 0) hub.queueMouseMoveRel(mx, my);
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longPressClear);
                if (padTouchSent) {
                    padTouchSent = false;
                    hub.sendPadTouch(false);
                }
                if (action == MotionEvent.ACTION_UP && !moved && !longTriggered) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastTapTime < 260L) {
                        lastTapTime = 0L;
                        handler.removeCallbacks(pendingSingleTap);
                        hub.sendSpecialKey(doubleTapCode);
                    } else {
                        lastTapTime = now;
                        handler.removeCallbacks(pendingSingleTap);
                        handler.postDelayed(pendingSingleTap, 250L);
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
