package com.glasstv.launcher;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public final class LauncherVerificationTests {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        String qrOutputPath = args.length > 0 ? args[0] : "build/test-qr.png";
        testJsonMini();
        testAmbientColorMath();
        testVoiceCommandRouter();
        testStreamingCatalogClientTmdbAndRapidApi();
        testQrCodeGeneration(qrOutputPath);
        testLiveRemoteServer();
        System.out.println("ALL " + passed + " VERIFICATION CHECKS PASSED.");
    }

    private static void testJsonMini() {
        Map<String, Object> parsed = JsonMini.parseObject("{\"name\":\"Dune\",\"year\":2024,\"ok\":true,\"tags\":[\"sci-fi\"]}");
        assertEqual("Dune", JsonMini.asString(parsed.get("name")), "json string");
        assertEqual(2024, JsonMini.asInt(parsed.get("year"), 0), "json int");
        assertEqual(true, JsonMini.asBoolean(parsed.get("ok"), false), "json boolean");
        assertEqual(1, JsonMini.asList(parsed.get("tags")).size(), "json list size");

        String escaped = JsonMini.stringify(Collections.singletonMap("xss", "<script>alert(1)</script>"));
        assertTrue(!escaped.contains("<script>"), "json escapes HTML angle brackets");
    }

    private static void testAmbientColorMath() {
        int[] redBanner = new int[16];
        Arrays.fill(redBanner, 0xFFE50914);
        int redGlow = AmbientColorMath.pickAccentColor(redBanner);
        assertTrue(((redGlow >>> 16) & 0xFF) > ((redGlow) & 0xFF), "red banner picks warm red glow");

        int[] monoIcon = {0xFFFFFFFF, 0xFF000000, 0xFF808080};
        assertEqual(AmbientColorMath.DEFAULT_ACCENT, AmbientColorMath.pickAccentColor(monoIcon),
                "monochrome icon falls back to calm midnight blue");

        int mid = AmbientColorMath.lerpColor(0xFF000000, 0xFFFFFFFF, 0.5f);
        assertEqual(128, (mid >>> 16) & 0xFF, "lerp midpoint red channel");
    }

    private static void testVoiceCommandRouter() {
        List<VoiceCommandRouter.AppEntry> apps = Arrays.asList(
                new VoiceCommandRouter.AppEntry("com.netflix.ninja", "Netflix"),
                new VoiceCommandRouter.AppEntry("com.wbd.stream", "Max"),
                new VoiceCommandRouter.AppEntry("com.disney.disneyplus", "Disney+"),
                new VoiceCommandRouter.AppEntry("com.amazon.amazonvideo.livingroom", "Prime Video"),
                new VoiceCommandRouter.AppEntry("com.google.android.youtube.tv", "YouTube"));

        VoiceCommandRouter.CommandResult r1 = VoiceCommandRouter.route("Abrí Netflix", apps);
        assertEqual(VoiceCommandRouter.ActionType.LAUNCH_APP, r1.actionType, "launch netflix action");
        assertEqual("com.netflix.ninja", r1.targetPackage, "launch netflix pkg");

        VoiceCommandRouter.CommandResult r2 = VoiceCommandRouter.route("poné hbo max", apps);
        assertEqual(VoiceCommandRouter.ActionType.LAUNCH_APP, r2.actionType, "launch hbo alias");
        assertEqual("com.wbd.stream", r2.targetPackage, "launch max pkg");

        VoiceCommandRouter.CommandResult r3 = VoiceCommandRouter.route("Buscá The Last of Us", apps);
        assertEqual(VoiceCommandRouter.ActionType.SEARCH_MEDIA, r3.actionType, "search media action");
        assertEqual("The Last of Us", r3.searchQuery, "search media query");

        VoiceCommandRouter.CommandResult r4 = VoiceCommandRouter.route("cambiar a HDMI", apps);
        assertEqual(VoiceCommandRouter.ActionType.OPEN_HDMI, r4.actionType, "open hdmi action");

        VoiceCommandRouter.CommandResult r5 = VoiceCommandRouter.route("Ajustes", apps);
        assertEqual(VoiceCommandRouter.ActionType.OPEN_SETTINGS, r5.actionType, "open settings action");

        VoiceCommandRouter.CommandResult r6 = VoiceCommandRouter.route("Oppenheimer", apps);
        assertEqual(VoiceCommandRouter.ActionType.SEARCH_MEDIA, r6.actionType, "bare movie title searches");
        assertEqual("Oppenheimer", r6.searchQuery, "bare movie title preserved");
    }

    private static void testStreamingCatalogClientTmdbAndRapidApi() throws Exception {
        StreamingCatalogClient.HttpFetcher mockFetcher = (url, headers) -> {
            if (url.contains("/search/multi")) {
                return "{\"results\":[{\"id\":693134,\"media_type\":\"movie\",\"title\":\"Dune: Parte Dos\","
                        + "\"release_date\":\"2024-02-27\",\"overview\":\"Paul Atreides se une a los Fremen.\","
                        + "\"poster_path\":\"/dune.jpg\"}]}";
            }
            if (url.contains("/watch/providers")) {
                return "{\"results\":{\"AR\":{\"flatrate\":["
                        + "{\"provider_id\":1899,\"provider_name\":\"Max\"},"
                        + "{\"provider_id\":9999,\"provider_name\":\"UnknownService\"}"
                        + "]}}}";
            }
            if (url.contains("streaming-availability.p.rapidapi.com")) {
                return "[{\"title\":\"Andor\",\"showType\":\"series\",\"releaseYear\":2022,"
                        + "\"overview\":\"Rebelion galactica.\","
                        + "\"imageSet\":{\"verticalPoster\":{\"w360\":\"https://img.example/andor.jpg\"}},"
                        + "\"streamingOptions\":{\"ar\":[{\"type\":\"subscription\","
                        + "\"service\":{\"id\":\"disney\",\"name\":\"Disney+\"},"
                        + "\"link\":\"https://www.disneyplus.com/series/andor/123\"}]}}]";
            }
            throw new IOException("Unexpected mock URL: " + url);
        };

        StreamingCatalogClient client = new StreamingCatalogClient(mockFetcher);
        Set<String> installed = new LinkedHashSet<>(Arrays.asList("com.wbd.stream", "com.disney.disneyplus"));

        List<StreamingCatalogClient.MediaItem> tmdbResults = client.search("Dune", "AR", "fake-tmdb", "", installed);
        assertEqual(1, tmdbResults.size(), "tmdb result count");
        assertEqual("Dune: Parte Dos", tmdbResults.get(0).title, "tmdb title");
        assertEqual(1, tmdbResults.get(0).offers.size(), "tmdb filters strictly to installed providers");
        assertEqual("com.wbd.stream", tmdbResults.get(0).offers.get(0).packageName, "tmdb maps Max package");
        assertEqual(true, tmdbResults.get(0).offers.get(0).installedOnTv, "tmdb marks installed");

        List<StreamingCatalogClient.MediaItem> rapidResults = client.search("Andor", "AR", "", "fake-rapid", installed);
        assertEqual(1, rapidResults.size(), "rapid result count");
        assertEqual("https://www.disneyplus.com/series/andor/123", rapidResults.get(0).offers.get(0).deepLinkUrl, "rapid deep link");
        assertEqual("com.disney.disneyplus", rapidResults.get(0).offers.get(0).packageName, "rapid maps Disney+");

        assertTrue(StreamingCatalogClient.isSafeDeepLink("https://www.disneyplus.com/video/1"), "https allowed");
        assertTrue(StreamingCatalogClient.isSafeDeepLink("nflx://www.netflix.com/title/123"), "nflx allowed");
        assertTrue(!StreamingCatalogClient.isSafeDeepLink("javascript:alert(1)"), "javascript blocked");
        assertTrue(!StreamingCatalogClient.isSafeDeepLink("file:///etc/passwd"), "file uri blocked");
    }

    private static void testQrCodeGeneration(String outputPath) throws Exception {
        String sampleUrl = "http://192.168.68.102:8765/?token=a1b2c3d4e5f6";
        boolean[][] matrix = QrCodeEncoder.encode(sampleUrl);
        assertTrue(matrix.length >= 29 && matrix.length <= 41, "qr dimensions valid for version 3-6");

        int quiet = 4;
        int scale = 10;
        int size = (matrix.length + quiet * 2) * scale;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                image.setRGB(x, y, Color.WHITE.getRGB());
            }
        }
        for (int my = 0; my < matrix.length; my++) {
            for (int mx = 0; mx < matrix.length; mx++) {
                if (matrix[my][mx]) {
                    for (int dy = 0; dy < scale; dy++) {
                        for (int dx = 0; dx < scale; dx++) {
                            image.setRGB((mx + quiet) * scale + dx, (my + quiet) * scale + dy, Color.BLACK.getRGB());
                        }
                    }
                }
            }
        }
        File outFile = new File(outputPath);
        if (outFile.getParentFile() != null) {
            outFile.getParentFile().mkdirs();
        }
        ImageIO.write(image, "png", outFile);
        assertTrue(outFile.exists() && outFile.length() > 500, "qr png written");
    }

    private static void testLiveRemoteServer() throws Exception {
        final AtomicReference<String> lastLaunched = new AtomicReference<>("");
        final AtomicReference<String> lastText = new AtomicReference<>("");
        final AtomicReference<String> savedTmdb = new AtomicReference<>("mock-tmdb-key");

        StreamingCatalogClient mockCatalog = new StreamingCatalogClient((url, headers) -> {
            if (url.contains("/search/multi")) {
                return "{\"results\":[{\"id\":100,\"media_type\":\"movie\",\"title\":\"Oppenheimer\","
                        + "\"release_date\":\"2023-07-20\",\"overview\":\"Historia de J. Robert Oppenheimer.\","
                        + "\"poster_path\":\"/opp.jpg\"}]}";
            }
            return "{\"results\":{\"AR\":{\"flatrate\":[{\"provider_id\":8,\"provider_name\":\"Netflix\"}]}}}";
        });

        RemoteServer.Handler fakeHandler = new RemoteServer.Handler() {
            @Override
            public List<VoiceCommandRouter.AppEntry> listApps() {
                return Arrays.asList(
                        new VoiceCommandRouter.AppEntry("com.netflix.ninja", "Netflix"),
                        new VoiceCommandRouter.AppEntry("com.disney.disneyplus", "Disney+"));
            }

            @Override
            public byte[] loadAppIconPng(String packageName) {
                if ("com.netflix.ninja".equals(packageName)) {
                    return new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
                }
                return null;
            }

            @Override
            public boolean launchPackage(String packageName) {
                lastLaunched.set(packageName);
                return true;
            }

            @Override
            public boolean openDeepLink(String packageName, String deepLinkUrl) {
                lastLaunched.set(packageName + "|" + deepLinkUrl);
                return true;
            }

            @Override
            public boolean openHdmiInputs() {
                lastLaunched.set("HDMI");
                return true;
            }

            @Override
            public boolean openTvSettings() {
                lastLaunched.set("SETTINGS");
                return true;
            }

            @Override
            public boolean sendNavAction(String action) {
                lastLaunched.set("NAV:" + action);
                return true;
            }

            @Override
            public boolean sendTextToIme(String text, boolean submit, boolean replaceAll) {
                lastText.set(text + ":" + submit + ":" + replaceAll);
                return true;
            }

            @Override
            public boolean isImeActive() {
                return true;
            }

            @Override
            public String getTmdbApiKey() {
                return savedTmdb.get();
            }

            @Override
            public String getRapidApiKey() {
                return "";
            }

            @Override
            public void saveApiKeys(String tmdbApiKey, String rapidApiKey) {
                if (!tmdbApiKey.isEmpty()) {
                    savedTmdb.set(tmdbApiKey);
                }
            }
        };

        String token = "testtoken999";
        RemoteServer server = new RemoteServer(0, token, fakeHandler, mockCatalog);
        server.start();
        try {
            int port = server.getBoundPort();
            String base = "http://127.0.0.1:" + port;

            HttpResult home = httpRequest("GET", base + "/", null, null);
            assertEqual(200, home.status, "GET / status");
            assertTrue(home.body.contains("Glass TV"), "GET / serves mobile UI");

            HttpResult unauthApps = httpRequest("GET", base + "/api/apps", null, null);
            assertEqual(401, unauthApps.status, "GET /api/apps blocks missing token");

            HttpResult authApps = httpRequest("GET", base + "/api/apps", token, null);
            assertEqual(200, authApps.status, "GET /api/apps allows valid token");
            assertTrue(authApps.body.contains("com.netflix.ninja"), "GET /api/apps lists Netflix");

            HttpResult unauthIcon = httpRequest("GET", base + "/api/icon?pkg=com.netflix.ninja", null, null);
            assertEqual(401, unauthIcon.status, "GET /api/icon blocks missing token");

            HttpResult authIcon = httpRequest("GET", base + "/api/icon?pkg=com.netflix.ninja&token=" + token, null, null);
            assertEqual(200, authIcon.status, "GET /api/icon serves PNG with valid token");

            HttpResult missingIcon = httpRequest("GET", base + "/api/icon?pkg=com.missing.app&token=" + token, null, null);
            assertEqual(404, missingIcon.status, "GET /api/icon returns 404 for unknown app");

            HttpResult unauthLaunch = httpRequest("POST", base + "/api/launch", "wrong", "{\"packageName\":\"com.netflix.ninja\"}");
            assertEqual(401, unauthLaunch.status, "POST /api/launch rejects bad token");

            HttpResult voiceLaunch = httpRequest("POST", base + "/api/voice", token, "{\"text\":\"Abrí Disney\"}");
            assertEqual(200, voiceLaunch.status, "POST /api/voice launch status");
            assertEqual("com.disney.disneyplus", lastLaunched.get(), "POST /api/voice launched Disney+");

            HttpResult voiceSearch = httpRequest("POST", base + "/api/voice", token, "{\"text\":\"Buscá Oppenheimer\"}");
            assertEqual(200, voiceSearch.status, "POST /api/voice search status");
            assertTrue(voiceSearch.body.contains("Oppenheimer") && voiceSearch.body.contains("Netflix"),
                    "POST /api/voice search returns Netflix offer");

            HttpResult badLink = httpRequest("POST", base + "/api/open-link", token,
                    "{\"packageName\":\"com.netflix.ninja\",\"deepLinkUrl\":\"javascript:alert(1)\"}");
            assertEqual(400, badLink.status, "POST /api/open-link blocks unsafe scheme");

            HttpResult statusRes = httpRequest("GET", base + "/api/status", null, null);
            assertEqual(200, statusRes.status, "GET /api/status ok");
            assertTrue(statusRes.body.contains("\"imeActive\":true"), "GET /api/status reports imeActive");

            HttpResult textSend = httpRequest("POST", base + "/api/text", token,
                    "{\"text\":\"hola@test.com\",\"submit\":false,\"mode\":\"sync\"}");
            assertEqual(200, textSend.status, "POST /api/text live sync status");
            assertEqual("hola@test.com:false:true", lastText.get(), "POST /api/text syncs full buffer to IME");

            HttpResult navOk = httpRequest("POST", base + "/api/nav", token, "{\"action\":\"back\"}");
            assertEqual(200, navOk.status, "POST /api/nav allows back action");
            assertEqual("NAV:back", lastLaunched.get(), "POST /api/nav forwards back");

            HttpResult navBad = httpRequest("POST", base + "/api/nav", token, "{\"action\":\"reboot\"}");
            assertEqual(400, navBad.status, "POST /api/nav rejects unknown action");
        } finally {
            server.stop();
        }
    }

    private static final class HttpResult {
        final int status;
        final String body;

        HttpResult(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static HttpResult httpRequest(String method, String urlString, String token, String body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(3000);
        if (token != null) {
            conn.setRequestProperty("X-Glass-Token", token);
        }
        if (body != null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
            }
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder response = new StringBuilder();
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    response.append(line);
                }
            }
        }
        conn.disconnect();
        return new HttpResult(status, response.toString());
    }

    private static void assertEqual(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL [" + label + "]: expected <" + expected + "> but got <" + actual + ">");
        }
        passed++;
    }

    private static void assertTrue(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError("FAIL [" + label + "]");
        }
        passed++;
    }
}
