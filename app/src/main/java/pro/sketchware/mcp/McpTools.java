package pro.sketchware.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Tool registry for the Sketchware Pro MCP server.
 * All file access is sandboxed to the ".sketchware" directory on external storage.
 */
public final class McpTools {
    private static final int DEFAULT_READ_BYTES = 200_000;
    private static final int MAX_READ_BYTES = 1_000_000;
    private static final int MAX_WRITE_BYTES = 1_000_000;
    private static final int MAX_LIST_ENTRIES = 500;
    private static final int MAX_SEARCH_FILES = 5000;
    private static final String[] PROJECT_KEYS = {
            "sc_id", "my_ws_name", "my_app_name", "my_sc_pkg_name",
            "sc_ver_name", "sc_ver_code", "proj_type", "isIconAdaptive"
    };

    private final File baseDir;
    private final BooleanSupplier writeAllowed;
    private final Supplier<List<? extends java.util.Map<String, Object>>> projectLister;

    public McpTools(File baseDir, BooleanSupplier writeAllowed,
                    Supplier<List<? extends java.util.Map<String, Object>>> projectLister) {
        this.baseDir = baseDir;
        this.writeAllowed = writeAllowed;
        this.projectLister = projectLister;
    }

    static final class ToolException extends Exception {
        ToolException(String message) {
            super(message);
        }
    }

    public JsonArray listTools() {
        JsonArray tools = new JsonArray();
        tools.add(tool("list_projects",
                "List all Sketchware Pro projects (id, workspace name, app name, package, version).",
                props()));
        tools.add(tool("get_project",
                "Get details of one project by its sc_id.",
                props("sc_id", "string", "Project id, e.g. \"601\""), "sc_id"));
        tools.add(tool("list_files",
                "List files and folders inside the .sketchware directory. Paths are relative to it. "
                        + "Useful roots: data/<sc_id>/files (custom java/resources), mysc/<sc_id>/app/src/main (generated source), data/system.",
                props("path", "string", "Directory relative to .sketchware. Default: \".\""), new String[0]));
        tools.add(tool("read_file",
                "Read a UTF-8 text file inside .sketchware. Binary or encrypted project data files are refused.",
                props("path", "string", "File path relative to .sketchware",
                        "offset", "integer", "Byte offset to start from (default 0)",
                        "max_bytes", "integer", "Max bytes to read (default 200000, max 1000000)"),
                "path"));
        tools.add(tool("search_files",
                "Case-insensitive text search in files under a directory of .sketchware.",
                props("query", "string", "Text to search for",
                        "path", "string", "Directory relative to .sketchware (default \".\")",
                        "max_results", "integer", "Max matches (default 50, max 200)"),
                "query"));
        tools.add(tool("write_file",
                "Create or overwrite a UTF-8 text file. Only allowed when write access is enabled in the app, "
                        + "and only under data/<sc_id>/files/ or data/system/.",
                props("path", "string", "File path relative to .sketchware",
                        "content", "string", "Full new file content"),
                "path", "content"));
        return tools;
    }

    public JsonObject call(String name, JsonObject args) {
        try {
            String text;
            switch (name) {
                case "list_projects" -> text = listProjects();
                case "get_project" -> text = getProject(str(args, "sc_id", null));
                case "list_files" -> text = listFiles(str(args, "path", "."));
                case "read_file" -> text = readFile(str(args, "path", null),
                        num(args, "offset", 0), num(args, "max_bytes", DEFAULT_READ_BYTES));
                case "search_files" -> text = searchFiles(str(args, "query", null),
                        str(args, "path", "."), num(args, "max_results", 50));
                case "write_file" -> text = writeFile(str(args, "path", null), str(args, "content", null));
                default -> {
                    return result("Unknown tool: " + name, true);
                }
            }
            return result(text, false);
        } catch (ToolException e) {
            return result(e.getMessage(), true);
        } catch (Throwable t) {
            return result("Internal error: " + t.getClass().getSimpleName()
                    + (t.getMessage() != null ? ": " + t.getMessage() : ""), true);
        }
    }

    // ---- tool implementations ----

    private String listProjects() {
        List<? extends java.util.Map<String, Object>> projects = projectLister.get();
        JsonArray array = new JsonArray();
        for (java.util.Map<String, Object> project : projects) {
            array.add(projectJson(project));
        }
        return array.size() + " project(s):\n" + array;
    }

