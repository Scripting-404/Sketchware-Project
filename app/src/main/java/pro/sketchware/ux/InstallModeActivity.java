package pro.sketchware.ux;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import com.topjohnwu.superuser.Shell;
import pro.sketchware.mcp.McpUi;

/** Choose how built apps are installed: system installer, Shizuku, or root. */
public final class InstallModeActivity extends AppCompatActivity {
    private final String[] ids = {InstallMode.SYSTEM, InstallMode.SHIZUKU, InstallMode.ROOT};
    private final String[] titles = {"System installer", "Shizuku", "Root"};
    private final String[] descriptions = {
            "Android's own installer. Works everywhere; you confirm each install.",
            "Installs silently through Shizuku (no root). Shizuku must be running and allowed for this app.",
            "Installs silently with superuser access. Needs a rooted device."};
    private final LinearLayout[] cards = new LinearLayout[3];
    private final TextView[] status = new TextView[3];
    private Button grant;
    private String rootState = "Checking...";

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Installation mode");
        McpUi.text(this, content, "How Sketchware Next installs the app you just built. If the chosen mode is not available, the system installer is used instead.", 14);
        for (int i = 0; i < 3; i++) {
            LinearLayout card = McpUi.card(this, content);
            cards[i] = card;
            TextView title = McpUi.text(this, card, titles[i], 17);
            title.setTextColor(McpUi.color(this, com.google.android.material.R.attr.colorOnSurface, 0xFF000000));
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            McpUi.text(this, card, descriptions[i], 13);
            status[i] = McpUi.text(this, card, "", 12);
            final String id = ids[i];
            ((View) card.getParent()).setClickable(true);
            ((View) card.getParent()).setOnClickListener(v -> choose(id));
        }
        grant = McpUi.button(this, cards[1], "ALLOW SHIZUKU ACCESS");
        grant.setOnClickListener(v -> InstallMode.requestShizuku());
        refresh();
        Shell.getShell(shell -> {
            rootState = shell.isRoot() ? "Root access granted." : "No root access.";
            runOnUiThread(this::refresh);
        });
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void choose(String id) {
        InstallMode.set(this, id);
        if (InstallMode.SHIZUKU.equals(id) && InstallMode.shizukuRunning() && !InstallMode.shizukuGranted()) InstallMode.requestShizuku();
        refresh();
    }

    private void refresh() {
        String mode = InstallMode.get(this);
        boolean running = InstallMode.shizukuRunning();
        boolean granted = InstallMode.shizukuGranted();
        for (int i = 0; i < 3; i++) {
            View card = (View) cards[i].getParent();
            card.setAlpha(1f);
            ((com.google.android.material.card.MaterialCardView) card).setChecked(ids[i].equals(mode));
            ((com.google.android.material.card.MaterialCardView) card).setStrokeWidth(McpUi.dp(this, ids[i].equals(mode) ? 3 : 1));
            ((com.google.android.material.card.MaterialCardView) card).setStrokeColor(ids[i].equals(mode)
                    ? McpUi.color(this, androidx.appcompat.R.attr.colorPrimary, 0xFF3D6BFF)
                    : McpUi.color(this, com.google.android.material.R.attr.colorOutlineVariant, 0x33888888));
        }
        status[0].setText(InstallMode.SYSTEM.equals(mode) ? "Selected" : "Available");
        status[1].setText((InstallMode.SHIZUKU.equals(mode) ? "Selected. " : "") + (!running ? "Shizuku is not running. Install and start Shizuku first." : granted ? "Shizuku is ready." : "Shizuku is running; allow access for this app."));
        status[2].setText((InstallMode.ROOT.equals(mode) ? "Selected. " : "") + rootState);
        grant.setVisibility(running && !granted ? View.VISIBLE : View.GONE);
    }
}
