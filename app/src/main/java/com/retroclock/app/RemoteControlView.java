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
import android.os.Vibrator;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Exact 极速远控 layout replica for Android 2.3.5 (v2.5.0):
 * - Left 3-Button Column supports BOTH tap AND slide-to-select (release to confirm) + long-press to customize!
 * - Independent adjustable vibration intensity for:
 *   1) 按键/松手确认震感 (关闭 / 轻柔 / 中等[默认] / 强烈 / 超强)
 *   2) 左侧滑动切换震感 (关闭 / 极轻 / 轻柔[默认] / 中等 / 强烈)
 * - No native IME box; built-in visual Check Update button ("查更新")
 */
public final class RemoteControlView extends LinearLayout {
    private static final String PREFS_NAME = "retro_remote_prefs";
    private static final String APP_VER_NAME = "v2.7.0";

    private static final String[] VIBE_NAMES = { "关闭", "轻柔", "中等", "强烈", "超强" };
    private static final long[] VIBE_MS = { 0L, 18L, 36L, 65L, 100L };

    private static final String[] SLIDE_VIBE_NAMES = { "关闭", "极轻", "轻柔", "中等", "强烈" };
    private static final long[] SLIDE_VIBE_MS = { 0L, 10L, 18L, 32L, 55L };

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
    private final TextView lblStatusLine;
    private final TextView lblGestureLine;
    private final LeftSlideSelectorView leftSelector;
    private final Button btnPadMode;
    private final Button btnCheckOta;
    private final ControlPadCanvas controlPad;

    private boolean scrollPadMode = true;
    private final String[] leftCodes = new String[3];
    private String singleTapCode;
    private String doubleTapCode;
    private String longPressCode;
    private int vibeLevel;      // default 2 = 中等 (36ms)
    private int slideVibeLevel; // default 2 = 轻柔 (18ms)

    // Battery runtime estimation state (passive HUD drawn on right pad)
    private int batStartPct = -1;
    private long batStartMs = 0L;

