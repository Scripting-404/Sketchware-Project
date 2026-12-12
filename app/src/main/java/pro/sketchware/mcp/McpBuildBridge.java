package pro.sketchware.mcp;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import com.besome.sketch.design.DesignActivity;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import pro.sketchware.utility.FilePathUtil;

/**
 * Lets the MCP tools drive the real Sketchware editor: open a project, switch tabs, press Run, read the build
 * progress and close the editor. The build itself is the app's own pipeline (including StringFog and R8/ProGuard),
 * so the person watching the phone sees exactly what the AI triggered.
 */
public final class McpBuildBridge {
    private static final int TOTAL_STEPS = 20;
    private static final long STARTING_TIMEOUT_MS = 120000L;

    private static volatile WeakReference<DesignActivity> design = new WeakReference<>(null);
    private static volatile String designProject = "";

    private static volatile String state = "idle";
    private static volatile String buildProject = "";
    private static volatile String step = "";
    private static volatile int stepNumber = 0;
    private static volatile long startedAt = 0L;
    private static volatile long finishedAt = 0L;
    private static volatile String error = "";
    private static volatile String apkPath = "";
    private static volatile String pendingBuildFor = "";

    private McpBuildBridge() {}

    // ------------------------------------------------------------ hooks called by DesignActivity

    /** Called once the editor finished loading a project. Applies a requested tab or build. */
    public static void onDesignReady(DesignActivity activity, String scId) {
        design = new WeakReference<>(activity);
        designProject = scId == null ? "" : scId;
        Intent intent = activity.getIntent();
        int tab = intent == null ? -1 : intent.getIntExtra("mcp_tab", -1);
        String action = intent == null ? null : intent.getStringExtra("mcp_action");
        if (intent != null) {
            intent.removeExtra("mcp_tab");
            intent.removeExtra("mcp_action");
        }
        if (tab >= 0) activity.mcpSelectTab(tab);
        boolean wanted = "build".equals(action) || (pendingBuildFor.equals(designProject) && "starting".equals(state));
        if (wanted) {
            pendingBuildFor = "";
            if (!activity.mcpStartBuild()) failStart("The editor is busy or the project is still loading. Try build_project again.");
        }
    }

    public static void onProgress(String text, int stepNo) {
        String previous = state;
        if ("canceled".equals(previous) && System.currentTimeMillis() - finishedAt < 3000L) return;
        if (!"running".equals(previous)) {
            state = "running";
            if (!"starting".equals(previous)) {
                startedAt = System.currentTimeMillis();
                buildProject = designProject;
            }
            finishedAt = 0L;
            error = "";
            apkPath = "";
        }
        step = text == null ? "" : text;
        stepNumber = stepNo;
        McpRelayState.log("Build " + Math.max(stepNo, 0) + "/" + TOTAL_STEPS + ": " + step);
    }

    public static void onSuccess(String apk) {
        state = "success";
        finishedAt = System.currentTimeMillis();
        apkPath = apk == null ? "" : apk;
        McpRelayState.log("Build finished");
    }

    public static void onFailure(String message) {
        state = "failed";
        finishedAt = System.currentTimeMillis();
        String text = message == null ? "Build failed" : message;
        error = text.length() > 4000 ? text.substring(0, 4000) : text;
        McpRelayState.log("Build failed");
    }

    public static void onCanceled() {
        state = "canceled";
        finishedAt = System.currentTimeMillis();
        McpRelayState.log("Build canceled");
    }

    private static void failStart(String message) {
        state = "failed";
        finishedAt = System.currentTimeMillis();
        error = message;
    }

    // ------------------------------------------------------------ editor access

    static DesignActivity design(String projectId) {
        DesignActivity d = design.get();
        if (d == null || d.isFinishing() || d.isDestroyed()) return null;
        return projectId.equals(designProject) ? d : null;
    }

    static boolean isDesignOpen(String projectId) { return design(projectId) != null; }

    static boolean anyDesignOpen() {
        DesignActivity d = design.get();
        return d != null && !d.isFinishing() && !d.isDestroyed();
    }

    static boolean selectTab(String projectId, int tab) {
        DesignActivity d = design(projectId);
        if (d == null) return false;
        d.runOnUiThread(() -> d.mcpSelectTab(tab));
        return true;
    }

