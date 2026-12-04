package com.tara.nawagallery;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import java.util.HashSet;
import java.util.Set;

/**
 * Tells the app when photos or videos are added, deleted or renamed by another app (a file manager,
 * the camera…), so the gallery updates by itself without closing and reopening.
 */
final class MediaWatcher {
    private final Context context;
    private final Runnable onChange;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable fire = new Runnable() { @Override public void run() { onChange.run(); } };
    private final ContentObserver observer = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            // A file manager deleting 50 files sends 50 changes: wait until they stop, then refresh once.
            main.removeCallbacks(fire);
            main.postDelayed(fire, 700);
        }
    };
    private boolean registered;

    MediaWatcher(Context context, Runnable onChange) {
        this.context = context.getApplicationContext();
        this.onChange = onChange;
    }

    void start() {
        if (registered) return;
        try {
            context.getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer);
            context.getContentResolver().registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
            registered = true;
        } catch (Exception ignored) { }
    }

    void stop() {
        main.removeCallbacks(fire);
        if (!registered) return;
        try { context.getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        registered = false;
    }

    /** Every photo and video uri that still exists, or null if the check could not be done. */
    static Set<String> existingUris(Context context) {
        Set<String> result = new HashSet<>();
        if (!collect(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, result)) return null;
        if (!collect(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, result)) return null;
        return result;
    }

    private static boolean collect(Context context, Uri table, Set<String> out) {
        try (Cursor c = context.getContentResolver().query(table, new String[]{MediaStore.MediaColumns._ID}, null, null, null)) {
            if (c == null) return false;
            while (c.moveToNext()) out.add(Uri.withAppendedPath(table, String.valueOf(c.getLong(0))).toString());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** True for a normal gallery item that this watcher can check (not the vault, not a file shared by another app). */
    static boolean isMediaStoreUri(Uri uri) {
        return uri != null && "media".equals(uri.getAuthority());
    }
}
