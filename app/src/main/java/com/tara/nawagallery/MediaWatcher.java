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

    /**
     * Files deleted directly from storage (most file managers) stay listed in Android's media index
     * until it rescans. We remember them here so they are hidden at once, and ask for a rescan.
     */
    static final Set<String> MISSING = java.util.Collections.synchronizedSet(new HashSet<>());

    /** True when the item has a real file path and that file is gone. */
    static boolean fileGone(MediaItem item) {
        return item != null && item.filePath != null && !item.filePath.isEmpty() && !new java.io.File(item.filePath).exists();
    }

    /** Marks the items as gone and asks Android to drop them from its media index. */
    static void forget(Context context, java.util.List<MediaItem> gone) {
        if (gone.isEmpty()) return;
        String[] paths = new String[gone.size()];
        for (int i = 0; i < gone.size(); i++) { MISSING.add(gone.get(i).uri.toString()); paths[i] = gone.get(i).filePath; }
        try { android.media.MediaScannerConnection.scanFile(context.getApplicationContext(), paths, null, null); } catch (Exception ignored) { }
    }

    /** True for a normal gallery item that this watcher can check (not the vault, not a file shared by another app). */
    static boolean isMediaStoreUri(Uri uri) {
        return uri != null && "media".equals(uri.getAuthority());
    }
}
