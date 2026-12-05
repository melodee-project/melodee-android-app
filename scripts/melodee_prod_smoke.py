#!/usr/bin/env python3
"""Read-only smoke test for an authorised Melodee native-v1 deployment.

The current Melodee server has no username/password JSON login. This script
therefore exercises only what can be verified without interactive browser approval:

  1. installation readiness (`/readyz`);
  2. the public authentication capability document
     (`GET /api/v1/auth/capabilities`);
  3. the public OpenAPI document (`GET /api/v1/openapi.json`) and its contract
     version;
  4. with a device credential supplied by the operator, one authenticated read of
     `GET /api/v1/auth/principal`, a cursor page of releases, a release detail and
     a stream `HEAD` plus a 1 KiB range `GET` with `ETag`/`If-Range`.

A device credential is minted by the device-authorization grant
(`POST /api/v1/auth/device/code` then `POST /api/v1/auth/device/token` after browser
approval, with the registered Android public client id). It is a scoped automation
credential, it is not renewable, and it must never be sent to
`POST /api/v1/auth/refresh`.

Credentials are supplied only through environment variables, are never printed and
are never written to disk. The script rotates nothing and mutates nothing.

Example:
  MELODEE_BASE_URL=https://music.example.com python3 scripts/melodee_prod_smoke.py
  MELODEE_BASE_URL=https://music.example.com MELODEE_DEVICE_TOKEN=... \\
      python3 scripts/melodee_prod_smoke.py --authenticated
"""
from __future__ import annotations

import argparse
import json
import os
import sys
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

TIMEOUT = 20
RANGE_BYTES = 1024


def request(
    method: str,
    url: str,
    *,
    token: str | None = None,
    headers: dict[str, str] | None = None,
) -> tuple[int, bytes, dict[str, str]]:
    merged = {"Accept": "application/json", "User-Agent": "melodee-android-smoke/2"}
    if token:
        merged["Authorization"] = f"Bearer {token}"
    if headers:
        merged.update(headers)
    req = Request(url, data=None, method=method, headers=merged)
    try:
        with urlopen(req, timeout=TIMEOUT) as response:
            return response.status, response.read(), dict(response.headers)
    except HTTPError as error:
        return error.code, error.read(), dict(error.headers)


def fail(message: str) -> None:
    print(f"FAIL: {message}")
    raise SystemExit(1)


def check_readiness(base: str) -> None:
    status, _, _ = request("GET", f"{base}/readyz")
    if status != 200:
        fail(f"/readyz returned {status}")
    print("PASS readyz")


def check_capabilities(base: str) -> None:
    status, body, _ = request("GET", f"{base}/api/v1/auth/capabilities")
    if status != 200:
        fail(f"/api/v1/auth/capabilities returned {status}")
    try:
        capabilities = json.loads(body)
    except ValueError:
        fail("capability document was not JSON")
    for key in ("magicLink", "recovery", "passkey", "google", "browserSessions", "bootstrap"):
        if key not in capabilities:
            fail(f"capability document is missing {key}")
    if not capabilities.get("browserSessions"):
        fail("the deployment reports no browser sessions, so device approval is impossible")
    print(
        "PASS auth/capabilities "
        f"bootstrap={capabilities.get('bootstrap')} "
        f"passkeys={bool(capabilities.get('passkey', {}).get('enabled'))} "
        f"google={bool(capabilities.get('google', {}).get('enabled'))}"
    )


def check_openapi(base: str) -> None:
    status, body, _ = request("GET", f"{base}/api/v1/openapi.json")
    if status != 200:
        fail(f"/api/v1/openapi.json returned {status}")
    try:
        document = json.loads(body)
    except ValueError:
        fail("OpenAPI document was not JSON")
    version = document.get("info", {}).get("version", "?")
    paths = document.get("paths", {})
    required = [
        "/api/v1/auth/device/code",
        "/api/v1/auth/device/token",
        "/api/v1/releases",
        "/api/v1/tracks/{track_id}/stream",
        "/api/v1/plays",
    ]
    missing = [path for path in required if path not in paths]
    if missing:
        fail(f"deployed contract is missing {missing}")
    print(f"PASS openapi version={version} paths={len(paths)}")


