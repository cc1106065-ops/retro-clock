package com.retroclock.app;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;

public class LanStatusServer {

    public interface Callback {
        void onRemoteStatus(String title, String sub);
        void onRemoteTimer(int minutes, String action);
        void onRemoteTheme(int theme);
        String onGetCurrentStatusJson();
    }

    private final int port;
    private final Callback callback;
    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public LanStatusServer(int port, Callback callback) {
        this.port = port;
        this.callback = callback;
    }

    public void start() {
        if (running) return;
        running = true;
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    serverSocket = new ServerSocket(port);
                    while (running) {
                        final Socket client = serverSocket.accept();
                        handleClient(client);
                    }
                } catch (Exception ignored) {
                }
            }
        });
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (Exception ignored) {
        }
    }

    private void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(3000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            String reqLine = reader.readLine();
            if (reqLine == null || reqLine.length() == 0) {
                socket.close();
                return;
            }
            // Drain headers
            String line;
            while ((line = reader.readLine()) != null && line.length() > 0) {
                // ignore
            }

            String[] parts = reqLine.split(" ");
            String rawPath = parts.length >= 2 ? parts[1] : "/";
            String path = rawPath;
            String query = "";
            int qIdx = rawPath.indexOf('?');
            if (qIdx >= 0) {
                path = rawPath.substring(0, qIdx);
                query = rawPath.substring(qIdx + 1);
            }

            OutputStream out = socket.getOutputStream();
            if ("/set".equals(path)) {
                String title = getParam(query, "title");
                String sub = getParam(query, "sub");
                if (callback != null) {
                    callback.onRemoteStatus(title, sub);
                }
                sendResponse(out, "application/json; charset=utf-8", "{\"ok\":true}");
            } else if ("/clear".equals(path)) {
                if (callback != null) {
                    callback.onRemoteStatus("", "");
                }
                sendResponse(out, "application/json; charset=utf-8", "{\"ok\":true}");
            } else if ("/timer".equals(path)) {
                String minStr = getParam(query, "min");
                String act = getParam(query, "act");
                int min = 10;
                try {
                    if (minStr.length() > 0) min = Integer.parseInt(minStr);
                } catch (Exception ignored) {
                }
                if (callback != null) {
                    callback.onRemoteTimer(min, act);
                }
                sendResponse(out, "application/json; charset=utf-8", "{\"ok\":true}");
            } else if ("/theme".equals(path)) {
                String idStr = getParam(query, "id");
                int id = 0;
                try {
                    if (idStr.length() > 0) id = Integer.parseInt(idStr);
                } catch (Exception ignored) {
                }
                if (callback != null) {
                    callback.onRemoteTheme(id);
                }
                sendResponse(out, "application/json; charset=utf-8", "{\"ok\":true}");
            } else if ("/status".equals(path)) {
                String json = callback != null ? callback.onGetCurrentStatusJson() : "{}";
                sendResponse(out, "application/json; charset=utf-8", json);
            } else {
                sendResponse(out, "text/html; charset=utf-8", buildControlHtml());
            }
            out.flush();
            socket.close();
        } catch (Exception ignored) {
            try {
                socket.close();
            } catch (Exception ignored2) {
            }
        }
    }

    private void sendResponse(OutputStream out, String contentType, String body) throws Exception {
        byte[] bytes = body.getBytes("UTF-8");
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes("UTF-8"));
        out.write(bytes);
    }

    private String getParam(String query, String key) {
        if (query == null || query.length() == 0) return "";
        String[] pairs = query.split("&");
        for (int i = 0; i < pairs.length; i++) {
            String p = pairs[i];
            int eq = p.indexOf('=');
            if (eq > 0) {
                String k = p.substring(0, eq);
                if (key.equals(k)) {
                    try {
                        return URLDecoder.decode(p.substring(eq + 1), "UTF-8");
                    } catch (Exception e) {
                        return p.substring(eq + 1);
                    }
                }
            }
        }
        return "";
    }

    private String buildControlHtml() {
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>极简翻页钟 · 局域网副屏遥控台</title>"
                + "<style>body{font-family:sans-serif;background:#111;color:#eee;padding:18px;max-width:460px;margin:auto;}"
                + "h2{margin:0 0 12px;font-size:20px;}input{width:100%;box-sizing:border-box;padding:10px;margin:6px 0 12px;border-radius:8px;border:1px solid #333;background:#1c1c20;color:#fff;font-size:15px;}"
                + "button{padding:10px 14px;margin:4px 4px 4px 0;border:none;border-radius:8px;background:#ff6c4e;color:#fff;font-weight:bold;cursor:pointer;font-size:14px;}"
                + "button.sec{background:#2a2c34;color:#ddd;}.card{background:#18191e;padding:14px;border-radius:12px;margin-bottom:14px;border:1px solid #2b2d36;}"
                + ".tip{color:#888;font-size:12px;margin-top:8px;line-height:1.5;}</style></head><body>"
                + "<h2>极简翻页钟 · 局域网遥控台</h2>"
                + "<div class='card'><div>推送状态到老手机副屏</div>"
                + "<input id='t' placeholder='主标题，例如：十分钟冥想 第2/3'>"
                + "<input id='s' placeholder='副标题，例如：剩余 08:30 · 专注币 12.5'>"
                + "<button onclick='send()'>推送显示</button>"
                + "<button class='sec' onclick='clr()'>恢复默认</button></div>"
                + "<div class='card'><div>远程控制冥想 / 专注计时</div>"
                + "<button onclick='tm(10,\"start\")'>开始10分冥想</button>"
                + "<button class='sec' onclick='tm(25,\"start\")'>25分专注</button>"
                + "<button class='sec' onclick='tm(45,\"start\")'>45分深度</button>"
                + "<button class='sec' onclick='tm(10,\"stop\")'>切回时钟</button></div>"
                + "<div class='card'><div>切换配色主题</div>"
                + "<button class='sec' onclick='th(0)'>经典黑</button>"
                + "<button class='sec' onclick='th(1)'>暖琥珀夜光</button>"
                + "<button class='sec' onclick='th(2)'>墨水白</button>"
                + "<button class='sec' onclick='th(3)'>极客绿</button></div>"
                + "<div class='tip'>HTTP 接口（可供电脑/脚本自动调用）：<br>"
                + "GET /set?title=任务名&amp;sub=说明<br>GET /timer?min=10&amp;act=start</div>"
                + "<script>"
                + "function send(){var t=encodeURIComponent(document.getElementById('t').value);"
                + "var s=encodeURIComponent(document.getElementById('s').value);"
                + "fetch('/set?title='+t+'&sub='+s).then(function(){alert('已推送到副屏');});}"
                + "function clr(){fetch('/clear').then(function(){alert('已恢复默认');});}"
                + "function tm(m,a){fetch('/timer?min='+m+'&act='+a);}"
                + "function th(i){fetch('/theme?id='+i);}"
                + "</script></body></html>";
    }
}
