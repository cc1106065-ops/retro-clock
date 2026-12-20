package com.retroclock.app;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight LAN HTTP server on port 8765 for pushing status text,
 * switching themes, or toggling meditation timer from PC/phone browser.
 */
public final class LanStatusServer {
    public static final int HTTP_PORT = 8765;

    public interface Callback {
        void onStatusTextPushed(String text);
        void onThemeCycleRequested();
        void onMeditationToggleRequested(int minutes);
        String getCurrentStatusSummary();
    }

    private final Callback callback;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;

    public LanStatusServer(Callback callback) {
        this.callback = callback;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ServerSocket ss = new ServerSocket();
                    ss.setReuseAddress(true);
                    ss.bind(new InetSocketAddress(HTTP_PORT));
                    serverSocket = ss;
                    while (running.get()) {
                        Socket client = null;
                        try {
                            client = ss.accept();
                        } catch (Throwable e) {
                            break;
                        }
                        if (client != null) {
                            handleClient(client);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "RetroClock-HTTP");
        t.setDaemon(true);
        t.start();
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) return;
        try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) {}
    }

    private void handleClient(final Socket sock) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    sock.setSoTimeout(4000);
                    BufferedReader br = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
                    String reqLine = br.readLine();
                    if (reqLine == null) {
                        sock.close();
                        return;
                    }
                    // Consume headers
                    String h;
                    while ((h = br.readLine()) != null && h.length() > 0) {}

                    String path = "/";
                    String[] parts = reqLine.split(" ");
                    if (parts.length >= 2) path = parts[1];

                    if (path.startsWith("/set?msg=")) {
                        String raw = path.substring("/set?msg=".length());
                        int amp = raw.indexOf('&');
                        if (amp >= 0) raw = raw.substring(0, amp);
                        String decoded = URLDecoder.decode(raw, "UTF-8");
                        callback.onStatusTextPushed(decoded);
                    } else if (path.startsWith("/theme")) {
                        callback.onThemeCycleRequested();
                    } else if (path.startsWith("/meditate")) {
                        int mins = 10;
                        int idx = path.indexOf("m=");
                        if (idx >= 0) {
                            try {
                                mins = Integer.parseInt(path.substring(idx + 2).replaceAll("[^0-9]", ""));
                            } catch (Throwable ignored) {}
                        }
                        callback.onMeditationToggleRequested(mins);
                    }

                    String summary = callback.getCurrentStatusSummary();
                    String html = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                            + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                            + "<title>极简翻页钟·远控 副屏</title>"
                            + "<style>body{background:#0f172a;color:#f8fafc;font-family:sans-serif;padding:18px;max-width:460px;margin:auto}"
                            + "input{width:100%;padding:10px;border-radius:8px;border:1px solid #334155;background:#1e293b;color:#fff;font-size:16px;box-sizing:border-box}"
                            + "button{padding:10px 16px;border:0;border-radius:8px;background:#38bdf8;color:#0f172a;font-weight:bold;margin:8px 6px 0 0;cursor:pointer}</style></head>"
                            + "<body><h2>极简翻页钟·远控 局域网副屏</h2>"
                            + "<p style='color:#94a3b8'>" + summary + "</p>"
                            + "<form action='/set' method='get'>"
                            + "<input name='msg' placeholder='输入要推送到老手机屏幕的任务/提醒文字...' />"
                            + "<button type='submit'>推送文字</button>"
                            + "<button type='button' onclick=\"location.href='/theme'\">切换主题</button>"
                            + "<button type='button' onclick=\"location.href='/meditate?m=10'\">10分冥想</button>"
                            + "</form></body></html>";

                    byte[] body = html.getBytes("UTF-8");
                    OutputStream os = sock.getOutputStream();
                    String header = "HTTP/1.1 200 OK\r\n"
                            + "Content-Type: text/html; charset=utf-8\r\n"
                            + "Content-Length: " + body.length + "\r\n"
                            + "Connection: close\r\n\r\n";
                    os.write(header.getBytes("UTF-8"));
                    os.write(body);
                    os.flush();
                } catch (Throwable ignored) {
                } finally {
                    try { sock.close(); } catch (Throwable ignored) {}
                }
            }
        }, "RetroClock-Req");
        t.setDaemon(true);
        t.start();
    }
}
