package pro.sketchware.mcp;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import androidx.core.app.NotificationCompat;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.util.Locale;

/**
 * Remembers what the AI is working on right now, so the person holding the phone can be taken straight to it:
 * the code file being edited, the block editor, the permission screen, the build screen and so on.
 */
final class McpFocus {
    static final class Target {
        final String kind;
        final String projectId;
        final String path;
        final String label;
        final long at;
        volatile boolean followed;

        Target(String kind, String projectId, String path, String label) {
            this.kind = kind;
            this.projectId = projectId;
            this.path = path == null ? "" : path;
            this.label = label;
            this.at = System.currentTimeMillis();
        }
    }

    private static final int NOTIFY_ID = 7331;
    private static final long FOLLOW_WINDOW_MS = 10 * 60 * 1000L;
    private static volatile Target current;

    private McpFocus() {}

    static Target current() { return current; }

    static String text(JsonObject args, String key) {
        JsonElement e = args.get(key);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? "" : e.getAsString().trim();
    }

    /** Records the focus and posts a tappable notification ("AI is working on ..."). */
    static void set(Context context, String kind, String projectId, String path, String label) {
        Context app = context.getApplicationContext();
        Target t = new Target(kind, projectId, path, label);
        current = t;
        McpRelayState.log("AI > " + label);
        notifyFocus(app, t);
    }

    /** Chooses a focus for a tool call. Tools that only list things do not move the focus. */
    static void forTool(Context context, String tool, JsonObject args) {
        String id = text(args, "project_id");
        if (id.isEmpty()) return;
        String path = text(args, "path");
        String section = text(args, "section");
        switch (tool) {
            case "read_file": case "write_file": case "delete_file": case "write_binary_file":
                set(context, "code", id, path, ("read_file".equals(tool) ? "Reading " : "Editing ") + path);
                break;
            case "read_project_data": case "write_project_data": case "restore_project_data": {
                String verb = "read_project_data".equals(tool) ? "Reading " : "Editing ";
                set(context, kindForSection(section), id, "", verb + section);
                break;
            }
            case "get_permissions": case "set_permissions":
                set(context, "permission", id, "", "Permissions");
                break;
            case "get_libraries": case "set_library":
                set(context, "library", id, "", "Libraries");
                break;
            case "list_resources": case "add_resource": case "delete_resource":
                set(context, "sound".equals(text(args, "kind")) ? "sound" : "image", id, "", "Images and sounds");
                break;
            case "set_app_icon": case "update_project_info": case "set_project_setting": case "get_project_settings":
                set(context, "view", id, "", "Project settings");
                break;
            case "get_security_config": case "set_security_config":
                set(context, "build", id, "", "Code shrinking and obfuscation");
                break;
            case "build_project": case "get_build_status": case "cancel_build":
                set(context, "build", id, "", "Build and run");
                break;
            case "get_compile_log":
                set(context, "compile_log", id, "", "Compile log");
                break;
            case "get_logcat":
                set(context, "logcat", id, "", "Logcat");
                break;
            default:
                break;
        }
    }

    static String kindForSection(String section) {
        switch (section) {
            case "logic": return "events";
            case "view": case "file": return "view";
            case "library": case "local_library": return "library";
            case "permission": return "permission";
            case "resource": return "resource";
            case "java": case "broadcast": case "service": case "import": return "java";
            default: return "build";
        }
    }

    private static Intent component(Context c, String className) {
        return new Intent().setClassName(c.getPackageName(), className);
    }

    /** Intent that opens the project editor (tab 0 = view, 1 = events and blocks, 2 = components). */
    static Intent designIntent(Context c, String projectId, int tab) {
        Intent i = component(c, "com.besome.sketch.design.DesignActivity");
        i.putExtra("sc_id", projectId);
        if (tab >= 0) i.putExtra("mcp_tab", tab);
        return i;
    }

