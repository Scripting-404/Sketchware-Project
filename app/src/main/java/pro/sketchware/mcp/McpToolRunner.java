package pro.sketchware.mcp;

import android.content.Context;
import a.a.a.DeviceUtils;
import a.a.a.MapUtils;
import a.a.a.lC;
import a.a.a.oB;
import a.a.a.wq;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Pattern;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.util.ProjectFile;

/** Executes the MCP tools offered by the relay Worker, using Sketchware's own project APIs. */
final class McpToolRunner {
    private static final Pattern PROJECT_ID = Pattern.compile("^[0-9]{1,9}$");
    private static final Pattern WORKSPACE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Pattern PACKAGE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    private static final int DEFAULT_READ_BYTES = 262144;
    private static final int MAX_READ_BYTES = 1048576;
    private static final int MAX_WRITE_BYTES = 2097152;
    private static final int MAX_LIST_ENTRIES = 500;
    private static final Object PROJECT_LOCK = new Object();

    static final class ToolError extends Exception {
        ToolError(String message) { super(message); }
    }

    static final class Denied extends Exception {
        Denied(String message) { super(message); }
    }

    private McpToolRunner() {}

    /** Returns {ok:true,data:...} or {ok:false,error:...[,denied:true]}. Never throws. */
    static JsonObject run(Context context, String tool, JsonObject args) {
        try {
            try { McpFocus.forTool(context, tool, args); } catch (Throwable ignored) { }
            switch (tool) {
                case "list_projects": return ok(listProjects(args));
                case "get_project": return ok(getProject(args));
                case "create_project": return ok(createProject(context, args));
                case "delete_project": return ok(deleteProject(context, args));
                case "list_files": return ok(listFiles(args));
                case "read_file": return ok(readFile(args));
                case "write_file": return ok(writeFile(context, args));
                case "delete_file": return ok(deleteFile(context, args));
                case "install_apk": return ok(installApk(context, args));
                case "read_project_data": return ok(McpProjectData.readData(args));
                case "write_project_data": return ok(McpProjectData.writeData(context, args));
                case "list_project_backups": return ok(McpProjectData.listBackups(args));
                case "restore_project_data": return ok(McpProjectData.restore(context, args));
                case "close_project_editor": return ok(McpProjectData.closeEditor(args));
                case "open_in_app": return ok(McpProjectData.openInApp(context, args));
                case "get_permissions": return ok(McpProjectData.getPermissions(args));
                case "set_permissions": return ok(McpProjectData.setPermissions(context, args));
                case "get_libraries": return ok(McpProjectData.getLibraries(args));
                case "set_library": return ok(McpProjectData.setLibrary(context, args));
                case "list_local_libraries": return ok(McpProjectData.listLocalLibraries());
                case "list_resources": return ok(McpProjectData.listResources(args));
                case "add_resource": return ok(McpProjectData.addResource(context, args));
                case "set_app_icon": return ok(McpProjectData.setAppIcon(context, args));
                case "update_project_info": return ok(McpProjectData.updateInfo(context, args));
                case "get_project_settings": return ok(McpProjectData.getSettings(args));
                case "set_project_setting": return ok(McpProjectData.setSetting(context, args));
                case "get_security_config": return ok(McpProjectData.getSecurity(args));
                case "set_security_config": return ok(McpProjectData.setSecurity(context, args));
                case "read_system_data": return ok(McpProjectData.readSystem(args));
                case "write_system_data": return ok(McpProjectData.writeSystem(context, args));
                case "write_binary_file": return ok(McpProjectData.writeBinary(context, args));
                case "build_project": return ok(buildProject(context, args));
                case "get_build_status": return ok(McpBuildBridge.status());
                case "cancel_build": return ok(McpBuildBridge.cancelBuild());
                case "get_compile_log": return ok(compileLog(args));
                case "get_logcat": return ok(logcat(args));
                default: return fail("Unknown tool: " + tool, false);
            }
        } catch (ToolError e) {
            return fail(e.getMessage(), false);
        } catch (Denied e) {
            return fail(e.getMessage(), true);
        } catch (Throwable t) {
            return fail(t.getClass().getSimpleName() + ": " + t.getMessage(), false);
        }
    }

