package pro.sketchware.mcp;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Minimal, loopback-only MCP Streamable HTTP server. Exposes read-only app introspection tools. */
public final class McpLocalServer implements AutoCloseable {
    public static final int DEFAULT_PORT = 8765;
    private static final int MAX_BODY = 1024 * 1024;
    private final Context context;
    private final String bearer;
    private final ExecutorService clients = Executors.newCachedThreadPool();
    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public McpLocalServer(Context context, String bearer) {
        this.context = context.getApplicationContext();
        this.bearer = bearer == null ? "" : bearer;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        serverSocket = new ServerSocket(DEFAULT_PORT, 16, InetAddress.getByName("127.0.0.1"));
        running = true;
        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    socket.setSoTimeout(15000);
                    clients.execute(() -> handle(socket));
                } catch (IOException e) { if (running) stopQuietly(); }
            }
        }, "MCP-Local-Acceptor");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public boolean isRunning() { return running; }

    private void handle(Socket socket) {
        try (Socket s = socket;
             BufferedInputStream in = new BufferedInputStream(s.getInputStream());
             BufferedOutputStream out = new BufferedOutputStream(s.getOutputStream())) {
            String requestLine = readLine(in);
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) { write(out, 400, "Bad Request", ""); return; }
            String method = parts[0];
            String path = parts[1];
            java.util.Map<String,String> headers = new java.util.HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon+1).trim());
            }
            if (!"/mcp".equals(path)) { write(out, 404, "Not Found", ""); return; }
            if (!"POST".equalsIgnoreCase(method)) { write(out, 405, "Method Not Allowed", "", "Allow: POST\r\n"); return; }
            String origin = headers.get("origin");
            if (origin != null && !isLoopbackOrigin(origin)) { write(out, 403, "Forbidden", ""); return; }
            String auth = headers.get("authorization");
            if (bearer.isEmpty() || auth == null || !constantTimeEquals("Bearer " + bearer, auth)) {
                write(out, 401, "Unauthorized", "", "WWW-Authenticate: Bearer\r\n"); return;
            }
            int length = 0;
            try { length = Integer.parseInt(headers.getOrDefault("content-length", "0")); }
            catch (Exception ignored) {}
            if (length < 0 || length > MAX_BODY) { write(out, 413, "Payload Too Large", ""); return; }
            byte[] body = readExactly(in, length);
            JsonObject request = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonElement id = request.get("id");
            String rpcMethod = request.has("method") ? request.get("method").getAsString() : "";
            JsonObject params = request.has("params") && request.get("params").isJsonObject() ? request.getAsJsonObject("params") : new JsonObject();
            if (id == null || id.isJsonNull()) {
                write(out, 202, "Accepted", "", "");
                return;
            }
            JsonObject response = new JsonObject(); response.addProperty("jsonrpc", "2.0"); response.add("id", id);
            try {
                JsonElement result = dispatch(rpcMethod, params);
                response.add("result", result == null ? new JsonObject() : result);
                writeJson(out, response);
            } catch (RpcFailure e) {
                JsonObject error = new JsonObject(); error.addProperty("code", e.code); error.addProperty("message", e.getMessage());
                response.add("error", error); writeJson(out, response);
            }
        } catch (Exception ignored) {
            // Never leak internal stack traces or tokens to the network response.
        }
    }

    private JsonElement dispatch(String method, JsonObject params) throws RpcFailure {
        switch (method) {
            case "initialize": {
                JsonObject result = new JsonObject();
                result.addProperty("protocolVersion", "2025-03-26");
                JsonObject caps = new JsonObject(); caps.add("tools", new JsonObject()); caps.add("resources", new JsonObject());
                result.add("capabilities", caps);
                JsonObject info = new JsonObject(); info.addProperty("name", "Sketchware-Pro-Embedded-MCP"); info.addProperty("version", "2.0.0");
                result.add("serverInfo", info); return result;
            }
            case "ping": return new JsonObject();
            case "tools/list": {
                JsonObject result = new JsonObject(); JsonArray tools = new JsonArray();
                tools.add(tool("sketchware.get_app_context", "Read-only overview of Sketchware Pro version, Android runtime, installation identity, and MCP server capabilities."));
                tools.add(tool("sketchware.get_feature_catalog", "Returns the supported feature catalogue and permission boundaries. Does not perform actions."));
                tools.add(tool("sketchware.get_runtime_status", "Returns local MCP runtime and transport status."));
                result.add("tools", tools); return result;
            }
            case "tools/call": return callTool(params);
            case "resources/list": {
                JsonObject result = new JsonObject(); JsonArray resources = new JsonArray();
                JsonObject item = new JsonObject(); item.addProperty("uri", "sketchware://app/context"); item.addProperty("name", "Sketchware Pro app context"); item.addProperty("mimeType", "application/json"); resources.add(item);
                result.add("resources", resources); return result;
            }
            case "resources/read": {
                if (!params.has("uri") || !"sketchware://app/context".equals(params.get("uri").getAsString())) throw new RpcFailure(-32602, "Unknown resource URI");
                JsonObject result = new JsonObject(); JsonArray contents = new JsonArray(); JsonObject item = new JsonObject();
                item.addProperty("uri", "sketchware://app/context"); item.addProperty("mimeType", "application/json"); item.addProperty("text", appContext().toString()); contents.add(item); result.add("contents", contents); return result;
            }
            default: throw new RpcFailure(-32601, "Method not found");
        }
    }

    private JsonObject callTool(JsonObject params) throws RpcFailure {
        String name = params.has("name") ? params.get("name").getAsString() : "";
        JsonObject result = new JsonObject(); JsonArray content = new JsonArray(); JsonObject text = new JsonObject(); text.addProperty("type", "text");
        if ("sketchware.get_app_context".equals(name)) {
            text.addProperty("text", appContext().toString());
        } else if ("sketchware.get_feature_catalog".equals(name)) {
            JsonObject catalogue = new JsonObject(); catalogue.addProperty("control_model", "explicit allowlisted tools only");
            JsonArray read = new JsonArray(); read.add("app context"); read.add("runtime status"); read.add("feature catalogue"); catalogue.add("read_only", read);
            JsonArray restricted = new JsonArray(); restricted.add("project file modification"); restricted.add("build/export"); restricted.add("device settings changes"); restricted.add("shell/ADB operations");
            catalogue.add("not_exposed_without_separate_permissioned_implementation", restricted);
            text.addProperty("text", catalogue.toString());
        } else if ("sketchware.get_runtime_status".equals(name)) {
            JsonObject status = new JsonObject(); status.addProperty("server", running ? "running" : "stopped"); status.addProperty("bind", "127.0.0.1"); status.addProperty("port", DEFAULT_PORT); status.addProperty("transport", "Streamable HTTP POST"); text.addProperty("text", status.toString());
        } else throw new RpcFailure(-32602, "Unknown tool: " + name);
        content.add(text); result.add("content", content); result.addProperty("isError", false); return result;
    }

    private JsonObject appContext() {
        JsonObject data = new JsonObject(); data.addProperty("applicationId", context.getPackageName());
        try { PackageInfo p = context.getPackageManager().getPackageInfo(context.getPackageName(), 0); data.addProperty("versionName", p.versionName); data.addProperty("versionCode", Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode); } catch (Exception ignored) {}
        data.addProperty("androidRelease", Build.VERSION.RELEASE); data.addProperty("androidSdk", Build.VERSION.SDK_INT);
        data.addProperty("deviceManufacturer", Build.MANUFACTURER); data.addProperty("deviceModel", Build.MODEL);
        data.addProperty("installationId", McpDeviceIdentity.installationId(context)); data.addProperty("oauthClientId", McpDeviceIdentity.clientId(context));
        data.addProperty("mcpServer", "Sketchware-Pro-Embedded-MCP"); data.addProperty("mcpProtocol", "2025-03-26");
        return data;
    }

    private static JsonObject tool(String name, String description) {
        JsonObject t = new JsonObject(); t.addProperty("name", name); t.addProperty("description", description);
        JsonObject schema = new JsonObject(); schema.addProperty("type", "object"); schema.add("properties", new JsonObject()); t.add("inputSchema", schema); return t;
    }
    private static String readLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c;
        while ((c = in.read()) != -1) { if (c == '\n') break; if (c != '\r') b.write(c); if (b.size() > 8192) throw new IOException("Header too long"); }
        if (c == -1 && b.size() == 0) return null; return b.toString("UTF-8");
    }
    private static byte[] readExactly(BufferedInputStream in, int count) throws IOException {
        byte[] out = new byte[count]; int offset = 0; while (offset < count) { int n = in.read(out, offset, count-offset); if (n < 0) throw new IOException("Unexpected EOF"); offset += n; } return out;
    }
    private static boolean isLoopbackOrigin(String value) {
        try { java.net.URI u = java.net.URI.create(value); String h = u.getHost(); return h != null && (h.equalsIgnoreCase("localhost") || h.equals("127.0.0.1") || h.equals("[::1]") || h.equals("::1")); }
        catch (Exception e) { return false; }
    }
    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false; return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
    private static void writeJson(BufferedOutputStream out, JsonObject json) throws IOException { write(out, 200, "OK", json.toString(), "Content-Type: application/json\r\n"); }
    private static void write(BufferedOutputStream out, int code, String label, String body) throws IOException { write(out, code, label, body, ""); }
    private static void write(BufferedOutputStream out, int code, String label, String body, String extra) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + code + " " + label + "\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\nCache-Control: no-store\r\n" + extra + "\r\n";
        out.write(headers.getBytes(StandardCharsets.UTF_8)); out.write(bytes); out.flush();
    }
    private void stopQuietly() { try { close(); } catch (Exception ignored) {} }
    @Override public synchronized void close() {
        running = false; try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        serverSocket = null; clients.shutdownNow();
    }
    private static final class RpcFailure extends Exception { final int code; RpcFailure(int c, String m) { super(m); code = c; } }
}
