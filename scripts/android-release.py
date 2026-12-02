"""Generate Tauri's tag-version override and check the APK before publication."""

import json
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile


ABIS = {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}


def tag_version(tag):
    component = r"(0|[1-9][0-9]*)"
    match = re.fullmatch(r"v" + r"\.".join([component] * 3), tag)
    if not match:
        raise ValueError("Expected a tag in the form vMAJOR.MINOR.PATCH")
    major, minor, patch = map(int, match.groups())
    # Tauri's Android mapping. Bounds prevent collisions between adjacent versions.
    code = major * 1_000_000 + minor * 1_000 + patch
    if minor > 999 or patch > 999 or not 1 <= code <= 2_100_000_000:
        raise ValueError(f"Tag {tag} cannot be represented as an Android versionCode")
    return tag[1:], code


def verify(apk, tools, version, code):
    aapt = tools / ("aapt.exe" if os.name == "nt" else "aapt")
    badging = subprocess.check_output([aapt, "dump", "badging", apk], text=True, encoding="utf-8")
    package = re.search(r"^package: (.*)$", badging, re.M)
    attributes = dict(re.findall(r"(\w+)='([^']*)'", package[1])) if package else {}
    expected = {"name": "com.rentease.app", "versionName": version, "versionCode": str(code)}
    for key, value in expected.items():
        if attributes.get(key) != value:
            raise ValueError(f"Expected {key}={value} in the APK, found {attributes.get(key)!r}")
    if "application-debuggable" in badging.splitlines():
        raise ValueError("Refusing to publish a debuggable APK")

    # A broken verifier or a corrupt signature must never count as an unsigned result.
    signer = tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    check = subprocess.run([signer, "verify", "--verbose", apk], capture_output=True, text=True)
    if check.returncode != 1 or (check.stdout + check.stderr).strip().splitlines() != [
        "DOES NOT VERIFY", "ERROR: Missing META-INF/MANIFEST.MF"
    ]:
        raise ValueError(f"Expected an unsigned Gradle APK. apksigner returned {check.returncode}: "
                         f"{check.stdout}{check.stderr}")

    with ZipFile(apk) as archive:
        entries = set(archive.namelist())
        for abi in sorted(ABIS):
            if f"lib/{abi}/libtauri_app_lib.so" not in entries:
                raise ValueError(f"Missing {abi} native library in universal APK")
        if archive.testzip() is not None:
            raise ValueError("APK failed ZIP integrity verification")
    print(f"Verified unsigned universal RentEase {version} (versionCode {code})")


def main(args):
    if len(args) == 2 and args[0] == "config":
        version, code = tag_version(args[1])
        print(json.dumps({"version": version, "bundle": {"android": {"versionCode": code}}}))
    elif len(args) == 4 and args[0] == "verify":
        version, code = tag_version(args[1])
        verify(Path(args[2]), Path(args[3]), version, code)
    else:
        raise ValueError("Usage: android-release.py config TAG | verify TAG APK SDK_BUILD_TOOLS_DIR")


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except ValueError as error:
        sys.exit(str(error))
