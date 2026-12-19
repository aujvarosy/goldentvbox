package app.tvbox.support;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The person at the TV presses Help and picks the app that is giving trouble. The box makes sure
 * Tailscale is up, tells the owner's bot which app, and asks her not to touch the remote while
 * the bot looks. The bot answers by starting this activity again with a "result" extra:
 *
 *   am start -n app.tvbox.support/.MainActivity --es result ok   [--es note "..."]
 *   am start -n app.tvbox.support/.MainActivity --es result contact [--es note "..."]
 * With "--es code <request_code from the webhook>" the answer only counts for that request.
 *
 * If no answer comes, WatchService times out and shows the "Contacting …" screen by itself. When the
 * message cannot be delivered at all, the screen tells her to phone instead.
 */
public class MainActivity extends Activity {
    private static final String TAG = "TvSupport";
    private static final String TAILSCALE = "com.tailscale.ipn";
    static final String EXTRA_RESULT = "result";
    static final String EXTRA_NOTE = "note";
    static final String PREFS = "help";
    static final String PREF_APP_LABEL = "app_label";
    static final String PREF_APP_PACKAGE = "app_package";
    /** Short code of the newest help request. The bot sends it back with its result
     *  ("--es code 1234") so an answer meant for an earlier press is ignored. */
    static final String PREF_REQUEST_CODE = "request_code";
    static final String EXTRA_CODE = "code";
    private static final int BG_NEUTRAL = 0xFF10151C;
    private static final int BG_OK = 0xFF0F3D22;
    private static final int BG_FAIL = 0xFF5A1010;
    private static final int BG_WAIT = 0xFF14263F;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private TextView title;
    private TextView body;
    private LinearLayout buttons;
    private ScrollView pickerScroll;
    private GridLayout pickerGrid;
    private volatile boolean working;
    private volatile String requestId = "";
    private String appLabel = "";
    private String appPackage = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = dp(32);
        root.setPadding(pad, pad, pad, pad);

