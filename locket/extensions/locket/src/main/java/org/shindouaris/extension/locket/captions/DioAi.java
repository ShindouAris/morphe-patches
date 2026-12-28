package org.shindouaris.extension.locket.captions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;

/** User-initiated caption requests. No Locket session headers or credentials are read. */
final class DioAi {
    private static final String GEMINI = "https://generativelanguage.googleapis.com/v1beta/models/"
            + "gemini-3.1-flash-lite:generateContent";

    static JSONObject payload(boolean gemini, String jpeg, String language) throws Exception {
        if (!gemini) {
            return new JSONObject().put("type", "quote")
                    .put("data", "data:image/jpeg;base64," + jpeg);
        }
        String prompt = "Write four short original poetic captions"
                + " for this photo in " + language + ". One per line, no numbering, no quotation marks. "
                + "Each line must be at most 48 characters. Do not use | or ;.";
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt))
                .put(new JSONObject().put("inline_data",
                        new JSONObject().put("mime_type", "image/jpeg").put("data", jpeg)));
        return new JSONObject().put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));
    }

    static List<String> parse(boolean gemini, JSONObject response) throws Exception {
        List<String> results = new ArrayList<>();
        if (gemini) {
            JSONArray parts = response.getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts");
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.getJSONObject(i);
                if (part.optBoolean("thought")) continue;
                for (String line : part.optString("text").split("\\r?\\n")) add(results, line);
            }
        } else {
            if (!response.optBoolean("success")) throw new IOException();
            JSONObject data = response.getJSONObject("data");
            JSONArray options = data.getJSONArray("captions");
            for (int i = 0; i < options.length(); i++) add(results, options.getString(i));
        }
        if (results.isEmpty()) throw new IOException();
        return results;
    }

    private static void add(List<String> results, String line) {
        String clean = line.replace('|', ' ').replace(';', ',').trim();
        if (clean.length() > 48) {
            int end = Character.isHighSurrogate(clean.charAt(46)) ? 46 : 47;
            clean = clean.substring(0, end).trim() + "…";
        }
        if (!clean.isEmpty() && results.size() < 8 && !results.contains(clean)) results.add(clean);
    }

    static List<String> request(boolean gemini, String endpoint, String secret,
                                String jpeg, String language) throws Exception {
        URL url = new URL(gemini ? GEMINI : endpoint);
        if (!url.getProtocol().equals("https") || url.getHost().isEmpty() || url.getUserInfo() != null)
            throw new IOException();
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            if (gemini) conn.setRequestProperty("x-goog-api-key", secret);
            else if (!secret.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + secret);
            byte[] body = payload(gemini, jpeg, language).toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = conn.getOutputStream()) { out.write(body); }
            if (conn.getResponseCode() != 200) throw new IOException();
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) != -1;) {
                    if (bytes.size() + n > 262144) throw new IOException();
                    bytes.write(buf, 0, n);
                }
                return parse(gemini, new JSONObject(bytes.toString("UTF-8")));
            }
        } finally {
            conn.disconnect();
        }
    }
}