    private static JsonObject ok(JsonElement data) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.add("data", data);
        return o;
    }

    private static JsonObject fail(String message, boolean denied) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", message);
        if (denied) o.addProperty("denied", true);
        return o;
    }

    // ---------------------------------------------------------------- arguments

    static String str(JsonObject args, String key, String fallback) {
        JsonElement e = args.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return fallback;
        return e.getAsString();
    }

    static String required(JsonObject args, String key) throws ToolError {
        String v = str(args, key, null);
        if (v == null) throw new ToolError("Missing required argument: " + key);
        return v;
    }

    static int intArg(JsonObject args, String key, int fallback) {
        JsonElement e = args.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return fallback;
        try { return e.getAsInt(); } catch (Exception ex) { return fallback; }
    }

    static String projectId(JsonObject args) throws ToolError {
        String id = required(args, "project_id").trim();
        if (!PROJECT_ID.matcher(id).matches()) throw new ToolError("Invalid project_id: " + id);
        return id;
    }

    static HashMap<String, Object> requireProject(String id) throws ToolError {
        HashMap<String, Object> meta = lC.b(id);
        if (meta == null) throw new ToolError("Project not found: " + id);
        return meta;
    }

    static String describe(HashMap<String, Object> meta) {
        return MapUtils.c(meta, "my_ws_name") + " (" + MapUtils.c(meta, "sc_id") + ")";
    }

    // ---------------------------------------------------------------- projects

    private static JsonObject summary(HashMap<String, Object> m) {
        JsonObject o = new JsonObject();
        o.addProperty("project_id", MapUtils.c(m, "sc_id"));
        o.addProperty("project_name", MapUtils.c(m, "my_ws_name"));
        o.addProperty("app_name", MapUtils.c(m, "my_app_name"));
        o.addProperty("package_name", MapUtils.c(m, "my_sc_pkg_name"));
        o.addProperty("version_name", MapUtils.c(m, "sc_ver_name"));
        o.addProperty("version_code", MapUtils.c(m, "sc_ver_code"));
        o.addProperty("created", MapUtils.c(m, "my_sc_reg_dt"));
        return o;
    }

    private static JsonObject listProjects(JsonObject args) {
        String query = str(args, "query", "").trim().toLowerCase(Locale.ROOT);
        ArrayList<HashMap<String, Object>> all = lC.a();
        Collections.sort(all, (a, b) -> Integer.compare(parseIntSafe(MapUtils.c(b, "sc_id")), parseIntSafe(MapUtils.c(a, "sc_id"))));
        JsonArray list = new JsonArray();
        for (HashMap<String, Object> m : all) {
            if (!query.isEmpty()) {
                String hay = (MapUtils.c(m, "my_ws_name") + " " + MapUtils.c(m, "my_app_name") + " " + MapUtils.c(m, "my_sc_pkg_name")).toLowerCase(Locale.ROOT);
                if (!hay.contains(query)) continue;
            }
            list.add(summary(m));
        }
        JsonObject out = new JsonObject();
        out.addProperty("count", list.size());
        out.add("projects", list);
        return out;
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return 0; }
    }

    private static JsonObject getProject(JsonObject args) throws ToolError {
        String id = projectId(args);
        HashMap<String, Object> meta = requireProject(id);
        JsonObject out = summary(meta);
        File apk = builtApk(id, meta);
        out.addProperty("built_apk_exists", apk.isFile());
        if (apk.isFile()) {
            out.addProperty("built_apk_size", apk.length());
            out.addProperty("built_apk_modified", iso(apk.lastModified()));
        }
        JsonArray top = new JsonArray();
        File[] children = new File(wq.b(id)).listFiles();
        if (children != null) {
            Arrays.sort(children);
            for (File f : children) top.add(f.getName() + (f.isDirectory() ? "/" : ""));
        }
        out.add("data_entries", top);
        out.addProperty("hint", "Use list_files / read_file / write_file with paths relative to the project data folder. Custom Java: files/java, resources: files/resource.");
        return out;
    }

    private static File builtApk(String id, HashMap<String, Object> meta) {
        return new File(wq.d(id) + File.separator + "bin" + File.separator + MapUtils.c(meta, "my_ws_name") + ".apk");
    }

    private static JsonObject createProject(Context context, JsonObject args) throws ToolError, Denied {
        String appName = required(args, "app_name").trim();
        if (appName.isEmpty() || appName.length() > 80) throw new ToolError("app_name must be 1-80 characters.");
        synchronized (PROJECT_LOCK) {
            String workspace = str(args, "project_name", "").trim();
            if (workspace.isEmpty()) workspace = lC.c();
            if (!WORKSPACE_NAME.matcher(workspace).matches()) throw new ToolError("project_name must start with a letter and contain only letters, digits and underscore.");
            String pkg = str(args, "package_name", "").trim();
            if (pkg.isEmpty()) pkg = "com.my." + workspace.toLowerCase(Locale.ROOT);
            if (!PACKAGE_NAME.matcher(pkg).matches()) throw new ToolError("Invalid package_name: " + pkg);
            String versionCode = str(args, "version_code", "1").trim();
            String versionName = str(args, "version_name", "1.0").trim();
            if (parseIntSafe(versionCode) < 1) throw new ToolError("version_code must be a positive integer.");
            if (versionName.isEmpty() || versionName.length() > 40) throw new ToolError("version_name must be 1-40 characters.");
            for (HashMap<String, Object> existing : lC.a()) {
                if (workspace.equals(MapUtils.c(existing, "my_ws_name"))) throw new ToolError("A project named " + workspace + " already exists.");
            }
            if (!McpApproval.request(context, "Create project", "Name: " + workspace + "\nApp: " + appName + "\nPackage: " + pkg)) {
                throw new Denied("The user denied creating the project.");
            }
            String id = lC.b();
            HashMap<String, Object> data = new HashMap<>();
            data.put("sc_id", id);
            data.put("my_sc_pkg_name", pkg);
            data.put("my_ws_name", workspace);
            data.put("my_app_name", appName);
            data.put("my_sc_reg_dt", new SimpleDateFormat("yyyyMMddHHmmss", Locale.ENGLISH).format(new Date()));
            data.put("custom_icon", false);
            data.put("isIconAdaptive", false);
            data.put("sc_ver_code", versionCode);
            data.put("sc_ver_name", versionName);
            data.put("sketchware_ver", DeviceUtils.d(context.getApplicationContext()));
            data.put(ProjectFile.COLOR_ACCENT, ProjectFile.getDefaultColor(ProjectFile.COLOR_ACCENT));
            data.put(ProjectFile.COLOR_PRIMARY, ProjectFile.getDefaultColor(ProjectFile.COLOR_PRIMARY));
            data.put(ProjectFile.COLOR_PRIMARY_DARK, ProjectFile.getDefaultColor(ProjectFile.COLOR_PRIMARY_DARK));
            data.put(ProjectFile.COLOR_CONTROL_HIGHLIGHT, ProjectFile.getDefaultColor(ProjectFile.COLOR_CONTROL_HIGHLIGHT));
            data.put(ProjectFile.COLOR_CONTROL_NORMAL, ProjectFile.getDefaultColor(ProjectFile.COLOR_CONTROL_NORMAL));
            lC.a(id, data);
            wq.a(context.getApplicationContext(), id);
            new oB().b(wq.b(id));
            ProjectSettings settings = new ProjectSettings(id);
            settings.setValue(ProjectSettings.SETTING_NEW_XML_COMMAND, ProjectSettings.SETTING_GENERIC_VALUE_TRUE);
            settings.setValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING, ProjectSettings.SETTING_GENERIC_VALUE_FALSE);
            HashMap<String, Object> created = lC.b(id);
            if (created == null) throw new ToolError("The project could not be saved. Check storage permission in Sketchware.");
            JsonObject out = summary(created);
            out.addProperty("note", "Created. Reopen or refresh the project list in the app to see it.");
            return out;
        }
    }

    private static JsonObject deleteProject(Context context, JsonObject args) throws ToolError, Denied {
        String id = projectId(args);
        HashMap<String, Object> meta = requireProject(id);
        if (!McpApproval.request(context, "Delete project", "Permanently delete " + describe(meta) + " and all of its data?")) {
            throw new Denied("The user denied deleting the project.");
        }
        synchronized (PROJECT_LOCK) {
            lC.a(context.getApplicationContext(), id);
        }
        JsonObject out = new JsonObject();
        out.addProperty("deleted", id);
        return out;
    }

    // ---------------------------------------------------------------- files

    private static File base(String id) { return new File(wq.b(id)); }

    static File resolve(String id, String rel) throws ToolError {
        try {
            File base = base(id).getCanonicalFile();
            File target = new File(base, rel == null ? "" : rel).getCanonicalFile();
            String basePath = base.getPath();
            String path = target.getPath();
            if (!path.equals(basePath) && !path.startsWith(basePath + File.separator)) throw new ToolError("Path is outside the project data folder.");
            return target;
        } catch (IOException e) {
            throw new ToolError("Invalid path: " + e.getMessage());
        }
    }

    static String relative(String id, File f) throws ToolError {
        try {
            String basePath = base(id).getCanonicalPath();
            String p = f.getCanonicalPath();
            return p.equals(basePath) ? "" : p.substring(basePath.length() + 1);
        } catch (IOException e) {
            throw new ToolError("Invalid path: " + e.getMessage());
        }
    }

    static String cleanRel(String raw) {
        String s = raw == null ? "" : raw.trim().replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        return s;
    }

    private static boolean writable(String rel) {
        return rel.startsWith("files/") || rel.startsWith("Injection/");
    }

    private static String iso(long millis) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date(millis));
    }

    private static JsonObject listFiles(JsonObject args) throws ToolError {
        String id = projectId(args);
        requireProject(id);
        File dir = resolve(id, cleanRel(str(args, "path", "")));
        if (!dir.exists()) throw new ToolError("Folder not found.");
        if (!dir.isDirectory()) throw new ToolError("Not a folder.");
        File[] children = dir.listFiles();
        JsonArray entries = new JsonArray();
        boolean truncated = false;
        if (children != null) {
            Arrays.sort(children);
            for (File f : children) {
                if (entries.size() >= MAX_LIST_ENTRIES) { truncated = true; break; }
                JsonObject e = new JsonObject();
                e.addProperty("name", f.getName());
                e.addProperty("type", f.isDirectory() ? "dir" : "file");
                if (f.isFile()) e.addProperty("size", f.length());
                e.addProperty("modified", iso(f.lastModified()));
                entries.add(e);
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("path", relative(id, dir));
        out.add("entries", entries);
        out.addProperty("truncated", truncated);
        return out;
    }

    private static JsonObject readFile(JsonObject args) throws ToolError {
        String id = projectId(args);
        requireProject(id);
        File file = resolve(id, cleanRel(required(args, "path")));
        if (!file.isFile()) throw new ToolError("File not found.");
        int max = Math.max(1, Math.min(intArg(args, "max_bytes", DEFAULT_READ_BYTES), MAX_READ_BYTES));
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            int n;
            while (total < max && (n = in.read(chunk, 0, Math.min(chunk.length, max - total))) > 0) {
                for (int i = 0; i < n; i++) {
                    if (chunk[i] == 0) throw new ToolError("This looks like a binary or encrypted file and cannot be read as text.");
                }
                buf.write(chunk, 0, n);
                total += n;
            }
            JsonObject out = new JsonObject();
            out.addProperty("path", relative(id, file));
            out.addProperty("size", file.length());
            out.addProperty("truncated", file.length() > total);
            out.addProperty("content", new String(buf.toByteArray(), StandardCharsets.UTF_8));
            return out;
        } catch (IOException e) {
            throw new ToolError("Could not read the file: " + e.getMessage());
        }
    }

    private static JsonObject writeFile(Context context, JsonObject args) throws ToolError, Denied {
        String id = projectId(args);
        HashMap<String, Object> meta = requireProject(id);
        String rel = cleanRel(required(args, "path"));
        if (rel.isEmpty()) throw new ToolError("path is required.");
        String content = required(args, "content");
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_WRITE_BYTES) throw new ToolError("Content is larger than 2 MB.");
        File target = resolve(id, rel);
        String normalized = relative(id, target);
        if (!writable(normalized)) throw new ToolError("Only paths under files/ and Injection/ can be written.");
        if (target.isDirectory()) throw new ToolError("Path is a folder.");
        boolean existed = target.exists();
        if (!McpApproval.request(context, existed ? "Overwrite file" : "Create file",
                describe(meta) + "\n" + normalized + "\n" + bytes.length + " bytes")) {
            throw new Denied("The user denied writing the file.");
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new ToolError("Could not create the parent folder.");
        File tmp = new File(parent, target.getName() + ".mcp-tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.flush();
        } catch (IOException e) {
            tmp.delete();
            throw new ToolError("Could not write the file: " + e.getMessage());
        }
        if (existed && !target.delete()) { tmp.delete(); throw new ToolError("Could not replace the existing file."); }
        if (!tmp.renameTo(target)) { tmp.delete(); throw new ToolError("Could not finalize the file."); }
        JsonObject out = new JsonObject();
        out.addProperty("path", normalized);
        out.addProperty("bytes", bytes.length);
        out.addProperty("created", !existed);
        return out;
    }

    private static JsonObject deleteFile(Context context, JsonObject args) throws ToolError, Denied {
        String id = projectId(args);
        HashMap<String, Object> meta = requireProject(id);
        File target = resolve(id, cleanRel(required(args, "path")));
        String normalized = relative(id, target);
        if (!writable(normalized)) throw new ToolError("Only paths under files/ and Injection/ can be deleted.");
        if (!target.exists()) throw new ToolError("File not found.");
        if (target.isDirectory()) {
            String[] children = target.list();
            if (children != null && children.length > 0) throw new ToolError("Folder is not empty. Delete its files first.");
        }
        if (!McpApproval.request(context, "Delete file", describe(meta) + "\n" + normalized)) {
            throw new Denied("The user denied deleting the file.");
        }
        if (!target.delete()) throw new ToolError("Could not delete the file.");
        JsonObject out = new JsonObject();
        out.addProperty("deleted", normalized);
        return out;
    }


    // ---------------------------------------------------------------- build, logs

    private static JsonObject buildProject(Context context, JsonObject args) throws ToolError, Denied {
        String id = projectId(args);
        HashMap<String, Object> meta = requireProject(id);
        if (!McpApproval.request(context, "Build project", "Build " + describe(meta) + " with the app's own build pipeline")) {
            throw new Denied("The user denied building the project.");
        }
        return McpBuildBridge.startBuild(context, id);
    }

    private static JsonObject compileLog(JsonObject args) throws ToolError {
        String id = projectId(args);
        requireProject(id);
        int max = Math.max(1000, Math.min(intArg(args, "max_chars", 20000), 100000));
        String log = McpBuildBridge.compileLog(id, max);
        JsonObject out = new JsonObject();
        out.addProperty("log", log);
        out.addProperty("has_log", !log.isEmpty());
        return out;
    }

    private static JsonObject logcat(JsonObject args) {
        if (args.has("clear") && args.get("clear").isJsonPrimitive() && args.get("clear").getAsBoolean()) McpLogBuffer.clear();
        int limit = Math.max(1, Math.min(intArg(args, "limit", 200), 1000));
        long after = 0L;
        try { after = Long.parseLong(str(args, "after_seq", "0")); } catch (NumberFormatException ignored) { }
        return McpLogBuffer.read(after, limit, str(args, "package", ""), str(args, "contains", ""), McpRelayService.running());
    }

    // ---------------------------------------------------------------- install

    private static JsonObject installApk(Context context, JsonObject args) throws ToolError {
        File apk;
        String label;
        String pid = str(args, "project_id", null);
        if (pid != null) {
            pid = pid.trim();
            if (!PROJECT_ID.matcher(pid).matches()) throw new ToolError("Invalid project_id: " + pid);
            HashMap<String, Object> meta = requireProject(pid);
            apk = builtApk(pid, meta);
            label = MapUtils.c(meta, "my_app_name");
            if (!apk.isFile()) throw new ToolError("No built APK for this project yet. Build it inside Sketchware first (Run / Build), then call install_apk again.");
        } else {
            String path = required(args, "path").trim();
            try {
                File root = android.os.Environment.getExternalStorageDirectory().getCanonicalFile();
                apk = new File(path).getCanonicalFile();
                if (!apk.getPath().startsWith(root.getPath() + File.separator)) throw new ToolError("The APK must be on shared storage (" + root.getPath() + ").");
            } catch (IOException e) {
                throw new ToolError("Invalid path: " + e.getMessage());
            }
            if (!apk.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) throw new ToolError("Only .apk files can be installed.");
            if (!apk.isFile()) throw new ToolError("APK not found.");
            label = apk.getName();
        }
        McpNotifier.postInstall(context.getApplicationContext(), apk, label);
        McpRelayState.log("Install prompt posted for " + apk.getName());
        JsonObject out = new JsonObject();
        out.addProperty("status", "install_prompt_posted");
        out.addProperty("apk", apk.getName());
        out.addProperty("size", apk.length());
        out.addProperty("note", "A notification on the phone is waiting. The user must tap it and confirm in the Android installer.");
        return out;
    }
}
