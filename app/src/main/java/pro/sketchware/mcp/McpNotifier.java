package pro.sketchware.mcp;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import androidx.core.app.NotificationCompat;
import androidx.core.content.FileProvider;
import java.io.File;

/** Notification channels and notifications used by the relay. */
final class McpNotifier {
    static final String CHANNEL_RELAY = "mcp_relay";
    static final String CHANNEL_ALERT = "mcp_alert";
    private static final int INSTALL_ID = 7390;
    private McpNotifier() {}

    static void ensureChannels(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel relay = new NotificationChannel(CHANNEL_RELAY, "MCP cloud relay", NotificationManager.IMPORTANCE_LOW);
        relay.setDescription("Shown while Sketchware is connected to your relay Worker.");
        nm.createNotificationChannel(relay);
        NotificationChannel alert = new NotificationChannel(CHANNEL_ALERT, "MCP approvals and installs", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("Approval requests from AI connectors and APK install prompts.");
        nm.createNotificationChannel(alert);
    }

    /** Posts a notification; tapping it opens the Android package installer for the given APK. */
    static void postInstall(Context context, File apk, String label) {
        ensureChannels(context);
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(context, INSTALL_ID, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        NotificationCompat.Builder b = new NotificationCompat.Builder(context, CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Tap to install " + label)
                .setContentText(apk.getName())
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(INSTALL_ID, b.build());
    }
}
