package com.retroclock.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Ultra-Clean Full-Screen 极速远控 for Android 2.3.5 (v2.8.0):
 * - 100% height dedicated to Left 3-Slot Slide-to-Select Bar + Right Control Pad
 * - Top status/buttons moved into MainActivity's top-left traffic-light LED & right-edge floating menu dot
 * - Gesture summary row removed for maximum touch area
 * - Adjustable battery ETA watermark (5 font sizes in Settings) drawn passively at bottom of right pad
 */
public final class RemoteControlView extends LinearLayout {
    public interface OtaButtonCallback {
        void onOtaLabelChanged(String label, int bgColor);
    }

    private static final String PREFS_NAME = "retro_remote_prefs";
    private static final String APP_VER_NAME = "v3.2.25";

    private static final String[] VIBE_NAMES = { "关闭", "轻柔", "中等", "强烈", "超强" };
    private static final long[] VIBE_MS = { 0L, 18L, 36L, 65L, 100L };

    private static final String[] SLIDE_VIBE_NAMES = { "关闭", "极轻", "轻柔", "中等", "强烈" };
    private static final long[] SLIDE_VIBE_MS = { 0L, 10L, 18L, 32L, 55L };

    private static final String[] BAT_FONT_NAMES = { "小 (11)", "中 (14)", "大 (16·默认)", "超大 (20)", "特大 (24)" };
    private static final float[] BAT_FONT_SIZES = { 11f, 14f, 16f, 20f, 24f };

    private static final String[] CMD_CODES = {
            "VOICE_CTRL_WIN", "BACKSPACE", "DELETE", "SMART_COPY_ENTER", "COPY", "PASTE",
            "SELECT_ALL", "ENTER", "SCREENSHOT_WINDOW", "SCREENSHOT_FULL", "SNIP_TOOL",
            "UNDO", "REDO", "ESC", "ALT_TAB", "CLOSE_TAB",
            "REFRESH", "SHOW_DESKTOP", "LOCK_PC", "CLEAR_LOCK",
            "MEDIA_PLAY_PAUSE", "MEDIA_NEXT", "VOL_UP", "VOL_DOWN", "VOL_MUTE", "BOSS_KEY"
    };

    private static final String[] CMD_LABELS = {
            "语音开关 (F6)", "退格/删除 (Backspace)", "向后删除 (Delete)", "智能复/回车 (有选复制/无选回车)",
            "复制 (Ctrl+C)", "粘贴 (Ctrl+V)", "全选 (Ctrl+A)", "回车 (Enter)",
            "截窗 (截取当前窗口)", "全屏截图", "框选截图 (Win+Shift+S)",
            "撤销 (Ctrl+Z)", "重做 (Ctrl+Y)", "取消 (Esc)", "切换窗口 (Alt+Tab)",
            "关闭标签页 (Ctrl+W)", "刷新 (F5)", "显示桌面 (Win+D)", "电脑锁屏", "解除窗口锁定",
            "播放/暂停", "下一首", "音量 +", "音量 -", "一键静音", "老板键 (静音+桌面)"
    };

    private static final String[] CMD_SHORTS = {
            "语音", "删除", "Del", "复/回", "复制", "粘贴",
            "全选", "回车", "截窗", "全屏截", "框选截",
            "撤回", "重做", "ESC", "切窗", "关页",
            "刷新", "桌面", "锁屏", "解除",
            "播/停", "下首", "音+", "音-", "静音", "老板"
    };

    private final PcRemoteHub hub;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final LeftSlideSelectorView leftSelector;
    private final ControlPadCanvas controlPad;
    private final FrameLayout rightContainer;
    private LiveMicOverlayView liveMicOverlay;
    private OtaButtonCallback otaButtonCallback;

    private boolean scrollPadMode = true;
    private final String[] leftCodes = new String[3];
    private boolean leftTouchpadMode = false;
    private String leftPadSingleCode = "ENTER";
    private String leftPadDoubleCode = "BACKSPACE";
    private String leftPadUpCode = "SELECT_ALL";
    private String leftPadDownCode = "SELECT_ALL";
    private String singleTapCode;
    private String doubleTapCode;
    private String longPressCode;
    private int vibeLevel;      // default 2 = 中等 (36ms)
    private int slideVibeLevel; // default 2 = 轻柔 (18ms)
    private int batFontLevel;   // default 2 = 大 (16f)
    private boolean powerSaveEnabled = false;
    private int voiceZoneHeight = 96;
    private boolean voiceZoneLocked = false;

    // Screen orientation (180° inverted so top USB port sits at bottom)
    private boolean screenInverted180 = false;

    // Independent Full-Screen Touchpad settings (separate from old sensor shortcuts)
    private static final String[] SHAKE_TP_NAMES = {
        "1档 极轻 (1.45G·轻抖即切)",
        "2档 轻甩 (1.75G·小手机推荐)",
        "3档 适中 (2.10G·单次甩动)",
        "4档 较重 (2.45G·双峰防误触)",
        "5档 大力 (2.85G·强防误触)"
    };
    private static final double[] SHAKE_TP_G = { 1.45d, 1.75d, 2.10d, 2.45d, 2.85d };
    private static final String[] TP_SPEED_NAMES = { "慢速 (1.3x)", "标准 (2.0x·推荐)", "快速 (2.8x)", "极快 (3.8x)" };
    private static final float[] TP_SPEED_VALS = { 1.3f, 2.0f, 2.8f, 3.8f };
    private static final String[] TP_ACT_CODES = { "MOUSE_LEFT", "MOUSE_DBL", "MOUSE_RIGHT", "ENTER", "BACKSPACE", "COPY", "PASTE", "ESC", "NONE" };
    private static final String[] TP_ACT_LABELS = { "鼠标左键单击", "鼠标左键双击", "鼠标右键单击", "回车 (Enter)", "退格 (Backspace)", "复制 (Ctrl+C)", "粘贴 (Ctrl+V)", "退出 (Esc)", "无动作" };

    private boolean shakeTouchpadEnabled = true;
    private volatile boolean forceShakeForTabletMode = false;

    public void setForceShakeForTabletMode(boolean active) {
        forceShakeForTabletMode = active;
        if (active) startSensors();
    }
    private int shakeTouchpadLevel = 1;
    private int tpSpeedLevel = 1;
    private String tpSingleCode = "MOUSE_LEFT";
    private String tpDoubleCode = "MOUSE_DBLCLICK";
    private String tpLongCode = "MOUSE_RIGHT";
    private long lastShakeTouchpadMs = 0L;
    private long lastShakePeakMs = 0L;
    private int shakePeakCount = 0;

    // Sensor shortcut & night auto-dim/motion-wake state
    public interface SensorBrightnessCallback {
        void onSensorDim(boolean ultraDark);
        void onSensorWake();
        boolean isScreenDimmed();
        void onManualBrightness(float brightness);
        void onScreenInvertChanged(boolean inverted);
        void onToggleFullTouchpad(boolean toggleOrOpen, boolean forceState);
        void onTouchpadConfigChanged();
    }

    private static final String[] MIC_GAIN_NAMES = {
            "1档 · 轻柔 (1.2x)", "2档 · 标准 (1.8x)", "3档 · 灵敏 (2.4x·默认)",
            "4档 · 高敏 (3.2x)", "5档 · 超敏 (4.2x·远距/轻声)"
    };
    private static final float[] MIC_GAIN_VALS = { 1.2f, 1.8f, 2.4f, 3.2f, 4.2f };

    private static final String[] BRIGHT_NAMES = {
            "25% 暗光", "45% 柔和", "65% 适中", "85% 明亮", "100% 全天最高亮 (默认)"
    };
    private static final float[] BRIGHT_VALS = { 0.25f, 0.45f, 0.65f, 0.85f, 1.0f };

    private int micGainLevel = 2; // default 3档 (2.4x)
    private int manualBrightLevel = 4; // default 100% max brightness

    private static final String[] SENSOR_ACTION_CODES = {
            "OFF", "VOICE_TOGGLE", "ENTER", "CLEAR_ALL", "SMART_COPY_ENTER",
            "PASTE", "UNDO", "SCREENSHOT_WINDOW", "ALT_TAB", "REFRESH",
            "VOL_MUTE", "MEDIA_PLAY_PAUSE", "BOSS_KEY", "LOCK_PC"
    };
    private static final String[] SENSOR_ACTION_LABELS = {
            "关闭", "开关语音输入", "回车发送 (Enter)", "全选清空重说 (Ctrl+A+删)",
            "智能复制/回车", "粘贴 (Ctrl+V)", "撤销 (Ctrl+Z)", "截取当前窗口",
            "切换窗口 (Alt+Tab)", "刷新网页 (F5)", "电脑一键静音",
            "播放/暂停", "老板键 (静音+桌面)", "电脑锁屏 (Win+L)"
    };
    private static final String[] FACEDOWN_MODES = { "MUTE_SLEEP", "MIC_SLEEP", "SLEEP_ONLY", "OFF" };
    private static final String[] FACEDOWN_LABELS = {
            "停麦 + 电脑静音 + 极暗休眠 (推荐)",
            "仅停麦 + 极暗休眠",
            "仅极暗休眠防误触",
            "关闭"
    };

    private SensorBrightnessCallback sensorBrightnessCb;
    private SensorManager sensorManager;
    private Sensor accelSensor;
    private Sensor proxSensor;
    private Sensor lightSensor;
    private boolean sensorsRegistered = false;

    private String sensorWaveAction = "OFF";
    private String sensorShakeAction = "OFF";
    private String sensorFaceDownMode = "OFF";
    private boolean sensorNightAuto = false;

