package pro.sketchware.ux;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import pro.sketchware.mcp.McpUi;

/** Google Translate needs internet; everything translated is saved on the device and reused offline. */
public final class TranslatorActivity extends AppCompatActivity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private EditText input;
    private Spinner language;
    private TextView output, status;
    private Button translate;

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Translator");
        McpUi.text(this, content, "Translate text with Google Translate. It needs internet the first time; every result is saved on this phone and shown again without internet.", 13);
        McpUi.label(this, content, "TRANSLATE TO");
        language = new Spinner(this);
        List<String> names = new ArrayList<>();
        int english = 0;
        for (int i = 0; i < TranslateStore.LANGUAGES.length; i++) {
            names.add(TranslateStore.LANGUAGES[i][1] + " (" + TranslateStore.LANGUAGES[i][0] + ")");
            if ("en".equals(TranslateStore.LANGUAGES[i][0])) english = i;
        }
        language.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        language.setSelection(english);
        content.addView(language);
        McpUi.label(this, content, "TEXT");
        input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(4);
        input.setGravity(Gravity.TOP | Gravity.START);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        translate = McpUi.button(this, content, "TRANSLATE");
        status = McpUi.text(this, content, "", 12);
        output = McpUi.text(this, content, "", 16);
        output.setTextIsSelectable(true);
        LinearLayout row = McpUi.row(this, content);
        Button copy = McpUi.rowButton(this, row, "COPY");
        Button history = McpUi.rowButton(this, row, "SAVED");
        Button clear = McpUi.rowButton(this, row, "CLEAR SAVED");
        translate.setOnClickListener(v -> run());
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("translation", output.getText()));
            toast("Copied");
        });
        history.setOnClickListener(v -> showHistory());
        clear.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Clear saved translations?")
                .setMessage("They will need internet again.")
                .setPositiveButton("Clear", (d, w) -> { TranslateStore.clear(this); toast("Cleared"); })
                .setNegativeButton("Cancel", null).show());
    }

    @Override protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    private void run() {
        String text = input.getText().toString();
        String target = TranslateStore.LANGUAGES[language.getSelectedItemPosition()][0];
        translate.setEnabled(false);
        status.setText("Translating...");
        io.execute(() -> {
            try {
                boolean saved = TranslateStore.cached(this, target, text.trim()) != null;
                TranslateStore.Entry e = TranslateStore.translate(this, target, text);
                runOnUiThread(() -> {
                    output.setText(e.result);
                    status.setText((saved ? "From this phone (works offline)" : "From Google Translate, now saved on this phone") + ". Detected language: " + e.source);
                    translate.setEnabled(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    status.setText(e.getMessage() + " (Not saved before, so internet is needed.)");
                    translate.setEnabled(true);
                });
            }
        });
    }

    private void showHistory() {
        List<TranslateStore.Entry> list = TranslateStore.history(this, 50);
        if (list.isEmpty()) {
            toast("Nothing saved yet");
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < labels.length; i++) {
            TranslateStore.Entry e = list.get(i);
            String t = e.text.length() > 40 ? e.text.substring(0, 40) + "..." : e.text;
            labels[i] = e.target + ": " + t;
        }
        new AlertDialog.Builder(this).setTitle("Saved translations").setItems(labels, (d, which) -> {
            TranslateStore.Entry e = list.get(which);
            input.setText(e.text);
            output.setText(e.result);
            status.setText("From this phone (works offline).");
            for (int i = 0; i < TranslateStore.LANGUAGES.length; i++) if (TranslateStore.LANGUAGES[i][0].equals(e.target)) language.setSelection(i);
        }).show();
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
}
