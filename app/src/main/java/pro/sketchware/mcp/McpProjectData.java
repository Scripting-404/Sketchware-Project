package pro.sketchware.mcp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.util.Base64;
import a.a.a.MapUtils;
import a.a.a.iC;
import a.a.a.jC;
import a.a.a.kC;
import a.a.a.lC;
import a.a.a.oB;
import a.a.a.wq;
import com.besome.sketch.beans.ProjectLibraryBean;
import com.besome.sketch.beans.ProjectResourceBean;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import mod.hey.studios.project.ProjectSettings;
import pro.sketchware.mcp.McpToolRunner.Denied;
import pro.sketchware.mcp.McpToolRunner.ToolError;
import pro.sketchware.utility.FilePathUtil;

/**
 * Project-level tools beyond plain files: the encrypted project data (views, blocks, libraries, resources),
 * permissions, libraries, images, sounds, app icon, project info and settings, code shrinking and obfuscation,
 * and the global custom blocks / components. Everything that changes data asks for approval first and keeps a backup.
 */
final class McpProjectData {
    private static final int MAX_TEXT = 1048576;
    private static final int MAX_WRITE = 2097152;
    private static final int MAX_BINARY = 8 * 1024 * 1024;
    private static final int KEEP_BACKUPS = 10;
    private static final Pattern RES_NAME = Pattern.compile("^[a-z][a-z0-9_]{0,40}$");
    private static final Pattern PACKAGE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    private static final Pattern BACKUP_NAME = Pattern.compile("^[A-Za-z0-9_.\\-]+$");

    /** Section name -> whether the file is encrypted by Sketchware (AES) rather than plain text. */
    private static final Map<String, Boolean> SECTIONS = new LinkedHashMap<>();
    private static final List<String> JSON_ARRAY_SECTIONS = Arrays.asList("permission", "import", "local_library", "broadcast", "service", "java");
    private static final List<String> JSON_OBJECT_SECTIONS = Arrays.asList("project_config", "proguard", "stringfog");
    private static final Map<String, String> SETTINGS = new LinkedHashMap<>();

    static {
        for (String s : new String[]{"view", "logic", "library", "resource", "file"}) SECTIONS.put(s, true);
        for (String s : new String[]{"permission", "project_config", "proguard", "proguard_fm", "stringfog", "local_library",
                "import", "broadcast", "service", "java", "proguard-rules.pro"}) SECTIONS.put(s, false);
        SETTINGS.put(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, "int");
        SETTINGS.put(ProjectSettings.SETTING_TARGET_SDK_VERSION, "int");
        SETTINGS.put(ProjectSettings.SETTING_APPLICATION_CLASS, "text");
        SETTINGS.put(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES, "bool");
        SETTINGS.put(ProjectSettings.SETTING_ENABLE_VIEWBINDING, "bool");
        SETTINGS.put(ProjectSettings.SETTING_DISABLE_OLD_METHODS, "bool");
        SETTINGS.put(ProjectSettings.SETTING_NEW_XML_COMMAND, "bool");
    }

    private McpProjectData() {}

    // ------------------------------------------------------------------ small helpers

    private static void approve(Context context, String title, String detail) throws Denied {
        if (!McpApproval.request(context, title, detail)) throw new Denied("The user denied: " + title);
    }

