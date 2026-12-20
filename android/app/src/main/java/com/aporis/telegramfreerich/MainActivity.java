package com.aporis.telegramfreerich;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + ASSET_HOST + "/index.html";
    private static final String LOCAL_MEDIA_PREFIX = "/__local_media/";
    private static final String EMOJI_THUMB_PREFIX = "/__emoji_thumb/";
    private static final String PREFS_NAME = "tfr_prefs";
    private static final String MEDIA_PREFS_NAME = "tfr_media_meta";
    private static final String TELEGRAM_BASE = "https://api.telegram.org/";
    private static final int REQ_PICK_MEDIA = 1001;
    private static final long MAX_MEDIA_BYTES = 50L * 1024L * 1024L;

    private static final Pattern TOKEN_PATTERN = Pattern.compile("^\\d+:[A-Za-z0-9_-]{35,}$");
    private static final Pattern CHAT_NUM_PATTERN = Pattern.compile("^-?\\d+$");
    private static final Pattern CHAT_USER_PATTERN = Pattern.compile("^@[\\w]{5,}$");
    private static final Pattern BUSINESS_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{4,128}$");
    private static final Pattern MEDIA_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Set<String> ALLOWED_METHODS = new HashSet<>(Arrays.asList(
            "sendRichMessage",
            "sendRichMessageDraft",
            "editMessageText",
            "sendChecklist",
            "getMe"
    ));

    private WebView webView;
    private SharedPreferences prefs;
    private SharedPreferences mediaPrefs;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private String pendingPickCallbackId;
    private int mediaSeq = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.setStatusBarColor(Color.parseColor("#192534"));
            window.setNavigationBarColor(Color.parseColor("#192534"));
        }

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        mediaPrefs = getSharedPreferences(MEDIA_PREFS_NAME, MODE_PRIVATE);
        TfrStore.ensureDefaultSkills(this);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#141e2a"));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (ASSET_HOST.equals(uri.getHost())) {
                    String path = uri.getPath();
                    if (path == null || path.equals("/") || path.isEmpty()) {
                        path = "/index.html";
                    }
                    if (path.startsWith(LOCAL_MEDIA_PREFIX)) {
                        return serveLocalMedia(path.substring(LOCAL_MEDIA_PREFIX.length()));
                    }
                    if (path.startsWith(EMOJI_THUMB_PREFIX)) {
                        return serveEmojiThumb(path.substring(EMOJI_THUMB_PREFIX.length()));
                    }
                    String assetPath = "www" + path;
                    try {
                        InputStream is = getAssets().open(assetPath);
                        return new WebResourceResponse(mimeTypeFor(assetPath), "UTF-8", is);
                    } catch (IOException e) {
                        return new WebResourceResponse("text/plain", "UTF-8", null);
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (ASSET_HOST.equals(uri.getHost())) {
                    return false;
                }
                String scheme = uri.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                return true;
            }
        });

        setContentView(webView);
        webView.loadUrl(START_URL);
    }

    private File getMediaDir() {
        File dir = new File(getCacheDir(), "tfr_media");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File getEmojiCacheDir() {
        File dir = new File(getCacheDir(), "tfr_emoji");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private WebResourceResponse serveEmojiThumb(String fileId) {
        if (fileId == null || fileId.isEmpty() || !fileId.matches("^[A-Za-z0-9_-]{8,160}$")) {
            return new WebResourceResponse("text/plain", "UTF-8", null);
        }
        File cached = new File(getEmojiCacheDir(), fileId);
        if (cached.exists() && cached.length() > 0) {
            try {
                return new WebResourceResponse("image/webp", null, new FileInputStream(cached));
            } catch (IOException ignored) {
            }
        }
        String token = prefs.getString("token", "");
        if (token.isEmpty()) return new WebResourceResponse("text/plain", "UTF-8", null);
        try {
            HttpURLConnection c1 = openConnectionWithProxy(TELEGRAM_BASE + "bot" + token + "/getFile?file_id=" + fileId);
            c1.setConnectTimeout(10000);
            c1.setReadTimeout(12000);
            c1.setRequestMethod("GET");
            int code = c1.getResponseCode();
            if (code != 200) {
                c1.disconnect();
                return new WebResourceResponse("text/plain", "UTF-8", null);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c1.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            c1.disconnect();
            JSONObject resp = new JSONObject(sb.toString());
            if (!resp.optBoolean("ok", false)) return new WebResourceResponse("text/plain", "UTF-8", null);
            String filePath = resp.getJSONObject("result").optString("file_path", "");
            if (filePath.isEmpty()) return new WebResourceResponse("text/plain", "UTF-8", null);

            String lower = filePath.toLowerCase();
            String mime = lower.endsWith(".png") ? "image/png"
                    : (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) ? "image/jpeg"
                    : lower.endsWith(".webm") ? "video/webm"
                    : "image/webp";

            HttpURLConnection c2 = openConnectionWithProxy(TELEGRAM_BASE + "file/bot" + token + "/" + filePath);
            c2.setConnectTimeout(10000);
            c2.setReadTimeout(15000);
            if (c2.getResponseCode() != 200) {
                c2.disconnect();
                return new WebResourceResponse("text/plain", "UTF-8", null);
            }
            try (InputStream is = c2.getInputStream();
                 OutputStream os = new FileOutputStream(cached)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) os.write(buf, 0, n);
            }
            c2.disconnect();
            return new WebResourceResponse(mime, null, new FileInputStream(cached));
        } catch (Exception e) {
            cached.delete();
            return new WebResourceResponse("text/plain", "UTF-8", null);
        }
    }

    private WebResourceResponse serveLocalMedia(String id) {
        if (!MEDIA_ID_PATTERN.matcher(id).matches()) {
            return new WebResourceResponse("text/plain", "UTF-8", null);
        }
        File f = new File(getMediaDir(), id);
        if (!f.exists() || !f.isFile()) {
            return new WebResourceResponse("text/plain", "UTF-8", null);
        }
        String mime = mediaPrefs.getString(id + "_mime", "application/octet-stream");
        try {
            return new WebResourceResponse(mime, null, new FileInputStream(f));
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "UTF-8", null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_MEDIA) return;
        final String callbackId = pendingPickCallbackId;
        pendingPickCallbackId = null;
        if (callbackId == null) return;

        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            JSONObject cancelled = new JSONObject();
            try {
                cancelled.put("ok", false);
                cancelled.put("cancelled", true);
            } catch (JSONException ignored) {
            }
            deliverBridgeResult(callbackId, cancelled);
            return;
        }

        final Uri fileUri = data.getData();
        executor.execute(() -> {
            JSONObject result = cacheLocalMedia(fileUri);
            deliverBridgeResult(callbackId, result);
        });
    }

    private void launchMediaPicker(String callbackId, String accept) {
        if (pendingPickCallbackId != null) {
            deliverBridgeResult(callbackId, errorJson("File picker already open"));
            return;
        }
        pendingPickCallbackId = callbackId;
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        if (accept != null && accept.contains(",")) {
            String[] mimeTypes = accept.split(",");
            for (int i = 0; i < mimeTypes.length; i++) {
                mimeTypes[i] = mimeTypes[i].trim();
            }
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        } else {
            intent.setType((accept != null && !accept.isEmpty()) ? accept : "*/*");
        }
        try {
            startActivityForResult(Intent.createChooser(intent, "Select media"), REQ_PICK_MEDIA);
        } catch (Exception e) {
            pendingPickCallbackId = null;
            deliverBridgeResult(callbackId, errorJson(e.getMessage() != null ? e.getMessage() : "Cannot open file picker"));
        }
    }

    private JSONObject cacheLocalMedia(Uri uri) {
        String displayName = "media.bin";
        long fileSize = -1;
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameIdx >= 0) {
                    String n = cursor.getString(nameIdx);
                    if (n != null && !n.trim().isEmpty()) displayName = n.trim();
                }
                int sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    fileSize = cursor.getLong(sizeIdx);
                }
            }
        } catch (Exception ignored) {
        }

        if (fileSize > MAX_MEDIA_BYTES) {
            return errorJson("File exceeds Telegram Bot API 50 MB limit");
        }

        String mimeType = getContentResolver().getType(uri);
        if (mimeType == null || mimeType.isEmpty()) {
            mimeType = mimeTypeFor(displayName.toLowerCase());
        }

        String kind = kindForMimeOrName(mimeType, displayName);
        String id = "m_" + System.currentTimeMillis() + "_" + (mediaSeq++);
        File dest = new File(getMediaDir(), id);

        long written = 0;
        try (InputStream is = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(dest)) {
            if (is == null) return errorJson("Cannot read selected file");
            byte[] buf = new byte[16384];
            int read;
            while ((read = is.read(buf)) != -1) {
                written += read;
                if (written > MAX_MEDIA_BYTES) {
                    dest.delete();
                    return errorJson("File exceeds Telegram Bot API 50 MB limit");
                }
                os.write(buf, 0, read);
            }
        } catch (Exception e) {
            dest.delete();
            return errorJson(e.getMessage() != null ? e.getMessage() : "Failed to read file");
        }

        mediaPrefs.edit()
                .putString(id + "_name", displayName)
                .putString(id + "_mime", mimeType)
                .putString(id + "_kind", kind)
                .apply();

        try {
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("id", id);
            res.put("kind", kind);
            res.put("url", "tg://" + kind + "?id=" + id);
            res.put("name", displayName);
            res.put("mimeType", mimeType);
            return res;
        } catch (JSONException e) {
            return errorJson("JSON error");
        }
    }

    private static String kindForMimeOrName(String mime, String name) {
        String lowerMime = mime != null ? mime.toLowerCase() : "";
        String lowerName = name != null ? name.toLowerCase() : "";
        if (lowerMime.startsWith("video/") || lowerName.endsWith(".mp4") || lowerName.endsWith(".mov") || lowerName.endsWith(".webm") || lowerName.endsWith(".mkv")) {
            return "video";
        }
        if (lowerMime.startsWith("audio/") || lowerName.endsWith(".mp3") || lowerName.endsWith(".ogg") || lowerName.endsWith(".m4a") || lowerName.endsWith(".wav") || lowerName.endsWith(".flac") || lowerName.endsWith(".opus")) {
            return "audio";
        }
        if (lowerMime.startsWith("image/") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") || lowerName.endsWith(".webp") || lowerName.endsWith(".gif")) {
            return "photo";
        }
        return "document";
    }

    private void deliverBridgeResult(final String callbackId, final JSONObject result) {
        if (webView == null) return;
        final String out = result.toString();
        webView.post(() -> {
            String js = "window.__tfrAndroidCallback("
                    + JSONObject.quote(callbackId) + ","
                    + JSONObject.quote(out) + ")";
            webView.evaluateJavascript(js, null);
        });
    }

    private HttpURLConnection openConnectionWithProxy(String urlStr) throws IOException {
        URL url = new URL(urlStr);
        String mode = prefs.getString("proxy_mode", "system");
        if ("direct".equals(mode)) {
            return (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        }
        if ("manual".equals(mode)) {
            String scheme = prefs.getString("proxy_scheme", "socks5");
            String host = prefs.getString("proxy_host", "127.0.0.1");
            int port = prefs.getInt("proxy_port", 10808);
            Proxy.Type type = scheme.startsWith("socks") ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
            final String user = prefs.getString("proxy_user", "");
            final String pass = prefs.getString("proxy_pass", "");
            if (!user.isEmpty()) {
                Authenticator.setDefault(new Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(user, pass.toCharArray());
                    }
                });
            }
            Proxy proxy = new Proxy(type, new InetSocketAddress(host, port));
            return (HttpURLConnection) url.openConnection(proxy);
        }
        return (HttpURLConnection) url.openConnection();
    }

    private JSONObject errorJson(String message) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ok", false);
            obj.put("description", message);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private static String mimeTypeFor(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js") || path.endsWith(".mjs")) return "application/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".jpg") || path.endsWith(".jpeg")) return "image/jpeg";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".gif")) return "image/gif";
        if (path.endsWith(".mp4")) return "video/mp4";
        if (path.endsWith(".webm")) return "video/webm";
        if (path.endsWith(".mp3")) return "audio/mpeg";
        if (path.endsWith(".ogg") || path.endsWith(".oga")) return "audio/ogg";
        if (path.endsWith(".wav")) return "audio/wav";
        if (path.endsWith(".m4a")) return "audio/mp4";
        if (path.endsWith(".woff2")) return "font/woff2";
        if (path.endsWith(".woff")) return "font/woff";
        return "application/octet-stream";
    }

    private class AndroidBridge {

        @JavascriptInterface
        public void callAsync(final String callbackId, final String action, final String payloadJson) {
            if ("pick-media".equals(action)) {
                String accept = "*/*";
                try {
                    if (payloadJson != null && !payloadJson.isEmpty()) {
                        accept = new JSONObject(payloadJson).optString("accept", "*/*");
                    }
                } catch (JSONException ignored) {
                }
                final String finalAccept = accept;
                runOnUiThread(() -> launchMediaPicker(callbackId, finalAccept));
                return;
            }
            executor.execute(() -> {
                JSONObject result;
                try {
                    JSONObject payload = (payloadJson != null && !payloadJson.isEmpty())
                            ? new JSONObject(payloadJson)
                            : new JSONObject();
                    result = dispatch(action, payload);
                } catch (Exception e) {
                    result = errorJson(e.getMessage() != null ? e.getMessage() : "Bridge error");
                }
                deliverBridgeResult(callbackId, result);
            });
        }

        private JSONObject dispatch(String action, JSONObject payload) throws JSONException {
            switch (action) {
                case "load-settings":
                    return handleLoadSettings();
                case "save-settings":
                    return handleSaveSettings(payload);
                case "tg-api":
                    return handleTgApi(payload);
                case "tg-test":
                    return handleTgTest();
                case "proxy-test":
                    return handleProxyTest();
                case "http-status":
                    return handleHttpStatus();
                case "http-start":
                    return handleHttpStart();
                case "http-stop":
                    return handleHttpStop();
                case "drafts-list": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("drafts", TfrStore.listDrafts(MainActivity.this));
                    return res;
                }
                case "drafts-create": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("draft", TfrStore.createDraft(MainActivity.this, payload));
                    return res;
                }
                case "drafts-update": {
                    JSONObject d = TfrStore.updateDraft(MainActivity.this, payload.optString("id", ""), payload);
                    if (d == null) return errorJson("Draft not found");
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("draft", d);
                    return res;
                }
                case "drafts-delete": {
                    JSONObject res = new JSONObject();
                    res.put("ok", TfrStore.deleteDraft(MainActivity.this, payload.optString("id", "")));
                    return res;
                }
                case "drafts-send":
                    return TfrStore.sendRichViaTelegram(MainActivity.this, payload);
                case "skills-list": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("skills", TfrStore.listSkills(MainActivity.this));
                    return res;
                }
                case "skills-create": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("skill", TfrStore.createSkill(MainActivity.this, payload));
                    return res;
                }
                case "skills-update": {
                    JSONObject s = TfrStore.updateSkill(MainActivity.this, payload.optString("id", ""), payload);
                    if (s == null) return errorJson("Skill not found");
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("skill", s);
                    return res;
                }
                case "skills-delete": {
                    JSONObject res = new JSONObject();
                    res.put("ok", TfrStore.deleteSkill(MainActivity.this, payload.optString("id", "")));
                    return res;
                }
                case "samples-list":
                    return TfrStore.getAuthorSamples(MainActivity.this);
                case "samples-add": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("sample", TfrStore.addAuthorSample(MainActivity.this, payload.optString("text", "")));
                    return res;
                }
                case "samples-clear": {
                    TfrStore.clearAuthorSamples(MainActivity.this);
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    return res;
                }
                case "handoff-get": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("handoff", TfrStore.getHandoff(MainActivity.this));
                    return res;
                }
                case "handoff-approve": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("handoff", TfrStore.approveHandoff(MainActivity.this, payload));
                    return res;
                }
                case "handoff-clear": {
                    TfrStore.clearHandoff(MainActivity.this);
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    return res;
                }
                case "emoji-packs-list": {
                    JSONObject res = new JSONObject();
                    res.put("ok", true);
                    res.put("packs", TfrStore.listEmojiPacks(MainActivity.this));
                    return res;
                }
                case "emoji-packs-import":
                    return TfrStore.importEmojiPack(
                            MainActivity.this,
                            payload.optString("url", payload.optString("name", ""))
                    );
                case "emoji-packs-delete": {
                    JSONObject res = new JSONObject();
                    res.put("ok", TfrStore.deleteEmojiPack(MainActivity.this, payload.optString("name", "")));
                    return res;
                }
                default:
                    return errorJson("Unknown action: " + action);
            }
        }

        private JSONObject handleHttpStatus() throws JSONException {
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("running", TfrHttpService.isRunning());
            res.put("host", TfrHttpService.HOST);
            res.put("port", TfrHttpService.PORT);
            res.put("lastError", TfrHttpService.getLastError());
            res.put("handoff", TfrStore.getHandoff(MainActivity.this));
            return res;
        }

        private JSONObject handleHttpStart() throws JSONException {
            Intent svc = new Intent(MainActivity.this, TfrHttpService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException ignored) {
            }
            return handleHttpStatus();
        }

        private JSONObject handleHttpStop() throws JSONException {
            Intent svc = new Intent(MainActivity.this, TfrHttpService.class);
            stopService(svc);
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
            }
            return handleHttpStatus();
        }

        private JSONObject handleLoadSettings() throws JSONException {
            String token = prefs.getString("token", "");
            JSONObject res = new JSONObject();
            res.put("tokenSet", !token.isEmpty());
            res.put("chatId", prefs.getString("chatId", ""));
            res.put("lang", prefs.getString("lang", "en"));
            res.put("businessConnectionId", prefs.getString("businessConnectionId", ""));
            res.put("proxy", publicProxyJson());
            return res;
        }

        private JSONObject handleSaveSettings(JSONObject payload) throws JSONException {
            SharedPreferences.Editor ed = prefs.edit();

            if (payload.has("token")) {
                String token = payload.optString("token", "");
                if (!token.isEmpty() && !TOKEN_PATTERN.matcher(token).matches()) {
                    return errorJson("Invalid bot token format");
                }
                ed.putString("token", token);
            }

            if (payload.has("chatId")) {
                String chatId = payload.optString("chatId", "");
                if (!chatId.isEmpty()
                        && !CHAT_NUM_PATTERN.matcher(chatId).matches()
                        && !CHAT_USER_PATTERN.matcher(chatId).matches()) {
                    return errorJson("Invalid chat ID format");
                }
                ed.putString("chatId", chatId);
            }

            if (payload.has("lang")) {
                String lang = payload.optString("lang", "en");
                if (!"en".equals(lang) && !"fa".equals(lang)) {
                    return errorJson("Invalid language");
                }
                ed.putString("lang", lang);
            }

            if (payload.has("businessConnectionId")) {
                String bId = payload.optString("businessConnectionId", "").trim();
                if (!bId.isEmpty() && !BUSINESS_ID_PATTERN.matcher(bId).matches()) {
                    return errorJson("Invalid business connection ID");
                }
                ed.putString("businessConnectionId", bId);
            }

            if (payload.has("proxy") && payload.optJSONObject("proxy") != null) {
                JSONObject p = payload.getJSONObject("proxy");
                String mode = p.optString("mode", "system");
                if (!"system".equals(mode) && !"manual".equals(mode) && !"direct".equals(mode)) {
                    return errorJson("Invalid proxy mode");
                }
                String scheme = p.optString("scheme", "socks5");
                String host = p.optString("host", "127.0.0.1").trim();
                int port = p.optInt("port", 10808);
                if ("manual".equals(mode) && (host.isEmpty() || port < 1 || port > 65535)) {
                    return errorJson("Invalid proxy configuration");
                }
                ed.putString("proxy_mode", mode);
                ed.putString("proxy_scheme", scheme);
                ed.putString("proxy_host", host);
                ed.putInt("proxy_port", port);
                ed.putString("proxy_user", p.optString("username", ""));
                if (p.has("password")) {
                    ed.putString("proxy_pass", p.optString("password", ""));
                }
            }

            ed.apply();
            JSONObject res = new JSONObject();
            res.put("ok", true);
            res.put("proxy", publicProxyJson());
            return res;
        }

        private JSONObject handleTgApi(JSONObject payload) throws JSONException {
            String token = prefs.getString("token", "");
            if (token.isEmpty()) return errorJson("Bot token not configured");

            String method = payload.optString("method", "");
            if (!ALLOWED_METHODS.contains(method)) return errorJson("Invalid API method");

            JSONObject body = payload.optJSONObject("body");
            if (body == null) return errorJson("Invalid request body");

            try {
                List<String> attachIds = extractAttachIds(body);
                String url = TELEGRAM_BASE + "bot" + token + "/" + method;
                if (!attachIds.isEmpty()) {
                    return tgMultipartRequest(url, body, attachIds);
                }
                return tgRequest(url, body.toString());
            } catch (Exception e) {
                return errorJson(e.getMessage() != null ? e.getMessage() : "Network error");
            }
        }

        private List<String> extractAttachIds(JSONObject body) {
            List<String> ids = new ArrayList<>();
            JSONObject rm = body.optJSONObject("rich_message");
            if (rm == null) return ids;
            JSONArray media = rm.optJSONArray("media");
            if (media == null) return ids;
            for (int i = 0; i < media.length(); i++) {
                JSONObject item = media.optJSONObject(i);
                if (item == null) continue;
                JSONObject m = item.optJSONObject("media");
                if (m == null) continue;
                String ref = m.optString("media", "");
                if (ref.startsWith("attach://")) {
                    String id = ref.substring("attach://".length());
                    if (MEDIA_ID_PATTERN.matcher(id).matches() && !ids.contains(id)) {
                        ids.add(id);
                    }
                }
            }
            return ids;
        }

        private JSONObject tgMultipartRequest(String urlStr, JSONObject body, List<String> attachIds)
                throws IOException, JSONException {
            String boundary = "----TfrBotApi105_" + System.currentTimeMillis();
            ByteArrayOutputStream fieldsBuf = new ByteArrayOutputStream();

            Iterator<String> keys = body.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object val = body.get(key);
                if (val == null || val == JSONObject.NULL) continue;
                String strVal = val.toString();
                String part = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"" + key + "\"\r\n\r\n"
                        + strVal + "\r\n";
                fieldsBuf.write(part.getBytes(StandardCharsets.UTF_8));
            }
            byte[] fieldsBytes = fieldsBuf.toByteArray();

            List<File> files = new ArrayList<>();
            List<byte[]> fileHeaders = new ArrayList<>();
            long totalLen = fieldsBytes.length;
            byte[] crlf = "\r\n".getBytes(StandardCharsets.UTF_8);

            for (String id : attachIds) {
                File f = new File(getMediaDir(), id);
                if (!f.exists() || !f.isFile()) {
                    return errorJson("Cached media file not found: " + id + ". Please re-select the file.");
                }
                String name = mediaPrefs.getString(id + "_name", id + ".bin").replace("\"", "_");
                String mime = mediaPrefs.getString(id + "_mime", "application/octet-stream");
                byte[] hdr = ("--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"" + id + "\"; filename=\"" + name + "\"\r\n"
                        + "Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
                files.add(f);
                fileHeaders.add(hdr);
                totalLen += hdr.length + f.length() + crlf.length;
            }

            byte[] endBytes = ("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
            totalLen += endBytes.length;

            HttpURLConnection conn = openConnectionWithProxy(urlStr);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(120000);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                conn.setFixedLengthStreamingMode(totalLen);
            } else {
                conn.setChunkedStreamingMode(65536);
            }

            try (OutputStream os = conn.getOutputStream()) {
                os.write(fieldsBytes);
                byte[] buf = new byte[16384];
                for (int i = 0; i < files.size(); i++) {
                    os.write(fileHeaders.get(i));
                    try (InputStream is = new FileInputStream(files.get(i))) {
                        int read;
                        while ((read = is.read(buf)) != -1) {
                            os.write(buf, 0, read);
                        }
                    }
                    os.write(crlf);
                }
                os.write(endBytes);
                os.flush();
            }

            return readJsonResponse(conn);
        }

        private JSONObject handleTgTest() {
            String token = prefs.getString("token", "");
            if (token.isEmpty()) return errorJson("Bot token not configured");
            try {
                return tgRequest(TELEGRAM_BASE + "bot" + token + "/getMe", null);
            } catch (Exception e) {
                return errorJson(e.getMessage() != null ? e.getMessage() : "Network error");
            }
        }

        private JSONObject handleProxyTest() throws JSONException {
            String mode = prefs.getString("proxy_mode", "system");
            String resolved = "direct".equals(mode) ? "DIRECT"
                    : "manual".equals(mode)
                    ? prefs.getString("proxy_scheme", "socks5").toUpperCase() + " "
                      + prefs.getString("proxy_host", "127.0.0.1") + ":"
                      + prefs.getInt("proxy_port", 10808)
                    : "SYSTEM";
            try {
                tgRequest(TELEGRAM_BASE + "bot0:invalid/getMe", null);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("reachable", true);
                res.put("resolved", resolved);
                res.put("mode", mode);
                return res;
            } catch (Exception e) {
                JSONObject res = new JSONObject();
                res.put("ok", false);
                res.put("reachable", false);
                res.put("resolved", resolved);
                res.put("mode", mode);
                res.put("description", e.getMessage() != null ? e.getMessage() : "Network error");
                return res;
            }
        }

        private JSONObject publicProxyJson() throws JSONException {
            JSONObject p = new JSONObject();
            p.put("mode", prefs.getString("proxy_mode", "system"));
            p.put("scheme", prefs.getString("proxy_scheme", "socks5"));
            p.put("host", prefs.getString("proxy_host", "127.0.0.1"));
            p.put("port", prefs.getInt("proxy_port", 10808));
            p.put("username", prefs.getString("proxy_user", ""));
            p.put("hasPassword", !prefs.getString("proxy_pass", "").isEmpty());
            return p;
        }

        private JSONObject tgRequest(String urlStr, String jsonBody) throws IOException, JSONException {
            HttpURLConnection conn = openConnectionWithProxy(urlStr);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);

            if (jsonBody != null) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            } else {
                conn.setRequestMethod("GET");
            }

            return readJsonResponse(conn);
        }

        private JSONObject readJsonResponse(HttpURLConnection conn) throws IOException, JSONException {
            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null) {
                conn.disconnect();
                return errorJson("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }
            conn.disconnect();
            return new JSONObject(sb.toString());
        }
    }
}
