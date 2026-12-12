package pro.sketchware.ux;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import pro.sketchware.R;

/** Custom theme: an accent palette chosen by the person, applied on top of the app theme before a screen is built. */
public final class UiTheme {
    public static final String[] IDS = {"indigo", "ocean", "teal", "forest", "lime", "amber", "orange", "coral", "rose", "magenta", "violet", "graphite"};
    public static final String[] LABELS = {"Indigo", "Ocean", "Teal", "Forest", "Lime", "Amber", "Orange", "Coral", "Rose", "Magenta", "Violet", "Graphite"};
    public static final int[] SWATCHES = {0xFF1F2AAD, 0xFF1973B3, 0xFF14B8AA, 0xFF29A352, 0xFF71A824, 0xFFBD890F, 0xFFBD4F0F, 0xFFB32419, 0xFFAD1F53, 0xFFA32999, 0xFF6624A8, 0xFF5E656E};

    private UiTheme() {}

    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences("ux_theme", Context.MODE_PRIVATE); }

    /** Id of the chosen palette, or "" for the default Sketchware colors. */
    public static String preset(Context c) { return prefs(c).getString("preset", ""); }

    public static void setPreset(Context c, String id) { prefs(c).edit().putString("preset", id).apply(); }

    /** Pure black surfaces in dark mode. */
    public static boolean amoled(Context c) { return prefs(c).getBoolean("amoled", false); }

    public static void setAmoled(Context c, boolean v) { prefs(c).edit().putBoolean("amoled", v).apply(); }

    private static int overlay(String id) {
        switch (id) {
            case "indigo": return R.style.ThemeOverlay_Next_Indigo;
            case "ocean": return R.style.ThemeOverlay_Next_Ocean;
            case "teal": return R.style.ThemeOverlay_Next_Teal;
            case "forest": return R.style.ThemeOverlay_Next_Forest;
            case "lime": return R.style.ThemeOverlay_Next_Lime;
            case "amber": return R.style.ThemeOverlay_Next_Amber;
            case "orange": return R.style.ThemeOverlay_Next_Orange;
            case "coral": return R.style.ThemeOverlay_Next_Coral;
            case "rose": return R.style.ThemeOverlay_Next_Rose;
            case "magenta": return R.style.ThemeOverlay_Next_Magenta;
            case "violet": return R.style.ThemeOverlay_Next_Violet;
            case "graphite": return R.style.ThemeOverlay_Next_Graphite;
            default: return 0;
        }
    }

    /** Called before the screen is created, so every view picks the colors up. */
    public static void apply(Activity activity) {
        int res = overlay(preset(activity));
        if (res != 0) activity.getTheme().applyStyle(res, true);
        boolean night = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (night && amoled(activity)) activity.getTheme().applyStyle(R.style.ThemeOverlay_Next_Amoled, true);
    }
}
