package app.tvbox.ask;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Hands a request that Jellyfin could not answer to the owner's bot, the same signed way the
 * Help app sends its requests (Hermes "generic V2" webhook: hex HMAC-SHA256 of
 * "<unix seconds>.<body>"). The bot answers by starting AskActivity with a "result" extra.
 */
final class Hermes {
    private static final String TAG = "TvAsk";

    private Hermes() { }

    /** True when the bot accepted the request. Blocks; call off the main thread. */
    static boolean ask(Context context, String query, String heard, String code) {
        String url = context.getString(R.string.webhook_url_ask).trim();
        if (url.isEmpty()) return false;
        try {
            JSONObject o = new JSONObject();
            o.put("event_type", "ask_other_apps");
            o.put("device", context.getString(R.string.device_name));
            o.put("query", query);
            o.put("heard", heard);
            o.put("request_code", code);
            o.put("time", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date()));
            o.put("model", Build.MODEL);
            String json = o.toString();
            String id = UUID.randomUUID().toString();
            for (int attempt = 1; attempt <= 2; attempt++) {
                if (post(url, json, context.getString(R.string.webhook_secret).trim(), id)) return true;
            }
        } catch (Exception e) {
            Log.w(TAG, "could not build the request: " + e);
        }
        return false;
    }

    private static boolean post(String url, String json, String secret, String id) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            if (!secret.isEmpty()) {
                String ts = String.valueOf(System.currentTimeMillis() / 1000);
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                StringBuilder hex = new StringBuilder();
                for (byte b : mac.doFinal((ts + "." + json).getBytes(StandardCharsets.UTF_8))) hex.append(String.format("%02x", b));
                c.setRequestProperty("X-Webhook-Timestamp", ts);
                c.setRequestProperty("X-Webhook-Signature-V2", hex.toString());
            }
            c.setRequestProperty("X-Request-ID", id);
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(bytes);
            }
            int code = c.getResponseCode();
            Log.i(TAG, "webhook answered " + code);
            return code >= 200 && code < 300;
        } catch (Exception e) {
            Log.w(TAG, "webhook failed: " + e);
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
