package pro.sketchware.ux;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import pro.sketchware.mcp.McpUi;

/** System language: built-in languages plus any language Google Translate supports, translated onto this phone. */
public final class LanguagePackActivity extends AppCompatActivity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView current, progressText;
    private ProgressBar bar;
    private Button stop;
    private EditText search;
    private LinearLayout list;
    private final List<TextView> rows = new ArrayList<>();
    private final List<String> rowKeys = new ArrayList<>();
    private RuntimeLanguage.Job handled;
    private boolean alive;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            update();
            ui.postDelayed(this, 400);
        }
    };

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "System language");
        McpUi.text(this, content, "Built-in languages are translated by people. Every other language is translated for the whole app by Google Translate (internet needed once), saved on this phone, and used offline afterwards. Machine translation is not perfect; dialogs and pop-ups may stay in English.", 13);
        current = McpUi.text(this, content, "", 15);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        content.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        progressText = McpUi.text(this, content, "", 12);
        stop = McpUi.button(this, content, "STOP");
        stop.setVisibility(View.GONE);
        stop.setOnClickListener(v -> {
            RuntimeLanguage.Job j = RuntimeLanguage.currentJob();
            if (j != null) j.cancel = true;
        });
        search = McpUi.edit(this, content, "Search languages");
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filter(s.toString()); }
            @Override public void afterTextChanged(Editable s) { }
        });
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        buildRows();
    }

    @Override protected void onResume() {
        super.onResume();
        alive = true;
        ui.post(tick);
    }

    @Override protected void onPause() {
        alive = false;
        ui.removeCallbacks(tick);
        super.onPause();
    }

    private String label(String code) {
        String active = RuntimeLanguage.active(this);
        String builtIn = pro.sketchware.utility.LanguageManager.getLanguage(this);
        String name = code.isEmpty() ? "System default" : LanguageCatalog.name(code);
        String tag;
        if (code.isEmpty()) tag = active.isEmpty() && builtIn.isEmpty() ? "in use" : "";
        else if (LanguageCatalog.isBuiltIn(code)) tag = active.isEmpty() && code.equals(builtIn) ? "in use" : "built-in";
        else if (code.equals(active)) tag = "in use";
        else if (RuntimeLanguage.isComplete(this, code)) tag = "on this phone";
        else if (RuntimeLanguage.started(this, code)) tag = "unfinished";
        else tag = "";
        return tag.isEmpty() ? name : name + "   •   " + tag;
    }

    private void buildRows() {
        list.removeAllViews();
        rows.clear();
        rowKeys.clear();
        addRow("");
        for (String[] l : LanguageCatalog.ALL) addRow(l[0]);
        refreshHeader();
        filter(search.getText().toString());
    }

    private void addRow(String code) {
        TextView t = new TextView(this);
        t.setText(label(code));
        t.setTextSize(15);
        t.setClickable(true);
        t.setBackground(McpUi.pill(this, false));
        t.setTextColor(McpUi.color(this, com.google.android.material.R.attr.colorOnSurface, 0xFF000000));
        int pad = McpUi.dp(this, 16);
        t.setPadding(pad, pad, pad, pad);
        t.setOnClickListener(v -> actions(code));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = McpUi.dp(this, 5);
        list.addView(t, rowParams);
        rows.add(t);
        rowKeys.add(code.isEmpty() ? "system default" : (LanguageCatalog.name(code) + " " + code).toLowerCase(Locale.ROOT));
    }

    private void refreshRows() {
        for (int i = 0; i < rows.size(); i++) {
            String code = i == 0 ? "" : LanguageCatalog.ALL[i - 1][0];
            rows.get(i).setText(label(code));
        }
        refreshHeader();
    }

    private void refreshHeader() {
        String active = RuntimeLanguage.active(this);
        String builtIn = pro.sketchware.utility.LanguageManager.getLanguage(this);
        current.setText("Now: " + (!active.isEmpty() ? LanguageCatalog.name(active) + " (machine translated)" : builtIn.isEmpty() ? "System default" : LanguageCatalog.name(builtIn)));
    }

    private void filter(String q) {
        String needle = q.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < rows.size(); i++) rows.get(i).setVisibility(needle.isEmpty() || rowKeys.get(i).contains(needle) ? View.VISIBLE : View.GONE);
    }

    private void actions(String code) {
        if (code.isEmpty() || LanguageCatalog.isBuiltIn(code)) {
            String name = code.isEmpty() ? "the system default" : LanguageCatalog.name(code);
            new AlertDialog.Builder(this).setTitle("Use " + name + "?")
                    .setMessage("The app restarts to apply it.")
                    .setPositiveButton("Use", (d, w) -> RuntimeLanguage.useBuiltIn(this, code))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        RuntimeLanguage.Job job = RuntimeLanguage.currentJob();
        if (job != null && job.running) {
            toast("A translation is already running (" + LanguageCatalog.name(job.code) + ").");
            return;
        }
        if (RuntimeLanguage.isComplete(this, code)) {
            new AlertDialog.Builder(this).setTitle(LanguageCatalog.name(code))
                    .setItems(new String[]{"Use this language", "Translate again (internet)", "Delete from this phone"}, (d, which) -> {
                        if (which == 0) RuntimeLanguage.use(this, code);
                        else if (which == 1) startJob(code, true);
                        else { RuntimeLanguage.delete(this, code); refreshRows(); }
                    }).show();
        } else {
            int count = RuntimeLanguage.englishTexts(this).size();
            new AlertDialog.Builder(this).setTitle("Translate the app to " + LanguageCatalog.name(code) + "?")
                    .setMessage("Google Translate will translate about " + count + " texts. It needs internet, takes a minute or two, and the result stays on this phone. Keep the app open until it finishes.")
                    .setPositiveButton("Translate", (d, w) -> startJob(code, false))
                    .setNegativeButton("Cancel", null).show();
        }
    }

    private void startJob(String code, boolean fresh) {
        if (fresh) RuntimeLanguage.delete(this, code);
        RuntimeLanguage.start(this, code);
        handled = null;
        update();
    }

    private void update() {
        RuntimeLanguage.Job j = RuntimeLanguage.currentJob();
        if (j == null) return;
        boolean running = j.running;
        bar.setVisibility(running || (j == handled ? false : true) ? View.VISIBLE : View.GONE);
        stop.setVisibility(running ? View.VISIBLE : View.GONE);
        int total = Math.max(1, j.total);
        bar.setProgress(j.done * 1000 / total);
        progressText.setText(LanguageCatalog.name(j.code) + ": " + j.done + " / " + j.total + "\n" + j.status);
        if (!running && j != handled) {
            handled = j;
            refreshRows();
            if (j.finished) {
                new AlertDialog.Builder(this).setTitle("Translation ready")
                        .setMessage("Use " + LanguageCatalog.name(j.code) + " now? The app restarts.")
                        .setPositiveButton("Use now", (d, w) -> RuntimeLanguage.use(this, j.code))
                        .setNegativeButton("Later", null).show();
            }
        }
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
}