    private String getProject(String scId) throws ToolException {
        for (java.util.Map<String, Object> project : projectLister.get()) {
            if (scId.equals(String.valueOf(project.get("sc_id")))) {
                JsonObject json = projectJson(project);
                json.addProperty("custom_files_dir", "data/" + scId + "/files");
                json.addProperty("generated_source_dir", "mysc/" + scId + "/app/src/main");
                return json.toString();
            }
        }
        throw new ToolException("Project not found: " + scId);
    }

    private static JsonObject projectJson(java.util.Map<String, Object> project) {
        JsonObject json = new JsonObject();
        for (String key : PROJECT_KEYS) {
            Object value = project.get(key);
            if (value != null) {
                json.addProperty(key, String.valueOf(value));
            }
        }
        return json;
    }

    private String listFiles(String path) throws ToolException {
        File dir = resolve(path);
        if (!dir.exists()) throw new ToolException("Not found: " + path);
        if (!dir.isDirectory()) throw new ToolException("Not a directory: " + path);
        File[] children = dir.listFiles();
        if (children == null) throw new ToolException("Cannot list: " + path);
        Arrays.sort(children, Comparator
                .comparing((File f) -> !f.isDirectory())
                .thenComparing(f -> f.getName().toLowerCase(Locale.ROOT)));
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (File child : children) {
            if (count++ >= MAX_LIST_ENTRIES) {
                sb.append("... truncated at ").append(MAX_LIST_ENTRIES).append(" entries\n");
                break;
            }
            if (child.isDirectory()) {
                sb.append("d ").append(child.getName()).append("/\n");
            } else {
                sb.append("f ").append(child.getName()).append(" (").append(child.length()).append(" bytes)\n");
            }
        }
        return sb.length() == 0 ? "(empty directory)" : sb.toString();
    }

