package pro.sketchware.mcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;

import java.io.File;

import a.a.a.lC;
import pro.sketchware.R;

public class McpServerService extends Service {
    public static final String ACTION_STOP = "pro.sketchware.mcp.STOP";
    private static final String CHANNEL_ID = "mcp_server";
    private static final int NOTIFICATION_ID = 7471;

    private static volatile boolean running;
    private static volatile String lastError;

    private McpHttpServer server;
    private PowerManager.WakeLock wakeLock;

    public static boolean isRunning() {
        return running;
    }

    @Nullable
    public static String getLastError() {
        return lastError;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        lastError = null;
        int port = McpPrefs.getPort(this);
        boolean lan = McpPrefs.isLanEnabled(this);
        startForeground(NOTIFICATION_ID, buildNotification(port, lan));

        synchronized (this) {
            if (server != null) {
                server.stop();
                server = null;
            }
            try {
                final Context context = getApplicationContext();
                McpTools tools = new McpTools(
                        new File(Environment.getExternalStorageDirectory(), ".sketchware"),
                        () -> McpPrefs.isWriteAllowed(context),
                        lC::a);
                McpOAuth oauth = new McpOAuth(
                        McpPrefs.getToken(this),
                        McpPrefs.getClientId(this),
                        McpPrefs.getClientSecret(this),
                        McpPrefs.store(this));
                server = new McpHttpServer(port, lan, oauth, tools);
                server.start();
                running = true;
                acquireWakeLock();
            } catch (Exception e) {
                lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                running = false;
                stopSelf();
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        synchronized (this) {
            if (server != null) {
                server.stop();
                server = null;
            }
        }
        running = false;
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null || (wakeLock != null && wakeLock.isHeld())) return;
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SketchwarePro:McpServer");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    private Notification buildNotification(int port, boolean lan) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "MCP Server", NotificationManager.IMPORTANCE_LOW));
        }
        int piFlags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, McpServerActivity.class), piFlags);
        Intent stopIntent = new Intent(this, McpServerService.class).setAction(ACTION_STOP);
        PendingIntent stop = PendingIntent.getService(this, 1, stopIntent, piFlags);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_sketchware_24)
                .setContentTitle("Sketchware Pro MCP Server")
                .setContentText((lan ? "LAN" : "Local only") + " - port " + port)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .build();
    }
}
