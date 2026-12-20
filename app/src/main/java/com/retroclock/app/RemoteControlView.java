package com.retroclock.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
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

/**
 * Exact 极速远控 layout replica for Android 2.3.5 (v2.3.0):
 * - Right Control Pad: Single = SMART_COPY_ENTER (无选回车 / 有选复制), Double = PASTE, Long = SCREENSHOT_WINDOW (截窗)
 *   Tap gesture bar to customize Single / Double / Long press!
 * - Left 3 Big Buttons: Default [1: 退格删除, 2: 复制, 3: 全选]
 *   Long-press ANY button to open command selector dialog & save permanently!
 */
public final class RemoteControlView extends LinearLayout {
    private static final String PREFS_NAME = "retro_remote_prefs";

    private static final String[] CMD_CODES = {
            "BACKSPACE", "DELETE", "SMART_COPY_ENTER", "COPY", "PASTE",
            "SELECT_ALL", "ENTER", "SCREENSHOT_WINDOW", "SCREENSHOT_FULL", "SNIP_TOOL",
            "UNDO", "REDO", "ESC", "ALT_TAB", "CLOSE_TAB",
            "REFRESH", "SHOW_DESKTOP", "LOCK_PC", "CLEAR_LOCK",
            "MEDIA_PLAY_PAUSE", "MEDIA_NEXT", "VOL_UP", "VOL_DOWN", "VOL_MUTE", "BOSS_KEY"
    };

    private static final String[] CMD_LABELS = {
            "退格/删除 (Backspace)", "向后删除 (Delete)", "智能复/回车 (有选复制/无选回车)",
            "复制 (Ctrl+C)", "粘贴 (Ctrl+V)", "全选 (Ctrl+A)", "回车 (Enter)",
            "截窗 (截取当前窗口)", "全屏截图", "框选截图 (Win+Shift+S)",
            "撤销 (Ctrl+Z)", "重做 (Ctrl+Y)", "取消 (Esc)", "切换窗口 (Alt+Tab)",
            "关闭标签页 (Ctrl+W)", "刷新 (F5)", "显示桌面 (Win+D)", "电脑锁屏", "解除窗口锁定",
            "播放/暂停", "下一首", "音量 +", "音量 -", "一键静音", "老板键 (静音+桌面)"
    };

    private static final String[] CMD_SHORTS = {
            "删除", "Del", "复/回", "复制", "粘贴",
            "全选", "回车", "截窗", "全屏截", "框选截",
            "撤回", "重做", "ESC", "切窗", "关页",
            "刷新", "桌面", "锁屏", "解除",
            "播/停", "下首", "音+", "音-", "静音", "老板"
    };

    private final PcRemoteHub hub;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final EditText imeInput;
    private final TextView lblStatusLine;
    private final TextView lblGestureLine;
    private final LinearLayout leftBtnColumn;
    private final Button btnPadMode;
    private final ControlPadCanvas controlPad;

    private String lastSyncedText = "";
    private boolean suppressWatcher = false;
    private boolean scrollPadMode = true;

    private final String[] leftCodes = new String[3];
    private String singleTapCode;
    private String doubleTapCode;
    private String longPressCode;

