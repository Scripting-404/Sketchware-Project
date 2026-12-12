package pro.sketchware.ux;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import mod.hilal.saif.activities.tools.ConfigActivity;
import rikka.shizuku.Shizuku;

/** How a freshly built APK is installed: the system installer, Shizuku, or root. */
public final class InstallMode {
    public static final String SYSTEM = "system";
    public static final String SHIZUKU = "shizuku";
    public static final String ROOT = "root";
    public static final int SHIZUKU_REQUEST = 4711;

    public interface Callback { void done(boolean ok, String message); }

    private InstallMode() {}

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences("ux_install", Context.MODE_PRIVATE); }

    /** The chosen mode. Until one is chosen, the old "install with root" setting keeps its meaning. */
    public static String get(Context c) {
        String saved = prefs(c).getString("mode", "");
        if (!saved.isEmpty()) return saved;
        return ConfigActivity.isSettingEnabled(ConfigActivity.SETTING_ROOT_AUTO_INSTALL_PROJECTS) ? ROOT : SYSTEM;
    }

    public static void set(Context c, String mode) { prefs(c).edit().putString("mode", mode).apply(); }

    public static boolean useRoot(Context c) { return ROOT.equals(get(c)); }

    public static boolean useShizuku(Context c) { return SHIZUKU.equals(get(c)); }

    public static boolean shizukuRunning() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    public static boolean shizukuGranted() {
        try { return shizukuRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; } catch (Throwable t) { return false; }
    }

    public static void requestShizuku() {
        try { Shizuku.requestPermission(SHIZUKU_REQUEST); } catch (Throwable ignored) { }
    }

    /** Streams the APK into "pm install" running with Shizuku's privileges. */
    public static void installWithShizuku(Context context, File apk, Callback callback) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean ok = false;
            String message;
            try {
                Method newProcess = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
                newProcess.setAccessible(true);
                Process p = (Process) newProcess.invoke(null, new String[]{"sh", "-c", "pm install -r -d -S " + apk.length()}, null, null);
                try (InputStream in = new FileInputStream(apk); OutputStream out = p.getOutputStream()) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                String stdout = read(p.getInputStream());
                String stderr = read(p.getErrorStream());
                int code = p.waitFor();
                ok = code == 0 && stdout.contains("Success");
                message = ok ? "Installed with Shizuku." : "Shizuku install failed (" + code + "): " + (stderr.isEmpty() ? stdout : stderr).trim();
            } catch (Throwable t) {
                message = "Shizuku install failed: " + t.getMessage();
            }
            boolean result = ok;
            String text = message;
            main.post(() -> callback.done(result, text));
        }, "shizuku-install").start();
    }

    private static String read(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
