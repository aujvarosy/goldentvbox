package app.tvbox.ask;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "What would you like to watch?" She opens Ask (its tile, or the remote button mapped to it),
 * says a title, and gets the matching movies and shows from Jellyfin as posters. OK on one
 * opens its page in the player app, where she presses Play. A show named in config.xml
 * "episode_shows" shows its episodes instead, the newest chosen, and OK plays one.
 *
 * The microphone is the remote's. Google's remote service switches it on by itself when the
 * box's standard speech recognizer starts listening, but only straight after a key press on the
 * remote. Opening Ask is such a press; when that is not enough the screen asks for OK first.
 *
 * Test from a computer (no key press, so the microphone stays off): add a title to skip listening:
 *   am start -n app.tvbox.ask/.AskActivity --es say "country file"
 * Logged under the tag TvAsk.
 */
public class AskActivity extends Activity implements RecognitionListener {
    private static final String TAG = "TvAsk";
    private static final int BG = 0xFF10203A;
    private static final long LISTEN_TIMEOUT_MS = 9000;
    /** Width of an episode's picture, in dp. */
    private static final int EPISODE_WIDTH = 240;
    private static final String PREFS = "ask";
    private static final String PREF_CODE = "request_code";
    private static final String PREF_QUERY = "query";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newFixedThreadPool(4);
    private LinearLayout root;
    private TextView title;
    private TextView body;
    private HorizontalScrollView scroll;
    private LinearLayout row;
    private LinearLayout buttons;
    private SpeechRecognizer recognizer;
    private AudioFocusRequest focus;
    private Jellyfin jellyfin;
    private boolean listening;
    private boolean firstTry = true;
    private String partial = "";
    private int generation;
    private final Runnable hermesTimeout = () -> {
        Log.w(TAG, "no answer from the bot in time");
        ++generation;
        clear();
        show("I couldn't find it in time", "Looking in your other apps took too long.\n\nI have told " + getString(R.string.contact_name) + ".");
        button("Ask for something else", v -> { firstTry = false; listen(); }).requestFocus();
        button("Close", v -> finish());
    };
    private final Runnable listenTimeout = () -> {
        if (listening) {
            Log.w(TAG, "nothing heard in time");
            stopListening();
            if (partial.trim().isEmpty()) askForOk("I didn't hear anything."); else heard(partial);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        jellyfin = new Jellyfin(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(BG);
        root.setPadding(dp(48), dp(20), dp(48), dp(20));

        title = text(34, true);
        body = text(24, false);
        root.addView(title, wrap());
        root.addView(body, wrap());

        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setPadding(dp(16), dp(18), dp(16), dp(10));
        scroll.addView(row);
        // As wide as its posters, so a few sit in the middle; more than fit scroll sideways.
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(scroll, sl);

        buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bl = wrap();
        bl.topMargin = dp(12);
        root.addView(buttons, bl);
        setContentView(root);
        begin(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        firstTry = true;
        begin(intent);
    }

    private void begin(Intent intent) {
        if (handleResult(intent)) return;
        String say = intent == null ? null : intent.getStringExtra("say");
        if (say != null && !say.trim().isEmpty()) heard(say); else listen();
    }

    // ---- listening ----------------------------------------------------------------------

    private void listen() {
        stopListening();
        cancelRequest();
        generation++;
        clear();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "no RECORD_AUDIO permission (pm grant app.tvbox.ask android.permission.RECORD_AUDIO)");
            show("I can't listen yet", "The microphone has not been switched on for Ask.");
            button("Close", v -> finish()).requestFocus();
            return;
        }
        show("What would you like to watch?", "Starting…");
        // Wholphin's voice search does the same two things before it listens (VoiceInputManager.kt).
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setOnAudioFocusChangeListener(change -> { }, ui).build();
        am.requestAudioFocus(focus);
        partial = "";
        listening = true;
        recognizer = SpeechRecognizer.createSpeechRecognizer(getApplicationContext());
        recognizer.setRecognitionListener(this);
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1));
        ui.postDelayed(listenTimeout, LISTEN_TIMEOUT_MS);
    }

    private void stopListening() {
        listening = false;
        ui.removeCallbacks(listenTimeout);
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (RuntimeException ignored) {
            }
            recognizer = null;
        }
        if (focus != null) {
            ((AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocusRequest(focus);
            focus = null;
        }
    }

    /** Nothing was heard. A press of OK on the remote is what switches its microphone on. */
    private void askForOk(String why) {
        clear();
        show(why, "Press OK, then say what you want to watch.");
        button("Speak", v -> { firstTry = false; listen(); }).requestFocus();
        button("Close", v -> finish());
    }

    @Override public void onReadyForSpeech(Bundle params) {
        Log.i(TAG, "ready for speech");
        if (listening) show("What would you like to watch?", "Listening…");
    }

    @Override public void onBeginningOfSpeech() {
        Log.i(TAG, "speech began");
    }

    @Override public void onRmsChanged(float rmsdB) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEvent(int eventType, Bundle params) { }

    @Override public void onEndOfSpeech() {
        if (listening) body.setText(partial.isEmpty() ? "Got it…" : partial);
    }

    @Override public void onPartialResults(Bundle results) {
        ArrayList<String> said = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (!listening || said == null || said.isEmpty() || said.get(0).isEmpty()) return;
        partial = said.get(0);
        body.setText(partial);
    }

    @Override public void onError(int error) {
        Log.w(TAG, "recognizer error " + error + (firstTry ? " (first try)" : ""));
        if (!listening) return;
        stopListening();
        if (!partial.trim().isEmpty()) {
            heard(partial);
        } else if (firstTry) {
            // Opened without a fresh press on the remote: its microphone stayed off.
            firstTry = false;
            askForOk("What would you like to watch?");
        } else {
            askForOk("I didn't catch that.");
        }
    }

    @Override public void onResults(Bundle results) {
        ArrayList<String> said = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        Log.i(TAG, "results=" + said);
        if (!listening) return;
        stopListening();
        String text = said == null || said.isEmpty() ? partial : said.get(0);
        if (text == null || text.trim().isEmpty()) askForOk("I didn't catch that."); else heard(text);
    }

    // ---- searching ----------------------------------------------------------------------

    private void heard(String said) {
        final String text = said.trim();
        cancelRequest();
        if (openShortcut(text)) return;
        search(text);
    }

    /** One of the shows in config.xml "shortcuts": open it in its app at once. */
    private boolean openShortcut(String text) {
        String want = shortcutKey(Jellyfin.clean(text));
        for (String entry : getResources().getStringArray(R.array.shortcuts)) {
            String[] part = entry.split("\\|");
            if (part.length < 2 || !shortcutKey(part[0]).equals(want)) continue;
            // No address: the app is simply opened (TiviMate takes no links).
            final String pkg = part[1].trim(), url = part.length > 2 ? part[2].trim() : "";
            final boolean reset = part.length > 3 && "reset".equals(part[3].trim());
            String app = pkg;
            try {
                app = String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)));
            } catch (PackageManager.NameNotFoundException e) {
                Log.w(TAG, "shortcut app is not installed: " + pkg);
                return false;
            }
            final int mine = ++generation;
            clear();
            show("I heard: “" + text + "”", url.isEmpty() ? "Opening " + app + "…" : "Opening it on " + app + "…");
            Log.i(TAG, "shortcut \"" + text + "\" -> " + pkg + (reset ? " (reset)" : ""));
            if (reset) {
                // Ask is in front, so the other app is in the background and may be ended.
                ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(pkg);
            }
            ui.postDelayed(() -> {
                if (mine != generation || isFinishing() || isDestroyed()) return;
                try {
                    Intent open = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(pkg);
                    if (url.isEmpty()) {
                        open = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
                        if (open == null) open = getPackageManager().getLaunchIntentForPackage(pkg);
                        if (open == null) throw new IllegalStateException("no launcher entry for " + pkg);
                    }
                    startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | (reset ? Intent.FLAG_ACTIVITY_CLEAR_TASK : 0)));
                    finish();
                } catch (RuntimeException e) {
                    Log.w(TAG, "shortcut failed, searching instead: " + e);
                    search(text);
                }
            }, 1200);
            return true;
        }
        return false;
    }

    /** Words only, lower case, without a leading "the" or a trailing "on hulu" and the like. */
    private static String shortcutKey(String s) {
        String k = s.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9 ]", "").replaceAll("\\s+", " ").trim();
        k = k.replaceAll(" (on|in|from) [a-z0-9+ ]+$", "");
        if (k.startsWith("the ")) k = k.substring(4);
        return k.trim();
    }

    private void search(String text) {
        final int mine = ++generation;
        clear();
        show("I heard: “" + text + "”", "Looking in your movies and shows…");
        work.execute(() -> {
            List<Jellyfin.Item> found = null;
            String problem = null;
            try {
                found = jellyfin.search(text, getResources().getInteger(R.integer.max_results));
            } catch (Exception e) {
                Log.w(TAG, "search failed: " + e);
                problem = String.valueOf(e.getMessage());
            }
            final List<Jellyfin.Item> items = found;
            final String err = problem;
            ui.post(() -> {
                if (mine != generation || isFinishing() || isDestroyed()) return;
                if (items == null) showProblem(text, err); else showResults(text, items);
            });
        });
    }

    private void showResults(String text, List<Jellyfin.Item> items) {
        clear();
        Log.i(TAG, "\"" + text + "\" -> " + items.size() + " title(s)");
        if (items.isEmpty()) {
            if (otherApps()) {
                askHermes(text);
                return;
            }
            show("I heard: “" + text + "”", "I couldn't find that in your movies and shows.");
            button("Try again", v -> { firstTry = false; listen(); }).requestFocus();
            button("Close", v -> finish());
            return;
        }
        // A show with an episode chooser, and clearly the one she asked for: straight to its episodes.
        for (Jellyfin.Item item : items) {
            if (episodeShow(item) && (items.size() == 1 || item.score == 100)) {
                showEpisodes(text, item, items);
                return;
            }
        }
        showTitles(text, items);
    }

    private void showTitles(String text, List<Jellyfin.Item> items) {
        clear();
        show("I heard: “" + text + "”",
                items.size() == 1 ? "Press OK to open it." : "Choose one, then press OK.");
        View first = null;
        final int mine = generation;
        for (Jellyfin.Item item : items) {
            View tile = tile(item, mine, v -> {
                if (episodeShow(item)) showEpisodes(text, item, items); else open(item);
            });
            if (first == null) first = tile;
        }
        scroll.setVisibility(View.VISIBLE);
        scroll.scrollTo(0, 0);
        if (otherApps()) button("Not these — look in my other apps", v -> askHermes(text));
        button("Try again", v -> { firstTry = false; listen(); });
        button("Close", v -> finish());
        if (first != null) first.requestFocus();
    }

    // ---- a show's episodes ---------------------------------------------------------------

    /** One of the shows in config.xml "episode_shows": she chooses an episode here. */
    private boolean episodeShow(Jellyfin.Item item) {
        if (!"Series".equals(item.type)) return false;
        String name = showKey(item.name);
        for (String entry : getResources().getStringArray(R.array.episode_shows)) {
            if (!name.isEmpty() && showKey(entry).equals(name)) return true;
        }
        return false;
    }

    /** Letters and digits only, without a leading "the". */
    private static String showKey(String s) {
        String k = s.trim().toLowerCase(java.util.Locale.US);
        if (k.startsWith("the ")) k = k.substring(4);
        return Jellyfin.letters(k);
    }

    /** The show's episodes, oldest to newest with the newest chosen; left goes back to earlier ones. */
    private void showEpisodes(String text, Jellyfin.Item show, List<Jellyfin.Item> titles) {
        final int mine = ++generation;
        clear();
        show(show.name, "Finding the newest episodes…");
        work.execute(() -> {
            List<Jellyfin.Episode> found = null;
            try {
                found = jellyfin.episodes(show.id, getResources().getInteger(R.integer.episode_count));
            } catch (Exception e) {
                Log.w(TAG, "episodes failed: " + e);
            }
            final List<Jellyfin.Episode> episodes = found;
            ui.post(() -> {
                if (mine != generation || isFinishing() || isDestroyed()) return;
                Log.i(TAG, show.name + " -> " + (episodes == null ? "no answer" : episodes.size() + " episode(s)"));
                if (episodes == null || episodes.isEmpty()) {
                    // Nothing to choose from here: the show's own page, as for any other show.
                    open(show);
                    return;
                }
                clear();
                show(show.name, episodes.size() == 1 ? "Press OK to play it."
                        : "The newest one is chosen. Press OK to play it,\nor go left for earlier ones.");
                // Oldest on the left, newest at the right end, like a calendar.
                View newest = null;
                for (int i = episodes.size() - 1; i >= 0; i--) {
                    Jellyfin.Episode episode = episodes.get(i);
                    String caption = i > 0 ? episode.caption
                            : episode.caption.isEmpty() ? "Newest" : "Newest · " + episode.caption;
                    newest = episodeTile(episode, caption, mine);
                }
                // Only whole episodes in view, never a sliver of the next one at the edge.
                int each = dp(EPISODE_WIDTH) + 2 * dp(8) + 2 * dp(10);
                int room = root.getWidth() - root.getPaddingLeft() - root.getPaddingRight()
                        - scroll.getPaddingLeft() - scroll.getPaddingRight();
                int inView = Math.max(1, Math.min(episodes.size(), room / each));
                scroll.getLayoutParams().width = inView * each + scroll.getPaddingLeft() + scroll.getPaddingRight();
                // The row moves one whole episode at a time, for the same reason.
                // The scroll view also moves by itself on a key press, so this goes after it.
                final int[] leftmost = {episodes.size() - inView};
                for (int i = 0; i < row.getChildCount(); i++) {
                    final int index = i;
                    final View tile = row.getChildAt(i);
                    final View.OnFocusChangeListener ring = tile.getOnFocusChangeListener();
                    tile.setOnFocusChangeListener((v, focused) -> {
                        ring.onFocusChange(v, focused);
                        if (!focused) return;
                        leftmost[0] = Math.max(index - inView + 1, Math.min(index, leftmost[0]));
                        scroll.post(() -> {
                            if (mine == generation) scroll.smoothScrollTo(leftmost[0] * each, 0);
                        });
                    });
                }
                scroll.setVisibility(View.VISIBLE);
                // Once the row has its width: show its right end.
                scroll.post(() -> {
                    if (mine == generation) scroll.scrollTo(row.getWidth(), 0);
                });
                if (titles.size() > 1) button("Something else", v -> { ++generation; showTitles(text, titles); });
                button("Try again", v -> { firstTry = false; listen(); });
                button("Close", v -> finish());
                newest.requestFocus();
            });
        });
    }

    /** Plays the episode, from where she stopped if she had started it. */
    private void play(Jellyfin.Episode episode) {
        Log.i(TAG, "playing episode " + episode.name + " (" + episode.id + ")");
        String action = getString(R.string.player_play_action).trim();
        Intent i = new Intent(action.isEmpty() ? Intent.ACTION_VIEW : action)
                .setComponent(new ComponentName(getString(R.string.player_package), getString(R.string.player_activity)))
                .putExtra("itemId", episode.id)
                .putExtra("position", episode.positionMs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            finish();
        } catch (RuntimeException e) {
            Log.w(TAG, "could not open the player: " + e);
            body.setText("I couldn't play that one.");
        }
    }

    private void showProblem(String text, String err) {
        clear();
        show("I heard: “" + text + "”", "I can't reach your movies and shows right now.");
        Log.w(TAG, "problem: " + err);
        button("Try again", v -> heard(text)).requestFocus();
        button("Close", v -> finish());
    }

    // ---- her other apps, through the bot ------------------------------------------------

    /**
     * Which request the bot may still act on, in a file adb can read
     * (/sdcard/Android/data/app.tvbox.ask/files/request_code). Empty: none. The bot checks it
     * right before it opens an app, so a run for something she no longer wants does nothing.
     */
    private void setCurrentRequest(String code) {
        java.io.File dir = getExternalFilesDir(null);
        if (dir == null) return;
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(dir, "request_code"))) {
            out.write(code.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            Log.w(TAG, "could not record the current request: " + e);
        }
    }

    /** She asked for something else, or stopped: whatever the bot is still doing is off. */
    private void cancelRequest() {
        ui.removeCallbacks(hermesTimeout);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_CODE, "").commit();
        setCurrentRequest("");
    }

    private boolean otherApps() {
        return !getString(R.string.webhook_url_ask).trim().isEmpty();
    }

    /** Not in Jellyfin (or not what she wanted): the bot looks in her other apps and opens it. */
    private void askHermes(String text) {
        final int mine = ++generation;
        final String code = String.valueOf(1000 + new java.util.Random().nextInt(9000));
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(PREF_CODE, code).putString(PREF_QUERY, text).commit();
        setCurrentRequest(code);
        clear();
        show("Looking in your other apps…", "“" + text + "”\n\nThis can take a minute or two.\nI will open it when I find it.");
        button("Stop looking", v -> { cancelRequest(); finish(); }).requestFocus();
        ui.removeCallbacks(hermesTimeout);
        work.execute(() -> {
            boolean sent = Hermes.ask(this, Jellyfin.clean(text), text, code);
            Log.i(TAG, "asked the bot for \"" + text + "\" (code " + code + "): " + (sent ? "accepted" : "FAILED"));
            ui.post(() -> {
                if (mine != generation || isFinishing() || isDestroyed()) return;
                if (!sent) {
                    clear();
                    show("I heard: “" + text + "”", "I can't look in your other apps right now.");
                    button("Try again", v -> askHermes(text)).requestFocus();
                    button("Close", v -> finish());
                } else {
                    ui.postDelayed(hermesTimeout, getResources().getInteger(R.integer.other_apps_timeout_seconds) * 1000L);
                }
            });
        });
    }

    /**
     * The bot's answer, sent by starting this activity:
     *   am start -n app.tvbox.ask/.AskActivity --es result opening --es note "Found it on Paramount+." --es code 1234
     *   am start -n app.tvbox.ask/.AskActivity --es result none [--es note "..."] --es code 1234
     * "opening" comes just before the bot opens the app; "none" when it is nowhere. An answer
     * whose code is not the current request's is ignored.
     */
    private boolean handleResult(Intent intent) {
        String result = intent == null ? null : intent.getStringExtra("result");
        if (result == null) return false;
        intent.removeExtra("result");
        android.content.SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String code = intent.getStringExtra("code");
        if (code != null && !code.trim().isEmpty() && !code.trim().equals(p.getString(PREF_CODE, ""))) {
            Log.i(TAG, "ignored a result for request " + code);
            return true;
        }
        String note = intent.getStringExtra("note");
        String text = p.getString(PREF_QUERY, "");
        Log.i(TAG, "bot result: " + result + " note=" + note);
        ++generation;
        ui.removeCallbacks(hermesTimeout);
        stopListening();
        clear();
        if ("opening".equalsIgnoreCase(result)) {
            show("Found it!", note == null || note.trim().isEmpty() ? "Opening it now…" : note.trim());
            // The bot opens the app next, which puts Ask in the background; close anyway after a while.
            ui.postDelayed(this::finish, 20000);
        } else {
            String name = getString(R.string.contact_name);
            show("I couldn't find “" + text + "”",
                    (note == null || note.trim().isEmpty() ? "It isn't in your movies or in your other apps." : note.trim())
                            + "\n\nI have told " + name + ".");
            button("Ask for something else", v -> { firstTry = false; listen(); }).requestFocus();
            button("Close", v -> finish());
        }
        return true;
    }

    private void open(Jellyfin.Item item) {
        Log.i(TAG, "opening " + item.type + " " + item.name + " (" + item.id + ")");
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setComponent(new ComponentName(getString(R.string.player_package), getString(R.string.player_activity)))
                .putExtra("itemId", item.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            finish();
        } catch (RuntimeException e) {
            Log.w(TAG, "could not open the player: " + e);
            body.setText("I couldn't open that one.");
        }
    }

    // ---- views --------------------------------------------------------------------------

    private View tile(Jellyfin.Item item, int mine, View.OnClickListener onClick) {
        ImageView poster = card(item.name, item.caption(), dp(132), dp(198), onClick);
        work.execute(() -> {
            Bitmap bmp = jellyfin.poster(item, dp(198));
            if (bmp != null) ui.post(() -> {
                if (mine == generation) poster.setImageBitmap(bmp);
            });
        });
        return (View) poster.getParent();
    }

    private View episodeTile(Jellyfin.Episode episode, String caption, int mine) {
        ImageView picture = card(episode.name, caption, dp(EPISODE_WIDTH), dp(135), v -> play(episode));
        work.execute(() -> {
            Bitmap bmp = jellyfin.picture(episode, dp(135));
            if (bmp != null) ui.post(() -> {
                if (mine == generation) picture.setImageBitmap(bmp);
            });
        });
        return (View) picture.getParent();
    }

    /** Adds a card to the row: a picture with a name and a caption under it. Returns the picture. */
    private ImageView card(String title, String caption, int width, int height, View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setFocusable(true);
        card.setFocusableInTouchMode(true);
        card.setContentDescription(title);
        int pad = dp(8);
        card.setPadding(pad, pad, pad, pad);

        ImageView poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable blank = new GradientDrawable();
        blank.setCornerRadius(dp(10));
        blank.setColor(0xFF24344F);
        poster.setBackground(blank);
        poster.setClipToOutline(true);
        card.addView(poster, new LinearLayout.LayoutParams(width, height));

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(Color.WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT);
        nl.topMargin = dp(8);
        card.addView(name, nl);

        TextView kind = new TextView(this);
        kind.setText(caption);
        kind.setTextColor(0xFFB8C4D8);
        kind.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        kind.setGravity(Gravity.CENTER);
        card.addView(kind, new LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT));

        card.setOnClickListener(onClick);
        card.setOnFocusChangeListener((v, focused) -> {
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(dp(14));
            ring.setColor(focused ? 0x33FFFFFF : Color.TRANSPARENT);
            ring.setStroke(dp(3), focused ? Color.WHITE : Color.TRANSPARENT);
            card.setBackground(ring);
            card.setScaleX(focused ? 1.08f : 1f);
            card.setScaleY(focused ? 1.08f : 1f);
        });
        LinearLayout.LayoutParams cl = wrap();
        cl.leftMargin = dp(10);
        cl.rightMargin = dp(10);
        row.addView(card, cl);
        return poster;
    }

    private Button button(String label, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setPadding(dp(32), dp(12), dp(32), dp(12));
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setOnClickListener(onClick);
        b.setOnFocusChangeListener((v, focused) -> style(b, focused));
        style(b, false);
        LinearLayout.LayoutParams lp = wrap();
        lp.leftMargin = dp(14);
        lp.rightMargin = dp(14);
        buttons.addView(b, lp);
        return b;
    }

    private void style(Button b, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(focused ? 0xFFFFFFFF : 0x33FFFFFF);
        b.setBackground(bg);
        b.setTextColor(focused ? Color.BLACK : Color.WHITE);
    }

    private TextView text(int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setTextColor(bold ? Color.WHITE : 0xFFE6E6E6);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private void show(String heading, String text) {
        title.setText(heading);
        body.setText(text);
    }

    private void clear() {
        row.removeAllViews();
        buttons.removeAllViews();
        scroll.getLayoutParams().width = LinearLayout.LayoutParams.WRAP_CONTENT;
        scroll.setVisibility(View.GONE);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Leaving Ask (Home, or a title was opened): never keep the microphone open behind another app.
        if (listening) stopListening();
        ui.removeCallbacks(hermesTimeout);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        stopListening();
        work.shutdownNow();
        super.onDestroy();
    }
}
