package pro.sketchware.mcp;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/** Keeps an outbound WebSocket to the user's Cloudflare Worker and runs the tool calls it forwards. */
public final class McpRelayService extends Service {
    private static final String ACTION_START = "pro.sketchware.mcp.relay.START";
    private static final String ACTION_STOP = "pro.sketchware.mcp.relay.STOP";
    private static final int NOTIFICATION_ID = 7320;
    private static volatile McpRelayService instance;

    private final OkHttpClient http = new OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build();
    private final ExecutorService calls = Executors.newCachedThreadPool();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private WebSocket socket;
    private boolean wanted;
    private int attempt;
    private Runnable reconnectTask;

    public static void start(Context context) {
        McpRelayPrefs.setAutoConnect(context, true);
        Intent intent = new Intent(context, McpRelayService.class).setAction(ACTION_START);
        context.startForegroundService(intent);
    }

    public static void stop(Context context) {
        McpRelayPrefs.setAutoConnect(context, false);
        context.stopService(new Intent(context, McpRelayService.class));
        McpRelayState.setStatus("Disconnected", false);
    }

    /** Asks the Worker for a new one-time pairing code. Returns false when not connected. */
    public static boolean requestPairingCode() {
        McpRelayService s = instance;
        return s != null && s.send("{\"type\":\"pair.new\"}");
    }

    static boolean running() { return instance != null; }

    public static boolean revokeAllAccess() {
        McpRelayService s = instance;
        return s != null && s.send("{\"type\":\"revoke.all\"}");
    }

    /** Tells the Worker to forget this device so another phone (or a fresh install) can pair. */
    public static boolean unclaim() {
        McpRelayService s = instance;
        return s != null && s.send("{\"type\":\"unclaim\"}");
    }