    private String readFile(String path, int offset, int maxBytes) throws ToolException, IOException {
        File file = resolve(path);
        if (!file.isFile()) throw new ToolException("Not a file: " + path);
        long length = file.length();
        if (offset < 0) offset = 0;
        maxBytes = Math.max(1, Math.min(maxBytes, MAX_READ_BYTES));
        if (offset >= length && length > 0) throw new ToolException("Offset beyond end of file (size " + length + ")");
        int toRead = (int) Math.min(maxBytes, length - offset);
        byte[] data = new byte[toRead];
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(offset);
            raf.readFully(data);
        }
        if (looksBinary(data)) {
            throw new ToolException("File is binary or encrypted, not readable as text: " + path);
        }
        String text = new String(data, StandardCharsets.UTF_8);
        boolean truncated = offset + toRead < length;
        return truncated
                ? text + "\n\n[truncated: read bytes " + offset + "-" + (offset + toRead) + " of " + length + "; use offset to continue]"
                : text;
    }

    private String searchFiles(String query, String path, int maxResults) throws ToolException {
        if (query.isEmpty()) throw new ToolException("query must not be empty");
        File root = resolve(path);
        if (!root.exists()) throw new ToolException("Not found: " + path);
        maxResults = Math.max(1, Math.min(maxResults, 200));
        String needle = query.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        int[] scanned = {0};
        search(root, needle, matches, maxResults, scanned);
        if (matches.isEmpty()) return "No matches (" + scanned[0] + " files scanned).";
        StringBuilder sb = new StringBuilder();
        for (String m : matches) sb.append(m).append('\n');
        if (matches.size() >= maxResults) sb.append("... stopped at ").append(maxResults).append(" matches");
        return sb.toString();
    }

    private void search(File file, String needle, List<String> out, int max, int[] scanned) {
        if (out.size() >= max || scanned[0] >= MAX_SEARCH_FILES) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return;
            Arrays.sort(children);
            for (File child : children) search(child, needle, out, max, scanned);
            return;
        }
        if (file.length() > MAX_READ_BYTES) return;
        scanned[0]++;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            if (looksBinary(data)) return;
            String rel = relative(file);
            String[] lines = new String(data, StandardCharsets.UTF_8).split("\n", -1);
            for (int i = 0; i < lines.length && out.size() < max; i++) {
                if (lines[i].toLowerCase(Locale.ROOT).contains(needle)) {
                    String line = lines[i].trim();
                    if (line.length() > 200) line = line.substring(0, 200) + "...";
                    out.add(rel + ":" + (i + 1) + ": " + line);
                }
            }
        } catch (IOException ignored) {
        }
    }

    private String writeFile(String path, String content) throws ToolException, IOException {
        if (!writeAllowed.getAsBoolean()) {
            throw new ToolException("Write access is disabled. Enable \"Allow file writes\" in Sketchware Pro > MCP Server.");
        }
        File file = resolve(path);
        String rel = relative(file);
        String[] parts = rel.split("/");
        boolean allowed = parts.length >= 2 && parts[0].equals("data")
                && (parts[1].equals("system") || (parts.length >= 4 && parts[2].equals("files")));
        if (!allowed) {
            throw new ToolException("Writes are limited to data/<sc_id>/files/... and data/system/... (got: " + rel + ")");
        }
        if (file.isDirectory()) throw new ToolException("Path is a directory: " + rel);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_WRITE_BYTES) throw new ToolException("Content too large (max " + MAX_WRITE_BYTES + " bytes)");
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new ToolException("Cannot create directory: " + relative(parent));
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
        }
        return "Wrote " + bytes.length + " bytes to " + rel;
    }

    // ---- helpers ----

    private File resolve(String path) throws ToolException {
        try {
            String clean = path == null ? "." : path.trim().replace('\\', '/');
            while (clean.startsWith("/")) clean = clean.substring(1);
            File canonicalBase = baseDir.getCanonicalFile();
            File target = new File(canonicalBase, clean).getCanonicalFile();
            String basePath = canonicalBase.getPath();
            String targetPath = target.getPath();
            if (!targetPath.equals(basePath) && !targetPath.startsWith(basePath + File.separator)) {
                throw new ToolException("Path escapes the .sketchware directory");
            }
            return target;
        } catch (IOException e) {
            throw new ToolException("Invalid path: " + path);
        }
    }

    private String relative(File file) {
        try {
            String base = baseDir.getCanonicalPath();
            String full = file.getCanonicalPath();
            if (full.equals(base)) return ".";
            return full.substring(base.length() + 1).replace(File.separatorChar, '/');
        } catch (IOException e) {
            return file.getName();
        }
    }

    private static boolean looksBinary(byte[] data) {
        int limit = Math.min(data.length, 4096);
        for (int i = 0; i < limit; i++) {
            if (data[i] == 0) return true;
        }
        String sample = new String(data, 0, limit, StandardCharsets.UTF_8);
        int bad = 0;
        for (int i = 0; i < sample.length(); i++) {
            if (sample.charAt(i) == '\uFFFD') bad++;
        }
        return sample.length() > 0 && bad * 100 / sample.length() > 1;
    }

    private static String str(JsonObject args, String key, String def) throws ToolException {
        JsonElement el = args == null ? null : args.get(key);
        if (el == null || el.isJsonNull()) {
            if (def == null) throw new ToolException("Missing required argument: " + key);
            return def;
        }
        return el.getAsString();
    }

    private static int num(JsonObject args, String key, int def) {
        JsonElement el = args == null ? null : args.get(key);
        if (el == null || el.isJsonNull()) return def;
        try {
            return el.getAsInt();
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static JsonObject result(String text, boolean isError) {
        JsonObject content = new JsonObject();
        content.addProperty("type", "text");
        content.addProperty("text", text);
        JsonArray array = new JsonArray();
        array.add(content);
        JsonObject result = new JsonObject();
        result.add("content", array);
        result.addProperty("isError", isError);
        return result;
    }

    /** Alternating name, type, description triples. */
    private static JsonObject props(String... triples) {
        JsonObject props = new JsonObject();
        for (int i = 0; i + 2 < triples.length; i += 3) {
            JsonObject p = new JsonObject();
            p.addProperty("type", triples[i + 1]);
            p.addProperty("description", triples[i + 2]);
            props.add(triples[i], p);
        }
        return props;
    }

    private static JsonObject tool(String name, String description, JsonObject props, String... required) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", props);
        JsonArray req = new JsonArray();
        for (String r : required) req.add(r);
        schema.add("required", req);
        JsonObject tool = new JsonObject();
        tool.addProperty("name", name);
        tool.addProperty("description", description);
        tool.add("inputSchema", schema);
        return tool;
    }
}
