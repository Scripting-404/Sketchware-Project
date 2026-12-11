package pro.sketchware.mcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.SecureRandom;
import java.util.UUID;

/** Stable per-install identity. It deliberately avoids hardware serials/IMEI/Android ID. */
public final class McpDeviceIdentity {
    private static final String PREFS = "mcp_device_identity";
    private static final String INSTALL_ID = "install_id";
    private static final String CLIENT_ID = "oauth_public_client_id";
    private McpDeviceIdentity() {}

    private static synchronized String getOrCreate(Context context, String key) {
        SharedPreferences p = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = p.getString(key, null);
        if (value == null || value.isEmpty()) {
            value = UUID.randomUUID().toString();
            p.edit().putString(key, value).commit();
        }
        return value;
    }

    public static String installationId(Context context) { return getOrCreate(context, INSTALL_ID); }
    /** Public OAuth client identifier; it is not a client secret. */
    public static String clientId(Context context) { return getOrCreate(context, CLIENT_ID); }

    public static String newBearerToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
        return out.toString();
    }
}
