package pro.sketchware.mcp;

import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.net.URLDecoder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal MCP server (Streamable HTTP transport, JSON responses only) with bearer-token auth.
 * Endpoint: POST /mcp
 */
public final class McpHttpServer {
    private static final String TAG = "McpHttpServer";
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final int MAX_HEADERS = 100;
    private static final int SOCKET_TIMEOUT_MS = 15_000;
    private static final String LATEST_PROTOCOL = "2025-06-18";
    private static final List<String> SUPPORTED_PROTOCOLS = Arrays.asList("2025-06-18", "2025-03-26", "2024-11-05");

    private final int port;
    private final boolean lan;
    private final McpOAuth oauth;
    private final McpTools tools;
    private final RateLimiter limiter = new RateLimiter();

    private volatile boolean closed;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private Thread acceptThread;

    public McpHttpServer(int port, boolean lan, McpOAuth oauth, McpTools tools) {
        this.port = port;
        this.lan = lan;
        this.oauth = oauth;
        this.tools = tools;
    }

    public synchronized void start() throws IOException {
        if (serverSocket != null) return;
        closed = false;
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(InetAddress.getByName(lan ? "0.0.0.0" : "127.0.0.1"), port));
        serverSocket = socket;
        pool = Executors.newFixedThreadPool(8);
        acceptThread = new Thread(() -> {
            while (!closed) {
                try {
                    Socket client = socket.accept();
                    pool.execute(() -> handle(client));
                } catch (IOException e) {
                    if (closed) break;
                    Log.w(TAG, "accept failed: " + e.getMessage());
                } catch (RuntimeException e) {
                    if (closed) break;
                }
            }
        }, "mcp-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public synchronized void stop() {
        closed = true;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    // ---- HTTP ----

    private void handle(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(SOCKET_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 3) {
                respond(out, 400, "text/plain", "Bad request", null);
                return;
            }
            Map<String, String> headers = new HashMap<>();
            String line;
            int count = 0;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                if (++count > MAX_HEADERS) {
                    respond(out, 431, "text/plain", "Too many headers", null);
                    return;
                }
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                }
            }

            String method = parts[0].toUpperCase(Locale.ROOT);
            String path = parts[1];
            int query = path.indexOf('?');
            if (query >= 0) path = path.substring(0, query);

            if (headers.containsKey("transfer-encoding")) {
                respond(out, 411, "text/plain", "Chunked bodies are not supported; send Content-Length", null);
                return;
            }

            String ip = clientIp(headers, s);
            String base = baseUrl(headers);
            boolean wellKnown = path.startsWith("/.well-known/");
            boolean oauthEndpoint = wellKnown || path.equals("/register") || path.equals("/token");

