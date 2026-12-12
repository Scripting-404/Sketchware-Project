package pro.sketchware.ux;

/** Languages offered for the system language. Google Translate codes; four are translated by hand inside the app. */
public final class LanguageCatalog {
    /** {code, English name, native name}. */
    public static final String[][] ALL = {
            {"af", "Afrikaans", "Afrikaans"}, {"sq", "Albanian", "Shqip"}, {"am", "Amharic", "አማርኛ"}, {"ar", "Arabic", "العربية"},
            {"hy", "Armenian", "Հայերեն"}, {"az", "Azerbaijani", "Azərbaycanca"}, {"eu", "Basque", "Euskara"}, {"be", "Belarusian", "Беларуская"},
            {"bn", "Bengali", "বাংলা"}, {"bs", "Bosnian", "Bosanski"}, {"bg", "Bulgarian", "Български"}, {"ca", "Catalan", "Català"},
            {"zh-CN", "Chinese (Simplified)", "简体中文"}, {"zh-TW", "Chinese (Traditional)", "繁體中文"}, {"hr", "Croatian", "Hrvatski"},
            {"cs", "Czech", "Čeština"}, {"da", "Danish", "Dansk"}, {"nl", "Dutch", "Nederlands"}, {"en", "English", "English"},
            {"et", "Estonian", "Eesti"}, {"tl", "Filipino", "Filipino"}, {"fi", "Finnish", "Suomi"}, {"fr", "French", "Français"},
            {"gl", "Galician", "Galego"}, {"ka", "Georgian", "ქართული"}, {"de", "German", "Deutsch"}, {"el", "Greek", "Ελληνικά"},
            {"gu", "Gujarati", "ગુજરાતી"}, {"ha", "Hausa", "Hausa"}, {"iw", "Hebrew", "עברית"}, {"hi", "Hindi", "हिन्दी"},
            {"hu", "Hungarian", "Magyar"}, {"is", "Icelandic", "Íslenska"}, {"id", "Indonesian", "Bahasa Indonesia"}, {"ga", "Irish", "Gaeilge"},
            {"it", "Italian", "Italiano"}, {"ja", "Japanese", "日本語"}, {"jw", "Javanese", "Basa Jawa"}, {"kn", "Kannada", "ಕನ್ನಡ"},
            {"kk", "Kazakh", "Қазақша"}, {"km", "Khmer", "ខ្មែរ"}, {"ko", "Korean", "한국어"}, {"ku", "Kurdish", "Kurdî"},
            {"ky", "Kyrgyz", "Кыргызча"}, {"lo", "Lao", "ລາວ"}, {"lv", "Latvian", "Latviešu"}, {"lt", "Lithuanian", "Lietuvių"},
            {"mk", "Macedonian", "Македонски"}, {"ms", "Malay", "Bahasa Melayu"}, {"ml", "Malayalam", "മലയാളം"}, {"mt", "Maltese", "Malti"},
            {"mr", "Marathi", "मराठी"}, {"mn", "Mongolian", "Монгол"}, {"my", "Myanmar (Burmese)", "မြန်မာ"}, {"ne", "Nepali", "नेपाली"},
            {"no", "Norwegian", "Norsk"}, {"ps", "Pashto", "پښتو"}, {"fa", "Persian", "فارسی"}, {"pl", "Polish", "Polski"},
            {"pt", "Portuguese", "Português"}, {"pa", "Punjabi", "ਪੰਜਾਬੀ"}, {"ro", "Romanian", "Română"}, {"ru", "Russian", "Русский"},
            {"sr", "Serbian", "Српски"}, {"si", "Sinhala", "සිංහල"}, {"sk", "Slovak", "Slovenčina"}, {"sl", "Slovenian", "Slovenščina"},
            {"so", "Somali", "Soomaali"}, {"es", "Spanish", "Español"}, {"su", "Sundanese", "Basa Sunda"}, {"sw", "Swahili", "Kiswahili"},
            {"sv", "Swedish", "Svenska"}, {"tg", "Tajik", "Тоҷикӣ"}, {"ta", "Tamil", "தமிழ்"}, {"te", "Telugu", "తెలుగు"},
            {"th", "Thai", "ไทย"}, {"tr", "Turkish", "Türkçe"}, {"uk", "Ukrainian", "Українська"}, {"ur", "Urdu", "اردو"},
            {"uz", "Uzbek", "Oʻzbekcha"}, {"vi", "Vietnamese", "Tiếng Việt"}, {"cy", "Welsh", "Cymraeg"}, {"yi", "Yiddish", "ייִדיש"},
            {"yo", "Yoruba", "Yorùbá"}, {"zu", "Zulu", "isiZulu"}};

    /** Languages whose strings ship with the app. */
    public static final String[] BUILT_IN = {"en", "tr", "fa", "ps"};

    private LanguageCatalog() {}

    public static boolean isBuiltIn(String code) {
        for (String c : BUILT_IN) if (c.equals(code)) return true;
        return false;
    }

    public static boolean isRtl(String code) {
        switch (code) {
            case "ar": case "fa": case "iw": case "ur": case "ps": case "yi": case "ku": return true;
            default: return false;
        }
    }

    public static String name(String code) {
        for (String[] l : ALL) if (l[0].equals(code)) return l[1] + " (" + l[2] + ")";
        return code;
    }
}
