// Sketchware Pro MCP Relay - Cloudflare Worker + Durable Object.
//
// The Sketchware Pro app connects OUT to this Worker over a WebSocket (/app/ws).
// AI connectors (Claude, Gemini, ChatGPT, Cursor, ...) call the public MCP
// endpoint (/mcp) using OAuth 2.1 (or a bearer token). Every tool call is
// forwarded to the app, which runs it and sends the result back.
//
// Requirements: a Durable Object binding named HUB -> class Hub (see wrangler.toml).

const VERSION = "1.2.0";
const SERVER_NAME = "sketchware-pro-relay";
const PROTOCOLS = ["2025-06-18", "2025-03-26", "2024-11-05"];
const ACCESS_TTL = 30 * 24 * 3600;
const REFRESH_TTL = 365 * 24 * 3600;
const MANUAL_TTL = 365 * 24 * 3600;
const PAIR_TTL = 600;
const CODE_TTL = 300;
const CALL_TIMEOUT_MS = 100000;
const MAX_FAILS = 5;
const MAX_LOG = 60;
const MAX_RESULT_CHARS = 400000;

const PROJECT_ID = { type: "string", description: "Project id from list_projects, e.g. \"601\"." };
const REL_PATH = { type: "string", description: "Path relative to the project data folder, e.g. \"files/java/MainActivity.java\"." };

const TOOLS = [
  {
    name: "sketchware_relay_status",
    title: "Relay status",
    description: "Tells whether the Sketchware Pro app is currently online and connected to this relay.",
    inputSchema: { type: "object", properties: {} },
    annotations: { readOnlyHint: true },
  },
  {
    name: "list_projects",
    title: "List projects",
    description: "Lists Sketchware projects (id, name, app name, package, version).",
    inputSchema: { type: "object", properties: { query: { type: "string", description: "Optional text to filter by name, app name or package." } } },
    annotations: { readOnlyHint: true },
  },
  {
    name: "get_project",
    title: "Get project",
    description: "Returns metadata for one project, its top-level data entries and whether a built APK exists.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID }, required: ["project_id"] },
    annotations: { readOnlyHint: true },
  },
  {
    name: "create_project",
    title: "Create project",
    description: "Creates a new empty Sketchware project. Needs approval on the device unless Full Control is on.",
    inputSchema: {
      type: "object",
      properties: {
        app_name: { type: "string", description: "Display name of the app." },
        project_name: { type: "string", description: "Workspace name (letters, digits, underscore). Default: next NewProjectN." },
        package_name: { type: "string", description: "Package name, e.g. com.my.app. Default: com.my.<project_name>." },
        version_code: { type: "string", description: "Default \"1\"." },
        version_name: { type: "string", description: "Default \"1.0\"." },
      },
      required: ["app_name"],
    },
    annotations: { readOnlyHint: false, destructiveHint: false },
  },
  {
    name: "delete_project",
    title: "Delete project",
    description: "Permanently deletes a project and its data. Needs approval on the device unless Full Control is on.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID }, required: ["project_id"] },
    annotations: { readOnlyHint: false, destructiveHint: true },
  },
  {
    name: "list_files",
    title: "List files",
    description: "Lists files and folders inside a project's data folder. Custom Java is in files/java, resources in files/resource.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID, path: { type: "string", description: "Folder, relative to the project data folder. Empty = root." } }, required: ["project_id"] },
    annotations: { readOnlyHint: true },
  },
  {
    name: "read_file",
    title: "Read file",
    description: "Reads a UTF-8 text file from a project's data folder. Binary or encrypted files are refused.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID, path: REL_PATH, max_bytes: { type: "integer", description: "Default 262144, max 1048576." } }, required: ["project_id", "path"] },
    annotations: { readOnlyHint: true },
  },
  {
    name: "write_file",
    title: "Write file (save)",
    description: "Creates or overwrites a text file. Only paths under files/ and Injection/ are writable. Needs approval on the device unless Full Control is on.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID, path: REL_PATH, content: { type: "string" } }, required: ["project_id", "path", "content"] },
    annotations: { readOnlyHint: false, destructiveHint: true },
  },
  {
    name: "delete_file",
    title: "Delete file",
    description: "Deletes a file (or empty folder) under files/ or Injection/. Needs approval on the device unless Full Control is on.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID, path: REL_PATH }, required: ["project_id", "path"] },
    annotations: { readOnlyHint: false, destructiveHint: true },
  },
  {
    name: "install_apk",
    title: "Install APK",
    description: "Prepares installation of a built APK: either a project's latest built APK (project_id) or an .apk path on shared storage. The user taps a notification on the device to finish the install. Building is done inside the app.",
    inputSchema: { type: "object", properties: { project_id: PROJECT_ID, path: { type: "string", description: "Absolute .apk path under /storage/emulated/0 (alternative to project_id)." } } },
    annotations: { readOnlyHint: false, destructiveHint: false },
  },
  ...fullControlTools(),
];

