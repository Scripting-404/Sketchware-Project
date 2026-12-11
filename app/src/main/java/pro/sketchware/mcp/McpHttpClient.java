package pro.sketchware.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** MCP JSON-RPC client using the Streamable HTTP transport (with SSE response parsing). */
public final class McpHttpClient {
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final String PROTOCOL_VERSION = "2025-03-26";
    private final OkHttpClient http;
    private final String endpoint;
    private final String bearerToken;
    private final AtomicLong ids = new AtomicLong(1);
    private String sessionId;

    public McpHttpClient(String endpoint, String bearerToken) {
        if (endpoint == null || !(endpoint.startsWith("https://") || isLoopbackHttp(endpoint))) {
            throw new IllegalArgumentException("Gunakan HTTPS. HTTP hanya diizinkan untuk localhost/127.0.0.1.");
        }
        this.endpoint = endpoint;
        this.bearerToken = bearerToken == null ? "" : bearerToken.trim();
        this.http = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(75, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();
    }

    private static boolean isLoopbackHttp(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost();
            return "http".equalsIgnoreCase(uri.getScheme()) && ("localhost".equalsIgnoreCase(host)
                    || "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host));
        } catch (Exception ignored) { return false; }
    }

    public synchronized JsonObject initialize() throws IOException {
        JsonObject params = new JsonObject();
        JsonObject protocol = new JsonObject();
        protocol.addProperty("protocolVersion", PROTOCOL_VERSION);
        JsonObject capabilities = new JsonObject();
        params.add("protocolVersion", protocol.get("protocolVersion"));
        params.add("capabilities", capabilities);
        JsonObject clientInfo = new JsonObject();
        clientInfo.addProperty("name", "Sketchware-Pro-MCP-Client");
        clientInfo.addProperty("version", "1.0.0");
        params.add("clientInfo", clientInfo);
        JsonObject result = rpc("initialize", params);
        notifyServer("notifications/initialized", new JsonObject());
        return result;
    }

    public JsonArray listTools() throws IOException {
        JsonArray all = new JsonArray();
        String cursor = null;
        // MCP servers may paginate their tool catalogue.
        for (int page = 0; page < 100; page++) {
            JsonObject params = new JsonObject();
            if (cursor != null) params.addProperty("cursor", cursor);
            JsonObject result = rpc("tools/list", params);
            JsonArray tools = result.getAsJsonArray("tools");
            if (tools != null) for (JsonElement tool : tools) all.add(tool);
            JsonElement next = result.get("nextCursor");
            if (next == null || next.isJsonNull() || next.getAsString().isEmpty()) break;
            cursor = next.getAsString();
        }
        return all;
    }

    public JsonObject callTool(String name, JsonObject arguments) throws IOException {
        JsonObject params = new JsonObject();
        params.addProperty("name", name);
        params.add("arguments", arguments == null ? new JsonObject() : arguments);
        return rpc("tools/call", params);
    }

    private synchronized JsonObject rpc(String method, JsonObject params) throws IOException {
        long id = ids.getAndIncrement();
        JsonObject payload = new JsonObject();
        payload.addProperty("jsonrpc", "2.0");
        payload.addProperty("id", id);
        payload.addProperty("method", method);
        payload.add("params", params);
        JsonObject response = post(payload);
        if (response.has("error")) throw new IOException("MCP " + method + ": " + response.get("error"));
        JsonElement result = response.get("result");
        if (result == null || !result.isJsonObject()) return new JsonObject();
        return result.getAsJsonObject();
    }

    private synchronized void notifyServer(String method, JsonObject params) throws IOException {
        JsonObject payload = new JsonObject();
        payload.addProperty("jsonrpc", "2.0");
        payload.addProperty("method", method);
        payload.add("params", params);
        post(payload);
    }

    private JsonObject post(JsonObject payload) throws IOException {
        RequestBody body = RequestBody.create(payload.toString(), JSON);
        Request.Builder builder = new Request.Builder().url(endpoint).post(body)
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json");
        if (!bearerToken.isEmpty()) builder.header("Authorization", "Bearer " + bearerToken);
        if (sessionId != null && !sessionId.isEmpty()) builder.header("Mcp-Session-Id", sessionId);
        try (Response response = http.newCall(builder.build()).execute()) {
            String newSession = response.header("Mcp-Session-Id");
            if (newSession != null && !newSession.isEmpty()) sessionId = newSession;
            ResponseBody responseBody = response.body();
            String text = responseBody == null ? "" : responseBody.string();
            if (!response.isSuccessful()) throw new IOException("HTTP " + response.code() + ": " + trim(text));
            if (text.trim().isEmpty()) return new JsonObject();
            String type = response.header("Content-Type", "");
            if (type.contains("text/event-stream")) {
                StringBuilder data = new StringBuilder();
                for (String line : text.split("\\r?\\n")) {
                    if (line.startsWith("data:")) {
                        if (data.length() > 0) data.append('\n');
                        data.append(line.substring(5).trim());
                    }
                }
                text = data.toString();
            }
            try { return JsonParser.parseString(text).getAsJsonObject(); }
            catch (Exception e) { throw new IOException("Respons MCP bukan JSON-RPC yang valid: " + trim(text), e); }
        }
    }

    private static String trim(String value) {
        if (value == null) return "";
        value = value.trim();
        return value.length() > 600 ? value.substring(0, 600) + "…" : value;
    }
}
