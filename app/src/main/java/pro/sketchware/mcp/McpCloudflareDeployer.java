package pro.sketchware.mcp;

import android.content.Context;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Uploads the relay Worker to Cloudflare straight from the phone (what deploy_relay.sh does in Termux). */
final class McpCloudflareDeployer {
    private static final String API = "https://api.cloudflare.com/client/v4";
    private static final int MAX_CODE_BYTES = 1500000;
    private static final Pattern NAME = Pattern.compile("^[a-z0-9]([a-z0-9-]{0,52}[a-z0-9])?$");
    private static final Pattern VERSION = Pattern.compile("const VERSION = \"([^\"]+)\"");
    private static final String META_WITH_MIGRATION = "{\"main_module\":\"worker.js\",\"compatibility_date\":\"2025-01-01\","
            + "\"bindings\":[{\"type\":\"durable_object_namespace\",\"name\":\"HUB\",\"class_name\":\"Hub\"}],"
            + "\"migrations\":{\"new_tag\":\"v1\",\"new_sqlite_classes\":[\"Hub\"]}}";
    private static final String META_NO_MIGRATION = "{\"main_module\":\"worker.js\",\"compatibility_date\":\"2025-01-01\","
            + "\"bindings\":[{\"type\":\"durable_object_namespace\",\"name\":\"HUB\",\"class_name\":\"Hub\"}]}";

    interface Progress { void step(String text); }

    static final class Code {
        final byte[] bytes;
        final String label;
        final String version;
        final String sha256;

        Code(byte[] bytes, String label) {
            this.bytes = bytes;
            this.label = label;
            Matcher m = VERSION.matcher(new String(bytes, StandardCharsets.UTF_8));
            this.version = m.find() ? m.group(1) : "unknown";
            this.sha256 = sha256(bytes);
        }
    }

    static final class Result {
        String url = "";
        boolean live;
        int testStatus;
    }

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build();

    private McpCloudflareDeployer() {}

    // ------------------------------------------------------------------ code sources

    /** The customized copy saved in the app, or the version bundled with the app. */
    static Code builtIn(Context context) throws IOException {
        String custom = McpRelayPrefs.customText(context, "worker.js");
        if (custom != null) return check(new Code(custom.getBytes(StandardCharsets.UTF_8), "customized copy in this app"));
        try (InputStream in = context.getAssets().open("mcp/worker.js")) {
            return check(new Code(readAll(in, MAX_CODE_BYTES), "version bundled with this app"));
        }
    }