// ---------- full-control tools (v1.1) ----------
function fullControlTools() {
  const S = (description) => ({ type: "string", description });
  const B = (description) => ({ type: "boolean", description });
  const SECTION = S("One of: view, logic, library, resource, file (encrypted by the app, shown here as decrypted text), permission, project_config, proguard, proguard_fm, stringfog, local_library, import, broadcast, service, java, proguard-rules.pro.");
  const def = (name, title, description, properties, required, readOnly, destructive) => ({
    name, title, description,
    inputSchema: { type: "object", properties: Object.assign({ project_id: PROJECT_ID }, properties), required: ["project_id"].concat(required || []) },
    annotations: readOnly ? { readOnlyHint: true } : { readOnlyHint: false, destructiveHint: !!destructive },
  });
  const noProject = (name, title, description, properties, required, readOnly) => ({
    name, title, description,
    inputSchema: { type: "object", properties, required: required || [] },
    annotations: readOnly ? { readOnlyHint: true } : { readOnlyHint: false, destructiveHint: false },
  });
  return [
    def("read_project_data", "Read project data", "Reads a project section as text. 'view' = layouts and widgets, 'logic' = variables, lists, more blocks, components, events and the block code of every event. Encrypted sections are decrypted for you; they are '@header' lines followed by one JSON object per line. Read first, then change as little as possible.", { section: SECTION }, ["section"], true),
    def("write_project_data", "Write project data", "Replaces a whole project section (a backup is kept; every line is validated). For view/logic/library/resource/file the project editor must be closed (close_project_editor). Send the COMPLETE new content, not a patch. Needs approval on the device unless Full Control is on.", { section: SECTION, content: S("Complete new text of the section.") }, ["section", "content"]),
    def("list_project_backups", "List backups", "Lists backups the relay kept before writing project data.", { section: S("Optional section name to filter.") }, [], true),
    def("restore_project_data", "Restore backup", "Restores a backup made by write_project_data. Needs approval.", { section: SECTION, backup: S("Backup file name from list_project_backups.") }, ["section", "backup"]),
    def("close_project_editor", "Close project editor", "Closes the Sketchware project editor if it is open (save=true keeps unsaved work). Required before writing view/logic/library/resource data.", { save: B("Default true.") }, []),
    def("open_in_app", "Show in app", "Takes the person to a screen of the app: view (designer), events (block editor tab), components, build, code (give path), permission, library, image, sound, font, assets, java, resource, compile_log, logcat. Also posts a tappable notification. Call this after changes so the user can watch them.", { target: S("view | events | components | build | code | permission | library | image | sound | font | assets | java | resource | compile_log | logcat"), path: S("For target=code: file path relative to the project data folder.") }, ["target"]),
    def("get_permissions", "Get permissions", "Lists the Android permissions enabled for the project.", {}, [], true),
    def("set_permissions", "Set permissions", "Adds and/or removes permissions, e.g. add [\"android.permission.INTERNET\"]. Needs approval.", { add: { type: "array", items: { type: "string" } }, remove: { type: "array", items: { type: "string" } } }, []),
    def("get_libraries", "Get libraries", "Shows which built-in libraries (compat, firebase, admob, google_map) are enabled.", {}, [], true),
    def("set_library", "Set library", "Enables or disables a built-in library; optionally sets app_id (AdMob/Maps) or data (e.g. google-services.json text for firebase). Needs approval.", { library: S("compat | firebase | admob | google_map"), enabled: B("true to enable."), app_id: S("Optional."), data: S("Optional.") }, ["library"]),
    noProject("list_local_libraries", "List local libraries", "Lists the local libraries installed in the app's library folder.", {}, [], true),
    def("list_resources", "List resources", "Lists the project's images, sounds and fonts.", {}, [], true),
    def("add_resource", "Add image or sound", "Adds (or replaces) an image or sound in the project. Image: any PNG/JPG/WebP, stored as PNG. Sound: mp3, ogg, wav, m4a, aac or flac. Needs approval; close the editor first.", { kind: S("image | sound"), name: S("Lowercase resource name: a-z, 0-9, underscore."), data_base64: S("File content, base64."), extension: S("Sound only, default mp3.") }, ["kind", "name", "data_base64"]),
    def("write_binary_file", "Write binary file", "Writes a binary file under files/ (for example files/assets/logo.png). Needs approval.", { path: REL_PATH, data_base64: S("File content, base64.") }, ["path", "data_base64"]),
    def("set_app_icon", "Set app icon", "Sets the project's launcher icon from an image. Needs approval.", { data_base64: S("PNG/JPG/WebP content, base64.") }, ["data_base64"]),
    def("update_project_info", "Update project info", "Changes app name, package name, version code or version name. Needs approval.", { app_name: S("Display name."), package_name: S("e.g. com.my.app"), version_code: S("Positive integer."), version_name: S("e.g. 1.0") }, []),
    def("get_project_settings", "Get project settings", "Returns min_sdk, target_sdk, app_class, bridgeless themes, view binding, old methods and XML command settings.", {}, [], true),
    def("set_project_setting", "Set project setting", "Sets one project setting: min_sdk, target_sdk, app_class, enable_bridgeless_themes, enable_viewbinding, disable_old_methods or xml_command. Needs approval.", { key: S("Setting key."), value: S("Value; booleans are 'true' or 'false'.") }, ["key", "value"]),
    def("get_security_config", "Get code protection", "Returns the shrinking/obfuscation (ProGuard or R8) config, StringFog state and custom keep rules.", {}, [], true),
    def("set_security_config", "Set code protection", "Changes code protection: proguard_enabled, r8, shrink, obfuscate, optimize, debug, stringfog_enabled (string encryption), and custom_rules (ProGuard/R8 rules text; custom_rules_mode append|replace). Takes effect on the next build. Needs approval.", { proguard_enabled: B(), r8: B(), shrink: B(), obfuscate: B(), optimize: B(), debug: B(), stringfog_enabled: B(), custom_rules: S("Rules text."), custom_rules_mode: S("append (default) or replace.") }, []),
    noProject("read_system_data", "Read global data", "Reads global custom definitions: block (custom blocks), palette (block selector menus), component (custom components) or custom_colors.", { name: S("block | palette | component | custom_colors") }, ["name"], true),
    noProject("write_system_data", "Write global data", "Replaces block, palette, component or custom_colors JSON (validated, backup kept). Send the complete JSON. Needs approval.", { name: S("block | palette | component | custom_colors"), content: S("Complete JSON text.") }, ["name", "content"]),
    def("build_project", "Build and run", "Builds the project with the app's own pipeline (includes StringFog and ProGuard/R8) by opening the editor and pressing Run. Returns immediately; poll get_build_status. On success Android asks the person to confirm the install. Needs approval.", {}, []),
    noProject("get_build_status", "Build status", "State (idle, starting, running, success, failed, canceled), current step out of 20, and on failure the compile log tail.", {}, [], true),
    noProject("cancel_build", "Cancel build", "Cancels the running build.", {}, []),
    def("get_compile_log", "Compile log", "Returns the last compile error log of the project.", { max_chars: { type: "integer", description: "Default 20000, max 100000." } }, [], true),
    noProject("get_logcat", "Read app logs", "Reads debug log lines broadcast by apps built with Sketchware while the relay is connected. Use after_seq to read only new lines.", { after_seq: S("Last seq already seen, default 0."), limit: { type: "integer", description: "Default 200, max 1000." }, package: S("Filter by app package."), contains: S("Filter by text."), clear: B("Clear the buffer first.") }, [], true),
  ];
}

