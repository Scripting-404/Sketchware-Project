package pro.sketchware.mcp;

import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Simple in-app MCP server manager and tool runner. */
public final class McpClientActivity extends AppCompatActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private EditText endpointInput, tokenInput, argumentsInput;
    private LinearLayout toolsContainer;
    private TextView statusView, serverInfoView, localServerInfoView;
    private McpHttpClient client;
    private String selectedTool;
    private android.content.SharedPreferences prefs;
    private McpTokenVault tokenVault;

    @Override public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("mcp_client_config", MODE_PRIVATE);
        tokenVault = new McpTokenVault(this);
        buildUi();
        endpointInput.setText(prefs.getString("endpoint", ""));
        tokenInput.setText(tokenVault.get("bearer"));
        setStatus("Belum terhubung. Tambahkan URL MCP Streamable HTTP.");
    }

    private void buildUi() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, 0, pad, pad);
        Toolbar toolbar = new Toolbar(this); toolbar.setTitle("MCP Client");
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish()); root.addView(toolbar);
        setSupportActionBar(toolbar);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(0, dp(8), 0, dp(24));
        scroll.addView(content); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        Button relay = button("OPEN CLOUD RELAY (CLOUDFLARE WORKER)"); content.addView(relay);
        relay.setOnClickListener(v -> startActivity(new android.content.Intent(this, McpRelayActivity.class)));

        addLabel(content, "SERVER CONNECTION");
        endpointInput = edit(content, "https://server.example.com/mcp", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        tokenInput = edit(content, "Bearer token (opsional)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Button connect = button("CONNECT & LOAD TOOLS"); content.addView(connect);
        connect.setOnClickListener(v -> connectServer());
        serverInfoView = addText(content, "Transport: Streamable HTTP · JSON-RPC 2.0\nRemote client: HTTPS disarankan; HTTP hanya untuk loopback.");
        addLabel(content, "EMBEDDED MCP SERVER (THIS DEVICE)");
        Button startLocal = button("START LOCAL MCP SERVER"); content.addView(startLocal);
        startLocal.setOnClickListener(v -> startLocalServer());
        Button stopLocal = button("STOP LOCAL MCP SERVER"); content.addView(stopLocal);
        stopLocal.setOnClickListener(v -> { McpRuntimeService.stop(this); setLocalServerInfo("Server dihentikan."); });
        localServerInfoView = addText(content, "Server belum aktif. Endpoint lokal: http://127.0.0.1:8765/mcp");
        Button copyLocal = button("COPY MCP CONNECTION DETAILS"); content.addView(copyLocal);
        copyLocal.setOnClickListener(v -> copyLocalServerDetails());
        setStatusView(content);
        addLabel(content, "AVAILABLE TOOLS");
        toolsContainer = new LinearLayout(this); toolsContainer.setOrientation(LinearLayout.VERTICAL); content.addView(toolsContainer);
        addLabel(content, "TOOL ARGUMENTS (JSON)");
        argumentsInput = edit(content, "{}", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        argumentsInput.setMinLines(4); argumentsInput.setGravity(Gravity.TOP | Gravity.START);
        Button run = button("RUN SELECTED TOOL"); content.addView(run); run.setOnClickListener(v -> runSelectedTool());
        addLabel(content, "RESPONSE / LOG");
        TextView foot = addText(content, "Keamanan: token disimpan terenkripsi memakai Android Keystore. Jangan masukkan token ke server yang tidak dipercaya. Tool MCP dapat menjalankan aksi pada sistem server; periksa nama dan deskripsi tool sebelum menjalankannya.");
        foot.setTextSize(12);
        setContentView(root);
    }

    private void startLocalServer() {
        try {
            String token = tokenVault.get(McpRuntimeService.TOKEN_KEY);
            if (token.isEmpty()) {
                token = McpDeviceIdentity.newBearerToken();
                tokenVault.put(McpRuntimeService.TOKEN_KEY, token);
            }
            McpRuntimeService.start(this);
            setLocalServerInfo("Status: meminta Android menjalankan Foreground Service\nEndpoint: http://127.0.0.1:8765/mcp\nTransport: MCP Streamable HTTP (POST)\nInstallation ID: "
                    + McpDeviceIdentity.installationId(this) + "\nClient ID: " + McpDeviceIdentity.clientId(this)
                    + "\nBearer token: " + token + "\n\nCatatan: endpoint hanya dapat dijangkau dari perangkat ini. Untuk Claude/Gemini cloud, gunakan relay HTTPS yang diamankan.");
            setStatus("Local MCP Server diminta aktif. Periksa notifikasi Android.");
        } catch (Exception e) { setStatus("Gagal menyiapkan server lokal: " + e.getMessage()); }
    }

    private void setLocalServerInfo(String value) {
        if (localServerInfoView != null) localServerInfoView.setText(value);
    }

    private void copyLocalServerDetails() {
        String token = tokenVault.get(McpRuntimeService.TOKEN_KEY);
        if (token.isEmpty()) { setStatus("Mulai server lokal terlebih dahulu."); return; }
        String details = "URL=http://127.0.0.1:8765/mcp\nCLIENT_ID=" + McpDeviceIdentity.clientId(this)
                + "\nINSTALLATION_ID=" + McpDeviceIdentity.installationId(this) + "\nAUTHORIZATION=Bearer " + token;
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MCP connection details", details));
        setStatus("Detail koneksi disalin. Jaga bearer token agar tidak dibagikan.");
    }

    private void setStatusView(LinearLayout parent) {
        statusView = addText(parent, "Status: idle");
        statusView.setTextIsSelectable(true);
    }
    private TextView addText(LinearLayout parent, String text) {
        TextView view = new TextView(this); view.setText(text); view.setTextSize(14); view.setPadding(0, dp(8), 0, dp(8)); parent.addView(view); return view;
    }
    private void addLabel(LinearLayout parent, String text) {
        TextView view = addText(parent, text); view.setTextSize(12); view.setTypeface(null, 1); view.setPadding(0, dp(18), 0, dp(4));
    }
    private EditText edit(LinearLayout parent, String hint, int type) {
        EditText view = new EditText(this); view.setSingleLine(type != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        view.setInputType(type); view.setHint(hint); view.setTextSize(14); parent.addView(view, new LinearLayout.LayoutParams(-1, -2)); return view;
    }
    private Button button(String label) {
        Button b = new Button(this); b.setText(label); return b;
    }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private void setStatus(String message) { runOnUiThread(() -> statusView.setText("Status: " + message)); }

    private void connectServer() {
        String endpoint = endpointInput.getText().toString().trim();
        String token = tokenInput.getText().toString().trim();
        if (endpoint.isEmpty()) { endpointInput.setError("URL server wajib diisi"); return; }
        setStatus("Menghubungkan dan melakukan initialize…");
        worker.execute(() -> {
            try {
                McpHttpClient candidate = new McpHttpClient(endpoint, token);
                JsonObject init = candidate.initialize();
                JsonArray tools = candidate.listTools();
                client = candidate;
                prefs.edit().putString("endpoint", endpoint).apply();
                try { tokenVault.put("bearer", token); }
                catch (Exception e) { throw new IllegalStateException("Gagal menyimpan token terenkripsi", e); }
                runOnUiThread(() -> {
                    serverInfoView.setText("Server: " + endpoint + "\nServer info: " + init.get("serverInfo") + "\nProtocol: " + init.get("protocolVersion"));
                    renderTools(tools);
                    setStatus("Terhubung. " + tools.size() + " tool ditemukan.");
                });
            } catch (Exception e) { setStatus("Gagal: " + e.getMessage()); }
        });
    }

    private void renderTools(JsonArray tools) {
        toolsContainer.removeAllViews(); selectedTool = null;
        if (tools.size() == 0) { addText(toolsContainer, "Server tidak mengumumkan tools."); return; }
        for (JsonElement element : tools) {
            if (!element.isJsonObject()) continue;
            JsonObject tool = element.getAsJsonObject();
            String name = tool.has("name") ? tool.get("name").getAsString() : "unnamed";
            String description = tool.has("description") ? tool.get("description").getAsString() : "Tanpa deskripsi";
            Button item = button(name + "\n" + description);
            item.setAllCaps(false);
            toolsContainer.addView(item);
            item.setOnClickListener(v -> {
                selectedTool = name;
                JsonObject schema = tool.has("inputSchema") && tool.get("inputSchema").isJsonObject() ? tool.getAsJsonObject("inputSchema") : new JsonObject();
                argumentsInput.setText(defaultArguments(schema));
                setStatus("Tool dipilih: " + name + ". Periksa argumen sebelum menjalankan.");
            });
        }
    }

    private String defaultArguments(JsonObject schema) {
        JsonObject defaults = new JsonObject();
        JsonElement required = schema.get("required");
        if (required != null && required.isJsonArray()) {
            for (JsonElement item : required.getAsJsonArray()) {
                // Do not invent values for required parameters. Show the required names in a JSON comment-free template.
                defaults.add(item.getAsString(), new com.google.gson.JsonPrimitive("ISI_NILAI"));
            }
        }
        return defaults.toString();
    }

    private void runSelectedTool() {
        if (client == null) { setStatus("Hubungkan server terlebih dahulu."); return; }
        if (selectedTool == null) { setStatus("Pilih tool dari daftar terlebih dahulu."); return; }
        final JsonObject args;
        try { args = JsonParser.parseString(argumentsInput.getText().toString()).getAsJsonObject(); }
        catch (Exception e) { argumentsInput.setError("Argumen harus berupa JSON object yang valid"); return; }
        if (args.toString().contains("ISI_NILAI")) { setStatus("Lengkapi semua nilai ISI_NILAI terlebih dahulu."); return; }
        final String tool = selectedTool;
        setStatus("Menjalankan " + tool + "…");
        worker.execute(() -> {
            try {
                JsonObject result = client.callTool(tool, args);
                setStatus(result.toString());
            } catch (Exception e) { setStatus("Tool error: " + e.getMessage()); }
        });
    }

    @Override protected void onDestroy() { super.onDestroy(); worker.shutdownNow(); }
}
