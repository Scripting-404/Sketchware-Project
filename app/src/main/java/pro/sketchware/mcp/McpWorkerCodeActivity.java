package pro.sketchware.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Shows the setup guide and lets the user read, copy and customise the Worker source files. */
public final class McpWorkerCodeActivity extends AppCompatActivity {
    private static final String[] FILES = {"worker.js", "wrangler.toml", "deploy_relay.yml"};
    private static final String GUIDE =
            "SETUP (about 5 minutes)\n"
            + "1. Create a free Cloudflare account at cloudflare.com.\n"
            + "2. Deploy this Worker. It uses a Durable Object, which the free plan supports.\n"
            + "   A) Directly from this app (easiest, no Termux, no GitHub): tap DEPLOY FROM THIS PHONE below, enter your Cloudflare API token and Account ID, choose Update (from the Worker address) or New (a name), pick where the code comes from (this app or a website URL) and upload.\n"
            + "   B) From your phone with GitHub Actions: keep worker.js and wrangler.toml in app/src/main/assets/mcp/ of your repository and deploy_relay.yml in .github/workflows/. In Cloudflare create an API token from the \"Edit Cloudflare Workers\" template and note your Account ID. In GitHub add repository secrets CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID, then open Actions > Deploy MCP relay > Run workflow.\n"
            + "   C) From a computer: save worker.js and wrangler.toml in one folder and run: npx wrangler deploy\n"
            + "3. Copy the Worker address (https://sketchware-mcp.<your-subdomain>.workers.dev) into MCP Client > Cloud relay and tap Save & Connect.\n"
            + "4. Tap Generate pairing code. In your AI app add a custom connector with the connector URL, and enter the code on the sign-in page.\n"
            + "5. Open the Worker address in a browser to watch live activity. It is blank while the app is offline.\n\n"
            + "Changes (create, delete, write) ask for approval on the phone unless Full Control is on.\n"
            + "If you edit the code below, tap SAVE and then DEPLOY FROM THIS PHONE: your customized copy is what gets uploaded. To reset a Worker that is paired with a lost device, delete it in Cloudflare and deploy again.";

    private final Map<String, String> drafts = new HashMap<>();
    private String current = FILES[0];
    private EditText editor;
    private TextView fileLabel;

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Worker code & setup");
        TextView guide = McpUi.text(this, content, GUIDE, 13);
        guide.setTextIsSelectable(true);

        Button deploy = McpUi.button(this, content, "DEPLOY FROM THIS PHONE (NO TERMUX)");
        deploy.setOnClickListener(v -> startActivity(new android.content.Intent(this, McpDeployActivity.class)));

        McpUi.label(this, content, "FILES");
        LinearLayout tabs = McpUi.row(this, content);
        for (String name : FILES) {
            Button b = McpUi.rowButton(this, tabs, name);
            b.setAllCaps(false);
            b.setOnClickListener(v -> switchTo(name));
        }
        fileLabel = McpUi.text(this, content, "", 13);

        editor = new EditText(this);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(11);
        editor.setHorizontallyScrolling(true);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(18);
        content.addView(editor, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = McpUi.row(this, content);
        Button copy = McpUi.rowButton(this, actions, "COPY");
        Button save = McpUi.rowButton(this, actions, "SAVE");
        Button reset = McpUi.rowButton(this, actions, "RESET");
        copy.setOnClickListener(v -> copy());
        save.setOnClickListener(v -> save());
        reset.setOnClickListener(v -> reset());
        loadInto(current);
    }

    private String defaultText(String name) {
        try (InputStream in = getAssets().open("mcp/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "// Could not load " + name + ": " + e.getMessage();
        }
    }

    private String savedText(String name) {
        String custom = McpRelayPrefs.customText(this, name);
        return custom != null ? custom : defaultText(name);
    }

    private void loadInto(String name) {
        String text = drafts.containsKey(name) ? drafts.get(name) : savedText(name);
        editor.setText(text);
        editor.setSelection(0);
        current = name;
        boolean customized = McpRelayPrefs.customText(this, name) != null;
        fileLabel.setText("Editing: " + name + (customized ? "  (customized copy)" : "  (default)"));
    }

    private void switchTo(String name) {
        drafts.put(current, editor.getText().toString());
        loadInto(name);
    }

    private void copy() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(current, editor.getText().toString()));
        toast("Copied " + current);
    }

    private void save() {
        String text = editor.getText().toString();
        drafts.remove(current);
        if (text.equals(defaultText(current))) {
            McpRelayPrefs.setCustomText(this, current, null);
        } else {
            McpRelayPrefs.setCustomText(this, current, text);
        }
        loadInto(current);
        toast("Saved " + current);
    }

    private void reset() {
        drafts.remove(current);
        McpRelayPrefs.setCustomText(this, current, null);
        loadInto(current);
        toast("Restored the default " + current);
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
