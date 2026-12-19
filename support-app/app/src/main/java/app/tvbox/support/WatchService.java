package app.tvbox.support;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * Runs while the bot is looking at the TV. It keeps a "please don't touch the remote" banner on
 * top of whatever app the bot opens, and if the bot never answers it shows the "Contacting …" screen
 * by itself, so nobody is left watching a banner.
 */
public class WatchService extends Service {
    private static final String TAG = "TvSupport";
    private static final String CHANNEL = "help";
    static volatile boolean looking;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::onTimeout;
    private TextView banner;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String label = intent == null ? null : intent.getStringExtra(MainActivity.PREF_APP_LABEL);
        if (label == null || label.isEmpty()) label = "the TV";
        looking = true;
        startForeground(1, notification(label));
        showBanner("Please don't touch the remote — I am checking " + label + " for you…");
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, getResources().getInteger(R.integer.look_timeout_seconds) * 1000L);
        return START_NOT_STICKY;
    }

    private Notification notification(String label) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Help", NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setContentTitle("Help").setContentText("Checking " + label)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build();
    }

    private void showBanner(String text) {
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "no overlay permission; the banner is not shown (appops set SYSTEM_ALERT_WINDOW allow)");
            return;
        }
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (banner == null) {
            banner = new TextView(this);
            banner.setTextColor(Color.WHITE);
            banner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            banner.setTypeface(Typeface.DEFAULT_BOLD);
            banner.setGravity(Gravity.CENTER);
            banner.setBackgroundColor(0xE6143A6B);
            int pad = Math.round(14 * getResources().getDisplayMetrics().density);
            banner.setPadding(pad, pad, pad, pad);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP;
            try {
                wm.addView(banner, lp);
            } catch (RuntimeException e) {
                Log.w(TAG, "could not show the banner: " + e);
                banner = null;
                return;
            }
        }
        banner.setText(text);
    }

    private void onTimeout() {
        Log.w(TAG, "no answer from the bot in time; showing the contacting screen");
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_RESULT, "contact"));
        stopSelf();
    }

    @Override
    public void onDestroy() {
        looking = false;
        handler.removeCallbacks(timeout);
        if (banner != null) {
            try {
                ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(banner);
            } catch (RuntimeException ignored) {
            }
            banner = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
