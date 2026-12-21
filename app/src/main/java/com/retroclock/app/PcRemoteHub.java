package com.retroclock.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Java 7 / Android 2.3.5 (API 10) implementation of the PocketHubInput v1.9.0 protocol:
 * - Proactive UDP 18921 beacon every 2s + discovery responder + WifiManager.MulticastLock
 * - TCP 8099 control channel (mouse, scroll, IME diff, keys, 0.1s sel_state, lock_state, profile_pull/profile_data)
 * - TCP 8100 Sunflower real-time video stream (RGB_565 + cursor X/Y/shape + 1-byte ACK)
 */
public final class PcRemoteHub {
    public static final int TCP_PORT = 8099;
    public static final int STREAM_PORT = 8100;
    public static final int MIC_PORT = 8101;
    public static final int UDP_DISCOVERY_PORT = 18921;

    public interface StatusListener {
        void onRemoteStatusChanged();
    }

    public interface ProfileListener {
        void onProfileSynced(String decodedJson);
    }

    public interface FrameListener {
        void onNewFrame(Bitmap bmp, int curX, int curY, int curShape, int fps);
    }

    public interface ToolboxListener {
        void onPcStats(int cpuPct, int ramPct);
        void onClipPushed(String text);
    }

    public interface OtaStatusListener {
        void onOtaStatus(boolean ok, boolean hasUpdate, String latestName, boolean pushing, String msg);
    }

    public interface VoiceResultListener {
        void onVoiceResult(boolean ok, String text);
    }

    public interface MicStreamListener {
        void onMicStreamState(boolean active, String appName, String statusMsg);
        void onMicLevel(int level);
    }

    private static final class ClientSession {
        final Socket socket;
        final String remoteIp;
        final BufferedWriter writer;

        ClientSession(Socket s, String ip, BufferedWriter w) {
            this.socket = s;
            this.remoteIp = ip;
            this.writer = w;
        }
    }

    private final Context appContext;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<ClientSession> clients = new CopyOnWriteArrayList<ClientSession>();
    private final CopyOnWriteArrayList<StatusListener> statusListeners = new CopyOnWriteArrayList<StatusListener>();
    private final LinkedBlockingQueue<String> sendQueue = new LinkedBlockingQueue<String>(64);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable notifyStatusRunnable = new Runnable() {
        @Override
        public void run() {
            for (int i = 0; i < statusListeners.size(); i++) {
                try {
                    statusListeners.get(i).onRemoteStatusChanged();
                } catch (Throwable ignored) {}
            }
        }
    };

    private WifiManager.MulticastLock multicastLock;
    private ServerSocket ctrlServer;
    private ServerSocket streamServer;
    private DatagramSocket udpSocket;

    private final Object moveLock = new Object();
    private int pendingRelDx = 0;
    private int pendingRelDy = 0;
    private boolean hasPendingAbs = false;
    private float pendingAbsNx = 0.5f;
    private float pendingAbsNy = 0.5f;

    public volatile boolean pcHasSelection = false;
    public volatile boolean pcLockEnabled = true;
    public volatile String pcLockedTitle = "";
    public volatile boolean streamActive = false;
    public volatile String streamMode = "240p";
    public volatile int streamFps = 0;
    private volatile long lastRttMs = -1L;
    private volatile long lastPingSentMs = 0L;
    private volatile long lastPongRecvMs = 0L;

    public long getEffectiveRttMs() {
        if (clients.isEmpty()) return -1L;
        long sent = lastPingSentMs;
        long recv = lastPongRecvMs;
        long now = System.currentTimeMillis();
        if (sent > recv && (now - sent) >= 3000L) {
            long stalled = now - sent;
            return stalled > 9999L ? 9999L : stalled;
        }
        return lastRttMs;
    }

    private static long fastParseLong(String line, String key) {
        int idx = line.indexOf(key);
        if (idx < 0) return -1L;
        int p = idx + key.length();
        int n = line.length();
        while (p < n && (line.charAt(p) == ' ' || line.charAt(p) == ':')) p++;
        if (p >= n || line.charAt(p) < '0' || line.charAt(p) > '9') return -1L;
        long acc = 0L;
        while (p < n) {
            char ch = line.charAt(p);
            if (ch < '0' || ch > '9') break;
            acc = acc * 10L + (ch - '0');
            p++;
        }
        return acc;
    }

    private volatile FrameListener frameListener = null;
    private volatile ProfileListener profileListener = null;
    private volatile ToolboxListener toolboxListener = null;

