#!/usr/bin/env bash
# Deploys the Sketchware MCP relay Worker straight through the Cloudflare API.
# No wrangler and no GitHub Actions needed; every Cloudflare error is printed as-is.
#
# Usage: bash deploy_relay.sh [worker-name] [path-to-worker.js]
set -u
NAME="${1:-sketchware-mcp}"
WORKER_JS="${2:-$HOME/Sketchware-Project/app/src/main/assets/mcp/worker.js}"
API="https://api.cloudflare.com/client/v4"

if [ ! -f "$WORKER_JS" ]; then
  echo "worker.js not found: $WORKER_JS"
  echo "Run 'cd ~/Sketchware-Project && git pull origin main' first, or pass the path as the 2nd argument."
  exit 1
fi

printf "Cloudflare API token (hidden): "
read -rs TOKEN
echo
printf "Cloudflare Account ID: "
read -r ACC
TOKEN=$(printf %s "$TOKEN" | tr -d '[:space:]')
ACC=$(printf %s "$ACC" | tr -d '[:space:]')
if [ -z "$TOKEN" ] || [ -z "$ACC" ]; then echo "Token and Account ID are both required."; exit 1; fi

ok() { printf %s "$1" | grep -q '"success": *true'; }
show() { printf %s "$1" | head -c 900; echo; }

echo "1/4 Checking token and account..."
out=$(curl -sS -H "Authorization: Bearer $TOKEN" "$API/accounts/$ACC/workers/scripts")
if ! ok "$out"; then echo "Token or Account ID rejected:"; show "$out"; exit 1; fi

echo "2/4 Uploading Worker '$NAME' (with the Durable Object binding)..."
META='{"main_module":"worker.js","compatibility_date":"2025-01-01","bindings":[{"type":"durable_object_namespace","name":"HUB","class_name":"Hub"}],"migrations":{"new_tag":"v1","new_sqlite_classes":["Hub"]}}'
META_NO_MIG='{"main_module":"worker.js","compatibility_date":"2025-01-01","bindings":[{"type":"durable_object_namespace","name":"HUB","class_name":"Hub"}]}'
upload() {
  curl -sS -X PUT "$API/accounts/$ACC/workers/scripts/$NAME" \
    -H "Authorization: Bearer $TOKEN" \
    -F "metadata=$1;type=application/json" \
    -F "worker.js=@$WORKER_JS;type=application/javascript+module;filename=worker.js"
}
out=$(upload "$META")
if ! ok "$out" && printf %s "$out" | grep -qi "migration"; then
  echo "   (migration already applied earlier, retrying without it)"
  out=$(upload "$META_NO_MIG")
fi
if ! ok "$out"; then echo "Upload failed:"; show "$out"; exit 1; fi

echo "3/4 Turning on the workers.dev address..."
out=$(curl -sS -X POST "$API/accounts/$ACC/workers/scripts/$NAME/subdomain" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  --data '{"enabled":true,"previews_enabled":false}')
if ! ok "$out"; then echo "Could not enable workers.dev automatically:"; show "$out"; echo "(Open the Worker in the dashboard: Settings > Domains & Routes > workers.dev > Enable.)"; fi

SUB=$(curl -sS -H "Authorization: Bearer $TOKEN" "$API/accounts/$ACC/workers/subdomain" | sed -n 's/.*"subdomain": *"\([^"]*\)".*/\1/p')
if [ -z "$SUB" ]; then echo "No workers.dev subdomain on this account yet. Open Workers & Pages in the dashboard once, then run this again."; exit 1; fi
URL="https://$NAME.$SUB.workers.dev"

echo "4/4 Testing $URL ..."
code=000
for i in 1 2 3 4 5 6; do
  code=$(curl -sS -o /tmp/relay_body.$$ -w '%{http_code}' "$URL/" 2>/dev/null || echo 000)
  [ "$code" = "200" ] && break
  sleep 5
done
size=$(wc -c < /tmp/relay_body.$$ 2>/dev/null || echo 0)
rm -f /tmp/relay_body.$$
unset TOKEN ACC

if [ "$code" = "200" ] && [ "$size" -eq 0 ]; then
  echo
  echo "SUCCESS. The relay is live and idle (blank page = app offline, as designed)."
else
  echo
  echo "Uploaded, but the test page answered HTTP $code with $size bytes. It can take a minute to go live; open the address in a browser to check."
fi
echo
echo "Worker address (paste this into the app):"
echo "  $URL"
echo "Connector URL for your AI app:"
echo "  $URL/mcp"
