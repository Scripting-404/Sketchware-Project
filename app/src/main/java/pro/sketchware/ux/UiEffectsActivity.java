package pro.sketchware.ux;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import pro.sketchware.mcp.McpUi;

/** Settings screen for animations and effects. */
public final class UiEffectsActivity extends AppCompatActivity {
    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Animations & effects");
        McpUi.text(this, content, "Choose how screens open and close across the whole app. The effect applies right away.", 14);
        McpUi.label(this, content, "SCREEN TRANSITION");
        RadioGroup group = new RadioGroup(this);
        String current = UiEffects.style(this);
        for (int i = 0; i < UiEffects.STYLE_IDS.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setText(UiEffects.STYLE_LABELS[i]);
            b.setId(1000 + i);
            b.setChecked(UiEffects.STYLE_IDS[i].equals(current));
            group.addView(b);
        }
        content.addView(group);
        TextView hint = McpUi.text(this, content, "Tap \"Try it\", then press back to see the closing effect.", 12);
        group.setOnCheckedChangeListener((g, id) -> {
            int index = id - 1000;
            if (index >= 0 && index < UiEffects.STYLE_IDS.length) UiEffects.setStyle(this, UiEffects.STYLE_IDS[index]);
            hint.setText("Saved: " + UiEffects.STYLE_LABELS[Math.max(0, index)] + ". Tap \"Try it\" to preview.");
        });
        Button tryIt = McpUi.button(this, content, "TRY IT");
        tryIt.setOnClickListener(v -> startActivity(new Intent(this, UiEffectsActivity.class)));
    }
}
