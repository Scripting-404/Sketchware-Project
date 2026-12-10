package pro.sketchware.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-contained OAuth 2.1 authorization server for the MCP endpoint:
 * RFC 9728 / RFC 8414 discovery, RFC 7591 dynamic client registration,
 * authorization code + PKCE (S256), refresh tokens. The user approves a request
 * by entering the device access token on the authorize page.
 */
public final class McpOAuth {
    public interface KeyValueStore {
        String get(String key);

        void put(String key, String value);
    }

    public static final class Resp {
        public final int status;
        public final String contentType;
        public final String body;
        public final Map<String, String> headers = new LinkedHashMap<>();
        /** True when the request failed credential checks (used for rate limiting). */
        public boolean failedAuth;

        Resp(int status, String contentType, String body) {
            this.status = status;
            this.contentType = contentType;
            this.body = body;
        }
    }

    private static final long CODE_TTL_MS = 10L * 60 * 1000;
    private static final long ACCESS_TTL_MS = 30L * 24 * 3600 * 1000;
    private static final long REFRESH_TTL_MS = 365L * 24 * 3600 * 1000;
    private static final int MAX_CLIENTS = 50;
    private static final int MAX_TOKENS = 300;
    private static final String STATE_KEY = "oauth_state";

    private final String staticToken;
    private final String staticClientId;
    private final String staticClientSecret;
    private final KeyValueStore store;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, JsonObject> codes = new HashMap<>();
    private JsonObject state;

    public McpOAuth(String staticToken, String staticClientId, String staticClientSecret, KeyValueStore store) {
        this.staticToken = staticToken;
        this.staticClientId = staticClientId;
        this.staticClientSecret = staticClientSecret;
        this.store = store;
        JsonObject loaded = null;
        try {
            String raw = store.get(STATE_KEY);
            if (raw != null) loaded = JsonParser.parseString(raw).getAsJsonObject();
        } catch (RuntimeException ignored) {
        }
        state = loaded != null ? loaded : new JsonObject();
        for (String key : new String[]{"clients", "access", "refresh"}) {
            if (!state.has(key) || !state.get(key).isJsonObject()) state.add(key, new JsonObject());
        }
    }

    // ---- bearer validation ----

    public synchronized boolean isValidAccessToken(String bearer) {
        if (bearer == null || bearer.isEmpty()) return false;
        if (constEq(bearer, staticToken)) return true;
        JsonObject rec = obj(state.getAsJsonObject("access"), sha256Hex(bearer));
        return rec != null && rec.get("exp").getAsLong() > System.currentTimeMillis();
    }

    // ---- discovery ----

    public Resp protectedResourceMetadata(String base) {
        JsonObject o = new JsonObject();
        o.addProperty("resource", base + "/mcp");
        JsonArray servers = new JsonArray();
        servers.add(base);
        o.add("authorization_servers", servers);
        JsonArray methods = new JsonArray();
        methods.add("header");
        o.add("bearer_methods_supported", methods);
        return json(200, o);
    }

    public Resp authServerMetadata(String base) {
        JsonObject o = new JsonObject();
        o.addProperty("issuer", base);
        o.addProperty("authorization_endpoint", base + "/authorize");
        o.addProperty("token_endpoint", base + "/token");
        o.addProperty("registration_endpoint", base + "/register");
        o.add("response_types_supported", arr("code"));
        o.add("grant_types_supported", arr("authorization_code", "refresh_token"));
        o.add("code_challenge_methods_supported", arr("S256"));
        o.add("token_endpoint_auth_methods_supported", arr("client_secret_basic", "client_secret_post", "none"));
        return json(200, o);
    }

    // ---- dynamic client registration (RFC 7591) ----

