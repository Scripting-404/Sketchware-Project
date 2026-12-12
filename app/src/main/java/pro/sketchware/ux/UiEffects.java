package pro.sketchware.ux;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import pro.sketchware.R;

/** App-wide motion: screen transitions plus the interaction effects run by {@link UiEngine}. */
public final class UiEffects {
    public static final String[] STYLE_IDS = {"none", "fade", "slide", "zoom", "slide_up"};
    public static final String[] STYLE_LABELS = {"None (system default)", "Fade", "Slide", "Zoom", "Slide up"};
    private static final String PREFS = "ux_effects";

    private UiEffects() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String style(Context c) { return prefs(c).getString("style", "fade"); }
    public static void setStyle(Context c, String id) { prefs(c).edit().putString("style", id).apply(); }

    /** Press feedback: touched buttons, cards and list rows shrink slightly and spring back. */
    public static boolean press(Context c) { return prefs(c).getBoolean("press", true); }
    public static void setPress(Context c, boolean v) { prefs(c).edit().putBoolean("press", v).apply(); }

    /** List rows slide and fade in as they appear. */
    public static boolean lists(Context c) { return prefs(c).getBoolean("lists", true); }
    public static void setLists(Context c, boolean v) { prefs(c).edit().putBoolean("lists", v).apply(); }

    /** The content of a screen rises and fades in when it opens. */
    public static boolean entrance(Context c) { return prefs(c).getBoolean("entrance", true); }
    public static void setEntrance(Context c, boolean v) { prefs(c).edit().putBoolean("entrance", v).apply(); }

    /** 0 = subtle, 1 = normal, 2 = playful. */
    public static int intensity(Context c) { return Math.max(0, Math.min(2, prefs(c).getInt("intensity", 1))); }
    public static void setIntensity(Context c, int v) { prefs(c).edit().putInt("intensity", v).apply(); }

    public static float strength(Context c) {
        switch (intensity(c)) {
            case 0: return 0.6f;
            case 2: return 1.5f;
            default: return 1f;
        }
    }

    /** Registers everything once, from Application.onCreate. */
    public static void install(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity activity, Bundle state) { UiTheme.apply(activity); }
            @Override public void onActivityCreated(Activity activity, Bundle state) {
                transition(activity, true);
                UiEngine.onCreated(activity, state == null);
            }
            @Override public void onActivityResumed(Activity activity) { UiEngine.onResumed(activity); }
            @Override public void onActivityPaused(Activity activity) {
                if (activity.isFinishing()) transition(activity, false);
                UiEngine.onPaused(activity);
            }
            @Override public void onActivityDestroyed(Activity activity) { UiEngine.onDestroyed(activity); }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
        });
    }

    @SuppressWarnings("deprecation")
    private static void transition(Activity activity, boolean opening) {
        int enter;
        int exit;
        switch (style(activity)) {
            case "fade":
                enter = R.anim.fx_fade_in;
                exit = R.anim.fx_fade_out;
                break;
            case "slide":
                enter = opening ? R.anim.fx_slide_in_right : R.anim.fx_slide_in_left;
                exit = opening ? R.anim.fx_slide_out_left : R.anim.fx_slide_out_right;
                break;
            case "zoom":
                enter = opening ? R.anim.fx_zoom_in : R.anim.fx_fade_in;
                exit = opening ? R.anim.fx_fade_out : R.anim.fx_zoom_out;
                break;
            case "slide_up":
                enter = opening ? R.anim.fx_slide_up_in : R.anim.fx_hold;
                exit = opening ? R.anim.fx_hold : R.anim.fx_slide_down_out;
                break;
            default:
                return;
        }
        try {
            activity.overridePendingTransition(enter, exit);
        } catch (Exception ignored) { }
    }
}
