package com.glasstv.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Discovers installed Android TV apps, hides system/TCL clutter by default,
 * and persists user pin/hide choices in private SharedPreferences.
 */
public final class AppCatalog {

    private static final String PREFS_NAME = "glass_tv_prefs";
    private static final String KEY_HIDDEN = "hidden_packages";
    private static final String KEY_PINNED = "pinned_packages";
    private static final String KEY_ORDER = "custom_order_csv";

    private static final Set<String> DEFAULT_HIDDEN_PACKAGES = new HashSet<>(Arrays.asList(
            "com.glasstv.launcher",
            "com.spocky.projengmenu",
            "com.tcl.tv",
            "com.tcl.settings",
            "com.tcl.initsetup",
            "com.tcl.partnercustomizer",
            "com.tcl.ui_mediaCenter",
            "com.android.tv.settings",
            "com.neilturner.aerialviews",
            "com.local.fastloginios"
    ));

    private static final Map<String, Integer> STREAMING_PRIORITY = new HashMap<>();

    static {
        STREAMING_PRIORITY.put("com.netflix.ninja", 1);
        STREAMING_PRIORITY.put("com.wbd.stream", 2);
        STREAMING_PRIORITY.put("com.disney.disneyplus", 3);
        STREAMING_PRIORITY.put("com.amazon.amazonvideo.livingroom", 4);
        STREAMING_PRIORITY.put("com.google.android.youtube.tv", 5);
        STREAMING_PRIORITY.put("com.cbs.ca", 6);
        STREAMING_PRIORITY.put("com.crunchyroll.crunchyroid", 7);
        STREAMING_PRIORITY.put("com.espn.score_center", 8);
        STREAMING_PRIORITY.put("com.google.android.youtube.tvmusic", 9);
        STREAMING_PRIORITY.put("com.android.vending", 20);
    }

    public static final class TvApp {
        public final String packageName;
        public final String label;
        public final Drawable banner;
        public final Drawable icon;
        public final boolean pinned;
        public final boolean hidden;

