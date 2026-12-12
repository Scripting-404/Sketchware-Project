package pro.sketchware.mcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.util.Locale;

/** Settings for the cloud relay (Cloudflare Worker). The device key lives in the encrypted token vault. */
final class McpRelayPrefs {
    private static final String PREFS = "mcp_relay";
    private static final String KEY_URL = "worker_url";
    private static final String KEY_FULL = "full_control";
    private static final String KEY_AUTO = "auto_connect";
    private static final String VAULT_KEY = "relay_device_key";
    private McpRelayPrefs() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String workerUrl(Context c) { return prefs(c).getString(KEY_URL, ""); }
    static void setWorkerUrl(Context c, String value) { prefs(c).edit().putString(KEY_URL, value == null ? "" : value.trim()).apply(); }
    static boolean fullControl(Context c) { return prefs(c).getBoolean(KEY_FULL, false); }
    static void setFullControl(Context c, boolean value) { prefs(c).edit().putBoolean(KEY_FULL, value).apply(); }
    static boolean followAi(Context c) { return prefs(c).getBoolean("follow_ai", true); }
    static void setFollowAi(Context c, boolean value) { prefs(c).edit().putBoolean("follow_ai", value).apply(); }
    static boolean autoOpen(Context c) { return prefs(c).getBoolean("auto_open", false); }
    static void setAutoOpen(Context c, boolean value) { prefs(c).edit().putBoolean("auto_open", value).apply(); }
    static boolean autoConnect(Context c) { return prefs(c).getBoolean(KEY_AUTO, false); }
    static void setAutoConnect(Context c, boolean value) { prefs(c).edit().putBoolean(KEY_AUTO, value).apply(); }

    static String customText(Context c, String name) { return prefs(c).getString("custom_" + name, null); }
    static void setCustomText(Context c, String name, String value) {
        SharedPreferences.Editor e = prefs(c).edit();
        if (value == null) e.remove("custom_" + name); else e.putString("custom_" + name, value);
        e.apply();
    }

    /**
     * Permanent device identity. It comes from the phone (Settings.Secure.ANDROID_ID, which survives uninstall and
     * reinstall of the app and only changes on a factory reset or when the app is signed with a different key) and
     * is never sent as-is: the Worker receives an HMAC-SHA256 of it. Returns null when the phone gives no usable id.
     */
    static String stableKey(Context c) {
        try {
            String id = Settings.Secure.getString(c.getApplicationContext().getContentResolver(), Settings.Secure.ANDROID_ID);
            if (id == null || id.length() < 8 || "9774d56d682e549c".equals(id)) return null;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(("sketchware-mcp-relay/v1/" + id).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal("device-key".getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("skdev_");
            for (byte b : out) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** The old random key from before the permanent identity existed, sent once so the Worker can migrate. */
    static String legacyKey(Context c) {
        if (stableKey(c) == null) return "";
        try { return new McpTokenVault(c.getApplicationContext()).get(VAULT_KEY); } catch (Exception e) { return ""; }
    }

    static void dropLegacyKey(Context c) {
        if (stableKey(c) != null) forgetDeviceKey(c);
    }

    /** Secret that identifies this phone to the Worker (first connection claims the relay). */
    static synchronized String deviceKey(Context c) throws Exception {
        String stable = stableKey(c);
        if (stable != null) return stable;
        McpTokenVault vault = new McpTokenVault(c.getApplicationContext());
        String key = vault.get(VAULT_KEY);
        if (key.isEmpty()) {
            key = McpDeviceIdentity.newBearerToken() + McpDeviceIdentity.newBearerToken();
            vault.put(VAULT_KEY, key);
        }
        return key;
    }

    static void forgetDeviceKey(Context c) {
        try { new McpTokenVault(c.getApplicationContext()).put(VAULT_KEY, ""); } catch (Exception ignored) { }
    }

    /** Returns "https://host[:port]" or null when the value is not a usable Worker address. */
    static String normalizeBase(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (!s.contains("://")) s = "https://" + s;
        try {
            URI uri = URI.create(s);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return null;
            boolean loopback = host.equals("localhost") || host.equals("127.0.0.1");
            if (!scheme.equals("https") && !(scheme.equals("http") && loopback)) return null;
            int port = uri.getPort();
            return scheme + "://" + host + (port > 0 ? ":" + port : "");
        } catch (Exception e) {
            return null;
        }
    }

    static String webSocketUrl(String base) {
        return (base.startsWith("https://") ? "wss://" : "ws://") + base.substring(base.indexOf("://") + 3) + "/app/ws";
    }
}
