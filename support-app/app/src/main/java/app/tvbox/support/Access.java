package app.tvbox.support;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

/**
 * Keeps the remote way in open. The owner and their bot reach this box with ADB; if debugging were switched
 * off, or Android forgot the approved computers after a quiet week, nobody could help without a visit.
 *
 * Needs a permission that only ADB can give, once:
 *   adb shell pm grant app.tvbox.support android.permission.WRITE_SECURE_SETTINGS
 * Without it this class changes nothing and says so in the log.
 */
final class Access {
    private static final String TAG = "TvSupport";
    private static final int JOB_ID = 7;

    private Access() {}

    /** True when this app may write the settings below. */
    static boolean permitted(Context context) {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether debugging is on right now, for the report sent with a help request. */
    static boolean adbOn(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
    }

    /** Puts the three settings back if something changed them. Safe to call often. */
    static void ensure(Context context) {
        if (!permitted(context)) {
            Log.w(TAG, "cannot guard debugging: WRITE_SECURE_SETTINGS not granted");
            return;
        }
        ContentResolver r = context.getContentResolver();
        try {
            // Developer options on, or the debugging switch below is ignored on some builds.
            set(r, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1);
            // Debugging itself (the same switch as Developer options > USB debugging).
            set(r, Settings.Global.ADB_ENABLED, 1);
            // 0 = never forget an approved computer. The default forgets one unused for 7 days.
            set(r, "adb_allowed_connection_time", 0);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not guard debugging: " + e);
        }
    }

    private static void set(ContentResolver r, String key, int want) {
        if (Settings.Global.getInt(r, key, -1) == want) return;
        Settings.Global.putInt(r, key, want);
        Log.i(TAG, "restored " + key + "=" + want);
    }

    /** Checks again every six hours, and after a restart. */
    static void schedule(Context context) {
        JobScheduler js = context.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, Check.class))
                .setPeriodic(6 * 60 * 60 * 1000L).setPersisted(true).build());
    }

    public static class Check extends JobService {
        @Override public boolean onStartJob(JobParameters params) {
            ensure(this);
            return false;
        }
        @Override public boolean onStopJob(JobParameters params) {
            return false;
        }
    }

    public static class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            ensure(context);
            schedule(context);
        }
    }
}
