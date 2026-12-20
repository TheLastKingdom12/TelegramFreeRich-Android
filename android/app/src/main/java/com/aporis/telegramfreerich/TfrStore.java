package com.aporis.telegramfreerich;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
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

/**
 * Shared thread-safe store for Drafts, Skills, Author Voice Samples,
 * Agent Handoff state, and Telegram Bot API calls (shared between
 * MainActivity WebView bridge and TfrHttpService background server).
 */
public final class TfrStore {

    private static final String PREFS_NAME = "tfr_prefs";
    private static final String AUTO_PREFS = "tfr_automation";
    private static final String TELEGRAM_BASE = "https://api.telegram.org/";

    private static final String KEY_DRAFTS = "drafts_json";
    private static final String KEY_SKILLS = "skills_json";
    private static final String KEY_SAMPLES = "author_samples_json";
    private static final String KEY_HANDOFF = "handoff_json";
    private static final String KEY_EMOJI_PACKS = "emoji_packs_json";
    private static final String KEY_SKILLS_INIT = "skills_seeded_v1";

    private static final Object LOCK = new Object();

    private TfrStore() {}

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static SharedPreferences autoPrefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(AUTO_PREFS, Context.MODE_PRIVATE);
    }

    /* ─────────────────────────── Built-in Skills ─────────────────────────── */

    public static void ensureDefaultSkills(Context ctx) {
        synchronized (LOCK) {
            SharedPreferences sp = autoPrefs(ctx);
            if (sp.getBoolean(KEY_SKILLS_INIT, false)) return;
            try {
                JSONArray arr = new JSONArray();

                JSONObject s1 = new JSONObject();
                s1.put("id", "grammar-punctuation");
                s1.put("name", "تصحیح دستور زبان و علائم نگارشی");
                s1.put("description", "اصلاح غلط‌های املایی، نیم‌فاصله‌ها و علائم نگارشی بدون تغییر لحن اصلی متن.");
                s1.put("instructions", "متن را از نظر املایی، دستوری، رعایت نیم‌فاصله (می‌شود، خانه‌ها، برنامه‌ها) و علائم نگارشی (ویرگول، نقطه، علامت سؤال) اصلاح کن. ساختار و معنی اصلی پیام را تغییر نده.");
                s1.put("type", "builtin");
                s1.put("builtin", true);
                s1.put("enabled", true);
                arr.put(s1);

                JSONObject s2 = new JSONObject();
                s2.put("id", "casual-to-formal");
                s2.put("name", "تبدیل گویش خودمانی به رسمی");
                s2.put("description", "بازنویسی متن محاوره‌ای به لحن رسمی، حرفه‌ای و استاندارد برای کانال‌های خبری و رسمی.");
                s2.put("instructions", "متن محاوره‌ای و خودمانی را به زبان فارسی رسمی، معیار و حرفه‌ای بازنویسی کن. افعال شکسته (مثل میرم، بگو، میخوای) را به شکل رسمی تبدیل کن و لحن را محترمانه نگه دار.");
                s2.put("type", "builtin");
                s2.put("builtin", true);
                s2.put("enabled", false);
                arr.put(s2);

                JSONObject s3 = new JSONObject();
                s3.put("id", "formal-to-casual");
                s3.put("name", "تبدیل گویش رسمی به خودمانی");
                s3.put("description", "تبدیل متن رسمی و خشک به لحن صمیمی، روان و محاوره‌ای برای تعامل بیشتر با مخاطب.");
                s3.put("instructions", "متن رسمی را به فارسی محاوره‌ای، صمیمی، طبیعی و خواندنی تبدیل کن طوری که مثل صحبت روزمره با مخاطب به نظر برسد ولی مفهوم اصلی دقیق حفظ شود.");
                s3.put("type", "builtin");
                s3.put("builtin", true);
                s3.put("enabled", false);
                arr.put(s3);

                sp.edit()
                        .putString(KEY_SKILLS, arr.toString())
                        .putBoolean(KEY_SKILLS_INIT, true)
                        .apply();
            } catch (JSONException ignored) {
            }
        }
    }

    /* ─────────────────────────── Drafts ─────────────────────────── */

    public static JSONArray listDrafts(Context ctx) {
        synchronized (LOCK) {
            String raw = autoPrefs(ctx).getString(KEY_DRAFTS, "[]");
            try {
                return new JSONArray(raw);
            } catch (JSONException e) {
                return new JSONArray();
            }
        }
    }

    public static JSONObject getDraft(Context ctx, String id) {
        JSONArray arr = listDrafts(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && id.equals(obj.optString("id"))) return obj;
        }
        return null;
    }

    public static JSONObject createDraft(Context ctx, JSONObject input) throws JSONException {
        synchronized (LOCK) {
            JSONArray arr = listDrafts(ctx);
            String id = "draft_" + System.currentTimeMillis();
            JSONObject draft = new JSONObject();
            draft.put("id", id);
            draft.put("title", input.optString("title", "Untitled Draft"));
            draft.put("html", input.optString("html", ""));
            draft.put("mode", input.optString("mode", "rich"));
            draft.put("isRtl", input.optBoolean("isRtl", false));
            draft.put("source", input.optString("source", "agent"));
            draft.put("updatedAt", System.currentTimeMillis());

            JSONArray next = new JSONArray();
            next.put(draft);
            for (int i = 0; i < arr.length(); i++) next.put(arr.get(i));
            autoPrefs(ctx).edit().putString(KEY_DRAFTS, next.toString()).apply();
            return draft;
        }
    }

    public static JSONObject updateDraft(Context ctx, String id, JSONObject patch) throws JSONException {
        synchronized (LOCK) {
            JSONArray arr = listDrafts(ctx);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null && id.equals(obj.optString("id"))) {
                    if (patch.has("title")) obj.put("title", patch.optString("title", obj.optString("title")));
                    if (patch.has("html")) obj.put("html", patch.optString("html", obj.optString("html")));
                    if (patch.has("mode")) obj.put("mode", patch.optString("mode", obj.optString("mode")));
                    if (patch.has("isRtl")) obj.put("isRtl", patch.optBoolean("isRtl", obj.optBoolean("isRtl")));
                    obj.put("updatedAt", System.currentTimeMillis());
                    autoPrefs(ctx).edit().putString(KEY_DRAFTS, arr.toString()).apply();
                    return obj;
                }
            }
            return null;
        }
    }

    public static boolean deleteDraft(Context ctx, String id) throws JSONException {
        synchronized (LOCK) {
            JSONArray arr = listDrafts(ctx);
            JSONArray next = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null && id.equals(obj.optString("id"))) {
                    removed = true;
                } else {
                    next.put(arr.get(i));
                }
            }
            if (removed) autoPrefs(ctx).edit().putString(KEY_DRAFTS, next.toString()).apply();
            return removed;
        }
    }

    /* ─────────────────────────── Skills ─────────────────────────── */

    public static JSONArray listSkills(Context ctx) {
        ensureDefaultSkills(ctx);
        synchronized (LOCK) {
            String raw = autoPrefs(ctx).getString(KEY_SKILLS, "[]");
            try {
                return new JSONArray(raw);
            } catch (JSONException e) {
                return new JSONArray();
            }
        }
    }

    public static JSONObject getSkill(Context ctx, String id) {
        JSONArray arr = listSkills(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj != null && id.equals(obj.optString("id"))) return obj;
        }
        return null;
    }

    public static JSONObject getActiveSkillsBundle(Context ctx) throws JSONException {
        JSONArray all = listSkills(ctx);
        JSONArray active = new JSONArray();
        StringBuilder combined = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject s = all.optJSONObject(i);
            if (s != null && s.optBoolean("enabled", false)) {
                active.put(s);
                if (combined.length() > 0) combined.append("\n\n");
                combined.append("### ").append(s.optString("name"))
                        .append("\n").append(s.optString("instructions"));
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("skills", active);
        out.put("combinedPrompt", combined.toString());
        return out;
    }

    public static JSONObject createSkill(Context ctx, JSONObject input) throws JSONException {
        ensureDefaultSkills(ctx);
        synchronized (LOCK) {
            JSONArray arr = listSkills(ctx);
            String id = input.optString("id", "").trim();
            if (id.isEmpty()) id = "skill_" + System.currentTimeMillis();
            JSONObject skill = new JSONObject();
            skill.put("id", id);
            skill.put("name", input.optString("name", "Custom Skill"));
            skill.put("description", input.optString("description", ""));
            skill.put("instructions", input.optString("instructions", ""));
            skill.put("type", input.optString("type", "custom"));
            skill.put("builtin", false);
            skill.put("enabled", input.optBoolean("enabled", true));
            skill.put("updatedAt", System.currentTimeMillis());
            arr.put(skill);
            autoPrefs(ctx).edit().putString(KEY_SKILLS, arr.toString()).apply();
            return skill;
        }
    }

    public static JSONObject updateSkill(Context ctx, String id, JSONObject patch) throws JSONException {
        ensureDefaultSkills(ctx);
        synchronized (LOCK) {
            JSONArray arr = listSkills(ctx);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                if (s != null && id.equals(s.optString("id"))) {
                    if (patch.has("name")) s.put("name", patch.optString("name", s.optString("name")));
                    if (patch.has("description")) s.put("description", patch.optString("description", s.optString("description")));
                    if (patch.has("instructions")) s.put("instructions", patch.optString("instructions", s.optString("instructions")));
                    if (patch.has("enabled")) s.put("enabled", patch.optBoolean("enabled", s.optBoolean("enabled")));
                    s.put("updatedAt", System.currentTimeMillis());
                    autoPrefs(ctx).edit().putString(KEY_SKILLS, arr.toString()).apply();
                    return s;
                }
            }
            return null;
        }
    }

    public static boolean deleteSkill(Context ctx, String id) throws JSONException {
        ensureDefaultSkills(ctx);
        synchronized (LOCK) {
            JSONArray arr = listSkills(ctx);
            JSONArray next = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                if (s != null && id.equals(s.optString("id")) && !s.optBoolean("builtin", false)) {
                    removed = true;
                } else {
                    next.put(arr.get(i));
                }
            }
            if (removed) autoPrefs(ctx).edit().putString(KEY_SKILLS, next.toString()).apply();
            return removed;
        }
    }

    /* ─────────────────────────── Author Voice Samples ─────────────────────────── */

    public static JSONObject getAuthorSamples(Context ctx) throws JSONException {
        synchronized (LOCK) {
            String raw = autoPrefs(ctx).getString(KEY_SAMPLES, "[]");
            JSONArray arr;
            try {
                arr = new JSONArray(raw);
            } catch (JSONException e) {
                arr = new JSONArray();
            }
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("samples", arr);
            out.put("analysisPrompt",
                    "Analyze the author's writing samples below (tone, dialect, formality, sentence length, vocabulary, punctuation, emoji usage) and create a reusable custom skill via POST /api/skills with type=\"author_voice\".");
            return out;
        }
    }

    public static JSONObject addAuthorSample(Context ctx, String text) throws JSONException {
        synchronized (LOCK) {
            JSONArray arr = getAuthorSamples(ctx).getJSONArray("samples");
            JSONObject entry = new JSONObject();
            entry.put("id", "sample_" + System.currentTimeMillis());
            entry.put("text", text);
            entry.put("createdAt", System.currentTimeMillis());
            arr.put(entry);
            autoPrefs(ctx).edit().putString(KEY_SAMPLES, arr.toString()).apply();
            return entry;
        }
    }

    public static void clearAuthorSamples(Context ctx) {
        synchronized (LOCK) {
            autoPrefs(ctx).edit().putString(KEY_SAMPLES, "[]").apply();
        }
    }

    /* ─────────────────────────── Agent Handoff ─────────────────────────── */

    public static JSONObject getHandoff(Context ctx) throws JSONException {
        synchronized (LOCK) {
            String raw = autoPrefs(ctx).getString(KEY_HANDOFF, "");
            if (raw.isEmpty()) {
                JSONObject idle = new JSONObject();
                idle.put("status", "idle");
                return idle;
            }
            try {
                return new JSONObject(raw);
            } catch (JSONException e) {
                JSONObject idle = new JSONObject();
                idle.put("status", "idle");
                return idle;
            }
        }
    }

    public static JSONObject requestHandoff(Context ctx, JSONObject input) throws JSONException {
        synchronized (LOCK) {
            JSONObject h = new JSONObject();
            h.put("status", "waiting_for_user");
            h.put("taskId", input.optString("taskId", "task_" + System.currentTimeMillis()));
            h.put("prompt", input.optString("prompt", "Select the skills to apply and approve."));
            h.put("draftId", input.optString("draftId", ""));
            h.put("updatedAt", System.currentTimeMillis());
            autoPrefs(ctx).edit().putString(KEY_HANDOFF, h.toString()).apply();
            return h;
        }
    }

    public static JSONObject approveHandoff(Context ctx, JSONObject extra) throws JSONException {
        synchronized (LOCK) {
            JSONObject current = getHandoff(ctx);
            JSONObject active = getActiveSkillsBundle(ctx);
            current.put("status", "ready");
            current.put("selectedSkills", active.getJSONArray("skills"));
            current.put("combinedPrompt", active.getString("combinedPrompt"));
            if (extra != null && extra.has("note")) {
                current.put("userNote", extra.optString("note", ""));
            }
            String draftId = current.optString("draftId", "");
            if (!draftId.isEmpty()) {
                JSONObject d = getDraft(ctx, draftId);
                if (d != null) current.put("draft", d);
            }
            current.put("updatedAt", System.currentTimeMillis());
            autoPrefs(ctx).edit().putString(KEY_HANDOFF, current.toString()).apply();
            return current;
        }
    }

    public static void clearHandoff(Context ctx) {
        synchronized (LOCK) {
            autoPrefs(ctx).edit().remove(KEY_HANDOFF).apply();
        }
    }

    /* ─────────────────────────── Custom Emoji Packs ─────────────────────────── */

    public static JSONArray listEmojiPacks(Context ctx) {
        synchronized (LOCK) {
            String raw = autoPrefs(ctx).getString(KEY_EMOJI_PACKS, "[]");
            try {
                return new JSONArray(raw);
            } catch (JSONException e) {
                return new JSONArray();
            }
        }
    }

    public static String extractPackName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        // Strip query/fragment
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        return s.trim();
    }

    public static JSONObject importEmojiPack(Context ctx, String rawInput) throws JSONException {
        String packName = extractPackName(rawInput);
        if (packName.isEmpty() || !packName.matches("^[A-Za-z0-9_]{1,64}$")) {
            return errorJson("Invalid emoji pack link or name (expected t.me/addemoji/PackName)");
        }

        SharedPreferences sp = prefs(ctx);
        String token = sp.getString("token", "");
        if (token.isEmpty()) {
            return errorJson("Bot token not configured in Settings");
        }

        try {
            String url = TELEGRAM_BASE + "bot" + token + "/getStickerSet?name="
                    + java.net.URLEncoder.encode(packName, "UTF-8");
            HttpURLConnection conn = openConnectionWithProxy(ctx, url);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("GET");

            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null) {
                conn.disconnect();
                return errorJson("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            conn.disconnect();

            JSONObject resp = new JSONObject(sb.toString());
            if (!resp.optBoolean("ok", false)) {
                return errorJson(resp.optString("description", "Failed to load emoji pack"));
            }

            JSONObject set = resp.getJSONObject("result");
            JSONArray rawStickers = set.optJSONArray("stickers");
            JSONArray emojis = new JSONArray();
            if (rawStickers != null) {
                for (int i = 0; i < rawStickers.length(); i++) {
                    JSONObject st = rawStickers.optJSONObject(i);
                    if (st == null) continue;
                    String customId = st.optString("custom_emoji_id", "");
                    if (customId.isEmpty()) continue;

                    String fallback = st.optString("emoji", "⭐");
                    boolean isAnimated = st.optBoolean("is_animated", false);
                    boolean isVideo = st.optBoolean("is_video", false);
                    String thumbFileId = "";
                    JSONObject thumb = st.optJSONObject("thumbnail");
                    if (thumb != null) {
                        thumbFileId = thumb.optString("file_id", "");
                    }
                    if (thumbFileId.isEmpty() && !isAnimated && !isVideo) {
                        thumbFileId = st.optString("file_id", "");
                    }

                    JSONObject item = new JSONObject();
                    item.put("id", customId);
                    item.put("emoji", fallback);
                    item.put("thumbId", thumbFileId);
                    item.put("isAnimated", isAnimated);
                    item.put("isVideo", isVideo);
                    emojis.put(item);
                }
            }

            if (emojis.length() == 0) {
                return errorJson("This pack does not contain custom emojis (use a t.me/addemoji/... link)");
            }

            JSONObject pack = new JSONObject();
            pack.put("name", set.optString("name", packName));
            pack.put("title", set.optString("title", packName));
            pack.put("stickers", emojis);
            pack.put("updatedAt", System.currentTimeMillis());

            synchronized (LOCK) {
                JSONArray existing = listEmojiPacks(ctx);
                JSONArray next = new JSONArray();
                next.put(pack);
                String normName = pack.getString("name");
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject p = existing.optJSONObject(i);
                    if (p != null && !normName.equalsIgnoreCase(p.optString("name"))) {
                        next.put(p);
                    }
                }
                autoPrefs(ctx).edit().putString(KEY_EMOJI_PACKS, next.toString()).apply();
            }

            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("pack", pack);
            return out;
        } catch (Exception e) {
            return errorJson(e.getMessage() != null ? e.getMessage() : "Network error");
        }
    }

    public static boolean deleteEmojiPack(Context ctx, String name) throws JSONException {
        synchronized (LOCK) {
            JSONArray existing = listEmojiPacks(ctx);
            JSONArray next = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < existing.length(); i++) {
                JSONObject p = existing.optJSONObject(i);
                if (p != null && name.equalsIgnoreCase(p.optString("name"))) {
                    removed = true;
                } else {
                    next.put(existing.get(i));
                }
            }
            if (removed) autoPrefs(ctx).edit().putString(KEY_EMOJI_PACKS, next.toString()).apply();
            return removed;
        }
    }

    /* ─────────────────────────── Telegram Send Helper ─────────────────────────── */

    public static HttpURLConnection openConnectionWithProxy(Context ctx, String urlStr) throws IOException {
        SharedPreferences sp = prefs(ctx);
        URL url = new URL(urlStr);
        String mode = sp.getString("proxy_mode", "system");
        if ("direct".equals(mode)) {
            return (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        }
        if ("manual".equals(mode)) {
            String scheme = sp.getString("proxy_scheme", "socks5");
            String host = sp.getString("proxy_host", "127.0.0.1");
            int port = sp.getInt("proxy_port", 10808);
            Proxy.Type type = scheme.startsWith("socks") ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
            final String user = sp.getString("proxy_user", "");
            final String pass = sp.getString("proxy_pass", "");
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

    public static JSONObject sendRichViaTelegram(Context ctx, JSONObject req) throws JSONException {
        SharedPreferences sp = prefs(ctx);
        String token = sp.getString("token", "");
        if (token.isEmpty()) {
            return errorJson("Bot token not configured in TelegramFreeRich Settings");
        }
        String chatId = req.optString("chatId", "").trim();
        if (chatId.isEmpty()) chatId = sp.getString("chatId", "").trim();
        if (chatId.isEmpty()) {
            return errorJson("Chat ID not configured");
        }

        String html = req.optString("html", "");
        boolean isRtl = req.optBoolean("isRtl", false);
        String draftId = req.optString("draftId", "").trim();
        if (html.isEmpty() && !draftId.isEmpty()) {
            JSONObject d = getDraft(ctx, draftId);
            if (d == null) return errorJson("Draft not found: " + draftId);
            html = d.optString("html", "");
            if (!req.has("isRtl")) isRtl = d.optBoolean("isRtl", false);
        }
        if (html.trim().isEmpty()) {
            return errorJson("Empty html content");
        }

        JSONObject richMessage = new JSONObject();
        richMessage.put("html", html);
        if (isRtl) richMessage.put("is_rtl", true);

        JSONObject body = new JSONObject();
        body.put("chat_id", chatId);
        body.put("rich_message", richMessage);

        String method = req.optString("method", "sendRichMessage");
        if (!"sendRichMessage".equals(method) && !"sendRichMessageDraft".equals(method) && !"editMessageText".equals(method)) {
            method = "sendRichMessage";
        }
        if ("sendRichMessageDraft".equals(method)) {
            body.put("draft_id", req.optInt("tgDraftId", 1));
        } else if ("editMessageText".equals(method) && req.has("messageId")) {
            body.put("message_id", req.optLong("messageId", 0));
        }

        try {
            HttpURLConnection conn = openConnectionWithProxy(ctx, TELEGRAM_BASE + "bot" + token + "/" + method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null) {
                conn.disconnect();
                return errorJson("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            conn.disconnect();
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            return errorJson(e.getMessage() != null ? e.getMessage() : "Network error");
        }
    }

    public static JSONObject errorJson(String message) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("ok", false);
            obj.put("description", message);
        } catch (JSONException ignored) {
        }
        return obj;
    }
}
