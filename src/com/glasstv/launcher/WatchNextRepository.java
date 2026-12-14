package com.glasstv.launcher;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads Android TV's native Watch Next database defensively.
 * Returns an empty list rather than crashing if a TV restricts provider queries.
 */
public final class WatchNextRepository {

    private static final Uri WATCH_NEXT_URI = Uri.parse("content://android.media.tv/watch_next_program");

    public static final class WatchNextItem {
        public final String packageName;
        public final String title;
        public final String description;
        public final String posterArtUri;
        public final String intentUri;
        public final int playbackPositionMillis;
        public final int durationMillis;

        public WatchNextItem(String packageName, String title, String description, String posterArtUri,
                             String intentUri, int playbackPositionMillis, int durationMillis) {
            this.packageName = packageName;
            this.title = title;
            this.description = description;
            this.posterArtUri = posterArtUri;
            this.intentUri = intentUri;
            this.playbackPositionMillis = playbackPositionMillis;
            this.durationMillis = durationMillis;
        }

        public int progressPercent() {
            if (durationMillis <= 0 || playbackPositionMillis <= 0) {
                return 0;
            }
            return Math.min(100, Math.max(0, (int) ((playbackPositionMillis * 100L) / durationMillis)));
        }
    }

    private WatchNextRepository() {
    }

    public static List<WatchNextItem> loadRecent(Context context, int limit) {
        String[] projection = {
                "package_name",
                "title",
                "short_description",
                "poster_art_uri",
                "intent_uri",
                "last_playback_position_millis",
                "duration_millis",
                "last_engagement_time_utc_millis"
        };

        List<WatchNextItem> items = new ArrayList<>();
        try (Cursor cursor = context.getContentResolver().query(
                WATCH_NEXT_URI,
                projection,
                null,
                null,
                "last_engagement_time_utc_millis DESC")) {
            if (cursor == null) {
                return Collections.emptyList();
            }
            int pkgCol = cursor.getColumnIndex("package_name");
            int titleCol = cursor.getColumnIndex("title");
            int descCol = cursor.getColumnIndex("short_description");
            int posterCol = cursor.getColumnIndex("poster_art_uri");
            int intentCol = cursor.getColumnIndex("intent_uri");
            int posCol = cursor.getColumnIndex("last_playback_position_millis");
            int durCol = cursor.getColumnIndex("duration_millis");

            while (cursor.moveToNext() && items.size() < limit) {
                String title = titleCol >= 0 ? safeString(cursor.getString(titleCol)) : "";
                String intentUri = intentCol >= 0 ? safeString(cursor.getString(intentCol)) : "";
                if (title.isEmpty() || intentUri.isEmpty()) {
                    continue;
                }
                items.add(new WatchNextItem(
                        pkgCol >= 0 ? safeString(cursor.getString(pkgCol)) : "",
                        title,
                        descCol >= 0 ? safeString(cursor.getString(descCol)) : "",
                        posterCol >= 0 ? safeString(cursor.getString(posterCol)) : "",
                        intentUri,
                        posCol >= 0 ? cursor.getInt(posCol) : 0,
                        durCol >= 0 ? cursor.getInt(durCol) : 0));
            }
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
        return items;
    }

    private static String safeString(String value) {
        return value == null ? "" : value.trim();
    }
}
