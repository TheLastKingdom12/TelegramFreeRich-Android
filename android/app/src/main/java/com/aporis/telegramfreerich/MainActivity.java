package com.aporis.telegramfreerich;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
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
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + ASSET_HOST + "/index.html";
    private static final String PREFS_NAME = "tfr_prefs";
    private static final String TELEGRAM_BASE = "https://api.telegram.org/";

    private static final Pattern TOKEN_PATTERN = Pattern.compile("^\\d+:[A-Za-z0-9_-]{35,}$");
    private static final Pattern CHAT_NUM_PATTERN = Pattern.compile("^-?\\d+$");
    private static final Pattern CHAT_USER_PATTERN = Pattern.compile("^@[\\w]{5,}$");
    private static final Pattern BUSINESS_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{4,128}$");
    private static final Set<String> ALLOWED_METHODS = new HashSet<>(Arrays.asList(
            "sendRichMessage",
            "sendRichMessageDraft",
            "editMessageText",
            "sendChecklist",
            "getMe"
    ));

    private WebView webView;
    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.setStatusBarColor(Color.parseColor("#2b3648"));
            window.setNavigationBarColor(Color.parseColor("#212d3b"));
        }

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#212d3b"));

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
        if (path.endsWith(".woff2")) return "font/woff2";
        if (path.endsWith(".woff")) return "font/woff";
        return "application/octet-stream";
    }

    private class AndroidBridge {

        @JavascriptInterface
        public void callAsync(final String callbackId, final String action, final String payloadJson) {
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
                final String out = result.toString();
                webView.post(() -> {
                    String js = "window.__tfrAndroidCallback("
                            + JSONObject.quote(callbackId) + ","
                            + JSONObject.quote(out) + ")";
                    webView.evaluateJavascript(js, null);
                });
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
                default:
                    return errorJson("Unknown action: " + action);
            }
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
                return tgRequest(TELEGRAM_BASE + "bot" + token + "/" + method, body.toString());
            } catch (Exception e) {
                return errorJson(e.getMessage() != null ? e.getMessage() : "Network error");
            }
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
            URL url = new URL(urlStr);
            String mode = prefs.getString("proxy_mode", "system");
            HttpURLConnection conn;

            if ("direct".equals(mode)) {
                conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            } else if ("manual".equals(mode)) {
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
                conn = (HttpURLConnection) url.openConnection(proxy);
            } else {
                conn = (HttpURLConnection) url.openConnection();
            }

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

            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null) {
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

        private JSONObject errorJson(String message) {
            JSONObject obj = new JSONObject();
            try {
                obj.put("ok", false);
                obj.put("description", message);
            } catch (JSONException ignored) {
            }
            return obj;
        }
    }
}
