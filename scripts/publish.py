"""Publish the signed APK as a new resource version on bbs.hiwear.net (XenForo 2 RM).

Credentials are never stored in this file. Provide them in one of two ways:

    $env:HIWEAR_USER / $env:HIWEAR_PASSWORD        (environment)
    ~/.hiwear-credentials                          (two lines: user, then password; gitignored)

Usage: python scripts/publish.py <version-string> [apk-path]
"""
import os
import pathlib
import re
import sys

import requests

BASE = "https://bbs.hiwear.net"
RESOURCE = 3414
CREDENTIALS_FILE = pathlib.Path.home() / ".hiwear-credentials"


def notes_html(version: str) -> str:
    """Real changelog when docs/release-notes/<version>.md exists, else a short fallback."""
    path = pathlib.Path(__file__).resolve().parent.parent / "docs" / "release-notes" / (version + ".md")
    if not path.exists():
        candidates = sorted((path.parent).glob(version.split("-")[0] + "*.md"))
        path = candidates[-1] if candidates else path
    if not path.exists():
        return "修复与更新见发布说明。"
    items = [line[2:].strip() for line in path.read_text(encoding="utf-8").splitlines() if line.strip().startswith("- ")]
    if not items:
        return "修复与更新见发布说明。"
    body = "".join("<li>" + item.replace("&", "&amp;").replace("<", "&lt;") + "</li>" for item in items)
    return "<ul>" + body + "</ul>"


def credentials() -> tuple[str, str]:
    user = os.environ.get("HIWEAR_USER")
    password = os.environ.get("HIWEAR_PASSWORD")
    if user and password:
        return user, password
    if CREDENTIALS_FILE.exists():
        lines = [line.strip() for line in CREDENTIALS_FILE.read_text(encoding="utf-8").splitlines() if line.strip()]
        if len(lines) >= 2:
            return lines[0], lines[1]
    raise SystemExit(
        "missing HiWear credentials: set HIWEAR_USER / HIWEAR_PASSWORD, "
        "or write them to ~/.hiwear-credentials (first line user, second line password)."
    )


version = sys.argv[1] if len(sys.argv) > 1 else ""
apk = pathlib.Path(sys.argv[2] if len(sys.argv) > 2 else "app/build/outputs/apk/release/app-release.apk")
if not version:
    raise SystemExit("usage: python scripts/publish.py <version-string> [apk-path]")
if not apk.exists():
    raise SystemExit(f"apk not found: {apk}")

user, password = credentials()

s = requests.Session()
s.headers.update({"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/122 Safari/537.36"})


def page(path, method="GET", **kw):
    r = s.request(method, BASE + path, timeout=60, **kw)
    r.encoding = "utf-8"  # the site is UTF-8; gbk decoding mangles Chinese titles
    return r


def token(text):
    return re.search(r'name="_xfToken" value="([^"]+)"', text).group(1)


r = page("/login/")
s.post(BASE + "/login/login", data={"_xfToken": token(r.text), "login": user, "password": password, "remember": 1}, timeout=60)
if "xf_user" not in s.cookies:
    raise SystemExit("login failed")

edit = page("/resources/%d/edit" % RESOURCE)
hash_now = re.search(r'name="attachment_hash" value="([^"]*)"', edit.text)
hash_now = hash_now.group(1) if hash_now else ""
print("attachment_hash(edit) =", hash_now or "(none)")

with apk.open("rb") as fh:
    up = s.post(
        BASE + "/attachments/upload?type=resource_version&context[resource_id]=%d&hash=%s" % (RESOURCE, hash_now),
        files={"upload": (apk.name, fh, "application/vnd.android.package-archive")},
        data={"_xfToken": token(edit.text)},
        headers={"XF-Ajax": "1", "X-Requested-With": "XMLHttpRequest"},
        timeout=180,
    )
up.encoding = "utf-8"
print("upload status", up.status_code, "bytes", len(up.content))

new_hash = None
for pattern in (r'"attachment_hash":"([^"]+)"', r'name="attachment_hash" value="([^"]*)"', r'"hash":"([0-9a-f]{32})"'):
    m = re.search(pattern, up.text)
    if m:
        new_hash = m.group(1)
        break
if new_hash is None:
    m = re.search(r"attachment_hash=([0-9a-f]{32})", up.text)
    new_hash = m.group(1) if m else hash_now
print("new hash =", new_hash)

data = {
    "_xfToken": token(edit.text),
    "new_version": "1",
    "version_string": version,
    "version_type": "local",
    "external_download_url": "",
    "new_update": "1",
    "update_title": "DSH Remote Wear " + version,
    "update_message_html": notes_html(version),
    "version_attachment_hash": new_hash,
    "version_attachment_hash_combined": '{"type":"resource_version","context":{"resource_id":%d},"hash":"%s"}' % (RESOURCE, new_hash),
    "attachment_hash": new_hash,
    "attachment_hash_combined": '{"type":"resource_version","context":{"resource_id":%d},"hash":"%s"}' % (RESOURCE, new_hash),
}
post = page("/resources/%d/post-update" % RESOURCE, method="POST", data=data, allow_redirects=False)
print("post-update", post.status_code, post.headers.get("location", ""))

view = page("/resources/%d/" % RESOURCE)
title = re.search(r"<title>(.*?)</title>", view.text, re.S).group(1).strip()
print("page title:", title)
print("version visible:", version in title)
