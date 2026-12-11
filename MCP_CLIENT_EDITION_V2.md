# Sketchware Pro MCP Client Edition v2 foundation

## Added in this source revision

- Embedded MCP HTTP server hosted by the Android app.
- Loopback-only bind at `127.0.0.1:8765/mcp`; it does not listen on Wi-Fi/LAN interfaces.
- Bearer-token authentication, constant-time token comparison, request-size limit, and loopback Origin validation.
- Android Foreground Service with a persistent notification and a Stop action.
- Stable per-install `installationId` and public `clientId` generated as random UUIDs and persisted in app preferences.
- Bearer token encrypted using the existing Android Keystore-backed `McpTokenVault`.
- Read-only MCP tools: `sketchware.get_app_context`, `sketchware.get_feature_catalog`, and `sketchware.get_runtime_status`.
- Read-only resource: `sketchware://app/context`.

## Important identity limitation

The installation ID and client ID remain stable while this app installation's data remains intact. They are not immutable hardware identities. Reinstalling the app, clearing its data, or resetting the device can create new IDs. The app intentionally does not collect IMEI, serial number, or other restricted hardware identifiers. The `clientId` is a public identifier, not an OAuth client secret and not an OAuth registration with an identity provider.

## Local endpoint

- URL: `http://127.0.0.1:8765/mcp`
- Transport: MCP Streamable HTTP, JSON-RPC 2.0, protocol revision `2025-03-26`.
- Authentication: `Authorization: Bearer <token>`.
- The server binds only to loopback. Other devices on the same Wi-Fi cannot connect directly.
- The server currently implements `initialize`, `ping`, `tools/list`, `tools/call`, `resources/list`, and `resources/read`. It does not implement STDIO, legacy HTTP+SSE, prompts, OAuth authorization server flows, or every newer MCP protocol revision.

## Connector compatibility

MCP is a shared protocol, but a connector must support the transport and authentication scheme exposed by this server:

- Gemini CLI documents HTTP/Streamable HTTP and SSE configuration. It can connect to a reachable HTTP URL; its local stdio mode is not exposed by this Android server.
- Claude remote custom connectors connect from Anthropic's cloud infrastructure. They cannot reach this device's `127.0.0.1` endpoint. A remote HTTPS relay/host is required, and it must enforce authentication and access controls.
- Claude Desktop local stdio configuration is a different integration path and is not provided by this app's loopback HTTP endpoint.
- Other MCP clients can connect if they support the implemented Streamable HTTP revision and bearer authentication. Compatibility is not guaranteed for every product/version or proprietary connector format.

Do not expose port 8765 directly to the public internet. For remote access, deploy a separate authenticated HTTPS relay with TLS, per-client credentials, rate limits, origin validation, revocation, and audit logging. Never forward the bearer token in URLs or logs.

## Background runtime

The MCP runtime is started explicitly by the user from the MCP screen. Android displays an ongoing foreground-service notification with a Stop action. This improves process importance but cannot guarantee that Android, the user, battery controls, or the operating system will never stop it. The service does not silently restart itself after a user force-stop.

## Shizuku

Shizuku is not enabled in this revision. The project currently includes libsu, which is not the same as Shizuku. A future Shizuku bridge must be a separate optional module, request Shizuku authorization visibly, expose only narrow allowlisted operations, and ask for confirmation before changing device settings or running privileged operations. This revision does not expose arbitrary shell execution.

## Scope and safety model

This revision does not grant unrestricted control over Android or other apps. It exposes read-only Sketchware Pro introspection tools only. Project editing, file operations, builds, exports, and other state-changing actions need dedicated APIs, explicit scopes, validation, and confirmation dialogs before being exposed to an AI client.

## Build status

The source changes have not been compiled in this environment. The Gradle wrapper requires Gradle 9.8.2 from `services.gradle.org`, but network DNS was unavailable during the attempted build. Run Gradle Sync and `:app:assembleDebug` in Android Studio or an online CI runner, then resolve any compiler or manifest issues before installing the APK.
