package com.glasstv.launcher;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight local-LAN HTTP/1.1 server with zero external dependencies.
 * All mutating POST routes require the per-session QR token in X-Glass-Token.
 */
public final class RemoteServer {

    public static final int DEFAULT_PORT = 8765;
    private static final int MAX_BODY_BYTES = 16 * 1024;

    public interface Handler {
        List<VoiceCommandRouter.AppEntry> listApps();

        byte[] loadAppIconPng(String packageName);

        boolean launchPackage(String packageName);

        boolean openDeepLink(String packageName, String deepLinkUrl);

        boolean openHdmiInputs();

        boolean openTvSettings();

        boolean sendNavAction(String action);

        boolean sendTextToIme(String text, boolean submit, boolean replaceAll);

        boolean isImeActive();

        String getTmdbApiKey();

        String getRapidApiKey();

        void saveApiKeys(String tmdbApiKey, String rapidApiKey);
    }

    private final int requestedPort;
    private final String sessionToken;
    private final Handler handler;
    private final StreamingCatalogClient catalogClient;
    private volatile boolean running;
    private ServerSocket serverSocket;
    private ExecutorService workerPool;
    private Thread acceptThread;

    public RemoteServer(int port, String sessionToken, Handler handler, StreamingCatalogClient catalogClient) {
        this.requestedPort = port;
        this.sessionToken = sessionToken;
        this.handler = handler;
        this.catalogClient = catalogClient;
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(requestedPort));
        running = true;
        workerPool = Executors.newFixedThreadPool(4);
        acceptThread = new Thread(this::acceptLoop, "glass-tv-http");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int getBoundPort() {
        return serverSocket != null ? serverSocket.getLocalPort() : requestedPort;
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
            workerPool = null;
        }
    }

    private void acceptLoop() {
        while (running && serverSocket != null && !serverSocket.isClosed()) {
            try {
                Socket client = serverSocket.accept();
                if (workerPool != null && !workerPool.isShutdown()) {
                    workerPool.submit(() -> handleConnection(client));
                } else {
                    client.close();
                }
            } catch (IOException ignored) {
                if (!running) {
                    break;
                }
            }
        }
    }

    private void handleConnection(Socket socket) {
        try (Socket closeable = socket) {
            closeable.setSoTimeout(5000);
            BufferedInputStream input = new BufferedInputStream(closeable.getInputStream());
            OutputStream output = closeable.getOutputStream();

            String requestLine = readLine(input);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writeJson(output, 400, errorMap("Malformed HTTP request"));
                return;
            }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String fullPath = parts[1];
            int queryIndex = fullPath.indexOf('?');
            String path = queryIndex >= 0 ? fullPath.substring(0, queryIndex) : fullPath;
            String rawQuery = queryIndex >= 0 ? fullPath.substring(queryIndex + 1) : "";

            Map<String, String> headers = new LinkedHashMap<>();
            String headerLine;
            while ((headerLine = readLine(input)) != null && !headerLine.isEmpty()) {
                int colon = headerLine.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            headerLine.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            headerLine.substring(colon + 1).trim());
                }
            }

            String body = "";
            if ("POST".equals(method)) {
                int contentLength = parseContentLength(headers.get("content-length"));
                if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                    writeJson(output, 413, errorMap("Payload too large"));
                    return;
                }
                if (contentLength > 0) {
                    byte[] rawBody = readExact(input, contentLength);
                    body = new String(rawBody, StandardCharsets.UTF_8);
                }
            }

            boolean isPrivateClient = closeable.getInetAddress() != null
                    && (closeable.getInetAddress().isSiteLocalAddress()
                    || closeable.getInetAddress().isLoopbackAddress());

            routeRequest(method, path, parseQueryParams(rawQuery), headers, body, isPrivateClient, output);
        } catch (Exception ignored) {
        }
    }

    private void routeRequest(String method, String path, Map<String, String> queryParams,
                              Map<String, String> headers, String body, boolean isPrivateClient,
                              OutputStream output) throws IOException {
        if (("GET".equals(method) || "HEAD".equals(method)) && "/".equals(path)) {
            writeHtml(output, 200, RemoteWebUi.renderHtml(isPrivateClient ? sessionToken : ""));
            return;
        }
        if ("GET".equals(method) && "/api/icon".equals(path)) {
            String queryToken = queryParams.get("token");
            if (!isAuthorized(headers) && !isValidToken(queryToken)) {
                writeJson(output, 401, errorMap("Token inválido."));
                return;
            }
            String packageName = queryParams.get("pkg");
            byte[] png = (packageName != null && !packageName.isEmpty())
                    ? handler.loadAppIconPng(packageName)
                    : null;
            if (png == null || png.length == 0) {
                writeJson(output, 404, errorMap("Ícono no disponible."));
                return;
            }
            writePng(output, png);
            return;
        }
        if ("GET".equals(method) && "/api/status".equals(path)) {
            Map<String, Object> status = new LinkedHashMap<>();
            status.put("ok", true);
            status.put("imeActive", handler.isImeActive());
            status.put("hasTmdbKey", !isBlank(handler.getTmdbApiKey()));
            status.put("hasRapidApiKey", !isBlank(handler.getRapidApiKey()));
            writeJson(output, 200, status);
            return;
        }
        if ("GET".equals(method) && "/api/apps".equals(path)) {
            if (!isAuthorized(headers)) {
                writeJson(output, 401, errorMap("Escaneá el QR del televisor para vincular."));
                return;
            }
            List<Map<String, Object>> appMaps = new ArrayList<>();
            for (VoiceCommandRouter.AppEntry entry : handler.listApps()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("packageName", entry.packageName);
                item.put("label", entry.label);
                appMaps.add(item);
            }
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("apps", appMaps);
            writeJson(output, 200, response);
            return;
        }

        if (!"POST".equals(method)) {
            writeJson(output, 404, errorMap("Not found"));
            return;
        }
        if (!isAuthorized(headers)) {
            writeJson(output, 401, errorMap("Token inválido. Escaneá de nuevo el QR del televisor."));
            return;
        }

        Map<String, Object> payload;
        try {
            payload = body.isEmpty() ? new LinkedHashMap<>() : JsonMini.parseObject(body);
        } catch (IllegalArgumentException ex) {
            writeJson(output, 400, errorMap("JSON inválido"));
            return;
        }

        if ("/api/launch".equals(path)) {
            String packageName = JsonMini.asString(payload.get("packageName")).trim();
            boolean launched = !packageName.isEmpty() && handler.launchPackage(packageName);
            if (!launched) {
                writeJson(output, 404, errorMap("No se pudo abrir la aplicación."));
                return;
            }
            writeJson(output, 200, okMap("Aplicación abierta en el televisor."));
            return;
        }

        if ("/api/open-link".equals(path)) {
            String packageName = JsonMini.asString(payload.get("packageName")).trim();
            String deepLinkUrl = JsonMini.asString(payload.get("deepLinkUrl")).trim();
            if (!deepLinkUrl.isEmpty() && !StreamingCatalogClient.isSafeDeepLink(deepLinkUrl)) {
                writeJson(output, 400, errorMap("Enlace no permitido."));
                return;
            }
            boolean opened = handler.openDeepLink(packageName, deepLinkUrl);
            if (!opened) {
                writeJson(output, 404, errorMap("No se pudo abrir el contenido en el televisor."));
                return;
            }
            writeJson(output, 200, okMap("Abriendo en el televisor."));
            return;
        }

        if ("/api/voice".equals(path)) {
            String text = JsonMini.asString(payload.get("text")).trim();
            handleVoiceOrSearch(text, output);
            return;
        }

        if ("/api/nav".equals(path)) {
            String action = JsonMini.asString(payload.get("action")).trim().toLowerCase(Locale.ROOT);
            if (!isAllowedNavAction(action)) {
                writeJson(output, 400, errorMap("Acción de control inválida."));
                return;
            }
            boolean handled = handler.sendNavAction(action);
            if (!handled) {
                writeJson(output, 409, errorMap("Acción no disponible en esta pantalla."));
                return;
            }
            writeJson(output, 200, okMap("OK"));
            return;
        }

        if ("/api/text".equals(path)) {
            String text = JsonMini.asString(payload.get("text"));
            boolean submit = JsonMini.asBoolean(payload.get("submit"), false);
            boolean replaceAll = "sync".equals(JsonMini.asString(payload.get("mode")));
            if (text.length() > 512) {
                writeJson(output, 400, errorMap("Texto demasiado largo."));
                return;
            }
            boolean delivered = handler.sendTextToIme(text, submit, replaceAll);
            if (!delivered) {
                writeJson(output, 409, errorMap("El teclado Glass TV no está activo en un campo de texto del televisor."));
                return;
            }
            writeJson(output, 200, okMap(submit ? "Confirmado en el televisor." : "Sincronizado en el televisor."));
            return;
        }

        if ("/api/config".equals(path)) {
            String tmdbKey = JsonMini.asString(payload.get("tmdbApiKey")).trim();
            String rapidKey = JsonMini.asString(payload.get("rapidApiKey")).trim();
            handler.saveApiKeys(tmdbKey, rapidKey);
            writeJson(output, 200, okMap("Claves guardadas en el televisor."));
            return;
        }

        writeJson(output, 404, errorMap("Endpoint no encontrado."));
    }

    private void handleVoiceOrSearch(String text, OutputStream output) throws IOException {
        List<VoiceCommandRouter.AppEntry> apps = handler.listApps();
        VoiceCommandRouter.CommandResult command = VoiceCommandRouter.route(text, apps);

        switch (command.actionType) {
            case LAUNCH_APP:
                handler.launchPackage(command.targetPackage);
                writeJson(output, 200, okMap("Abriendo " + command.targetLabel + " en el televisor."));
                return;
            case OPEN_HDMI:
                handler.openHdmiInputs();
                writeJson(output, 200, okMap("Abriendo entradas HDMI."));
                return;
            case OPEN_SETTINGS:
                handler.openTvSettings();
                writeJson(output, 200, okMap("Abriendo Ajustes."));
                return;
            case SEARCH_MEDIA:
                performCatalogSearch(command.searchQuery, apps, output);
                return;
            default:
                writeJson(output, 400, errorMap("Decí una app o el nombre de una película."));
        }
    }

    private void performCatalogSearch(String query, List<VoiceCommandRouter.AppEntry> apps,
                                      OutputStream output) throws IOException {
        String tmdbKey = handler.getTmdbApiKey();
        String rapidKey = handler.getRapidApiKey();
        if (isBlank(tmdbKey) && isBlank(rapidKey)) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("ok", true);
            response.put("message", "Cargá una API Key gratuita de TMDB en 'Claves API' para buscar en tus plataformas.");
            response.put("results", Collections.emptyList());
            writeJson(output, 200, response);
            return;
        }

        Set<String> installedPackages = new LinkedHashSet<>();
        for (VoiceCommandRouter.AppEntry entry : apps) {
            installedPackages.add(entry.packageName);
        }

        try {
            List<StreamingCatalogClient.MediaItem> items = catalogClient.search(
                    query, "AR", tmdbKey, rapidKey, installedPackages);
            List<Map<String, Object>> resultMaps = new ArrayList<>();
            for (StreamingCatalogClient.MediaItem item : items) {
                resultMaps.add(item.toMap());
            }
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("ok", true);
            response.put("message", resultMaps.isEmpty()
                    ? "Sin resultados para \"" + query + "\"."
                    : resultMaps.size() + " resultados para \"" + query + "\".");
            response.put("results", resultMaps);
            writeJson(output, 200, response);
        } catch (IOException ex) {
            writeJson(output, 502, errorMap("Error consultando el catálogo de películas."));
        }
    }

    private boolean isAuthorized(Map<String, String> headers) {
        return isValidToken(headers.get("x-glass-token"));
    }

    private boolean isValidToken(String provided) {
        if (provided == null || sessionToken == null) {
            return false;
        }
        return MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                sessionToken.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                try {
                    String key = java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8.name());
                    String value = java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8.name());
                    params.put(key, value);
                } catch (Exception ignored) {
                }
            }
        }
        return params;
    }

    private static void writePng(OutputStream output, byte[] pngBytes) throws IOException {
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: image/png\r\n"
                + "Cache-Control: private, max-age=3600\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Content-Length: " + pngBytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        output.write(header.getBytes(StandardCharsets.US_ASCII));
        output.write(pngBytes);
        output.flush();
    }

    private static int parseContentLength(String header) {
        if (header == null || header.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(header.trim());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static boolean isAllowedNavAction(String action) {
        return "up".equals(action) || "down".equals(action)
                || "left".equals(action) || "right".equals(action)
                || "ok".equals(action) || "back".equals(action)
                || "home".equals(action) || "vol_up".equals(action)
                || "vol_down".equals(action) || "mute".equals(action)
                || "play_pause".equals(action);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static Map<String, Object> okMap(String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ok", true);
        map.put("message", message);
        return map;
    }

    private static Map<String, Object> errorMap(String error) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ok", false);
        map.put("error", error);
        return map;
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = input.read()) != -1) {
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                buffer.write(b);
                if (buffer.size() > 4096) {
                    throw new IOException("Header line too long");
                }
            }
        }
        if (b == -1 && buffer.size() == 0) {
            return null;
        }
        return buffer.toString(StandardCharsets.UTF_8.name());
    }

    private static byte[] readExact(InputStream input, int length) throws IOException {
        byte[] buffer = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(buffer, offset, length - offset);
            if (read == -1) {
                break;
            }
            offset += read;
        }
        return buffer;
    }

    private static void writeHtml(OutputStream output, int status, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + " OK\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        output.write(header.getBytes(StandardCharsets.US_ASCII));
        output.write(bytes);
        output.flush();
    }

    private static void writeJson(OutputStream output, int status, Map<String, Object> map) throws IOException {
        byte[] bytes = JsonMini.stringify(map).getBytes(StandardCharsets.UTF_8);
        String reason = status == 200 ? "OK" : (status == 401 ? "Unauthorized" : "Error");
        String header = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        output.write(header.getBytes(StandardCharsets.US_ASCII));
        output.write(bytes);
        output.flush();
    }
}
