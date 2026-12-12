package pro.sketchware.mcp;

import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

/** Tiny programmatic-UI helpers shared by the relay screens. */
public final class McpUi {
    private McpUi() {}

    public static int dp(Context c, int value) {
        return (int) (value * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Sets up a toolbar + scrolling column as the activity's content and returns the column. */
    public static LinearLayout screen(AppCompatActivity activity, String title) {
        int pad = dp(activity, 16);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, 0, pad, pad);
        Toolbar toolbar = new Toolbar(activity);
        toolbar.setTitle(title);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        root.addView(toolbar);
        activity.setSupportActionBar(toolbar);
        // Must come after setSupportActionBar, which installs its own listener and would drop this one.
        toolbar.setNavigationOnClickListener(v -> activity.onBackPressed());
        ScrollView scroll = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(activity, 8), 0, dp(activity, 24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        activity.setContentView(root);
        return content;
    }

    public static TextView text(Context c, LinearLayout parent, String value, int sp) {
        TextView view = new TextView(c);
        view.setText(value);
        view.setTextSize(sp);
        view.setPadding(0, dp(c, 8), 0, dp(c, 8));
        parent.addView(view);
        return view;
    }

    public static TextView label(Context c, LinearLayout parent, String value) {
        TextView view = text(c, parent, value, 12);
        view.setTypeface(null, 1);
        view.setPadding(0, dp(c, 18), 0, dp(c, 4));
        return view;
    }

    public static EditText edit(Context c, LinearLayout parent, String hint) {
        EditText view = new EditText(c);
        view.setSingleLine(true);
        view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        view.setHint(hint);
        view.setTextSize(14);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    public static Button button(Context c, LinearLayout parent, String label) {
        Button b = new Button(c);
        b.setText(label);
        parent.addView(b);
        return b;
    }

    public static LinearLayout row(Context c, LinearLayout parent) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** Adds a button that shares the row width equally with its siblings. */
    public static Button rowButton(Context c, LinearLayout row, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setTextSize(12);
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }
}