            if (method.equals("OPTIONS") && oauthEndpoint) {
                Map<String, String> cors = corsHeaders();
                cors.put("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
                cors.put("Access-Control-Allow-Headers", "Content-Type, Authorization");
                respond(out, 204, "text/plain", "", cors);
                return;
            }

            if (method.equals("GET") && path.equals("/health")) {
                respond(out, 200, "text/plain", "ok", null);
                return;
            }

            // Body (needed by POST endpoints)
            byte[] body = new byte[0];
            String lengthHeader = headers.get("content-length");
            if (lengthHeader != null) {
                int length;
                try {
                    length = Integer.parseInt(lengthHeader);
                } catch (NumberFormatException e) {
                    respond(out, 400, "text/plain", "Bad Content-Length", null);
                    return;
                }
                if (length < 0 || length > MAX_BODY) {
                    respond(out, 413, "text/plain", "Body too large", null);
                    return;
                }
                if ("100-continue".equalsIgnoreCase(headers.get("expect"))) {
                    out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
                body = readFully(in, length);
            }
            String bodyText = new String(body, StandardCharsets.UTF_8);

            // ---- OAuth discovery & endpoints ----
            if (method.equals("GET") && (path.equals("/.well-known/oauth-protected-resource")
                    || path.startsWith("/.well-known/oauth-protected-resource/"))) {
                sendOAuth(out, oauth.protectedResourceMetadata(base), true);
                return;
            }
            if (method.equals("GET") && (path.equals("/.well-known/oauth-authorization-server")
                    || path.startsWith("/.well-known/oauth-authorization-server/")
                    || path.equals("/.well-known/openid-configuration")
                    || path.startsWith("/.well-known/openid-configuration/"))) {
                sendOAuth(out, oauth.authServerMetadata(base), true);
                return;
            }
            if (method.equals("POST") && path.equals("/register")) {
                sendOAuth(out, oauth.register(bodyText), true);
                return;
            }
            if (path.equals("/authorize")) {
                if (method.equals("GET")) {
                    sendOAuth(out, oauth.authorizeGet(parseForm(queryOf(parts[1]))), false);
                } else if (method.equals("POST")) {
                    if (limiter.blocked(ip)) {
                        respond(out, 429, "text/plain", "Too many failed attempts. Try again later.", null);
                        return;
                    }
                    McpOAuth.Resp resp = oauth.authorizePost(parseForm(bodyText));
                    if (resp.failedAuth) limiter.fail(ip);
                    sendOAuth(out, resp, false);
                } else {
                    respond(out, 405, "text/plain", "Method not allowed", null);
                }
                return;
            }
            if (path.equals("/token")) {
                if (!method.equals("POST")) {
                    respond(out, 405, "text/plain", "Method not allowed", null);
                    return;
                }
                if (limiter.blocked(ip)) {
                    respond(out, 429, "text/plain", "Too many failed attempts. Try again later.", null);
                    return;
                }
                McpOAuth.Resp resp = oauth.token(parseForm(bodyText), headers.get("authorization"));
                if (resp.failedAuth) limiter.fail(ip);
                sendOAuth(out, resp, true);
                return;
            }

            // ---- MCP endpoint ----
            if (!path.equals("/mcp") && !path.equals("/")) {
                respond(out, 404, "text/plain", "Not found", null);
                return;
            }

            if (!originAllowed(headers.get("origin"))) {
                respond(out, 403, "text/plain", "Forbidden origin", null);
                return;
            }

            if (limiter.blocked(ip)) {
                respond(out, 429, "text/plain", "Too many failed attempts. Try again later.", null);
                return;
            }
            if (!authorized(headers.get("authorization"))) {
                limiter.fail(ip);
                Map<String, String> extra = new HashMap<>();
                extra.put("WWW-Authenticate", "Bearer realm=\"sketchware-pro-mcp\", resource_metadata=\""
                        + base + "/.well-known/oauth-protected-resource\"");
                respond(out, 401, "text/plain", "Unauthorized", extra);
                return;
            }

            if (!method.equals("POST")) {
                Map<String, String> extra = new HashMap<>();
                extra.put("Allow", "POST");
                respond(out, 405, "text/plain", "Method not allowed", extra);
                return;
            }

            processRpc(out, new String(body, StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.d(TAG, "connection error: " + e.getMessage());
        } catch (RuntimeException e) {
            Log.w(TAG, "handler error", e);
        }
    }

    private boolean authorized(String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) return false;
        return oauth.isValidAccessToken(header.substring(7).trim());
    }

    private static final Pattern HOST_PATTERN = Pattern.compile("[A-Za-z0-9.:\\-\\[\\]]{1,255}");

    private static String first(String value) {
        if (value == null) return null;
        int comma = value.indexOf(',');
        return (comma >= 0 ? value.substring(0, comma) : value).trim();
    }

    /** Public base URL, honoring reverse proxies / tunnels (Cloudflare Tunnel, ngrok, ...). */
    private static String baseUrl(Map<String, String> h) {
        String proto = first(h.get("x-forwarded-proto"));
        if (proto == null || !(proto.equals("http") || proto.equals("https"))) proto = "http";
        String host = first(h.get("x-forwarded-host"));
        if (host == null || host.isEmpty()) host = h.get("host");
        if (host == null || !HOST_PATTERN.matcher(host).matches()) host = "127.0.0.1";
        return proto + "://" + host;
    }

    private static String clientIp(Map<String, String> h, Socket s) {
        String ip = first(h.get("cf-connecting-ip"));
        if (ip == null || ip.isEmpty()) ip = first(h.get("x-forwarded-for"));
        if (ip == null || ip.isEmpty()) ip = s.getInetAddress() != null ? s.getInetAddress().getHostAddress() : "unknown";
        return ip.length() > 64 ? ip.substring(0, 64) : ip;
    }

    private static String queryOf(String target) {
        int q = target.indexOf('?');
        return q >= 0 ? target.substring(q + 1) : "";
    }

    private static Map<String, String> parseForm(String data) {
        Map<String, String> map = new HashMap<>();
        if (data == null || data.isEmpty()) return map;
        for (String pair : data.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            try {
                map.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    private static Map<String, String> corsHeaders() {
        Map<String, String> cors = new HashMap<>();
        cors.put("Access-Control-Allow-Origin", "*");
        return cors;
    }

    private void sendOAuth(OutputStream out, McpOAuth.Resp resp, boolean cors) throws IOException {
        Map<String, String> headers = new HashMap<>(resp.headers);
        if (cors) headers.putAll(corsHeaders());
        respond(out, resp.status, resp.contentType, resp.body, headers);
    }

    /** Throttles repeated credential failures per client IP. */
    private static final class RateLimiter {
        private static final int MAX_FAILURES = 10;
        private static final long WINDOW_MS = 5 * 60 * 1000L;
        private final Map<String, long[]> failures = new HashMap<>();

        synchronized boolean blocked(String ip) {
            long[] e = failures.get(ip);
            if (e == null) return false;
            if (System.currentTimeMillis() - e[1] > WINDOW_MS) {
                failures.remove(ip);
                return false;
            }
            return e[0] >= MAX_FAILURES;
        }

        synchronized void fail(String ip) {
            if (failures.size() > 1000) failures.clear();
            long now = System.currentTimeMillis();
            long[] e = failures.get(ip);
            if (e == null || now - e[1] > WINDOW_MS) {
                failures.put(ip, new long[]{1, now});
            } else {
                e[0]++;
            }
        }
    }

    /** Blocks browser pages on other origins from talking to a loopback-only server (DNS rebinding / CSRF). */
    private boolean originAllowed(String origin) {
        if (origin == null || lan) return true;
        String o = origin.toLowerCase(Locale.ROOT);
        return o.startsWith("http://localhost") || o.startsWith("http://127.0.0.1")
                || o.startsWith("https://localhost") || o.startsWith("https://127.0.0.1");
    }

    // ---- JSON-RPC ----

    private void processRpc(OutputStream out, String body) throws IOException {
        JsonElement root;
        try {
            root = JsonParser.parseString(body);
        } catch (RuntimeException e) {
            respondJson(out, 400, errorResponse(null, -32700, "Parse error"));
            return;
        }

        if (root.isJsonArray()) {
            JsonArray responses = new JsonArray();
            for (JsonElement el : root.getAsJsonArray()) {
                JsonObject response = el.isJsonObject() ? handleMessage(el.getAsJsonObject())
                        : errorResponse(null, -32600, "Invalid Request");
                if (response != null) responses.add(response);
            }
            if (responses.size() == 0) {
                respond(out, 202, "text/plain", "", null);
            } else {
                respondJson(out, 200, responses);
            }
        } else if (root.isJsonObject()) {
            JsonObject response = handleMessage(root.getAsJsonObject());
            if (response == null) {
                respond(out, 202, "text/plain", "", null);
            } else {
                respondJson(out, 200, response);
            }
        } else {
            respondJson(out, 400, errorResponse(null, -32600, "Invalid Request"));
        }
    }

    /** Returns null for notifications and client responses (no reply needed). */
    private JsonObject handleMessage(JsonObject msg) {
        JsonElement id = msg.get("id");
        JsonElement methodEl = msg.get("method");
        if (methodEl == null || !methodEl.isJsonPrimitive()) {
            if (msg.has("result") || msg.has("error")) return null;
            return errorResponse(id, -32600, "Invalid Request");
        }
        if (id == null) return null; // notification

        String method = methodEl.getAsString();
        JsonObject params = msg.get("params") != null && msg.get("params").isJsonObject()
                ? msg.getAsJsonObject("params") : new JsonObject();
        try {
            switch (method) {
                case "initialize": {
                    String requested = params.has("protocolVersion") && params.get("protocolVersion").isJsonPrimitive()
                            ? params.get("protocolVersion").getAsString() : LATEST_PROTOCOL;
                    JsonObject result = new JsonObject();
                    result.addProperty("protocolVersion",
                            SUPPORTED_PROTOCOLS.contains(requested) ? requested : LATEST_PROTOCOL);
                    JsonObject capabilities = new JsonObject();
                    JsonObject toolsCap = new JsonObject();
                    toolsCap.addProperty("listChanged", false);
                    capabilities.add("tools", toolsCap);
                    result.add("capabilities", capabilities);
                    JsonObject info = new JsonObject();
                    info.addProperty("name", "sketchware-pro-mcp");
                    info.addProperty("version", "1.0.0");
                    result.add("serverInfo", info);
                    result.addProperty("instructions",
                            "Tools for inspecting Sketchware Pro projects on this device. Paths are relative to /sdcard/.sketchware. "
                                    + "Project metadata is available via list_projects; custom code lives in data/<sc_id>/files.");
                    return successResponse(id, result);
                }
                case "ping":
                    return successResponse(id, new JsonObject());
                case "tools/list": {
                    JsonObject result = new JsonObject();
                    result.add("tools", tools.listTools());
                    return successResponse(id, result);
                }
                case "tools/call": {
                    JsonElement nameEl = params.get("name");
                    if (nameEl == null || !nameEl.isJsonPrimitive()) {
                        return errorResponse(id, -32602, "Missing tool name");
                    }
                    JsonObject args = params.get("arguments") != null && params.get("arguments").isJsonObject()
                            ? params.getAsJsonObject("arguments") : new JsonObject();
                    return successResponse(id, tools.call(nameEl.getAsString(), args));
                }
                default:
                    return errorResponse(id, -32601, "Method not found: " + method);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "rpc error", e);
            return errorResponse(id, -32603, "Internal error");
        }
    }

    private static JsonObject successResponse(JsonElement id, JsonObject result) {
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id);
        response.add("result", result);
        return response;
    }

    private static JsonObject errorResponse(JsonElement id, int code, String message) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id == null ? com.google.gson.JsonNull.INSTANCE : id);
        response.add("error", error);
        return response;
    }

    // ---- low-level I/O ----

    private static void respondJson(OutputStream out, int status, JsonElement json) throws IOException {
        respond(out, status, "application/json; charset=utf-8", json.toString(), null);
    }

    private static void respond(OutputStream out, int status, String contentType, String body,
                                Map<String, String> extraHeaders) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n");
        head.append("Content-Type: ").append(contentType).append("\r\n");
        head.append("Content-Length: ").append(bytes.length).append("\r\n");
        head.append("Cache-Control: no-store\r\n");
        head.append("Connection: close\r\n");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                head.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        head.append("\r\n");
        out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static String reason(int status) {
        return switch (status) {
            case 200 -> "OK";
            case 202 -> "Accepted";
            case 201 -> "Created";
            case 204 -> "No Content";
            case 302 -> "Found";
            case 429 -> "Too Many Requests";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 411 -> "Length Required";
            case 413 -> "Payload Too Large";
            case 431 -> "Request Header Fields Too Large";
            default -> "Error";
        };
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buffer.write(b);
            if (buffer.size() > 16 * 1024) throw new IOException("Header line too long");
        }
        if (b == -1 && buffer.size() == 0) return null;
        return new String(buffer.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int off = 0;
        while (off < length) {
            int n = in.read(data, off, length - off);
            if (n < 0) throw new IOException("Unexpected end of body");
            off += n;
        }
        return data;
    }
}
