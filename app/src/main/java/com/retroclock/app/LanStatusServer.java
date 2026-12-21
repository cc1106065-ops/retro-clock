package com.retroclock.app;

import android.content.Context;
import android.os.Environment;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight LAN HTTP server on port 8765:
 * - Status text push, theme toggle, meditation toggle
 * - POST /ota_upload: receives raw APK bytes from PC PocketHubInput (zero-USB auto-update!)
 */
public final class LanStatusServer {
    public static final int HTTP_PORT = 8765;

    public interface Callback {
        void onStatusTextPushed(String text);
        void onThemeCycleRequested();
        void onMeditationToggleRequested(int minutes);
        void onOtaDownloadProgress(long doneBytes, long totalBytes);
        void onOtaApkReceived(File apkFile);
        String getCurrentStatusSummary();
    }

    private final Context appContext;
    private final Callback callback;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;

    public LanStatusServer(Context ctx, Callback callback) {
        this.appContext = ctx != null ? ctx.getApplicationContext() : null;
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

    private static String readHeaderLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int prev = -1;
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                if (prev == '\r' && sb.length() > 0) {
                    sb.setLength(sb.length() - 1);
                }
                return sb.toString();
            }
            sb.append((char) b);
            prev = b;
            if (sb.length() > 4096) break;
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private File prepareOtaTargetFile() {
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null && ext.exists() && ext.canWrite()) {
                return new File(ext, "RetroClock_update.apk");
            }
        } catch (Throwable ignored) {}
        if (appContext != null) {
            return new File(appContext.getFilesDir(), "RetroClock_update.apk");
        }
        return new File("/sdcard/RetroClock_update.apk");
    }

    @SuppressWarnings("deprecation")
    private OutputStream openOtaOutputStream(File target) throws Exception {
        if (appContext != null && target.getParentFile() != null
                && target.getParentFile().equals(appContext.getFilesDir())) {
            return appContext.openFileOutput(target.getName(), Context.MODE_WORLD_READABLE);
        }
        return new FileOutputStream(target);
    }

    private void handleClient(final Socket sock) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    sock.setSoTimeout(15000);
                    BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 16384);
                    String reqLine = readHeaderLine(in);
                    if (reqLine == null) {
                        sock.close();
                        return;
                    }
                    int contentLength = -1;
                    String h;
                    while ((h = readHeaderLine(in)) != null && h.length() > 0) {
                        String lower = h.toLowerCase(Locale.US);
                        if (lower.startsWith("content-length:")) {
                            try {
                                contentLength = Integer.parseInt(h.substring(15).trim());
                            } catch (Throwable ignored) {}
                        }
                    }

                    String method = "GET";
                    String path = "/";
                    String[] parts = reqLine.split(" ");
                    if (parts.length >= 1) method = parts[0].toUpperCase(Locale.US);
                    if (parts.length >= 2) path = parts[1];

                    // Direct binary APK push from PC PocketHubInput or curl/browser fetch
                    if ("POST".equals(method) && path.startsWith("/ota_upload")) {
                        if (contentLength <= 1024 || contentLength > 10 * 1024 * 1024) {
                            sendTextResponse(sock, "400 Bad Request", "Invalid APK length");
                            return;
                        }
                        File outFile = prepareOtaTargetFile();
                        OutputStream fos = null;
                        int total = 0;
                        try {
                            callback.onOtaDownloadProgress(0L, (long) contentLength);
                            fos = openOtaOutputStream(outFile);
                            byte[] buf = new byte[8192];
                            long lastNotifyMs = 0L;
                            while (total < contentLength) {
                                int toRead = Math.min(buf.length, contentLength - total);
                                int n = in.read(buf, 0, toRead);
                                if (n <= 0) break;
                                fos.write(buf, 0, n);
                                total += n;
                                long now = System.currentTimeMillis();
                                if (now - lastNotifyMs >= 90L || total >= contentLength) {
                                    lastNotifyMs = now;
                                    callback.onOtaDownloadProgress((long) total, (long) contentLength);
                                }
                            }
                            fos.flush();
                        } finally {
                            try { if (fos != null) fos.close(); } catch (Throwable ignored) {}
                        }
                        if (total == contentLength) {
                            callback.onOtaDownloadProgress(-1L, -1L);
                            sendTextResponse(sock, "200 OK", "OK:" + total);
                            callback.onOtaApkReceived(outFile);
                        } else {
                            callback.onOtaDownloadProgress(-1L, -1L);
                            sendTextResponse(sock, "500 Internal Server Error", "Incomplete upload");
                        }
                        return;
                    }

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
                            + "<title>极速远控·兼容版 副屏与免插线更新</title>"
                            + "<style>body{background:#0f172a;color:#f8fafc;font-family:sans-serif;padding:18px;max-width:460px;margin:auto}"
                            + "input{width:100%;padding:10px;border-radius:8px;border:1px solid #334155;background:#1e293b;color:#fff;font-size:15px;box-sizing:border-box}"
                            + "button{padding:10px 14px;border:0;border-radius:8px;background:#38bdf8;color:#0f172a;font-weight:bold;margin:8px 6px 0 0;cursor:pointer}"
                            + ".box{margin-top:18px;padding:12px;border:1px solid #334155;border-radius:10px;background:#111827}</style></head>"
                            + "<body><h2>极速远控·兼容版 (v2.2.0)</h2>"
                            + "<p style='color:#94a3b8'>" + summary + "</p>"
                            + "<form action='/set' method='get'>"
                            + "<input name='msg' placeholder='推送任务/提醒文字到翻页钟屏幕...' />"
                            + "<button type='submit'>推送文字</button>"
                            + "<button type='button' onclick=\"location.href='/theme'\">切主题</button>"
                            + "<button type='button' onclick=\"location.href='/meditate?m=10'\">10分冥想</button>"
                            + "</form>"
                            + "<div class='box'><b>免插线手动传 APK 更新</b><br><br>"
                            + "<input type='file' id='apkf' accept='.apk' />"
                            + "<button type='button' onclick='upApk()'>上传并弹出安装</button>"
                            + "<p id='st' style='color:#34d399;font-size:13px'></p></div>"
                            + "<script>function upApk(){var f=document.getElementById('apkf').files[0];if(!f){alert('请先选择APK');return;}"
                            + "var st=document.getElementById('st');st.innerText='正在推送到老手机...';"
                            + "var x=new XMLHttpRequest();x.open('POST','/ota_upload',true);"
                            + "x.onload=function(){st.innerText=(x.status==200)?'推送成功！请在老手机上点安装。':'失败:'+x.responseText;};"
                            + "x.send(f);}</script></body></html>";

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

    private void sendTextResponse(Socket sock, String status, String text) {
        try {
            byte[] body = text.getBytes("UTF-8");
            OutputStream os = sock.getOutputStream();
            String hdr = "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            os.write(hdr.getBytes("UTF-8"));
            os.write(body);
            os.flush();
        } catch (Throwable ignored) {}
    }
}
