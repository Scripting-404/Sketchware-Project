package pro.sketchware.ux;

import android.content.Intent;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import pro.sketchware.mcp.McpUi;

/** Settings for how the whole app moves. */
public final class UiEffectsActivity extends AppCompatActivity {
    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Animations & effects");
        McpUi.text(this, content, "Motion for every interaction in the app. Changes apply immediately; try pressing the options on this screen.", 14);

        McpUi.label(this, content, "INTERACTIONS");
        LinearLayout inter = McpUi.card(this, content);
        inter.addView(toggle("Press effect: buttons, cards and rows shrink when touched and spring back", UiEffects.press(this), UiEffects::setPress));
        inter.addView(toggle("List animation: rows slide and fade in as they appear", UiEffects.lists(this), UiEffects::setLists));
        inter.addView(toggle("Screen entrance: content rises in when a screen opens", UiEffects.entrance(this), UiEffects::setEntrance));

        McpUi.label(this, content, "INTENSITY");
        LinearLayout intensityCard = McpUi.card(this, content);
        RadioGroup intensity = new RadioGroup(this);
        String[] names = {"Subtle", "Normal", "Playful"};
        for (int i = 0; i < names.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setText(names[i]);
            b.setId(2000 + i);
            b.setChecked(UiEffects.intensity(this) == i);
            intensity.addView(b);
        }
        intensity.setOnCheckedChangeListener((g, id) -> UiEffects.setIntensity(this, id - 2000));
        intensityCard.addView(intensity);

        McpUi.label(this, content, "SCREEN TRANSITION");
        LinearLayout transitionCard = McpUi.card(this, content);
        RadioGroup group = new RadioGroup(this);
        String current = UiEffects.style(this);
        for (int i = 0; i < UiEffects.STYLE_IDS.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setText(UiEffects.STYLE_LABELS[i]);
            b.setId(1000 + i);
            b.setChecked(UiEffects.STYLE_IDS[i].equals(current));
            group.addView(b);
        }
        group.setOnCheckedChangeListener((g, id) -> {
            int index = id - 1000;
            if (index >= 0 && index < UiEffects.STYLE_IDS.length) UiEffects.setStyle(this, UiEffects.STYLE_IDS[index]);
        });
        transitionCard.addView(group);
        McpUi.button(this, content, "TRY THE TRANSITION").setOnClickListener(v -> startActivity(new Intent(this, UiEffectsActivity.class)));
    }

    private interface Setter { void set(android.content.Context c, boolean value); }

    private CheckBox toggle(String text, boolean checked, Setter setter) {
        CheckBox box = new CheckBox(this);
        box.setText(text);
        box.setChecked(checked);
        box.setOnCheckedChangeListener((b, value) -> setter.set(this, value));
        return box;
    }
}
