#!/usr/bin/env python3
"""Cut a Mika release: the mechanical half of a release (docs/dev/release.md).

  changes            previous tag and the commit subjects since it (input for the release notes)
  prepare [VERSION]  checks main is clean and current, bumps versionName/versionCode, commits the bump,
                     builds the signed release APKs and runs `verify`; pushes nothing
  verify [VERSION]   checks both signed APKs: package, version and the release certificate
  publish VERSION NOTES
                     re-verifies, pushes main, tags vVERSION and creates the GitHub release with both
                     APKs as the latest release, then checks the uploaded assets

Every check stops the script with an error. Nothing leaves this machine before `publish`.
Standard library only; needs git, gh and the Android SDK (local.properties sdk.dir or ANDROID_HOME).
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
REPO_ROOT = HERE.parents[1]  # tools/release -> 仓库根
GRADLE_FILE = REPO_ROOT / "app" / "build.gradle.kts"
APK_DIR = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "release"
GITHUB_REPO = "wangzan101/Mika"
PACKAGE = "com.ufo.galaxy.phone"
# 发布密钥(CN=Mika, O=wangzan101)的证书指纹;签名换成别的证书说明本机签名没配对,老用户会装不上
RELEASE_CERT_SHA256 = "83a8dbc6ba68887997fe1842529e879eb68b1c2c39482ced4e3455e0596f27d2"
SIGNING_PROPS = ["mikaReleaseStoreFile", "mikaReleaseStorePassword", "mikaReleaseKeyAlias", "mikaOldStoreFile"]
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")


class ReleaseError(Exception):
    pass


# ---- pure helpers (unit-tested) ----

def read_version(gradle: str) -> tuple[str, int]:
    name = re.search(r'versionName = "([^"]+)"', gradle)
    code = re.search(r"versionCode = ([0-9]+)", gradle)
    if not name or not code:
        raise ReleaseError("versionName/versionCode not found in app/build.gradle.kts")
    return name.group(1), int(code.group(1))


def next_version(version: str) -> str:
    major, minor, patch = version.split(".")
    return f"{major}.{minor}.{int(patch) + 1}"


def bump(gradle: str, version: str) -> tuple[str, int]:
    """Returns the gradle text with versionName = version and versionCode + 1, and the new code."""
    current, code = read_version(gradle)
    if not VERSION.fullmatch(version):
        raise ReleaseError(f"version must look like 1.2.3, got {version!r}")
    if tuple(map(int, version.split("."))) <= tuple(map(int, current.split("."))):
        raise ReleaseError(f"{version} is not newer than the current {current}")
    text = gradle.replace(f'versionName = "{current}"', f'versionName = "{version}"', 1)
    text = re.sub(r"versionCode = [0-9]+", f"versionCode = {code + 1}", text, count=1)
    return text, code + 1


def apk_names(version: str) -> list[str]:
    return [f"Mika-v{version}.apk", f"Mika-v{version}-arm64.apk"]


def parse_badging(text: str) -> dict:
    m = re.search(r"package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", text)
    if not m:
        raise ReleaseError("cannot read package info from aapt2 output")
    return {"package": m.group(1), "code": int(m.group(2)), "name": m.group(3)}


def parse_certs(text: str) -> list[str]:
    return re.findall(r"Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})", text)


def read_properties(text: str) -> dict:
    props = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        props[key.strip()] = value.strip()
    return props


# ---- environment ----

def run(*args: str, capture: bool = True) -> str:
    result = subprocess.run(args, cwd=REPO_ROOT, text=True, capture_output=capture)
    if result.returncode != 0:
        detail = (result.stderr or result.stdout or "").strip() if capture else ""
        raise ReleaseError(f"`{' '.join(args)}` failed: {detail}")
    return result.stdout if capture else ""


def sdk_dir() -> Path:
    local = REPO_ROOT / "local.properties"
    if local.exists():
        sdk = read_properties(local.read_text()).get("sdk.dir")
        if sdk:
            return Path(sdk)
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(env):
            return Path(os.environ[env])
    raise ReleaseError("Android SDK not found: set sdk.dir in local.properties or ANDROID_HOME")


def build_tool(name: str) -> str:
    tools = sorted(
        (d for d in (sdk_dir() / "build-tools").iterdir() if (d / name).exists()),
        key=lambda d: [int(p) if p.isdigit() else 0 for p in re.split(r"[.-]", d.name)],
    )
    if not tools:
        raise ReleaseError(f"{name} not found in the SDK's build-tools")
    return str(tools[-1] / name)


def check_signing_config() -> None:
    home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    path = home / "gradle.properties"
    props = read_properties(path.read_text()) if path.exists() else {}
    missing = [k for k in SIGNING_PROPS if not props.get(k)]
    if missing:
        raise ReleaseError(f"release signing not set up in {path}: missing {', '.join(missing)} (docs/dev/release.md)")
    for key in ("mikaReleaseStoreFile", "mikaOldStoreFile"):
        if not Path(props[key]).expanduser().is_file():
            raise ReleaseError(f"{key} points to a missing file: {props[key]}")


def check_main_current() -> None:
    if run("git", "branch", "--show-current").strip() != "main":
        raise ReleaseError("not on main")
    if run("git", "status", "--porcelain").strip():
        raise ReleaseError("working tree has uncommitted changes")
    run("git", "fetch", "-q", "origin", "main", "--tags")
    if run("git", "rev-parse", "HEAD").strip() != run("git", "rev-parse", "origin/main").strip():
        raise ReleaseError("local main differs from origin/main: pull or push first")


def tag_exists(tag: str) -> bool:
    return bool(run("git", "ls-remote", "--tags", "origin", f"refs/tags/{tag}").strip())


# ---- commands ----

def cmd_changes(_args) -> None:
    previous = run("git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*", "HEAD").strip()
    print(f"previous release: {previous}")
    print(run("git", "log", f"{previous}..HEAD", "--no-merges", "--format=%h %s"), end="")


def cmd_prepare(args) -> None:
    check_main_current()
    check_signing_config()
    gradle = GRADLE_FILE.read_text()
    current, _ = read_version(gradle)
    version = args.version or next_version(current)
    if tag_exists(f"v{version}"):
        raise ReleaseError(f"tag v{version} already exists on origin")
    text, code = bump(gradle, version)
    GRADLE_FILE.write_text(text)
    run("git", "commit", "-q", "-m", f"release: bump version to {version} (versionCode {code})", str(GRADLE_FILE))
    print(f"bumped to {version} (versionCode {code}); building…", flush=True)
    run("./gradlew", ":app:assembleRelease", capture=False)
    verify(version)
    print(f"ready: write the notes, then `{Path(__file__).name} publish {version} <notes.md>`")


def verify(version: str | None = None) -> list[Path]:
    name, code = read_version(GRADLE_FILE.read_text())
    version = version or name
    if version != name:
        raise ReleaseError(f"app/build.gradle.kts says {name}, not {version}")
    aapt2, apksigner = build_tool("aapt2"), build_tool("apksigner")
    apks = [APK_DIR / n for n in apk_names(version)]
    for apk in apks:
        if not apk.is_file():
            raise ReleaseError(f"missing {apk.relative_to(REPO_ROOT)}: run prepare (or assembleRelease) first")
        info = parse_badging(run(aapt2, "dump", "badging", str(apk)))
        if info != {"package": PACKAGE, "code": code, "name": version}:
            raise ReleaseError(f"{apk.name}: expected {PACKAGE} {version} ({code}), got {info}")
        certs = parse_certs(run(apksigner, "verify", "--print-certs", str(apk)))
        if certs != [RELEASE_CERT_SHA256]:
            raise ReleaseError(f"{apk.name} is not signed with the release key: {certs}")
        print(f"ok {apk.name}  {apk.stat().st_size} bytes  {version} ({code})  release key")
    return apks


def cmd_verify(args) -> None:
    verify(args.version)


def cmd_publish(args) -> None:
    version, notes = args.version, Path(args.notes)
    if not notes.is_file() or not notes.read_text().strip():
        raise ReleaseError(f"release notes missing or empty: {notes}")
    apks = verify(version)
    subject = run("git", "log", "-1", "--format=%s").strip()
    if not subject.startswith(f"release: bump version to {version} "):
        raise ReleaseError(f"HEAD is not the bump commit for {version}: {subject}")
    if run("git", "status", "--porcelain", "--untracked-files=no").strip():
        raise ReleaseError("working tree has uncommitted changes")
    tag = f"v{version}"
    if tag_exists(tag):
        raise ReleaseError(f"tag {tag} already exists on origin")
    run("git", "push", "-q", "origin", "HEAD:main")
    run("git", "tag", "-a", tag, "-m", f"Mika {tag}")
    run("git", "push", "-q", "origin", tag)
    url = run("gh", "release", "create", tag, "--repo", GITHUB_REPO, "--title", f"Mika {tag}",
              "--notes-file", str(notes), "--latest", *map(str, apks)).strip()
    uploaded = {}
    for line in run("gh", "release", "view", tag, "--repo", GITHUB_REPO, "--json", "assets",
                    "-q", '.assets[] | "\\(.name) \\(.size) \\(.state)"').splitlines():
        name, size, state = line.split()
        uploaded[name] = (int(size), state)
    for apk in apks:
        if uploaded.get(apk.name) != (apk.stat().st_size, "uploaded"):
            raise ReleaseError(f"{apk.name} did not upload cleanly: {uploaded.get(apk.name)}")
    latest = run("gh", "api", f"repos/{GITHUB_REPO}/releases/latest", "-q", ".tag_name").strip()
    if latest != tag:
        raise ReleaseError(f"latest release is {latest}, not {tag}")
    print(f"published {url}")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("changes").set_defaults(func=cmd_changes)
    p = sub.add_parser("prepare")
    p.add_argument("version", nargs="?")
    p.set_defaults(func=cmd_prepare)
    p = sub.add_parser("verify")
    p.add_argument("version", nargs="?")
    p.set_defaults(func=cmd_verify)
    p = sub.add_parser("publish")
    p.add_argument("version")
    p.add_argument("notes")
    p.set_defaults(func=cmd_publish)
    args = parser.parse_args(argv)
    try:
        args.func(args)
    except ReleaseError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
