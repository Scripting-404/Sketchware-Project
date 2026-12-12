package pro.sketchware.ux;

import android.app.Activity;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.webkit.WebView;
import android.widget.AbsListView;
import android.widget.AbsSeekBar;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.view.WindowCallbackWrapper;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.textfield.TextInputLayout;
import java.util.WeakHashMap;

/**
 * Per-screen runtime layer: touch feedback on every pressable view, entrance animation for lists and screen
 * content, and replacement of on-screen text by the machine-translated system language.
 */
final class UiEngine {
    private static final class State {
        boolean fresh;
        boolean entered;
        boolean pending;
        ViewTreeObserver.OnGlobalLayoutListener layout;
        Runnable scan;
    }

    private static final WeakHashMap<Activity, State> STATES = new WeakHashMap<>();
    private static final WeakHashMap<RecyclerView, int[]> LISTS = new WeakHashMap<>();

    private UiEngine() {}

    private static State state(Activity a) {
        State s = STATES.get(a);
        if (s == null) {
            s = new State();
            STATES.put(a, s);
        }
        return s;
    }

    static void onCreated(Activity a, boolean fresh) {
        state(a).fresh = fresh;
        try {
            Window w = a.getWindow();
            Window.Callback original = w.getCallback();
            if (original != null && !(original instanceof PressCallback)) w.setCallback(new PressCallback(original, a));
            String pack = RuntimeLanguage.active(a);
            if (!pack.isEmpty() && LanguageCatalog.isRtl(pack)) w.getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        } catch (Exception ignored) { }
    }

    static void onResumed(Activity a) {
        State s = state(a);
        View decor = a.getWindow().getDecorView();
        if (s.layout == null) {
            s.scan = () -> {
                s.pending = false;
                scan(a, decor);
            };
            s.layout = () -> {
                if (!s.pending) {
                    s.pending = true;
                    decor.postDelayed(s.scan, 120);
                }
            };
        }
        ViewTreeObserver vto = decor.getViewTreeObserver();
        if (vto.isAlive()) {
            vto.removeOnGlobalLayoutListener(s.layout);
            vto.addOnGlobalLayoutListener(s.layout);
        }
        scan(a, decor);
        if (!s.entered) {
            s.entered = true;
            if (s.fresh && UiEffects.entrance(a)) enter(a);
        }
    }

    static void onPaused(Activity a) {
        State s = STATES.get(a);
        if (s == null || s.layout == null) return;
        ViewTreeObserver vto = a.getWindow().getDecorView().getViewTreeObserver();
        if (vto.isAlive()) vto.removeOnGlobalLayoutListener(s.layout);
    }

    static void onDestroyed(Activity a) { STATES.remove(a); }

    private static float dp(View v, float value) { return value * v.getResources().getDisplayMetrics().density; }