        public TvApp(String packageName, String label, Drawable banner, Drawable icon,
                     boolean pinned, boolean hidden) {
            this.packageName = packageName;
            this.label = label;
            this.banner = banner;
            this.icon = icon;
            this.pinned = pinned;
            this.hidden = hidden;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;

    public AppCatalog(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public List<TvApp> loadApps(boolean includeHidden) {
        PackageManager packageManager = context.getPackageManager();
        Map<String, ResolveInfo> discovered = new LinkedHashMap<>();

        Intent leanbackIntent = new Intent(Intent.ACTION_MAIN);
        leanbackIntent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo info : safeQuery(packageManager, leanbackIntent)) {
            if (info.activityInfo != null) {
                discovered.put(info.activityInfo.packageName, info);
            }
        }

        Set<String> hiddenSet = getHiddenPackages();
        Set<String> pinnedSet = getPinnedPackages();
        List<TvApp> result = new ArrayList<>();

        for (Map.Entry<String, ResolveInfo> entry : discovered.entrySet()) {
            String packageName = entry.getKey();
            if ("com.glasstv.launcher".equals(packageName)) {
                continue;
            }
            boolean isHidden = hiddenSet.contains(packageName);
            if (!includeHidden && isHidden) {
                continue;
            }
            ResolveInfo info = entry.getValue();
            CharSequence rawLabel = info.loadLabel(packageManager);
            String label = rawLabel != null ? rawLabel.toString().trim() : packageName;
            Drawable banner = null;
            Drawable icon = null;
            try {
                banner = info.activityInfo.loadBanner(packageManager);
                if (banner == null) {
                    banner = info.activityInfo.applicationInfo.loadBanner(packageManager);
                }
                icon = info.loadIcon(packageManager);
            } catch (Throwable ignored) {
            }
            result.add(new TvApp(packageName, label, banner, icon, pinnedSet.contains(packageName), isHidden));
        }

        final Map<String, Integer> savedOrder = getSavedOrderIndex();
        Collections.sort(result, new Comparator<TvApp>() {
            @Override
            public int compare(TvApp left, TvApp right) {
                Integer leftOrder = savedOrder.get(left.packageName);
                Integer rightOrder = savedOrder.get(right.packageName);
                if (leftOrder != null || rightOrder != null) {
                    if (leftOrder == null) {
                        return 1;
                    }
                    if (rightOrder == null) {
                        return -1;
                    }
                    if (!leftOrder.equals(rightOrder)) {
                        return Integer.compare(leftOrder, rightOrder);
                    }
                }
                if (left.pinned != right.pinned) {
                    return left.pinned ? -1 : 1;
                }
                int leftRank = STREAMING_PRIORITY.containsKey(left.packageName) ? STREAMING_PRIORITY.get(left.packageName) : 100;
                int rightRank = STREAMING_PRIORITY.containsKey(right.packageName) ? STREAMING_PRIORITY.get(right.packageName) : 100;
                if (leftRank != rightRank) {
                    return Integer.compare(leftRank, rightRank);
                }
                return left.label.compareToIgnoreCase(right.label);
            }
        });
        return result;
    }

    public boolean moveApp(String packageName, int delta, boolean includeHidden) {
        List<TvApp> current = loadApps(includeHidden);
        List<String> ordered = new ArrayList<>();
        for (TvApp app : current) {
            ordered.add(app.packageName);
        }
        List<String> updated = computeMovedOrder(ordered, packageName, delta);
        if (updated == null) {
            return false;
        }
        saveOrder(updated);
        return true;
    }

    public static List<String> computeMovedOrder(List<String> currentOrder, String packageName, int delta) {
        if (currentOrder == null || packageName == null || delta == 0) {
            return null;
        }
        int fromIndex = currentOrder.indexOf(packageName);
        if (fromIndex < 0) {
            return null;
        }
        int toIndex = Math.max(0, Math.min(currentOrder.size() - 1, fromIndex + delta));
        if (toIndex == fromIndex) {
            return null;
        }
        List<String> copy = new ArrayList<>(currentOrder);
        String moved = copy.remove(fromIndex);
        copy.add(toIndex, moved);
        return copy;
    }

    private Map<String, Integer> getSavedOrderIndex() {
        String csv = prefs.getString(KEY_ORDER, "");
        if (csv == null || csv.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Integer> map = new HashMap<>();
        String[] parts = csv.split(",");
        for (int i = 0; i < parts.length; i++) {
            String pkg = parts[i].trim();
            if (!pkg.isEmpty()) {
                map.put(pkg, i);
            }
        }
        return map;
    }

    private void saveOrder(List<String> orderedPackages) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < orderedPackages.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(orderedPackages.get(i));
        }
        prefs.edit().putString(KEY_ORDER, builder.toString()).apply();
    }

    public void togglePinned(String packageName) {
        Set<String> pinned = new HashSet<>(getPinnedPackages());
        if (pinned.contains(packageName)) {
            pinned.remove(packageName);
        } else {
            pinned.add(packageName);
        }
        prefs.edit().putStringSet(KEY_PINNED, pinned).apply();
    }

    public void toggleHidden(String packageName) {
        Set<String> hidden = new HashSet<>(getHiddenPackages());
        if (hidden.contains(packageName)) {
            hidden.remove(packageName);
        } else {
            hidden.add(packageName);
        }
        prefs.edit().putStringSet(KEY_HIDDEN, hidden).apply();
    }

    public int countHiddenApps() {
        int total = 0;
        for (TvApp app : loadApps(true)) {
            if (app.hidden) {
                total++;
            }
        }
        return total;
    }

    private Set<String> getHiddenPackages() {
        if (!prefs.contains(KEY_HIDDEN)) {
            return new HashSet<>(DEFAULT_HIDDEN_PACKAGES);
        }
        Set<String> stored = prefs.getStringSet(KEY_HIDDEN, Collections.<String>emptySet());
        return stored == null ? new HashSet<String>() : new HashSet<>(stored);
    }

    private Set<String> getPinnedPackages() {
        Set<String> stored = prefs.getStringSet(KEY_PINNED, Collections.<String>emptySet());
        return stored == null ? new HashSet<String>() : new HashSet<>(stored);
    }

    private List<ResolveInfo> safeQuery(PackageManager packageManager, Intent intent) {
        try {
            List<ResolveInfo> list = packageManager.queryIntentActivities(intent, 0);
            return list == null ? Collections.<ResolveInfo>emptyList() : list;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }
}
