package pro.sketchware.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Uploads or updates the relay Worker on Cloudflare directly from the phone, no Termux needed. */
public final class McpDeployActivity extends AppCompatActivity {
    private static final String VAULT_TOKEN = "cloudflare_api_token";
    private static final String PREF_ACCOUNT = "cf_account";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private RadioButton modeUpdate, sourceApp, sourceUrl;
    private EditText targetInput, urlInput, tokenInput, accountInput;
    private CheckBox rememberBox;
    private TextView logView, resultView;
    private Button uploadButton, connectButton, copyButton;
    private LinearLayout resultRow;
    private String deployedUrl = "";
    private boolean busy;

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        LinearLayout content = McpUi.screen(this, "Deploy relay Worker");
        McpUi.text(this, content, "Upload the relay Worker to your own Cloudflare account straight from this phone. You need a Cloudflare API token (template \"Edit Cloudflare Workers\") and your Account ID, both from the Cloudflare dashboard.", 14);

        McpUi.label(this, content, "TYPE");
        RadioGroup mode = new RadioGroup(this);
        modeUpdate = new RadioButton(this);
        modeUpdate.setText("Update an existing Worker (from its website address)");
        modeUpdate.setId(View.generateViewId());
        RadioButton modeNew = new RadioButton(this);
        modeNew.setText("New Worker (choose a name)");
        modeNew.setId(View.generateViewId());
        mode.addView(modeUpdate);
        mode.addView(modeNew);
        content.addView(mode);

        targetInput = McpUi.edit(this, content, "");

        McpUi.label(this, content, "WORKER CODE FROM");
        RadioGroup source = new RadioGroup(this);
        sourceApp = new RadioButton(this);
        sourceApp.setText("This app (latest bundled code, or my customized copy)");
        sourceApp.setId(View.generateViewId());
        sourceUrl = new RadioButton(this);
        sourceUrl.setText("A website (URL of a worker.js file)");
        sourceUrl.setId(View.generateViewId());
        source.addView(sourceApp);
        source.addView(sourceUrl);
        content.addView(source);
        urlInput = McpUi.edit(this, content, "https://raw.githubusercontent.com/you/repo/main/worker.js");

        McpUi.label(this, content, "CLOUDFLARE");
        tokenInput = McpUi.edit(this, content, "API token");
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        accountInput = McpUi.edit(this, content, "Account ID");
        accountInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        rememberBox = new CheckBox(this);
        rememberBox.setText("Remember the token on this phone (encrypted)");
        content.addView(rememberBox);