    public RemoteControlView(final Context context, final PcRemoteHub hub) {
        super(context);
        this.ctx = context;
        this.hub = hub;
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        leftCodes[0] = prefs.getString("left_btn_0", "BACKSPACE");
        leftCodes[1] = prefs.getString("left_btn_1", "COPY");
        leftCodes[2] = prefs.getString("left_btn_2", "SELECT_ALL");
        singleTapCode = prefs.getString("gesture_single", "SMART_COPY_ENTER");
        doubleTapCode = prefs.getString("gesture_double", "PASTE");
        longPressCode = prefs.getString("gesture_long", "SCREENSHOT_WINDOW");
        vibeLevel = prefs.getInt("vibe_level", 2);
        if (vibeLevel < 0 || vibeLevel >= VIBE_MS.length) vibeLevel = 2;
        slideVibeLevel = prefs.getInt("slide_vibe_level", 2);
        if (slideVibeLevel < 0 || slideVibeLevel >= SLIDE_VIBE_MS.length) slideVibeLevel = 2;

        setOrientation(VERTICAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(5, 3, 5, 5);

        // Row 1: Status + Pad Mode + Settings(手势/震感) + Check Update
        LinearLayout infoRow = new LinearLayout(context);
        infoRow.setOrientation(HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);

        lblStatusLine = new TextView(context);
        lblStatusLine.setTextColor(0xFFFBBF24);
        lblStatusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        lblStatusLine.setSingleLine(true);
        lblStatusLine.setText("○ 等待电脑直连");
        infoRow.addView(lblStatusLine, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        btnPadMode = makeTinyBtn(context, "滚轮", 0xFF0369A1);
        btnPadMode.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                vibrateAction(false);
                scrollPadMode = !scrollPadMode;
                btnPadMode.setText(scrollPadMode ? "滚轮" : "光标");
                controlPad.setScrollMode(scrollPadMode);
            }
        });
        infoRow.addView(btnPadMode, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        Button btnCfg = makeTinyBtn(context, "设置", 0xFF334155);
        btnCfg.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showGestureConfigMenu();
            }
        });
        LayoutParams cfgLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        cfgLp.leftMargin = 3;
        infoRow.addView(btnCfg, cfgLp);

        btnCheckOta = makeTinyBtn(context, "查更新", 0xFF065F46);
        btnCheckOta.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                vibrateAction(false);
                if (!hub.isConnected()) {
                    Toast.makeText(ctx, "请先连上电脑端 PocketHubInput v1.9.3+", Toast.LENGTH_SHORT).show();
                    return;
                }
                btnCheckOta.setText("检查中");
                hub.requestOtaCheck(true);
            }
        });
        LayoutParams otaLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        otaLp.leftMargin = 3;
        infoRow.addView(btnCheckOta, otaLp);

        addView(infoRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Row 2: Live gesture & vibration summary
        lblGestureLine = new TextView(context);
        lblGestureLine.setTextColor(0xFF38BDF8);
        lblGestureLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lblGestureLine.setSingleLine(true);
        lblGestureLine.setPadding(2, 2, 2, 4);
        lblGestureLine.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showGestureConfigMenu();
            }
        });
        addView(lblGestureLine, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Main Split Area (100% remaining height): Left Slide-to-Select 3-Slot Bar + Right Control Pad
        LinearLayout splitRow = new LinearLayout(context);
        splitRow.setOrientation(HORIZONTAL);
        LayoutParams splitLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);

        leftSelector = new LeftSlideSelectorView(context);
        LayoutParams leftLp = new LayoutParams(84, LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = 5;
        splitRow.addView(leftSelector, leftLp);

        controlPad = new ControlPadCanvas(context, hub);
        controlPad.setScrollMode(scrollPadMode);
        splitRow.addView(controlPad, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        addView(splitRow, splitLp);

        hub.setProfileListener(new PcRemoteHub.ProfileListener() {
            @Override
            public void onProfileSynced(String decodedJson) {
                if (!prefs.contains("user_customized")) {
                    applySyncedProfile(decodedJson);
                }
            }
        });

        hub.setOtaStatusListener(new PcRemoteHub.OtaStatusListener() {
            @Override
            public void onOtaStatus(boolean ok, boolean hasUpdate, String latestName, boolean pushing, String msg) {
                if (!ok) {
                    btnCheckOta.setText("查更新");
                    Toast.makeText(ctx, msg.length() > 0 ? msg : "检查更新失败", Toast.LENGTH_SHORT).show();
                } else if (hasUpdate) {
                    btnCheckOta.setText("新v" + latestName);
                    btnCheckOta.setBackgroundColor(0xFFD97706);
                    Toast.makeText(ctx, pushing ? ("发现新版 v" + latestName + "，电脑正在推送安装...") : ("发现新版 v" + latestName), Toast.LENGTH_LONG).show();
                } else {
                    btnCheckOta.setText("已最新");
                    btnCheckOta.setBackgroundColor(0xFF065F46);
                    Toast.makeText(ctx, "当前已是最新版本 " + APP_VER_NAME, Toast.LENGTH_SHORT).show();
                }
            }
        });

        refreshStatus();
    }

    private void vibrateMs(long ms) {
        if (ms <= 0L) return;
        try {
            Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null) {
                vib.vibrate(ms);
            }
        } catch (Throwable ignored) {}
    }

    private void vibrateAction(boolean isLong) {
        if (vibeLevel <= 0 || vibeLevel >= VIBE_MS.length) return;
        long ms = VIBE_MS[vibeLevel];
        if (isLong) ms += 18L;
        vibrateMs(ms);
    }

    private void vibrateSlideTick() {
        if (slideVibeLevel <= 0 || slideVibeLevel >= SLIDE_VIBE_MS.length) return;
        vibrateMs(SLIDE_VIBE_MS[slideVibeLevel]);
    }

    private void executeCommand(String code, boolean isLong) {
        vibrateAction(isLong);
        if ("CLEAR_LOCK".equals(code)) {
            hub.sendLockCmd("clear");
            Toast.makeText(ctx, "已解除窗口锁定", Toast.LENGTH_SHORT).show();
        } else if ("LOCK_PC".equals(code) || "SHOW_DESKTOP".equals(code)) {
            hub.sendSysCmd(code);
        } else {
            hub.sendSpecialKey(code);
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

    private void showVibrationPicker() {
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle("确认/按键震感 (当前: " + VIBE_NAMES[vibeLevel] + ")");
        builder.setItems(VIBE_NAMES, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < VIBE_MS.length) {
                    vibeLevel = which;
                    prefs.edit().putInt("vibe_level", vibeLevel).commit();
                    vibrateAction(false);
                    refreshStatus();
                    Toast.makeText(ctx, "确认震感已设为: " + VIBE_NAMES[vibeLevel], Toast.LENGTH_SHORT).show();
                }
            }
        });
        builder.setNegativeButton("关闭", null);
        builder.show();
    }

    private void showSlideVibrationPicker() {
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle("左侧滑动切换震感 (当前: " + SLIDE_VIBE_NAMES[slideVibeLevel] + ")");
        builder.setItems(SLIDE_VIBE_NAMES, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < SLIDE_VIBE_MS.length) {
                    slideVibeLevel = which;
                    prefs.edit().putInt("slide_vibe_level", slideVibeLevel).commit();
                    vibrateSlideTick();
                    refreshStatus();
                    Toast.makeText(ctx, "滑动震感已设为: " + SLIDE_VIBE_NAMES[slideVibeLevel], Toast.LENGTH_SHORT).show();
                }
            }
        });
        builder.setNegativeButton("关闭", null);
        builder.show();
    }

    private void showGestureConfigMenu() {
        String[] items = new String[] {
                "确认/按键震感 (当前: " + VIBE_NAMES[vibeLevel] + ")",
                "左侧滑动切换震感 (当前: " + SLIDE_VIBE_NAMES[slideVibeLevel] + ")",
                "修改【单击】 (当前: " + shortForCode(singleTapCode) + ")",
                "修改【双击】 (当前: " + shortForCode(doubleTapCode) + ")",
                "修改【长按】 (当前: " + shortForCode(longPressCode) + ")",
                "检查软件更新 (当前: " + APP_VER_NAME + ")"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle("手势与震感设置 (" + APP_VER_NAME + ")");
        builder.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    showVibrationPicker();
                } else if (which == 1) {
                    showSlideVibrationPicker();
                } else if (which == 2) {
                    showCommandPicker("设置【单击】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            singleTapCode = code;
                            prefs.edit().putString("gesture_single", code).putBoolean("user_customized", true).commit();
                            refreshStatus();
                        }
                    });
                } else if (which == 3) {
                    showCommandPicker("设置【双击】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            doubleTapCode = code;
                            prefs.edit().putString("gesture_double", code).putBoolean("user_customized", true).commit();
                            refreshStatus();
                        }
                    });
                } else if (which == 4) {
                    showCommandPicker("设置【长按】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            longPressCode = code;
                            prefs.edit().putString("gesture_long", code).putBoolean("user_customized", true).commit();
                            refreshStatus();
                        }
                    });
                } else if (which == 5) {
                    if (hub.isConnected()) {
                        btnCheckOta.setText("检查中");
                        hub.requestOtaCheck(true);
                    } else {
                        Toast.makeText(ctx, "请先连上电脑端 PocketHubInput", Toast.LENGTH_SHORT).show();
                    }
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

    public void updateBatteryStatus(int pct, boolean charging, boolean full, float tempC) {
        if (pct < 0) return;
        long now = SystemClock.uptimeMillis();
        String hudText;
        int hudColor;
        if (full || (charging && pct >= 100)) {
            batStartPct = -1;
            batStartMs = 0L;
            hudText = "电量 100% · 已充满";
            hudColor = 0xFF34D399;
        } else if (charging) {
            batStartPct = -1;
            batStartMs = 0L;
            int remMins = Math.max(5, Math.round((100 - pct) * 1.4f));
            hudText = "充电中 " + pct + "% · 约" + formatDuration(remMins) + "充满";
            hudColor = 0xFF34D399;
        } else {
            if (batStartPct < 0 || pct > batStartPct) {
                batStartPct = pct;
                batStartMs = now;
            }
            float minsPerPct = 2.7f; // baseline ~4.5h screen-on Wi-Fi remote for A278t
            int dropped = batStartPct - pct;
            long elapsedMs = now - batStartMs;
            if (dropped >= 2 && elapsedMs >= 180000L) {
                float observed = (elapsedMs / 60000f) / (float) dropped;
                if (observed < 0.6f) observed = 0.6f;
                if (observed > 12.0f) observed = 12.0f;
                minsPerPct = observed * 0.7f + minsPerPct * 0.3f;
            }
            int estMins = Math.max(1, Math.round(pct * minsPerPct));
            hudText = "电量 " + pct + "% · 预计还能用 " + formatDuration(estMins);
            hudColor = pct <= 15 ? 0xFFF87171 : (pct <= 30 ? 0xFFFBBF24 : 0xFF64748B);
        }
        controlPad.setBatteryHud(hudText, hudColor);
    }

    private static String formatDuration(int totalMins) {
        if (totalMins < 60) return totalMins + "分钟";
        int h = totalMins / 60;
        int m = totalMins % 60;
        if (m == 0) return h + "小时";
        return h + "小时" + m + "分";
    }

    public void refreshStatus() {
        if (hub.isConnected()) {
            lblStatusLine.setText("● 已连 " + hub.getConnectedPcIp() + " · " + APP_VER_NAME);
            lblStatusLine.setTextColor(0xFF34D399);
        } else {
            lblStatusLine.setText("○ 等待电脑 (" + PcRemoteHub.getLocalIpAddress() + ") " + APP_VER_NAME);
            lblStatusLine.setTextColor(0xFFFBBF24);
        }
        String singleLabel = "SMART_COPY_ENTER".equals(singleTapCode)
                ? (hub.pcHasSelection ? "复制" : "回车")
                : shortForCode(singleTapCode);
        lblGestureLine.setText("单:" + singleLabel + " · 双:" + shortForCode(doubleTapCode) + " · 长:" + shortForCode(longPressCode) + " · 震:" + VIBE_NAMES[vibeLevel] + "/" + SLIDE_VIBE_NAMES[slideVibeLevel]);
        lblGestureLine.setTextColor(hub.pcHasSelection ? 0xFFFBBF24 : 0xFF38BDF8);
        controlPad.setSelectionHint(hub.pcHasSelection);
        leftSelector.invalidate();
    }

    private Button makeTinyBtn(Context ctx, String label, int bgColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(0xFFF8FAFC);
        b.setBackgroundColor(bgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        b.setPadding(6, 4, 6, 4);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    /**
     * Left 3-Slot Slide-to-Select Bar:
     * - Tap any slot OR press & slide vertically across [删除 / 复制 / 全选], release to confirm!
     * - Vibrates once on every slot switch (adjustable slideVibeLevel) AND once on release confirm (adjustable vibeLevel).
     * - Slide finger outside right edge (> width + 36px) to cancel without executing.
     * - Hold stationary on any slot for 550ms to open the 25-command customizer dialog.
     */
    private final class LeftSlideSelectorView extends View {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final Handler handler = new Handler(Looper.getMainLooper());

        private int activeIdx = -1;
        private int downIdx = -1;
        private float downX = 0f;
        private float downY = 0f;
        private boolean moved = false;
        private boolean longTriggered = false;
        private boolean canceledBySlideOut = false;

        private final Runnable longCustomize = new Runnable() {
            @Override
            public void run() {
                if (!moved && downIdx >= 0 && downIdx < 3) {
                    longTriggered = true;
                    final int targetIdx = downIdx;
                    activeIdx = -1;
                    invalidate();
                    vibrateAction(true);
                    showCommandPicker("选择左侧第 " + (targetIdx + 1) + " 键功能", new CommandSelected() {
                        @Override
                        public void onSelected(String newCode) {
                            leftCodes[targetIdx] = newCode;
                            prefs.edit()
                                    .putString("left_btn_" + targetIdx, newCode)
                                    .putBoolean("user_customized", true)
                                    .commit();
                            invalidate();
                            Toast.makeText(ctx, "已设为: " + shortForCode(newCode), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        };

        LeftSlideSelectorView(Context context) {
            super(context);
            fillPaint.setStyle(Paint.Style.FILL);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2.5f);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(15f);
            textPaint.setFakeBoldText(true);
            hintPaint.setTextAlign(Paint.Align.CENTER);
            hintPaint.setTextSize(9.5f);
        }

        private int slotAtY(float y) {
            int h = getHeight();
            if (h <= 0) return 0;
            int idx = (int) (y * 3f / h);
            if (idx < 0) idx = 0;
            if (idx > 2) idx = 2;
            return idx;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float gap = 5f;
            float slotH = (h - gap * 2f) / 3f;
            float cx = w * 0.5f;

            for (int i = 0; i < 3; i++) {
                float top = i * (slotH + gap);
                float bot = top + slotH;
                cardRect.set(1.5f, top + 1.5f, w - 1.5f, bot - 1.5f);

                boolean selected = (i == activeIdx);
                int baseColor = colorForCode(leftCodes[i]);
                fillPaint.setColor(selected ? brightenColor(baseColor) : baseColor);
                canvas.drawRoundRect(cardRect, 8f, 8f, fillPaint);

                if (selected) {
                    borderPaint.setColor(0xFFFDE047);
                    canvas.drawRoundRect(cardRect, 8f, 8f, borderPaint);
                } else {
                    borderPaint.setColor(0x44FFFFFF);
                    canvas.drawRoundRect(cardRect, 8f, 8f, borderPaint);
                }

                float midY = (top + bot) * 0.5f;
                textPaint.setColor(0xFFFFFFFF);
                String label = shortForCode(leftCodes[i]);
                canvas.drawText(selected ? ("▶" + label) : label, cx, midY + 4f, textPaint);

                if (selected) {
                    hintPaint.setColor(0xFFFEF08A);
                    canvas.drawText("松手确认", cx, bot - 8f, hintPaint);
                } else if (canceledBySlideOut && i == 1) {
                    hintPaint.setColor(0xFFFCA5A5);
                    canvas.drawText("松手取消", cx, bot - 8f, hintPaint);
                } else {
                    hintPaint.setColor(0x99E2E8F0);
                    canvas.drawText("滑选/长按", cx, bot - 8f, hintPaint);
                }
            }
        }

        private int brightenColor(int c) {
            int r = Math.min(255, ((c >> 16) & 0xFF) + 42);
            int g = Math.min(255, ((c >> 8) & 0xFF) + 42);
            int b = Math.min(255, (c & 0xFF) + 42);
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getAction() & MotionEvent.ACTION_MASK;
            float x = event.getX();
            float y = event.getY();

            if (action == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                moved = false;
                longTriggered = false;
                canceledBySlideOut = false;
                downIdx = slotAtY(y);
                activeIdx = downIdx;
                invalidate();
                handler.removeCallbacks(longCustomize);
                handler.postDelayed(longCustomize, 550L);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (longTriggered) return true;
                if (!moved && (Math.abs(x - downX) > 14f || Math.abs(y - downY) > 14f)) {
                    moved = true;
                    handler.removeCallbacks(longCustomize);
                }
                if (x > getWidth() + 36f || x < -36f) {
                    if (!canceledBySlideOut) {
                        canceledBySlideOut = true;
                        activeIdx = -1;
                        vibrateSlideTick();
                        invalidate();
                    }
                } else {
                    canceledBySlideOut = false;
                    int newIdx = slotAtY(y);
                    if (newIdx != activeIdx) {
                        activeIdx = newIdx;
                        moved = true;
                        handler.removeCallbacks(longCustomize);
                        vibrateSlideTick();
                        invalidate();
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(longCustomize);
                int chosen = activeIdx;
                boolean wasLong = longTriggered;
                boolean wasCanceled = canceledBySlideOut || (action == MotionEvent.ACTION_CANCEL);
                activeIdx = -1;
                downIdx = -1;
                canceledBySlideOut = false;
                invalidate();

                if (!wasLong && !wasCanceled && chosen >= 0 && chosen < 3) {
                    executeCommand(leftCodes[chosen], false);
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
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
        private String batteryHudText = "电量读取中...";
        private int batteryHudColor = 0xFF64748B;
        private final Paint batPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
                executeCommand(singleTapCode, false);
            }
        };

        private final Runnable longPressAction = new Runnable() {
            @Override
            public void run() {
                if (!moved) {
                    longTriggered = true;
                    lastTapTime = 0L;
                    handler.removeCallbacks(pendingSingleTap);
                    executeCommand(longPressCode, true);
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
            batPaint.setTextAlign(Paint.Align.CENTER);
            batPaint.setTextSize(10.5f);
        }

        void setBatteryHud(String text, int color) {
            this.batteryHudText = text;
            this.batteryHudColor = color;
            invalidate();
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
            float cy = getHeight() * 0.42f;
            titlePaint.setColor(hasSelection ? 0xFFFBBF24 : 0xFF38BDF8);
            canvas.drawText(scrollMode ? "右侧滑屏控制区 (滚轮)" : "右侧滑屏控制区 (光标)", cx, cy, titlePaint);

            subPaint.setColor(0xFF94A3B8);
            String sLbl = "SMART_COPY_ENTER".equals(singleTapCode) ? (hasSelection ? "复制" : "回车") : shortForCode(singleTapCode);
            canvas.drawText("单:" + sLbl + " · 双:" + shortForCode(doubleTapCode) + " · 长:" + shortForCode(longPressCode), cx, cy + 22f, subPaint);
            canvas.drawText("左侧可上下滑选·松手确认", cx, cy + 42f, subPaint);
            canvas.drawText("点顶部【设置】调滑动/确认震感", cx, cy + 60f, subPaint);

            // Non-clickable passive battery runtime watermark pinned at bottom of right control card
            batPaint.setColor(batteryHudColor);
            canvas.drawText(batteryHudText, cx, getHeight() - 12f, batPaint);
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
                        executeCommand(doubleTapCode, false);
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
