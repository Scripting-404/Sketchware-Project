#!/usr/bin/env python3
"""Replace Git LFS pointer files with the real binaries, fetched by OID.

Why: this repository tracks *.zip assets with Git LFS, but the LFS objects were
never uploaded to this repository's own LFS storage, so `git lfs fetch` fails
with "[404] Object does not exist on the server". The same objects (same
SHA-256) exist in the public upstream repository, so they are downloaded from
there and verified against the pointer's oid and size before use.
"""
import hashlib
import json
import os
import sys
import time
import urllib.request

SOURCE_REPO = os.environ.get("LFS_SOURCE_REPO", "Sketchware-Pro/Sketchware-Pro")
BATCH_URL = os.environ.get(
    "LFS_BATCH_URL", "https://github.com/%s.git/info/lfs/objects/batch" % SOURCE_REPO
)
ROOT = os.environ.get("LFS_ASSET_ROOT", "app/src/main/assets")
MAGIC = b"version https://git-lfs.github.com/spec/v1"
LFS_JSON = "application/vnd.git-lfs+json"
RETRIES = 4


def parse_pointer(path):
    with open(path, "rb") as f:
        head = f.read(512)
    if not head.startswith(MAGIC):
        return None
    oid = size = None
    for line in head.decode("utf-8", "replace").splitlines():
        if line.startswith("oid sha256:"):
            oid = line.split(":", 1)[1].strip()
        elif line.startswith("size "):
            size = int(line.split(" ", 1)[1].strip())
    return (oid, size) if oid and size is not None else None


def find_download(oid, size):
    body = json.dumps(
        {"operation": "download", "transfers": ["basic"], "objects": [{"oid": oid, "size": size}]}
    ).encode()
    req = urllib.request.Request(
        BATCH_URL, data=body, method="POST",
        headers={"Accept": LFS_JSON, "Content-Type": LFS_JSON, "User-Agent": "git-lfs/3.5.1"},
    )
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = json.load(resp)
    obj = data["objects"][0]
    if "error" in obj:
        raise RuntimeError("%s: %s" % (oid, obj["error"]))
    action = obj["actions"]["download"]
    return action["href"], action.get("header", {})


def download(oid, size, dest):
    href, headers = find_download(oid, size)
    req = urllib.request.Request(href, headers=dict(headers, **{"User-Agent": "git-lfs/3.5.1"}))
    digest = hashlib.sha256()
    tmp = dest + ".part"
    total = 0
    with urllib.request.urlopen(req, timeout=300) as resp, open(tmp, "wb") as out:
        while True:
            chunk = resp.read(1 << 20)
            if not chunk:
                break
            digest.update(chunk)
            total += len(chunk)
            out.write(chunk)
    if total != size or digest.hexdigest() != oid:
        os.remove(tmp)
        raise RuntimeError("verification failed for %s (got %d bytes, sha256 %s)" % (dest, total, digest.hexdigest()))
    os.replace(tmp, dest)


def main():
    pointers = []
    for base, _, files in os.walk(ROOT):
        for name in files:
            path = os.path.join(base, name)
            info = parse_pointer(path)
            if info:
                pointers.append((path,) + info)
    if not pointers:
        print("No LFS pointer files found; nothing to restore.")
        return 0
    failed = False
    for path, oid, size in pointers:
        for attempt in range(1, RETRIES + 1):
            try:
                print("Restoring %s (%d bytes) from %s" % (path, size, SOURCE_REPO), flush=True)
                download(oid, size, path)
                break
            except Exception as exc:  # noqa: BLE001
                print("  attempt %d/%d failed: %s" % (attempt, RETRIES, exc), flush=True)
                if attempt == RETRIES:
                    failed = True
                else:
                    time.sleep(5 * attempt)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
