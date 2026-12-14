package com.glasstv.launcher;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class VoiceCommandRouter {

    public enum ActionType {
        LAUNCH_APP,
        OPEN_HDMI,
        OPEN_SETTINGS,
        SEARCH_MEDIA,
        NONE
    }

    public static final class AppEntry {
        public final String packageName;
        public final String label;

        public AppEntry(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    public static final class CommandResult {
        public final ActionType actionType;
        public final String targetPackage;
        public final String targetLabel;
        public final String searchQuery;

        public CommandResult(ActionType actionType, String targetPackage, String targetLabel, String searchQuery) {
            this.actionType = actionType;
            this.targetPackage = targetPackage;
            this.targetLabel = targetLabel;
            this.searchQuery = searchQuery;
        }
    }

    private static final Map<String, String> PACKAGE_ALIASES = new LinkedHashMap<>();

    static {
        PACKAGE_ALIASES.put("netflix", "com.netflix.ninja");
        PACKAGE_ALIASES.put("max", "com.wbd.stream");
        PACKAGE_ALIASES.put("hbo", "com.wbd.stream");
        PACKAGE_ALIASES.put("hbo max", "com.wbd.stream");
        PACKAGE_ALIASES.put("disney", "com.disney.disneyplus");
        PACKAGE_ALIASES.put("disney plus", "com.disney.disneyplus");
        PACKAGE_ALIASES.put("disney+", "com.disney.disneyplus");
        PACKAGE_ALIASES.put("prime", "com.amazon.amazonvideo.livingroom");
        PACKAGE_ALIASES.put("prime video", "com.amazon.amazonvideo.livingroom");
        PACKAGE_ALIASES.put("amazon", "com.amazon.amazonvideo.livingroom");
        PACKAGE_ALIASES.put("amazon prime", "com.amazon.amazonvideo.livingroom");
        PACKAGE_ALIASES.put("paramount", "com.cbs.ca");
        PACKAGE_ALIASES.put("paramount plus", "com.cbs.ca");
        PACKAGE_ALIASES.put("paramount+", "com.cbs.ca");
        PACKAGE_ALIASES.put("crunchyroll", "com.crunchyroll.crunchyroid");
        PACKAGE_ALIASES.put("crunchy", "com.crunchyroll.crunchyroid");
        PACKAGE_ALIASES.put("espn", "com.espn.score_center");
        PACKAGE_ALIASES.put("youtube", "com.google.android.youtube.tv");
        PACKAGE_ALIASES.put("youtube music", "com.google.android.youtube.tvmusic");
        PACKAGE_ALIASES.put("play store", "com.android.vending");
    }

    private static final String[] LAUNCH_PREFIXES = {
            "abri ", "abre ", "abrir ", "pone ", "pon ", "poner ",
            "entra a ", "entra en ", "ir a ", "open ", "launch ", "start "
    };

    private static final String[] SEARCH_PREFIXES = {
            "busca ", "buscar ", "buscame ", "donde ver ", "donde esta ",
            "quiero ver ", "ver ", "search ", "find ", "watch ", "pelicula ", "serie "
    };

    private VoiceCommandRouter() {
    }

    public static CommandResult route(String rawText, List<AppEntry> installedApps) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new CommandResult(ActionType.NONE, null, null, "");
        }
        String cleaned = rawText.trim();
        String normalized = normalize(cleaned);

        if (normalized.equals("hdmi") || normalized.contains("entrada") || normalized.contains("hdmi")) {
            return new CommandResult(ActionType.OPEN_HDMI, null, "HDMI", "");
        }
        if (normalized.equals("ajustes") || normalized.equals("configuracion")
                || normalized.equals("settings") || normalized.equals("abrir ajustes")
                || normalized.equals("abri ajustes")) {
            return new CommandResult(ActionType.OPEN_SETTINGS, null, "Ajustes", "");
        }

        // Check explicit media search prefixes first so "ver Netflix" isn't confused with "ver Dune".
        for (String prefix : SEARCH_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                String query = stripLeadingPrefix(cleaned, prefix).trim();
                if (!query.isEmpty()) {
                    // Only treat "ver <app>" as app launch if the entire remainder is an exact app name.
                    if (prefix.equals("ver ") || prefix.equals("watch ")) {
                        AppEntry exactApp = findInstalledApp(normalize(query), installedApps, true);
                        if (exactApp != null) {
                            return new CommandResult(ActionType.LAUNCH_APP, exactApp.packageName, exactApp.label, "");
                        }
                    }
                    return new CommandResult(ActionType.SEARCH_MEDIA, null, null, query);
                }
            }
        }

        for (String prefix : LAUNCH_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                String target = normalize(stripLeadingPrefix(cleaned, prefix));
                AppEntry matched = findInstalledApp(target, installedApps, false);
                if (matched != null) {
                    return new CommandResult(ActionType.LAUNCH_APP, matched.packageName, matched.label, "");
                }
            }
        }

        // Direct app name spoken alone ("Netflix", "Disney Plus").
        AppEntry exact = findInstalledApp(normalized, installedApps, true);
        if (exact != null) {
            return new CommandResult(ActionType.LAUNCH_APP, exact.packageName, exact.label, "");
        }

        // Otherwise treat the utterance as a movie or series search.
        return new CommandResult(ActionType.SEARCH_MEDIA, null, null, cleaned);
    }

    private static AppEntry findInstalledApp(String normalizedTarget, List<AppEntry> installedApps, boolean exactOnly) {
        if (normalizedTarget.isEmpty() || installedApps == null) {
            return null;
        }
        String aliasPackage = PACKAGE_ALIASES.get(normalizedTarget);
        if (aliasPackage != null) {
            for (AppEntry entry : installedApps) {
                if (aliasPackage.equals(entry.packageName)) {
                    return entry;
                }
            }
        }
        for (AppEntry entry : installedApps) {
            String normalizedLabel = normalize(entry.label);
            if (normalizedLabel.equals(normalizedTarget)) {
                return entry;
            }
            if (!exactOnly && (normalizedLabel.contains(normalizedTarget) || normalizedTarget.contains(normalizedLabel))) {
                return entry;
            }
        }
        return null;
    }

    private static String stripLeadingPrefix(String original, String normalizedPrefix) {
        String[] words = original.split("\\s+");
        int prefixWords = normalizedPrefix.trim().split("\\s+").length;
        if (words.length <= prefixWords) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (int i = prefixWords; i < words.length; i++) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(words[i]);
        }
        return builder.toString();
    }

    public static String normalize(String input) {
        if (input == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(input, Normalizer.Form.NFD);
        String stripped = decomposed.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return stripped.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9+\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