    public void setToolboxListener(ToolboxListener listener) { this.toolboxListener = listener; }
    private volatile OtaStatusListener otaStatusListener = null;
    public void setOtaStatusListener(OtaStatusListener listener) { this.otaStatusListener = listener; }
    private volatile VoiceResultListener voiceResultListener = null;
    public void setVoiceResultListener(VoiceResultListener listener) { this.voiceResultListener = listener; }
    private volatile MicStreamListener micStreamListener = null;
    private volatile int latestMicLevel = 0;
    private final Runnable postMicLevelRunnable = new Runnable() {
        @Override
        public void run() {
            MicStreamListener ml = micStreamListener;
            if (ml != null) ml.onMicLevel(latestMicLevel);
        }
    };
    public void setMicStreamListener(MicStreamListener listener) { this.micStreamListener = listener; }
    private volatile boolean micStreamActive = false;
    private volatile float micGain = 2.4f;

    public void setMicGain(float gain) {
        if (gain < 0.8f) gain = 0.8f;
        if (gain > 5.0f) gain = 5.0f;
        this.micGain = gain;
    }

    public float getMicGain() {
        return this.micGain;
    }
    private volatile ServerSocket micServer = null;
    private volatile Socket activeMicClient = null;
    public boolean isMicStreaming() { return micStreamActive; }

    public PcRemoteHub(Context ctx) {
        this.appContext = ctx != null ? ctx.getApplicationContext() : null;
    }

    public void setFrameListener(FrameListener listener) {
        this.frameListener = listener;
    }

    public void setProfileListener(ProfileListener listener) {
        this.profileListener = listener;
    }

    public void addStatusListener(StatusListener listener) {
        if (listener != null && !statusListeners.contains(listener)) {
            statusListeners.add(listener);
        }
    }

    public void removeStatusListener(StatusListener listener) {
        statusListeners.remove(listener);
    }

    public boolean isConnected() {
        return !clients.isEmpty();
    }

    public String getConnectedPcIp() {
        if (clients.isEmpty()) return "";
        return clients.get(0).remoteIp;
    }

    private void notifyStatus() {
        mainHandler.removeCallbacks(notifyStatusRunnable);
        mainHandler.post(notifyStatusRunnable);
    }

