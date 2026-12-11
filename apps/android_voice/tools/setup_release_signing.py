"""Run interactively on the owner's trusted computer, never in Actions or the coding sandbox.

Creates or reuses a persistent release keystore and configures the android-release environment.
Passwords and keystore bytes use stdin/private child environments, never command-line arguments.
"""

import argparse
import base64
import getpass
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

from verify_release_apk import certificate_digest

ENVIRONMENT = "android-release"
CERT_VARIABLE = "ANDROID_SIGNING_CERT_SHA256"
SECRET_NAMES = (
    "ANDROID_RELEASE_KEYSTORE_BASE64",
    "ANDROID_RELEASE_STORE_PASSWORD",
    "ANDROID_RELEASE_KEY_ALIAS",
    "ANDROID_RELEASE_KEY_PASSWORD",
)
REPOSITORY_ROOT = Path(__file__).resolve().parents[3]


class SetupError(Exception):
    """Safe diagnostic only; do not retain raw command output or secrets."""


def run_tool(arguments: list[str], *, data: bytes | None = None, env=None) -> bytes:
    result = subprocess.run(arguments, input=data, env=env, capture_output=True, check=False)
    if result.returncode:
        raise SetupError(
            f"{Path(arguments[0]).name} operation failed. Check local sign-in, permissions, "
            "keystore/alias/passwords. Raw output is withheld to protect signing material."
        )
    return result.stdout


def validate_inputs(repo: str, alias: str, keystore: Path) -> Path:
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo):
        raise SetupError("Repository must be an explicit owner/name.")
    if not re.fullmatch(r"[A-Za-z0-9_.-]{1,128}", alias):
        raise SetupError("Use a signing alias with letters, digits, dots, hyphens or underscores.")
    path = keystore.expanduser().resolve()
    if path.is_relative_to(REPOSITORY_ROOT):
        raise SetupError("Keep the private keystore outside this Git checkout.")
    return path


def validate_existing_identity(variables: list, secret_names: set[str], digest: str) -> None:
    existing = next((item["value"] for item in variables if item["name"] == CERT_VARIABLE), None)
    if existing is not None:
        if certificate_digest(existing) != certificate_digest(digest):
            raise SetupError(
                "A different release certificate is already pinned. Refusing key rotation."
            )
    elif secret_names.intersection(SECRET_NAMES):
        raise SetupError(
            "Signing secrets already exist without a certificate pin. Verify the original identity "
            "and set ANDROID_SIGNING_CERT_SHA256 manually before using this helper."
        )


def keytool_environment(store_password: str, key_password: str) -> dict[str, str]:
    return dict(
        os.environ,
        ARTEMIS_SETUP_STORE_PASSWORD=store_password,
        ARTEMIS_SETUP_KEY_PASSWORD=key_password,
    )


def create_keystore(path: Path, alias: str, env: dict[str, str]) -> None:
    if path.exists():
        raise SetupError(
            "Keystore already exists. Reuse it by omitting --create; never regenerate it."
        )
    if not path.parent.is_dir():
        raise SetupError("Create a secure backup directory outside the repository first.")
    # Generate in a private temporary directory, then exclusively create the persistent owner file.
    with tempfile.TemporaryDirectory(prefix="artemis-signing-") as temporary:
        candidate = Path(temporary) / "release.p12"
        run_tool(
            [
                "keytool",
                "-genkeypair",
                "-noprompt",
                "-storetype",
                "PKCS12",
                "-keystore",
                str(candidate),
                "-alias",
                alias,
                "-keyalg",
                "RSA",
                "-keysize",
                "3072",
                "-validity",
                "10000",
                "-dname",
                "CN=Artemis Voice Release",
                "-storepass:env",
                "ARTEMIS_SETUP_STORE_PASSWORD",
                "-keypass:env",
                "ARTEMIS_SETUP_KEY_PASSWORD",
            ],
            env=env,
        )
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "wb") as stream:
            stream.write(candidate.read_bytes())


def inspect_keystore(path: Path, alias: str, env: dict[str, str]) -> tuple[bytes, str]:
    if not path.is_file() or not 0 < path.stat().st_size <= 1_048_576:
        raise SetupError("Keystore is missing, empty or larger than the release workflow limit.")
    common = [
        "-keystore",
        str(path),
        "-alias",
        alias,
        "-storepass:env",
        "ARTEMIS_SETUP_STORE_PASSWORD",
    ]
    listing = run_tool(["keytool", "-list", "-v", *common], env=env)
    if b"android debug" in listing.lower():
        raise SetupError("A debug keystore cannot be used as the release identity.")
    certificate = run_tool(["keytool", "-exportcert", *common], env=env)
    # Verify private-key access too; a trusted-certificate entry or wrong key password must fail.
    run_tool(
        ["keytool", "-certreq", *common, "-keypass:env", "ARTEMIS_SETUP_KEY_PASSWORD"], env=env
    )
    data = path.read_bytes()
    if len(base64.b64encode(data)) > 48 * 1024:
        raise SetupError("Encoded keystore exceeds GitHub's 48 KiB secret limit.")
    return data, hashlib.sha256(certificate).hexdigest()


