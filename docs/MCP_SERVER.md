# Sketchware Pro MCP Server

Built-in MCP server (Streamable HTTP, JSON responses) that runs on the device as a foreground service.
Open it from the main drawer: **MCP Server**.

## Setup
1. Open the drawer > MCP Server, turn on **Run MCP server**.
2. Copy the endpoint URL and the access token (or the ready-made client configuration).
3. Default binding is `127.0.0.1:8765` (same device only). Enable **LAN** to reach it from other devices on the same Wi-Fi.

## Client configuration
```json
{
  "mcpServers": {
    "sketchware-pro": {
      "type": "http",
      "url": "http://127.0.0.1:8765/mcp",
      "headers": { "Authorization": "Bearer <token>" }
    }
  }
}
```

## Tools
| Tool | Description |
| --- | --- |
| list_projects | List projects (id, names, package, version) |
| get_project | Project details by sc_id |
| list_files | List a directory under /sdcard/.sketchware |
| read_file | Read a UTF-8 text file (binary/encrypted files are refused) |
| search_files | Case-insensitive text search under a directory |
| write_file | Write a file; disabled by default, limited to `data/<sc_id>/files/**` and `data/system/**` |

## Connecting cloud AI clients (Claude.ai, Gemini, ChatGPT)
Cloud clients call your server from the internet, so they need a public HTTPS URL. Run a tunnel on the phone, e.g. in Termux:
`cloudflared tunnel --url http://127.0.0.1:8765` and use `https://<tunnel-host>/mcp` as the server URL.

The server implements OAuth 2.1 (RFC 9728 / 8414 discovery, RFC 7591 dynamic client registration, authorization code + PKCE S256, refresh tokens):
- **Claude / ChatGPT**: just enter the URL; they register themselves. On the authorize page that opens, enter the access token from the app.
- **Gemini** (asks for Client ID / Client Secret): copy both from the app (MCP Server screen) into the dialog, then enter the access token on the authorize page.
- **Header-based clients** (Claude Code, Cursor, MCP Inspector): send `Authorization: Bearer <access token>` directly.

## Permanent credentials
By default the access token, Client ID and Client Secret are derived (HMAC-SHA256) from the device's ANDROID_ID, so they never change, even after reinstalling the app with the same signing key. A factory reset changes them. Switch the option off to use a random token that you can regenerate.

## Security
- Every request needs `Authorization: Bearer <token>` (the access token or an OAuth access token). Repeated failures from one IP are blocked for 5 minutes after 10 attempts.
- In permanent mode the credentials are only as secret as the device ID: do not share screenshots of the MCP screen. Turn permanent mode off and regenerate if they leak.
- Registered clients, access tokens and refresh tokens are stored hashed (SHA-256) on the device.
- All paths are sandboxed to `/sdcard/.sketchware` (canonical-path check, symlink safe).
- Loopback-only by default; browser requests from foreign origins are rejected in that mode.
- Plain HTTP: only enable LAN mode on networks you trust.

## Files
New: `app/src/main/java/pro/sketchware/mcp/{McpPrefs,McpOAuth,McpTools,McpHttpServer,McpServerService,McpServerActivity}.java`
Modified: `AndroidManifest.xml`, `res/menu/main_drawer_menu.xml`, `res/values/strings.xml`, `com/besome/sketch/MainDrawer.java`
