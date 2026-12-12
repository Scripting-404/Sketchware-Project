package pro.sketchware.ux;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import pro.sketchware.mcp.McpUi;

/** Custom theme: pick an accent palette (and pure-black dark mode) for the whole app. */
public final class CustomThemeActivity extends AppCompatActivity {
    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Custom theme");
        McpUi.text(this, content, "Pick an accent color. It is used by buttons, switches, selections and highlights across the app, in light and dark mode.", 14);

        McpUi.label(this, content, "ACCENT");
        LinearLayout card = McpUi.card(this, content);
        String current = UiTheme.preset(this);
        card.addView(swatch("Default", "", 0xFF2F8BFF, current.isEmpty()), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = null;
        for (int i = 0; i < UiTheme.IDS.length; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                card.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            View s = swatch(UiTheme.LABELS[i], UiTheme.IDS[i], UiTheme.SWATCHES[i], UiTheme.IDS[i].equals(current));
            row.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        }

        McpUi.label(this, content, "DARK MODE");
        LinearLayout dark = McpUi.card(this, content);
        CheckBox amoled = new CheckBox(this);
        amoled.setText("Pure black (AMOLED) surfaces in dark mode");
        amoled.setChecked(UiTheme.amoled(this));
        amoled.setOnCheckedChangeListener((b, v) -> {
            UiTheme.setAmoled(this, v);
            recreate();
        });
        dark.addView(amoled);

        McpUi.text(this, content, "This screen changes right away. Other screens update when they are opened again; restart to refresh everything at once. Needs Android 10 or newer.", 12);
        McpUi.button(this, content, "RESTART APP NOW").setOnClickListener(v -> restart());
    }

    private View swatch(String label, String id, int color, boolean selected) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = McpUi.dp(this, 8);
        box.setPadding(pad, pad, pad, pad);
        box.setClickable(true);
        box.setBackground(McpUi.pill(this, false));
        View dot = new View(this);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        if (selected) d.setStroke(McpUi.dp(this, 4), McpUi.color(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK));
        dot.setBackground(d);
        int size = McpUi.dp(this, 44);
        box.addView(dot, new LinearLayout.LayoutParams(size, size));
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(11);
        name.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        name.setGravity(Gravity.CENTER);
        name.setTextColor(McpUi.color(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK));
        box.addView(name, new LinearLayout.LayoutParams(-2, -2));
        box.setOnClickListener(v -> {
            UiTheme.setPreset(this, id);
            recreate();
        });
        return box;
    }

    private void restart() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(launch);
        }
        finishAffinity();
    }
}
