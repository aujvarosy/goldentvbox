package app.tvbox.ask;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The little of Jellyfin's API that Ask needs: sign in as the configured user, find movies and
 * shows by what was said, and fetch posters. Calls block; use them off the main thread.
 */
final class Jellyfin {
    private static final String TAG = "TvAsk";
    private static final String PREFS = "jellyfin";
    /** Words people say around a title that are not part of it. */
    private static final String[] LEAD_INS = {
            "i want to watch ", "i would like to watch ", "i'd like to watch ", "can you play ", "can i watch ",
            "please play ", "put on ", "show me ", "look for ", "search for ", "find ", "play ", "watch ", "open "};

    static final class Item {
        String id;
        String name;
        String type;
        int year;
        boolean hasPoster;
        int score;

        String caption() {
            String kind = "Series".equals(type) ? "Show" : "Movie";
            return year > 0 ? year + " · " + kind : kind;
        }
    }

    private final Context context;
    private final String base;
    private final SharedPreferences prefs;

    Jellyfin(Context context) {
        this.context = context.getApplicationContext();
        this.base = context.getString(R.string.jellyfin_url).trim().replaceAll("/+$", "");
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Titles matching what was said, best first. Empty when there are none. */
    List<Item> search(String said, int limit) throws Exception {
        String phrase = clean(said);
        Map<String, Item> found = new LinkedHashMap<>();
        for (String term : terms(phrase)) {
            JSONArray items = items(term);
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.getJSONObject(i);
                Item it = new Item();
                it.id = o.getString("Id");
                it.name = o.optString("Name", "");
                it.type = o.optString("Type", "");
                it.year = o.optInt("ProductionYear", 0);
                JSONObject tags = o.optJSONObject("ImageTags");
                it.hasPoster = tags != null && tags.has("Primary");
                it.score = score(phrase, it.name);
                if (it.score > 0 && !found.containsKey(it.id)) found.put(it.id, it);
            }
        }
        List<Item> out = new ArrayList<>(found.values());
        Collections.sort(out, (a, b) -> a.score != b.score ? b.score - a.score : a.name.compareToIgnoreCase(b.name));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    /** What was said, without "play", "put on" and the like, and without end punctuation. */
    static String clean(String said) {
        String s = said.trim().toLowerCase(Locale.US).replaceAll("[.?!]+$", "").trim();
        boolean again = true;
        while (again) {
            again = false;
            for (String lead : LEAD_INS) {
                if (s.startsWith(lead) && s.length() > lead.length()) {
                    s = s.substring(lead.length()).trim();
                    again = true;
                }
            }
        }
        return s;
    }

    /**
     * Searches to run. Jellyfin matches the words as typed, and speech splits or joins words
     * ("country file" for "Countryfile"), so the phrase is also tried joined up and word by word.
     */
    static List<String> terms(String phrase) {
        Set<String> out = new LinkedHashSet<>();
        out.add(phrase);
        String[] words = phrase.split("\\s+");
        if (words.length > 1) {
            out.add(phrase.replace(" ", ""));
            int added = 0;
            for (String w : words) {
                if (w.length() >= 4 && !"the".equals(w) && added < 3) {
                    out.add(w);
                    added++;
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** 0 = not what she asked for. Letters and digits only are compared. */
    static int score(String phrase, String name) {
        String q = letters(phrase), n = letters(name);
        if (q.isEmpty() || n.isEmpty()) return 0;
        if (n.equals(q)) return 100;
        if (n.startsWith(q)) return 90;
        if (n.contains(q)) return 80;
        if (q.contains(n) && n.length() >= 4) return 70;
        // Otherwise her words must be whole words of the title ("king" is not in "Kingdom").
        Set<String> inName = new LinkedHashSet<>();
        for (String w : name.toLowerCase(Locale.US).split("[^a-z0-9]+")) if (!w.isEmpty()) inName.add(w);
        int counted = 0, hit = 0;
        for (String w : phrase.split("\\s+")) {
            String lw = letters(w);
            if (lw.length() < 2 || "the".equals(lw) || "and".equals(lw) || "of".equals(lw)) continue;
            counted++;
            if (inName.contains(lw)) hit++;
        }
        if (counted == 0 || hit == 0) return 0;
        // One or two words: all of them. Longer requests: at most one word may be missing or misheard.
        boolean enough = counted <= 2 ? hit == counted : hit >= counted - 1;
        return enough ? 30 + 30 * hit / counted : 0;
    }

    private static String letters(String s) {
        return s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private JSONArray items(String term) throws Exception {
        String path = "/Items?userId=" + Uri.encode(userId()) + "&searchTerm=" + Uri.encode(term)
                + "&Recursive=true&IncludeItemTypes=Movie,Series&Limit=25&Fields=ProductionYear"
                + "&EnableTotalRecordCount=false";
        JSONObject r = new JSONObject(new String(get(path), StandardCharsets.UTF_8));
        JSONArray items = r.optJSONArray("Items");
        return items == null ? new JSONArray() : items;
    }

    Bitmap poster(Item item, int height) {
        if (!item.hasPoster) return null;
        try {
            byte[] bytes = get("/Items/" + item.id + "/Images/Primary?maxHeight=" + height + "&quality=85");
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            Log.w(TAG, "no poster for " + item.name + ": " + e);
            return null;
        }
    }

    // ---- plumbing -----------------------------------------------------------------------

    private String userId() throws Exception {
        if (prefs.getString("token", "").isEmpty()) signIn();
        return prefs.getString("user_id", "");
    }

    private synchronized void signIn() throws Exception {
        JSONObject body = new JSONObject();
        body.put("Username", context.getString(R.string.jellyfin_user));
        body.put("Pw", context.getString(R.string.jellyfin_password));
        HttpURLConnection c = open("/Users/AuthenticateByName", "");
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("Jellyfin refused the sign-in (HTTP " + code + ")");
            JSONObject r = new JSONObject(new String(read(c.getInputStream()), StandardCharsets.UTF_8));
            prefs.edit().putString("token", r.getString("AccessToken"))
                    .putString("user_id", r.getJSONObject("User").getString("Id")).commit();
            Log.i(TAG, "signed in to Jellyfin");
        } finally {
            c.disconnect();
        }
    }

    private byte[] get(String path) throws Exception {
        for (int attempt = 0; ; attempt++) {
            String token = prefs.getString("token", "");
            if (token.isEmpty()) {
                signIn();
                token = prefs.getString("token", "");
            }
            HttpURLConnection c = open(path, token);
            try {
                int code = c.getResponseCode();
                if (code == 401 && attempt == 0) {
                    // The saved session was removed on the server: sign in again once.
                    prefs.edit().remove("token").commit();
                    continue;
                }
                if (code != 200) throw new IOException("Jellyfin answered HTTP " + code);
                return read(c.getInputStream());
            } finally {
                c.disconnect();
            }
        }
    }

    private HttpURLConnection open(String path, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(10000);
        String auth = "MediaBrowser Client=\"Ask\", Device=\"TV box\", DeviceId=\"tvbox-ask\", Version=\"1.0\"";
        if (!token.isEmpty()) auth += ", Token=\"" + token + "\"";
        c.setRequestProperty("Authorization", auth);
        c.setRequestProperty("Accept", "application/json");
        return c;
    }

    private static byte[] read(InputStream in) throws IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = s.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
