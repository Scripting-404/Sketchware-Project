package pro.sketchware.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public class McpServerActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean updating;

    private Switch serverSwitch;
    private Switch lanSwitch;
    private Switch writeSwitch;
    private Switch permanentSwitch;
    private Button regenerateButton;
    private TextView clientIdView;
    private TextView clientSecretView;
    private EditText portInput;
    private TextView statusView;
    private TextView urlView;
    private TextView tokenView;
    private TextView configView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("MCP Server");
        setContentView(buildUi());
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private View buildUi() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = text("MCP Server", 22, true);
        root.addView(title);
        root.addView(text("Lets AI clients inspect your Sketchware Pro projects over the Model Context Protocol. "
                + "Requests require the access token below.", 14, false));

        statusView = text("", 15, true);
        statusView.setPadding(0, pad, 0, pad / 2);
        root.addView(statusView);

        serverSwitch = new Switch(this);
        serverSwitch.setText("Run MCP server");
        serverSwitch.setOnCheckedChangeListener(this::onServerToggled);
        root.addView(serverSwitch);

        lanSwitch = new Switch(this);
        lanSwitch.setText("Allow access from other devices (LAN)");
        lanSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (updating) return;
            McpPrefs.setLanEnabled(this, checked);
            restartIfRunning();
        });
        root.addView(lanSwitch);

        writeSwitch = new Switch(this);
        writeSwitch.setText("Allow file writes (custom files only)");
        writeSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (updating) return;
            McpPrefs.setWriteAllowed(this, checked);
            refresh();
        });
        root.addView(writeSwitch);

        permanentSwitch = new Switch(this);
        permanentSwitch.setText("Permanent device-bound credentials");
        permanentSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (updating) return;
            McpPrefs.setPermanentToken(this, checked);
            restartIfRunning();
            refresh();
        });
        root.addView(permanentSwitch);

        root.addView(label("Port"));
        portInput = new EditText(this);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setSingleLine(true);
        root.addView(portInput);
        Button savePort = new Button(this);
        savePort.setText("Save port");
        savePort.setOnClickListener(v -> savePort());
        root.addView(savePort);

        root.addView(label("Endpoint URL"));
        urlView = text("", 14, false);
        urlView.setTextIsSelectable(true);
        root.addView(urlView);

        root.addView(label("Access token"));
        tokenView = text("", 14, false);
        tokenView.setTextIsSelectable(true);
        root.addView(tokenView);

        LinearLayout tokenButtons = new LinearLayout(this);
        tokenButtons.setOrientation(LinearLayout.HORIZONTAL);
        Button copyToken = new Button(this);
        copyToken.setText("Copy token");
        copyToken.setOnClickListener(v -> copy("MCP token", McpPrefs.getToken(this)));
        Button regenerate = new Button(this);
        regenerateButton = regenerate;
        regenerate.setText("Regenerate");
        regenerate.setOnClickListener(v -> {
            McpPrefs.regenerateToken(this);
            restartIfRunning();
            refresh();
        });
        tokenButtons.addView(copyToken);
        tokenButtons.addView(regenerate);
        root.addView(tokenButtons);

        root.addView(label("OAuth Client ID (Gemini, ChatGPT, etc.)"));
        clientIdView = text("", 14, false);
        clientIdView.setTextIsSelectable(true);
        root.addView(clientIdView);
        Button copyClientId = new Button(this);
        copyClientId.setText("Copy Client ID");
        copyClientId.setOnClickListener(v -> copy("MCP client id", McpPrefs.getClientId(this)));
        root.addView(copyClientId);

        root.addView(label("OAuth Client Secret"));
        clientSecretView = text("", 14, false);
        clientSecretView.setTextIsSelectable(true);
        root.addView(clientSecretView);
        Button copyClientSecret = new Button(this);
        copyClientSecret.setText("Copy Client Secret");
        copyClientSecret.setOnClickListener(v -> copy("MCP client secret", McpPrefs.getClientSecret(this)));
        root.addView(copyClientSecret);

        root.addView(text("Cloud clients (Gemini, Claude.ai, ChatGPT) need a public HTTPS URL. Expose this port with a tunnel "
                + "(e.g. cloudflared tunnel --url http://127.0.0.1:PORT) and enter https://<tunnel-host>/mcp as the server URL. "
                + "When the authorize page opens, enter the access token above.", 12, false));

        root.addView(label("Client configuration"));
        configView = text("", 12, false);
        configView.setTypeface(android.graphics.Typeface.MONOSPACE);
        configView.setTextIsSelectable(true);
        root.addView(configView);
        Button copyConfig = new Button(this);
        copyConfig.setText("Copy configuration");
        copyConfig.setOnClickListener(v -> copy("MCP config", configView.getText().toString()));
        root.addView(copyConfig);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root);
        return scroll;
    }

    private void onServerToggled(CompoundButton button, boolean checked) {
        if (updating) return;
        if (checked) {
            if (!savePort()) {
                refresh();
                return;
            }
            ContextCompat.startForegroundService(this, new Intent(this, McpServerService.class));
        } else {
            stopService(new Intent(this, McpServerService.class));
        }
        refreshSoon();
    }

    private boolean savePort() {
        int port;
        try {
            port = Integer.parseInt(portInput.getText().toString().trim());
        } catch (NumberFormatException e) {
            port = -1;
        }
        if (port < 1024 || port > 65535) {
            Toast.makeText(this, "Port must be between 1024 and 65535", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (port != McpPrefs.getPort(this)) {
            McpPrefs.setPort(this, port);
            restartIfRunning();
        }
        refresh();
        return true;
    }

    private void restartIfRunning() {
        if (!McpServerService.isRunning()) return;
        stopService(new Intent(this, McpServerService.class));
        handler.postDelayed(() ->
                ContextCompat.startForegroundService(this, new Intent(this, McpServerService.class)), 400);
        refreshSoon();
    }

    private void refreshSoon() {
        for (int delay : new int[]{300, 800, 1600}) {
            handler.postDelayed(this::refresh, delay);
        }
    }

    private void refresh() {
        updating = true;
        boolean running = McpServerService.isRunning();
        int port = McpPrefs.getPort(this);
        boolean lan = McpPrefs.isLanEnabled(this);
        String token = McpPrefs.getToken(this);

        serverSwitch.setChecked(running);
        lanSwitch.setChecked(lan);
        writeSwitch.setChecked(McpPrefs.isWriteAllowed(this));
        if (!portInput.hasFocus()) portInput.setText(String.valueOf(port));

        String error = McpServerService.getLastError();
        if (running) {
            statusView.setText("Status: running");
        } else if (error != null) {
            statusView.setText("Status: stopped (" + error + ")");
        } else {
            statusView.setText("Status: stopped");
        }

        String host = lan ? lanAddress() : "127.0.0.1";
        String url = "http://" + host + ":" + port + "/mcp";
        urlView.setText(url);
        tokenView.setText(token);
        boolean permanent = McpPrefs.isPermanentToken(this);
        permanentSwitch.setChecked(permanent);
        regenerateButton.setEnabled(!permanent);
        clientIdView.setText(McpPrefs.getClientId(this));
        clientSecretView.setText(McpPrefs.getClientSecret(this));
        configView.setText("{\n  \"mcpServers\": {\n    \"sketchware-pro\": {\n      \"type\": \"http\",\n"
                + "      \"url\": \"" + url + "\",\n      \"headers\": {\n        \"Authorization\": \"Bearer "
                + token + "\"\n      }\n    }\n  }\n}");
        updating = false;
    }

    private static String lanAddress() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "<device-ip>";
    }

    private void copy(String label, String value) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView label(String s) {
        TextView tv = text(s, 13, true);
        tv.setPadding(0, dp(16), 0, dp(4));
        return tv;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setGravity(Gravity.START);
        if (bold) tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        return tv;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
