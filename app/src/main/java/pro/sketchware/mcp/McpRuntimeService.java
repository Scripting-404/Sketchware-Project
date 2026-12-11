package pro.sketchware.mcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import java.io.IOException;

/** User-visible foreground service hosting the loopback MCP endpoint while enabled. */
public final class McpRuntimeService extends Service {
    public static final String ACTION_START = "pro.sketchware.mcp.START";
    public static final String ACTION_STOP = "pro.sketchware.mcp.STOP";
    public static final String PREFS = "mcp_secure_tokens";
    public static final String TOKEN_KEY = "embedded_server_bearer";
    private static final String CHANNEL = "mcp_runtime";
    private static final int NOTIFICATION_ID = 7310;
    private McpLocalServer server;

    public static void start(android.content.Context context) {
        Intent i = new Intent(context, McpRuntimeService.class); i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i); else context.startService(i);
    }
    public static void stop(android.content.Context context) {
        Intent i = new Intent(context, McpRuntimeService.class); i.setAction(ACTION_STOP); context.startService(i);
    }

    @Override public void onCreate() { super.onCreate(); createChannel(); }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        startForeground(NOTIFICATION_ID, notification());
        try {
            String token = new McpTokenVault(this).get(TOKEN_KEY);
            if (token.isEmpty()) { token = McpDeviceIdentity.newBearerToken(); new McpTokenVault(this).put(TOKEN_KEY, token); }
            if (server == null || !server.isRunning()) { server = new McpLocalServer(this, token); server.start(); }
        } catch (Exception e) { stopSelf(); }
        return START_STICKY;
    }
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CHANNEL, "MCP runtime", NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Menampilkan status saat MCP Server lokal aktif.");
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
    }
    private Notification notification() {
        Intent stop = new Intent(this, McpStopReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(this, 7311, stop, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        return new NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Sketchware MCP Server aktif")
                .setContentText("Loopback 127.0.0.1:8765/mcp · ketuk Stop untuk mematikan")
                .setOngoing(true).addAction(android.R.drawable.ic_media_pause, "Stop", pi).build();
    }
    @Override public void onDestroy() { if (server != null) server.close(); server = null; super.onDestroy(); }
    @Nullable @Override public IBinder onBind(Intent intent) { return null; }
}