    @Override public void onCreate() {
        super.onCreate();
        McpNotifier.ensureChannels(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            McpRelayPrefs.setAutoConnect(this, false);
            McpRelayState.setStatus("Disconnected", false);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, notification("Connecting..."));
        if (intent == null && !McpRelayPrefs.autoConnect(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        McpLogBuffer.register(getApplicationContext());
        connectNow();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        synchronized (lock) {
            wanted = false;
            cancelReconnect();
            if (socket != null) {
                socket.close(1000, "service stopped");
                socket = null;
            }
        }
        calls.shutdownNow();
        McpLogBuffer.unregister(getApplicationContext());
        if (instance == this) instance = null;
        McpRelayState.setStatus("Disconnected", false);
        super.onDestroy();
    }

    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    // ------------------------------------------------------------ connection

    private void connectNow() {
        synchronized (lock) {
            wanted = true;
            cancelReconnect();
            if (socket != null) {
                socket.cancel();
                socket = null;
            }
            String base = McpRelayPrefs.normalizeBase(McpRelayPrefs.workerUrl(this));
            if (base == null) {
                wanted = false;
                McpRelayState.setStatus("Invalid Worker URL. Use https://your-worker.workers.dev", false);
                updateNotification("Invalid Worker URL");
                return;
            }
            String key;
            try {
                key = McpRelayPrefs.deviceKey(this);
            } catch (Exception e) {
                wanted = false;
                McpRelayState.setStatus("Could not read the secure device key: " + e.getMessage(), false);
                return;
            }
            Request.Builder builder = new Request.Builder()
                    .url(McpRelayPrefs.webSocketUrl(base))
                    .header("Authorization", "Bearer " + key);
            String legacy = McpRelayPrefs.legacyKey(this);
            if (!legacy.isEmpty()) builder.header("X-Legacy-Key", legacy);
            Request request = builder.build();
            McpRelayState.setStatus("Connecting to " + base.substring(base.indexOf("://") + 3) + "...", false);
            updateNotification("Connecting...");
            socket = http.newWebSocket(request, new RelayListener());
        }
    }

    private void scheduleReconnect() {
        synchronized (lock) {
            if (!wanted) return;
            long delay = Math.min(60000L, 2000L << Math.min(attempt, 5));
            attempt++;
            cancelReconnect();
            reconnectTask = this::connectNow;
            main.postDelayed(reconnectTask, delay);
            McpRelayState.setStatus("Reconnecting in " + (delay / 1000) + "s...", false);
            updateNotification("Reconnecting...");
        }
    }

    private void cancelReconnect() {
        if (reconnectTask != null) {
            main.removeCallbacks(reconnectTask);
            reconnectTask = null;
        }
    }

    private boolean send(String text) {
        WebSocket s;
        synchronized (lock) { s = socket; }
        return s != null && s.send(text);
    }

    private boolean isCurrent(WebSocket ws) {
        synchronized (lock) { return ws == socket; }
    }

    private final class RelayListener extends WebSocketListener {
        @Override public void onOpen(WebSocket webSocket, Response response) {
            if (!isCurrent(webSocket)) return;
            attempt = 0;
            McpRelayState.setStatus("Connected", true);
            McpRelayState.log("Connected to relay");
            updateNotification("Connected");
        }

        @Override public void onMessage(WebSocket webSocket, String text) {
            if (!isCurrent(webSocket)) return;
            try {
                JsonElement parsed = JsonParser.parseString(text);
                if (!parsed.isJsonObject()) return;
                handleMessage(webSocket, parsed.getAsJsonObject());
            } catch (Exception e) {
                McpRelayState.log("Bad message from relay: " + e.getMessage());
            }
        }

        @Override public void onClosing(WebSocket webSocket, int code, String reason) {
            webSocket.close(1000, null);
        }

        @Override public void onClosed(WebSocket webSocket, int code, String reason) {
            if (!isCurrent(webSocket)) return;
            McpRelayState.log("Relay closed the connection" + (reason == null || reason.isEmpty() ? "" : " (" + reason + ")"));
            if ("unclaimed".equals(reason)) {
                synchronized (lock) { wanted = false; }
                McpRelayPrefs.setAutoConnect(McpRelayService.this, false);
                McpRelayPrefs.forgetDeviceKey(McpRelayService.this);
                McpRelayState.setStatus("Relay forgotten. Connect again to pair a new one.", false);
                stopSelf();
                return;
            }
            McpRelayState.setStatus("Disconnected", false);
            scheduleReconnect();
        }

        @Override public void onFailure(WebSocket webSocket, Throwable t, @Nullable Response response) {
            if (!isCurrent(webSocket)) return;
            int code = response == null ? 0 : response.code();
            if (code == 401 || code == 403) {
                synchronized (lock) { wanted = false; }
                String why = code == 403
                        ? "This Worker is already paired with another device (HTTP 403). Redeploy the Worker under a new name, or reset it, then connect again."
                        : "The Worker rejected the connection (HTTP 401).";
                McpRelayState.setStatus(why, false);
                McpRelayState.log(why);
                updateNotification("Rejected by Worker");
                return;
            }
            if (code == 404 || code == 426 || code == 500) {
                McpRelayState.log("Worker answered HTTP " + code + ". Check the URL and the Durable Object binding.");
            } else {
                McpRelayState.log("Connection failed: " + (t == null ? "unknown error" : t.getMessage()));
            }
            McpRelayState.setStatus("Connection failed", false);
            scheduleReconnect();
        }
    }

    private void handleMessage(WebSocket ws, JsonObject msg) {
        String type = msg.has("type") ? msg.get("type").getAsString() : "";
        switch (type) {
            case "hello":
                McpRelayPrefs.dropLegacyKey(McpRelayService.this);
                McpRelayState.log(msg.has("claimed") && msg.get("claimed").getAsBoolean()
                        ? "Relay paired with this device (first connection)"
                        : "Relay recognised this device");
                break;
            case "pair.code": {
                String code = msg.get("code").getAsString();
                int ttl = msg.has("expiresIn") ? msg.get("expiresIn").getAsInt() : 600;
                McpRelayState.setPairingCode(code, System.currentTimeMillis() + ttl * 1000L);
                McpRelayState.log("Pairing code generated (valid " + (ttl / 60) + " min)");
                break;
            }
            case "revoked":
                McpRelayState.log("All connector access revoked (" + (msg.has("count") ? msg.get("count").getAsInt() : 0) + " tokens)");
                break;
            case "call":
                calls.execute(() -> runCall(ws, msg));
                break;
            default:
                break;
        }
    }

    private void runCall(WebSocket ws, JsonObject msg) {
        String id = msg.get("id").getAsString();
        String tool = msg.has("tool") ? msg.get("tool").getAsString() : "";
        JsonObject args = msg.has("args") && msg.get("args").isJsonObject() ? msg.getAsJsonObject("args") : new JsonObject();
        McpRelayState.log("Tool call: " + tool);
        JsonObject reply = McpToolRunner.run(getApplicationContext(), tool, args);
        boolean ok = reply.has("ok") && reply.get("ok").getAsBoolean();
        reply.addProperty("type", "result");
        reply.addProperty("id", id);
        ws.send(reply.toString());
        McpRelayState.log("Tool " + tool + ": " + (ok ? "ok" : (reply.has("denied") ? "denied" : "error")));
    }

    // ------------------------------------------------------------ notification

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, McpRelayActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, McpRelayService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(this, McpNotifier.CHANNEL_RELAY)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Sketchware MCP relay")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(0, "Disconnect", stop)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, notification(text));
    }
}
