package com.aporis.telegramfreerich;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background Foreground Service (like Termux) hosting the local HTTP API
 * on http://127.0.0.1:24563 so AI agents can create/edit drafts, send
 * rich messages to Telegram, load active skills, analyze author voice,
 * and wait for user skill approval even when the app is in the background.
 */
public class TfrHttpService extends Service {

    public static final int PORT = 24563;
    public static final String HOST = "127.0.0.1";
    public static final String ACTION_STOP = "com.aporis.telegramfreerich.STOP_HTTP";
    private static final String CHANNEL_ID = "tfr_http_service";
    private static final int NOTIF_ID = 24563;

    private static volatile boolean running = false;
    private static volatile String lastError = "";

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService workers;

    public static boolean isRunning() {
        return running;
    }

    public static String getLastError() {
        return lastError;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        TfrStore.ensureDefaultSkills(this);
        workers = Executors.newCachedThreadPool();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopServer();
            stopSelf();
            return START_NOT_STICKY;
        }
        startAsForeground();
        startServer();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopServer();
        if (workers != null) workers.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "TelegramFreeRich HTTP API",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Keeps local HTTP API running on 127.0.0.1:24563");
            nm.createNotificationChannel(ch);
        }

        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent stopIntent = new Intent(this, TfrHttpService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notif = builder
                .setContentTitle("TelegramFreeRich HTTP API")
                .setContentText("Running on http://" + HOST + ":" + PORT)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private synchronized void startServer() {
        if (running && serverSocket != null && !serverSocket.isClosed()) return;
        lastError = "";
        try {
            serverSocket = new ServerSocket(PORT, 32, InetAddress.getByName(HOST));
            running = true;
            acceptThread = new Thread(() -> {
                while (running && serverSocket != null && !serverSocket.isClosed()) {
                    try {
                        final Socket client = serverSocket.accept();
                        workers.execute(() -> handleClient(client));
                    } catch (IOException e) {
                        if (running) lastError = e.getMessage() != null ? e.getMessage() : "Accept error";
                    }
                }
            }, "TfrHttpAccept");
            acceptThread.start();
        } catch (IOException e) {
            running = false;
            lastError = e.getMessage() != null ? e.getMessage() : "Failed to bind port " + PORT;
        }
    }

    private synchronized void stopServer() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.US);
            String fullPath = parts[1];

            String path = fullPath;
            String query = "";
            int qIdx = fullPath.indexOf('?');
            if (qIdx >= 0) {
                path = fullPath.substring(0, qIdx);
                query = fullPath.substring(qIdx + 1);
            }

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            line.substring(0, colon).trim().toLowerCase(Locale.US),
                            line.substring(colon + 1).trim()
                    );
                }
            }

            if ("OPTIONS".equals(method)) {
                writeResponse(out, 204, "No Content", "");
                return;
            }

            int contentLength = 0;
            if (headers.containsKey("content-length")) {
                try {
                    contentLength = Integer.parseInt(headers.get("content-length"));
                } catch (NumberFormatException ignored) {
                }
            }

            String bodyStr = "";
            if (contentLength > 0 && contentLength <= 2 * 1024 * 1024) {
                byte[] buf = new byte[contentLength];
                int offset = 0;
                while (offset < contentLength) {
                    int n = in.read(buf, offset, contentLength - offset);
                    if (n == -1) break;
                    offset += n;
                }
                bodyStr = new String(buf, 0, offset, StandardCharsets.UTF_8);
            }

            JSONObject bodyJson = new JSONObject();
            if (!bodyStr.trim().isEmpty()) {
                try {
                    bodyJson = new JSONObject(bodyStr);
                } catch (JSONException e) {
                    writeJson(out, 400, TfrStore.errorJson("Invalid JSON body"));
                    return;
                }
            }

            route(method, path, query, bodyJson, out);
        } catch (Exception ignored) {
        }
    }

    private void route(String method, String path, String query, JSONObject body, OutputStream out)
            throws IOException, JSONException {

        // 1. Health & API index
        if ("GET".equals(method) && ("/api/health".equals(path) || "/".equals(path))) {
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("app", "TelegramFreeRich-Android");
            res.put("version", "6.0.0");
            res.put("botApi", "10.5");
            res.put("host", HOST);
            res.put("port", PORT);
            res.put("draftsCount", TfrStore.listDrafts(this).length());
            res.put("skillsCount", TfrStore.listSkills(this).length());
            res.put("handoffStatus", TfrStore.getHandoff(this).optString("status", "idle"));
            writeJson(out, 200, res);
            return;
        }

        // 2. Drafts CRUD
        if ("/api/drafts".equals(path)) {
            if ("GET".equals(method)) {
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("drafts", TfrStore.listDrafts(this));
                writeJson(out, 200, res);
                return;
            }
            if ("POST".equals(method)) {
                JSONObject created = TfrStore.createDraft(this, body);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("draft", created);
                writeJson(out, 201, res);
                return;
            }
        }

        if (path.startsWith("/api/drafts/")) {
            String id = path.substring("/api/drafts/".length());
            if ("GET".equals(method)) {
                JSONObject d = TfrStore.getDraft(this, id);
                if (d == null) {
                    writeJson(out, 404, TfrStore.errorJson("Draft not found"));
                } else {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("draft", d);
                    writeJson(out, 200, res);
                }
                return;
            }
            if ("PUT".equals(method) || "PATCH".equals(method)) {
                JSONObject updated = TfrStore.updateDraft(this, id, body);
                if (updated == null) {
                    writeJson(out, 404, TfrStore.errorJson("Draft not found"));
                } else {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("draft", updated);
                    writeJson(out, 200, res);
                }
                return;
            }
            if ("DELETE".equals(method)) {
                boolean deleted = TfrStore.deleteDraft(this, id);
                JSONObject res = new JSONObject();
                res.put("ok", deleted);
                writeJson(out, deleted ? 200 : 404, res);
                return;
            }
        }

        // 3. Send directly to Telegram
        if ("POST".equals(method) && "/api/send".equals(path)) {
            JSONObject tgRes = TfrStore.sendRichViaTelegram(this, body);
            writeJson(out, tgRes.optBoolean("ok", false) ? 200 : 400, tgRes);
            return;
        }

        // 4. Skills Management
        if ("GET".equals(method) && "/api/skills/active".equals(path)) {
            writeJson(out, 200, TfrStore.getActiveSkillsBundle(this));
            return;
        }

        if ("/api/skills".equals(path)) {
            if ("GET".equals(method)) {
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("skills", TfrStore.listSkills(this));
                writeJson(out, 200, res);
                return;
            }
            if ("POST".equals(method)) {
                JSONObject created = TfrStore.createSkill(this, body);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("skill", created);
                writeJson(out, 201, res);
                return;
            }
        }

        if (path.startsWith("/api/skills/")) {
            String id = path.substring("/api/skills/".length());
            if ("GET".equals(method)) {
                JSONObject s = TfrStore.getSkill(this, id);
                if (s == null) {
                    writeJson(out, 404, TfrStore.errorJson("Skill not found"));
                } else {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("skill", s);
                    writeJson(out, 200, res);
                }
                return;
            }
            if ("PUT".equals(method) || "PATCH".equals(method)) {
                JSONObject updated = TfrStore.updateSkill(this, id, body);
                if (updated == null) {
                    writeJson(out, 404, TfrStore.errorJson("Skill not found"));
                } else {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("skill", updated);
                    writeJson(out, 200, res);
                }
                return;
            }
            if ("DELETE".equals(method)) {
                boolean deleted = TfrStore.deleteSkill(this, id);
                JSONObject res = new JSONObject();
                res.put("ok", deleted);
                writeJson(out, deleted ? 200 : 404, res);
                return;
            }
        }

        // 5. Author Voice Samples (for agent tone/dialect analysis)
        if ("/api/author-samples".equals(path)) {
            if ("GET".equals(method)) {
                writeJson(out, 200, TfrStore.getAuthorSamples(this));
                return;
            }
            if ("POST".equals(method)) {
                String text = body.optString("text", "").trim();
                if (text.isEmpty()) {
                    writeJson(out, 400, TfrStore.errorJson("Sample text is required"));
                    return;
                }
                JSONObject entry = TfrStore.addAuthorSample(this, text);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("sample", entry);
                writeJson(out, 201, res);
                return;
            }
            if ("DELETE".equals(method)) {
                TfrStore.clearAuthorSamples(this);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                writeJson(out, 200, res);
                return;
            }
        }

        // 6. Agent-User Handoff (agent waits for user to tick skills and approve)
        if ("POST".equals(method) && "/api/handoff/request".equals(path)) {
            JSONObject h = TfrStore.requestHandoff(this, body);
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("handoff", h);
            writeJson(out, 200, res);
            return;
        }

        if ("POST".equals(method) && "/api/handoff/approve".equals(path)) {
            JSONObject h = TfrStore.approveHandoff(this, body);
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("handoff", h);
            writeJson(out, 200, res);
            return;
        }

        if ("GET".equals(method) && "/api/handoff/status".equals(path)) {
            boolean wait = query.contains("wait=1") || query.contains("wait=true");
            long deadline = System.currentTimeMillis() + (wait ? 25000L : 0L);
            JSONObject h = TfrStore.getHandoff(this);
            while (wait && "waiting_for_user".equals(h.optString("status"))
                    && System.currentTimeMillis() < deadline && running) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ignored) {
                    break;
                }
                h = TfrStore.getHandoff(this);
            }
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("handoff", h);
            writeJson(out, 200, res);
            return;
        }

        if ("DELETE".equals(method) && "/api/handoff".equals(path)) {
            TfrStore.clearHandoff(this);
            JSONObject res = new JSONObject();
            res.put("ok", true);
            writeJson(out, 200, res);
            return;
        }

        // 7. Custom Emoji Packs (Bot API getStickerSet)
        if ("/api/emoji-packs".equals(path)) {
            if ("GET".equals(method)) {
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("packs", TfrStore.listEmojiPacks(this));
                writeJson(out, 200, res);
                return;
            }
            if ("POST".equals(method)) {
                String urlOrName = body.optString("url", body.optString("name", ""));
                JSONObject res = TfrStore.importEmojiPack(this, urlOrName);
                writeJson(out, res.optBoolean("ok", false) ? 201 : 400, res);
                return;
            }
        }

        if (path.startsWith("/api/emoji-packs/") && "DELETE".equals(method)) {
            String name = path.substring("/api/emoji-packs/".length());
            boolean deleted = TfrStore.deleteEmojiPack(this, name);
            JSONObject res = new JSONObject();
            res.put("ok", deleted);
            writeJson(out, deleted ? 200 : 404, res);
            return;
        }

        writeJson(out, 404, TfrStore.errorJson("Not found: " + path));
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeJson(OutputStream out, int code, JSONObject obj) throws IOException {
        String statusText = code == 200 ? "OK" : code == 201 ? "Created" : code == 400 ? "Bad Request" : "Not Found";
        writeResponse(out, code, statusText, obj.toString());
    }

    private static void writeResponse(OutputStream out, int code, String statusText, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + code + " " + statusText + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, PUT, PATCH, DELETE, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type, Authorization\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
