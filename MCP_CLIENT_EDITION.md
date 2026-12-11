# Sketchware Pro MCP Client Edition (v7.1.0)

This source modification adds an in-app MCP client entry to the main toolbar overflow menu.

## Included

- MCP JSON-RPC 2.0 `initialize` handshake and `notifications/initialized` notification.
- Streamable HTTP transport over OkHttp.
- `tools/list` including cursor pagination and `tools/call`.
- JSON argument editor for invoking a selected tool.
- Optional bearer authentication; token encrypted with an AES-GCM key held by Android Keystore.
- Remote endpoint policy: HTTPS required. Plain HTTP is accepted only for loopback (`localhost`, `127.0.0.1`, `::1`).
- Server endpoint and last-used token retained locally.

## Open the MCP client

Run Sketchware Pro and open the main screen toolbar overflow menu, then choose **MCP Client**.

## Connect a server

1. Enter the MCP Streamable HTTP endpoint, for example `https://example.net/mcp`.
2. For a server on the same Android device, use its loopback endpoint such as `http://127.0.0.1:PORT/mcp`.
3. Enter a bearer token only if the server requires it.
4. Tap **CONNECT & LOAD TOOLS**.
5. Select a tool, fill its JSON arguments according to its input schema, then tap **RUN SELECTED TOOL**.

## Important transport notes

- Local means a server process already running on the same device and listening on loopback. This client does not start or host that server.
- A remote MCP endpoint must use HTTPS. Do not weaken this restriction to send credentials over plain HTTP.
- This edition implements Streamable HTTP. It does not implement STDIO process launching or the legacy standalone SSE connection handshake.
- Tool execution is performed by the remote/local MCP server. Inspect each tool name, description, and arguments before running it. A tool may make changes on the server side.
- Only `tools/list` and `tools/call` are exposed in this first edition. Resources and prompts are not yet surfaced in the UI.

## Build

Use the repository's Gradle wrapper and the required Android SDK/JDK configured by the upstream project. The wrapper distribution must be downloadable or already cached. The build was not verified in this environment because the Gradle distribution host could not be reached (DNS/network unavailable).