        uploadButton = McpUi.button(this, content, "UPLOAD");
        logView = McpUi.text(this, content, "", 12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        resultView = McpUi.text(this, content, "", 14);
        resultView.setTextIsSelectable(true);
        resultRow = McpUi.row(this, content);
        connectButton = McpUi.rowButton(this, resultRow, "CONNECT NOW");
        copyButton = McpUi.rowButton(this, resultRow, "COPY ADDRESS");
        resultRow.setVisibility(View.GONE);

        String saved = McpRelayPrefs.workerUrl(this);
        String account = McpRelayPrefs.customText(this, PREF_ACCOUNT);
        if (account != null) accountInput.setText(account);
        String token = new McpTokenVault(this).get(VAULT_TOKEN);
        if (!token.isEmpty()) {
            tokenInput.setText(token);
            rememberBox.setChecked(true);
        }
        boolean hasWorker = saved != null && !saved.trim().isEmpty();
        modeUpdate.setChecked(hasWorker);
        modeNew.setChecked(!hasWorker);
        sourceApp.setChecked(true);
        if (hasWorker) targetInput.setText(saved);
        applyMode(hasWorker);
        applySource(false);

        mode.setOnCheckedChangeListener((g, id) -> applyMode(id == modeUpdate.getId()));
        source.setOnCheckedChangeListener((g, id) -> applySource(id == sourceUrl.getId()));
        uploadButton.setOnClickListener(v -> start());
        connectButton.setOnClickListener(v -> {
            McpRelayPrefs.setWorkerUrl(this, deployedUrl);
            McpRelayService.start(this);
            toast("Connecting...");
        });
        copyButton.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Worker address", deployedUrl));
            toast("Address copied");
        });
    }

    @Override protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    private void applyMode(boolean update) {
        targetInput.setHint(update ? "https://sketchware-mcp.your-name.workers.dev" : "New Worker name, e.g. sketchware-mcp");
    }

    private void applySource(boolean url) {
        urlInput.setVisibility(url ? View.VISIBLE : View.GONE);
    }

    private void log(String line) {
        runOnUiThread(() -> logView.append(line + "\n"));
    }

    private void setBusy(boolean value) {
        busy = value;
        runOnUiThread(() -> {
            uploadButton.setEnabled(!value);
            uploadButton.setText(value ? "WORKING..." : "UPLOAD");
        });
    }

    private void start() {
        if (busy) return;
        boolean update = modeUpdate.isChecked();
        boolean fromUrl = sourceUrl.isChecked();
        String target = targetInput.getText().toString();
        String url = urlInput.getText().toString();
        String token = tokenInput.getText().toString();
        String account = accountInput.getText().toString();
        if (token.trim().isEmpty() || account.trim().isEmpty()) {
            toast("Fill in the API token and the Account ID.");
            return;
        }
        if (fromUrl && url.trim().isEmpty()) {
            toast("Enter the website address of the worker.js file.");
            return;
        }
        logView.setText("");
        resultView.setText("");
        resultRow.setVisibility(View.GONE);
        setBusy(true);
        io.execute(() -> {
            try {
                String name = McpCloudflareDeployer.workerName(target, update);
                log(fromUrl ? "Downloading the code..." : "Reading the code from this app...");
                McpCloudflareDeployer.Code code = fromUrl ? McpCloudflareDeployer.download(url) : McpCloudflareDeployer.builtIn(this);
                runOnUiThread(() -> confirm(update, name, code, token, account));
            } catch (Exception e) {
                fail(e);
            }
        });
    }

    private void confirm(boolean update, String name, McpCloudflareDeployer.Code code, String token, String account) {
        String acc = account.trim();
        String maskedAccount = acc.length() > 8 ? acc.substring(0, 4) + "..." + acc.substring(acc.length() - 4) : acc;
        String message = (update ? "Update the existing Worker '" : "Create the new Worker '") + name + "'\n"
                + "Account: " + maskedAccount + "\n"
                + "Code: " + code.label + ", " + (code.bytes.length / 1024) + " KB, version " + code.version + "\n"
                + "SHA-256: " + code.sha256.substring(0, 16) + "...\n\n"
                + "This Worker relays AI requests to this phone and can reach your projects. Only upload code you trust.";
        new AlertDialog.Builder(this)
                .setTitle("Upload now?")
                .setMessage(message)
                .setPositiveButton("Upload", (d, w) -> io.execute(() -> run(update, name, code, token, account)))
                .setNegativeButton("Cancel", (d, w) -> setBusy(false))
                .setOnCancelListener(d -> setBusy(false))
                .show();
    }

    private void run(boolean update, String name, McpCloudflareDeployer.Code code, String token, String account) {
        try {
            McpCloudflareDeployer.Result result = McpCloudflareDeployer.deploy(token, account, name, !update, code, this::log);
            McpRelayPrefs.setCustomText(this, PREF_ACCOUNT, account.trim());
            try {
                new McpTokenVault(this).put(VAULT_TOKEN, rememberBox.isChecked() ? token.replaceAll("\\s", "") : "");
            } catch (Exception ignored) { }
            McpRelayPrefs.setWorkerUrl(this, result.url);
            deployedUrl = result.url;
            McpRelayState.log("Worker uploaded from the app: " + result.url);
            runOnUiThread(() -> {
                if (!rememberBox.isChecked()) tokenInput.setText("");
                resultView.setText((result.live ? "Done. The relay is live.\n" : "Uploaded. The test page answered HTTP " + result.testStatus + "; it can take a minute to go live.\n")
                        + "Worker address (already saved in this app):\n" + result.url + "\nConnector URL for your AI app:\n" + result.url + "/mcp");
                resultRow.setVisibility(View.VISIBLE);
            });
        } catch (Exception e) {
            fail(e);
            return;
        }
        setBusy(false);
    }

    private void fail(Exception e) {
        log("Failed: " + e.getMessage());
        setBusy(false);
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
