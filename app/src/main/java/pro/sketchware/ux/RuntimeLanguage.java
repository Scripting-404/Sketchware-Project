package pro.sketchware.ux;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import pro.sketchware.utility.LanguageManager;

/**
 * Machine-translated system language. The app's own English strings are translated once with Google Translate
 * (internet needed), saved on the device, and then shown in place of the English text on every screen.
 */
public final class RuntimeLanguage {
    private static final String PREFS = "ux_langpack";
    private static final Pattern SPECIFIER = Pattern.compile("%(?:(\\d+)\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[sdfxXcob%]");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build();

    private static List<String> english;
    private static String loadedCode = "";
    private static Map<String, String> dictionary = new HashMap<>();
    private static List<Template> templates = new ArrayList<>();
    private static final Set<String> MISSES = new HashSet<>();

    private RuntimeLanguage() {}

    private static final class Template {
        final Pattern pattern;
        final String translated;
        Template(Pattern pattern, String translated) { this.pattern = pattern; this.translated = translated; }
    }

    // ------------------------------------------------------------------ state

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** Code of the machine-translated language in use, or "" when a built-in language is used. */
    public static String active(Context c) { return prefs(c).getString("active", ""); }

    public static boolean isComplete(Context c, String code) { return prefs(c).getBoolean("done_" + code, false) && packFile(c, code).isFile(); }

    public static boolean started(Context c, String code) { return packFile(c, code).isFile(); }

    private static File packFile(Context c, String code) { return new File(c.getFilesDir(), "langpack_" + code + ".json"); }

    public static void use(Context c, String code) {
        prefs(c).edit().putString("active", code).apply();
        load(c, code);
        // The app text is looked up in English, so the app itself must run in English underneath.
        LanguageManager.setLanguageAndRestart(c.getApplicationContext(), LanguageManager.LANGUAGE_ENGLISH);
    }

    public static void useBuiltIn(Context c, String code) {
        prefs(c).edit().putString("active", "").apply();
        LanguageManager.setLanguageAndRestart(c.getApplicationContext(), code);
    }

    public static void delete(Context c, String code) {
        if (code.equals(active(c))) prefs(c).edit().putString("active", "").apply();
        prefs(c).edit().remove("done_" + code).apply();
        packFile(c, code).delete();
        synchronized (RuntimeLanguage.class) { if (code.equals(loadedCode)) { loadedCode = ""; dictionary = new HashMap<>(); templates = new ArrayList<>(); } }
    }

    // ------------------------------------------------------------------ lookup used by the view scanner

