#!/usr/bin/env python3
"""Retain the three newest Fittee version refs after a verified formal release."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

REPO = "Flo-Ari/fittee"
REMOTE = f"https://github.com/{REPO}.git"
VERSION = re.compile(r"v(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})")


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def api(path, *flags):
    return json.loads(run("gh", "api", f"repos/{REPO}/{path}", *flags))


def remote_versions():
    versions = {}
    for line in run("git", "ls-remote", "--refs", "--tags", REMOTE).splitlines():
        sha, ref = line.split("\t", 1)
        name = ref.removeprefix("refs/tags/")
        if VERSION.fullmatch(name):
            versions[name] = sha
    return versions


def version_order(versions):
    return sorted((name for name in versions if VERSION.fullmatch(name)),
                  key=lambda name: tuple(map(int, name[1:].split("."))), reverse=True)


def retention_plan(versions, latest, releases):
    ordered = version_order(versions)
    if latest not in ordered[:3]:
        raise ValueError(f"The verified latest release {latest} is not among the three highest version tags")
    pinned = {release["tag_name"] for release in releases if release.get("immutable")}
    return ([tag for tag in ordered[3:] if tag not in pinned],
            [tag for tag in ordered[3:] if tag in pinned])


def release_index(releases):
    return {r["id"]: (r["tag_name"], r["draft"], r["prerelease"],
                      sorted((a["id"], a["name"], a["size"], a.get("digest"), a["browser_download_url"])
                             for a in r["assets"])) for r in releases}


def releases():
    pages = api("releases?per_page=100", "--paginate", "--slurp")
    return [release for page in pages for release in page]


def latest_release(tag):
    latest = api("releases/latest")
    if latest["tag_name"] != tag or latest["draft"] or latest["prerelease"]:
        raise ValueError(f"{tag} must be the current published formal release")
    return latest


def verify_release(tag, tools):
    latest = latest_release(tag)
    local = run("git", "rev-parse", "HEAD")
    rows = dict((ref, sha) for sha, ref in (line.split("\t", 1) for line in run(
        "git", "ls-remote", "--tags", REMOTE, f"refs/tags/{tag}", f"refs/tags/{tag}^{{}}").splitlines()))
    current = rows.get(f"refs/tags/{tag}^{{}}", rows.get(f"refs/tags/{tag}"))
    if current != local:
        raise ValueError(f"Remote {tag} must resolve to the checked-out release commit")
    limits = {"fittee.apk": 200 * 1024 * 1024, "android-update.json": 256 * 1024}
    assets = {a["name"]: a for a in latest["assets"] if a["state"] == "uploaded"}
    if not limits.keys() <= assets.keys():
        raise ValueError("The latest formal release is missing Android attachments")
    if any(not 0 < assets[name]["size"] <= limit for name, limit in limits.items()):
        raise ValueError("An Android release attachment is outside the supported size range")
    with tempfile.TemporaryDirectory(prefix="fittee-release-check-") as directory:
        files = Path(directory)
        run("gh", "release", "download", tag, "--repo", REPO, "--dir", directory,
            "--pattern", "fittee.apk", "--pattern", "android-update.json")
        validation = files / "validated"
        generator = Path(__file__).with_name("prepare_android_update.py")
        run(sys.executable, str(generator), str(files / "fittee.apk"), tag, str(validation), "--build-tools", str(tools))
        accepted = json.loads((validation / "android-update.json").read_text(encoding="utf-8"))
        published = json.loads((files / "android-update.json").read_text(encoding="utf-8"))
        if any(published.get(key) != value for key, value in accepted.items()):
            raise ValueError("The published manifest does not match the published APK")
    return latest["id"]


def check_public_assets(rows, affected):
    for release in rows:
        if release["draft"] or release["tag_name"] not in affected:
            continue
        prefix = f"https://github.com/{REPO}/releases/download/{release['tag_name']}/"
        for asset in release["assets"]:
            url = asset["browser_download_url"]
            if not url.startswith(prefix):
                raise ValueError(f"Unexpected download address for release {release['tag_name']}")
            run("curl", "--head", "--location", "--fail", "--silent", "--show-error",
                "--proto", "=https", "--proto-redir", "=https", "--max-time", "20", url)


def prune(tag, tools, apply):
    release_id = verify_release(tag, tools)
    versions = remote_versions()
    before = releases()
    remove, pinned = retention_plan(versions, tag, before)
    print("Version tags before retention:", " ".join(version_order(versions)), flush=True)
    if pinned:
        print("Immutable release tags protected by GitHub:", " ".join(pinned), flush=True)
    print("Version tags eligible for deletion:", " ".join(remove) or "none", flush=True)
    if apply and remove:
        check_public_assets(before, set(remove))
        refs = [f"refs/tags/{name}" for name in remove]
        # Fetch each exact object so rollback also preserves annotated tags.
        saved = [f"refs/fittee-retention/{name}" for name in remove]
        run("git", "fetch", "--no-tags", REMOTE, *(f"+{ref}:{copy}" for ref, copy in zip(refs, saved)))
        if any(run("git", "rev-parse", copy) != versions[name] for name, copy in zip(remove, saved)):
            raise ValueError("A version tag changed during retention planning")
        leases = [f"--force-with-lease={ref}:{versions[name]}" for name, ref in zip(remove, refs)]
        if latest_release(tag)["id"] != release_id:
            raise ValueError("The latest formal release changed before retention")
        run("git", "push", "--atomic", *leases, REMOTE, *(f":{ref}" for ref in refs))
        try:
            after = releases()
            remaining = remote_versions()
            if (latest_release(tag)["id"] != release_id or release_index(after) != release_index(before)
                    or any(name in remaining for name in remove)
                    or any(remaining.get(name) != versions[name] for name in version_order(versions)[:3])):
                raise ValueError("Release metadata or a retained tag changed during retention")
            check_public_assets(after, set(remove))
        except (ValueError, OSError, subprocess.CalledProcessError):
            empty_leases = [f"--force-with-lease={ref}:" for ref in refs]
            run("git", "push", "--atomic", *empty_leases, REMOTE,
                *(f"{copy}:{ref}" for ref, copy in zip(refs, saved)))
            raise
    print("Remote version tags:", " ".join(version_order(remote_versions())), flush=True)
    if pinned and apply:
        raise ValueError("Immutable GitHub Releases prevented enforcing the three-tag limit")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag", help="The most recent published formal Fittee version")
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--apply", action="store_true", help="Apply the verified plan to Flo-Ari/fittee")
    arguments = parser.parse_args()
    if not VERSION.fullmatch(arguments.tag):
        parser.error("Expected a formal version tag in vMAJOR.MINOR.PATCH format")
    try:
        prune(arguments.tag, arguments.build_tools, arguments.apply)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(f"Fittee tag retention stopped: {error}")