    public static String getLocalIpAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface intf = interfaces.nextElement();
                String lname = intf.getName() == null ? "" : intf.getName().toLowerCase(Locale.US);
                if (lname.startsWith("lo") || lname.startsWith("tun") || lname.startsWith("ppp") || lname.startsWith("wg")) {
                    continue;
                }
                Enumeration<InetAddress> addrs = intf.getInetAddresses();
                while (addrs != null && addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        String ip = addr.getHostAddress();
                        if (ip == null || ip.startsWith("172.19.")) continue;
                        if (lname.startsWith("wlan") || ip.startsWith("192.168.")) return ip;
                        if (fallback == null) fallback = ip;
                    }
                }
            }
            return fallback != null ? fallback : "127.0.0.1";
        } catch (Throwable t) {
            return "127.0.0.1";
        }
    }

    public void start() {
        if (!running.compareAndSet(false, true)) return;

        try {
            if (appContext != null) {
                WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    multicastLock = wm.createMulticastLock("RetroRemoteUdp");
                    multicastLock.setReferenceCounted(false);
                    multicastLock.acquire();
                }
            }
        } catch (Throwable ignored) {}

        Thread ctrlThread = new Thread(new Runnable() {
            @Override
            public void run() { runControlServer(); }
        }, "RetroRemote-TCP");
        ctrlThread.setDaemon(true);
        ctrlThread.start();

        Thread udpThread = new Thread(new Runnable() {
            @Override
            public void run() { runUdpDiscovery(); }
        }, "RetroRemote-UDP");
        udpThread.setDaemon(true);
        udpThread.start();

        Thread beaconThread = new Thread(new Runnable() {
            @Override
            public void run() { runProactiveUdpBeacon(); }
        }, "RetroRemote-Beacon");
        beaconThread.setDaemon(true);
        beaconThread.start();

        Thread revThread = new Thread(new Runnable() {
            @Override
            public void run() { runReverseConnectLoop(); }
        }, "RetroRemote-RevConn");
        revThread.setDaemon(true);
        revThread.start();

        Thread hbThread = new Thread(new Runnable() {
            @Override
            public void run() { runHeartbeatLoop(); }
        }, "RetroRemote-HB");
        hbThread.setDaemon(true);
        hbThread.start();

        Thread moveThread = new Thread(new Runnable() {
            @Override
            public void run() { runMouseFlushLoop(); }
        }, "RetroRemote-Mouse");
        moveThread.setDaemon(true);
        try { moveThread.setPriority(Thread.NORM_PRIORITY); } catch (Throwable ignored) {}
        moveThread.start();

        Thread sendThread = new Thread(new Runnable() {
            @Override
            public void run() { runSendLoop(); }
        }, "RetroRemote-Send");
        sendThread.setDaemon(true);
        try { sendThread.setPriority(Thread.NORM_PRIORITY); } catch (Throwable ignored) {}
        sendThread.start();

        Thread micThread = new Thread(new Runnable() {
            @Override
            public void run() { runMicStreamServer(); }
        }, "RetroRemote-Mic");
        micThread.setDaemon(true);
        micThread.start();
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) return;
        synchronized (moveLock) { moveLock.notifyAll(); }
        streamActive = false;
        micStreamActive = false;
        try { if (activeMicClient != null) activeMicClient.close(); } catch (Throwable ignored) {}
        try { if (micServer != null) micServer.close(); } catch (Throwable ignored) {}
        try { if (multicastLock != null && multicastLock.isHeld()) multicastLock.release(); } catch (Throwable ignored) {}
        try { if (ctrlServer != null) ctrlServer.close(); } catch (Throwable ignored) {}
        try { if (streamServer != null) streamServer.close(); } catch (Throwable ignored) {}
        try { if (udpSocket != null) udpSocket.close(); } catch (Throwable ignored) {}
        for (int i = 0; i < clients.size(); i++) {
            try { clients.get(i).socket.close(); } catch (Throwable ignored) {}
        }
        clients.clear();
        sendQueue.clear();
        sendQueue.offer("__STOP__");
    }

    // Actively broadcast our IP every 2s when disconnected so PocketHubInput v1.9.0 connects immediately
    // even if Android 2.3.5 Wi-Fi driver drops incoming broadcast probes.
    private void runProactiveUdpBeacon() {
        DatagramSocket outSock = null;
        try {
            outSock = new DatagramSocket();
            outSock.setBroadcast(true);
            while (running.get()) {
                if (clients.isEmpty()) {
                    String ip = getLocalIpAddress();
                    if (!"127.0.0.1".equals(ip)) {
                        byte[] payload = ("POCKETHUB_INPUT_HOST|" + ip + "|" + TCP_PORT).getBytes("UTF-8");
                        try {
                            DatagramPacket p1 = new DatagramPacket(payload, payload.length,
                                    InetAddress.getByName("255.255.255.255"), UDP_DISCOVERY_PORT);
                            outSock.send(p1);
                        } catch (Throwable ignored) {}
                        int lastDot = ip.lastIndexOf('.');
                        if (lastDot > 0) {
                            String subBcast = ip.substring(0, lastDot) + ".255";
                            try {
                                DatagramPacket p2 = new DatagramPacket(payload, payload.length,
                                        InetAddress.getByName(subBcast), UDP_DISCOVERY_PORT);
                                outSock.send(p2);
                            } catch (Throwable ignored) {}
                        }
                    }
                }
                try { Thread.sleep(2000L); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (outSock != null) outSock.close(); } catch (Throwable ignored) {}
        }
    }

    private void runControlServer() {
        while (running.get()) {
            ServerSocket ss = null;
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(TCP_PORT));
                ctrlServer = ss;
                while (running.get()) {
                    Socket sock = null;
                    try {
                        sock = ss.accept();
                    } catch (Throwable t) {
                        break;
                    }
                    if (sock != null) {
                        handleNewControlClient(sock);
                    }
                }
            } catch (Throwable ignored) {
                try { Thread.sleep(1500L); } catch (Throwable ignored2) {}
            } finally {
                try { if (ss != null) ss.close(); } catch (Throwable ignored) {}
                if (ctrlServer == ss) ctrlServer = null;
            }
        }
    }

    private void handleNewControlClient(final Socket sock) {
        try {
            sock.setTcpNoDelay(true);
            try { sock.setTrafficClass(0x10); } catch (Throwable ignored) {}
            sock.setSoTimeout(15000);
            String ip = sock.getInetAddress() != null ? sock.getInetAddress().getHostAddress() : "PC";
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), "UTF-8"));
            // Close stale duplicate session from same IP to prevent socket/thread buildup
            for (ClientSession old : clients) {
                if (old != null && ip.equals(old.remoteIp)) {
                    if (clients.remove(old)) {
                        try { old.socket.close(); } catch (Throwable ignored) {}
                    }
                }
            }
            final ClientSession session = new ClientSession(sock, ip, writer);
            clients.add(session);
            notifyStatus();

            JSONObject hello = new JSONObject();
            hello.put("type", "hello");
            hello.put("device", Build.MODEL != null ? Build.MODEL : "Android2.3");
            hello.put("port", TCP_PORT);
            hello.put("legacy_ota", true);
            hello.put("verCode", 29);
            hello.put("httpPort", LanStatusServer.HTTP_PORT);
            sendLineToSession(session, hello.toString());

            // Auto-pull latest synced layout/config from PC (synced from main phone!)
            sendLineToSession(session, "{\"type\":\"profile_pull\",\"since\":0}");

            if (streamActive) {
                sendStreamCmd(true, streamMode);
            }

            Thread readerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BufferedReader reader = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
                        while (running.get() && !sock.isClosed()) {
                            String line = reader.readLine();
                            if (line == null) break;
                            if (line.indexOf("\"rtt_pong\"") >= 0) {
                                long ts = fastParseLong(line, "\"ts\"");
                                if (ts > 0L) {
                                    long nowMs = System.currentTimeMillis();
                                    long rtt = nowMs - ts;
                                    if (rtt < 1L) rtt = 1L;
                                    lastRttMs = rtt;
                                    lastPongRecvMs = nowMs;
                                }
                            } else if (line.indexOf("\"pc_hello\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    String pcIp = obj.optString("ip", "").trim();
                                    int rport = obj.optInt("rport", 8098);
                                    if (pcIp.length() > 0 && !"127.0.0.1".equals(pcIp) && appContext != null) {
                                        appContext.getSharedPreferences("retro_hub_prefs", Context.MODE_PRIVATE)
                                                .edit().putString("last_pc_ip", pcIp).putInt("last_pc_rport", rport).commit();
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"ping\"") >= 0) {
                                sendLineToSession(session, "{\"type\":\"pong\"}");
                            } else if (line.indexOf("\"sel_state\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    pcHasSelection = obj.optBoolean("has_sel", false);
                                    notifyStatus();
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"lock_state\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    pcLockEnabled = obj.optBoolean("enabled", true);
                                    pcLockedTitle = obj.optString("title", "");
                                    notifyStatus();
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"pc_stats\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    final int cpu = obj.optInt("cpu", 0);
                                    final int ram = obj.optInt("ram", 0);
                                    final ToolboxListener tl = toolboxListener;
                                    if (tl != null) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() { tl.onPcStats(cpu, ram); }
                                        });
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"mic_stream_cmd\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    final boolean active = obj.optBoolean("active", false);
                                    final String app = obj.optString("app", "");
                                    micStreamActive = active;
                                    if (!active) {
                                        try { if (activeMicClient != null) activeMicClient.close(); } catch (Throwable ignored) {}
                                    }
                                    final MicStreamListener ml = micStreamListener;
                                    if (ml != null) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() { ml.onMicStreamState(active, app, ""); }
                                        });
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"mic_stream_status\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    final boolean ok = obj.optBoolean("ok", true);
                                    final String msg = obj.optString("msg", "");
                                    if (!ok) {
                                        micStreamActive = false;
                                        try { if (activeMicClient != null) activeMicClient.close(); } catch (Throwable ignored) {}
                                        final MicStreamListener ml = micStreamListener;
                                        if (ml != null) {
                                            mainHandler.post(new Runnable() {
                                                @Override
                                                public void run() { ml.onMicStreamState(false, "", msg); }
                                            });
                                        }
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"voice_result\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    final boolean ok = obj.optBoolean("ok", false);
                                    final String txt = obj.optString("text", "");
                                    final VoiceResultListener vl = voiceResultListener;
                                    if (vl != null) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() { vl.onVoiceResult(ok, txt); }
                                        });
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"legacy_ota_status\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    final boolean ok = obj.optBoolean("ok", true);
                                    final boolean hasUpd = obj.optBoolean("hasUpdate", false);
                                    final String latestName = obj.optString("latestName", "");
                                    final boolean pushing = obj.optBoolean("pushing", false);
                                    final String msg = obj.optString("msg", "");
                                    final OtaStatusListener ol = otaStatusListener;
                                    if (ol != null) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() { ol.onOtaStatus(ok, hasUpd, latestName, pushing, msg); }
                                        });
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"clip_push\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    final String txt = obj.optString("text", "");
                                    final ToolboxListener tl = toolboxListener;
                                    if (tl != null && txt.length() > 0) {
                                        mainHandler.post(new Runnable() {
                                            @Override
                                            public void run() { tl.onClipPushed(txt); }
                                        });
                                    }
                                } catch (Throwable ignored) {}
                            } else if (line.indexOf("\"profile_data\"") >= 0) {
                                try {
                                    JSONObject obj = new JSONObject(line);
                                    String rawB64 = obj.optString("raw", "");
                                    if (rawB64.length() > 0) {
                                        byte[] bytes = Base64.decode(rawB64, Base64.DEFAULT);
                                        final String decoded = new String(bytes, "UTF-8");
                                        final ProfileListener pl = profileListener;
                                        if (pl != null) {
                                            mainHandler.post(new Runnable() {
                                                @Override
                                                public void run() { pl.onProfileSynced(decoded); }
                                            });
                                        }
                                    }
                                } catch (Throwable ignored) {}
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (clients.remove(session)) {
                            try { sock.close(); } catch (Throwable ignored) {}
                            if (clients.isEmpty()) {
                                pcHasSelection = false;
                                lastRttMs = -1L;
                                lastPingSentMs = 0L;
                                lastPongRecvMs = 0L;
                            }
                            notifyStatus();
                        }
                    }
                }
            }, "RetroRemote-Read-" + ip);
            readerThread.setDaemon(true);
            readerThread.start();
        } catch (Throwable t) {
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    private void runUdpDiscovery() {
        try {
            DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(UDP_DISCOVERY_PORT));
            udpSocket = ds;
            byte[] buf = new byte[256];
            while (running.get()) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    ds.receive(pkt);
                    String msg = new String(pkt.getData(), 0, pkt.getLength(), "UTF-8").trim();
                    if ("POCKETHUB_INPUT_DISCOVER".equals(msg)) {
                        String ip = getLocalIpAddress();
                        if (!"127.0.0.1".equals(ip)) {
                            byte[] resp = ("POCKETHUB_INPUT_HOST|" + ip + "|" + TCP_PORT).getBytes("UTF-8");
                            DatagramPacket out = new DatagramPacket(resp, resp.length, pkt.getAddress(), pkt.getPort());
                            ds.send(out);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void runHeartbeatLoop() {
        while (running.get()) {
            try { Thread.sleep(2500L); } catch (Throwable ignored) {}
            if (!running.get()) break;
            if (!clients.isEmpty()) {
                long now = System.currentTimeMillis();
                if (lastPingSentMs > lastPongRecvMs && (now - lastPingSentMs) >= 3000L) {
                    long stalled = now - lastPingSentMs;
                    lastRttMs = stalled > 9999L ? 9999L : stalled;
                }
                lastPingSentMs = now;
                broadcastLine("{\"type\":\"rtt_ping\",\"ts\":" + now + "}");
            }
        }
    }

    private void runReverseConnectLoop() {
        while (running.get()) {
            try { Thread.sleep(3000L); } catch (Throwable ignored) {}
            if (!running.get()) break;
            if (!clients.isEmpty() || appContext == null) continue;
            try {
                android.content.SharedPreferences sp = appContext.getSharedPreferences("retro_hub_prefs", Context.MODE_PRIVATE);
                String pcIp = sp.getString("last_pc_ip", "");
                int rport = sp.getInt("last_pc_rport", 8098);
                if (pcIp == null || pcIp.length() == 0 || "127.0.0.1".equals(pcIp)) continue;
                Socket sock = new Socket();
                boolean handedOff = false;
                try {
                    sock.connect(new InetSocketAddress(pcIp, rport), 1800);
                    if (clients.isEmpty()) {
                        handedOff = true;
                        handleNewControlClient(sock);
                    }
                } finally {
                    if (!handedOff) {
                        try { sock.close(); } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private void runMouseFlushLoop() {
        long lastFlushNs = 0L;
        final long frameNs = 20000000L; // 50Hz (20ms/帧) 给单核老机主线程留足喘息空间
        while (running.get()) {
            synchronized (moveLock) {
                while (running.get() && !hasPendingAbs && pendingRelDx == 0 && pendingRelDy == 0) {
                    try { moveLock.wait(2000L); } catch (Throwable ignored) {}
                }
            }
            if (!running.get()) break;
            long nowNs = System.nanoTime();
            long elapsedNs = nowNs - lastFlushNs;
            if (lastFlushNs != 0L && elapsedNs >= 0L && elapsedNs < frameNs) {
                long remNs = frameNs - elapsedNs;
                long sleepMs = remNs / 1000000L;
                int sleepExtraNs = (int) (remNs % 1000000L);
                try {
                    if (sleepMs > 0L || sleepExtraNs > 0) {
                        Thread.sleep(sleepMs, sleepExtraNs);
                    }
                } catch (Throwable ignored) {}
            }
            lastFlushNs = System.nanoTime();
            flushPendingMouseMove();
        }
    }

    public void flushPendingMouseMove() {
        if (clients.isEmpty()) return;
        int dx = 0;
        int dy = 0;
        boolean sendAbs = false;
        float nx = 0.5f;
        float ny = 0.5f;
        synchronized (moveLock) {
            if (hasPendingAbs) {
                sendAbs = true;
                nx = pendingAbsNx;
                ny = pendingAbsNy;
                hasPendingAbs = false;
                pendingRelDx = 0;
                pendingRelDy = 0;
            } else if (pendingRelDx != 0 || pendingRelDy != 0) {
                dx = pendingRelDx;
                dy = pendingRelDy;
                pendingRelDx = 0;
                pendingRelDy = 0;
            }
        }
        if (sendAbs) {
            broadcastLine(String.format(Locale.US, "{\"type\":\"mouse_move\",\"mode\":\"abs\",\"nx\":%.4f,\"ny\":%.4f}", nx, ny));
        } else if (dx != 0 || dy != 0) {
            broadcastLine("{\"type\":\"mouse_move\",\"mode\":\"rel\",\"dx\":" + dx + ",\"dy\":" + dy + "}");
        }
    }

    private void runSendLoop() {
        while (running.get()) {
            try {
                String line = sendQueue.take();
                if (!running.get() || "__STOP__".equals(line)) break;
                for (ClientSession s : clients) {
                    if (s == null) continue;
                    try {
                        synchronized (s.writer) {
                            s.writer.write(line);
                            s.writer.write("\n");
                            s.writer.flush();
                        }
                    } catch (Throwable t) {
                        if (clients.remove(s)) {
                            try { s.socket.close(); } catch (Throwable ignored) {}
                            notifyStatus();
                        }
                    }
                }
            } catch (InterruptedException ie) {
                break;
            } catch (Throwable ignored) {}
        }
    }

    private void sendLineToSession(final ClientSession session, final String line) {
        if (session == null || line == null || !running.get()) return;
        if (!sendQueue.offer(line)) {
            sendQueue.poll();
            sendQueue.offer(line);
        }
    }

    public void broadcastLine(final String line) {
        if (clients.isEmpty() || !running.get() || line == null) return;
        if (!sendQueue.offer(line)) {
            sendQueue.poll();
            sendQueue.offer(line);
        }
    }

    public void queueMouseMoveRel(int dx, int dy) {
        synchronized (moveLock) {
            pendingRelDx += dx;
            pendingRelDy += dy;
            moveLock.notifyAll();
        }
    }

    public void queueMouseMoveAbs(float nx, float ny) {
        if (nx < 0f) nx = 0f;
        if (nx > 1f) nx = 1f;
        if (ny < 0f) ny = 0f;
        if (ny > 1f) ny = 1f;
        synchronized (moveLock) {
            hasPendingAbs = true;
            pendingAbsNx = nx;
            pendingAbsNy = ny;
            moveLock.notifyAll();
        }
    }

    public void sendMouseBtn(String btn, String action) {
        flushPendingMouseMove();
        broadcastLine("{\"type\":\"mouse_btn\",\"btn\":\"" + btn + "\",\"action\":\"" + action + "\"}");
    }

    public void sendScroll(int dy, boolean activate) {
        broadcastLine("{\"type\":\"scroll\",\"dy\":" + dy + ",\"activate\":" + activate + "}");
    }

    public void sendPadTouch(boolean active) {
        broadcastLine("{\"type\":\"pad_touch\",\"active\":" + active + "}");
    }

    public void sendSpecialKey(String code) {
        broadcastLine("{\"type\":\"key\",\"code\":\"" + code + "\"}");
    }

    public void sendLockCmd(String action) {
        broadcastLine("{\"type\":\"lock_cmd\",\"action\":\"" + action + "\"}");
    }

    public void sendSysCmd(String cmd) {
        broadcastLine("{\"type\":\"sys_cmd\",\"cmd\":\"" + cmd + "\"}");
    }

    public void requestOtaCheck(boolean autoPush) {
        broadcastLine("{\"type\":\"legacy_ota_check\",\"verCode\":29,\"httpPort\":" + LanStatusServer.HTTP_PORT + ",\"push\":" + autoPush + "}");
    }

    public void requestProfileSync() {
        broadcastLine("{\"type\":\"profile_pull\",\"since\":0}");
    }

    public void sendMicStreamReq(boolean active) {
        if (!active) {
            micStreamActive = false;
            try { if (activeMicClient != null) activeMicClient.close(); } catch (Throwable ignored) {}
            final MicStreamListener ml = micStreamListener;
            if (ml != null) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() { ml.onMicStreamState(false, "", ""); }
                });
            }
        }
        broadcastLine("{\"type\":\"mic_stream_req\",\"active\":" + (active ? "true" : "false") + "}");
    }

    private void runMicStreamServer() {
        while (running.get()) {
            try {
                micServer = new ServerSocket();
                micServer.setReuseAddress(true);
                micServer.bind(new InetSocketAddress(MIC_PORT));
                while (running.get()) {
                    Socket s = micServer.accept();
                    try {
                        s.setTcpNoDelay(true);
                        s.setSoTimeout(4000);
                        activeMicClient = s;
                        streamAudioToPc(s);
                    } catch (Throwable ignored) {
                    } finally {
                        if (activeMicClient == s) activeMicClient = null;
                        try { s.close(); } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {
                try { Thread.sleep(1000); } catch (InterruptedException ignored2) {}
            } finally {
                try { if (micServer != null) micServer.close(); } catch (Throwable ignored) {}
                micServer = null;
            }
        }
    }

    private void streamAudioToPc(Socket sock) {
        try { Thread.currentThread().setPriority(Thread.NORM_PRIORITY - 1); } catch (Throwable ignored) {}
        micStreamActive = true;
        AudioRecord ar = null;
        try {
            int sampleRate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) {
                sampleRate = 8000;
                minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            }
            if (minBuf <= 0) minBuf = 2048;
            ar = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 4096));
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                try { ar.release(); } catch (Throwable ignored) {}
                sampleRate = 8000;
                minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (minBuf <= 0) minBuf = 2048;
                ar = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 4096));
            }
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                try { ar.release(); } catch (Throwable ignored) {}
                ar = new AudioRecord(MediaRecorder.AudioSource.DEFAULT, sampleRate,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 4096));
            }
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) return;

            OutputStream out = sock.getOutputStream();
            byte[] rateHdr = new byte[4];
            rateHdr[0] = (byte) (sampleRate & 0xFF);
            rateHdr[1] = (byte) ((sampleRate >> 8) & 0xFF);
            rateHdr[2] = (byte) ((sampleRate >> 16) & 0xFF);
            rateHdr[3] = (byte) ((sampleRate >> 24) & 0xFF);
            out.write(rateHdr);
            out.flush();

            ar.startRecording();
            final MicStreamListener startMl = micStreamListener;
            if (startMl != null) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() { startMl.onMicStreamState(true, "实时收音", ""); }
                });
            }
            int chunkSamples = (sampleRate == 16000) ? 640 : 320; // 40ms low-latency frame
            short[] sBuf = new short[chunkSamples];
            byte[] bBuf = new byte[chunkSamples * 2];
            long lastLevelPost = 0L;

            while (running.get() && micStreamActive && !sock.isClosed()) {
                int read = ar.read(sBuf, 0, sBuf.length);
                if (read <= 0) continue;
                long sumSq = 0L;
                int gainQ8 = Math.round(micGain * 256f);
                if (gainQ8 < 64) gainQ8 = 64;
                for (int i = 0; i < read; i++) {
                    int v = (sBuf[i] * gainQ8) >> 8;
                    if (v > 26000) v = 26000 + ((v - 26000) >> 2);
                    else if (v < -26000) v = -26000 + ((v + 26000) >> 2);
                    if (v > 32767) v = 32767;
                    else if (v < -32768) v = -32768;
                    bBuf[i * 2] = (byte) (v & 0xFF);
                    bBuf[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
                    sumSq += (long) v * (long) v;
                }
                out.write(bBuf, 0, read * 2);

                long now = System.currentTimeMillis();
                if (now - lastLevelPost >= 110L) {
                    lastLevelPost = now;
                    long meanSq = sumSq / Math.max(1, read);
                    int rmsInt = (int) Math.sqrt((double) meanSq);
                    int lvl = (rmsInt <= 25) ? 0 : (int) (Math.sqrt((double) rmsInt) * 3.8);
                    if (lvl > 100) lvl = 100;
                    if (lvl < 0) lvl = 0;
                    latestMicLevel = lvl;
                    if (micStreamListener != null) {
                        mainHandler.removeCallbacks(postMicLevelRunnable);
                        mainHandler.post(postMicLevelRunnable);
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (ar != null) {
                try { ar.stop(); } catch (Throwable ignored) {}
                try { ar.release(); } catch (Throwable ignored) {}
            }
            final MicStreamListener ml = micStreamListener;
            if (ml != null) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() { ml.onMicLevel(0); }
                });
            }
        }
    }

    public void sendVoiceWav(byte[] wavBytes) {
        if (wavBytes == null || wavBytes.length < 44) return;
        try {
            String b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP);
            broadcastLine("{\"type\":\"voice_wav\",\"b64\":\"" + b64 + "\"}");
        } catch (Throwable ignored) {}
    }

    public void sendPasteText(String text) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "paste_text");
            obj.put("text", text == null ? "" : text);
            broadcastLine(obj.toString());
        } catch (Throwable ignored) {}
    }

    public void sendDiff(int del, String ins) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "diff");
            obj.put("del", del);
            obj.put("ins", ins == null ? "" : ins);
            broadcastLine(obj.toString());
        } catch (Throwable ignored) {}
    }

    public void sendStreamCmd(boolean active, String mode) {
        this.streamActive = active;
        if (mode != null && mode.length() > 0) {
            this.streamMode = mode;
        }
        broadcastLine("{\"type\":\"stream_cmd\",\"active\":" + active + ",\"mode\":\"" + this.streamMode + "\"}");
    }

    private void runStreamServer() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(STREAM_PORT));
            streamServer = ss;
            while (running.get()) {
                Socket sock = null;
                try {
                    sock = ss.accept();
                } catch (Throwable t) {
                    break;
                }
                if (sock != null) {
                    handleStreamSocket(sock);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleStreamSocket(final Socket sock) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    sock.setTcpNoDelay(true);
            try { sock.setTrafficClass(0x10); } catch (Throwable ignored) {}
                    sock.setReceiveBufferSize(131072);
                    sock.setSoTimeout(8000);
                    DataInputStream dis = new DataInputStream(sock.getInputStream());
                    OutputStream os = sock.getOutputStream();

                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inPreferredConfig = Bitmap.Config.RGB_565;
                    opts.inPurgeable = true;
                    opts.inInputShareable = true;

                    byte[] payload = new byte[65536];
                    int frameCount = 0;
                    long fpsWindowStart = System.currentTimeMillis();

                    while (running.get() && !sock.isClosed()) {
                        int jpegLen = dis.readInt();
                        int fw = dis.readUnsignedShort();
                        int fh = dis.readUnsignedShort();
                        int encX = dis.readUnsignedShort();
                        int encY = dis.readUnsignedShort();
                        if (jpegLen <= 0 || jpegLen > 2 * 1024 * 1024 || fw <= 0 || fh <= 0) {
                            break;
                        }
                        if (payload.length < jpegLen) {
                            payload = new byte[jpegLen + 8192];
                        }
                        dis.readFully(payload, 0, jpegLen);
                        os.write(1);
                        os.flush();

                        if (!streamActive) {
                            continue;
                        }

                        int curX = encX & 0x3FFF;
                        int curY = encY & 0x3FFF;
                        int shape = ((encX >> 14) & 3) | (((encY >> 14) & 3) << 2);

                        Bitmap bmp = null;
                        try {
                            bmp = BitmapFactory.decodeByteArray(payload, 0, jpegLen, opts);
                        } catch (OutOfMemoryError oom) {
                            System.gc();
                        }

                        if (bmp != null) {
                            frameCount++;
                            long now = System.currentTimeMillis();
                            if (now - fpsWindowStart >= 1000L) {
                                streamFps = (int) (frameCount * 1000L / Math.max(1L, now - fpsWindowStart));
                                frameCount = 0;
                                fpsWindowStart = now;
                            }
                            FrameListener fl = frameListener;
                            if (fl != null) {
                                fl.onNewFrame(bmp, curX, curY, shape, streamFps);
                            } else {
                                bmp.recycle();
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    streamFps = 0;
                    try { sock.close(); } catch (Throwable ignored) {}
                }
            }
        }, "RetroRemote-StreamIn");
        t.setDaemon(true);
        t.start();
    }
}
