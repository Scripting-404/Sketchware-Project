package pro.sketchware.ux;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import pro.sketchware.R;

/** App-wide screen transition effects, chosen in "Animations & effects". */
public final class UiEffects {
    public static final String[] STYLE_IDS = {"none", "fade", "slide", "zoom", "slide_up"};
    public static final String[] STYLE_LABELS = {"None (system default)", "Fade", "Slide", "Zoom", "Slide up"};
    private static final String PREFS = "ux_effects";
    private static final String KEY_STYLE = "style";

    private UiEffects() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String style(Context c) { return prefs(c).getString(KEY_STYLE, "none"); }

    public static void setStyle(Context c, String id) { prefs(c).edit().putString(KEY_STYLE, id).apply(); }

    /** Registers the lifecycle hook once, from Application.onCreate. */
    public static void install(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle state) { apply(activity, true); }
            @Override public void onActivityPaused(Activity activity) { if (activity.isFinishing()) apply(activity, false); }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityResumed(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    @SuppressWarnings("deprecation")
    private static void apply(Activity activity, boolean opening) {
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
        } catch (Exception ignored) {
            // A transition is decoration; never let it break a screen.
        }
    }
}
