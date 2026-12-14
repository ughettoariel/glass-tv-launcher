package com.glasstv.launcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Queries TMDB (JustWatch data for Argentina) or Streaming Availability API
 * and matches streaming providers strictly against packages installed on the TV.
 */
public final class StreamingCatalogClient {

    public static final class ProviderOffer {
        public final String providerName;
        public final String packageName;
        public final String deepLinkUrl;
        public final boolean installedOnTv;

        public ProviderOffer(String providerName, String packageName, String deepLinkUrl, boolean installedOnTv) {
            this.providerName = providerName;
            this.packageName = packageName;
            this.deepLinkUrl = deepLinkUrl;
            this.installedOnTv = installedOnTv;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("providerName", providerName);
            map.put("packageName", packageName);
            map.put("deepLinkUrl", deepLinkUrl);
            map.put("installedOnTv", installedOnTv);
            return map;
        }
    }

    public static final class MediaItem {
        public final String title;
        public final String mediaType;
        public final String year;
        public final String overview;
        public final String posterUrl;
        public final List<ProviderOffer> offers;

        public MediaItem(String title, String mediaType, String year, String overview,
                         String posterUrl, List<ProviderOffer> offers) {
            this.title = title;
            this.mediaType = mediaType;
            this.year = year;
            this.overview = overview;
            this.posterUrl = posterUrl;
            this.offers = offers;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("title", title);
            map.put("mediaType", mediaType);
            map.put("year", year);
            map.put("overview", overview);
            map.put("posterUrl", posterUrl);
            List<Map<String, Object>> offerMaps = new ArrayList<>();
            for (ProviderOffer offer : offers) {
                offerMaps.add(offer.toMap());
            }
            map.put("offers", offerMaps);
            return map;
        }
    }

    public interface HttpFetcher {
        String get(String url, Map<String, String> headers) throws IOException;
    }

    private static final Map<Integer, String> TMDB_PROVIDER_TO_PACKAGE = new LinkedHashMap<>();
    private static final Map<String, String> SERVICE_ID_TO_PACKAGE = new LinkedHashMap<>();
    private static final Map<String, String> PACKAGE_DISPLAY_NAMES = new LinkedHashMap<>();

    static {
        // TMDB JustWatch provider IDs for Argentina -> Android TV package names.
        TMDB_PROVIDER_TO_PACKAGE.put(8, "com.netflix.ninja");
        TMDB_PROVIDER_TO_PACKAGE.put(1899, "com.wbd.stream");
        TMDB_PROVIDER_TO_PACKAGE.put(384, "com.wbd.stream");
        TMDB_PROVIDER_TO_PACKAGE.put(337, "com.disney.disneyplus");
        TMDB_PROVIDER_TO_PACKAGE.put(119, "com.amazon.amazonvideo.livingroom");
        TMDB_PROVIDER_TO_PACKAGE.put(9, "com.amazon.amazonvideo.livingroom");
        TMDB_PROVIDER_TO_PACKAGE.put(531, "com.cbs.ca");
        TMDB_PROVIDER_TO_PACKAGE.put(283, "com.crunchyroll.crunchyroid");
        TMDB_PROVIDER_TO_PACKAGE.put(192, "com.google.android.youtube.tv");

        // Streaming Availability API (Movie of the Night) service IDs -> Android TV packages.
        SERVICE_ID_TO_PACKAGE.put("netflix", "com.netflix.ninja");
        SERVICE_ID_TO_PACKAGE.put("hbo", "com.wbd.stream");
        SERVICE_ID_TO_PACKAGE.put("max", "com.wbd.stream");
        SERVICE_ID_TO_PACKAGE.put("disney", "com.disney.disneyplus");
        SERVICE_ID_TO_PACKAGE.put("prime", "com.amazon.amazonvideo.livingroom");
        SERVICE_ID_TO_PACKAGE.put("paramount", "com.cbs.ca");
        SERVICE_ID_TO_PACKAGE.put("crunchyroll", "com.crunchyroll.crunchyroid");
        SERVICE_ID_TO_PACKAGE.put("youtube", "com.google.android.youtube.tv");

        PACKAGE_DISPLAY_NAMES.put("com.netflix.ninja", "Netflix");
        PACKAGE_DISPLAY_NAMES.put("com.wbd.stream", "Max");
        PACKAGE_DISPLAY_NAMES.put("com.disney.disneyplus", "Disney+");
        PACKAGE_DISPLAY_NAMES.put("com.amazon.amazonvideo.livingroom", "Prime Video");
        PACKAGE_DISPLAY_NAMES.put("com.cbs.ca", "Paramount+");
        PACKAGE_DISPLAY_NAMES.put("com.crunchyroll.crunchyroid", "Crunchyroll");
        PACKAGE_DISPLAY_NAMES.put("com.google.android.youtube.tv", "YouTube");
    }