export default {
  async fetch(request, env) {
    if (!env.HUB) {
      return new Response("Durable Object binding HUB is missing. See wrangler.toml.", { status: 500 });
    }
    return env.HUB.get(env.HUB.idFromName("sketchware")).fetch(request);
  },
};

export class Hub {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.pending = new Map();
  }

  async fetch(request) {
    const url = new URL(request.url);
    const origin = url.origin;
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const method = request.method;
    if (method === "OPTIONS") return cors(new Response(null, { status: 204 }));
    try {
      if (path === "/") return await this.home();
      if (path === "/app/ws") return await this.appSocket(request);
      if (path.startsWith("/.well-known/oauth-protected-resource")) {
        return cors(json({ resource: origin + "/mcp", authorization_servers: [origin], bearer_methods_supported: ["header"], scopes_supported: ["sketchware"] }));
      }
      if (path === "/.well-known/oauth-authorization-server" || path === "/.well-known/openid-configuration") {
        return cors(json({
          issuer: origin,
          authorization_endpoint: origin + "/authorize",
          token_endpoint: origin + "/token",
          registration_endpoint: origin + "/register",
          response_types_supported: ["code"],
          grant_types_supported: ["authorization_code", "refresh_token"],
          code_challenge_methods_supported: ["S256", "plain"],
          token_endpoint_auth_methods_supported: ["none", "client_secret_post", "client_secret_basic"],
          scopes_supported: ["sketchware"],
        }));
      }
      if (path === "/register" && method === "POST") return await this.register(request);
      if (path === "/authorize") return await this.authorize(request, url);
      if (path === "/token" && method === "POST") return await this.token(request);
      if (path === "/mcp" || path.startsWith("/mcp/")) return await this.mcp(request, origin, path);
      return new Response("Not found", { status: 404 });
    } catch (e) {
      return cors(json({ error: "server_error", error_description: String((e && e.message) || e) }, 500));
    }
  }

  // ---------- activity page ----------

  async home() {
    const apps = this.state.getWebSockets("app");
    const headers = { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" };
    if (apps.length === 0) return new Response("", { status: 200, headers });
    const log = (await this.state.storage.get("log")) || [];
    const since = await this.state.storage.get("online_since");
    const lines = ["Sketchware Pro MCP relay " + VERSION + " - app online" + (since ? " since " + clock(since) : ""), ""];
    for (let i = log.length - 1; i >= 0; i--) lines.push(clock(log[i].t) + "  " + log[i].s);
    return new Response(lines.join("\n") + "\n", { status: 200, headers });
  }

  async log(text) {
    const log = (await this.state.storage.get("log")) || [];
    log.push({ t: Date.now(), s: String(text).slice(0, 200) });
    while (log.length > MAX_LOG) log.shift();
    await this.state.storage.put("log", log);
  }

  // ---------- app WebSocket ----------

  async appSocket(request) {
    if ((request.headers.get("Upgrade") || "").toLowerCase() !== "websocket") {
      return new Response("Expected a WebSocket upgrade", { status: 426 });
    }
    const key = bearerFrom(request);
    if (!key || key.length < 32) return new Response("Unauthorized", { status: 401 });
    const hash = await sha256hex(key);
    let stored = await this.state.storage.get("device");
    // Migration: an app that used to identify itself with a random key can prove it owns this relay by sending
    // that old key once, and the relay then switches to the permanent device identity.
    let rebound = false;
    if (stored && !safeEqual(stored, hash)) {
      const legacy = (request.headers.get("X-Legacy-Key") || "").trim();
      if (legacy.length >= 32 && legacy.length <= 200 && safeEqual(stored, await sha256hex(legacy))) {
        await this.state.storage.put("device", hash);
        stored = hash;
        rebound = true;
      } else {
        return new Response("This relay is already paired with another device.", { status: 403 });
      }
    }
    let claimed = false;
    if (!stored) {
      await this.state.storage.put("device", hash);
      claimed = true;
    }
    for (const old of this.state.getWebSockets("app")) {
      try { old.close(1000, "replaced"); } catch (_) { /* ignore */ }
    }
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    this.state.acceptWebSocket(server, ["app"]);
    await this.state.storage.put("online_since", Date.now());
    await this.log(claimed ? "app paired (first connection)" : rebound ? "app switched to its permanent device identity" : "app connected");
    server.send(JSON.stringify({ type: "hello", version: VERSION, claimed, rebound }));
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws, message) {
    let msg;
    try {
      msg = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message));
    } catch (_) {
      return;
    }
    switch (msg && msg.type) {
      case "pair.new": {
        const code = randomDigits(8);
        await this.state.storage.put("pair", { hash: await sha256hex(code), exp: Date.now() + PAIR_TTL * 1000, fails: 0 });
        ws.send(JSON.stringify({ type: "pair.code", code, expiresIn: PAIR_TTL }));
        await this.log("pairing code issued");
        break;
      }
      case "revoke.all": {
        const n = await this.deleteTokens();
        ws.send(JSON.stringify({ type: "revoked", count: n }));
        await this.log("all connector access revoked (" + n + ")");
        break;
      }
      case "unclaim": {
        await this.deleteTokens();
        await this.state.storage.delete(["device", "pair", "log", "online_since"]);
        ws.send(JSON.stringify({ type: "unclaimed" }));
        try { ws.close(1000, "unclaimed"); } catch (_) { /* ignore */ }
        break;
      }
      case "result": {
        const p = this.pending.get(msg.id);
        if (p) {
          clearTimeout(p.timer);
          this.pending.delete(msg.id);
          p.resolve(msg);
        }
        break;
      }
      case "ping":
        ws.send(JSON.stringify({ type: "pong" }));
        break;
      default:
        break;
    }
  }

  async webSocketClose(ws) {
    await this.onAppGone(ws);
  }

  async webSocketError(ws) {
    await this.onAppGone(ws);
  }

  async onAppGone(ws) {
    const others = this.state.getWebSockets("app").filter((s) => s !== ws);
    if (others.length === 0) {
      for (const [id, p] of this.pending) {
        clearTimeout(p.timer);
        p.reject(new RelayError("The Sketchware app disconnected."));
        this.pending.delete(id);
      }
      await this.log("app disconnected");
    }
  }

  async deleteTokens() {
    const all = await this.state.storage.list({ prefix: "tok:" });
    const keys = [...all.keys()];
    for (let i = 0; i < keys.length; i += 120) await this.state.storage.delete(keys.slice(i, i + 120));
    return keys.length;
  }

  callApp(tool, args, client) {
    const sockets = this.state.getWebSockets("app");
    if (sockets.length === 0) {
      return Promise.reject(new RelayError("The Sketchware app is offline. Open Sketchware Pro > MCP Client > Cloud relay and tap Connect."));
    }
    const id = crypto.randomUUID();
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new RelayError("Timed out waiting for the Sketchware app (the approval request may have been ignored)."));
      }, CALL_TIMEOUT_MS);
      this.pending.set(id, { resolve, reject, timer });
      try {
        sockets[0].send(JSON.stringify({ type: "call", id, tool, args, client }));
      } catch (e) {
        clearTimeout(timer);
        this.pending.delete(id);
        reject(new RelayError("Could not reach the Sketchware app."));
      }
    });
  }

  // ---------- OAuth ----------

  async register(request) {
    let meta = {};
    try { meta = await request.json(); } catch (_) { /* optional body */ }
    const clientId = "sk_" + randomHex(12);
    return cors(json({
      client_id: clientId,
      client_id_issued_at: Math.floor(Date.now() / 1000),
      client_name: typeof meta.client_name === "string" ? meta.client_name.slice(0, 80) : "MCP client",
      redirect_uris: Array.isArray(meta.redirect_uris) ? meta.redirect_uris : [],
      grant_types: ["authorization_code", "refresh_token"],
      response_types: ["code"],
      token_endpoint_auth_method: "none",
    }, 201));
  }

  async authorize(request, url) {
    let params;
    if (request.method === "POST") {
      params = new URLSearchParams(await request.text());
    } else if (request.method === "GET") {
      params = url.searchParams;
    } else {
      return new Response("Method not allowed", { status: 405 });
    }
    const p = {
      response_type: params.get("response_type") || "",
      client_id: params.get("client_id") || "",
      redirect_uri: params.get("redirect_uri") || "",
      state: params.get("state") || "",
      code_challenge: params.get("code_challenge") || "",
      code_challenge_method: params.get("code_challenge_method") || "",
      scope: params.get("scope") || "",
    };
    const manual = !p.redirect_uri;
    if (!manual) {
      if (p.response_type && p.response_type !== "code") return htmlPage("Request rejected", "<p>Unsupported response_type.</p>", 400);
      if (!safeRedirect(p.redirect_uri)) return htmlPage("Request rejected", "<p>This redirect URI is not allowed.</p>", 400);
    }
    if (request.method === "GET") return this.authForm(p, manual, "");

    const entered = (params.get("pairing_code") || "").replace(/\D/g, "");
    const pair = await this.state.storage.get("pair");
    if (!pair || pair.exp < Date.now()) {
      return this.authForm(p, manual, "There is no active pairing code. In the app tap Generate pairing code, then try again.");
    }
    const hash = await sha256hex(entered);
    if (!safeEqual(hash, pair.hash)) {
      pair.fails = (pair.fails || 0) + 1;
      if (pair.fails >= MAX_FAILS) {
        await this.state.storage.delete("pair");
        await this.log("pairing code cancelled after too many wrong attempts");
        return this.authForm(p, manual, "Too many wrong attempts. Generate a new pairing code in the app.");
      }
      await this.state.storage.put("pair", pair);
      return this.authForm(p, manual, "Wrong pairing code.");
    }
    await this.state.storage.delete("pair");

    if (manual) {
      const token = await this.issue("access", "manual", MANUAL_TTL);
      await this.log("manual access token created");
      const origin = new URL(request.url).origin;
      return htmlPage("Access token created",
        "<p>Use one of these. Keep them secret: anyone with the token can control your projects (with your approvals).</p>" +
        "<label>MCP URL with token</label><textarea readonly rows=\"3\" onclick=\"this.select()\">" + esc(origin + "/mcp/" + token) + "</textarea>" +
        "<label>Bearer token (Authorization header)</label><textarea readonly rows=\"3\" onclick=\"this.select()\">" + esc(token) + "</textarea>");
    }

    const code = randomHex(32);
    await this.state.storage.put("code:" + (await sha256hex(code)), {
      client_id: p.client_id,
      redirect_uri: p.redirect_uri,
      challenge: p.code_challenge,
      method: p.code_challenge_method || "plain",
      exp: Date.now() + CODE_TTL * 1000,
    });
    await this.log("connector authorized (" + (p.client_id || "client").slice(0, 24) + ")");
    const target = new URL(p.redirect_uri);
    target.searchParams.set("code", code);
    if (p.state) target.searchParams.set("state", p.state);
    return new Response(null, { status: 302, headers: { Location: target.toString(), "Cache-Control": "no-store" } });
  }

  authForm(p, manual, error) {
    let host = "";
    try { host = new URL(p.redirect_uri).host; } catch (_) { /* manual mode */ }
    const hidden = Object.entries(p).map(([k, v]) => "<input type=\"hidden\" name=\"" + k + "\" value=\"" + esc(v) + "\">").join("");
    const intro = manual
      ? "<p>Create an access token for clients that cannot use OAuth.</p>"
      : "<p>An AI connector (<b>" + esc(host || "unknown") + "</b>) wants to use your Sketchware Pro projects.</p>";
    const body = intro +
      "<p class=\"hint\">In the app open <b>MCP Client &gt; Cloud relay</b>, tap <b>Generate pairing code</b> and type the 8 digits here.</p>" +
      (error ? "<p class=\"err\">" + esc(error) + "</p>" : "") +
      "<form method=\"post\">" + hidden +
      "<label>Pairing code</label><input name=\"pairing_code\" inputmode=\"numeric\" autocomplete=\"one-time-code\" maxlength=\"12\" autofocus required>" +
      "<button type=\"submit\">Authorize</button></form>";
    return htmlPage("Sketchware Pro", body, error ? 400 : 200);
  }

  async token(request) {
    const ctype = request.headers.get("Content-Type") || "";
    let params;
    const raw = await request.text();
    if (ctype.includes("application/json")) {
      try { params = new URLSearchParams(Object.entries(JSON.parse(raw)).map(([k, v]) => [k, String(v)])); } catch (_) { params = new URLSearchParams(); }
    } else {
      params = new URLSearchParams(raw);
    }
    let clientId = params.get("client_id") || "";
    const basic = (request.headers.get("Authorization") || "").match(/^Basic\s+(.+)$/i);
    if (basic && !clientId) {
      try { clientId = decodeURIComponent(atob(basic[1]).split(":")[0]); } catch (_) { /* ignore */ }
    }
    const grant = params.get("grant_type");

    if (grant === "authorization_code") {
      const code = params.get("code") || "";
      const key = "code:" + (await sha256hex(code));
      const rec = await this.state.storage.get(key);
      if (!rec) return oauthError("invalid_grant", "Unknown or already used code.");
      await this.state.storage.delete(key);
      if (rec.exp < Date.now()) return oauthError("invalid_grant", "Code expired.");
      if (rec.client_id && clientId && rec.client_id !== clientId) return oauthError("invalid_grant", "client_id mismatch.");
      const redirect = params.get("redirect_uri");
      if (redirect && rec.redirect_uri && redirect !== rec.redirect_uri) return oauthError("invalid_grant", "redirect_uri mismatch.");
      if (rec.challenge) {
        const verifier = params.get("code_verifier") || "";
        const expected = rec.method === "S256" ? await sha256b64url(verifier) : verifier;
        if (!verifier || !safeEqual(expected, rec.challenge)) return oauthError("invalid_grant", "PKCE verification failed.");
      }
      return this.tokenResponse(rec.client_id || clientId);
    }

    if (grant === "refresh_token") {
      const rt = params.get("refresh_token") || "";
      const key = "tok:" + (await sha256hex(rt));
      const rec = await this.state.storage.get(key);
      if (!rec || rec.type !== "refresh" || rec.exp < Date.now()) return oauthError("invalid_grant", "Invalid refresh token.");
      await this.state.storage.delete(key);
      return this.tokenResponse(rec.client);
    }
    return oauthError("unsupported_grant_type", "Use authorization_code or refresh_token.");
  }

  async tokenResponse(client) {
    const access = await this.issue("access", client, ACCESS_TTL);
    const refresh = await this.issue("refresh", client, REFRESH_TTL);
    return cors(json({ access_token: access, token_type: "Bearer", expires_in: ACCESS_TTL, refresh_token: refresh, scope: "sketchware" }, 200, { "Cache-Control": "no-store" }));
  }

  async issue(type, client, ttl) {
    const token = (type === "access" ? "skat_" : "skrt_") + randomHex(32);
    await this.state.storage.put("tok:" + (await sha256hex(token)), { type, client: client || "", exp: Date.now() + ttl * 1000 });
    this.purgeExpired().catch(() => {});
    return token;
  }

  async purgeExpired() {
    const all = await this.state.storage.list({ prefix: "tok:" });
    const now = Date.now();
    const dead = [];
    for (const [k, v] of all) if (v.exp < now) dead.push(k);
    for (let i = 0; i < dead.length; i += 120) await this.state.storage.delete(dead.slice(i, i + 120));
  }

  async authenticate(request, path) {
    let token = bearerFrom(request);
    if (!token && path.startsWith("/mcp/")) {
      try { token = decodeURIComponent(path.slice(5)); } catch (_) { token = ""; }
    }
    if (!token || token.length > 200) return null;
    const rec = await this.state.storage.get("tok:" + (await sha256hex(token)));
    if (!rec || rec.type !== "access" || rec.exp < Date.now()) return null;
    return { client: rec.client || "" };
  }

  // ---------- MCP ----------

  async mcp(request, origin, path) {
    if (request.method === "GET") return cors(new Response("This endpoint only accepts POST (MCP Streamable HTTP).", { status: 405, headers: { Allow: "POST, OPTIONS" } }));
    if (request.method === "DELETE") return cors(new Response(null, { status: 204 }));
    if (request.method !== "POST") return cors(new Response("Method not allowed", { status: 405, headers: { Allow: "POST, OPTIONS" } }));

    const auth = await this.authenticate(request, path);
    if (!auth) {
      return cors(new Response(JSON.stringify({ jsonrpc: "2.0", error: { code: -32001, message: "Unauthorized" }, id: null }), {
        status: 401,
        headers: {
          "Content-Type": "application/json",
          "WWW-Authenticate": "Bearer realm=\"sketchware\", resource_metadata=\"" + origin + "/.well-known/oauth-protected-resource\"",
        },
      }));
    }
    let body;
    try { body = await request.json(); } catch (_) { return cors(json(rpcError(null, -32700, "Parse error"), 400)); }

    if (Array.isArray(body)) {
      const out = [];
      for (const m of body) {
        const r = await this.rpc(m, auth);
        if (r) out.push(r);
      }
      return out.length ? cors(json(out)) : cors(new Response(null, { status: 202 }));
    }
    const r = await this.rpc(body, auth);
    return r ? cors(json(r)) : cors(new Response(null, { status: 202 }));
  }

  async rpc(msg, auth) {
    if (!msg || typeof msg !== "object" || typeof msg.method !== "string") return rpcError(msg && msg.id !== undefined ? msg.id : null, -32600, "Invalid Request");
    const hasId = msg.id !== undefined && msg.id !== null;
    if (!hasId) return null; // notification
    const id = msg.id;
    const params = msg.params && typeof msg.params === "object" ? msg.params : {};
    switch (msg.method) {
      case "initialize": {
        const asked = params.protocolVersion;
        return rpcResult(id, {
          protocolVersion: PROTOCOLS.includes(asked) ? asked : PROTOCOLS[0],
          capabilities: { tools: { listChanged: false }, resources: {}, prompts: {} },
          serverInfo: { name: SERVER_NAME, title: "Sketchware Pro", version: VERSION },
          instructions: "Controls the Sketchware Pro Android app through a relay. Call sketchware_relay_status first. Changes need approval on the phone unless Full Control is on.",
        });
      }
      case "ping": return rpcResult(id, {});
      case "tools/list": return rpcResult(id, { tools: TOOLS });
      case "resources/list": return rpcResult(id, { resources: [] });
      case "resources/templates/list": return rpcResult(id, { resourceTemplates: [] });
      case "prompts/list": return rpcResult(id, { prompts: [] });
      case "tools/call": return await this.callTool(id, params, auth);
      default: return rpcError(id, -32601, "Method not found");
    }
  }

  async callTool(id, params, auth) {
    const name = params.name;
    const def = TOOLS.find((t) => t.name === name);
    if (!def) return rpcError(id, -32602, "Unknown tool: " + name);
    const args = params.arguments && typeof params.arguments === "object" ? params.arguments : {};
    if (name === "sketchware_relay_status") {
      const online = this.state.getWebSockets("app").length > 0;
      return rpcResult(id, textResult(JSON.stringify({ app_online: online, relay_version: VERSION }, null, 2), false));
    }
    for (const req of def.inputSchema.required || []) {
      if (args[req] === undefined || args[req] === null) return rpcResult(id, textResult("Missing required argument: " + req, true));
    }
    const t0 = Date.now();
    try {
      const res = await this.callApp(name, args, auth.client);
      const state = res.ok ? "ok" : res.denied ? "denied" : "error";
      await this.log(name + " - " + state + " - " + (Date.now() - t0) + "ms");
      const text = res.ok ? JSON.stringify(res.data === undefined ? {} : res.data, null, 2) : String(res.error || "Error");
      return rpcResult(id, textResult(text.length > MAX_RESULT_CHARS ? text.slice(0, MAX_RESULT_CHARS) + "\n...[truncated]" : text, !res.ok));
    } catch (e) {
      await this.log(name + " - failed - " + (Date.now() - t0) + "ms");
      return rpcResult(id, textResult(e instanceof RelayError ? e.message : "Relay error: " + e.message, true));
    }
  }
}

