package pro.sketchware.mcp;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/** Modern programmatic-UI helpers shared by the Sketchware Next screens (cards, rounded fields, animated buttons). */
public final class McpUi {
    private McpUi() {}

    public static int dp(Context c, int value) {
        return (int) (value * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** A color from the current theme, so custom themes and dark mode apply everywhere. */
    public static int color(Context c, int attr, int fallback) {
        TypedValue tv = new TypedValue();
        if (c.getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.resourceId != 0) return c.getResources().getColor(tv.resourceId, c.getTheme());
            return tv.data;
        }
        return fallback;
    }

    private static int primary(Context c) { return color(c, androidx.appcompat.R.attr.colorPrimary, 0xFF3D6BFF); }
    private static int onSurface(Context c) { return color(c, com.google.android.material.R.attr.colorOnSurface, 0xFF1B1B1F); }
    private static int onSurfaceVariant(Context c) { return color(c, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666A73); }
    private static int outline(Context c) { return color(c, com.google.android.material.R.attr.colorOutlineVariant, 0x33888888); }
    private static int surface(Context c) { return color(c, com.google.android.material.R.attr.colorSurface, Color.WHITE); }
    private static int container(Context c) { return color(c, com.google.android.material.R.attr.colorSurfaceContainer, 0x14888888); }

    /** Toolbar plus a scrolling column. Children added to the returned column animate in one after another. */
    public static LinearLayout screen(AppCompatActivity activity, String title) {
        int pad = dp(activity, 16);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(surface(activity));
        Toolbar toolbar = new Toolbar(activity);
        toolbar.setTitle(title);
        toolbar.setTitleTextColor(onSurface(activity));
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        root.addView(toolbar);
        activity.setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        if (toolbar.getNavigationIcon() != null) toolbar.getNavigationIcon().setTint(onSurface(activity));
        // Must come after setSupportActionBar, which installs its own listener and would drop this one.
        toolbar.setNavigationOnClickListener(v -> activity.onBackPressed());
        ScrollView scroll = new ScrollView(activity);
        scroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, dp(activity, 8), pad, dp(activity, 32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        activity.setContentView(root);
        staggerOnFirstDraw(content);
        return content;
    }

    private static void staggerOnFirstDraw(LinearLayout content) {
        content.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                content.getViewTreeObserver().removeOnPreDrawListener(this);
                TimeInterpolator ease = new DecelerateInterpolator(1.6f);
                float shift = dp(content.getContext(), 18);
                for (int i = 0; i < content.getChildCount() && i < 14; i++) {
                    View child = content.getChildAt(i);
                    child.setAlpha(0f);
                    child.setTranslationY(shift);
                    child.animate().alpha(1f).translationY(0f).setStartDelay(i * 45L).setDuration(340).setInterpolator(ease).start();
                }
                return true;
            }
        });
    }

    public static TextView text(Context c, LinearLayout parent, String value, int sp) {
        TextView view = new TextView(c);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(onSurfaceVariant(c));
        view.setLineSpacing(0f, 1.12f);
        view.setPadding(0, dp(c, 6), 0, dp(c, 6));
        parent.addView(view);
        return view;
    }

    public static TextView label(Context c, LinearLayout parent, String value) {
        TextView view = text(c, parent, value, 12);
        view.setTypeface(null, Typeface.BOLD);
        view.setLetterSpacing(0.08f);
        view.setTextColor(primary(c));
        view.setPadding(dp(c, 4), dp(c, 20), 0, dp(c, 4));
        return view;
    }

    /** A rounded outline whose border lights up with the accent color while typing. */
    public static EditText edit(Context c, LinearLayout parent, String hint) {
        EditText view = new EditText(c);
        view.setSingleLine(true);
        view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        view.setHint(hint);
        view.setTextSize(14);
        view.setTextColor(onSurface(c));
        view.setHintTextColor(onSurfaceVariant(c) & 0x99FFFFFF);
        int pad = dp(c, 14);
        view.setPadding(pad, pad, pad, pad);
        GradientDrawable box = new GradientDrawable();
        box.setCornerRadius(dp(c, 14));
        box.setColor(Color.TRANSPARENT);
        box.setStroke(dp(c, 1), outline(c));
        view.setBackground(box);
        view.setOnFocusChangeListener((v, focused) -> {
            box.setStroke(dp(c, focused ? 2 : 1), focused ? primary(c) : outline(c));
            v.animate().scaleX(focused ? 1.01f : 1f).scaleY(focused ? 1.01f : 1f).setDuration(140).start();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 4);
        lp.bottomMargin = dp(c, 4);
        parent.addView(view, lp);
        return view;
    }

    /** Filled, rounded, full-width primary action. */
    public static Button button(Context c, LinearLayout parent, String label) {
        MaterialButton b = new MaterialButton(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextSize(14);
        b.setCornerRadius(dp(c, 16));
        b.setMinimumHeight(dp(c, 52));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 10);
        lp.bottomMargin = dp(c, 4);
        parent.addView(b, lp);
        return b;
    }

    public static LinearLayout row(Context c, LinearLayout parent) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** An outlined button that shares the row width equally with its siblings. */
    public static Button rowButton(Context c, LinearLayout row, String label) {
        MaterialButton b = new MaterialButton(c, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setCornerRadius(dp(c, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMargins(dp(c, 3), dp(c, 4), dp(c, 3), dp(c, 4));
        row.addView(b, lp);
        return b;
    }

    /** A rounded card; returns the column inside it. */
    public static LinearLayout card(Context c, LinearLayout parent) {
        MaterialCardView card = new MaterialCardView(c);
        card.setRadius(dp(c, 22));
        card.setCardElevation(0f);
        card.setCardBackgroundColor(container(c));
        card.setStrokeColor(outline(c));
        card.setStrokeWidth(dp(c, 1));
        LinearLayout inner = new LinearLayout(c);
        inner.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(c, 16);
        inner.setPadding(pad, dp(c, 10), pad, dp(c, 12));
        card.addView(inner, new ViewGroup.LayoutParams(-1, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 8);
        parent.addView(card, lp);
        return inner;
    }

    /** A tappable pill background with a ripple, for list rows. */
    public static RippleDrawable pill(Context c, boolean selected) {
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(c, 16));
        fill.setColor(selected ? (primary(c) & 0x00FFFFFF) | 0x26000000 : container(c));
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(c, 16));
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf((primary(c) & 0x00FFFFFF) | 0x33000000), fill, mask);
    }
}