    private final HttpFetcher httpFetcher;

    public StreamingCatalogClient() {
        this(StreamingCatalogClient::defaultHttpGet);
    }

    public StreamingCatalogClient(HttpFetcher httpFetcher) {
        this.httpFetcher = httpFetcher;
    }

    public List<MediaItem> search(String query, String regionCode, String tmdbApiKey,
                                  String rapidApiKey, Set<String> installedPackages) throws IOException {
        String safeQuery = query == null ? "" : query.trim();
        if (safeQuery.isEmpty()) {
            return Collections.emptyList();
        }
        String region = (regionCode == null || regionCode.trim().isEmpty())
                ? "AR" : regionCode.trim().toUpperCase(Locale.ROOT);

        if (rapidApiKey != null && !rapidApiKey.trim().isEmpty()) {
            return searchStreamingAvailability(safeQuery, region.toLowerCase(Locale.ROOT), rapidApiKey.trim(), installedPackages);
        }
        if (tmdbApiKey != null && !tmdbApiKey.trim().isEmpty()) {
            return searchTmdb(safeQuery, region, tmdbApiKey.trim(), installedPackages);
        }
        return Collections.emptyList();
    }

    public List<MediaItem> searchTmdb(String query, String regionCode, String tmdbApiKey,
                                      Set<String> installedPackages) throws IOException {
        String encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.name());
        String encodedKey = URLEncoder.encode(tmdbApiKey, StandardCharsets.UTF_8.name());
        String searchUrl = "https://api.themoviedb.org/3/search/multi?api_key=" + encodedKey
                + "&language=es-AR&include_adult=false&query=" + encodedQuery;

        String rawSearch = httpFetcher.get(searchUrl, Collections.emptyMap());
        Map<String, Object> root = JsonMini.parseObject(rawSearch);
        List<Object> results = JsonMini.asList(root.get("results"));
        if (results == null || results.isEmpty()) {
            return Collections.emptyList();
        }