    /** Saves (or discards) and closes the editor, waiting briefly until it is gone. */
    static boolean closeDesign(String projectId, boolean save) {
        DesignActivity d = design(projectId);
        if (d == null) return true;
        d.runOnUiThread(() -> d.mcpClose(save));
        for (int i = 0; i < 40; i++) {
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            if (!isDesignOpen(projectId)) return true;
        }
        return !isDesignOpen(projectId);
    }

    // ------------------------------------------------------------ build control

    static JsonObject startBuild(Context context, String projectId) throws McpToolRunner.ToolError {
        if ("running".equals(state)) throw new McpToolRunner.ToolError("A build is already running (" + step + "). Use get_build_status or cancel_build.");
        state = "starting";
        buildProject = projectId;
        error = "";
        apkPath = "";
        step = "Waiting for the editor";
        stepNumber = 0;
        startedAt = System.currentTimeMillis();
        finishedAt = 0L;
        pendingBuildFor = projectId;
        String how;
        DesignActivity d = design(projectId);
        if (d != null) {
            pendingBuildFor = "";
            d.runOnUiThread(() -> {
                if (!d.mcpStartBuild()) failStart("The editor is busy or the project is still loading.");
            });
            how = "Pressed Run in the open editor.";
        } else {
            Intent i = McpFocus.designIntent(context, projectId, -1).putExtra("mcp_action", "build").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.getApplicationContext().startActivity(i);
            } catch (Exception e) {
                McpRelayState.log("Could not open the editor: " + e.getMessage());
            }
            how = Settings.canDrawOverlays(context)
                    ? "Opening the editor; the build starts when the project has loaded."
                    : "Opening the editor. If Android blocks this from the background, open Sketchware once or grant 'Display over other apps'; the build then starts by itself.";
        }
        JsonObject out = status();
        out.addProperty("note", how);
        return out;
    }

    static JsonObject cancelBuild() throws McpToolRunner.ToolError {
        DesignActivity d = design.get();
        if (d == null || d.isFinishing() || d.isDestroyed()) throw new McpToolRunner.ToolError("The editor is not open, so there is nothing to cancel.");
        d.runOnUiThread(d::mcpCancelBuild);
        JsonObject out = new JsonObject();
        out.addProperty("requested", true);
        return out;
    }

    static JsonObject status() {
        if ("starting".equals(state) && System.currentTimeMillis() - startedAt > STARTING_TIMEOUT_MS) {
            failStart("The editor did not open in time. Open Sketchware on the phone and call build_project again.");
        }
        JsonObject o = new JsonObject();
        o.addProperty("state", state);
        o.addProperty("project_id", buildProject);
        o.addProperty("step", step);
        o.addProperty("step_number", stepNumber);
        o.addProperty("total_steps", TOTAL_STEPS);
        long end = finishedAt != 0L ? finishedAt : System.currentTimeMillis();
        o.addProperty("elapsed_seconds", startedAt == 0L ? 0 : (end - startedAt) / 1000);
        if (!error.isEmpty()) o.addProperty("error", error);
        if (!apkPath.isEmpty()) {
            File apk = new File(apkPath);
            o.addProperty("apk_path", apkPath);
            o.addProperty("apk_exists", apk.isFile());
            if (apk.isFile()) o.addProperty("apk_size", apk.length());
        }
        if ("failed".equals(state) && !buildProject.isEmpty()) {
            String log = compileLog(buildProject, 12000);
            if (!log.isEmpty()) o.addProperty("compile_log_tail", log);
        }
        return o;
    }

    /** The tail of the last compile log written by the app for this project. */
    static String compileLog(String projectId, int maxChars) {
        File f = new File(FilePathUtil.getLastCompileLogPath(projectId));
        if (!f.isFile()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] all = new byte[(int) Math.min(f.length(), 2L * 1024 * 1024)];
            int n = 0;
            int r;
            while (n < all.length && (r = in.read(all, n, all.length - n)) > 0) n += r;
            String s = new String(all, 0, n, StandardCharsets.UTF_8);
            return s.length() > maxChars ? s.substring(s.length() - maxChars) : s;
        } catch (IOException e) {
            return "";
        }
    }
}
