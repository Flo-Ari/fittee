#!/usr/bin/env python3
"""Prepare Fittee's Android release attachments locally from an already signed APK."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile


def command(sdk_tools, tool, *args):
    return subprocess.check_output([str(sdk_tools / tool), *map(str, args)], text=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("tag", help="Formal release tag such as v0.1.0")
    parser.add_argument("output", type=Path, help="New directory for the attachments")
    parser.add_argument("--build-tools", type=Path, required=True, help="Android SDK build-tools version directory")
    args = parser.parse_args()

    if not re.fullmatch(r"v(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}", args.tag):
        parser.error("tag must be a formal vMAJOR.MINOR.PATCH version")
    if args.output.exists():
        parser.error("output directory already exists")
    size = args.apk.stat().st_size
    if not 0 < size <= 200 * 1024 * 1024:
        parser.error("APK is empty or larger than 200 MiB")

    signature = command(args.build_tools, "apksigner", "verify", "--print-certs", args.apk)
    if "certificate SHA-256 digest:" not in signature or "CN=Android Debug" in signature:
        parser.error("APK must be signed with the authorized release key")
    badging = command(args.build_tools, "aapt2", "dump", "badging", args.apk)
    match = re.search(r"^package: name='([^']+)' versionCode='([1-9][0-9]*)' versionName='([^']+)'", badging, re.M)
    if not match or match[1] != "com.fittee.app" or args.tag != "v" + match[3]:
        parser.error("APK application ID or version name does not match the intended release")
    if "application-debuggable" in badging:
        parser.error("debuggable APKs cannot be used for formal release attachments")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.output.parent, prefix=".fittee-update-") as working:
        stage = Path(working) / "attachments"
        stage.mkdir()
        apk = stage / "fittee.apk"
        shutil.copyfile(args.apk, apk)
        with apk.open("rb") as source:
            sha256 = hashlib.file_digest(source, "sha256").hexdigest()
        manifest = {
            "schemaVersion": 1,
            "tag": args.tag,
            "version": match[3],
            "versionCode": int(match[2]),
            "applicationId": match[1],
            "asset": apk.name,
            "sha256": sha256,
            "size": apk.stat().st_size,
        }
        (stage / "android-update.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
        (stage / "SHA256SUMS").write_text(f"{sha256}  {apk.name}\n", encoding="utf-8")
        os.rename(stage, args.output)
    print(f"Prepared {args.output} for {args.tag}.")


if __name__ == "__main__":
    main()
