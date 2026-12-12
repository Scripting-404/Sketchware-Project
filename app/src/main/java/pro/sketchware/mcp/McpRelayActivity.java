package pro.sketchware.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Settings and status screen for the cloud relay (Cloudflare Worker). */
public final class McpRelayActivity extends AppCompatActivity {
    private final Handler tick = new Handler(Looper.getMainLooper());
    private final Map<Integer, AlertDialog> dialogs = new HashMap<>();
    private final Runnable refresher = this::refresh;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            tick.postDelayed(this, 1000);
        }
    };
    private final McpApproval.Listener approvalListener = new McpApproval.Listener() {
        @Override public void onRequest(McpApproval.Request request) { runOnUiThread(() -> showApproval(request)); }
        @Override public void onResolved(int id) {
            runOnUiThread(() -> {
                AlertDialog d = dialogs.remove(id);
                if (d != null && d.isShowing()) d.dismiss();
            });
        }
    };

    private EditText workerInput;
    private TextView statusView, urlView, codeView, logView;
    private CheckBox fullControlBox;
    private boolean ignoreCheck;

    @Override protected void onResume() {
        super.onResume();
        McpFocus.followIfRecent(this);
    }

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        buildUi();
        workerInput.setText(McpRelayPrefs.workerUrl(this));
        ignoreCheck = true;
        fullControlBox.setChecked(McpRelayPrefs.fullControl(this));
        ignoreCheck = false;
    }

    @Override protected void onStart() {
        super.onStart();
        McpRelayState.addListener(refresher);
        McpApproval.setListener(approvalListener);
        for (McpApproval.Request r : McpApproval.snapshot()) showApproval(r);
        tick.post(ticker);
    }

    @Override protected void onStop() {
        tick.removeCallbacks(ticker);
        McpRelayState.removeListener(refresher);
        McpApproval.setListener(null);
        for (AlertDialog d : dialogs.values()) if (d.isShowing()) d.dismiss();
        dialogs.clear();
        super.onStop();
    }

    private void buildUi() {
        LinearLayout content = McpUi.screen(this, "Cloud relay");

        McpUi.text(this, content, "Let AI assistants (Claude, Gemini, ChatGPT, Cursor and others) work with your Sketchware projects through your own Cloudflare Worker. This app connects OUT to the Worker; nothing is opened on your phone.", 14);

        McpUi.label(this, content, "WORKER ADDRESS");
        workerInput = McpUi.edit(this, content, "https://sketchware-mcp.your-name.workers.dev");
        LinearLayout connectRow = McpUi.row(this, content);
        Button connect = McpUi.rowButton(this, connectRow, "SAVE & CONNECT");
        Button disconnect = McpUi.rowButton(this, connectRow, "DISCONNECT");
        connect.setOnClickListener(v -> connect());
        disconnect.setOnClickListener(v -> McpRelayService.stop(this));
        statusView = McpUi.text(this, content, "Status: Disconnected", 14);
        statusView.setTextIsSelectable(true);
        Button guide = McpUi.button(this, content, "SETUP GUIDE & WORKER CODE");
        guide.setOnClickListener(v -> startActivity(new Intent(this, McpWorkerCodeActivity.class)));
        Button deployBtn = McpUi.button(this, content, "DEPLOY / UPDATE WORKER FROM THIS PHONE");
        deployBtn.setOnClickListener(v -> startActivity(new Intent(this, McpDeployActivity.class)));

        McpUi.label(this, content, "ADD A CONNECTOR");
        Button gen = McpUi.button(this, content, "GENERATE PAIRING CODE");
        gen.setOnClickListener(v -> {
            if (!McpRelayService.requestPairingCode()) toast("Connect to the relay first.");
        });
        codeView = McpUi.text(this, content, "No active code.", 22);
        codeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeView.setTextIsSelectable(true);
        urlView = McpUi.text(this, content, "", 13);
        urlView.setTextIsSelectable(true);
        LinearLayout copyRow = McpUi.row(this, content);
        Button copyUrl = McpUi.rowButton(this, copyRow, "COPY CONNECTOR URL");
        Button copyAuth = McpUi.rowButton(this, copyRow, "COPY TOKEN PAGE URL");
        copyUrl.setOnClickListener(v -> copyBase("/mcp", "Connector URL copied"));
        copyAuth.setOnClickListener(v -> copyBase("/authorize", "Token page URL copied"));
        McpUi.text(this, content, "In your AI app add a custom connector with the connector URL. When the sign-in page opens, type the pairing code. Gemini asks for a Client ID and secret: enter any text. Clients that cannot use sign-in can use the token page instead.", 12);

        McpUi.label(this, content, "WATCH THE AI WORK");
        CheckBox followBox = new CheckBox(this);
        followBox.setText("Take me to what the AI is editing when I open this screen");
        followBox.setChecked(McpRelayPrefs.followAi(this));
        followBox.setOnCheckedChangeListener((button, checked) -> McpRelayPrefs.setFollowAi(this, checked));
        content.addView(followBox);
        CheckBox openBox = new CheckBox(this);
        openBox.setText("Open that screen by itself while the AI works (needs 'Display over other apps')");
        openBox.setChecked(McpRelayPrefs.autoOpen(this));
        openBox.setOnCheckedChangeListener((button, checked) -> McpRelayPrefs.setAutoOpen(this, checked));
        content.addView(openBox);
        McpUi.text(this, content, "A notification \"AI is working\" is always posted; tap it to jump to the code, blocks, permissions or build screen the AI is using.", 12);

        McpUi.label(this, content, "SAFETY");
        fullControlBox = new CheckBox(this);
        fullControlBox.setText("Full Control: approve all changes automatically");
        fullControlBox.setOnCheckedChangeListener((button, checked) -> {
            if (ignoreCheck) return;
            if (!checked) {
                McpRelayPrefs.setFullControl(this, false);
                return;
            }
            ignoreCheck = true;
            fullControlBox.setChecked(false);
            ignoreCheck = false;
            new AlertDialog.Builder(this)
                    .setTitle("Turn on Full Control?")
                    .setMessage("Connectors will be able to create and delete projects and write files without asking you. Only use this while you are watching.")
                    .setPositiveButton("Turn on", (d, w) -> {
                        McpRelayPrefs.setFullControl(this, true);
                        ignoreCheck = true;
                        fullControlBox.setChecked(true);
                        ignoreCheck = false;
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });
        content.addView(fullControlBox);
        McpUi.text(this, content, "Off (recommended): every create, delete and write shows Allow / Deny on this phone. Installing an APK always needs your tap in the Android installer.", 12);
        Button revoke = McpUi.button(this, content, "REVOKE ALL CONNECTOR ACCESS");
        revoke.setOnClickListener(v -> confirm("Revoke access?", "All connected AI apps will be signed out.", () -> {
            if (!McpRelayService.revokeAllAccess()) toast("Connect to the relay first.");
        }));
        Button forget = McpUi.button(this, content, "FORGET THIS RELAY");
        forget.setOnClickListener(v -> confirm("Forget this relay?", "The Worker stops trusting this phone and all connector access is removed. You can pair again later.", this::forgetRelay));

        McpUi.label(this, content, "ACTIVITY");
        logView = McpUi.text(this, content, "", 12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        McpUi.text(this, content, "The Worker address itself also shows a plain-text activity list while this app is connected, and a blank page when it is not.", 12);
    }

    private void connect() {
        String base = McpRelayPrefs.normalizeBase(workerInput.getText().toString());
        if (base == null) {
            toast("Enter a valid https:// Worker address.");
            return;
        }
        McpRelayPrefs.setWorkerUrl(this, base);
        workerInput.setText(base);
        McpRelayService.start(this);
    }

    private void forgetRelay() {
        if (McpRelayService.unclaim()) {
            toast("Relay reset.");
        } else {
            McpRelayService.stop(this);
            McpRelayPrefs.forgetDeviceKey(this);
            McpRelayState.log("Local pairing data cleared (the Worker was offline, so it still remembers this phone).");
            toast("Local pairing data cleared.");
        }
    }

    private String currentBase() {
        String typed = McpRelayPrefs.normalizeBase(workerInput.getText().toString());
        return typed != null ? typed : McpRelayPrefs.normalizeBase(McpRelayPrefs.workerUrl(this));
    }

    private void copyBase(String suffix, String message) {
        String base = currentBase();
        if (base == null) {
            toast("Enter the Worker address first.");
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Sketchware MCP", base + suffix));
        toast(message);
    }

    private void refresh() {
        statusView.setText("Status: " + McpRelayState.status);
        String base = currentBase();
        urlView.setText(base == null
                ? "Connector URL appears here after you enter the Worker address."
                : "Connector URL:\n" + base + "/mcp\n\nToken page (no sign-in clients):\n" + base + "/authorize");
        long left = McpRelayState.pairingExpiresAt - System.currentTimeMillis();
        String code = McpRelayState.pairingCode;
        if (!code.isEmpty() && left > 0) {
            String spaced = code.length() == 8 ? code.substring(0, 4) + " " + code.substring(4) : code;
            codeView.setText(String.format(Locale.US, "%s   (%d:%02d)", spaced, left / 60000, (left / 1000) % 60));
        } else {
            codeView.setText("No active code.");
        }
        logView.setText(McpRelayState.logText());
    }

    private void showApproval(McpApproval.Request r) {
        if (isFinishing() || dialogs.containsKey(r.id)) return;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("AI connector request: " + r.title)
                .setMessage(r.detail)
                .setCancelable(false)
                .setPositiveButton("Allow", (d, w) -> McpApproval.resolve(getApplicationContext(), r.id, true))
                .setNegativeButton("Deny", (d, w) -> McpApproval.resolve(getApplicationContext(), r.id, false))
                .create();
        dialogs.put(r.id, dialog);
        dialog.show();
    }

    private void confirm(String title, String message, Runnable onYes) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Continue", (d, w) -> onYes.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