    /** Downloads Worker code from a website. Only https; GitHub "blob" pages are turned into raw links. */
    static Code download(String rawUrl) throws IOException {
        String url = rawUrl.trim();
        Matcher gh = Pattern.compile("^https://github\\.com/([^/]+)/([^/]+)/blob/(.+)$").matcher(url);
        if (gh.matches()) url = "https://raw.githubusercontent.com/" + gh.group(1) + "/" + gh.group(2) + "/" + gh.group(3);
        if (!url.startsWith("https://")) throw new IOException("The website address must start with https://");
        Request request = new Request.Builder().url(url).header("Accept", "text/plain, application/javascript, */*").build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IOException("The website answered HTTP " + response.code() + ".");
            ResponseBody body = response.body();
            if (body == null) throw new IOException("The website sent an empty answer.");
            byte[] bytes = readAll(body.byteStream(), MAX_CODE_BYTES);
            String host = response.request().url().host();
            return check(new Code(bytes, "website " + host));
        }
    }

    private static Code check(Code code) throws IOException {
        String text = new String(code.bytes, StandardCharsets.UTF_8);
        if (code.bytes.length < 2000 || !text.contains("export default") || !text.contains("class Hub")) {
            throw new IOException("This does not look like the relay Worker (it must contain 'export default' and a 'Hub' class). Nothing was uploaded.");
        }
        return code;
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > max) throw new IOException("The code is larger than " + (max / 1024) + " KB.");
        }
        return out.toByteArray();
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ naming

    /** Worker name from what the person typed: a workers.dev address (update) or a plain name. */
    static String workerName(String input, boolean update) throws IOException {
        String s = input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) throw new IOException(update ? "Enter the Worker address or name to update." : "Enter a name for the new Worker.");
        String name = s;
        if (update && (s.contains("://") || s.contains("."))) {
            String host;
            try {
                host = URI.create(s.contains("://") ? s : "https://" + s).getHost();
            } catch (Exception e) {
                host = null;
            }
            if (host == null || !host.endsWith(".workers.dev") || host.split("\\.").length < 4) {
                throw new IOException("Use the Worker's workers.dev address (name.account.workers.dev) or just its name.");
            }
            name = host.split("\\.")[0];
        }
        if (!NAME.matcher(name).matches()) throw new IOException("A Worker name uses lowercase letters, digits and hyphens only (max 54).");
        return name;
    }

    // ------------------------------------------------------------------ Cloudflare API

    private static String errorText(String body) {
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            JsonElement errors = o.get("errors");
            if (errors != null && errors.isJsonArray() && errors.getAsJsonArray().size() > 0) {
                StringBuilder sb = new StringBuilder();
                for (JsonElement e : errors.getAsJsonArray()) {
                    if (!e.isJsonObject()) continue;
                    JsonObject eo = e.getAsJsonObject();
                    if (sb.length() > 0) sb.append("; ");
                    if (eo.has("code")) sb.append('[').append(eo.get("code").getAsString()).append("] ");
                    if (eo.has("message")) sb.append(eo.get("message").getAsString());
                }
                if (sb.length() > 0) return sb.toString();
            }
        } catch (Exception ignored) { }
        String t = body == null ? "" : body.trim();
        return t.length() > 500 ? t.substring(0, 500) : t;
    }

    private static boolean success(String body) {
        try {
            JsonElement s = JsonParser.parseString(body).getAsJsonObject().get("success");
            return s != null && s.getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private static String call(Request request) throws IOException {
        try (Response response = HTTP.newCall(request).execute()) {
            ResponseBody body = response.body();
            return body == null ? "" : body.string();
        }
    }

    private static Request.Builder authed(String token, String path) {
        return new Request.Builder().url(API + path).header("Authorization", "Bearer " + token);
    }

    private static String upload(String token, String account, String name, String meta, byte[] code) throws IOException {
        MultipartBody body = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("metadata", null, RequestBody.create(meta, MediaType.parse("application/json")))
                .addFormDataPart("worker.js", "worker.js", RequestBody.create(code, MediaType.parse("application/javascript+module")))
                .build();
        return call(authed(token, "/accounts/" + account + "/workers/scripts/" + name).put(body).build());
    }

    /** Runs the whole upload. createNew refuses to touch an existing Worker; update refuses to invent one. */
    static Result deploy(String tokenRaw, String accountRaw, String name, boolean createNew, Code code, Progress progress) throws IOException {
        String token = tokenRaw.replaceAll("\\s", "");
        String account = accountRaw.replaceAll("\\s", "");
        if (token.isEmpty() || account.isEmpty()) throw new IOException("The API token and the Account ID are both required.");
        if (!account.matches("^[A-Za-z0-9]{8,64}$")) throw new IOException("The Account ID looks wrong (it is a 32-character code from the Cloudflare dashboard).");

        progress.step("1/4 Checking token and account...");
        String list = call(authed(token, "/accounts/" + account + "/workers/scripts").get().build());
        if (!success(list)) throw new IOException("Token or Account ID rejected: " + errorText(list));
        Set<String> existing = new HashSet<>();
        try {
            JsonArray arr = JsonParser.parseString(list).getAsJsonObject().getAsJsonArray("result");
            if (arr != null) for (JsonElement e : arr) if (e.isJsonObject() && e.getAsJsonObject().has("id")) existing.add(e.getAsJsonObject().get("id").getAsString());
        } catch (Exception ignored) { }
        boolean exists = existing.contains(name);
        if (createNew && exists) throw new IOException("A Worker named '" + name + "' already exists in this account. Choose Update, or use another name.");
        if (!createNew && !exists) throw new IOException("There is no Worker named '" + name + "' in this account. Check the address, or choose New.");

        progress.step("2/4 Uploading Worker '" + name + "' (" + (code.bytes.length / 1024) + " KB, version " + code.version + ")...");
        String first = createNew ? META_WITH_MIGRATION : META_NO_MIGRATION;
        String second = createNew ? META_NO_MIGRATION : META_WITH_MIGRATION;
        String out = upload(token, account, name, first, code.bytes);
        if (!success(out) && errorText(out).toLowerCase(Locale.ROOT).contains("migration")) {
            progress.step("   (adjusting the Durable Object migration and retrying)");
            out = upload(token, account, name, second, code.bytes);
        }
        if (!success(out)) throw new IOException("Upload failed: " + errorText(out));

        progress.step("3/4 Turning on the workers.dev address...");
        RequestBody on = RequestBody.create("{\"enabled\":true,\"previews_enabled\":false}", MediaType.parse("application/json"));
        String sub = call(authed(token, "/accounts/" + account + "/workers/scripts/" + name + "/subdomain").post(on).build());
        if (!success(sub)) progress.step("   Could not enable workers.dev automatically (" + errorText(sub) + "). In the dashboard: Worker > Settings > Domains & Routes > workers.dev > Enable.");

        String subBody = call(authed(token, "/accounts/" + account + "/workers/subdomain").get().build());
        String subdomain = "";
        try {
            JsonObject r = JsonParser.parseString(subBody).getAsJsonObject().getAsJsonObject("result");
            if (r != null && r.has("subdomain")) subdomain = r.get("subdomain").getAsString();
        } catch (Exception ignored) { }
        if (subdomain.isEmpty()) throw new IOException("Uploaded, but this account has no workers.dev subdomain yet. Open Workers & Pages in the Cloudflare dashboard once, then update again.");

        Result result = new Result();
        result.url = "https://" + name + "." + subdomain + ".workers.dev";
        progress.step("4/4 Testing " + result.url + " ...");
        for (int i = 0; i < 6 && !result.live; i++) {
            try {
                try (Response r = HTTP.newCall(new Request.Builder().url(result.url + "/").build()).execute()) {
                    result.testStatus = r.code();
                    result.live = r.code() == 200;
                }
            } catch (IOException ignored) { }
            if (!result.live && i < 5) {
                try { Thread.sleep(5000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        return result;
    }
}