        title = new TextView(this);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title, wrap());

        body = new TextView(this);
        body.setTextColor(0xFFE6E6E6);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(0, 1.2f);
        LinearLayout.LayoutParams bodyLp = wrap();
        bodyLp.topMargin = dp(20);
        root.addView(body, bodyLp);

        pickerGrid = new GridLayout(this);
        pickerGrid.setColumnCount(5);
        pickerScroll = new ScrollView(this);
        pickerScroll.setClipToPadding(false);
        pickerScroll.setPadding(dp(8), dp(12), dp(8), dp(12));
        pickerScroll.addView(pickerGrid);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, 1f);
        gridLp.topMargin = dp(8);
        root.addView(pickerScroll, gridLp);

        buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams btnLp = wrap();
        btnLp.topMargin = dp(20);
        root.addView(buttons, btnLp);

        setContentView(root);
        // Every time Help is opened, make sure the remote way in is still open.
        Access.ensure(this);
        Access.schedule(this);
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        appLabel = p.getString(PREF_APP_LABEL, "");
        appPackage = p.getString(PREF_APP_PACKAGE, "");
        if (!handleResult(getIntent())) showPicker();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleResult(intent)) return;
        if (!working && !WatchService.looking) showPicker();
    }

    /** The bot's answer (or WatchService's timeout). True when the intent carried one. */
    private boolean handleResult(Intent intent) {
        String result = intent == null ? null : intent.getStringExtra(EXTRA_RESULT);
        if (result == null) return false;
        intent.removeExtra(EXTRA_RESULT);
        String code = intent.getStringExtra(EXTRA_CODE);
        String current = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_REQUEST_CODE, "");
        if (code != null && !code.trim().isEmpty() && !code.trim().equals(current)) {
            // An answer to an earlier press (the bot was still working on it): not for this request.
            Log.i(TAG, "ignored a result for request " + code + "; current request is " + current);
            return true;
        }
        String note = intent.getStringExtra(EXTRA_NOTE);
        stopService(new Intent(this, WatchService.class));
        working = false;
        if ("ok".equalsIgnoreCase(result)) showGoodToGo(note); else showContacting(note);
        return true;
    }

    // ---- screens ------------------------------------------------------------------------

    private void showPicker() {
        show(BG_NEUTRAL, "What do you need help with?",
                "Choose the one that is giving you trouble, then press OK.");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        pickerGrid.removeAllViews();
        pickerScroll.setVisibility(View.VISIBLE);
        View first = null;
        for (ResolveInfo app : apps()) {
            String pkg = app.activityInfo.packageName;
            String label = String.valueOf(app.loadLabel(getPackageManager()));
            View tile = tile(label, banner(app), v -> start(label, pkg));
            if (first == null) first = tile;
        }
        buttons.removeAllViews();
        button("Something else", v -> start("the TV", ""));
        button("Never mind", v -> finish());
        if (first != null) first.requestFocus();
    }

    private void showWorking(String step) {
        show(BG_NEUTRAL, "Getting help…", step + "\n\nPlease wait a moment.");
        buttons.removeAllViews();
    }

    /** The bot has the request and is about to drive the TV. */
    private void showLooking() {
        show(BG_WAIT, "Please don't touch the remote while I look.",
                "I am checking " + appLabel + " for you.\nThe screen may change by itself. That is me working."
                        + "\n\nThis can take a minute or two.");
        buttons.removeAllViews();
    }

    private void showGoodToGo(String note) {
        String text = appPackage.isEmpty() ? "Everything looks fine now."
                : appLabel + " should be working again.";
        if (note != null && !note.trim().isEmpty()) text = note.trim();
        show(BG_OK, "You are good to go!", text);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56);
        buttons.removeAllViews();
        Intent launch = appPackage.isEmpty() ? null
                : getPackageManager().getLeanbackLaunchIntentForPackage(appPackage);
        if (launch != null) {
            button("Open " + appLabel, v -> { startActivity(launch); finish(); }).requestFocus();
            button("OK", v -> finish());
        } else {
            button("OK", v -> finish()).requestFocus();
        }
    }

    private void showContacting(String note) {
        String name = getString(R.string.contact_name);
        String text = "I could not fix it by myself, so I have told " + name + ".\n"
                + name + " will help you soon.\n\nIf it is urgent, call " + name + phoneSuffix() + ".";
        if (note != null && !note.trim().isEmpty()) text = note.trim() + "\n\n" + text;
        show(BG_NEUTRAL, "Contacting " + name + "…", text);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 56);
        buttons.removeAllViews();
        button("OK", v -> finish()).requestFocus();
    }

    private void showSent() {
        String name = getString(R.string.contact_name);
        show(BG_OK, name + " has been told.",
                name + " will help you soon. You don't need to do anything."
                        + "\n\nIf it is urgent, call " + name + phoneSuffix() + ".");
        buttons.removeAllViews();
        button("OK", v -> finish()).requestFocus();
    }

    private void showCall() {
        String name = getString(R.string.contact_name).toUpperCase(Locale.ROOT);
        String phone = getString(R.string.contact_phone);
        show(BG_FAIL, "Please CALL " + name + "!",
                (phone.isEmpty() ? "" : phone + "\n\n")
                        + "The TV could not send the message by itself.");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 64);
        buttons.removeAllViews();
        Button ok = button("OK", v -> finish());
        button("Try again", v -> start(appLabel, appPackage));
        ok.requestFocus();
    }

    private void show(int background, String heading, String text) {
        root.setBackgroundColor(background);
        pickerScroll.setVisibility(View.GONE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setText(heading);
        body.setText(text);
    }

    private String phoneSuffix() {
        String phone = getString(R.string.contact_phone);
        return phone.isEmpty() ? "" : " on " + phone;
    }

    // ---- the app picker -----------------------------------------------------------------

    /** Apps with a TV launcher tile, minus the ones she would never ask about. */
    private List<ResolveInfo> apps() {
        Set<String> hidden = new HashSet<>(Arrays.asList(getResources().getStringArray(R.array.hidden_from_help)));
        hidden.add(getPackageName());
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<ResolveInfo> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : getPackageManager().queryIntentActivities(query, 0)) {
            String pkg = r.activityInfo.packageName;
            if (hidden.contains(pkg) || !seen.add(pkg)) continue;
            out.add(r);
        }
        // The apps she uses most come first, in the order given; the rest follow by name.
        List<String> first = Arrays.asList(getResources().getStringArray(R.array.help_first));
        PackageManager pm = getPackageManager();
        Collections.sort(out, (a, b) -> {
            int ia = first.indexOf(a.activityInfo.packageName), ib = first.indexOf(b.activityInfo.packageName);
            if (ia != ib) return (ia < 0 ? Integer.MAX_VALUE : ia) - (ib < 0 ? Integer.MAX_VALUE : ib) < 0 ? -1 : 1;
            return String.valueOf(a.loadLabel(pm)).compareToIgnoreCase(String.valueOf(b.loadLabel(pm)));
        });
        return out;
    }

    private Drawable banner(ResolveInfo app) {
        PackageManager pm = getPackageManager();
        Drawable d = app.activityInfo.loadBanner(pm);
        if (d == null) d = app.activityInfo.applicationInfo.loadBanner(pm);
        return d;
    }

    private View tile(String label, Drawable banner, View.OnClickListener onClick) {
        FrameLayout frame = new FrameLayout(this);
        frame.setFocusable(true);
        frame.setFocusableInTouchMode(true);
        frame.setOnClickListener(onClick);
        frame.setContentDescription(label);
        int w = dp(148), h = dp(83);
        if (banner != null) {
            ImageView image = new ImageView(this);
            image.setImageDrawable(banner);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setClipToOutline(true);
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(dp(12));
            shape.setColor(0xFF222A35);
            image.setBackground(shape);
            frame.addView(image, new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
        } else {
            TextView text = new TextView(this);
            text.setText(label);
            text.setTextColor(Color.WHITE);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            text.setGravity(Gravity.CENTER);
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(dp(12));
            shape.setColor(0xFF2B3442);
            text.setBackground(shape);
            frame.addView(text, new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
        }
        int pad = dp(6);
        frame.setPadding(pad, pad, pad, pad);
        frame.setOnFocusChangeListener((v, focused) -> {
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(dp(16));
            ring.setColor(focused ? Color.WHITE : Color.TRANSPARENT);
            frame.setBackground(ring);
            frame.setScaleX(focused ? 1.1f : 1f);
            frame.setScaleY(focused ? 1.1f : 1f);
            frame.setElevation(focused ? dp(8) : 0);
        });
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.setMargins(dp(8), dp(8), dp(8), dp(8));
        pickerGrid.addView(frame, lp);
        return frame;
    }

    private Button button(String label, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        b.setTextColor(Color.WHITE);
        b.setPadding(dp(40), dp(20), dp(40), dp(20));
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setOnClickListener(onClick);
        b.setOnFocusChangeListener((v, focused) -> style(b, focused));
        style(b, false);
        LinearLayout.LayoutParams lp = wrap();
        lp.leftMargin = dp(16);
        lp.rightMargin = dp(16);
        buttons.addView(b, lp);
        return b;
    }

    private void style(Button b, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(focused ? 0xFFFFFFFF : 0x33FFFFFF);
        b.setBackground(bg);
        b.setTextColor(focused ? Color.BLACK : Color.WHITE);
        b.setScaleX(focused ? 1.08f : 1f);
        b.setScaleY(focused ? 1.08f : 1f);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---- the work -----------------------------------------------------------------------

    private void start(String label, String pkg) {
        if (working) return;
        working = true;
        appLabel = label == null || label.isEmpty() ? "the TV" : label;
        appPackage = pkg == null ? "" : pkg;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(PREF_APP_LABEL, appLabel).putString(PREF_APP_PACKAGE, appPackage).apply();
        showWorking("Checking the connection…");
        new Thread(this::run, "help-request").start();
    }

    private void run() {
        boolean sent = false;
        boolean looking = false;
        try {
            boolean wasUp = tailscaleUp();
            boolean askedTailscale = false;
            if (!wasUp) {
                askedTailscale = true;
                step("Connecting…");
                connectTailscale();
                int wait = getResources().getInteger(R.integer.tailscale_wait_seconds);
                for (int i = 0; i < wait && !tailscaleUp(); i++) SystemClock.sleep(1000);
            }
            String url = getString(R.string.webhook_url).trim();
            if (url.isEmpty()) {
                Log.w(TAG, "webhook_url is empty; nothing sent");
            } else {
                step("Sending your request…");
                requestId = UUID.randomUUID().toString();
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_REQUEST_CODE,
                        String.valueOf(1000 + new java.util.Random().nextInt(9000))).commit();
                String json = payload(wasUp, askedTailscale);
                for (int attempt = 1; attempt <= 3 && !sent; attempt++) {
                    sent = post(url, json);
                    if (!sent && attempt < 3) SystemClock.sleep(3000);
                }
                // The notice above tells the owner. The second route asks the bot to look at the box;
                // only when it accepts do we ask her to leave the remote alone.
                String diagnose = getString(R.string.webhook_url_diagnose).trim();
                if (sent && !diagnose.isEmpty()) {
                    requestId = UUID.randomUUID().toString();
                    looking = post(diagnose, json);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "help request failed", e);
        }
        final boolean ok = sent;
        final boolean bot = looking;
        ui.post(() -> {
            working = false;
            if (isFinishing() || isDestroyed()) return;
            if (!ok) { showCall(); return; }
            if (!bot) { showSent(); return; }
            Intent watch = new Intent(this, WatchService.class).putExtra(PREF_APP_LABEL, appLabel);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(watch); else startService(watch);
            showLooking();
        });
    }

    private void step(String text) {
        ui.post(() -> {
            if (working) showWorking(text);
        });
    }

    /** A VPN transport, or an interface holding a Tailscale address (100.64.0.0/10). */
    private boolean tailscaleUp() {
        if (tailscaleIp() != null) return true;
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
        }
        return false;
    }

    private static String tailscaleIp() {
        return findIp(true);
    }

    private static String lanIp() {
        return findIp(false);
    }

    private static String findIp(boolean tailnet) {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    byte[] b = a.getAddress();
                    boolean cgnat = (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 0x40;
                    if (cgnat == tailnet) return a.getHostAddress();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "could not list interfaces", e);
        }
        return null;
    }

    /** Tailscale's own automation hook: an explicit broadcast that starts its VPN. */
    private void connectTailscale() {
        Intent i = new Intent(TAILSCALE + ".CONNECT_VPN");
        i.setClassName(TAILSCALE, TAILSCALE + ".IPNReceiver");
        sendBroadcast(i);
    }

    private String payload(boolean wasUp, boolean askedTailscale) throws Exception {
        String device = getString(R.string.device_name);
        JSONObject o = new JSONObject();
        o.put("event_type", "help_requested");
        o.put("device", device);
        o.put("app_label", appLabel);
        o.put("app_package", appPackage.isEmpty() ? "none" : appPackage);
        o.put("request_code", getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_REQUEST_CODE, ""));
        o.put("message", "Help was requested on " + device + " with " + appLabel + ".");
        o.put("time", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date()));
        o.put("model", Build.MODEL);
        o.put("android", Build.VERSION.RELEASE);
        o.put("tailscale_ip", tailscaleIp() == null ? JSONObject.NULL : tailscaleIp());
        o.put("lan_ip", lanIp() == null ? JSONObject.NULL : lanIp());
        o.put("tailscale_was_up", wasUp);
        o.put("tailscale_up_now", tailscaleUp());
        o.put("tailscale_connect_sent", askedTailscale);
        o.put("adb_enabled", Access.adbOn(this));
        o.put("adb_guard", Access.permitted(this));
        o.put("uptime_minutes", SystemClock.elapsedRealtime() / 60000);
        StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
        o.put("free_storage_mb", fs.getAvailableBytes() / (1024 * 1024));
        return o.toString();
    }

    private static String hmacHex(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder hex = new StringBuilder();
        for (byte b : mac.doFinal(message.getBytes(StandardCharsets.UTF_8))) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    private boolean post(String url, String json) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            // Hermes "generic V2" webhook auth: hex HMAC-SHA256 of "<unix seconds>.<body>".
            String secret = getString(R.string.webhook_secret).trim();
            if (!secret.isEmpty()) {
                String ts = String.valueOf(System.currentTimeMillis() / 1000);
                c.setRequestProperty("X-Webhook-Timestamp", ts);
                c.setRequestProperty("X-Webhook-Signature-V2", hmacHex(secret, ts + "." + json));
            }
            // Same id on every retry of one press, so the receiver can drop duplicates.
            c.setRequestProperty("X-Request-ID", requestId);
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
