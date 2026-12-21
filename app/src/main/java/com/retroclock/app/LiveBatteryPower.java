package com.retroclock.app;

import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Locale;

/**
 * 实时功耗与预计剩余时间计算器（适配 Android 2.3.5 / 联想 A278t 1500mAh）
 * 每秒刷新一次：优先读取内核 sysfs 实时电流，若老内核无电流计则按电压+亮屏状态+实时掉电速率平滑估算。
 */
public final class LiveBatteryPower {
    private static final float DESIGN_CAPACITY_MAH = 1500f;
    private static final String[] SYSFS_CURRENT_PATHS = new String[] {
            "/sys/class/power_supply/battery/current_now",
            "/sys/class/power_supply/battery/batt_current",
            "/sys/class/power_supply/battery/current_avg",
            "/sys/class/power_supply/battery/BatteryAverageCurrent"
    };

    public static final class Snapshot {
        public final int pct;
        public final boolean charging;
        public final boolean full;
        public final float watts;
        public final String line1;
        public final String line2;
        public final String mediaText;
        public final int color;

        Snapshot(int pct, boolean charging, boolean full, float watts,
                 String line1, String line2, String mediaText, int color) {
            this.pct = pct;
            this.charging = charging;
            this.full = full;
            this.watts = watts;
            this.line1 = line1;
            this.line2 = line2;
            this.mediaText = mediaText;
            this.color = color;
        }
    }

    private static float smoothMa = -1f;
    private static int startPct = -1;
    private static long startMs = 0L;
    private static String workingSysfsPath = null;
    private static boolean sysfsProbed = false;

    private static long readSysfsCurrentRaw() {
        if (!sysfsProbed) {
            sysfsProbed = true;
            for (int i = 0; i < SYSFS_CURRENT_PATHS.length; i++) {
                File f = new File(SYSFS_CURRENT_PATHS[i]);
                if (f.exists() && f.canRead()) {
                    workingSysfsPath = SYSFS_CURRENT_PATHS[i];
                    break;
                }
            }
        }
        if (workingSysfsPath == null) return 0L;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(workingSysfsPath), 64);
            String line = br.readLine();
            if (line != null) {
                return Long.parseLong(line.trim());
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (br != null) br.close(); } catch (Throwable ignored) {}
        }
        return 0L;
    }

    private static float normalizeToMa(long raw) {
        long a = Math.abs(raw);
        if (a <= 0L) return 0f;
        if (a >= 15L && a < 10000L) return (float) a;
        if (a >= 10000L && a <= 10000000L) return a / 1000f;
        return 0f;
    }

    private static String formatDur(int totalMins) {
        if (totalMins < 1) totalMins = 1;
        if (totalMins < 60) return totalMins + "分";
        int h = totalMins / 60;
        int m = totalMins % 60;
        if (m == 0) return h + "小时";
        return h + "小时" + m + "分";
    }

    public static Snapshot sample(int pct, boolean charging, boolean full, int voltageMv, boolean screenDimmed) {
        if (pct < 0) pct = 50;
        if (voltageMv < 2500 || voltageMv > 6000) voltageMv = 3750;
        long now = SystemClock.uptimeMillis();

        float hwMa = normalizeToMa(readSysfsCurrentRaw());
        boolean hasHw = (hwMa >= 15f);

        if (full || (charging && pct >= 100)) {
            startPct = -1;
            startMs = 0L;
            return new Snapshot(100, true, true, 0f, "100%", "已充满", "100% · 已充满", 0xFF34D399);
        }

        if (charging) {
            startPct = -1;
            startMs = 0L;
            float ma = hasHw ? hwMa : 550f;
            smoothMa = (smoothMa <= 0f) ? ma : (smoothMa * 0.65f + ma * 0.35f);
            float watts = (smoothMa / 1000f) * (voltageMv / 1000f);
            float needMah = Math.max(15f, DESIGN_CAPACITY_MAH * ((100 - pct) / 100f));
            int mins = Math.max(2, Math.round((needMah / smoothMa) * 60f));
            String wStr = String.format(Locale.US, "%s%.2fW", hasHw ? "" : "~", watts);
            String dur = formatDur(mins);
            return new Snapshot(pct, true, false, watts,
                    "充电 " + pct + "%",
                    wStr + " · 约" + dur + "满",
                    "充电 " + pct + "% · " + wStr + " · 约" + dur + "满",
                    0xFF34D399);
        }

        if (startPct < 0 || pct > startPct) {
            startPct = pct;
            startMs = now;
        }

        float estMa;
        if (hasHw) {
            estMa = hwMa;
        } else {
            // Base estimate by live screen state (dimmed vs bright) + observed drop rate
            float baseMa = screenDimmed ? 170f : 340f;
            int dropped = startPct - pct;
            long elapsedMs = now - startMs;
            if (dropped >= 1 && elapsedMs >= 60000L) {
                float mahPerHr = (dropped * (DESIGN_CAPACITY_MAH / 100f)) / (elapsedMs / 3600000f);
                if (mahPerHr < 90f) mahPerHr = 90f;
                if (mahPerHr > 900f) mahPerHr = 900f;
                estMa = mahPerHr * 0.7f + baseMa * 0.3f;
            } else {
                estMa = baseMa;
            }
        }
        smoothMa = (smoothMa <= 0f) ? estMa : (smoothMa * 0.65f + estMa * 0.35f);
        float watts = (smoothMa / 1000f) * (voltageMv / 1000f);
        float remMah = DESIGN_CAPACITY_MAH * (pct / 100f);
        int mins = Math.max(1, Math.round((remMah / smoothMa) * 60f));
        String wStr = String.format(Locale.US, "%s%.2fW", hasHw ? "" : "~", watts);
        String dur = formatDur(mins);
        int color = pct <= 15 ? 0xFFF87171 : (pct <= 30 ? 0xFFFBBF24 : 0xFFCBD5E1);
        return new Snapshot(pct, false, false, watts,
                pct + "%",
                wStr + " · 剩" + dur,
                pct + "% · " + wStr + " · 剩" + dur,
                color);
    }
}