    private static boolean boolArg(JsonObject args, String key, boolean fallback) {
        JsonElement e = args.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) return fallback;
        try { return e.getAsBoolean(); } catch (Exception ex) { return fallback; }
    }

    private static boolean has(JsonObject args, String key) {
        JsonElement e = args.get(key);
        return e != null && !e.isJsonNull();
    }

    private static File dataDir(String id) { return new File(wq.b(id)); }

    private static String section(JsonObject args) throws ToolError {
        String s = McpToolRunner.required(args, "section").trim();
        if (!SECTIONS.containsKey(s)) throw new ToolError("Unknown section: " + s + ". Allowed: " + SECTIONS.keySet());
        return s;
    }

    private static byte[] readBytes(File f, int max) throws ToolError {
        if (f.length() > max) throw new ToolError("The file is larger than " + (max / 1024) + " KB.");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int n = 0;
            int r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return n == buf.length ? buf : Arrays.copyOf(buf, n);
        } catch (IOException e) {
            throw new ToolError("Could not read the file: " + e.getMessage());
        }
    }

    private static void writeAtomic(File target, byte[] bytes) throws ToolError {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new ToolError("Could not create the folder.");
        File tmp = new File(parent, target.getName() + ".mcp-tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.flush();
        } catch (IOException e) {
            tmp.delete();
            throw new ToolError("Could not write the file: " + e.getMessage());
        }
        if (target.exists() && !target.delete()) { tmp.delete(); throw new ToolError("Could not replace the existing file."); }
        if (!tmp.renameTo(target)) { tmp.delete(); throw new ToolError("Could not finalize the file."); }
    }

    private static void backup(File target, File dir, String name) {
        if (!target.isFile()) return;
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            writeAtomic(new File(dir, name + "." + stamp), readBytes(target, MAX_WRITE * 4));
            File[] all = dir.listFiles((d, n) -> n.startsWith(name + "."));
            if (all != null && all.length > KEEP_BACKUPS) {
                Arrays.sort(all);
                for (int i = 0; i < all.length - KEEP_BACKUPS; i++) all[i].delete();
            }
        } catch (Exception ignored) {
            // A failed backup must not block the edit the person already approved.
        }
    }

    private static void validate(String section, String content) throws ToolError {
        boolean encrypted = Boolean.TRUE.equals(SECTIONS.get(section));
        if (encrypted) {
            String[] lines = content.split("\\r?\\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String l = lines[i].trim();
                if (l.isEmpty() || l.startsWith("@")) continue;
                try {
                    JsonParser.parseString(l);
                } catch (JsonParseException e) {
                    throw new ToolError("Line " + (i + 1) + " is not valid JSON. Section files are '@header' lines followed by one JSON object per line.");
                }
            }
            return;
        }
        boolean array = JSON_ARRAY_SECTIONS.contains(section);
        boolean object = JSON_OBJECT_SECTIONS.contains(section);
        if (!array && !object) return;
        if (content.trim().isEmpty()) {
            if (array) return;
            throw new ToolError("The " + section + " file must be a JSON object.");
        }
        try {
            JsonElement e = JsonParser.parseString(content);
            if (array && !e.isJsonArray()) throw new ToolError("The " + section + " file must be a JSON array.");
            if (object && !e.isJsonObject()) throw new ToolError("The " + section + " file must be a JSON object.");
        } catch (JsonParseException e) {
            throw new ToolError("Invalid JSON: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ project data sections

    static JsonElement readData(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        String section = section(args);
        File f = new File(dataDir(id), section);
        JsonObject out = new JsonObject();
        out.addProperty("section", section);
        if (!f.isFile()) {
            out.addProperty("exists", false);
            out.addProperty("content", "");
            return out;
        }
        byte[] bytes = readBytes(f, MAX_TEXT);
        String text;
        boolean decrypted = false;
        if (Boolean.TRUE.equals(SECTIONS.get(section))) {
            try {
                text = new oB().a(bytes);
                decrypted = true;
            } catch (Exception e) {
                text = new String(bytes, StandardCharsets.UTF_8);
            }
        } else {
            text = new String(bytes, StandardCharsets.UTF_8);
        }
        out.addProperty("exists", true);
        out.addProperty("was_encrypted", decrypted);
        out.addProperty("size", text.length());
        out.addProperty("content", text);
        return out;
    }

    /** Validates, backs up and writes one section. The caller has already asked for approval. */
    private static void commit(String id, String section, String content) throws ToolError {
        validate(section, content);
        boolean encrypted = Boolean.TRUE.equals(SECTIONS.get(section));
        byte[] bytes;
        if (encrypted) {
            try { bytes = new oB().d(content); } catch (Exception e) { throw new ToolError("Could not encrypt the data: " + e.getMessage()); }
        } else {
            bytes = content.getBytes(StandardCharsets.UTF_8);
        }
        if (bytes.length > MAX_WRITE) throw new ToolError("Content is larger than 2 MB.");
        File target = new File(dataDir(id), section);
        backup(target, new File(dataDir(id), "mcp_backup"), section);
        writeAtomic(target, bytes);
        if (encrypted && !McpBuildBridge.anyDesignOpen()) jC.a();
    }

    private static void requireEditorClosed(String id, String section) throws ToolError {
        if (Boolean.TRUE.equals(SECTIONS.get(section)) && McpBuildBridge.isDesignOpen(id)) {
            throw new ToolError("This project is open in the Sketchware editor, which would overwrite the change. Call close_project_editor first (save=true keeps the user's unsaved work), write the data, then open_in_app.");
        }
    }

    static JsonElement writeData(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        String section = section(args);
        String content = McpToolRunner.required(args, "content");
        requireEditorClosed(id, section);
        validate(section, content);
        approve(context, "Replace project data", McpToolRunner.describe(meta) + "\nSection: " + section + "\n" + content.length() + " characters (a backup is kept)");
        commit(id, section, content);
        JsonObject out = new JsonObject();
        out.addProperty("section", section);
        out.addProperty("characters", content.length());
        out.addProperty("note", "Saved with a backup. Use open_in_app to show the result in the editor.");
        return out;
    }

    static JsonElement listBackups(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        File dir = new File(dataDir(id), "mcp_backup");
        String filter = McpToolRunner.str(args, "section", "");
        JsonArray list = new JsonArray();
        File[] all = dir.listFiles();
        if (all != null) {
            Arrays.sort(all);
            for (int i = all.length - 1; i >= 0; i--) {
                if (!filter.isEmpty() && !all[i].getName().startsWith(filter + ".")) continue;
                JsonObject o = new JsonObject();
                o.addProperty("backup", all[i].getName());
                o.addProperty("size", all[i].length());
                list.add(o);
            }
        }
        JsonObject out = new JsonObject();
        out.add("backups", list);
        return out;
    }

    static JsonElement restore(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        String section = section(args);
        String name = McpToolRunner.required(args, "backup").trim();
        if (!BACKUP_NAME.matcher(name).matches() || !name.startsWith(section + ".")) throw new ToolError("Invalid backup name.");
        requireEditorClosed(id, section);
        File source = new File(new File(dataDir(id), "mcp_backup"), name);
        if (!source.isFile()) throw new ToolError("Backup not found.");
        approve(context, "Restore backup", McpToolRunner.describe(meta) + "\nSection: " + section + "\nBackup: " + name);
        File target = new File(dataDir(id), section);
        backup(target, new File(dataDir(id), "mcp_backup"), section);
        writeAtomic(target, readBytes(source, MAX_WRITE * 4));
        if (Boolean.TRUE.equals(SECTIONS.get(section)) && !McpBuildBridge.anyDesignOpen()) jC.a();
        JsonObject out = new JsonObject();
        out.addProperty("restored", name);
        return out;
    }

    static JsonElement closeEditor(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        boolean save = boolArg(args, "save", true);
        boolean closed = McpBuildBridge.closeDesign(id, save);
        JsonObject out = new JsonObject();
        out.addProperty("closed", closed);
        out.addProperty("saved", closed && save);
        if (!closed) out.addProperty("note", "The editor is still closing or asked the user a question. Check again in a moment.");
        return out;
    }

    static JsonElement openInApp(Context context, JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        String target = McpToolRunner.required(args, "target").trim();
        List<String> allowed = Arrays.asList("view", "events", "components", "build", "code", "permission", "library", "image", "sound",
                "font", "assets", "java", "resource", "compile_log", "logcat");
        if (!allowed.contains(target)) throw new ToolError("Unknown target. Allowed: " + allowed);
        String path = McpFocus.text(args, "path");
        McpFocus.set(context, target, id, path, "Showing " + target);
        boolean opened = McpFocus.open(context, McpFocus.current());
        JsonObject out = new JsonObject();
        out.addProperty("opened", opened);
        if (!opened) out.addProperty("note", "Android may block opening screens from the background. A notification was posted; tapping it opens the screen. Opening the Sketchware MCP screen also jumps there.");
        return out;
    }

    // ------------------------------------------------------------------ permissions

    static JsonElement getPermissions(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        JsonObject out = new JsonObject();
        JsonArray arr = new JsonArray();
        for (String p : readPermissions(id)) arr.add(p);
        out.add("permissions", arr);
        return out;
    }

    private static ArrayList<String> readPermissions(String id) throws ToolError {
        File f = new File(dataDir(id), "permission");
        if (!f.isFile()) return new ArrayList<>();
        String text = new String(readBytes(f, MAX_TEXT), StandardCharsets.UTF_8).trim();
        if (text.isEmpty()) return new ArrayList<>();
        try {
            ArrayList<String> list = new Gson().fromJson(text, new TypeToken<ArrayList<String>>() { }.getType());
            return list == null ? new ArrayList<>() : list;
        } catch (JsonParseException e) {
            throw new ToolError("The permission file is not a JSON list: " + e.getMessage());
        }
    }

    private static List<String> names(JsonObject args, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = args.get(key);
        if (e != null && e.isJsonArray()) {
            for (JsonElement item : e.getAsJsonArray()) if (item.isJsonPrimitive()) out.add(item.getAsString().trim());
        }
        return out;
    }

    static JsonElement setPermissions(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        ArrayList<String> current = readPermissions(id);
        boolean shortStyle = !current.isEmpty();
        for (String p : current) if (p.contains(".")) shortStyle = false;
        List<String> add = names(args, "add");
        List<String> remove = names(args, "remove");
        if (add.isEmpty() && remove.isEmpty()) throw new ToolError("Give at least one name in add or remove, e.g. [\"android.permission.INTERNET\"].");
        for (String name : add) {
            if (name.isEmpty() || name.length() > 200 || name.contains(" ")) throw new ToolError("Invalid permission name: " + name);
            String value = !name.contains(".") && !shortStyle ? "android.permission." + name : name;
            if (!current.contains(value)) current.add(value);
        }
        for (String name : remove) {
            current.remove(name);
            current.remove("android.permission." + name);
        }
        approve(context, "Change permissions", McpToolRunner.describe(meta) + "\nAdd: " + add + "\nRemove: " + remove);
        File target = new File(dataDir(id), "permission");
        backup(target, new File(dataDir(id), "mcp_backup"), "permission");
        writeAtomic(target, new Gson().toJson(current).getBytes(StandardCharsets.UTF_8));
        JsonObject out = new JsonObject();
        JsonArray arr = new JsonArray();
        for (String p : current) arr.add(p);
        out.add("permissions", arr);
        return out;
    }

    // ------------------------------------------------------------------ libraries

    private static JsonObject libJson(String name, ProjectLibraryBean b) {
        JsonObject o = new JsonObject();
        o.addProperty("library", name);
        o.addProperty("enabled", b != null && "Y".equals(b.useYn));
        if (b != null) {
            if (b.appId != null && !b.appId.isEmpty()) o.addProperty("app_id", b.appId);
            if (b.data != null && !b.data.isEmpty()) o.addProperty("data_length", b.data.length());
        }
        return o;
    }

    static JsonElement getLibraries(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        iC lib = jC.c(id);
        JsonArray arr = new JsonArray();
        arr.add(libJson("compat", lib.c()));
        arr.add(libJson("firebase", lib.d()));
        arr.add(libJson("admob", lib.b()));
        arr.add(libJson("google_map", lib.e()));
        JsonObject out = new JsonObject();
        out.add("built_in", arr);
        out.addProperty("note", "Local libraries, native libraries and excluded built-ins live in the 'library' and 'local_library' sections: use read_project_data / write_project_data and list_local_libraries.");
        return out;
    }

    private static ProjectLibraryBean orNew(ProjectLibraryBean b, int type) {
        return b != null ? b : new ProjectLibraryBean(type);
    }

    static JsonElement setLibrary(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        String which = McpToolRunner.required(args, "library").trim();
        boolean enabled = boolArg(args, "enabled", true);
        iC lib = jC.c(id);
        ProjectLibraryBean compat = orNew(lib.c(), ProjectLibraryBean.PROJECT_LIB_TYPE_COMPAT);
        ProjectLibraryBean firebase = orNew(lib.d(), ProjectLibraryBean.PROJECT_LIB_TYPE_FIREBASE);
        ProjectLibraryBean admob = orNew(lib.b(), ProjectLibraryBean.PROJECT_LIB_TYPE_ADMOB);
        ProjectLibraryBean maps = orNew(lib.e(), ProjectLibraryBean.PROJECT_LIB_TYPE_GOOGLE_MAP);
        ProjectLibraryBean bean;
        switch (which) {
            case "compat": bean = compat; break;
            case "firebase": bean = firebase; break;
            case "admob": bean = admob; break;
            case "google_map": bean = maps; break;
            default: throw new ToolError("library must be compat, firebase, admob or google_map.");
        }
        if ("compat".equals(which) && !enabled && "Y".equals(firebase.useYn)) throw new ToolError("Disable firebase first; it needs the compat library.");
        approve(context, "Change library", McpToolRunner.describe(meta) + "\n" + which + " -> " + (enabled ? "enabled" : "disabled"));
        bean.useYn = enabled ? ProjectLibraryBean.LIB_USE_Y : ProjectLibraryBean.LIB_USE_N;
        if (has(args, "app_id")) bean.appId = McpToolRunner.str(args, "app_id", "");
        if (has(args, "data")) bean.data = McpToolRunner.str(args, "data", "");
        if ("firebase".equals(which) && enabled) compat.useYn = ProjectLibraryBean.LIB_USE_Y;
        lib.b(compat);
        lib.c(firebase);
        lib.a(admob);
        lib.d(maps);
        lib.k();
        jC.b(id).a(lib);
        JsonObject out = new JsonObject();
        out.add("library", libJson(which, bean));
        out.addProperty("note", "Saved. If the project editor is open, reopen the Library Manager screen to refresh it.");
        return out;
    }

    static JsonElement listLocalLibraries() {
        File dir = new File(wq.getAbsolutePathOf(wq.a + File.separator + "local_libs"));
        JsonArray arr = new JsonArray();
        File[] all = dir.listFiles();
        if (all != null) {
            Arrays.sort(all);
            for (File f : all) if (f.isDirectory()) arr.add(f.getName());
        }
        JsonObject out = new JsonObject();
        out.add("local_libraries", arr);
        out.addProperty("path", dir.getAbsolutePath());
        return out;
    }

    // ------------------------------------------------------------------ images, sounds, icon

    private static byte[] decode(JsonObject args, String key) throws ToolError {
        String b64 = McpToolRunner.required(args, key);
        int comma = b64.indexOf(',');
        if (b64.startsWith("data:") && comma > 0) b64 = b64.substring(comma + 1);
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            if (bytes.length == 0) throw new ToolError(key + " is empty.");
            if (bytes.length > MAX_BINARY) throw new ToolError("Data is larger than 8 MB.");
            return bytes;
        } catch (IllegalArgumentException e) {
            throw new ToolError(key + " is not valid base64.");
        }
    }

    private static boolean isPng(byte[] b) {
        return b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }

    private static byte[] toPng(byte[] bytes, int maxSide) throws ToolError {
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (bmp == null) throw new ToolError("The data is not a readable image (PNG, JPG, WebP).");
        try {
            int side = Math.max(bmp.getWidth(), bmp.getHeight());
            if (maxSide > 0 && side > maxSide) {
                float scale = maxSide / (float) side;
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * scale)), Math.max(1, Math.round(bmp.getHeight() * scale)), true);
                bmp.recycle();
                bmp = scaled;
            } else if (isPng(bytes)) {
                return bytes;
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            return out.toByteArray();
        } finally {
            bmp.recycle();
        }
    }

    private static JsonArray resourceNames(ArrayList<ProjectResourceBean> list) {
        JsonArray arr = new JsonArray();
        if (list != null) {
            for (ProjectResourceBean b : list) {
                JsonObject o = new JsonObject();
                o.addProperty("name", b.resName);
                o.addProperty("file", b.resFullName);
                arr.add(o);
            }
        }
        return arr;
    }

    static JsonElement listResources(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        kC res = jC.d(id);
        JsonObject out = new JsonObject();
        out.add("images", resourceNames(res.b));
        out.add("sounds", resourceNames(res.c));
        out.add("fonts", resourceNames(res.d));
        return out;
    }

    static JsonElement addResource(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        String kind = McpToolRunner.required(args, "kind").trim();
        String name = McpToolRunner.required(args, "name").trim();
        if (!RES_NAME.matcher(name).matches()) throw new ToolError("name must start with a lowercase letter and use only a-z, 0-9 and underscore.");
        byte[] data = decode(args, "data_base64");
        if (McpBuildBridge.isDesignOpen(id)) {
            throw new ToolError("This project is open in the editor, which would overwrite the change. Call close_project_editor first.");
        }
        kC res = jC.d(id);
        if ("image".equals(kind)) {
            byte[] png = toPng(data, 0);
            approve(context, "Add image", McpToolRunner.describe(meta) + "\n" + name + ".png (" + png.length + " bytes)");
            File dir = new File(res.l());
            writeAtomic(new File(dir, name + ".png"), png);
            ArrayList<ProjectResourceBean> list = res.b == null ? new ArrayList<>() : new ArrayList<>(res.b);
            list.removeIf(b -> name.equals(b.resName));
            list.add(new ProjectResourceBean(ProjectResourceBean.PROJECT_RES_TYPE_FILE, name, name + ".png"));
            res.b(list);
            res.y();
            jC.a(id).k();
        } else if ("sound".equals(kind)) {
            String ext = McpToolRunner.str(args, "extension", "mp3").toLowerCase(Locale.ROOT).replace(".", "");
            if (!Arrays.asList("mp3", "ogg", "wav", "m4a", "aac", "flac").contains(ext)) throw new ToolError("extension must be mp3, ogg, wav, m4a, aac or flac.");
            approve(context, "Add sound", McpToolRunner.describe(meta) + "\n" + name + "." + ext + " (" + data.length + " bytes)");
            File dir = new File(res.o());
            writeAtomic(new File(dir, name + "." + ext), data);
            ArrayList<ProjectResourceBean> list = res.c == null ? new ArrayList<>() : new ArrayList<>(res.c);
            list.removeIf(b -> name.equals(b.resName));
            list.add(new ProjectResourceBean(ProjectResourceBean.PROJECT_RES_TYPE_FILE, name, name + "." + ext));
            res.c(list);
            res.y();
            jC.a(id).c(res);
            jC.a(id).k();
        } else {
            throw new ToolError("kind must be image or sound.");
        }
        JsonObject out = new JsonObject();
        out.addProperty("added", name);
        out.addProperty("kind", kind);
        return out;
    }

    static JsonElement setAppIcon(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        byte[] png = toPng(decode(args, "data_base64"), 1024);
        approve(context, "Change app icon", McpToolRunner.describe(meta) + "\n" + png.length + " bytes");
        File icon = new File(new File(wq.e(), id), "icon.png");
        writeAtomic(icon, png);
        HashMap<String, Object> info = lC.b(id);
        info.put("custom_icon", true);
        info.put("isIconAdaptive", false);
        lC.b(id, info);
        JsonObject out = new JsonObject();
        out.addProperty("icon", icon.getAbsolutePath());
        out.addProperty("note", "The icon is used the next time the app is built.");
        return out;
    }

    // ------------------------------------------------------------------ project info and settings

    static JsonElement updateInfo(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> info = McpToolRunner.requireProject(id);
        StringBuilder changes = new StringBuilder();
        if (has(args, "app_name")) {
            String v = McpToolRunner.str(args, "app_name", "").trim();
            if (v.isEmpty() || v.length() > 80) throw new ToolError("app_name must be 1-80 characters.");
            info.put("my_app_name", v);
            changes.append("App name: ").append(v).append('\n');
        }
        if (has(args, "package_name")) {
            String v = McpToolRunner.str(args, "package_name", "").trim();
            if (!PACKAGE_NAME.matcher(v).matches()) throw new ToolError("Invalid package_name.");
            info.put("my_sc_pkg_name", v);
            changes.append("Package: ").append(v).append('\n');
        }
        if (has(args, "version_code")) {
            String v = McpToolRunner.str(args, "version_code", "").trim();
            int n;
            try { n = Integer.parseInt(v); } catch (NumberFormatException e) { n = 0; }
            if (n < 1) throw new ToolError("version_code must be a positive integer.");
            info.put("sc_ver_code", v);
            changes.append("Version code: ").append(v).append('\n');
        }
        if (has(args, "version_name")) {
            String v = McpToolRunner.str(args, "version_name", "").trim();
            if (v.isEmpty() || v.length() > 40) throw new ToolError("version_name must be 1-40 characters.");
            info.put("sc_ver_name", v);
            changes.append("Version name: ").append(v).append('\n');
        }
        if (changes.length() == 0) throw new ToolError("Give at least one of app_name, package_name, version_code, version_name.");
        approve(context, "Change project info", McpToolRunner.describe(info) + "\n" + changes);
        lC.b(id, info);
        JsonObject out = new JsonObject();
        out.addProperty("app_name", MapUtils.c(info, "my_app_name"));
        out.addProperty("package_name", MapUtils.c(info, "my_sc_pkg_name"));
        out.addProperty("version_code", MapUtils.c(info, "sc_ver_code"));
        out.addProperty("version_name", MapUtils.c(info, "sc_ver_name"));
        return out;
    }

    static JsonElement getSettings(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        ProjectSettings settings = new ProjectSettings(id);
        JsonObject out = new JsonObject();
        for (String key : SETTINGS.keySet()) out.addProperty(key, settings.getValue(key, ""));
        return out;
    }

    static JsonElement setSetting(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        String key = McpToolRunner.required(args, "key").trim();
        String type = SETTINGS.get(key);
        if (type == null) throw new ToolError("Unknown key. Allowed: " + SETTINGS.keySet());
        String value = McpToolRunner.required(args, "value").trim();
        if ("int".equals(type)) {
            int n;
            try { n = Integer.parseInt(value); } catch (NumberFormatException e) { n = 0; }
            if (n < 1 || n > 99) throw new ToolError(key + " must be an Android API level between 1 and 99.");
        } else if ("bool".equals(type)) {
            if (!"true".equals(value) && !"false".equals(value)) throw new ToolError(key + " must be true or false.");
        } else if (value.length() > 200 || value.contains(" ")) {
            throw new ToolError("Invalid value.");
        }
        approve(context, "Change project setting", McpToolRunner.describe(meta) + "\n" + key + " = " + value);
        new ProjectSettings(id).setValue(key, value);
        JsonObject out = new JsonObject();
        out.addProperty(key, value);
        return out;
    }

    // ------------------------------------------------------------------ code shrinking, obfuscation, StringFog

    private static HashMap<String, String> readStringMap(File f, HashMap<String, String> defaults) {
        if (!f.isFile()) return defaults;
        try {
            HashMap<String, String> map = new Gson().fromJson(new String(readBytes(f, MAX_TEXT), StandardCharsets.UTF_8),
                    new TypeToken<HashMap<String, String>>() { }.getType());
            if (map == null) return defaults;
            for (Map.Entry<String, String> e : defaults.entrySet()) map.putIfAbsent(e.getKey(), e.getValue());
            return map;
        } catch (Exception e) {
            return defaults;
        }
    }

    private static HashMap<String, String> proguardDefaults() {
        HashMap<String, String> d = new HashMap<>();
        d.put("enabled", "false");
        d.put("r8", "false");
        d.put("shrink", "true");
        d.put("obfuscate", "true");
        d.put("optimize", "false");
        d.put("debug", "false");
        return d;
    }

    static JsonElement getSecurity(JsonObject args) throws ToolError {
        String id = McpToolRunner.projectId(args);
        McpToolRunner.requireProject(id);
        HashMap<String, String> pg = readStringMap(new File(dataDir(id), "proguard"), proguardDefaults());
        HashMap<String, String> sf = new HashMap<>();
        sf.put("enabled", "false");
        sf = readStringMap(new File(dataDir(id), "stringfog"), sf);
        JsonObject out = new JsonObject();
        out.add("proguard", new Gson().toJsonTree(pg));
        out.addProperty("stringfog_enabled", "true".equals(sf.get("enabled")));
        File rules = new File(new FilePathUtil().getPathProguard(id));
        out.addProperty("custom_rules", rules.isFile() ? new String(readBytes(rules, MAX_TEXT), StandardCharsets.UTF_8) : "");
        out.addProperty("note", "proguard.enabled switches shrinking/obfuscation on; r8 chooses R8 instead of ProGuard; shrink, obfuscate, optimize and debug refine it.");
        return out;
    }

    static JsonElement setSecurity(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        File pgFile = new File(dataDir(id), "proguard");
        HashMap<String, String> pg = readStringMap(pgFile, proguardDefaults());
        StringBuilder changes = new StringBuilder();
        String[][] map = {{"proguard_enabled", "enabled"}, {"r8", "r8"}, {"shrink", "shrink"}, {"obfuscate", "obfuscate"}, {"optimize", "optimize"}, {"debug", "debug"}};
        boolean pgChanged = false;
        for (String[] m : map) {
            if (has(args, m[0])) {
                pg.put(m[1], String.valueOf(boolArg(args, m[0], false)));
                changes.append(m[0]).append(" = ").append(pg.get(m[1])).append('\n');
                pgChanged = true;
            }
        }
        File sfFile = new File(dataDir(id), "stringfog");
        HashMap<String, String> sfDefault = new HashMap<>();
        sfDefault.put("enabled", "false");
        HashMap<String, String> sf = readStringMap(sfFile, sfDefault);
        boolean sfChanged = false;
        if (has(args, "stringfog_enabled")) {
            sf.put("enabled", String.valueOf(boolArg(args, "stringfog_enabled", false)));
            changes.append("stringfog_enabled = ").append(sf.get("enabled")).append('\n');
            sfChanged = true;
        }
        String rules = null;
        File rulesFile = new File(new FilePathUtil().getPathProguard(id));
        if (has(args, "custom_rules")) {
            String text = McpToolRunner.str(args, "custom_rules", "");
            String mode = McpToolRunner.str(args, "custom_rules_mode", "append");
            String existing = rulesFile.isFile() ? new String(readBytes(rulesFile, MAX_TEXT), StandardCharsets.UTF_8) : "";
            if ("replace".equals(mode)) rules = text;
            else rules = existing + (existing.isEmpty() || existing.endsWith("\n") ? "" : "\n") + text + "\n";
            changes.append("custom rules: ").append(mode).append(" (").append(text.length()).append(" characters)\n");
        }
        if (changes.length() == 0) throw new ToolError("Nothing to change. Use proguard_enabled, r8, shrink, obfuscate, optimize, debug, stringfog_enabled or custom_rules.");
        approve(context, "Change code protection", McpToolRunner.describe(meta) + "\n" + changes);
        if (pgChanged) commit(id, "proguard", new Gson().toJson(pg));
        if (sfChanged) commit(id, "stringfog", new Gson().toJson(sf));
        if (rules != null) commit(id, "proguard-rules.pro", rules);
        return getSecurity(args);
    }

    // ------------------------------------------------------------------ global custom blocks and components

    private static File systemFile(String name) throws ToolError {
        File root = Environment.getExternalStorageDirectory();
        switch (name) {
            case "block": return new File(root, ".sketchware/resources/block/My Block/block.json");
            case "palette": return new File(root, ".sketchware/resources/block/My Block/palette.json");
            case "component": return new File(wq.getAbsolutePathOf(wq.CUSTOM_COMPONENT_FILE));
            case "custom_colors": return new File(wq.getAbsolutePathOf(wq.CUSTOM_COLORS_FILE));
            default: throw new ToolError("name must be block, palette, component or custom_colors.");
        }
    }

    static JsonElement readSystem(JsonObject args) throws ToolError {
        String name = McpToolRunner.required(args, "name").trim();
        File f = systemFile(name);
        JsonObject out = new JsonObject();
        out.addProperty("name", name);
        out.addProperty("exists", f.isFile());
        out.addProperty("content", f.isFile() ? new String(readBytes(f, MAX_TEXT), StandardCharsets.UTF_8) : "");
        return out;
    }

    static JsonElement writeSystem(Context context, JsonObject args) throws ToolError, Denied {
        String name = McpToolRunner.required(args, "name").trim();
        String content = McpToolRunner.required(args, "content");
        File f = systemFile(name);
        try {
            JsonParser.parseString(content);
        } catch (JsonParseException e) {
            throw new ToolError("Invalid JSON: " + e.getMessage());
        }
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_WRITE) throw new ToolError("Content is larger than 2 MB.");
        approve(context, "Change global " + name + " data", f.getName() + "\n" + content.length() + " characters (a backup is kept)");
        backup(f, new File(Environment.getExternalStorageDirectory(), ".sketchware/mcp_backup"), "system-" + name);
        writeAtomic(f, content.getBytes(StandardCharsets.UTF_8));
        JsonObject out = new JsonObject();
        out.addProperty("name", name);
        out.addProperty("characters", content.length());
        return out;
    }

    // ------------------------------------------------------------------ binary files

    static JsonElement writeBinary(Context context, JsonObject args) throws ToolError, Denied {
        String id = McpToolRunner.projectId(args);
        HashMap<String, Object> meta = McpToolRunner.requireProject(id);
        String rel = McpToolRunner.cleanRel(McpToolRunner.required(args, "path"));
        if (rel.isEmpty()) throw new ToolError("path is required.");
        File target = McpToolRunner.resolve(id, rel);
        String normalized = McpToolRunner.relative(id, target);
        if (!normalized.startsWith("files/")) throw new ToolError("Binary files can only be written under files/ (for example files/assets/logo.png).");
        if (target.isDirectory()) throw new ToolError("Path is a folder.");
        byte[] data = decode(args, "data_base64");
        approve(context, target.exists() ? "Overwrite binary file" : "Create binary file", McpToolRunner.describe(meta) + "\n" + normalized + "\n" + data.length + " bytes");
        writeAtomic(target, data);
        JsonObject out = new JsonObject();
        out.addProperty("path", normalized);
        out.addProperty("bytes", data.length);
        return out;
    }
}