class RelayError extends Error {}

// ---------- helpers ----------

function textResult(text, isError) { return { content: [{ type: "text", text }], isError: !!isError }; }
function rpcResult(id, result) { return { jsonrpc: "2.0", id, result }; }
function rpcError(id, code, message) { return { jsonrpc: "2.0", id, error: { code, message } }; }

function json(obj, status = 200, extra = {}) {
  return new Response(JSON.stringify(obj), { status, headers: { "Content-Type": "application/json", ...extra } });
}

function oauthError(error, description) {
  return cors(json({ error, error_description: description }, 400, { "Cache-Control": "no-store" }));
}

function cors(res) {
  const h = new Headers(res.headers);
  h.set("Access-Control-Allow-Origin", "*");
  h.set("Access-Control-Allow-Headers", "Authorization, Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version");
  h.set("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
  h.set("Access-Control-Expose-Headers", "WWW-Authenticate, Mcp-Session-Id");
  return new Response(res.body, { status: res.status, headers: h });
}

function bearerFrom(request) {
  const m = (request.headers.get("Authorization") || "").match(/^Bearer\s+(\S+)$/i);
  return m ? m[1] : "";
}

function safeRedirect(uri) {
  try {
    const u = new URL(uri);
    return !["javascript:", "data:", "file:", "vbscript:", "blob:", "about:"].includes(u.protocol);
  } catch (_) {
    return false;
  }
}

function clock(t) { return new Date(t).toISOString().slice(11, 19) + "Z"; }

function esc(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[c]));
}

function safeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

function randomHex(bytes) {
  const b = crypto.getRandomValues(new Uint8Array(bytes));
  return [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
}

function randomDigits(n) {
  const b = crypto.getRandomValues(new Uint32Array(n));
  return [...b].map((x) => String(x % 10)).join("");
}

async function sha256hex(s) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(d)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

async function sha256b64url(s) {
  const d = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s)));
  let bin = "";
  for (const x of d) bin += String.fromCharCode(x);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function htmlPage(title, body, status = 200) {
  const html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>" + esc(title) + "</title><style>" +
    "body{margin:0;background:#0d1117;color:#e6edf3;font:16px/1.5 system-ui,sans-serif;display:flex;justify-content:center}" +
    "main{width:100%;max-width:440px;padding:24px 16px}h1{font-size:20px;margin:8px 0 16px}" +
    "label{display:block;margin:16px 0 6px;color:#9da7b3;font-size:13px}" +
    "input,textarea{width:100%;box-sizing:border-box;background:#161b22;color:#e6edf3;border:1px solid #30363d;border-radius:8px;padding:12px;font:inherit;letter-spacing:2px}" +
    "textarea{letter-spacing:0;font:13px/1.4 ui-monospace,monospace}" +
    "button{width:100%;margin-top:16px;background:#238636;color:#fff;border:0;border-radius:8px;padding:12px;font:inherit;font-weight:600}" +
    ".hint{color:#9da7b3;font-size:14px}.err{color:#ff7b72}</style></head><body><main><h1>" + esc(title) + "</h1>" + body + "</main></body></html>";
  return new Response(html, {
    status,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Frame-Options": "DENY",
      "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'",
    },
  });
}
