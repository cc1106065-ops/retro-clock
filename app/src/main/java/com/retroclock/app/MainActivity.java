package com.retroclock.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {

    private static final String PREFS = "retro_clock_prefs";
    private static final String KEY_THEME = "theme";
    private static final String KEY_BRIGHTNESS = "brightness";
    private static final String KEY_POLL_URL = "poll_url";
    private static final int SERVER_PORT = 8765;

    private static final int[] PRESETS = new int[]{5, 10, 15, 25, 45};

    private FlipClockView clockView;
    private Handler handler;
    private LanStatusServer lanServer;

    private int presetIdx = 1; // default 10 min
    private int remainSeconds = 600;
    private boolean timerRunning = false;
    private boolean timerFinished = false;
    private float currentBrightness = 0.65f;
    private String pollUrl = "";

    private float touchStartX = 0f;
    private float touchStartY = 0f;
    private float startBrightness = 0.65f;
    private boolean isDraggingBrightness = false;

    private volatile boolean pollActive = false;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (clockView != null) {
                clockView.updateClockNow();
                if (timerRunning) {
                    if (remainSeconds > 0) {
                        remainSeconds--;
                        clockView.updateTimerDisplay(remainSeconds, true, false, PRESETS[presetIdx]);
                        if (remainSeconds == 0) {
                            timerRunning = false;
                            timerFinished = true;
                            clockView.updateTimerDisplay(0, false, true, PRESETS[presetIdx]);
                            playGentleChime();
                        }
                    }
                }
            }
            if (handler != null) {
                handler.postDelayed(this, 1000L);
            }
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || clockView == null) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            int pct = scale > 0 ? (level * 100 / scale) : level;
            boolean charging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL);
            String tempStr = tempTenths > 0 ? (" " + (tempTenths / 10) + "." + (tempTenths % 10) + "°C") : "";
            clockView.setBatteryLine((charging ? "⚡" : "") + pct + "%" + tempStr);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int savedTheme = sp.getInt(KEY_THEME, FlipClockView.THEME_DARK);
        currentBrightness = sp.getFloat(KEY_BRIGHTNESS, 0.65f);
        pollUrl = sp.getString(KEY_POLL_URL, "");

        clockView = new FlipClockView(this);
        clockView.setTheme(savedTheme);
        setContentView(clockView);

        applyBrightness(currentBrightness);

        clockView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getAction();
                if (action == MotionEvent.ACTION_DOWN) {
                    touchStartX = event.getX();
                    touchStartY = event.getY();
                    startBrightness = currentBrightness;
                    isDraggingBrightness = false;
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float dy = touchStartY - event.getY();
                    float dx = Math.abs(event.getX() - touchStartX);
                    if (Math.abs(dy) > 22f && Math.abs(dy) > dx) {
                        isDraggingBrightness = true;
                        float delta = dy / (float) Math.max(200, v.getHeight());
                        float nextB = startBrightness + delta;
                        if (nextB < 0.02f) nextB = 0.02f;
                        if (nextB > 1.0f) nextB = 1.0f;
                        currentBrightness = nextB;
                        applyBrightness(currentBrightness);
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_UP) {
                    if (isDraggingBrightness) {
                        savePrefs();
                        int pct = Math.round(currentBrightness * 100f);
                        Toast.makeText(MainActivity.this, "屏幕亮度 " + pct + "%", Toast.LENGTH_SHORT).show();
                    } else {
                        handleTap(event.getX(), event.getY());
                    }
                    return true;
                }
                return false;
            }
        });

        handler = new Handler();
        startLanServer();
        refreshIpHint();
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        refreshIpHint();
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
        startOptionalPoller();
    }

    @Override
    protected void onPause() {
        super.onPause();
        pollActive = false;
        handler.removeCallbacks(tickRunnable);
        try {
            unregisterReceiver(batteryReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pollActive = false;
        if (lanServer != null) {
            lanServer.stop();
        }
    }

    private void handleTap(float x, float y) {
        int btn = clockView.hitTestButton(x, y);
        if (btn == 1) {
            // Switch clock / timer
            if (clockView.getMode() == FlipClockView.MODE_CLOCK) {
                clockView.setMode(FlipClockView.MODE_TIMER);
                clockView.updateTimerDisplay(remainSeconds, timerRunning, timerFinished, PRESETS[presetIdx]);
            } else {
                clockView.setMode(FlipClockView.MODE_CLOCK);
                clockView.updateClockNow();
            }
        } else if (btn == 2) {
            if (clockView.getMode() == FlipClockView.MODE_CLOCK) {
                // Quick start 10-min meditation
                presetIdx = 1;
                remainSeconds = PRESETS[presetIdx] * 60;
                timerRunning = true;
                timerFinished = false;
                clockView.setMode(FlipClockView.MODE_TIMER);
                clockView.updateTimerDisplay(remainSeconds, true, false, PRESETS[presetIdx]);
                Toast.makeText(this, "开始 10 分钟冥想计时", Toast.LENGTH_SHORT).show();
            } else {
                if (timerFinished) {
                    remainSeconds = PRESETS[presetIdx] * 60;
                    timerFinished = false;
                    timerRunning = false;
                } else {
                    timerRunning = !timerRunning;
                }
                clockView.updateTimerDisplay(remainSeconds, timerRunning, timerFinished, PRESETS[presetIdx]);
            }
        } else if (btn == 3) {
            if (clockView.getMode() == FlipClockView.MODE_CLOCK) {
                int nextTheme = (clockView.getThemeId() + 1) % 4;
                clockView.setTheme(nextTheme);
                savePrefs();
            } else {
                presetIdx = (presetIdx + 1) % PRESETS.length;
                timerRunning = false;
                timerFinished = false;
                remainSeconds = PRESETS[presetIdx] * 60;
                clockView.updateTimerDisplay(remainSeconds, false, false, PRESETS[presetIdx]);
            }
        } else if (btn == 4) {
            showSettingsDialog();
        }
    }

    private void showSettingsDialog() {
        String ip = getWifiIp();
        String urlText = ip.length() > 0 ? ("http://" + ip + ":" + SERVER_PORT) : "未连接 Wi-Fi";

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (14 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        TextView info = new TextView(this);
        info.setText("本机局域网遥控地址：\n" + urlText
                + "\n（同 Wi-Fi 下电脑/主力机浏览器打开即可推送文字或远程计时）\n\n"
                + "操作提示：屏幕上下滑动可调亮度。\n\n"
                + "可选：自动拉取局域网 JSON 地址（每5秒）：");
        layout.addView(info);

        final EditText input = new EditText(this);
        input.setHint("http://192.168.1.100:8080/status");
        input.setText(pollUrl);
        layout.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("极简翻页钟 · 副屏设置")
                .setView(layout)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        pollUrl = input.getText().toString().trim();
                        savePrefs();
                        startOptionalPoller();
                        Toast.makeText(MainActivity.this, "已保存设置", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("换主题", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int nextTheme = (clockView.getThemeId() + 1) % 4;
                        clockView.setTheme(nextTheme);
                        savePrefs();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void startLanServer() {
        lanServer = new LanStatusServer(SERVER_PORT, new LanStatusServer.Callback() {
            @Override
            public void onRemoteStatus(final String title, final String sub) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (clockView != null) {
                            clockView.setLanStatus(title, sub);
                        }
                    }
                });
            }

            @Override
            public void onRemoteTimer(final int minutes, final String action) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (clockView == null) return;
                        if ("stop".equals(action)) {
                            timerRunning = false;
                            timerFinished = false;
                            clockView.setMode(FlipClockView.MODE_CLOCK);
                            clockView.updateClockNow();
                        } else {
                            int m = minutes > 0 ? minutes : 10;
                            remainSeconds = m * 60;
                            timerRunning = true;
                            timerFinished = false;
                            clockView.setMode(FlipClockView.MODE_TIMER);
                            clockView.updateTimerDisplay(remainSeconds, true, false, m);
                        }
                    }
                });
            }

            @Override
            public void onRemoteTheme(final int theme) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (clockView != null) {
                            clockView.setTheme(theme);
                            savePrefs();
                        }
                    }
                });
            }

            @Override
            public String onGetCurrentStatusJson() {
                return "{\"mode\":" + (clockView != null ? clockView.getMode() : 0)
                        + ",\"timerRunning\":" + timerRunning
                        + ",\"remainSeconds\":" + remainSeconds + "}";
            }
        });
        lanServer.start();
    }

    private void startOptionalPoller() {
        pollActive = false;
        if (pollUrl == null || pollUrl.length() == 0) return;
        pollActive = true;
        final String target = pollUrl;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (pollActive && target.equals(pollUrl)) {
                    try {
                        URL url = new URL(target);
                        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                        conn.setConnectTimeout(2500);
                        conn.setReadTimeout(2500);
                        conn.setRequestMethod("GET");
                        if (conn.getResponseCode() == 200) {
                            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = br.readLine()) != null) {
                                sb.append(line);
                            }
                            br.close();
                            JSONObject obj = new JSONObject(sb.toString());
                            final String title = obj.optString("title", "");
                            final String sub = obj.optString("sub", "");
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (clockView != null && title.length() > 0) {
                                        clockView.setLanStatus(title, sub);
                                    }
                                }
                            });
                        }
                        conn.disconnect();
                    } catch (Exception ignored) {
                    }
                    try {
                        Thread.sleep(5000L);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private void playGentleChime() {
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            Ringtone r = RingtoneManager.getRingtone(getApplicationContext(), uri);
            if (r != null) {
                r.play();
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 600);
        } catch (Exception ignored) {
        }
    }

    private void applyBrightness(float b) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = b;
        getWindow().setAttributes(lp);
    }

    private void savePrefs() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        sp.edit()
                .putInt(KEY_THEME, clockView != null ? clockView.getThemeId() : 0)
                .putFloat(KEY_BRIGHTNESS, currentBrightness)
                .putString(KEY_POLL_URL, pollUrl)
                .commit();
    }

    private void refreshIpHint() {
        String ip = getWifiIp();
        if (clockView != null) {
            if (ip.length() > 0) {
                clockView.setIpHint("http://" + ip + ":" + SERVER_PORT);
            } else {
                clockView.setIpHint("");
            }
        }
    }

    private String getWifiIp() {
        try {
            WifiManager wm = (WifiManager) getSystemService(WIFI_SERVICE);
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null) {
                    int ip = info.getIpAddress();
                    if (ip != 0) {
                        return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "."
                                + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}