    /** Builds the intent that shows what the AI is doing, or null when nothing can be shown. */
    static Intent intentFor(Context c, Target t) {
        if (t == null || t.projectId.isEmpty()) return null;
        Intent i;
        switch (t.kind) {
            case "view": i = designIntent(c, t.projectId, 0); break;
            case "events": i = designIntent(c, t.projectId, 1); break;
            case "components": i = designIntent(c, t.projectId, 2); break;
            case "build": i = designIntent(c, t.projectId, -1); break;
            case "code": {
                File f = new File(a.a.a.wq.b(t.projectId), t.path);
                if (!f.isFile()) { i = designIntent(c, t.projectId, -1); break; }
                i = component(c, "mod.hey.studios.code.SrcCodeEditor");
                i.putExtra("title", f.getName());
                i.putExtra("content", f.getAbsolutePath());
                i.putExtra("sc_id", t.projectId);
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith(".java")) i.putExtra("java", "");
                else if (n.endsWith(".xml")) i.putExtra("xml", "");
                break;
            }
            case "permission": i = component(c, "mod.agus.jcoderz.editor.manage.permission.ManagePermissionActivity"); break;
            case "library": i = component(c, "com.besome.sketch.editor.manage.library.ManageLibraryActivity"); break;
            case "image": i = component(c, "com.besome.sketch.editor.manage.image.ManageImageActivity"); break;
            case "sound": i = component(c, "com.besome.sketch.editor.manage.sound.ManageSoundActivity"); break;
            case "font": i = component(c, "com.besome.sketch.editor.manage.font.ManageFontActivity"); break;
            case "assets": i = component(c, "mod.hey.studios.activity.managers.assets.ManageAssetsActivity"); break;
            case "java": i = component(c, "mod.hey.studios.activity.managers.java.ManageJavaActivity"); break;
            case "resource": i = component(c, "mod.agus.jcoderz.editor.manage.resource.ManageResourceActivity"); break;
            case "compile_log": i = component(c, "com.besome.sketch.tools.CompileLogActivity"); break;
            case "logcat": i = component(c, "mod.khaled.logcat.LogReaderActivity"); break;
            default: return null;
        }
        if (!i.hasExtra("sc_id")) i.putExtra("sc_id", t.projectId);
        return i;
    }

    /** Opens the screen for the target. Returns false when Android blocks it or nothing can be shown. */
    static boolean open(Context context, Target t) {
        Context app = context.getApplicationContext();
        Intent i = intentFor(app, t);
        if (i == null) return false;
        if ("view".equals(t.kind) || "events".equals(t.kind) || "components".equals(t.kind)) {
            int tab = "view".equals(t.kind) ? 0 : "events".equals(t.kind) ? 1 : 2;
            McpBuildBridge.selectTab(t.projectId, tab);
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            app.startActivity(i);
            return true;
        } catch (Exception e) {
            McpRelayState.log("Could not open the screen: " + e.getMessage());
            return false;
        }
    }

    /** Called when the person opens the MCP screen: jumps to whatever the AI touched last (once). */
    static void followIfRecent(Context context) {
        Target t = current;
        if (t == null || t.followed) return;
        if (!McpRelayPrefs.followAi(context)) return;
        if (System.currentTimeMillis() - t.at > FOLLOW_WINDOW_MS) return;
        t.followed = true;
        open(context, t);
    }

    /** Opens the target straight away when the app may start activities from the background. */
    static void openIfAllowed(Context context, Target t) {
        if (!McpRelayPrefs.autoOpen(context)) return;
        if (!Settings.canDrawOverlays(context)) return;
        t.followed = true;
        open(context, t);
    }

    private static void notifyFocus(Context app, Target t) {
        try {
            Intent i = intentFor(app, t);
            if (i == null) return;
            McpNotifier.ensureChannels(app);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(app, NOTIFY_ID, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            NotificationCompat.Builder b = new NotificationCompat.Builder(app, McpNotifier.CHANNEL_RELAY)
                    .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                    .setContentTitle("AI is working: " + t.label)
                    .setContentText("Tap to watch it live in Sketchware")
                    .setContentIntent(pi)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW);
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID, b.build());
        } catch (Exception ignored) {
            // The notification is a convenience; the tool call must never fail because of it.
        }
        openIfAllowed(app, t);
    }
}
