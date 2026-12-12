package pro.sketchware.ux;

import android.content.Context;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Google Translate lookups (internet) with every result saved on the device, so repeats work offline. */
public final class TranslateStore {
    public static final class Entry {
        public final String source, target, text, result;
        public final long time;
        Entry(String source, String target, String text, String result, long time) {
            this.source = source; this.target = target; this.text = text; this.result = result; this.time = time;
        }
    }

    public static final String[][] LANGUAGES = {
            {"af", "Afrikaans"}, {"sq", "Albanian"}, {"am", "Amharic"}, {"ar", "Arabic"}, {"hy", "Armenian"}, {"az", "Azerbaijani"},
            {"eu", "Basque"}, {"be", "Belarusian"}, {"bn", "Bengali"}, {"bs", "Bosnian"}, {"bg", "Bulgarian"}, {"ca", "Catalan"},
            {"zh-CN", "Chinese (Simplified)"}, {"zh-TW", "Chinese (Traditional)"}, {"hr", "Croatian"}, {"cs", "Czech"}, {"da", "Danish"},
            {"nl", "Dutch"}, {"en", "English"}, {"et", "Estonian"}, {"fil", "Filipino"}, {"fi", "Finnish"}, {"fr", "French"},
            {"gl", "Galician"}, {"ka", "Georgian"}, {"de", "German"}, {"el", "Greek"}, {"gu", "Gujarati"}, {"ha", "Hausa"},
            {"iw", "Hebrew"}, {"hi", "Hindi"}, {"hu", "Hungarian"}, {"is", "Icelandic"}, {"id", "Indonesian"}, {"ga", "Irish"},
            {"it", "Italian"}, {"ja", "Japanese"}, {"jw", "Javanese"}, {"kn", "Kannada"}, {"kk", "Kazakh"}, {"km", "Khmer"},
            {"ko", "Korean"}, {"ku", "Kurdish"}, {"ky", "Kyrgyz"}, {"lo", "Lao"}, {"lv", "Latvian"}, {"lt", "Lithuanian"},
            {"mk", "Macedonian"}, {"ms", "Malay"}, {"ml", "Malayalam"}, {"mt", "Maltese"}, {"mr", "Marathi"}, {"mn", "Mongolian"},
            {"my", "Myanmar (Burmese)"}, {"ne", "Nepali"}, {"no", "Norwegian"}, {"ps", "Pashto"}, {"fa", "Persian"}, {"pl", "Polish"},
            {"pt", "Portuguese"}, {"pa", "Punjabi"}, {"ro", "Romanian"}, {"ru", "Russian"}, {"sr", "Serbian"}, {"si", "Sinhala"},
            {"sk", "Slovak"}, {"sl", "Slovenian"}, {"so", "Somali"}, {"es", "Spanish"}, {"su", "Sundanese"}, {"sw", "Swahili"},
            {"sv", "Swedish"}, {"tg", "Tajik"}, {"ta", "Tamil"}, {"te", "Telugu"}, {"th", "Thai"}, {"tr", "Turkish"},
            {"uk", "Ukrainian"}, {"ur", "Urdu"}, {"uz", "Uzbek"}, {"vi", "Vietnamese"}, {"cy", "Welsh"}, {"yi", "Yiddish"},
            {"yo", "Yoruba"}, {"zu", "Zulu"}};

    private static final int MAX_ENTRIES = 2000;
    private static final int MAX_CHARS = 4000;
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build();

    private TranslateStore() {}

    private static File file(Context c) { return new File(c.getFilesDir(), "translations.json"); }

    private static String key(String target, String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(target).append('|');
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return target + "|" + text.hashCode();
        }
    }

    private static synchronized JsonObject load(Context c) {
        try {
            File f = file(c);
            if (f.isFile()) return JsonParser.parseString(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception ignored) { }
        return new JsonObject();
    }

    private static synchronized void save(Context c, JsonObject all) throws IOException {
        Files.write(file(c).toPath(), all.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The saved translation, or null when this text was never translated into that language on this device. */
    public static synchronized Entry cached(Context c, String target, String text) {
        JsonElement e = load(c).get(key(target, text));
        if (e == null || !e.isJsonObject()) return null;
        JsonObject o = e.getAsJsonObject();
        return new Entry(o.get("src").getAsString(), target, text, o.get("out").getAsString(), o.get("t").getAsLong());
    }

    /** Translates with Google Translate (needs internet) and saves the result on the device. */
    public static Entry translate(Context c, String target, String text) throws IOException {
        String clean = text.trim();
        if (clean.isEmpty()) throw new IOException("Type something to translate.");
        if (clean.length() > MAX_CHARS) throw new IOException("The text is longer than " + MAX_CHARS + " characters.");
        Entry hit = cached(c, target, clean);
        if (hit != null) return hit;
        HttpUrl url = HttpUrl.parse("https://translate.googleapis.com/translate_a/single").newBuilder()
                .addQueryParameter("client", "gtx").addQueryParameter("sl", "auto").addQueryParameter("tl", target)
                .addQueryParameter("dt", "t").addQueryParameter("q", clean).build();
        try (Response r = HTTP.newCall(new Request.Builder().url(url).build()).execute()) {
            if (!r.isSuccessful()) throw new IOException("Google Translate answered HTTP " + r.code() + ".");
            ResponseBody body = r.body();
            String json = body == null ? "" : body.string();
            JsonArray root = JsonParser.parseString(json).getAsJsonArray();
            StringBuilder out = new StringBuilder();
            for (JsonElement seg : root.get(0).getAsJsonArray()) {
                if (seg.isJsonArray() && seg.getAsJsonArray().size() > 0 && !seg.getAsJsonArray().get(0).isJsonNull()) out.append(seg.getAsJsonArray().get(0).getAsString());
            }
            String detected = root.size() > 2 && !root.get(2).isJsonNull() ? root.get(2).getAsString() : "auto";
            if (out.length() == 0) throw new IOException("Google Translate returned no text.");
            long now = System.currentTimeMillis();
            synchronized (TranslateStore.class) {
                JsonObject all = load(c);
                JsonObject o = new JsonObject();
                o.addProperty("src", detected);
                o.addProperty("text", clean);
                o.addProperty("tl", target);
                o.addProperty("out", out.toString());
                o.addProperty("t", now);
                all.add(key(target, clean), o);
                if (all.size() > MAX_ENTRIES) trim(all);
                save(c, all);
            }
            return new Entry(detected, target, clean, out.toString(), now);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Could not read Google's answer.");
        }
    }

    private static void trim(JsonObject all) {
        List<String> keys = new ArrayList<>(all.keySet());
        Collections.sort(keys, Comparator.comparingLong(k -> all.getAsJsonObject(k).get("t").getAsLong()));
        for (int i = 0; i < keys.size() - MAX_ENTRIES; i++) all.remove(keys.get(i));
    }

    public static synchronized List<Entry> history(Context c, int limit) {
        List<Entry> list = new ArrayList<>();
        for (String k : load(c).keySet()) {
            try {
                JsonObject o = load(c).getAsJsonObject(k);
                list.add(new Entry(o.get("src").getAsString(), o.get("tl").getAsString(), o.get("text").getAsString(), o.get("out").getAsString(), o.get("t").getAsLong()));
            } catch (Exception ignored) { }
        }
        Collections.sort(list, (a, b) -> Long.compare(b.time, a.time));
        return list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
    }

    public static synchronized void clear(Context c) { file(c).delete(); }
}
