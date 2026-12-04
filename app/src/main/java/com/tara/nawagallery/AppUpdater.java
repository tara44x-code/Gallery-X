package com.tara.nawagallery;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Updates the app from its GitHub releases: finds the newest version, downloads its APK and hands
 * it to Android's installer, which installs it over the old one (same signing key) keeping all data.
 */
final class AppUpdater {
    private static final String RELEASES = "https://api.github.com/repos/tara44x-code/Gallery-X/releases?per_page=15";
    private static final String PREFS = "app_updater";
    private static final long DAY = 24L * 60 * 60 * 1000;
    static final String ACTION_INSTALL_RESULT = "com.tara.nawagallery.INSTALL_RESULT";

    static final class Release {
        String version, notes, apkUrl;
        long apkSize;
    }

    private final Activity activity;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled;

    AppUpdater(Activity activity) { this.activity = activity; }

    /** Quiet check at most once a day; only speaks up when there is a newer version. */
    void checkDaily() {
        long last = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("last_check", 0);
        if (System.currentTimeMillis() - last < DAY) return;
        check(false);
    }

    /** {@code manual}: the user pressed the button, so also say "you are up to date" or "no internet". */
    void check(boolean manual) {
        if (manual) Toast.makeText(activity, "جارِ البحث عن تحديث…", Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            Release latest = null;
            String error = null;
            try { latest = fetchLatest(); } catch (Exception e) { error = "تأكد من الانترنت وحاول مرة ثانية"; }
            if (error == null) activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("last_check", System.currentTimeMillis()).apply();
            Release found = latest;
            String problem = error;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing()) return;
                String installed = installedVersion(activity);
                if (found != null && compare(found.version, installed) > 0) {
                    String skipped = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("skipped", "");
                    if (!manual && found.version.equals(skipped)) return;
                    offer(found, installed);
                } else if (manual) {
                    Toast.makeText(activity, problem != null ? problem : "عندك آخر إصدار ✓ (" + installed + ")", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void offer(Release r, String installed) {
        String notes = r.notes == null ? "" : r.notes.trim();
        if (notes.length() > 900) notes = notes.substring(0, 900) + "…";
        String size = r.apkSize > 0 ? String.format(java.util.Locale.US, " (%.1f MB)", r.apkSize / 1048576f) : "";
        new AlertDialog.Builder(activity)
                .setTitle("تحديث جديد: " + r.version)
                .setMessage("الإصدار الحالي: " + installed + "\n\nينزل التحديث" + size + " وينضب فوق التطبيق، وتبقى صورك والخزنة والإعدادات مثل ما هي."
                        + (notes.isEmpty() ? "" : "\n\nالجديد:\n" + notes))
                .setPositiveButton("تحديث", (d, w) -> startDownload(r))
                .setNeutralButton("تجاهل هذا الإصدار", (d, w) -> activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("skipped", r.version).apply())
                .setNegativeButton("بعدين", null)
                .show();
    }

    // ------------------------------------------------------------------ GitHub

    private static Release fetchLatest() throws Exception {
        JSONArray list = new JSONArray(readText(RELEASES));
        Release best = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject rel = list.getJSONObject(i);
            if (rel.optBoolean("draft")) continue;
            String tag = rel.optString("tag_name", "");
            String version = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null) continue;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject asset = assets.getJSONObject(j);
                if (!asset.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) continue;
                if (best == null || compare(version, best.version) > 0) {
                    best = new Release();
                    best.version = version;
                    best.notes = rel.optString("body", "");
                    best.apkUrl = asset.optString("browser_download_url");
                    best.apkSize = asset.optLong("size");
                }
                break;
            }
        }
        return best;
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "GalleryX-Updater");
        c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream");
        return c;
    }

    private static String readText(String url) throws Exception {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    /** Compares "3.12.1" style versions number by number. */
    static int compare(String a, String b) {
        String[] x = a == null ? new String[0] : a.replaceAll("[^0-9.]", "").split("\\.");
        String[] y = b == null ? new String[0] : b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    static String installedVersion(Context context) {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (Exception e) { return "0"; }
    }

    // ------------------------------------------------------------------ download and install

    private void startDownload(Release r) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity).setTitle("سماح بالتثبيت")
                    .setMessage("حتى يكدر Gallery X يحدّث نفسه، فعّل «السماح من هذا المصدر» بالصفحة اللي راح تنفتح، وارجع اضغط تحديث مرة ثانية.")
                    .setPositiveButton("فتح الإعدادات", (d, w) -> activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName()))))
                    .setNegativeButton("إلغاء", null).show();
            return;
        }
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(activity, 24), Ui.dp(activity, 16), Ui.dp(activity, 24), Ui.dp(activity, 8));
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        TextView percent = new TextView(activity);
        percent.setGravity(Gravity.CENTER);
        percent.setText("0%");
        box.addView(bar);
        box.addView(percent);
        cancelled = false;
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("جارِ تنزيل " + r.version + "…").setView(box)
                .setCancelable(false).setNegativeButton("إلغاء", (d, w) -> cancelled = true).show();
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        File apk = new File(activity.getCacheDir(), "update.apk");
        worker.execute(() -> {
            boolean ok = false;
            try {
                HttpURLConnection c = open(r.apkUrl);
                long total = c.getContentLengthLong() > 0 ? c.getContentLengthLong() : r.apkSize;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                    byte[] b = new byte[64 * 1024];
                    long done = 0;
                    int n, shown = -1;
                    while ((n = in.read(b)) > 0) {
                        if (cancelled) throw new InterruptedException();
                        out.write(b, 0, n);
                        done += n;
                        int p = total > 0 ? (int) (done * 100 / total) : 0;
                        if (p != shown) {
                            shown = p;
                            int value = p;
                            activity.runOnUiThread(() -> { bar.setProgress(value); percent.setText(value + "%"); });
                        }
                    }
                } finally { c.disconnect(); }
                ok = apk.length() > 100_000;
            } catch (Exception ignored) { }
            boolean done = ok;
            activity.runOnUiThread(() -> {
                activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                try { dialog.dismiss(); } catch (Exception ignored) { }
                if (cancelled) { apk.delete(); return; }
                if (!done) { apk.delete(); Toast.makeText(activity, "تعذر تنزيل التحديث، تأكد من الانترنت", Toast.LENGTH_LONG).show(); return; }
                install(apk);
            });
        });
    }

    private void install(File apk) {
        try {
            PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(activity.getPackageName());
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (InputStream in = new FileInputStream(apk); OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                    byte[] b = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    session.fsync(out);
                }
                Intent result = new Intent(activity, InstallResultReceiver.class).setAction(ACTION_INSTALL_RESULT);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                session.commit(PendingIntent.getBroadcast(activity, id, result, flags).getIntentSender());
            }
            Toast.makeText(activity, "جارِ التثبيت…", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "تعذر تثبيت التحديث", Toast.LENGTH_LONG).show();
        }
    }

    void close() {
        cancelled = true;
        worker.shutdownNow();
    }

    /** Receives the installer's answer: shows Android's confirm screen, or explains a failure. */
    public static final class InstallResultReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { context.startActivity(confirm); } catch (Exception ignored) { }
                }
                return;
            }
            new File(context.getCacheDir(), "update.apk").delete();
            if (status == PackageInstaller.STATUS_SUCCESS) return; // the app restarts as the new version
            String message;
            if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE)
                message = "ما انضب التحديث: النسخة اللي عندك موقّعة بمفتاح غير. احذفها مرة وحدة ونصّب الجديدة، وبعدها التحديث يصير من التطبيق.";
            else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) message = "انلغى التحديث";
            else if (status == PackageInstaller.STATUS_FAILURE_STORAGE) message = "ماكو مساحة كافية للتحديث";
            else message = "تعذر تثبيت التحديث";
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
        }
    }
}