    private static synchronized void load(Context c, String code) {
        if (code.equals(loadedCode)) return;
        dictionary = new HashMap<>();
        templates = new ArrayList<>();
        MISSES.clear();
        loadedCode = code;
        if (code.isEmpty()) return;
        try {
            JsonObject o = JsonParser.parseString(new String(Files.readAllBytes(packFile(c, code).toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, com.google.gson.JsonElement> e : o.entrySet()) {
                String src = e.getKey();
                String dst = e.getValue().getAsString();
                dictionary.put(src, dst);
                if (src.indexOf('%') >= 0 && SPECIFIER.matcher(src).find()) {
                    Template t = template(src, dst);
                    if (t != null) templates.add(t);
                }
            }
        } catch (Exception ignored) { }
    }

    private static Template template(String src, String dst) {
        try {
            StringBuilder re = new StringBuilder("^");
            Matcher m = SPECIFIER.matcher(src);
            int last = 0;
            while (m.find()) {
                re.append(Pattern.quote(src.substring(last, m.start())));
                re.append("%".equals(m.group().substring(m.group().length() - 1)) && m.group().length() == 2 ? Pattern.quote("%") : "(.*?)");
                last = m.end();
            }
            re.append(Pattern.quote(src.substring(last))).append('$');
            return new Template(Pattern.compile(re.toString(), Pattern.DOTALL), dst);
        } catch (Exception e) {
            return null;
        }
    }

    /** The translation for text currently shown on screen, or null when there is none. */
    public static String translate(Context c, String shown) {
        String code = active(c);
        if (code.isEmpty() || shown == null) return null;
        String text = shown.trim();
        if (text.length() < 2 || text.length() > 600) return null;
        synchronized (RuntimeLanguage.class) {
            load(c, code);
            String hit = dictionary.get(text);
            if (hit != null) return hit.equals(shown) ? null : hit;
            if (MISSES.contains(text)) return null;
            if (text.length() < 300) {
                for (Template t : templates) {
                    Matcher m = t.pattern.matcher(text);
                    if (m.matches()) {
                        String out = fill(t.translated, m);
                        if (out != null) return out;
                    }
                }
            }
            if (MISSES.size() > 4000) MISSES.clear();
            MISSES.add(text);
            return null;
        }
    }

    private static String fill(String translated, Matcher values) {
        Matcher s = SPECIFIER.matcher(translated);
        StringBuffer out = new StringBuffer();
        int sequential = 0;
        while (s.find()) {
            String spec = s.group();
            String rep;
            if (spec.length() == 2 && spec.charAt(1) == '%') {
                rep = "%";
            } else {
                int index = s.group(1) != null ? Integer.parseInt(s.group(1)) : ++sequential;
                if (index < 1 || index > values.groupCount()) return null;
                rep = values.group(index);
            }
            s.appendReplacement(out, Matcher.quoteReplacement(rep == null ? "" : rep));
        }
        s.appendTail(out);
        return out.toString();
    }

    // ------------------------------------------------------------------ source strings

    /** Every user-visible English string of the app. */
    public static synchronized List<String> englishTexts(Context c) {
        if (english != null) return english;
        Configuration cfg = new Configuration(c.getResources().getConfiguration());
        cfg.setLocale(Locale.ENGLISH);
        Resources res = c.createConfigurationContext(cfg).getResources();
        Set<String> out = new LinkedHashSet<>();
        for (Field f : pro.sketchware.R.string.class.getFields()) {
            try {
                String s = res.getString(f.getInt(null)).trim();
                if (s.length() < 2 || s.indexOf('<') >= 0 || !hasLetter(s)) continue;
                out.add(s);
            } catch (Exception ignored) { }
        }
        english = new ArrayList<>(out);
        return english;
    }

    private static boolean hasLetter(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) return true;
        return false;
    }

    // ------------------------------------------------------------------ translation job

    public static final class Job {
        public volatile int done;
        public volatile int total;
        public volatile String status = "";
        public volatile boolean running;
        public volatile boolean finished;
        public volatile boolean failed;
        public volatile boolean cancel;
        public final String code;
        Job(String code) { this.code = code; }
    }

    private static Job job;

    public static synchronized Job currentJob() { return job; }

    public static synchronized Job start(Context context, String code) {
        if (job != null && job.running) return job;
        Context app = context.getApplicationContext();
        Job j = new Job(code);
        j.running = true;
        job = j;
        Thread t = new Thread(() -> run(app, j), "lang-pack-" + code);
        t.setDaemon(true);
        t.start();
        return j;
    }

    private static void run(Context app, Job j) {
        try {
            List<String> all = englishTexts(app);
            JsonObject pack = new JsonObject();
            File file = packFile(app, j.code);
            if (file.isFile()) {
                try { pack = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject(); } catch (Exception ignored) { }
            }
            List<String> todo = new ArrayList<>();
            for (String s : all) if (!pack.has(s)) todo.add(s);
            j.total = all.size();
            j.done = all.size() - todo.size();
            j.status = "Translating " + todo.size() + " texts...";
            List<String> batch = new ArrayList<>();
            int chars = 0;
            for (int i = 0; i < todo.size() && !j.cancel; i++) {
                String s = todo.get(i);
                if (s.indexOf('\n') >= 0) {
                    translateAndStore(j, pack, Collections.singletonList(s));
                    save(file, pack);
                    continue;
                }
                batch.add(s);
                chars += s.length();
                if (batch.size() >= 20 || chars > 2400 || i == todo.size() - 1) {
                    translateAndStore(j, pack, batch);
                    save(file, pack);
                    batch = new ArrayList<>();
                    chars = 0;
                    Thread.sleep(250);
                }
            }
            if (!batch.isEmpty() && !j.cancel) { translateAndStore(j, pack, batch); save(file, pack); }
            if (j.cancel) {
                j.status = "Stopped. Progress is saved; start again to continue.";
            } else {
                prefs(app).edit().putBoolean("done_" + j.code, true).apply();
                j.status = "Finished.";
                j.finished = true;
            }
        } catch (Exception e) {
            j.failed = true;
            j.status = "Stopped: " + e.getMessage() + " Progress is saved; start again to continue.";
        } finally {
            j.running = false;
        }
    }

    private static void save(File f, JsonObject pack) throws IOException {
        Files.write(f.toPath(), pack.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void translateAndStore(Job j, JsonObject pack, List<String> lines) throws Exception {
        List<String> out = translateLines(j.code, lines);
        for (int i = 0; i < lines.size(); i++) {
            String src = lines.get(i);
            String dst = out.get(i);
            if (dst != null && !dst.trim().isEmpty() && sameSpecifiers(src, dst)) pack.addProperty(src, dst.trim());
            else pack.addProperty(src, src);
            j.done++;
        }
    }

    private static boolean sameSpecifiers(String a, String b) {
        return specifiers(a).equals(specifiers(b));
    }

    private static List<String> specifiers(String s) {
        List<String> l = new ArrayList<>();
        Matcher m = SPECIFIER.matcher(s);
        while (m.find()) l.add(m.group().replace(" ", ""));
        Collections.sort(l);
        return l;
    }

    /** Translates lines in one request when Google keeps the line structure, otherwise in smaller pieces. */
    private static List<String> translateLines(String code, List<String> lines) throws Exception {
        if (lines.size() == 1) {
            String r = request(code, lines.get(0));
            List<String> one = new ArrayList<>();
            one.add(r);
            return one;
        }
        String joined = String.join("\n", lines);
        String result = request(code, joined);
        if (result.endsWith("\n")) result = result.substring(0, result.length() - 1);
        String[] parts = result.split("\n", -1);
        if (parts.length == lines.size()) return new ArrayList<>(java.util.Arrays.asList(parts));
        int mid = lines.size() / 2;
        List<String> left = translateLines(code, new ArrayList<>(lines.subList(0, mid)));
        List<String> right = translateLines(code, new ArrayList<>(lines.subList(mid, lines.size())));
        left.addAll(right);
        return left;
    }

    private static String request(String code, String text) throws Exception {
        HttpUrl url = HttpUrl.parse("https://translate.googleapis.com/translate_a/single").newBuilder()
                .addQueryParameter("client", "gtx").addQueryParameter("sl", "en").addQueryParameter("tl", code)
                .addQueryParameter("dt", "t").build();
        IOException last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try (Response r = HTTP.newCall(new Request.Builder().url(url).post(new FormBody.Builder().add("q", text).build()).build()).execute()) {
                if (r.code() == 429 || r.code() == 503) {
                    last = new IOException("Google asked to slow down (HTTP " + r.code() + ").");
                    Thread.sleep(8000L * (attempt + 1));
                    continue;
                }
                if (!r.isSuccessful()) throw new IOException("Google Translate answered HTTP " + r.code() + ".");
                ResponseBody body = r.body();
                com.google.gson.JsonArray root = JsonParser.parseString(body == null ? "[]" : body.string()).getAsJsonArray();
                StringBuilder sb = new StringBuilder();
                for (com.google.gson.JsonElement seg : root.get(0).getAsJsonArray()) {
                    if (seg.isJsonArray() && seg.getAsJsonArray().size() > 0 && !seg.getAsJsonArray().get(0).isJsonNull()) sb.append(seg.getAsJsonArray().get(0).getAsString());
                }
                return sb.toString();
            } catch (IOException e) {
                last = e;
                Thread.sleep(2000);
            }
        }
        throw last != null ? last : new IOException("No answer from Google Translate.");
    }
}
