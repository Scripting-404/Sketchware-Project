package pro.sketchware.mcp;

import android.os.Handler;
import android.os.Looper;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Observable, process-wide state of the relay connection (shown in the relay screen). */
final class McpRelayState {
    private static final int MAX_LINES = 120;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final ArrayList<String> LINES = new ArrayList<>();

    static volatile String status = "Disconnected";
    static volatile boolean connected = false;
    static volatile String pairingCode = "";
    static volatile long pairingExpiresAt = 0L;
    private McpRelayState() {}

    static void addListener(Runnable r) { LISTENERS.addIfAbsent(r); }
    static void removeListener(Runnable r) { LISTENERS.remove(r); }

    private static void changed() {
        for (Runnable r : LISTENERS) MAIN.post(r);
    }

    static void setStatus(String text, boolean isConnected) {
        status = text;
        connected = isConnected;
        if (!isConnected) { pairingCode = ""; pairingExpiresAt = 0L; }
        changed();
    }

    static void setPairingCode(String code, long expiresAtMillis) {
        pairingCode = code;
        pairingExpiresAt = expiresAtMillis;
        changed();
    }

    static synchronized void log(String line) {
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        LINES.add(0, stamp + "  " + line);
        while (LINES.size() > MAX_LINES) LINES.remove(LINES.size() - 1);
        changed();
    }

    static synchronized String logText() {
        if (LINES.isEmpty()) return "No activity yet.";
        StringBuilder sb = new StringBuilder();
        for (String l : LINES) sb.append(l).append('\n');
        return sb.toString().trim();
    }
}