    public synchronized Resp register(String body) {
        JsonObject req;
        try {
            req = JsonParser.parseString(body).getAsJsonObject();
        } catch (RuntimeException e) {
            return oauthError(400, "invalid_client_metadata", "Body must be a JSON object");
        }
        JsonElement urisEl = req.get("redirect_uris");
        if (urisEl == null || !urisEl.isJsonArray() || urisEl.getAsJsonArray().size() == 0) {
            return oauthError(400, "invalid_redirect_uri", "redirect_uris is required");
        }
        JsonArray uris = new JsonArray();
        for (JsonElement el : urisEl.getAsJsonArray()) {
            String uri = el.isJsonPrimitive() ? el.getAsString() : "";
            if (!isAcceptableRegisteredRedirect(uri)) {
                return oauthError(400, "invalid_redirect_uri", "Unsupported redirect URI: " + uri);
            }
            uris.add(uri);
        }
        String authMethod = req.has("token_endpoint_auth_method") && req.get("token_endpoint_auth_method").isJsonPrimitive()
                ? req.get("token_endpoint_auth_method").getAsString() : "client_secret_basic";
        boolean isPublic = authMethod.equals("none");
        String name = req.has("client_name") && req.get("client_name").isJsonPrimitive()
                ? req.get("client_name").getAsString() : "MCP client";
        if (name.length() > 80) name = name.substring(0, 80);

        String clientId = "swc_" + randomToken(16);
        String secret = isPublic ? null : randomToken(32);

        JsonObject rec = new JsonObject();
        rec.addProperty("name", name);
        rec.add("redirect_uris", uris);
        rec.addProperty("created", System.currentTimeMillis());
        if (secret != null) rec.addProperty("secret_hash", sha256Hex(secret));
        JsonObject clients = state.getAsJsonObject("clients");
        clients.add(clientId, rec);
        prune(clients, "created", MAX_CLIENTS);
        persist();

        JsonObject res = new JsonObject();
        res.addProperty("client_id", clientId);
        if (secret != null) res.addProperty("client_secret", secret);
        res.addProperty("client_id_issued_at", System.currentTimeMillis() / 1000);
        res.addProperty("client_name", name);
        res.add("redirect_uris", uris);
        res.add("grant_types", arr("authorization_code", "refresh_token"));
        res.add("response_types", arr("code"));
        res.addProperty("token_endpoint_auth_method", isPublic ? "none" : authMethod.equals("client_secret_post") ? "client_secret_post" : "client_secret_basic");
        return json(201, res);
    }

    // ---- authorization endpoint ----

    public synchronized Resp authorizeGet(Map<String, String> q) {
        String problem = validateAuthorizeRequest(q);
        if (problem != null) return html(400, errorPage(problem));
        return html(200, consentPage(q, null));
    }

    public synchronized Resp authorizePost(Map<String, String> form) {
        String problem = validateAuthorizeRequest(form);
        if (problem != null) return html(400, errorPage(problem));
        String given = form.get("access_token");
        if (given == null || !constEq(given.trim(), staticToken)) {
            Resp r = html(401, consentPage(form, "Wrong access token."));
            r.failedAuth = true;
            return r;
        }
        String code = randomToken(32);
        JsonObject grant = new JsonObject();
        grant.addProperty("client_id", form.get("client_id"));
        grant.addProperty("redirect_uri", resolveRedirect(form));
        grant.addProperty("challenge", form.get("code_challenge"));
        grant.addProperty("exp", System.currentTimeMillis() + CODE_TTL_MS);
        codes.values().removeIf(g -> g.get("exp").getAsLong() < System.currentTimeMillis());
        codes.put(code, grant);

        String redirect = resolveRedirect(form);
        StringBuilder loc = new StringBuilder(redirect);
        loc.append(redirect.contains("?") ? '&' : '?').append("code=").append(enc(code));
        String st = form.get("state");
        if (st != null && !st.isEmpty()) loc.append("&state=").append(enc(st));
        Resp r = new Resp(302, "text/plain", "");
        r.headers.put("Location", loc.toString());
        r.headers.put("Cache-Control", "no-store");
        return r;
    }

    // ---- token endpoint ----