    public RemoteControlView(final Context context, final PcRemoteHub hub) {
        super(context);
        this.ctx = context;
        this.hub = hub;
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        // Load persisted custom buttons & gestures
        leftCodes[0] = prefs.getString("left_btn_0", "BACKSPACE");
        leftCodes[1] = prefs.getString("left_btn_1", "COPY");
        leftCodes[2] = prefs.getString("left_btn_2", "SELECT_ALL");
        singleTapCode = prefs.getString("gesture_single", "SMART_COPY_ENTER");
        doubleTapCode = prefs.getString("gesture_double", "PASTE");
        longPressCode = prefs.getString("gesture_long", "SCREENSHOT_WINDOW");

        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(5, 3, 5, 5);

        // Top compact status + pad mode + sync button
        LinearLayout infoRow = new LinearLayout(context);
        infoRow.setOrientation(HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);

        lblStatusLine = new TextView(context);
        lblStatusLine.setTextColor(0xFFFBBF24);
        lblStatusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lblStatusLine.setSingleLine(true);
        lblStatusLine.setText("○ 等待电脑直连");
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

        Button btnSync = makeTinyBtn(context, "手势", 0xFF334155);
        btnSync.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showGestureConfigMenu();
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
        lblGestureLine.setPadding(2, 2, 2, 3);
        lblGestureLine.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showGestureConfigMenu();
            }
        });
        addView(lblGestureLine, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Main Split Area: Left 3 Customizable Big Buttons + Right Big Control Pad
        LinearLayout splitRow = new LinearLayout(context);
        splitRow.setOrientation(HORIZONTAL);
        LayoutParams splitLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);

        leftBtnColumn = new LinearLayout(context);
        leftBtnColumn.setOrientation(VERTICAL);
        LayoutParams leftLp = new LayoutParams(78, LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = 5;
        splitRow.addView(leftBtnColumn, leftLp);

        rebuildLeftButtons();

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
                executeCommand("ENTER");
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
                // Keep local custom edits unless user hasn't customized yet
                if (!prefs.contains("user_customized")) {
                    applySyncedProfile(decodedJson);
                }
            }
        });

        refreshStatus();
    }

    private void executeCommand(String code) {
        if ("CLEAR_LOCK".equals(code)) {
            hub.sendLockCmd("clear");
            Toast.makeText(ctx, "已解除窗口锁定", Toast.LENGTH_SHORT).show();
        } else if ("LOCK_PC".equals(code) || "SHOW_DESKTOP".equals(code)) {
            hub.sendSysCmd(code);
        } else {
            hub.sendSpecialKey(code);
        }
    }

    private void rebuildLeftButtons() {
        leftBtnColumn.removeAllViews();
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            final String code = leftCodes[i];
            Button b = new Button(ctx);
            b.setText(shortForCode(code));
            b.setTextColor(0xFFF8FAFC);
            b.setBackgroundColor(colorForCode(code));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            b.setPadding(2, 4, 2, 4);
            b.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    executeCommand(leftCodes[idx]);
                }
            });
            b.setOnLongClickListener(new OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showCommandPicker("选择左侧第 " + (idx + 1) + " 键功能", new CommandSelected() {
                        @Override
                        public void onSelected(String newCode) {
                            leftCodes[idx] = newCode;
                            prefs.edit()
                                    .putString("left_btn_" + idx, newCode)
                                    .putBoolean("user_customized", true)
                                    .commit();
                            rebuildLeftButtons();
                            Toast.makeText(ctx, "已设为: " + shortForCode(newCode), Toast.LENGTH_SHORT).show();
                        }
                    });
                    return true;
                }
            });
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            if (i > 0) lp.topMargin = 5;
            leftBtnColumn.addView(b, lp);
        }
    }

    private interface CommandSelected {
        void onSelected(String code);
    }

    private void showCommandPicker(String title, final CommandSelected cb) {
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle(title);
        builder.setItems(CMD_LABELS, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < CMD_CODES.length) {
                    cb.onSelected(CMD_CODES[which]);
                }
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }

    private void showGestureConfigMenu() {
        String[] items = new String[] {
                "修改【单击】 (当前: " + shortForCode(singleTapCode) + ")",
                "修改【双击】 (当前: " + shortForCode(doubleTapCode) + ")",
                "修改【长按】 (当前: " + shortForCode(longPressCode) + ")",
                "从电脑拉取云端配置"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle("自定义右侧控屏手势");
        builder.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    showCommandPicker("设置【单击】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            singleTapCode = code;
                            prefs.edit().putString("gesture_single", code).putBoolean("user_customized", true).commit();
                            refreshStatus();
                        }
                    });
                } else if (which == 1) {
                    showCommandPicker("设置【双击】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            doubleTapCode = code;
                            prefs.edit().putString("gesture_double", code).putBoolean("user_customized", true).commit();
                            refreshStatus();
                        }
                    });
                } else if (which == 2) {
                    showCommandPicker("设置【长按】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            longPressCode = code;
                            prefs.edit().putString("gesture_long", code).putBoolean("user_customized", true).commit();
                            refreshStatus();
                        }
                    });
                } else if (which == 3) {
                    prefs.edit().remove("user_customized").commit();
                    hub.requestProfileSync();
                    Toast.makeText(ctx, "正在拉取电脑端配置...", Toast.LENGTH_SHORT).show();
                }
            }
        });
        builder.setNegativeButton("关闭", null);
        builder.show();
    }

    private void applySyncedProfile(String decodedJson) {
        try {
            JSONObject root = new JSONObject(decodedJson);
            JSONObject prefsObj = root.optJSONObject("pc_input_prefs");
            if (prefsObj == null) prefsObj = root;
            String st = prefsObj.optString("pad_single_tap", "");
            String dt = prefsObj.optString("pad_double_tap", "");
            if (st.length() > 0) singleTapCode = st;
            if (dt.length() > 0) doubleTapCode = dt;
            refreshStatus();
        } catch (Throwable ignored) {}
    }

    private String shortForCode(String code) {
        for (int i = 0; i < CMD_CODES.length; i++) {
            if (CMD_CODES[i].equals(code)) return CMD_SHORTS[i];
        }
        return code;
    }

    private int colorForCode(String code) {
        if ("BACKSPACE".equals(code) || "DELETE".equals(code) || "CLOSE_TAB".equals(code)) return 0xFFB91C1C;
        if ("COPY".equals(code) || "SMART_COPY_ENTER".equals(code)) return 0xFF0E7490;
        if ("SCREENSHOT_WINDOW".equals(code) || "SCREENSHOT_FULL".equals(code) || "SNIP_TOOL".equals(code)) return 0xFFB45309;
        if ("SELECT_ALL".equals(code) || "UNDO".equals(code) || "REDO".equals(code)) return 0xFF6D28D9;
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
            lblStatusLine.setText("○ 等待电脑直连 (" + PcRemoteHub.getLocalIpAddress() + ")");
            lblStatusLine.setTextColor(0xFFFBBF24);
        }
        String singleLabel = "SMART_COPY_ENTER".equals(singleTapCode)
                ? (hub.pcHasSelection ? "复制" : "回车")
                : shortForCode(singleTapCode);
        lblGestureLine.setText("单:" + singleLabel + " · 双:" + shortForCode(doubleTapCode) + " · 长:" + shortForCode(longPressCode) + " (点改)");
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
                executeCommand(singleTapCode);
            }
        };

        private final Runnable longPressAction = new Runnable() {
            @Override
            public void run() {
                if (!moved) {
                    longTriggered = true;
                    lastTapTime = 0L;
                    handler.removeCallbacks(pendingSingleTap);
                    executeCommand(longPressCode);
                    Toast.makeText(ctx, "已执行长按: " + shortForCode(longPressCode), Toast.LENGTH_SHORT).show();
                }
            }
        };

        ControlPadCanvas(Context context, PcRemoteHub hub) {
            super(context);
            this.hub = hub;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2f);
            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setTextSize(14f);
            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTextSize(11f);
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
            float cy = getHeight() * 0.43f;
            titlePaint.setColor(hasSelection ? 0xFFFBBF24 : 0xFF38BDF8);
            canvas.drawText(scrollMode ? "右侧滑屏控制区 (滚轮)" : "右侧滑屏控制区 (光标)", cx, cy, titlePaint);

            subPaint.setColor(0xFF94A3B8);
            String sLbl = "SMART_COPY_ENTER".equals(singleTapCode) ? (hasSelection ? "复制" : "回车") : shortForCode(singleTapCode);
            canvas.drawText("单:" + sLbl + " · 双:" + shortForCode(doubleTapCode) + " · 长:" + shortForCode(longPressCode), cx, cy + 22f, subPaint);
            canvas.drawText("长按左侧按钮可自定义功能", cx, cy + 42f, subPaint);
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
                handler.removeCallbacks(longPressAction);
                handler.postDelayed(longPressAction, 460L);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = x - lastX;
                float dy = y - lastY;
                lastX = x;
                lastY = y;
                if (!moved && (Math.abs(x - downX) > 18f || Math.abs(y - downY) > 18f)) {
                    moved = true;
                    handler.removeCallbacks(longPressAction);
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
                            if (wheel != 0) hub.sendScroll(wheel, true);
                        }
                    } else {
                        int mx = Math.round(dx * 1.9f);
                        int my = Math.round(dy * 1.9f);
                        if (mx != 0 || my != 0) hub.queueMouseMoveRel(mx, my);
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longPressAction);
                if (padTouchSent) {
                    padTouchSent = false;
                    hub.sendPadTouch(false);
                }
                if (action == MotionEvent.ACTION_UP && !moved && !longTriggered) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastTapTime < 340L) {
                        lastTapTime = 0L;
                        handler.removeCallbacks(pendingSingleTap);
                        executeCommand(doubleTapCode);
                    } else {
                        lastTapTime = now;
                        handler.removeCallbacks(pendingSingleTap);
                        handler.postDelayed(pendingSingleTap, 320L);
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
