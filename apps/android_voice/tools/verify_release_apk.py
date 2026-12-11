"""Fail-closed checks for an owner-signed installer, not a Play Protect certification."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess


def certificate_digest(value: str) -> str:
    digest = value.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("Expected an owner-pinned SHA-256 certificate fingerprint.")
    return digest


def validate_signature(output: str, expected: str) -> str:
    expected = certificate_digest(expected)
    if "android debug" in output.lower():
        raise ValueError("Debug signing certificates are not release identities.")
    digests = re.findall(
        r"^Signer #\d+ certificate SHA-256 digest:\s*([a-fA-F0-9:]+)\s*$", output, re.MULTILINE
    )
    if len(digests) != 1 or certificate_digest(digests[0]) != expected:
        raise ValueError("APK signer does not match the single owner-pinned release certificate.")
    return expected


def validate_badging(output: str, version_code: int, version_name: str) -> None:
    if not 1 <= version_code <= 2_100_000_000:
        raise ValueError("Invalid version code.")
    if "application-debuggable" in output or "application-testOnly" in output:
        raise ValueError("Debuggable/test-only APK cannot be distributed as a release.")
    package = re.search(r"^package: (.*)$", output, re.MULTILINE)
    if package is None:
        raise ValueError("Missing APK package metadata.")
    fields = dict(re.findall(r"(\w+)='([^']*)'", package.group(1)))
    if fields.get("name") != "dev.artemis.voice":
        raise ValueError("Unexpected application ID.")
    if fields.get("versionCode") != str(version_code) or fields.get("versionName") != version_name:
        raise ValueError("APK version does not match the requested release.")
    if "sdkVersion:'31'" not in output or "targetSdkVersion:'35'" not in output:
        raise ValueError("Unexpected minimum/target Android SDK.")


def validate_manifest_flags(output: str) -> None:
    if not re.search(r"^\s*E: application(?:\s|$)", output, re.MULTILINE):
        raise ValueError("Missing compiled application manifest.")
    for match in re.finditer(r"android:(?:debuggable|testOnly)\([^)]*\)=(.*)", output):
        # Android's default is false when absent. If explicitly present, require a known false value.
        if not re.fullmatch(r'(?:\(type 0x12\))?0x0+|"false"', match.group(1).strip()):
            raise ValueError(
                "Release manifest must not enable debugging or test-only installation."
            )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--build-tools", required=True, type=Path)
    parser.add_argument("--expected-cert-sha256", required=True)
    parser.add_argument("--version-code", required=True, type=int)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--commit", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"[0-9a-f]{40}", args.commit):
        parser.error("A full source commit SHA is required.")
    if not args.apk.is_file() or args.apk.stat().st_size == 0:
        parser.error("APK is missing or empty.")
    signature = subprocess.check_output(
        [
            str(args.build_tools / "apksigner"),
            "verify",
            "--verbose",
            "--print-certs",
            str(args.apk),
        ],
        text=True,
    )
    digest = validate_signature(signature, args.expected_cert_sha256)
    badging = subprocess.check_output(
        [str(args.build_tools / "aapt"), "dump", "badging", str(args.apk)], text=True
    )
    validate_badging(badging, args.version_code, args.version_name)
    manifest = subprocess.check_output(
        [str(args.build_tools / "aapt"), "dump", "xmltree", str(args.apk), "AndroidManifest.xml"],
        text=True,
    )
    validate_manifest_flags(manifest)
    sha256 = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    args.apk.with_suffix(".apk.sha256").write_text(f"{sha256}  {args.apk.name}\n", encoding="utf-8")
    args.apk.with_suffix(".build-info.json").write_text(
        json.dumps(
            {
                "application_id": "dev.artemis.voice",
                "version_code": args.version_code,
                "version_name": args.version_name,
                "commit": args.commit,
                "apk_sha256": sha256,
                "certificate_sha256": digest,
                "debuggable": False,
                "play_protect_acceptance_verified": False,
                "device_runtime_verified": False,
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    print("Release APK signature, identity, version, SDK and non-debug flags verified.")


if __name__ == "__main__":
    main()