    public synchronized Resp token(Map<String, String> form, String authorizationHeader) {
        String clientId = form.get("client_id");
        String clientSecret = form.get("client_secret");
        if (authorizationHeader != null && authorizationHeader.regionMatches(true, 0, "Basic ", 0, 6)) {
            try {
                String decoded = new String(Base64.getDecoder().decode(authorizationHeader.substring(6).trim()), StandardCharsets.UTF_8);
                int colon = decoded.indexOf(':');
                if (colon > 0) {
                    clientId = urlDecode(decoded.substring(0, colon));
                    clientSecret = urlDecode(decoded.substring(colon + 1));
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (clientId == null || !authenticateClient(clientId, clientSecret)) {
            Resp r = oauthError(401, "invalid_client", "Client authentication failed");
            r.headers.put("WWW-Authenticate", "Basic realm=\"sketchware-pro-mcp\"");
            r.failedAuth = true;
            return r;
        }
        boolean isPublic = isPublicClient(clientId);
        String grantType = form.get("grant_type");
        if ("authorization_code".equals(grantType)) {
            String code = form.get("code");
            JsonObject grant = code == null ? null : codes.remove(code);
            if (grant == null || grant.get("exp").getAsLong() < System.currentTimeMillis()
                    || !grant.get("client_id").getAsString().equals(clientId)) {
                return oauthError(400, "invalid_grant", "Invalid or expired code");
            }
            String redirect = form.get("redirect_uri");
            if (redirect != null && !redirect.equals(grant.get("redirect_uri").getAsString())) {
                return oauthError(400, "invalid_grant", "redirect_uri mismatch");
            }
            String verifier = form.get("code_verifier");
            if (verifier == null || !constEq(pkceChallenge(verifier), grant.get("challenge").getAsString())) {
                return oauthError(400, "invalid_grant", "PKCE verification failed");
            }
            return issueTokens(clientId, null);
        } else if ("refresh_token".equals(grantType)) {
            String refresh = form.get("refresh_token");
            JsonObject refreshMap = state.getAsJsonObject("refresh");
            JsonObject rec = refresh == null ? null : obj(refreshMap, sha256Hex(refresh));
            if (rec == null || rec.get("exp").getAsLong() < System.currentTimeMillis()
                    || !rec.get("cid").getAsString().equals(clientId)) {
                return oauthError(400, "invalid_grant", "Invalid refresh token");
            }
            if (isPublic) {
                refreshMap.remove(sha256Hex(refresh));
                return issueTokens(clientId, null);
            }
            return issueTokens(clientId, refresh);
        }
        return oauthError(400, "unsupported_grant_type", "Unsupported grant_type");
    }

    // ---- internals ----

    private Resp issueTokens(String clientId, String keepRefresh) {
        long now = System.currentTimeMillis();
        String access = "swa_" + randomToken(32);
        JsonObject accessRec = new JsonObject();
        accessRec.addProperty("cid", clientId);
        accessRec.addProperty("exp", now + ACCESS_TTL_MS);
        state.getAsJsonObject("access").add(sha256Hex(access), accessRec);

        String refresh = keepRefresh;
        if (refresh == null) {
            refresh = "swr_" + randomToken(32);
            JsonObject refreshRec = new JsonObject();
            refreshRec.addProperty("cid", clientId);
            refreshRec.addProperty("exp", now + REFRESH_TTL_MS);
            state.getAsJsonObject("refresh").add(sha256Hex(refresh), refreshRec);
        }
        for (String key : new String[]{"access", "refresh"}) {
            JsonObject map = state.getAsJsonObject(key);
            for (Iterator<Map.Entry<String, JsonElement>> it = map.entrySet().iterator(); it.hasNext(); ) {
                if (it.next().getValue().getAsJsonObject().get("exp").getAsLong() < now) it.remove();
            }
            prune(map, "exp", MAX_TOKENS);
        }
        persist();

        JsonObject res = new JsonObject();
        res.addProperty("access_token", access);
        res.addProperty("token_type", "Bearer");
        res.addProperty("expires_in", ACCESS_TTL_MS / 1000);
        res.addProperty("refresh_token", refresh);
        Resp r = json(200, res);
        r.headers.put("Cache-Control", "no-store");
        r.headers.put("Pragma", "no-cache");
        return r;
    }

    private boolean authenticateClient(String clientId, String secret) {
        if (clientId.equals(staticClientId)) {
            return secret != null && constEq(secret, staticClientSecret);
        }
        JsonObject rec = obj(state.getAsJsonObject("clients"), clientId);
        if (rec == null) return false;
        if (!rec.has("secret_hash")) return true; // public client, protected by PKCE
        return secret != null && constEq(sha256Hex(secret), rec.get("secret_hash").getAsString());
    }

    private boolean isPublicClient(String clientId) {
        if (clientId.equals(staticClientId)) return false;
        JsonObject rec = obj(state.getAsJsonObject("clients"), clientId);
        return rec != null && !rec.has("secret_hash");
    }

    /** Returns an error message for the user, or null when the request is acceptable. */
    private String validateAuthorizeRequest(Map<String, String> p) {
        if (!"code".equals(p.get("response_type"))) return "Unsupported response_type.";
        String clientId = p.get("client_id");
        if (clientId == null || clientId.isEmpty()) return "Missing client_id.";
        String redirect = resolveRedirect(p);
        if (redirect == null) return "Missing or unregistered redirect_uri.";
        if (clientId.equals(staticClientId)) {
            if (!isSafeRedirect(redirect)) return "redirect_uri must use https (or loopback http).";
        } else {
            JsonObject rec = obj(state.getAsJsonObject("clients"), clientId);
            if (rec == null) return "Unknown client_id.";
            boolean match = false;
            for (JsonElement el : rec.getAsJsonArray("redirect_uris")) {
                if (el.getAsString().equals(redirect)) match = true;
            }
            if (!match) return "redirect_uri is not registered for this client.";
        }
        String challenge = p.get("code_challenge");
        if (challenge == null || challenge.isEmpty()) return "PKCE code_challenge is required.";
        String method = p.get("code_challenge_method");
        if (method != null && !method.equals("S256")) return "Only the S256 code_challenge_method is supported.";
        return null;
    }

    private String resolveRedirect(Map<String, String> p) {
        String redirect = p.get("redirect_uri");
        if (redirect != null && !redirect.isEmpty()) return redirect;
        String clientId = p.get("client_id");
        JsonObject rec = clientId == null ? null : obj(state.getAsJsonObject("clients"), clientId);
        if (rec != null && rec.getAsJsonArray("redirect_uris").size() == 1) {
            return rec.getAsJsonArray("redirect_uris").get(0).getAsString();
        }
        return null;
    }

    private String clientName(String clientId) {
        if (clientId.equals(staticClientId)) return "Sketchware Pro MCP client";
        JsonObject rec = obj(state.getAsJsonObject("clients"), clientId);
        return rec != null ? rec.get("name").getAsString() : "Unknown client";
    }

    private String consentPage(Map<String, String> p, String error) {
        String redirect = resolveRedirect(p);
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>Authorize</title><style>body{font-family:sans-serif;background:#111;color:#eee;margin:0;padding:24px}")
                .append(".c{max-width:420px;margin:auto}input{width:100%;box-sizing:border-box;padding:12px;margin:8px 0;border-radius:8px;border:1px solid #444;background:#222;color:#eee}")
                .append("button{width:100%;padding:12px;border:0;border-radius:8px;background:#4c8bf5;color:#fff;font-size:16px}.e{color:#ff8080}code{word-break:break-all}</style></head><body><div class=\"c\">")
                .append("<h2>Sketchware Pro MCP</h2><p><b>").append(esc(clientName(p.get("client_id"))))
                .append("</b> wants to access your Sketchware Pro projects.</p><p>Redirect: <code>")
                .append(esc(redirect)).append("</code></p>");
        if (error != null) sb.append("<p class=\"e\">").append(esc(error)).append("</p>");
        sb.append("<form method=\"post\" action=\"/authorize\">");
        for (String key : new String[]{"response_type", "client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "scope", "resource"}) {
            String v = p.get(key);
            if (v != null) {
                sb.append("<input type=\"hidden\" name=\"").append(key).append("\" value=\"").append(esc(v)).append("\">");
            }
        }
        sb.append("<label>Access token (shown in Sketchware Pro &gt; MCP Server)</label>")
                .append("<input type=\"password\" name=\"access_token\" autocomplete=\"off\" autofocus>")
                .append("<button type=\"submit\">Authorize</button></form></div></body></html>");
        return sb.toString();
    }

    private static String errorPage(String message) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>"
                + "<body style=\"font-family:sans-serif;background:#111;color:#eee;padding:24px\"><h2>Authorization error</h2><p>"
                + esc(message) + "</p></body></html>";
    }

    // ---- helpers ----

    private static boolean isSafeRedirect(String uri) {
        try {
            URI u = new URI(uri);
            if (u.getFragment() != null || u.getHost() == null) return false;
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (scheme.equals("https")) return true;
            String host = u.getHost().toLowerCase(Locale.ROOT);
            return scheme.equals("http") && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isAcceptableRegisteredRedirect(String uri) {
        if (uri == null || uri.isEmpty() || uri.length() > 2000) return false;
        if (isSafeRedirect(uri)) return true;
        try {
            URI u = new URI(uri);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (u.getFragment() != null || scheme.isEmpty()) return false;
            return !Arrays.asList("javascript", "data", "file", "vbscript", "about", "blob", "http").contains(scheme);
        } catch (Exception e) {
            return false;
        }
    }

    private static void prune(JsonObject map, String orderField, int max) {
        while (map.size() > max) {
            String oldestKey = null;
            long oldest = Long.MAX_VALUE;
            for (Map.Entry<String, JsonElement> e : map.entrySet()) {
                long v = e.getValue().getAsJsonObject().get(orderField).getAsLong();
                if (v < oldest) {
                    oldest = v;
                    oldestKey = e.getKey();
                }
            }
            if (oldestKey == null) return;
            map.remove(oldestKey);
        }
    }

    private void persist() {
        store.put(STATE_KEY, state.toString());
    }

    private static JsonObject obj(JsonObject map, String key) {
        JsonElement el = map.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static JsonArray arr(String... values) {
        JsonArray a = new JsonArray();
        for (String v : values) a.add(v);
        return a;
    }

    private String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean constEq(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static Resp json(int status, JsonObject o) {
        return new Resp(status, "application/json; charset=utf-8", o.toString());
    }

    private static Resp html(int status, String body) {
        Resp r = new Resp(status, "text/html; charset=utf-8", body);
        r.headers.put("Cache-Control", "no-store");
        r.headers.put("X-Frame-Options", "DENY");
        r.headers.put("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'");
        return r;
    }

    private static Resp oauthError(int status, String error, String description) {
        JsonObject o = new JsonObject();
        o.addProperty("error", error);
        o.addProperty("error_description", description);
        return json(status, o);
    }
}