def upload_configuration(
    repo: str, data: bytes, alias: str, store: str, key: str, digest: str
) -> None:
    scope = ["--repo", repo, "--env", ENVIRONMENT]
    # Pin first: interrupted uploads can be resumed with this exact persistent key, not a new one.
    run_tool(["gh", "variable", "set", CERT_VARIABLE, *scope], data=digest.encode())
    values = (base64.b64encode(data), store.encode(), alias.encode(), key.encode())
    for name, value in zip(SECRET_NAMES, values, strict=True):
        run_tool(["gh", "secret", "set", name, *scope], data=value)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True, help="Explicit GitHub owner/repository")
    parser.add_argument(
        "--keystore", required=True, type=Path, help="Persistent private path outside Git"
    )
    parser.add_argument("--alias", default="artemis-release")
    parser.add_argument(
        "--create", action="store_true", help="Create a first-release key; never replace one"
    )
    args = parser.parse_args()
    if (
        os.environ.get("GITHUB_ACTIONS") == "true"
        or not sys.stdin.isatty()
        or not sys.stderr.isatty()
    ):
        parser.error(
            "Run in a private interactive terminal on your own trusted computer, not CI/chat."
        )
    path = validate_inputs(args.repo, args.alias, args.keystore)
    for tool in ("gh", "keytool"):
        if not shutil.which(tool):
            raise SetupError(f"Install {tool} locally first (GitHub CLI and a JDK are required).")
    if args.create and path.exists():
        raise SetupError("This keystore exists. Omit --create to reuse it.")
    scope = ["--repo", args.repo, "--env", ENVIRONMENT, "--json"]
    # Requires the already-created environment and the owner's authorized CLI; does not alter protections.
    secrets = json.loads(run_tool(["gh", "secret", "list", *scope, "name"]))
    variables = json.loads(run_tool(["gh", "variable", "list", *scope, "name,value"]))
    if args.create and (
        any(item["name"] in SECRET_NAMES for item in secrets)
        or any(item["name"] == CERT_VARIABLE for item in variables)
    ):
        raise SetupError(
            "Existing signing setup detected. Reuse its original key; refusing creation."
        )
    print(f"Target: {args.repo}, environment {ENVIRONMENT}. No workflow will be dispatched.")
    print("Back up the persistent keystore and password. Never paste either into chat or Git.")
    if input(f"Type {args.repo} to confirm this signing-secret destination: ").strip() != args.repo:
        raise SetupError("Cancelled; repository confirmation did not match.")
    store_password = getpass.getpass("Keystore password (hidden): ")
    if not store_password:
        raise SetupError("Password must not be empty.")
    if args.create:
        if len(store_password) < 12:
            raise SetupError("Choose a new password of at least 12 characters.")
        if getpass.getpass("Confirm password (hidden): ") != store_password:
            raise SetupError("Passwords do not match.")
        key_password = store_password  # PKCS12 creation uses the same password.
    else:
        key_password = (
            getpass.getpass("Key password (hidden; Enter = store password): ") or store_password
        )
    env = keytool_environment(store_password, key_password)
    if args.create:
        create_keystore(path, args.alias, env)
        print(
            "Created the persistent private key. Preserve it even if GitHub setup subsequently fails."
        )
    data, digest = inspect_keystore(path, args.alias, env)
    validate_existing_identity(variables, {item["name"] for item in secrets}, digest)
    upload_configuration(args.repo, data, args.alias, store_password, key_password, digest)
    print("Configured all four signing secrets and the public certificate pin.")
    print(f"Public signing certificate SHA-256: {digest}")
    print("Back up the key, then rerun Android signed prerelease on the reviewed source revision.")


if __name__ == "__main__":
    try:
        main()
    except SetupError as error:
        print(str(error), file=sys.stderr)
        print("Keep any created key; retry with the same path WITHOUT --create.", file=sys.stderr)
        sys.exit(1)
    except (ValueError, OSError):
        # Do not print raw exceptions: third-party IO messages may contain sensitive material.
        print(
            "Setup could not complete. Check repository/environment access, inputs and key/passwords. "
            "Keep any created key; retry with the same path WITHOUT --create. No release was published.",
            file=sys.stderr,
        )
        sys.exit(1)