        List<MediaItem> items = new ArrayList<>();
        int checked = 0;
        for (Object rawItem : results) {
            if (checked >= 6) {
                break;
            }
            Map<String, Object> entry = JsonMini.asObject(rawItem);
            if (entry == null) {
                continue;
            }
            String mediaType = JsonMini.asString(entry.get("media_type"));
            if (!"movie".equals(mediaType) && !"tv".equals(mediaType)) {
                continue;
            }
            int id = JsonMini.asInt(entry.get("id"), -1);
            if (id <= 0) {
                continue;
            }
            checked++;

            String title = "movie".equals(mediaType)
                    ? JsonMini.asString(entry.get("title"))
                    : JsonMini.asString(entry.get("name"));
            String date = "movie".equals(mediaType)
                    ? JsonMini.asString(entry.get("release_date"))
                    : JsonMini.asString(entry.get("first_air_date"));
            String year = date.length() >= 4 ? date.substring(0, 4) : "";
            String overview = JsonMini.asString(entry.get("overview"));
            String posterPath = JsonMini.asString(entry.get("poster_path"));
            String posterUrl = posterPath.isEmpty() ? "" : "https://image.tmdb.org/t/p/w342" + posterPath;

            String providersUrl = "https://api.themoviedb.org/3/" + mediaType + "/" + id
                    + "/watch/providers?api_key=" + encodedKey;
            List<ProviderOffer> offers = fetchTmdbOffers(providersUrl, regionCode, title, installedPackages);
            items.add(new MediaItem(title, mediaType, year, overview, posterUrl, offers));
        }
        return items;
    }

    private List<ProviderOffer> fetchTmdbOffers(String providersUrl, String regionCode,
                                                String title, Set<String> installedPackages) {
        try {
            String raw = httpFetcher.get(providersUrl, Collections.emptyMap());
            Map<String, Object> root = JsonMini.parseObject(raw);
            Map<String, Object> results = JsonMini.asObject(root.get("results"));
            if (results == null) {
                return Collections.emptyList();
            }
            Map<String, Object> regionBlock = JsonMini.asObject(results.get(regionCode));
            if (regionBlock == null) {
                return Collections.emptyList();
            }

            List<ProviderOffer> installedOffers = new ArrayList<>();
            List<ProviderOffer> otherOffers = new ArrayList<>();
            Set<String> seenProviders = new LinkedHashSet<>();

            for (String bucket : new String[]{"flatrate", "free", "ads"}) {
                List<Object> list = JsonMini.asList(regionBlock.get(bucket));
                if (list == null) {
                    continue;
                }
                for (Object rawProvider : list) {
                    Map<String, Object> provider = JsonMini.asObject(rawProvider);
                    if (provider == null) {
                        continue;
                    }
                    int providerId = JsonMini.asInt(provider.get("provider_id"), -1);
                    String providerName = JsonMini.asString(provider.get("provider_name"));
                    String mappedPackage = TMDB_PROVIDER_TO_PACKAGE.get(providerId);
                    String dedupeKey = mappedPackage != null ? mappedPackage : providerName.toLowerCase(Locale.ROOT);
                    if (!seenProviders.add(dedupeKey)) {
                        continue;
                    }

                    boolean installed = mappedPackage != null && installedPackages.contains(mappedPackage);
                    String displayName = (mappedPackage != null && PACKAGE_DISPLAY_NAMES.containsKey(mappedPackage))
                            ? PACKAGE_DISPLAY_NAMES.get(mappedPackage)
                            : providerName;
                    String launchLink = buildSearchDeepLink(mappedPackage, title);
                    ProviderOffer offer = new ProviderOffer(displayName, mappedPackage == null ? "" : mappedPackage, launchLink, installed);
                    if (installed) {
                        installedOffers.add(offer);
                    } else {
                        otherOffers.add(offer);
                    }
                }
            }
            return installedOffers.isEmpty() ? otherOffers : installedOffers;
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    public List<MediaItem> searchStreamingAvailability(String query, String countryLower, String rapidApiKey,
                                                       Set<String> installedPackages) throws IOException {
        String encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.name());
        String url = "https://streaming-availability.p.rapidapi.com/shows/search/title?country="
                + URLEncoder.encode(countryLower, StandardCharsets.UTF_8.name())
                + "&title=" + encodedQuery
                + "&output_language=es";

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-RapidAPI-Key", rapidApiKey);
        headers.put("X-RapidAPI-Host", "streaming-availability.p.rapidapi.com");

        String raw = httpFetcher.get(url, headers);
        Object parsed = JsonMini.parse(raw);
        List<Object> shows = JsonMini.asList(parsed);
        if (shows == null) {
            return Collections.emptyList();
        }

        List<MediaItem> items = new ArrayList<>();
        int count = 0;
        for (Object rawShow : shows) {
            if (count >= 6) {
                break;
            }
            Map<String, Object> show = JsonMini.asObject(rawShow);
            if (show == null) {
                continue;
            }
            count++;
            String title = JsonMini.asString(show.get("title"));
            String showType = JsonMini.asString(show.get("showType"));
            String year = JsonMini.asString(show.get("releaseYear"));
            String overview = JsonMini.asString(show.get("overview"));
            String posterUrl = extractPosterUrl(show);
            List<ProviderOffer> offers = extractStreamingAvailabilityOffers(show, countryLower, title, installedPackages);
            items.add(new MediaItem(title, showType, year, overview, posterUrl, offers));
        }
        return items;
    }

    private List<ProviderOffer> extractStreamingAvailabilityOffers(Map<String, Object> show, String countryLower,
                                                                   String title, Set<String> installedPackages) {
        Map<String, Object> streamingOptions = JsonMini.asObject(show.get("streamingOptions"));
        if (streamingOptions == null) {
            return Collections.emptyList();
        }
        List<Object> countryOptions = JsonMini.asList(streamingOptions.get(countryLower));
        if (countryOptions == null) {
            return Collections.emptyList();
        }

        List<ProviderOffer> installedOffers = new ArrayList<>();
        List<ProviderOffer> otherOffers = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (Object rawOpt : countryOptions) {
            Map<String, Object> opt = JsonMini.asObject(rawOpt);
            if (opt == null) {
                continue;
            }
            String type = JsonMini.asString(opt.get("type"));
            if (!"subscription".equals(type) && !"free".equals(type) && !"addon".equals(type)) {
                continue;
            }
            Map<String, Object> service = JsonMini.asObject(opt.get("service"));
            if (service == null) {
                continue;
            }
            String serviceId = JsonMini.asString(service.get("id")).toLowerCase(Locale.ROOT);
            String serviceName = JsonMini.asString(service.get("name"));
            String mappedPackage = SERVICE_ID_TO_PACKAGE.get(serviceId);
            String dedupeKey = mappedPackage != null ? mappedPackage : serviceId;
            if (!seen.add(dedupeKey)) {
                continue;
            }

            String link = JsonMini.asString(opt.get("link"));
            if (!isSafeDeepLink(link)) {
                link = buildSearchDeepLink(mappedPackage, title);
            }
            boolean installed = mappedPackage != null && installedPackages.contains(mappedPackage);
            ProviderOffer offer = new ProviderOffer(
                    serviceName.isEmpty() ? serviceId : serviceName,
                    mappedPackage == null ? "" : mappedPackage,
                    link,
                    installed);
            if (installed) {
                installedOffers.add(offer);
            } else {
                otherOffers.add(offer);
            }
        }
        return installedOffers.isEmpty() ? otherOffers : installedOffers;
    }

    private String extractPosterUrl(Map<String, Object> show) {
        Map<String, Object> imageSet = JsonMini.asObject(show.get("imageSet"));
        if (imageSet == null) {
            return "";
        }
        Map<String, Object> verticalPoster = JsonMini.asObject(imageSet.get("verticalPoster"));
        if (verticalPoster == null) {
            return "";
        }
        String w360 = JsonMini.asString(verticalPoster.get("w360"));
        if (!w360.isEmpty()) {
            return w360;
        }
        return JsonMini.asString(verticalPoster.get("w240"));
    }

    public static String buildSearchDeepLink(String packageName, String title) {
        if (packageName == null || title == null || title.trim().isEmpty()) {
            return "";
        }
        try {
            String encoded = URLEncoder.encode(title.trim(), StandardCharsets.UTF_8.name());
            if ("com.google.android.youtube.tv".equals(packageName)) {
                return "https://www.youtube.com/results?search_query=" + encoded;
            }
            if ("com.netflix.ninja".equals(packageName)) {
                return "https://www.netflix.com/search?q=" + encoded;
            }
        } catch (Exception ignored) {
            return "";
        }
        return "";
    }

    public static boolean isSafeDeepLink(String url) {
        if (url == null) {
            return false;
        }
        String trimmed = url.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith("https://") || trimmed.startsWith("http://") || trimmed.startsWith("nflx://");
    }

    private static String defaultHttpGet(String urlString, Map<String, String> headers) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlString).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Accept", "application/json");
        for (Map.Entry<String, String> header : headers.entrySet()) {
            connection.setRequestProperty(header.getKey(), header.getValue());
        }
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) {
            throw new IOException("HTTP " + status + " with empty response");
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder response = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                response.append(line);
            }
            if (status >= 400) {
                throw new IOException("HTTP " + status + ": " + response);
            }
            return response.toString();
        } finally {
            connection.disconnect();
        }
    }
}
