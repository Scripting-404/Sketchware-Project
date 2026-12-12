package pro.sketchware.ux;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** The person's profile, kept on this device only. The username can be changed a limited number of times. */
public final class ProfileStore {
    public static final int MAX_CHANGES = 2;
    public static final int WINDOW_DAYS = 30;
    private static final long WINDOW_MS = WINDOW_DAYS * 24L * 60 * 60 * 1000;
    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9_]{3,20}$");
    private static final String PREFS = "ux_profile";

    private ProfileStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String name(Context c) { return prefs(c).getString("name", ""); }

    public static String username(Context c) { return prefs(c).getString("username", ""); }

    public static void setName(Context c, String name) { prefs(c).edit().putString("name", name.trim()).apply(); }

    public static File photoFile(Context c) { return new File(c.getFilesDir(), "profile_photo.png"); }

    private static List<Long> recentChanges(Context c) {
        List<Long> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (String s : prefs(c).getString("changes", "").split(",")) {
            if (s.isEmpty()) continue;
            try {
                long t = Long.parseLong(s);
                if (now - t < WINDOW_MS) out.add(t);
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /** How many username changes are left in the current window. The first username is free. */
    public static int changesLeft(Context c) { return Math.max(0, MAX_CHANGES - recentChanges(c).size()); }

    public static long nextChangeAt(Context c) {
        List<Long> r = recentChanges(c);
        if (r.size() < MAX_CHANGES) return 0L;
        long oldest = Long.MAX_VALUE;
        for (long t : r) oldest = Math.min(oldest, t);
        return oldest + WINDOW_MS;
    }

    /** Returns null on success, otherwise a message for the person. */
    public static String setUsername(Context c, String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
        String current = username(c);
        if (value.equals(current)) return null;
        if (!USERNAME.matcher(value).matches()) return "Username: 3-20 characters, a-z, 0-9 and underscore only.";
        if (!current.isEmpty()) {
            List<Long> r = recentChanges(c);
            if (r.size() >= MAX_CHANGES) {
                long days = Math.max(1, (nextChangeAt(c) - System.currentTimeMillis()) / (24L * 60 * 60 * 1000) + 1);
                return "You can change the username " + MAX_CHANGES + " times every " + WINDOW_DAYS + " days. Try again in about " + days + " day(s).";
            }
            r.add(System.currentTimeMillis());
            StringBuilder sb = new StringBuilder();
            for (long t : r) sb.append(sb.length() == 0 ? "" : ",").append(t);
            prefs(c).edit().putString("changes", sb.toString()).apply();
        }
        prefs(c).edit().putString("username", value).apply();
        return null;
    }
}