    private static void enter(Activity a) {
        View content = a.findViewById(android.R.id.content);
        if (content == null) return;
        float k = UiEffects.strength(a);
        content.setAlpha(0f);
        content.setTranslationY(dp(content, 14) * k);
        content.animate().alpha(1f).translationY(0f).setDuration((long) (320 * k)).setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    // ------------------------------------------------------------------ scanning

    private static void scan(Activity a, View root) {
        boolean translate = !RuntimeLanguage.active(a).isEmpty();
        boolean lists = UiEffects.lists(a);
        if (!translate && !lists) return;
        walk(a, root, translate, lists);
    }

    private static void walk(Activity a, View v, boolean translate, boolean lists) {
        if (lists && v instanceof RecyclerView) watch(a, (RecyclerView) v);
        if (translate) {
            if (v instanceof TextInputLayout) {
                TextInputLayout til = (TextInputLayout) v;
                CharSequence hint = til.getHint();
                if (hint != null) {
                    String t = RuntimeLanguage.translate(a, hint.toString());
                    if (t != null) til.setHint(t);
                }
            }
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                if (!(tv instanceof EditText)) {
                    CharSequence text = tv.getText();
                    if (text != null && text.length() > 1) {
                        String t = RuntimeLanguage.translate(a, text.toString());
                        if (t != null) tv.setText(t);
                    }
                }
                CharSequence hint = tv.getHint();
                if (hint != null && hint.length() > 1) {
                    String t = RuntimeLanguage.translate(a, hint.toString());
                    if (t != null) tv.setHint(t);
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(a, g.getChildAt(i), translate, lists);
        }
    }

    private static void watch(Activity a, RecyclerView rv) {
        if (LISTS.containsKey(rv)) return;
        final int[] last = {-1};
        LISTS.put(rv, last);
        rv.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override public void onChildViewAttachedToWindow(View child) {
                if (!UiEffects.lists(a)) return;
                int pos = rv.getChildAdapterPosition(child);
                if (pos < 0 || pos <= last[0]) return;
                last[0] = pos;
                float k = UiEffects.strength(a);
                child.setAlpha(0f);
                child.setTranslationY(dp(child, 18) * k);
                child.animate().alpha(1f).translationY(0f)
                        .setStartDelay((long) (Math.min(pos, 10) * 35 * k))
                        .setDuration((long) (260 * k)).setInterpolator(new DecelerateInterpolator(1.5f)).start();
            }

            @Override public void onChildViewDetachedFromWindow(View child) {
                child.animate().cancel();
                child.setAlpha(1f);
                child.setTranslationY(0f);
                int pos = rv.getChildAdapterPosition(child);
                if (pos >= 0 && pos < last[0] - 24) last[0] = pos;
            }
        });
    }

    // ------------------------------------------------------------------ press feedback

    private static final class PressCallback extends WindowCallbackWrapper {
        private final Activity activity;
        private View pressed;
        private float downX, downY;

        PressCallback(Window.Callback wrapped, Activity activity) {
            super(wrapped);
            this.activity = activity;
        }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            try {
                if (UiEffects.press(activity)) track(e);
            } catch (Exception ignored) { }
            return super.dispatchTouchEvent(e);
        }

        private void track(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    release();
                    View decor = activity.getWindow().getDecorView();
                    int maxArea = (int) (decor.getWidth() * (long) decor.getHeight() * 0.55f);
                    View target = hit(decor, (int) e.getRawX(), (int) e.getRawY(), maxArea);
                    if (target != null) {
                        pressed = target;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        float s = scaleFor(UiEffects.intensity(activity));
                        target.animate().cancel();
                        target.animate().scaleX(s).scaleY(s).setDuration(90).setInterpolator(new DecelerateInterpolator()).start();
                    }
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (pressed != null) {
                        int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
                        if (Math.abs(e.getRawX() - downX) > slop * 1.5f || Math.abs(e.getRawY() - downY) > slop * 1.5f) release();
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    release();
                    break;
                default:
                    break;
            }
        }

        private void release() {
            View v = pressed;
            pressed = null;
            if (v == null) return;
            v.animate().cancel();
            v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(new OvershootInterpolator(2.2f)).start();
        }

        private static float scaleFor(int intensity) {
            return intensity == 0 ? 0.98f : intensity == 2 ? 0.92f : 0.95f;
        }

        private static View hit(View v, int x, int y, int maxArea) {
            if (v.getVisibility() != View.VISIBLE) return null;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            if (x < loc[0] || x >= loc[0] + v.getWidth() || y < loc[1] || y >= loc[1] + v.getHeight()) return null;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = g.getChildCount() - 1; i >= 0; i--) {
                    View r = hit(g.getChildAt(i), x, y, maxArea);
                    if (r != null) return r;
                }
            }
            return eligible(v, maxArea) ? v : null;
        }

        private static boolean eligible(View v, int maxArea) {
            if (!v.isClickable() || v.getAlpha() <= 0f) return false;
            if (v instanceof EditText || v instanceof AbsSeekBar || v instanceof CompoundButton || v instanceof WebView
                    || v instanceof RecyclerView || v instanceof AbsListView || v instanceof ScrollView
                    || v instanceof HorizontalScrollView || v instanceof NestedScrollView) return false;
            return (long) v.getWidth() * v.getHeight() <= maxArea;
        }
    }
}
