package pro.sketchware.mcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.Locale;

/** Keeps the latest debug log lines that apps built by Sketchware broadcast, so the AI can read them. */
final class McpLogBuffer {
    private static final String ACTION = "pro.sketchware.ACTION_NEW_DEBUG_LOG";
    private static final int MAX = 1500;

    private static final class Entry {
        final long seq;
        final long time;
        final String pkg;
        final String line;
        Entry(long seq, String pkg, String line) {
            this.seq = seq;
            this.time = System.currentTimeMillis();
            this.pkg = pkg == null ? "" : pkg;
            this.line = line == null ? "" : (line.length() > 2000 ? line.substring(0, 2000) : line);
        }
    }

    private static final ArrayDeque<Entry> BUFFER = new ArrayDeque<>();
    private static long sequence;
    private static BroadcastReceiver receiver;

    private McpLogBuffer() {}

    static synchronized void register(Context context) {
        if (receiver != null) return;
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                append(intent.getStringExtra("packageName"), intent.getStringExtra("log"));
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        else context.registerReceiver(receiver, filter);
    }

    static synchronized void unregister(Context context) {
        if (receiver == null) return;
        try { context.unregisterReceiver(receiver); } catch (Exception ignored) { }
        receiver = null;
    }

    private static synchronized void append(String pkg, String line) {
        BUFFER.addLast(new Entry(++sequence, pkg, line));
        while (BUFFER.size() > MAX) BUFFER.removeFirst();
    }

    static synchronized void clear() { BUFFER.clear(); }

    static synchronized JsonObject read(long afterSeq, int limit, String pkg, String contains, boolean registered) {
        String needle = contains == null ? "" : contains.toLowerCase(Locale.ROOT);
        JsonArray lines = new JsonArray();
        long last = afterSeq;
        for (Entry e : BUFFER) {
            if (e.seq <= afterSeq) continue;
            if (!pkg.isEmpty() && !e.pkg.equals(pkg)) continue;
            if (!needle.isEmpty() && !e.line.toLowerCase(Locale.ROOT).contains(needle)) continue;
            JsonObject o = new JsonObject();
            o.addProperty("seq", e.seq);
            o.addProperty("package", e.pkg);
            o.addProperty("line", e.line);
            lines.add(o);
            last = e.seq;
            if (lines.size() >= limit) break;
        }
        JsonObject out = new JsonObject();
        out.addProperty("count", lines.size());
        out.addProperty("last_seq", last);
        out.addProperty("listening", registered);
        out.add("lines", lines);
        if (lines.size() == 0) {
            out.addProperty("note", "No log lines yet. The app must be running, built from a project with Logcat Reader enabled, and the relay must be connected.");
        }
        return out;
    }
}