    private long proxNearStartMs = 0L;
    private boolean proxIsNear = false;
    private long lastWaveTriggerMs = 0L;

    private long lastShakeTriggerMs = 0L;
    private float lastAx = 0f, lastAy = 0f, lastAz = 0f;
    private boolean hasLastAccel = false;

    private long faceDownStartMs = 0L;
    private long faceUpStartMs = 0L;
    private boolean faceDownActive = false;

    private boolean isDarkAmbient = false;
    private long lastMotionOrWakeMs = 0L;
    private long lastAccelProcMs = 0L;

    // Battery runtime estimation state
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
        leftTouchpadMode = prefs.getBoolean("left_touchpad_mode", false);
        leftPadSingleCode = prefs.getString("lpad_single", "ENTER");
        leftPadDoubleCode = prefs.getString("lpad_double", "BACKSPACE");
        leftPadUpCode = prefs.getString("lpad_up", "SELECT_ALL");
        leftPadDownCode = prefs.getString("lpad_down", "SELECT_ALL");
        singleTapCode = prefs.getString("gesture_single", "SMART_COPY_ENTER");
        doubleTapCode = prefs.getString("gesture_double", "PASTE");
        longPressCode = prefs.getString("gesture_long", "SCREENSHOT_WINDOW");
        vibeLevel = prefs.getInt("vibe_level", 2);
        if (vibeLevel < 0 || vibeLevel >= VIBE_MS.length) vibeLevel = 2;
        slideVibeLevel = prefs.getInt("slide_vibe_level", 2);
        if (slideVibeLevel < 0 || slideVibeLevel >= SLIDE_VIBE_MS.length) slideVibeLevel = 2;
        batFontLevel = prefs.getInt("bat_font_level", 2);
        if (batFontLevel < 0 || batFontLevel >= BAT_FONT_SIZES.length) batFontLevel = 2;
        powerSaveEnabled = prefs.getBoolean("power_save_dim_v2", false);
        voiceZoneHeight = prefs.getInt("voice_zone_height", 96);
        if (voiceZoneHeight < 64) voiceZoneHeight = 64;
        if (voiceZoneHeight > 280) voiceZoneHeight = 280;
        voiceZoneLocked = prefs.getBoolean("voice_zone_locked", false);
        sensorWaveAction = prefs.getString("sensor_wave_action_v3", "OFF");
        sensorShakeAction = prefs.getString("sensor_shake_action_v3", "OFF");
        sensorFaceDownMode = prefs.getString("sensor_facedown_mode_v3", "OFF");
        sensorNightAuto = prefs.getBoolean("sensor_night_auto_v2", false);
        micGainLevel = prefs.getInt("mic_gain_level", 2);
        if (micGainLevel < 0 || micGainLevel >= MIC_GAIN_VALS.length) micGainLevel = 2;
        hub.setMicGain(MIC_GAIN_VALS[micGainLevel]);
        manualBrightLevel = prefs.getInt("manual_bright_level", 4);
        if (manualBrightLevel < 0 || manualBrightLevel >= BRIGHT_VALS.length) manualBrightLevel = 4;
        screenInverted180 = prefs.getBoolean("screen_inverted_180", false);
        shakeTouchpadEnabled = prefs.getBoolean("shake_touchpad_enabled", true);
        shakeTouchpadLevel = prefs.getInt("shake_touchpad_level", 1);
        if (shakeTouchpadLevel < 0 || shakeTouchpadLevel >= SHAKE_TP_G.length) shakeTouchpadLevel = 1;
        tpSpeedLevel = prefs.getInt("tp_speed_level", 1);
        if (tpSpeedLevel < 0 || tpSpeedLevel >= TP_SPEED_VALS.length) tpSpeedLevel = 1;
        tpSingleCode = prefs.getString("tp_single_code", "MOUSE_LEFT");
        tpDoubleCode = prefs.getString("tp_double_code_v3", "MOUSE_DBLCLICK");
        tpLongCode = prefs.getString("tp_long_code", "MOUSE_RIGHT");
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            proxSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
            lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        }
        lastMotionOrWakeMs = System.currentTimeMillis();

        setOrientation(HORIZONTAL);
        setBackgroundColor(0xFF090E1A);
        setPadding(5, 5, 5, 5);

        leftSelector = new LeftSlideSelectorView(context);
        LayoutParams leftLp = new LayoutParams(84, LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = 5;
        addView(leftSelector, leftLp);

        liveMicOverlay = new LiveMicOverlayView(context);
        rightContainer = new FrameLayout(context) {
            @Override
            protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                super.onSizeChanged(w, h, oldw, oldh);
                if (h > 0 && liveMicOverlay != null) {
                    int maxH = Math.max(88, (int) (h * 0.65f));
                    int clamped = Math.max(64, Math.min(voiceZoneHeight, maxH));
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) liveMicOverlay.getLayoutParams();
                    if (lp != null && lp.height != clamped) {
                        lp.height = clamped;
                        liveMicOverlay.setLayoutParams(lp);
                    }
                }
            }
        };
        controlPad = new ControlPadCanvas(context, hub);
        controlPad.setScrollMode(scrollPadMode);
        controlPad.setBatteryFontSize(BAT_FONT_SIZES[batFontLevel]);
        rightContainer.addView(controlPad, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        liveMicOverlay.setVisibility(View.VISIBLE);
        FrameLayout.LayoutParams micOverlayLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, voiceZoneHeight, Gravity.BOTTOM);
        rightContainer.addView(liveMicOverlay, micOverlayLp);

        addView(rightContainer, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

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
                    notifyOtaBtn("查更新", 0xFF065F46);
                    Toast.makeText(ctx, msg.length() > 0 ? msg : "检查更新失败", Toast.LENGTH_SHORT).show();
                } else if (hasUpdate) {
                    notifyOtaBtn("新v" + latestName, 0xFFD97706);
                    Toast.makeText(ctx, pushing ? ("发现新版 v" + latestName + "，电脑正在推送安装...") : ("发现新版 v" + latestName), Toast.LENGTH_LONG).show();
                } else {
                    notifyOtaBtn("已最新", 0xFF065F46);
                    Toast.makeText(ctx, "当前已是最新版本 " + APP_VER_NAME, Toast.LENGTH_SHORT).show();
                }
            }
        });

        refreshStatus();
    }

    public void setOtaButtonCallback(OtaButtonCallback cb) {
        this.otaButtonCallback = cb;
    }

    private void notifyOtaBtn(String label, int bgColor) {
        if (otaButtonCallback != null) {
            otaButtonCallback.onOtaLabelChanged(label, bgColor);
        }
    }

    public boolean togglePadMode() {
        vibrateAction(false);
        scrollPadMode = !scrollPadMode;
        controlPad.setScrollMode(scrollPadMode);
        return scrollPadMode;
    }

    public boolean isPowerSaveEnabled() {
        return powerSaveEnabled;
    }

    public void openSettingsDialog() {
        showGestureConfigMenu();
    }

    public void triggerOtaCheck() {
        vibrateAction(false);
        if (!hub.isConnected()) {
            Toast.makeText(ctx, "请先连上电脑端 PocketHubInput v1.9.4+", Toast.LENGTH_SHORT).show();
            return;
        }
        notifyOtaBtn("检查中", 0xFF065F46);
        hub.requestOtaCheck(true);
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
        String fbLabel;
        if ("SMART_COPY_ENTER".equals(code)) {
            fbLabel = hub.pcHasSelection ? "复制" : "回车";
        } else {
            fbLabel = shortForCode(code);
        }
        controlPad.showActionPopup(fbLabel);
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
        showCommandPicker(title, cb, null);
    }

    private void showCommandPicker(String title, final CommandSelected cb, final Runnable onReturn) {
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle(title);
        builder.setItems(CMD_LABELS, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < CMD_CODES.length) {
                    cb.onSelected(CMD_CODES[which]);
                }
                if (onReturn != null) onReturn.run();
            }
        });
        builder.setNegativeButton(onReturn != null ? "返回设置" : "取消", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (onReturn != null) onReturn.run();
            }
        });
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                if (onReturn != null) onReturn.run();
            }
        });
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
                    Toast.makeText(ctx, "确认震感已设为: " + VIBE_NAMES[vibeLevel], Toast.LENGTH_SHORT).show();
                }
                showGestureConfigMenu();
            }
        });
        builder.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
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
                    Toast.makeText(ctx, "滑动震感已设为: " + SLIDE_VIBE_NAMES[slideVibeLevel], Toast.LENGTH_SHORT).show();
                }
                showGestureConfigMenu();
            }
        });
        builder.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
        builder.show();
    }

    private void showBatteryFontPicker() {
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle("续航文字大小 (当前: " + BAT_FONT_NAMES[batFontLevel] + ")");
        builder.setItems(BAT_FONT_NAMES, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < BAT_FONT_SIZES.length) {
                    batFontLevel = which;
                    prefs.edit().putInt("bat_font_level", batFontLevel).commit();
                    controlPad.setBatteryFontSize(BAT_FONT_SIZES[batFontLevel]);
                    vibrateAction(false);
                    Toast.makeText(ctx, "续航字体已设为: " + BAT_FONT_NAMES[batFontLevel], Toast.LENGTH_SHORT).show();
                }
                showGestureConfigMenu();
            }
        });
        builder.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
        builder.show();
    }

    private void applyVoiceZoneHeight(int px) {
        applyVoiceZoneHeight(px, true);
    }

    private void applyVoiceZoneHeight(int px, boolean persist) {
        int maxH = rightContainer.getHeight() > 0 ? Math.max(88, (int) (rightContainer.getHeight() * 0.65f)) : 280;
        int clamped = Math.max(64, Math.min(px, maxH));
        voiceZoneHeight = clamped;
        if (persist) {
            prefs.edit().putInt("voice_zone_height", clamped).commit();
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) liveMicOverlay.getLayoutParams();
        if (lp != null && lp.height != clamped) {
            lp.height = clamped;
            liveMicOverlay.setLayoutParams(lp);
        }
    }

    private void showVoiceHeightPicker() {
        final String[] names = new String[] { "紧凑 (72px)", "标准 (100px)", "较大 (136px)", "超大 (176px)" };
        final int[] vals = new int[] { 72, 100, 136, 176 };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("底部语音区高度（也可直接拖动顶边调节）");
        b.setItems(names, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < vals.length) {
                    applyVoiceZoneHeight(vals[which]);
                    vibrateAction(false);
                }
                showGestureConfigMenu();
            }
        });
        b.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
        b.show();
    }

    public void setSensorBrightnessCallback(SensorBrightnessCallback cb) {
        this.sensorBrightnessCb = cb;
    }

    public void startSensors() {
        if (sensorManager == null) return;
        if (sensorsRegistered) stopSensors();
        boolean needAccel = forceShakeForTabletMode || shakeTouchpadEnabled || !"OFF".equals(sensorShakeAction) || !"OFF".equals(sensorFaceDownMode) || sensorNightAuto;
        boolean needProx = !"OFF".equals(sensorWaveAction);
        boolean needLight = sensorNightAuto;
        if (!needAccel && !needProx && !needLight) return;
        try {
            if (needAccel && accelSensor != null) {
                sensorManager.registerListener(sensorListener, accelSensor, SensorManager.SENSOR_DELAY_NORMAL);
            }
            if (needProx && proxSensor != null) {
                sensorManager.registerListener(sensorListener, proxSensor, SensorManager.SENSOR_DELAY_NORMAL);
            }
            if (needLight && lightSensor != null) {
                sensorManager.registerListener(sensorListener, lightSensor, SensorManager.SENSOR_DELAY_NORMAL);
            }
            sensorsRegistered = true;
            lastMotionOrWakeMs = System.currentTimeMillis();
        } catch (Throwable ignored) {}
    }

    public void stopSensors() {
        if (sensorManager == null || !sensorsRegistered) return;
        try {
            sensorManager.unregisterListener(sensorListener);
        } catch (Throwable ignored) {}
        sensorsRegistered = false;
        proxIsNear = false;
        faceDownActive = false;
        faceDownStartMs = 0L;
        faceUpStartMs = 0L;
    }

    private String labelForSensorAction(String code) {
        for (int i = 0; i < SENSOR_ACTION_CODES.length; i++) {
            if (SENSOR_ACTION_CODES[i].equals(code)) return SENSOR_ACTION_LABELS[i];
        }
        return "关闭";
    }

    private String labelForFaceDownMode(String mode) {
        for (int i = 0; i < FACEDOWN_MODES.length; i++) {
            if (FACEDOWN_MODES[i].equals(mode)) return FACEDOWN_LABELS[i];
        }
        return "关闭";
    }

    private void executeSensorAction(final String tag, final String actionCode) {
        if (actionCode == null || "OFF".equals(actionCode)) return;
        if (faceDownActive) return;
        post(new Runnable() {
            @Override
            public void run() {
                try { executeSensorActionUi(tag, actionCode); } catch (Throwable ignored) {}
            }
        });
    }

    private void executeSensorActionUi(final String tag, final String actionCode) {
        if (sensorBrightnessCb != null) sensorBrightnessCb.onSensorWake();
        lastMotionOrWakeMs = System.currentTimeMillis();

        if ("VOICE_TOGGLE".equals(actionCode)) {
            if (!hub.isConnected()) {
                Toast.makeText(ctx, "请先连上电脑端 PocketHubInput", Toast.LENGTH_SHORT).show();
                return;
            }
            vibrateAction(false);
            if (liveMicOverlay != null) {
                boolean nowDict = liveMicOverlay.toggleVoiceCtrlWin();
                controlPad.showActionPopup(tag + ": " + (nowDict ? "已按 F6 · 开始说话" : "已按 F6 · 停止说话"));
            }
            return;
        }
        if ("CLEAR_ALL".equals(actionCode)) {
            if (!hub.isConnected()) return;
            vibrateAction(false);
            hub.sendSpecialKey("SELECT_ALL");
            postDelayed(new Runnable() {
                @Override
                public void run() {
                    hub.sendSpecialKey("BACKSPACE");
                }
            }, 65);
            controlPad.showActionPopup(tag + ": 全选清空");
            return;
        }
        if (!hub.isConnected()) return;
        vibrateAction(false);
        if ("LOCK_PC".equals(actionCode) || "SHOW_DESKTOP".equals(actionCode)) {
            hub.sendSysCmd(actionCode);
        } else {
            hub.sendSpecialKey(actionCode);
        }
        String disp = shortForCode(actionCode);
        if ("SMART_COPY_ENTER".equals(actionCode)) {
            disp = hub.pcHasSelection ? "复制" : "回车";
        }
        controlPad.showActionPopup(tag + ": " + disp);
    }

    private void showSensorActionPicker(String title, final String prefKey, final boolean isWave) {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(title);
        b.setItems(SENSOR_ACTION_LABELS, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < SENSOR_ACTION_CODES.length) {
                    String chosen = SENSOR_ACTION_CODES[which];
                    if (isWave) sensorWaveAction = chosen;
                    else sensorShakeAction = chosen;
                    prefs.edit().putString(prefKey, chosen).commit();
                    startSensors();
                    vibrateAction(false);
                    Toast.makeText(ctx, "已设置: " + SENSOR_ACTION_LABELS[which], Toast.LENGTH_SHORT).show();
                }
                showSensorConfigMenu();
            }
        });
        b.setNegativeButton("返回上级", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showSensorConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showSensorConfigMenu(); }
        });
        b.show();
    }

    private void showFaceDownPicker() {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("翻面扣在桌面上触发功能");
        b.setItems(FACEDOWN_LABELS, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < FACEDOWN_MODES.length) {
                    sensorFaceDownMode = FACEDOWN_MODES[which];
                    prefs.edit().putString("sensor_facedown_mode_v3", sensorFaceDownMode).commit();
                    startSensors();
                    vibrateAction(false);
                    Toast.makeText(ctx, "扣桌面功能: " + FACEDOWN_LABELS[which], Toast.LENGTH_SHORT).show();
                }
                showSensorConfigMenu();
            }
        });
        b.setNegativeButton("返回上级", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showSensorConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showSensorConfigMenu(); }
        });
        b.show();
    }

    private void showSensorConfigMenu() {
        String hwStatus = "硬件: "
                + (proxSensor != null ? "距✓ " : "距× ")
                + (accelSensor != null ? "重✓ " : "重× ")
                + (lightSensor != null ? "光✓" : "光×");
        String[] items = new String[] {
                "听筒隔空挥手一次 (当前: " + labelForSensorAction(sensorWaveAction) + ")",
                "用力摇/甩一下 (当前: " + labelForSensorAction(sensorShakeAction) + ")",
                "翻面扣在桌面上 (当前: " + labelForFaceDownMode(sensorFaceDownMode) + ")",
                "夜间低光极暗 + 一动即亮 (当前: " + (sensorNightAuto ? "已开启" : "已关闭") + ")"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("传感器快捷 (" + hwStatus + ")");
        b.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    showSensorActionPicker("听筒上方隔空挥手一次", "sensor_wave_action_v3", true);
                } else if (which == 1) {
                    showSensorActionPicker("用力摇/甩一下手机", "sensor_shake_action_v3", false);
                } else if (which == 2) {
                    showFaceDownPicker();
                } else if (which == 3) {
                    sensorNightAuto = !sensorNightAuto;
                    prefs.edit().putBoolean("sensor_night_auto_v2", sensorNightAuto).commit();
                    startSensors();
                    vibrateAction(false);
                    Toast.makeText(ctx, sensorNightAuto
                            ? "已开启：夜间自动极暗省电，手一动手机秒亮屏"
                            : "已关闭夜间自动调暗", Toast.LENGTH_SHORT).show();
                    showSensorConfigMenu();
                }
            }
        });
        b.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
        b.show();
    }

    private final SensorEventListener sensorListener = new SensorEventListener() {
        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {}

        @Override
        public void onSensorChanged(SensorEvent ev) {
            try {
                handleSensorEventSafe(ev);
            } catch (Throwable ignored) {}
        }

        private void handleSensorEventSafe(SensorEvent ev) {
            if (ev == null || ev.sensor == null || ev.values == null || ev.values.length == 0) return;
            long now = System.currentTimeMillis();
            int type = ev.sensor.getType();

            if (type == Sensor.TYPE_PROXIMITY) {
                float v = ev.values[0];
                float maxR = ev.sensor.getMaximumRange();
                boolean near = (v < maxR && v < 3.5f);
                if (near && !proxIsNear) {
                    proxIsNear = true;
                    proxNearStartMs = now;
                } else if (!near && proxIsNear) {
                    proxIsNear = false;
                    long dur = now - proxNearStartMs;
                    if (!faceDownActive && dur >= 35 && dur <= 750 && (now - lastWaveTriggerMs) > 900) {
                        if (!"OFF".equals(sensorWaveAction)) {
                            lastWaveTriggerMs = now;
                            executeSensorAction("挥手", sensorWaveAction);
                        }
                    }
                }
            } else if (type == Sensor.TYPE_LIGHT) {
                float lux = ev.values[0];
                isDarkAmbient = (lux <= 12f);
                if (powerSaveEnabled && sensorNightAuto && isDarkAmbient && !faceDownActive && (now - lastMotionOrWakeMs) > 5000) {
                    if (sensorBrightnessCb != null && !sensorBrightnessCb.isScreenDimmed()) {
                        sensorBrightnessCb.onSensorDim(true);
                    }
                }
            } else if (type == Sensor.TYPE_ACCELEROMETER && ev.values.length >= 3) {
                if (now - lastAccelProcMs < 160L) return;
                lastAccelProcMs = now;
                float ax = ev.values[0];
                float ay = ev.values[1];
                float az = ev.values[2];

                // 1. Face-down detection (z < -7.5 m/s^2)
                if (!"OFF".equals(sensorFaceDownMode)) {
                    boolean looksDown = (az < -7.5f && Math.abs(ax) < 4.8f && Math.abs(ay) < 4.8f);
                    if (looksDown) {
                        faceUpStartMs = 0L;
                        if (!faceDownActive) {
                            if (faceDownStartMs == 0L) faceDownStartMs = now;
                            else if (now - faceDownStartMs >= 550) {
                                faceDownActive = true;
                                if (sensorBrightnessCb != null) sensorBrightnessCb.onSensorDim(true);
                                if ("MUTE_SLEEP".equals(sensorFaceDownMode) || "MIC_SLEEP".equals(sensorFaceDownMode)) {
                                    if (hub.isConnected() && liveMicOverlay != null && liveMicOverlay.isMicActive()) {
                                        hub.sendMicStreamReq(false);
                                    }
                                }
                                if ("MUTE_SLEEP".equals(sensorFaceDownMode) && hub.isConnected()) {
                                    hub.sendSpecialKey("VOL_MUTE");
                                }
                                vibrateMs(45);
                                controlPad.showActionPopup("扣桌休眠");
                            }
                        }
                    } else if (az > -3.0f) {
                        faceDownStartMs = 0L;
                        if (faceDownActive) {
                            if (faceUpStartMs == 0L) faceUpStartMs = now;
                            else if (now - faceUpStartMs >= 220) {
                                faceDownActive = false;
                                faceUpStartMs = 0L;
                                lastMotionOrWakeMs = now;
                                if (sensorBrightnessCb != null) sensorBrightnessCb.onSensorWake();
                                controlPad.showActionPopup("翻面唤醒");
                            }
                        }
                    }
                }

                // 2. Motion wake when dimmed (night mode or idle power save)
                if (hasLastAccel) {
                    float delta = Math.abs(ax - lastAx) + Math.abs(ay - lastAy) + Math.abs(az - lastAz);
                    if (delta > 1.45f) {
                        lastMotionOrWakeMs = now;
                        if (!faceDownActive && sensorBrightnessCb != null && sensorBrightnessCb.isScreenDimmed()) {
                            sensorBrightnessCb.onSensorWake();
                        }
                    } else if (powerSaveEnabled && sensorNightAuto && isDarkAmbient && !faceDownActive && (now - lastMotionOrWakeMs) > 6000) {
                        if (sensorBrightnessCb != null && !sensorBrightnessCb.isScreenDimmed()) {
                            sensorBrightnessCb.onSensorDim(true);
                        }
                    }
                }
                lastAx = ax;
                lastAy = ay;
                lastAz = az;
                hasLastAccel = true;

                // 3. Deliberate hard shake detection
                if (!faceDownActive) {
                    if (forceShakeForTabletMode || shakeTouchpadEnabled || !"OFF".equals(sensorShakeAction)) {
                        float magSq = ax * ax + ay * ay + az * az;
                        if (forceShakeForTabletMode || shakeTouchpadEnabled) {
                            double gThr = SHAKE_TP_G[shakeTouchpadLevel];
                            boolean needTwoPeaks = (shakeTouchpadLevel >= 3);
                            float thrMs2 = (float) (gThr * 9.81d);
                            if (magSq >= (thrMs2 * thrMs2) && (now - lastShakeTouchpadMs) > 1300L) {
                                boolean fire = false;
                                if (!needTwoPeaks) {
                                    fire = true;
                                } else if (now - lastShakePeakMs > 600L) {
                                    shakePeakCount = 1;
                                    lastShakePeakMs = now;
                                } else if (now - lastShakePeakMs >= 95L) {
                                    shakePeakCount++;
                                    lastShakePeakMs = now;
                                    if (shakePeakCount >= 2) fire = true;
                                }
                                if (fire) {
                                    shakePeakCount = 0;
                                    lastShakeTouchpadMs = now;
                                    post(new Runnable() {
                                        @Override
                                        public void run() {
                                            try {
                                                vibrateMs(48L);
                                                if (sensorBrightnessCb != null) {
                                                    sensorBrightnessCb.onToggleFullTouchpad(false, false);
                                                }
                                            } catch (Throwable ignored) {}
                                        }
                                    });
                                }
                            }
                        } else if (magSq >= (23.05f * 23.05f) && (now - lastShakeTriggerMs) > 1200) {
                            lastShakeTriggerMs = now;
                            executeSensorAction("甩动", sensorShakeAction);
                        }
                    }
                }
            }
        }
    };

    public float getManualBrightness() {
        return BRIGHT_VALS[manualBrightLevel];
    }

    public boolean isScreenInverted180() {
        return screenInverted180;
    }

    public void applyTouchpadConfig(FullTouchpadView v) {
        if (v != null) {
            v.applyConfig(tpSingleCode, tpDoubleCode, tpLongCode, TP_SPEED_VALS[tpSpeedLevel], shakeTouchpadEnabled);
        }
    }

    public void openTouchpadSettingsDialog() {
        showFullTouchpadConfigMenu(false);
    }

    private void showScreenOrientationPicker() {
        String[] opts = new String[] {
                "正方向 (常规竖屏 · 数据线在顶部)" + (!screenInverted180 ? "  [当前]" : ""),
                "反方向 (180°倒置 · 数据线在底部)" + (screenInverted180 ? "  [当前]" : "")
        };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("屏幕方向设置");
        b.setItems(opts, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                boolean nextInv = (which == 1);
                screenInverted180 = nextInv;
                prefs.edit().putBoolean("screen_inverted_180", screenInverted180).commit();
                if (sensorBrightnessCb != null) {
                    sensorBrightnessCb.onScreenInvertChanged(screenInverted180);
                }
                vibrateAction(false);
                Toast.makeText(ctx, screenInverted180 ? "已切换为：反方向 180°倒置（数据线在底部）" : "已切换为：正方向（数据线在顶部）", Toast.LENGTH_SHORT).show();
                showGestureConfigMenu();
            }
        });
        b.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
        b.show();
    }

    private void showTouchpadActionPicker(String title, final String prefKey, final int slot, final boolean returnToMainSettings) {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(title);
        b.setItems(TP_ACT_LABELS, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < TP_ACT_CODES.length) {
                    String code = TP_ACT_CODES[which];
                    if (slot == 0) tpSingleCode = code;
                    else if (slot == 1) tpDoubleCode = code;
                    else tpLongCode = code;
                    prefs.edit().putString(prefKey, code).commit();
                    if (sensorBrightnessCb != null) sensorBrightnessCb.onTouchpadConfigChanged();
                    vibrateAction(false);
                }
                showFullTouchpadConfigMenu(returnToMainSettings);
            }
        });
        b.setNegativeButton("返回", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showFullTouchpadConfigMenu(returnToMainSettings); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showFullTouchpadConfigMenu(returnToMainSettings); }
        });
        b.show();
    }

    private void showFullTouchpadConfigMenu(final boolean returnToMainSettings) {
        String[] items = new String[] {
                "立即进入【全屏电脑触摸板】",
                "使劲甩动切换触摸板 (当前: " + (shakeTouchpadEnabled ? "已开启" : "已关闭") + ")",
                "甩动触发力度 (当前: " + SHAKE_TP_NAMES[shakeTouchpadLevel] + ")",
                "触摸板指针速度 (当前: " + TP_SPEED_NAMES[tpSpeedLevel] + ")",
                "触摸板【单击】 (当前: " + FullTouchpadView.shortLabelForAction(tpSingleCode) + ")",
                "触摸板【双击】 (当前: " + FullTouchpadView.shortLabelForAction(tpDoubleCode) + ")",
                "触摸板【长按】 (当前: " + FullTouchpadView.shortLabelForAction(tpLongCode) + ")"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("全屏电脑触摸板 · 独立设置");
        b.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    vibrateAction(false);
                    if (sensorBrightnessCb != null) sensorBrightnessCb.onToggleFullTouchpad(true, true);
                } else if (which == 1) {
                    shakeTouchpadEnabled = !shakeTouchpadEnabled;
                    prefs.edit().putBoolean("shake_touchpad_enabled", shakeTouchpadEnabled).commit();
                    startSensors();
                    if (sensorBrightnessCb != null) sensorBrightnessCb.onTouchpadConfigChanged();
                    vibrateAction(false);
                    Toast.makeText(ctx, shakeTouchpadEnabled ? "已开启：使劲甩动一下呼出/退出全屏触摸板" : "已关闭甩动切换触摸板", Toast.LENGTH_SHORT).show();
                    showFullTouchpadConfigMenu(returnToMainSettings);
                } else if (which == 2) {
                    AlertDialog.Builder sb = new AlertDialog.Builder(ctx);
                    sb.setTitle("甩动触发力度");
                    sb.setItems(SHAKE_TP_NAMES, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            if (w >= 0 && w < SHAKE_TP_G.length) {
                                shakeTouchpadLevel = w;
                                prefs.edit().putInt("shake_touchpad_level", w).commit();
                                vibrateAction(false);
                            }
                            showFullTouchpadConfigMenu(returnToMainSettings);
                        }
                    });
                    sb.setNegativeButton("返回", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) { showFullTouchpadConfigMenu(returnToMainSettings); }
                    });
                    sb.show();
                } else if (which == 3) {
                    AlertDialog.Builder spb = new AlertDialog.Builder(ctx);
                    spb.setTitle("触摸板指针移动速度");
                    spb.setItems(TP_SPEED_NAMES, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            if (w >= 0 && w < TP_SPEED_VALS.length) {
                                tpSpeedLevel = w;
                                prefs.edit().putInt("tp_speed_level", w).commit();
                                if (sensorBrightnessCb != null) sensorBrightnessCb.onTouchpadConfigChanged();
                                vibrateAction(false);
                            }
                            showFullTouchpadConfigMenu(returnToMainSettings);
                        }
                    });
                    spb.setNegativeButton("返回", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) { showFullTouchpadConfigMenu(returnToMainSettings); }
                    });
                    spb.show();
                } else if (which == 4) {
                    showTouchpadActionPicker("触摸板【单击】动作", "tp_single_code", 0, returnToMainSettings);
                } else if (which == 5) {
                    showTouchpadActionPicker("触摸板【双击】动作", "tp_double_code", 1, returnToMainSettings);
                } else if (which == 6) {
                    showTouchpadActionPicker("触摸板【长按】动作", "tp_long_code", 2, returnToMainSettings);
                }
            }
        });
        b.setNegativeButton(returnToMainSettings ? "返回设置" : "完成", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { if (returnToMainSettings) showGestureConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { if (returnToMainSettings) showGestureConfigMenu(); }
        });
        b.show();
    }

    private void showMicGainPicker(final boolean returnToSettings) {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("麦克风收音灵敏度 (1~5档)");
        b.setItems(MIC_GAIN_NAMES, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < MIC_GAIN_VALS.length) {
                    micGainLevel = which;
                    prefs.edit().putInt("mic_gain_level", which).commit();
                    hub.setMicGain(MIC_GAIN_VALS[which]);
                    if (liveMicOverlay != null) liveMicOverlay.invalidate();
                    vibrateAction(false);
                    Toast.makeText(ctx, "麦克风灵敏度: " + MIC_GAIN_NAMES[which], Toast.LENGTH_SHORT).show();
                }
                if (returnToSettings) showGestureConfigMenu();
            }
        });
        b.setNegativeButton(returnToSettings ? "返回设置" : "关闭", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { if (returnToSettings) showGestureConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { if (returnToSettings) showGestureConfigMenu(); }
        });
        b.show();
    }

    private void showManualBrightnessPicker() {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("手动调节屏幕亮度");
        b.setItems(BRIGHT_NAMES, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which >= 0 && which < BRIGHT_VALS.length) {
                    manualBrightLevel = which;
                    prefs.edit().putInt("manual_bright_level", which).commit();
                    if (sensorBrightnessCb != null) sensorBrightnessCb.onManualBrightness(BRIGHT_VALS[which]);
                    vibrateAction(false);
                    Toast.makeText(ctx, "屏幕亮度: " + BRIGHT_NAMES[which], Toast.LENGTH_SHORT).show();
                }
                showGestureConfigMenu();
            }
        });
        b.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        b.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { showGestureConfigMenu(); }
        });
        b.show();
    }

    private void showLeftTouchpadConfigMenu() {
        String[] items = new String[] {
                "左触摸板模式 (当前: " + (leftTouchpadMode ? "已开启" : "关闭·三键模式") + ")",
                "左板 · 单击指令 (当前: " + shortForCode(leftPadSingleCode) + ")",
                "左板 · 双击指令 (当前: " + shortForCode(leftPadDoubleCode) + ")",
                "左板 · 往上滑指令 (当前: " + shortForCode(leftPadUpCode) + ")",
                "左板 · 往下滑指令 (当前: " + shortForCode(leftPadDownCode) + ")"
        };
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle("左触摸板模式与手势");
        b.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    leftTouchpadMode = !leftTouchpadMode;
                    prefs.edit().putBoolean("left_touchpad_mode", leftTouchpadMode).commit();
                    if (leftSelector != null) leftSelector.invalidate();
                    vibrateAction(false);
                    Toast.makeText(ctx, leftTouchpadMode ? "已开启左触摸板模式" : "已切回经典三键模式", Toast.LENGTH_SHORT).show();
                    showLeftTouchpadConfigMenu();
                } else if (which == 1) {
                    showCommandPicker("左板 · 单击指令", new CommandSelected() {
                        @Override public void onSelected(String code) {
                            leftPadSingleCode = code;
                            prefs.edit().putString("lpad_single", code).commit();
                            if (leftSelector != null) leftSelector.invalidate();
                            showLeftTouchpadConfigMenu();
                        }
                    });
                } else if (which == 2) {
                    showCommandPicker("左板 · 双击指令", new CommandSelected() {
                        @Override public void onSelected(String code) {
                            leftPadDoubleCode = code;
                            prefs.edit().putString("lpad_double", code).commit();
                            if (leftSelector != null) leftSelector.invalidate();
                            showLeftTouchpadConfigMenu();
                        }
                    });
                } else if (which == 3) {
                    showCommandPicker("左板 · 往上滑指令", new CommandSelected() {
                        @Override public void onSelected(String code) {
                            leftPadUpCode = code;
                            prefs.edit().putString("lpad_up", code).commit();
                            if (leftSelector != null) leftSelector.invalidate();
                            showLeftTouchpadConfigMenu();
                        }
                    });
                } else if (which == 4) {
                    showCommandPicker("左板 · 往下滑指令", new CommandSelected() {
                        @Override public void onSelected(String code) {
                            leftPadDownCode = code;
                            prefs.edit().putString("lpad_down", code).commit();
                            if (leftSelector != null) leftSelector.invalidate();
                            showLeftTouchpadConfigMenu();
                        }
                    });
                }
            }
        });
        b.setNegativeButton("返回设置", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { showGestureConfigMenu(); }
        });
        b.show();
    }

    private void showGestureConfigMenu() {
        String[] items = new String[] {
                "屏幕方向 (当前: " + (screenInverted180 ? "反方向 180°·线在下" : "正方向·线在上") + ")",
                "左触摸板模式与手势 (当前: " + (leftTouchpadMode ? "已开启" : "关闭·三键模式") + ")",
                "全屏电脑触摸板设置 (甩动呼出: " + (shakeTouchpadEnabled ? "开" : "关") + ")",
                "屏幕亮度手动调节 (当前: " + BRIGHT_NAMES[manualBrightLevel] + ")",
                "麦克风收音灵敏度 (当前: " + (micGainLevel + 1) + "档 · " + MIC_GAIN_VALS[micGainLevel] + "x)",
                "固定语音区高度 (当前: " + (voiceZoneLocked ? "已固定·防误拖" : "可拖动调节") + ")",
                "底部语音区高度 (当前: " + voiceZoneHeight + "px)",
                "传感器快捷与夜间模式 (挥手/甩动/扣桌)",
                "省电模式·自动降亮度 (当前: " + (powerSaveEnabled ? "已开启" : "已关闭·永不降亮") + ")",
                "电量文字大小 (当前: " + BAT_FONT_NAMES[batFontLevel] + ")",
                "确认/按键震感 (当前: " + VIBE_NAMES[vibeLevel] + ")",
                "左侧滑动切换震感 (当前: " + SLIDE_VIBE_NAMES[slideVibeLevel] + ")",
                "修改【单击】 (当前: " + shortForCode(singleTapCode) + ")",
                "修改【双击】 (当前: " + shortForCode(doubleTapCode) + ")",
                "修改【长按】 (当前: " + shortForCode(longPressCode) + ")",
                "检查软件更新 (当前: " + APP_VER_NAME + ")"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
        builder.setTitle("手势与显示设置 (" + APP_VER_NAME + ")");
        builder.setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    showScreenOrientationPicker();
                } else if (which == 1) {
                    showLeftTouchpadConfigMenu();
                } else if (which == 2) {
                    showFullTouchpadConfigMenu(true);
                } else if (which == 3) {
                    showManualBrightnessPicker();
                } else if (which == 4) {
                    showMicGainPicker(true);
                } else if (which == 5) {
                    voiceZoneLocked = !voiceZoneLocked;
                    prefs.edit().putBoolean("voice_zone_locked", voiceZoneLocked).commit();
                    if (liveMicOverlay != null) liveMicOverlay.invalidate();
                    vibrateAction(false);
                    Toast.makeText(ctx, voiceZoneLocked
                            ? ("已固定语音区高度 (" + voiceZoneHeight + "px)，点击说话不会再误拖")
                            : "已解锁语音区高度，可拖动顶边横条自由调节", Toast.LENGTH_SHORT).show();
                    showGestureConfigMenu();
                } else if (which == 6) {
                    showVoiceHeightPicker();
                } else if (which == 7) {
                    showSensorConfigMenu();
                } else if (which == 9) {
                    powerSaveEnabled = !powerSaveEnabled;
                    prefs.edit().putBoolean("power_save_dim_v2", powerSaveEnabled).commit();
                    vibrateAction(false);
                    if (!powerSaveEnabled && sensorBrightnessCb != null) sensorBrightnessCb.onSensorWake();
                    Toast.makeText(ctx, powerSaveEnabled ? "已开启：15秒无操作自动降亮度省电" : "已关闭省电降亮度：保持常亮", Toast.LENGTH_SHORT).show();
                    showGestureConfigMenu();
                } else if (which == 8) {
                    showBatteryFontPicker();
                } else if (which == 10) {
                    showVibrationPicker();
                } else if (which == 11) {
                    showSlideVibrationPicker();
                } else if (which == 12) {
                    showCommandPicker("设置【单击】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            singleTapCode = code;
                            prefs.edit().putString("gesture_single", code).putBoolean("user_customized", true).commit();
                            controlPad.invalidate();
                        }
                    }, new Runnable() { @Override public void run() { showGestureConfigMenu(); } });
                } else if (which == 13) {
                    showCommandPicker("设置【双击】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            doubleTapCode = code;
                            prefs.edit().putString("gesture_double", code).putBoolean("user_customized", true).commit();
                            controlPad.invalidate();
                        }
                    }, new Runnable() { @Override public void run() { showGestureConfigMenu(); } });
                } else if (which == 14) {
                    showCommandPicker("设置【长按】功能", new CommandSelected() {
                        @Override
                        public void onSelected(String code) {
                            longPressCode = code;
                            prefs.edit().putString("gesture_long", code).putBoolean("user_customized", true).commit();
                            controlPad.invalidate();
                        }
                    }, new Runnable() { @Override public void run() { showGestureConfigMenu(); } });
                } else if (which == 15) {
                    triggerOtaCheck();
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

    public void updateLivePower(LiveBatteryPower.Snapshot snap) {
        if (snap != null && controlPad != null) {
            controlPad.setBatteryHud(snap.line1, snap.line2, snap.color);
        }
    }

    public void updateBatteryStatus(int pct, boolean charging, boolean full, float tempC) {
        if (pct < 0) return;
        long now = SystemClock.uptimeMillis();
        String line1;
        String line2;
        int hudColor;
        if (full || (charging && pct >= 100)) {
            batStartPct = -1;
            batStartMs = 0L;
            line1 = "100%";
            line2 = "已充满";
            hudColor = 0xFF34D399;
        } else if (charging) {
            batStartPct = -1;
            batStartMs = 0L;
            int remMins = Math.max(5, Math.round((100 - pct) * 1.4f));
            line1 = "充电 " + pct + "%";
            line2 = formatDuration(remMins);
            hudColor = 0xFF34D399;
        } else {
            if (batStartPct < 0 || pct > batStartPct) {
                batStartPct = pct;
                batStartMs = now;
            }
            float minsPerPct = 2.7f;
            int dropped = batStartPct - pct;
            long elapsedMs = now - batStartMs;
            if (dropped >= 2 && elapsedMs >= 180000L) {
                float observed = (elapsedMs / 60000f) / (float) dropped;
                if (observed < 0.6f) observed = 0.6f;
                if (observed > 12.0f) observed = 12.0f;
                minsPerPct = observed * 0.7f + minsPerPct * 0.3f;
            }
            int estMins = Math.max(1, Math.round(pct * minsPerPct));
            line1 = pct + "%";
            line2 = formatDuration(estMins);
            hudColor = pct <= 15 ? 0xFFF87171 : (pct <= 30 ? 0xFFFBBF24 : 0xFFCBD5E1);
        }
        controlPad.setBatteryHud(line1, line2, hudColor);
    }

    private static String formatDuration(int totalMins) {
        if (totalMins < 60) return totalMins + "分钟";
        int h = totalMins / 60;
        int m = totalMins % 60;
        if (m == 0) return h + "小时";
        return h + "小时" + m + "分钟";
    }

    public void refreshStatus() {
        controlPad.setSelectionHint(hub.pcHasSelection);
        leftSelector.invalidate();
    }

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
        private boolean padSwiped = false;
        private long padLastTapUpMs = 0L;
        private final Runnable padSingleTapRun = new Runnable() {
            @Override
            public void run() {
                padLastTapUpMs = 0L;
                executeCommand(leftPadSingleCode, false);
            }
        };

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
            try {
                drawMicPanelSafe(canvas);
            } catch (Throwable ignored) {}
        }

        private void drawMicPanelSafe(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (leftTouchpadMode) {
                cardRect.set(1.5f, 1.5f, w - 1.5f, h - 1.5f);
                fillPaint.setColor(0xFF0E1B2A);
                canvas.drawRoundRect(cardRect, 10f, 10f, fillPaint);
                borderPaint.setColor(0xFF38BDF8);
                canvas.drawRoundRect(cardRect, 10f, 10f, borderPaint);
                float cx = w * 0.5f;
                textPaint.setColor(0xFF38BDF8);
                textPaint.setTextSize(13f);
                canvas.drawText("左触摸板", cx, 22f, textPaint);

                float stepY = Math.max(18f, (h - 56f) / 4f);
                float y0 = 46f;
                textPaint.setTextSize(11.5f);
                textPaint.setColor(0xFF4ADE80);
                canvas.drawText("单:" + shortForCode(leftPadSingleCode), cx, y0, textPaint);
                textPaint.setColor(0xFFF87171);
                canvas.drawText("双:" + shortForCode(leftPadDoubleCode), cx, y0 + stepY, textPaint);
                textPaint.setColor(0xFF60A5FA);
                canvas.drawText("上:" + shortForCode(leftPadUpCode), cx, y0 + stepY * 2f, textPaint);
                textPaint.setColor(0xFFFBBF24);
                canvas.drawText("下:" + shortForCode(leftPadDownCode), cx, y0 + stepY * 3f, textPaint);
                textPaint.setTextSize(15f);

                hintPaint.setColor(0x9994A3B8);
                canvas.drawText("设置可改手势", cx, h - 8f, hintPaint);
                return;
            }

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

                borderPaint.setColor(selected ? 0xFFFDE047 : 0x44FFFFFF);
                canvas.drawRoundRect(cardRect, 8f, 8f, borderPaint);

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

            if (leftTouchpadMode) {
                try {
                    if (action == MotionEvent.ACTION_DOWN) {
                        downX = x;
                        downY = y;
                        padSwiped = false;
                        return true;
                    } else if (action == MotionEvent.ACTION_MOVE) {
                        if (!padSwiped) {
                            float dy = y - downY;
                            if (Math.abs(dy) >= 28f) {
                                padSwiped = true;
                                handler.removeCallbacks(padSingleTapRun);
                                padLastTapUpMs = 0L;
                                if (dy < 0f) {
                                    executeCommand(leftPadUpCode, false);
                                } else {
                                    executeCommand(leftPadDownCode, false);
                                }
                            }
                        }
                        return true;
                    } else if (action == MotionEvent.ACTION_UP) {
                        if (!padSwiped) {
                            long now = System.currentTimeMillis();
                            if (now - padLastTapUpMs <= 260L) {
                                handler.removeCallbacks(padSingleTapRun);
                                padLastTapUpMs = 0L;
                                executeCommand(leftPadDoubleCode, false);
                            } else {
                                padLastTapUpMs = now;
                                handler.removeCallbacks(padSingleTapRun);
                                handler.postDelayed(padSingleTapRun, 260L);
                            }
                        }
                        return true;
                    }
                } catch (Throwable ignored) {}
                return true;
            }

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
        private final Paint batPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint popupBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint popupBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint popupTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF popupRect = new RectF();
        private String actionPopupText = "";
        private final Runnable hidePopupRunnable = new Runnable() {
            @Override
            public void run() {
                actionPopupText = "";
                invalidate();
            }
        };

        void showActionPopup(String label) {
            if (label == null || label.length() == 0) return;
            actionPopupText = "✓ " + label;
            handler.removeCallbacks(hidePopupRunnable);
            handler.postDelayed(hidePopupRunnable, 1200L);
            invalidate();
        }
        private final RectF box = new RectF();
        private final Handler handler = new Handler(Looper.getMainLooper());

        private boolean scrollMode = true;
        private boolean hasSelection = false;
        private String batteryHudLine1 = "电量读取中...";
        private String batteryHudLine2 = "";
        private int batteryHudColor = 0xFFCBD5E1;
        private String rttHudText = "断线";
        private int rttHudColor = 0xFFEF4444;
        private final Paint rttPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable rttRefreshRunnable = new Runnable() {
            @Override
            public void run() {
                if (hub != null) {
                    boolean conn = hub.isConnected();
                    long ms = hub.getEffectiveRttMs();
                    String nextText;
                    int nextColor;
                    if (!conn) {
                        nextText = "断线";
                        nextColor = 0xFFEF4444;
                    } else if (ms <= 0L) {
                        nextText = "...ms";
                        nextColor = 0xFFFACC15;
                    } else {
                        nextText = ms + "ms";
                        if (ms < 40L) nextColor = 0xFF22C55E;
                        else if (ms <= 100L) nextColor = 0xFFFACC15;
                        else nextColor = 0xFFEF4444;
                    }
                    if (!nextText.equals(rttHudText) || nextColor != rttHudColor) {
                        rttHudText = nextText;
                        rttHudColor = nextColor;
                        invalidate();
                    }
                }
                handler.postDelayed(this, 2000L);
            }
        };

        private float downX = 0f;
        private float downY = 0f;
        private float lastX = 0f;
        private float lastY = 0f;
        private float scrollAccum = 0f;
        private boolean moved = false;
        private boolean longTriggered = false;
        private boolean padTouchSent = false;
        private long lastTapTime = 0L;
        private long lastDoubleTapTime = 0L;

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
                    lastDoubleTapTime = 0L;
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
            titlePaint.setTextSize(15f);
            titlePaint.setFakeBoldText(true);
            batPaint.setTextAlign(Paint.Align.RIGHT);
            popupBgPaint.setStyle(Paint.Style.FILL);
            popupBgPaint.setColor(0xE60F172A);
            popupBorderPaint.setStyle(Paint.Style.STROKE);
            popupBorderPaint.setStrokeWidth(2.4f);
            popupBorderPaint.setColor(0xFF38BDF8);
            popupTextPaint.setColor(0xFFF8FAFC);
            popupTextPaint.setFakeBoldText(true);
            popupTextPaint.setTextAlign(Paint.Align.CENTER);
            batPaint.setTextSize(16f);
            batPaint.setFakeBoldText(true);
            rttPaint.setTextAlign(Paint.Align.RIGHT);
            rttPaint.setTextSize(13f);
            rttPaint.setFakeBoldText(true);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            handler.removeCallbacks(rttRefreshRunnable);
            handler.post(rttRefreshRunnable);
        }

        @Override
        protected void onDetachedFromWindow() {
            handler.removeCallbacks(rttRefreshRunnable);
            super.onDetachedFromWindow();
        }

        void setScrollMode(boolean scroll) {
            this.scrollMode = scroll;
            invalidate();
        }

        void setSelectionHint(boolean hasSel) {
            this.hasSelection = hasSel;
            invalidate();
        }

        void setBatteryFontSize(float px) {
            batPaint.setTextSize(px);
            invalidate();
        }

        void setBatteryHud(String l1, String l2, int color) {
            this.batteryHudLine1 = l1;
            this.batteryHudLine2 = l2;
            this.batteryHudColor = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF111827);
            box.set(2f, 2f, getWidth() - 2f, getHeight() - 2f);
            borderPaint.setColor(hasSelection ? 0xFFF59E0B : 0xFF334155);
            canvas.drawRoundRect(box, 10f, 10f, borderPaint);

            int w = getWidth();
            int h = getHeight();

            // 1. Top-left gesture hints: 单击 / 双击 / 长按
            hintPaint.setTextAlign(Paint.Align.LEFT);
            hintPaint.setTextSize(11.5f);
            hintPaint.setColor(0xFF94A3B8);
            canvas.drawText("单击: " + shortForCode(singleTapCode), 10f, 20f, hintPaint);
            canvas.drawText("双击: " + shortForCode(doubleTapCode), 10f, 36f, hintPaint);
            canvas.drawText("长按: " + shortForCode(longPressCode), 10f, 52f, hintPaint);

            // 1.5 Top-right real-time 1s latency badge (left of ≡ dot: green <40ms, yellow 40~100ms, red >100ms/断线)
            rttPaint.setColor(rttHudColor);
            canvas.drawText(rttHudText, w - 48f, 26f, rttPaint);

            // 2. Upper-right compact battery ("20%" & "50分钟"), moved cleanly below ≡ menu dot
            batPaint.setTextAlign(Paint.Align.RIGHT);
            batPaint.setColor(batteryHudColor);
            float bsz = batPaint.getTextSize();
            float rightX = w - 10f;
            float batY1 = 58f + bsz * 0.6f;
            canvas.drawText(batteryHudLine1, rightX, batY1, batPaint);
            if (batteryHudLine2 != null && batteryHudLine2.length() > 0) {
                canvas.drawText(batteryHudLine2, rightX, batY1 + bsz + 5f, batPaint);
            }

            // 3. Floating Action Feedback Popup (shows for 1.2s on EVERY tap/slide/key action)
            if (actionPopupText != null && actionPopupText.length() > 0) {
                float cx = w * 0.5f;
                float cy = Math.max(108f, (h - voiceZoneHeight) * 0.56f);
                popupTextPaint.setTextSize(18f);
                float tw = popupTextPaint.measureText(actionPopupText);
                float pw = Math.max(92f, tw + 34f);
                float ph = 42f;
                popupRect.set(cx - pw * 0.5f, cy - ph * 0.5f, cx + pw * 0.5f, cy + ph * 0.5f);
                canvas.drawRoundRect(popupRect, 14f, 14f, popupBgPaint);
                canvas.drawRoundRect(popupRect, 14f, 14f, popupBorderPaint);
                canvas.drawText(actionPopupText, cx, cy + 6.5f, popupTextPaint);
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
                    lastDoubleTapTime = 0L;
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
                    if (lastDoubleTapTime > 0L && (now - lastDoubleTapTime) <= 1000L) {
                        lastDoubleTapTime = 0L;
                        lastTapTime = 0L;
                        handler.removeCallbacks(pendingSingleTap);
                        executeCommand("ENTER", false);
                    } else if (now - lastTapTime < 340L) {
                        lastTapTime = 0L;
                        lastDoubleTapTime = now;
                        handler.removeCallbacks(pendingSingleTap);
                        executeCommand(doubleTapCode, false);
                    } else {
                        lastDoubleTapTime = 0L;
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

    public void setLiveMicState(boolean active, String appName) {
        if (liveMicOverlay != null) {
            liveMicOverlay.setMicActive(active, appName);
        }
    }

    public void setLiveMicLevel(int level) {
        if (liveMicOverlay != null) {
            liveMicOverlay.setLevel(level);
        }
    }

    /**
     * Full-width Adjustable-Height Bottom Voice Control Zone:
     * - Drag top handle bar up/down to freely resize height (saved automatically)
     * - Standby: tap anywhere in zone to start live voice control
     * - Active (auto-triggered by PC Chrome/Gemini or manual tap): shows live 10-bar meter + Stop
     */
    private final class LiveMicOverlayView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barBgPaint = new Paint();
        private final Paint barGreenPaint = new Paint();
        private final Paint barCyanPaint = new Paint();
        private final Paint barAmberPaint = new Paint();
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeTxtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stopBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stopTxtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF panelRect = new RectF();
        private final RectF handleRect = new RectF();
        private final RectF gainBadgeRect = new RectF();
        private final RectF stopBtnRect = new RectF();
        private final RectF micHeadRect = new RectF();
        private final RectF micArcRect = new RectF();

        // Separate background hot-standby mic stream vs user Ctrl+Win dictation toggle
        private boolean micStreamLive = false;
        private boolean voiceDictating = false;
        private String appLabel = "语音收音";
        private int audioLevel = 0;

        // Pure integer 12-bar waveform (immune to Android 2.3.5 Dalvik JIT float+setColor SIGSEGV)
        private static final int WAVE_BARS = 12;
        private final int[] waveEnvPct = { 66, 74, 82, 90, 96, 100, 100, 96, 90, 82, 74, 66 };
        private final int[] waveIntHist = new int[WAVE_BARS];

        private boolean draggingResize = false;
        private boolean hitGainBadge = false;
        private boolean startedOnThisDown = false;
        private long voiceDownMs = 0L;
        private float dragStartRawY = 0f;
        private int dragStartHeight = 96;

        LiveMicOverlayView(Context context) {
            super(context);
            bgPaint.setStyle(Paint.Style.FILL);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2.2f);
            handlePaint.setStyle(Paint.Style.FILL);
            handlePaint.setColor(0xFF64748B);

            iconFillPaint.setStyle(Paint.Style.FILL);
            iconStrokePaint.setStyle(Paint.Style.STROKE);
            iconStrokePaint.setStrokeWidth(2.2f);
            iconStrokePaint.setStrokeCap(Paint.Cap.ROUND);
            haloPaint.setStyle(Paint.Style.FILL);

            titlePaint.setTextSize(14.0f);
            titlePaint.setFakeBoldText(true);

            subPaint.setColor(0xFF94A3B8);
            subPaint.setTextSize(10.5f);

            barBgPaint.setStyle(Paint.Style.FILL);
            barBgPaint.setColor(0xFF132A2E);
            barGreenPaint.setStyle(Paint.Style.FILL);
            barGreenPaint.setColor(0xFF10B981);
            barCyanPaint.setStyle(Paint.Style.FILL);
            barCyanPaint.setColor(0xFF22D3EE);
            barAmberPaint.setStyle(Paint.Style.FILL);
            barAmberPaint.setColor(0xFFF59E0B);

            badgeBgPaint.setStyle(Paint.Style.FILL);
            badgeBgPaint.setColor(0xCC1E293B);
            badgeTxtPaint.setColor(0xFF38BDF8);
            badgeTxtPaint.setTextSize(11f);
            badgeTxtPaint.setFakeBoldText(true);
            badgeTxtPaint.setTextAlign(Paint.Align.CENTER);

            stopBgPaint.setStyle(Paint.Style.FILL);
            stopBgPaint.setColor(0xFFDC2626);
            stopTxtPaint.setColor(0xFFFFFFFF);
            stopTxtPaint.setTextSize(12.5f);
            stopTxtPaint.setFakeBoldText(true);
            stopTxtPaint.setTextAlign(Paint.Align.CENTER);
        }

        boolean isMicActive() { return voiceDictating; }

        boolean toggleVoiceCtrlWin() {
            if (voiceDictating) {
                voiceDictating = false;
                hub.sendSpecialKey("VOICE_F6_STOP");
            } else {
                voiceDictating = true;
                hub.sendSpecialKey("VOICE_F6_START");
                if (!hub.isMicStreaming()) {
                    hub.sendMicStreamReq(true);
                }
            }
            invalidate();
            return voiceDictating;
        }

        void setMicActive(boolean active, String appName) {
            this.micStreamLive = active;
            if (appName != null && appName.length() > 0) {
                this.appLabel = appName;
            } else if (!active) {
                this.appLabel = "语音收音";
            }
            if (!active) {
                this.audioLevel = 0;
                for (int i = 0; i < WAVE_BARS; i++) waveIntHist[i] = 0;
            }
            invalidate();
        }

        void setLevel(int level) {
            int clamped = level < 0 ? 0 : (level > 100 ? 100 : level);
            if (!micStreamLive && clamped > 0) {
                micStreamLive = true;
            }
            if (!micStreamLive) return;
            this.audioLevel = (this.audioLevel + clamped * 4) / 5;
            if (!voiceDictating && !micStreamLive) return;
            for (int i = 0; i < WAVE_BARS - 1; i++) {
                waveIntHist[i] = (waveIntHist[i + 1] * 86) / 100;
            }
            int base = this.audioLevel < 6 ? 6 : this.audioLevel;
            waveIntHist[WAVE_BARS - 1] = base;
            invalidate();
        }

        private void drawMicIcon(Canvas canvas, float cx, float cy, float scale, boolean active) {
            int col = active ? 0xFF34D399 : 0xFF38BDF8;
            if (active) {
                float pulseR = (15f + (audioLevel * 0.10f)) * scale;
                haloPaint.setColor(0x3810B981);
                canvas.drawCircle(cx, cy, pulseR, haloPaint);
                haloPaint.setColor(0x2210B981);
                canvas.drawCircle(cx, cy, pulseR + 5f * scale, haloPaint);
            } else {
                haloPaint.setColor(0x2838BDF8);
                canvas.drawCircle(cx, cy, 14f * scale, haloPaint);
            }
            iconFillPaint.setColor(col);
            iconStrokePaint.setColor(col);
            float mw = 4.2f * scale;
            float mh = 7.2f * scale;
            micHeadRect.set(cx - mw, cy - mh - 2f * scale, cx + mw, cy + 2.2f * scale);
            canvas.drawRoundRect(micHeadRect, mw, mw, iconFillPaint);
            float aw = 7.2f * scale;
            micArcRect.set(cx - aw, cy - 4.2f * scale, cx + aw, cy + 5.6f * scale);
            canvas.drawArc(micArcRect, 0f, 180f, false, iconStrokePaint);
            canvas.drawLine(cx, cy + 5.6f * scale, cx, cy + 9.6f * scale, iconStrokePaint);
            canvas.drawLine(cx - 4.8f * scale, cy + 9.6f * scale, cx + 4.8f * scale, cy + 9.6f * scale, iconStrokePaint);
        }

        private void drawSingleWaveBar(Canvas canvas, int left, int topSlot, int right, int bottomSlot, int centerY, int maxH, int val) {
            canvas.drawRect(left, topSlot, right, bottomSlot, barBgPaint);
            int bh = (val * maxH) / 100;
            if (bh < 4) bh = 4;
            int half = bh >> 1;
            Paint p;
            if (val >= 72) p = barAmberPaint;
            else if (val >= 38) p = barCyanPaint;
            else p = barGreenPaint;
            canvas.drawRect(left, centerY - half, right, centerY + half, p);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            try {
                drawPanelSafe(canvas);
            } catch (Throwable ignored) {}
        }

        private void drawPanelSafe(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            panelRect.set(3f, 2f, w - 3f, h - 3f);
            bgPaint.setColor(voiceDictating ? 0xF2052721 : 0xE80C1728);
            borderPaint.setColor(voiceDictating ? 0xFF10B981 : (micStreamLive ? 0xFF1D4ED8 : 0xFF334155));
            canvas.drawRoundRect(panelRect, 14f, 14f, bgPaint);
            canvas.drawRoundRect(panelRect, 14f, 14f, borderPaint);

            if (!voiceZoneLocked) {
                float hw = 38f;
                handleRect.set((w - hw) * 0.5f, 7f, (w + hw) * 0.5f, 10.5f);
                handlePaint.setColor(draggingResize ? 0xFF38BDF8 : 0xFF64748B);
                canvas.drawRoundRect(handleRect, 2f, 2f, handlePaint);
            }

            float badgeW = 54f;
            float badgeH = 20f;
            gainBadgeRect.set(w - badgeW - 9f, 9f, w - 9f, 9f + badgeH);
            canvas.drawRoundRect(gainBadgeRect, 8f, 8f, badgeBgPaint);
            canvas.drawText("敏 " + (micGainLevel + 1) + "档", gainBadgeRect.centerX(), gainBadgeRect.centerY() + 3.8f, badgeTxtPaint);

            if (!voiceDictating) {
                float iconCx = 30f;
                float iconCy = h * 0.54f;
                drawMicIcon(canvas, iconCx, iconCy, 1.0f, false);

                titlePaint.setTextAlign(Paint.Align.LEFT);
                titlePaint.setColor(0xFF34D399);
                subPaint.setTextAlign(Paint.Align.LEFT);
                subPaint.setColor(micStreamLive ? 0xFF60A5FA : 0xFF94A3B8);
                float textX = 52f;
                canvas.drawText("语音控制 · 点击说话", textX, h * 0.50f, titlePaint);
                String sub = micStreamLive ? "F6 开关 · 麦常驻(已预录1秒)" : "快捷令 F6 · 点一下说/再点停";
                canvas.drawText(sub, textX, h * 0.50f + 16f, subPaint);
                return;
            }

            // Active Ctrl+Win dictation mode
            float iconCx = 27f;
            float iconCy = h * 0.34f + 4f;
            drawMicIcon(canvas, iconCx, iconCy, 0.95f, true);

            titlePaint.setTextAlign(Paint.Align.LEFT);
            titlePaint.setColor(0xFF34D399);
            canvas.drawText("语音输入中 (F6 · 再点停止)", 48f, iconCy + 2f, titlePaint);
            subPaint.setTextAlign(Paint.Align.LEFT);
            subPaint.setColor(0xFF6EE7B7);
            canvas.drawText("已补录前1秒 · 再点一次停止", 48f, iconCy + 16f, subPaint);

            float stopW = Math.min(54f, w * 0.25f);
            float stopH = 28f;
            float stopLeft = w - stopW - 9f;
            float stopTop = h - stopH - 9f;
            stopBtnRect.set(stopLeft, stopTop, stopLeft + stopW, stopTop + stopH);
            canvas.drawRoundRect(stopBtnRect, 9f, 9f, stopBgPaint);
            canvas.drawText("停止", stopBtnRect.centerX(), stopBtnRect.centerY() + 4.2f, stopTxtPaint);

            // 12-bar pure-integer waveform visualizer (Dalvik 2.3.5 JIT safe)
            int waveLeft = 12;
            int waveRight = (int) (stopLeft - 8f);
            int waveBottom = h - 9;
            int waveMaxH = Math.max(26, Math.min(54, (h * 52) / 100));
            int waveTop = waveBottom - waveMaxH;
            int waveCenterY = waveBottom - (waveMaxH >> 1);
            int availW = waveRight - waveLeft;
            if (availW > 36) {
                int gap = 3;
                int bw = (availW - gap * (WAVE_BARS - 1)) / WAVE_BARS;
                if (bw < 2) bw = 2;
                int step = bw + gap;
                for (int i = 0; i < WAVE_BARS; i++) {
                    int bx = waveLeft + i * step;
                    int val = (waveIntHist[i] * waveEnvPct[i]) / 100;
                    drawSingleWaveBar(canvas, bx, waveTop, bx + bw, waveBottom, waveCenterY, waveMaxH, val);
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int act = ev.getAction() & MotionEvent.ACTION_MASK;
            if (act == MotionEvent.ACTION_DOWN) {
                hitGainBadge = gainBadgeRect.contains(ev.getX(), ev.getY());
                if (hitGainBadge) {
                    draggingResize = false;
                    startedOnThisDown = false;
                    return true;
                }
                if (!voiceZoneLocked && ev.getY() <= 28f && ev.getX() < gainBadgeRect.left - 4f) {
                    draggingResize = true;
                    startedOnThisDown = false;
                    dragStartRawY = ev.getRawY();
                    dragStartHeight = getHeight();
                    invalidate();
                    return true;
                }
                draggingResize = false;
                if (!hub.isConnected()) {
                    Toast.makeText(ctx, "请先连上电脑端 PocketHubInput", Toast.LENGTH_SHORT).show();
                    startedOnThisDown = false;
                    return true;
                }
                voiceDownMs = SystemClock.uptimeMillis();
                // Pure F6 tap-twice toggle: 1st tap sends F6 (start), 2nd tap sends F6 (stop)
                if (!voiceDictating) {
                    voiceDictating = true;
                    startedOnThisDown = true;
                    vibrateMs(VIBE_MS[vibeLevel]);
                    hub.sendSpecialKey("VOICE_F6_START");
                    if (!hub.isMicStreaming()) hub.sendMicStreamReq(true);
                    controlPad.showActionPopup("已按 F6 · 开始说话");
                    invalidate();
                } else {
                    voiceDictating = false;
                    startedOnThisDown = false;
                    vibrateMs(VIBE_MS[vibeLevel]);
                    hub.sendSpecialKey("VOICE_F6_STOP");
                    controlPad.showActionPopup("已按 F6 · 停止说话");
                    invalidate();
                }
                return true;
            } else if (act == MotionEvent.ACTION_MOVE) {
                if (draggingResize && !voiceZoneLocked) {
                    int delta = Math.round(screenInverted180 ? (ev.getRawY() - dragStartRawY) : (dragStartRawY - ev.getRawY()));
                    applyVoiceZoneHeight(dragStartHeight + delta, false);
                }
                return true;
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                if (draggingResize) {
                    draggingResize = false;
                    prefs.edit().putInt("voice_zone_height", voiceZoneHeight).commit();
                    controlPad.showActionPopup("语音区 " + voiceZoneHeight + "px");
                    invalidate();
                    return true;
                }
                if (hitGainBadge) {
                    hitGainBadge = false;
                    if (act == MotionEvent.ACTION_UP) {
                        vibrateAction(false);
                        showMicGainPicker(false);
                    }
                    return true;
                }
                startedOnThisDown = false;
                return true;
            }
            return true;
        }
    }
}
