package pro.sketchware.mcp;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import androidx.core.app.NotificationCompat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Asks the person holding the phone to allow or deny a state-changing MCP action. */
final class McpApproval {
    static final String ACTION_ALLOW = "pro.sketchware.mcp.approval.ALLOW";
    static final String ACTION_DENY = "pro.sketchware.mcp.approval.DENY";
    static final String EXTRA_ID = "approval_id";
    private static final long TIMEOUT_SECONDS = 60;

    static final class Request {
        final int id;
        final String title;
        final String detail;
        final CountDownLatch latch = new CountDownLatch(1);
        volatile boolean allowed;
        volatile boolean done;
        Request(int id, String title, String detail) { this.id = id; this.title = title; this.detail = detail; }
    }

    interface Listener {
        void onRequest(Request request);
        void onResolved(int id);
    }

    private static final Map<Integer, Request> PENDING = new ConcurrentHashMap<>();
    private static final AtomicInteger SEQ = new AtomicInteger(8000);
    private static volatile Listener listener;
    private McpApproval() {}

    static void setListener(Listener l) { listener = l; }

    static List<Request> snapshot() { return new ArrayList<>(PENDING.values()); }

    /** Blocks the calling (background) thread until the user answers or the request times out. */
    static boolean request(Context context, String title, String detail) {
        Context app = context.getApplicationContext();
        if (McpRelayPrefs.fullControl(app)) {
            McpRelayState.log("Full Control: auto-approved - " + title);
            return true;
        }
        Request r = new Request(SEQ.incrementAndGet(), title, detail);
        PENDING.put(r.id, r);
        postNotification(app, r);
        Listener l = listener;
        if (l != null) l.onRequest(r);
        try {
            r.latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean allowed = r.done && r.allowed;
        resolve(app, r.id, false);
        return allowed;
    }

    /** Resolves a pending request. Safe to call more than once. */
    static void resolve(Context context, int id, boolean allow) {
        Request r = PENDING.get(id);
        if (r != null && !r.done) {
            r.allowed = allow;
            r.done = true;
            r.latch.countDown();
        }
        if (r != null && r.done) PENDING.remove(id);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id);
        Listener l = listener;
        if (l != null) l.onResolved(id);
    }

    private static void postNotification(Context app, Request r) {
        McpNotifier.ensureChannels(app);
        PendingIntent open = PendingIntent.getActivity(app, r.id, new Intent(app, McpRelayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        NotificationCompat.Builder b = new NotificationCompat.Builder(app, McpNotifier.CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("AI connector request: " + r.title)
                .setContentText(r.detail)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(r.detail))
                .setContentIntent(open)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setTimeoutAfter(TIMEOUT_SECONDS * 1000L)
                .addAction(0, "Allow", action(app, r.id, ACTION_ALLOW))
                .addAction(0, "Deny", action(app, r.id, ACTION_DENY));
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(r.id, b.build());
    }

    private static PendingIntent action(Context app, int id, String action) {
        Intent i = new Intent(app, McpApprovalReceiver.class).setAction(action).putExtra(EXTRA_ID, id);
        return PendingIntent.getBroadcast(app, id * 2 + (ACTION_ALLOW.equals(action) ? 0 : 1), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