def check_authenticated(base: str, token: str) -> None:
    status, body, _ = request("GET", f"{base}/api/v1/auth/principal", token=token)
    if status != 200:
        fail(f"/api/v1/auth/principal returned {status}")
    principal = json.loads(body)
    scopes = principal.get("automationScopes") or []
    print(f"PASS principal scopes={','.join(sorted(scopes)) or 'interactive'}")
    if "catalog.read" not in scopes and principal.get("automationScopes") is not None:
        fail("the supplied device credential lacks catalog.read")

    status, body, _ = request("GET", f"{base}/api/v1/releases?limit=5", token=token)
    if status != 200:
        fail(f"/api/v1/releases returned {status}")
    page = json.loads(body)
    releases = page.get("items", [])
    if not releases:
        fail("the account has no readable releases")
    release = releases[0]
    print(f"PASS releases count={len(releases)} nextCursor={page.get('nextCursor') is not None}")

    status, body, _ = request("GET", f"{base}/api/v1/releases/{release['id']}", token=token)
    if status != 200:
        fail(f"/api/v1/releases/{{id}} returned {status}")
    detail = json.loads(body)
    memberships = detail.get("tracks", [])
    if not memberships:
        fail("the first release has no memberships")
    track_id = memberships[0]["track"]["id"]
    print(f"PASS release detail memberships={len(memberships)}")

    stream_url = f"{base}/api/v1/tracks/{track_id}/stream"
    status, _, headers = request("HEAD", stream_url, token=token, headers={"Range": "bytes=0-0"})
    if status not in (200, 206):
        fail(f"stream HEAD returned {status}")
    etag = headers.get("ETag") or headers.get("Etag")
    if not etag:
        fail("stream response carried no strong validator")
    print(f"PASS stream HEAD etag={'sha256:' in etag}")

    range_headers = {"Range": f"bytes=0-{RANGE_BYTES - 1}", "If-Range": etag}
    status, payload, headers = request("GET", stream_url, token=token, headers=range_headers)
    if status == 206 and len(payload) > RANGE_BYTES:
        fail("range response exceeded the requested window")
    if status not in (200, 206):
        fail(f"stream range GET returned {status}")
    print(
        f"PASS stream range status={status} bytes={len(payload)} "
        f"contentType={headers.get('Content-Type', '?')}"
    )

    status, _, _ = request("GET", f"{base}/api/v1/auth/preferences", token=token)
    if status == 403:
        print("NOTE /auth/preferences is session-only; a device credential is correctly refused")
    elif status != 200:
        fail(f"/api/v1/auth/preferences returned {status}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--authenticated",
        action="store_true",
        help="also run the authenticated checks (requires MELODEE_DEVICE_TOKEN)",
    )
    args = parser.parse_args()

    base = os.environ.get("MELODEE_BASE_URL", "").rstrip("/")
    if not base:
        fail("set MELODEE_BASE_URL")
    if not base.startswith("https://") and not base.startswith("http://127.0.0.1"):
        fail("MELODEE_BASE_URL must be an HTTPS origin (debug loopback excepted)")

    check_readiness(base)
    check_capabilities(base)
    check_openapi(base)

    if args.authenticated:
        token = os.environ.get("MELODEE_DEVICE_TOKEN", "")
        if not token:
            fail("set MELODEE_DEVICE_TOKEN to a device-authorization credential")
        check_authenticated(base, token)
    else:
        print("SKIP authenticated checks (pass --authenticated with MELODEE_DEVICE_TOKEN)")

    print("PASS native-v1 smoke test")


if __name__ == "__main__":
    try:
        main()
    except URLError as error:
        fail(f"network error: {error.reason}")
