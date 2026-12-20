package com.retroclock.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Lightweight Android 2.3.5 (API 10) TCP/UDP client for Xiaomi Pad Root PadMouse daemon.
 * - UDP discovery on port 18929 ("POCKETHUB_PAD_DISCOVER" -> "POCKETHUB_PAD_HOST|8109")
 * - TCP control on port 8109 with token auth ("AUTH POCKETHUB_PAD_SECRET_2026" -> "OK")
 * - Bounded queue (64) so legacy SC8810 never OOMs or queues stale lag
 */
public final class TabletMouseClient {
    public static final int TCP_PORT = 8109;
    public static final int UDP_PORT = 18929;
    public static final String AUTH_TOKEN = "POCKETHUB_PAD_SECRET_2026";
    private static final String PREFS_NAME = "retro_pad_mouse";
    private static final String KEY_LAST_IP = "last_pad_ip";

    public interface StatusListener {
        void onStatusChanged(boolean connected, String ip, String statusText);
    }

    private final Context appCtx;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<String> sendQueue = new LinkedBlockingQueue<String>(64);

    private volatile boolean running = false;
    private volatile boolean connected = false;
    private volatile String currentIp = "";
    private volatile String manualIp = "";
    private volatile Socket activeSocket = null;
    private volatile StatusListener listener = null;

    private Thread workerThread = null;
    private Thread discoveryThread = null;

    public TabletMouseClient(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.manualIp = prefs.getString(KEY_LAST_IP, "");
    }

    public void setStatusListener(StatusListener l) {
        this.listener = l;
    }

    public boolean isConnected() {
        return connected;
    }

    public String getCurrentIp() {
        return currentIp;
    }

    public String getSavedIp() {
        SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_LAST_IP, "");
    }

    public void setManualIp(String ip) {
        String clean = (ip == null) ? "" : ip.trim();
        manualIp = clean;
        SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_LAST_IP, clean).commit();
        closeSocketQuietly();
    }

    public void start() {
        if (running) return;
        running = true;
        sendQueue.clear();
        notifyStatus(false, "", "正在搜索小米平板...");

        discoveryThread = new Thread(new Runnable() {
            @Override
            public void run() {
                discoveryLoop();
            }
        }, "PadMouseDiscover");
        discoveryThread.setDaemon(true);
        discoveryThread.start();

        workerThread = new Thread(new Runnable() {
            @Override
            public void run() {
                connectionLoop();
            }
        }, "PadMouseTcp");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    public void stop() {
        running = false;
        connected = false;
        sendQueue.clear();
        closeSocketQuietly();
        if (workerThread != null) {
            workerThread.interrupt();
            workerThread = null;
        }
        if (discoveryThread != null) {
            discoveryThread.interrupt();
            discoveryThread = null;
        }
    }

    public void sendMove(int dx, int dy) {
        if (!connected || (dx == 0 && dy == 0)) return;
        enqueue("M " + dx + " " + dy + "\n");
    }

    public void sendWheel(int delta) {
        if (!connected || delta == 0) return;
        enqueue("W " + delta + "\n");
    }

    public void sendLeftClick() {
        if (!connected) return;
        enqueue("C L\n");
    }

    public void sendRightClick() {
        if (!connected) return;
        enqueue("C R\n");
    }

    public void sendDoubleClick() {
        if (!connected) return;
        enqueue("C D\n");
    }

    private void enqueue(String cmd) {
        if (!sendQueue.offer(cmd)) {
            sendQueue.poll();
            sendQueue.offer(cmd);
        }
    }

    private void closeSocketQuietly() {
        Socket s = activeSocket;
        activeSocket = null;
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    private void notifyStatus(final boolean ok, final String ip, final String text) {
        connected = ok;
        currentIp = ip;
        final StatusListener l = listener;
        if (l != null) {
            uiHandler.post(new Runnable() {
                @Override
                public void run() {
                    l.onStatusChanged(ok, ip, text);
                }
            });
        }
    }

    private void discoveryLoop() {
        DatagramSocket udp = null;
        try {
            udp = new DatagramSocket();
            udp.setBroadcast(true);
            udp.setSoTimeout(1200);
            byte[] probe = "POCKETHUB_PAD_DISCOVER".getBytes("UTF-8");
            byte[] buf = new byte[128];

            while (running) {
                if (!connected) {
                    try {
                        DatagramPacket p = new DatagramPacket(
                                probe, probe.length,
                                InetAddress.getByName("255.255.255.255"), UDP_PORT);
                        udp.send(p);
                        DatagramPacket resp = new DatagramPacket(buf, buf.length);
                        udp.receive(resp);
                        String reply = new String(resp.getData(), 0, resp.getLength(), "UTF-8").trim();
                        if (reply.startsWith("POCKETHUB_PAD_HOST")) {
                            String foundIp = resp.getAddress().getHostAddress();
                            if (foundIp != null && foundIp.length() > 0 && !foundIp.equals(manualIp)) {
                                manualIp = foundIp;
                                SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                                prefs.edit().putString(KEY_LAST_IP, foundIp).commit();
                            }
                        }
                    } catch (Throwable ignored) {}
                }
                try {
                    Thread.sleep(connected ? 4000L : 1500L);
                } catch (InterruptedException ie) {
                    break;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (udp != null) {
                try { udp.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void connectionLoop() {
        while (running) {
            String target = manualIp;
            if (target == null || target.length() == 0) {
                notifyStatus(false, "", "等待自动发现平板 (点右上可手填IP)");
                try { Thread.sleep(1000L); } catch (InterruptedException e) { break; }
                continue;
            }

            Socket sock = null;
            try {
                notifyStatus(false, target, "正在连接平板 " + target + "...");
                sock = new Socket();
                sock.connect(new InetSocketAddress(target, TCP_PORT), 2500);
                sock.setTcpNoDelay(true);
                sock.setSoTimeout(4000);
                activeSocket = sock;

                OutputStream out = sock.getOutputStream();
                BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));

                out.write(("AUTH " + AUTH_TOKEN + "\n").getBytes("UTF-8"));
                out.flush();
                String authResp = in.readLine();
                if (authResp == null || !authResp.trim().equals("OK")) {
                    throw new Exception("Auth rejected");
                }

                sendQueue.clear();
                notifyStatus(true, target, "已连接平板 " + target);
                long lastPing = System.currentTimeMillis();

                while (running && activeSocket == sock && !sock.isClosed()) {
                    String cmd = sendQueue.poll(1500L, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (cmd != null) {
                        out.write(cmd.getBytes("UTF-8"));
                        // Drain queued commands in one flush for ultra-low latency
                        String extra;
                        while ((extra = sendQueue.poll()) != null) {
                            out.write(extra.getBytes("UTF-8"));
                        }
                        out.flush();
                        lastPing = System.currentTimeMillis();
                    } else if (System.currentTimeMillis() - lastPing > 3500L) {
                        out.write("PING\n".getBytes("UTF-8"));
                        out.flush();
                        lastPing = System.currentTimeMillis();
                    }
                }
            } catch (Throwable ignored) {
                notifyStatus(false, target, "平板未连接，重试中...");
            } finally {
                connected = false;
                if (sock != null) {
                    try { sock.close(); } catch (Throwable ignored) {}
                }
                if (activeSocket == sock) {
                    activeSocket = null;
                }
            }

            if (running) {
                try { Thread.sleep(1200L); } catch (InterruptedException e) { break; }
            }
        }
    }
}
