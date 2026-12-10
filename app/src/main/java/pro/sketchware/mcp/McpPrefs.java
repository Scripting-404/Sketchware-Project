package pro.sketchware.mcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class McpPrefs {
    public static final int DEFAULT_PORT = 8765;
    private static final String FILE = "mcp_server";
    private static final String KEY_PORT = "port";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_LAN = "lan";
    private static final String KEY_WRITE = "allow_write";
    private static final String KEY_PERMANENT = "permanent_token";
    private static final String KEY_DEVICE_SEED = "device_seed";

    private McpPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static int getPort(Context context) {
        return prefs(context).getInt(KEY_PORT, DEFAULT_PORT);
    }

    public static void setPort(Context context, int port) {
        prefs(context).edit().putInt(KEY_PORT, port).apply();
    }

    public static boolean isLanEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LAN, false);
    }

    public static void setLanEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LAN, enabled).apply();
    }

    public static boolean isWriteAllowed(Context context) {
        return prefs(context).getBoolean(KEY_WRITE, false);
    }

    public static void setWriteAllowed(Context context, boolean allowed) {
        prefs(context).edit().putBoolean(KEY_WRITE, allowed).apply();
    }

    /** Permanent mode (default): token, client id and client secret are derived from the device ID and never change. */
    public static boolean isPermanentToken(Context context) {
        return prefs(context).getBoolean(KEY_PERMANENT, true);
    }

    public static void setPermanentToken(Context context, boolean permanent) {
        prefs(context).edit().putBoolean(KEY_PERMANENT, permanent).apply();
    }

    public static synchronized String getToken(Context context) {
        if (isPermanentToken(context)) {
            return "sw_" + derive(context, "token", 32);
        }
        SharedPreferences p = prefs(context);
        String token = p.getString(KEY_TOKEN, null);
        if (token == null || token.isEmpty()) {
            token = randomToken(24);
            p.edit().putString(KEY_TOKEN, token).apply();
        }
        return token;
    }

    /** Only meaningful in random mode; in permanent mode the token is fixed. */
    public static synchronized String regenerateToken(Context context) {
        String token = randomToken(24);
        prefs(context).edit().putString(KEY_TOKEN, token).apply();
        return token;
    }

    public static String getClientId(Context context) {
        return "swp_" + derive(context, "client-id", 16);
    }

    public static String getClientSecret(Context context) {
        return "sws_" + derive(context, "client-secret", 43);
    }

    public static McpOAuth.KeyValueStore store(Context context) {
        SharedPreferences p = prefs(context);
        return new McpOAuth.KeyValueStore() {
            @Override
            public String get(String key) {
                return p.getString("kv_" + key, null);
            }

            @Override
            public void put(String key, String value) {
                p.edit().putString("kv_" + key, value).apply();
            }
        };
    }

    /**
     * HMAC-SHA256 keyed with the device's ANDROID_ID (stable across reinstalls with the same signing key,
     * reset by a factory reset). Falls back to a persisted random seed if the ID is unavailable.
     */
    private static String derive(Context context, String label, int length) {
        try {
            String id = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (id == null || id.isEmpty() || id.equals("9774d56d682e549c")) {
                SharedPreferences p = prefs(context);
                id = p.getString(KEY_DEVICE_SEED, null);
                if (id == null) {
                    id = randomToken(24);
                    p.edit().putString(KEY_DEVICE_SEED, id).apply();
                }
            }
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(id.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal(("sketchware-pro-mcp|" + label + "|" + context.getPackageName())
                    .getBytes(StandardCharsets.UTF_8));
            String encoded = Base64.encodeToString(out, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            return encoded.substring(0, Math.min(length, encoded.length()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }
}
