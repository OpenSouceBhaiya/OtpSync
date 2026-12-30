#!/usr/bin/env python3
"""
Upload or validate OTP Sync (.aab) against the Google Play Android Developer API v3.

Uses the gitignored service account key at android/play-publisher-key.json by default.
Note: Google Play requires the app and its very first .aab release to be created once
manually in the Play Console web UI before the API can manage subsequent releases.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

import google.auth.transport.requests
import requests
from google.oauth2 import service_account

REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_KEY = REPO_ROOT / "android" / "play-publisher-key.json"
DEFAULT_AAB = REPO_ROOT / "Public Launch" / "In Github Now" / "OTPSync.aab"
DEFAULT_PACKAGE = "com.opensourcebhaiya.otpsync"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
API_BASE = "https://androidpublisher.googleapis.com/androidpublisher/v3"
UPLOAD_BASE = "https://androidpublisher.googleapis.com/upload/androidpublisher/v3"


def get_token(key_path: Path) -> str:
    """Acquire an OAuth2 bearer token for the Google Play Android Developer API."""
    if not key_path.exists():
        raise FileNotFoundError(f"Service account key not found: {key_path}")
    creds = service_account.Credentials.from_service_account_file(
        str(key_path), scopes=[SCOPE]
    )
    creds.refresh(google.auth.transport.requests.Request())
    return creds.token


def create_edit(token: str, package_name: str) -> tuple[int, dict]:
    """Attempt to open a Play Developer API edit session."""
    resp = requests.post(
        f"{API_BASE}/applications/{package_name}/edits",
        headers={"Authorization": f"Bearer {token}"},
        json={},
        timeout=30,
    )
    return resp.status_code, resp.json()


def delete_edit(token: str, package_name: str, edit_id: str) -> None:
    """Cleanly discard a temporary or diagnostic edit session."""
    requests.delete(
        f"{API_BASE}/applications/{package_name}/edits/{edit_id}",
        headers={"Authorization": f"Bearer {token}"},
        timeout=30,
    )


def upload_bundle(token: str, package_name: str, edit_id: str, aab_path: Path) -> dict:
    """Upload the signed .aab to the active edit session."""
    if not aab_path.exists():
        raise FileNotFoundError(f"AAB not found: {aab_path}")
    with aab_path.open("rb") as fh:
        resp = requests.post(
            f"{UPLOAD_BASE}/applications/{package_name}/edits/{edit_id}/bundles",
            params={"uploadType": "media"},
            headers={
                "Authorization": f"Bearer {token}",
                "Content-Type": "application/octet-stream",
            },
            data=fh,
            timeout=300,
        )
    if not resp.ok:
        raise RuntimeError(f"Bundle upload failed ({resp.status_code}): {resp.text}")
    return resp.json()


def fetch_existing_release_notes(token: str, package_name: str, edit_id: str, track: str) -> list[dict]:
    """Fetch existing releaseNotes from the latest release on a track so updates preserve them."""
    resp = requests.get(
        f"{API_BASE}/applications/{package_name}/edits/{edit_id}/tracks/{track}",
        headers={"Authorization": f"Bearer {token}"},
        timeout=30,
    )
    if not resp.ok:
        return []
    releases = resp.json().get("releases") or []
    for rel in releases:
        notes = rel.get("releaseNotes")
        if notes:
            return notes
    return []


def update_track(
    token: str,
    package_name: str,
    edit_id: str,
    track: str,
    version_code: int,
    status: str,
    release_name: str | None,
    release_notes: list[dict] | None = None,
) -> dict:
    """Assign the uploaded bundle versionCode to a Play Console release track."""
    release_obj: dict = {
        "versionCodes": [str(version_code)],
        "status": status,
    }
    if release_name:
        release_obj["name"] = release_name
    if release_notes:
        release_obj["releaseNotes"] = release_notes

    resp = requests.put(
        f"{API_BASE}/applications/{package_name}/edits/{edit_id}/tracks/{track}",
        headers={"Authorization": f"Bearer {token}"},
        json={"track": track, "releases": [release_obj]},
        timeout=30,
    )
    if not resp.ok:
        raise RuntimeError(f"Track update failed ({resp.status_code}): {resp.text}")
    return resp.json()


def commit_edit(token: str, package_name: str, edit_id: str) -> dict:
    """Commit the Play Console edit session."""
    resp = requests.post(
        f"{API_BASE}/applications/{package_name}/edits/{edit_id}:commit",
        headers={"Authorization": f"Bearer {token}"},
        timeout=30,
    )
    if not resp.ok:
        raise RuntimeError(f"Edit commit failed ({resp.status_code}): {resp.text}")
    return resp.json()


def main() -> int:
    parser = argparse.ArgumentParser(description="OTP Sync Google Play API helper")
    parser.add_argument("--key", type=Path, default=DEFAULT_KEY)
    parser.add_argument("--package", default=DEFAULT_PACKAGE)
    parser.add_argument("--aab", type=Path, default=DEFAULT_AAB)
    parser.add_argument("--track", default="internal", choices=["internal", "alpha", "beta", "production"])
    parser.add_argument("--status", default="draft", choices=["completed", "draft", "inProgress", "halted"])
    parser.add_argument("--release-name", default="1.0.0")
    parser.add_argument("--notes", default="", help="Optional What's new release notes text")
    parser.add_argument("--notes-lang", default="en-IN", help="BCP-47 locale for --notes (default: en-IN)")
    parser.add_argument("--upload", action="store_true", help="Upload AAB and assign track")
    args = parser.parse_args()

    token = get_token(args.key)
    print(f"OAuth token verified using {args.key.name}.")

    code, payload = create_edit(token, args.package)
    if code == 404:
        print(f"Play Console status for {args.package}: NOT CREATED / FIRST MANUAL UPLOAD PENDING (404).")
        print("Action needed: Create app & upload OTPSync.aab once in Google Play Console web UI.")
        return 0 if not args.upload else 2
    if code != 200:
        print(f"Unexpected Play API response ({code}): {json.dumps(payload)}", file=sys.stderr)
        return 1

    edit_id = payload["id"]
    print(f"Opened Play edit session {edit_id} for {args.package}.")

    if not args.upload:
        delete_edit(token, args.package, edit_id)
        print("Check complete; temporary edit discarded.")
        return 0

    try:
        notes = (
            [{"language": args.notes_lang, "text": args.notes.strip()}]
            if args.notes.strip()
            else fetch_existing_release_notes(token, args.package, edit_id, args.track)
        )
        bundle_info = upload_bundle(token, args.package, edit_id, args.aab)
        ver_code = int(bundle_info["versionCode"])
        print(f"Uploaded {args.aab.name} -> versionCode={ver_code}")
        update_track(token, args.package, edit_id, args.track, ver_code, args.status, args.release_name, notes)
        commit_edit(token, args.package, edit_id)
        print(f"Committed {args.package} v{ver_code} to track={args.track} ({args.status}).")
        return 0
    except Exception as exc:
        delete_edit(token, args.package, edit_id)
        print(f"Upload aborted: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
